import hmac
import logging
import os
from datetime import date

from fastapi import Depends, FastAPI, Header, HTTPException
from pydantic import BaseModel, Field
from app.recommendation_validator import validate_recommendation

from app.graph import costpilot_graph, calculate_cost_summary
from app.llm import (
    FREE_OPENROUTER_MODEL,
    OpenRouterConfigurationError,
    describe_llm_failure,
    invoke_llm,
    llm,
)

app = FastAPI(
    title="CostPilot Agent Service",
    description="AI-powered AWS FinOps analysis and recommendations",
    version="0.1.0",
)
logger = logging.getLogger(__name__)
INTERNAL_SECRET_ENV = "COSTPILOT_AGENT_SERVICE_SECRET"
INTERNAL_SECRET_HEADER = "X-CostPilot-Agent-Secret"


def require_internal_service_auth(
    provided_secret: str | None = Header(default=None, alias=INTERNAL_SECRET_HEADER),
) -> None:
    configured_secret = os.getenv(INTERNAL_SECRET_ENV, "")
    if not configured_secret.strip() or len(configured_secret.encode("utf-8")) < 32:
        logger.error("agent_auth.failure=service_secret_unconfigured")
        raise HTTPException(
            status_code=503,
            detail="Agent service authentication is not configured.",
        )
    if provided_secret is None:
        logger.warning("agent_auth.failure=internal_secret_header_missing")
        raise HTTPException(status_code=401, detail="Internal service authentication required.")
    if not hmac.compare_digest(
        provided_secret.encode("utf-8"), configured_secret.encode("utf-8")
    ):
        logger.warning("agent_auth.failure=internal_secret_mismatch")
        raise HTTPException(status_code=403, detail="Internal service authentication failed.")

class AnalysisRequest(BaseModel):
    question: str = Field(
        ...,
        min_length=5,
        max_length=4000,
        description="Question or AWS cost-optimization scenario to analyze",
    )
    billing_records: list[dict] = Field(..., alias="billingRecords")


class AnalysisResponse(BaseModel):
    analysis: str

class ChatRequest(BaseModel):
    message: str = Field(
        ...,
        min_length=1,
        max_length=4000,
        description="""
Message sent to the CostPilot Copilot
""",
    )
    billing_records: list[dict] = Field(..., alias="billingRecords")


class ChatResponse(BaseModel):
    response: str

class RecommendationValidationRequest(BaseModel):
    recommendation: dict


class RecommendationValidationResponse(BaseModel):
    validation_status: str
    technically_valid: bool
    confidence_adjustment: float
    reasoning: str
    missing_evidence: list[str]
    suggested_action: str
    safety_concerns: list[str]


@app.get("/health")
def health_check():
    return {
        "status": "healthy",
        "service": "CostPilot Agent Service",
        "llm_configured": llm is not None,
        "model": FREE_OPENROUTER_MODEL,
    }


@app.post(
    "/api/agent/analyze",
    response_model=AnalysisResponse,
    dependencies=[Depends(require_internal_service_auth)],
)
def analyze_request(request: AnalysisRequest):
    try:
        result = costpilot_graph.invoke(
            {
                "question": request.question,
                "analysis": "",
                "billing_records": request.billing_records,
            }
        )
        return AnalysisResponse(analysis=result["analysis"])
    except Exception as error:
        if isinstance(error, OpenRouterConfigurationError):
            logger.error("Agent analysis unavailable: OpenRouter API key is not configured.")
            raise HTTPException(
                status_code=503,
                detail="The OpenRouter API key is not configured for the agent service.",
            )
        logger.error("Agent analysis request failed: %s", describe_llm_failure(error))
        raise HTTPException(
            status_code=502,
            detail="The agent could not complete the analysis. Check the agent logs.",
        )
