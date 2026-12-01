from decimal import Decimal, InvalidOperation
from typing import TypedDict
from langgraph.graph import END, START, StateGraph


from app.llm import invoke_llm


class AgentState(TypedDict):
    question: str
    analysis: str
    billing_records: list[dict]


def to_decimal(value) -> Decimal:
    """Convert a billing amount to Decimal safely."""
    if value is None:
        return Decimal("0")

    try:
        return Decimal(str(value))
    except (InvalidOperation, ValueError):
        return Decimal("0")


def calculate_cost_summary(records: list[dict]) -> dict:
    """
    Apply the same record-type calculation rules as Java CostQueryService.
    """
    gross_usage = Decimal("0")
    credits = Decimal("0")
    tax = Decimal("0")
    other_adjustments = Decimal("0")

    monthly_totals: dict[str, dict[str, Decimal]] = {}

    service_usage: dict[str, Decimal] = {}
    monthly_service_usage: dict[str, dict[str, Decimal]] = {}

    for record in records:
        cost = to_decimal(record.get("unblendedCost"))

        record_type = str(record.get("recordType") or "").strip()
        service_name = str(record.get("serviceName") or "Unknown").strip()
        billing_date = str(record.get("billingDate") or "")

        if billing_date:
            month = billing_date[:7]
            monthly_totals.setdefault(
                month,
                {
                    "gross_usage": Decimal("0"),
                    "credits": Decimal("0"),
                    "tax": Decimal("0"),
                    "other_adjustments": Decimal("0"),
                },
            )
            monthly = monthly_totals[month]
        else:
            monthly = None

        if record_type.lower() == "usage":
            if cost > 0:
                gross_usage += cost
                service_usage[service_name] = (
                    service_usage.get(service_name, Decimal("0")) + cost
                )

                if monthly is not None:
                    monthly["gross_usage"] += cost

                    monthly_service_usage.setdefault(month, {})
                    monthly_service_usage[month][service_name] = (
                        monthly_service_usage[month].get(
                            service_name, Decimal("0")
                        ) + cost
                    )

            elif cost < 0:
                other_adjustments += cost

                if monthly is not None:
                    monthly["other_adjustments"] += cost

        elif record_type.lower() == "credit":
            credits += abs(cost)

            if monthly is not None:
                monthly["credits"] += abs(cost)

        elif record_type.lower() == "tax":
            tax += cost

            if monthly is not None:
                monthly["tax"] += cost

        else:
            other_adjustments += cost

            if monthly is not None:
                monthly["other_adjustments"] += cost

    net_cost = gross_usage - credits + tax + other_adjustments

    monthly_summary = {}

    for month, amounts in sorted(monthly_totals.items()):
        monthly_net = (
            amounts["gross_usage"]
            - amounts["credits"]
            + amounts["tax"]
            + amounts["other_adjustments"]
        )

        monthly_summary[month] = {
            key: str(value)
            for key, value in amounts.items()
        }
        monthly_summary[month]["net_cost"] = str(monthly_net)

    largest_services = sorted(
        service_usage.items(),
        key=lambda item: item[1],
        reverse=True,
    )

    return {
        "record_count": len(records),
        "currency": next(
            (
                str(record["currency"])
                for record in records
                if record.get("currency")
            ),
            "USD",
        ),
        "gross_usage": str(gross_usage),
        "credits": str(credits),
        "tax": str(tax),
        "other_adjustments": str(other_adjustments),
        "net_cost": str(net_cost),
        "monthly_summary": monthly_summary,
        "service_usage": [
            {
                "service": service,
                "gross_usage": str(amount),
            }
            for service, amount in largest_services[:10]
        ],
        "monthly_service_usage": {
            month: [
                {
                    "service": service,
                    "gross_usage": str(amount),
                }
                for service, amount in sorted(
                    services.items(),
                    key=lambda item: item[1],
                    reverse=True,
                )[:10]
            ]
            for month, services in sorted(monthly_service_usage.items())
        },
    }


def analyze_request(state: AgentState) -> dict:
    """Analyze billing context already authorized and supplied by Spring."""

    records = state["billing_records"]
    summary = calculate_cost_summary(records)

    response = invoke_llm(
        [
            (
                "system",
                """
You are the AI assistant for CostPilot, an AWS FinOps platform.

You have been provided with billing records supplied by the authenticated
CostPilot Spring backend and a summary calculated using the same rules as
its CostQueryService.

Important rules:
- Treat the supplied billing records and calculated summary as your
  only verified cost data.
- Never invent AWS costs, resource details, or metrics.
- All monetary amounts are in the currency specified in the summary.
- Gross usage includes positive records whose recordType is Usage.
- Credits are reported as positive magnitudes and are subtracted from
  gross usage.
- Tax is added to net cost.
- Negative Usage records and other record types are included in
  other_adjustments.
- Net cost = gross usage - credits + tax + other_adjustments.
- Distinguish gross usage from net cost.
- Explain that credits can make net cost much smaller than gross usage.
- If records are missing, incomplete, or insufficient, say so.
- Do not claim that the database inventory represents live AWS state.
- Recommend safe, reversible optimizations.
- Never execute infrastructure-changing operations.
- Do not claim a cost saving unless the data supports the estimate.

Use the monthly summary for month-to-month comparisons.
Use service_usage to identify the largest recorded positive usage charges.
Answer the user's question directly and explain the relevant figures.
""",
            ),
            (
                "human",
                f"""
User question:
{state["question"]}

Verified billing summary calculated from the CostPilot backend:
{summary}
""",
            ),
        ]
    )

    content = response.content

    if isinstance(content, str):
        analysis = content

    elif isinstance(content, list):
        text_parts = [
            item["text"]
            for item in content
            if isinstance(item, dict)
            and item.get("type") == "text"
            and isinstance(item.get("text"), str)
        ]
        analysis = "\n".join(text_parts)

    else:
        analysis = ""

    if not analysis.strip():
        raise ValueError("The LLM returned no final text response.")

    return {"analysis": analysis.strip()}


builder = StateGraph(AgentState)

builder.add_node("analyze_request", analyze_request)

builder.add_edge(START, "analyze_request")
builder.add_edge("analyze_request", END)

costpilot_graph = builder.compile()