@app.post(
    "/api/agent/chat",
    response_model=ChatResponse,
    dependencies=[Depends(require_internal_service_auth)],
)
def chat_request(request: ChatRequest):
    try:
        logger.info("agent_chat.stage=request_authenticated_and_accepted")
        question = request.message

        # Spring supplies only billing records scoped to its validated account.
        summary = calculate_cost_summary(request.billing_records)
        logger.info("agent_chat.stage=billing_context_summarized")

        logger.info("agent_chat.stage=llm_request_started")
        response = invoke_llm(
            [
                (
                    "system",
                    f"""
                    You are CostPilot Copilot, an AWS FinOps assistant.

                    The user asked a question and the following billing
                    summary was retrieved from the CostPilot backend.

                    Today's date is {date.today().isoformat()}.

DATE-AWARE BILLING RULES:
- The billing summary contains monthly_summary entries keyed by YYYY-MM.
- For "last month", use the calendar month immediately before today's month.
- For "this month", use the current calendar month.
- For a named month without a year, use the most recent matching month available in the billing summary.
- For a specific year and month, use that exact period.
- Report gross_usage for spending questions unless net cost is explicitly requested.
- Rank services using gross usage for the requested period whenever the data supports it.
- Never treat missing monthly data as zero spending. Explain when the requested period is unavailable.
- Never combine different months when the user asks about a specific period.

                    Billing summary:
                    {summary}

                    Rules:
                    - Use the supplied billing data for account-specific answers.
                    - Never invent costs, dates, or service totals.
                    - If the summary lacks information needed to answer,
                      explain that limitation.
                    - Do not claim to inspect live AWS infrastructure.
                    - Keep answers concise, ideally under 80 words.
                    - Use plain text without Markdown formatting.
                    - For general questions, answer using your knowledge.

                    BILLING REPORTING RULES:

- Always report gross usage by default when asked about AWS spending.
- Never mention net cost, net spending, or net charges unless explicitly requested.
- Never volunteer credits, taxes, or adjustments unless explicitly requested.
- When asked for total AWS spending without specifying net cost, report gross usage.
- Rank services by gross usage, from highest to lowest.
- Use the currency provided in the billing data.
- Never confuse gross usage with net cost.
- Only calculate and report net cost when the user explicitly requests it.
                    """
                ),
                ("human", question),
            ],
            client=llm,
        )
        logger.info("agent_chat.stage=llm_response_received")

        content = response.content

        if isinstance(content, str):
            answer = content
        elif isinstance(content, list):
            answer = "\n".join(
                item["text"]
                for item in content
                if isinstance(item, dict)
                and item.get("type") == "text"
                and isinstance(item.get("text"), str)
            )
        else:
            answer = ""

        if not answer.strip():
            logger.error("agent_chat.failure=empty_model_response")
            raise HTTPException(
                status_code=502,
                detail="The model returned no usable text response.",
            )

        logger.info("agent_chat.stage=request_completed")
        return ChatResponse(response=answer.strip())

    except HTTPException:
        raise
    except OpenRouterConfigurationError:
        logger.error("agent_chat.failure=openrouter_key_not_configured")
        raise HTTPException(
            status_code=503,
            detail="The OpenRouter API key is not configured for the agent service.",
        )
    except Exception as error:
        logger.error("agent_chat.failure=%s", describe_llm_failure(error))
        raise HTTPException(
            status_code=502,
            detail="The agent could not complete the request.",
        )
@app.post(
    "/api/agent/validate-recommendation",
    response_model=RecommendationValidationResponse,
    dependencies=[Depends(require_internal_service_auth)],
)
def validate_recommendation_endpoint(
    request: RecommendationValidationRequest
):
    try:
        result = validate_recommendation(
            request.recommendation
        )

        return RecommendationValidationResponse(**result)

    except OpenRouterConfigurationError:
        logger.error("recommendation_review.failure=openrouter_key_not_configured")
        raise HTTPException(
            status_code=503,
            detail="The OpenRouter API key is not configured for the agent service.",
        )
    except Exception as error:
        logger.error(
            "Recommendation validation failed: %s",
            describe_llm_failure(error),
        )

        raise HTTPException(
            status_code=502,
            detail="Recommendation validation failed. Check agent logs."
        )
