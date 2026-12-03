import json
import logging
import os
import socket
import ssl
import sys
import time

from dotenv import dotenv_values, find_dotenv, load_dotenv
import httpx
import httpx2
from langchain_openai import ChatOpenAI

FREE_OPENROUTER_MODEL = "nvidia/nemotron-3.5-super-vl:free"
DEFAULT_OPENROUTER_MODEL = FREE_OPENROUTER_MODEL
DEFAULT_OPENROUTER_BASE_URL = "https://openrouter.ai/api/v1"
_CONFIG_VARIABLES = (
    "OPENROUTER_API_KEY",
    "OPENROUTER_MODEL",
    "OPENROUTER_BASE_URL",
)
_PROCESS_ENV_AT_LOAD = {name: name in os.environ for name in _CONFIG_VARIABLES}
_DOTENV_PATH = find_dotenv(usecwd=False)
_DOTENV_VALUES = dotenv_values(_DOTENV_PATH) if _DOTENV_PATH else {}
# Search relative to this module, not the shell's working directory. Existing
# process environment variables take precedence, matching python-dotenv's default.
load_dotenv(dotenv_path=_DOTENV_PATH or None, override=False)

api_key = os.getenv("OPENROUTER_API_KEY")
model_name = os.getenv("OPENROUTER_MODEL", DEFAULT_OPENROUTER_MODEL)
configured_base_url = os.getenv("OPENROUTER_BASE_URL", DEFAULT_OPENROUTER_BASE_URL)
base_url = configured_base_url.rstrip("/")

logger = logging.getLogger(__name__)
DNS_RETRY_DELAYS_SECONDS = (0.5, 1.0, 2.0, 4.0, 8.0)


def _validate_openrouter_configuration(
    configured_model: str,
    configured_base_url: str,
) -> None:
    if configured_model != FREE_OPENROUTER_MODEL:
        raise RuntimeError(
            "Only nvidia/nemotron-3.5-super-vl:free is enabled; "
            "set OPENROUTER_MODEL to that exact model ID."
        )
    if configured_base_url != DEFAULT_OPENROUTER_BASE_URL:
        raise RuntimeError(
            "OPENROUTER_BASE_URL must be https://openrouter.ai/api/v1."
        )


def build_llm(
    configured_api_key: str,
    configured_model: str,
    configured_base_url: str | None,
):
    """Build the configured OpenRouter client with bounded network timeouts."""
    return ChatOpenAI(
        model=configured_model,
        api_key=configured_api_key,
        base_url=configured_base_url,
        temperature=0.2,
        max_tokens=10000,
        # DNS retry is handled below so only failures known to occur before a
        # request reaches OpenRouter are retried.
        max_retries=0,
        timeout=httpx2.Timeout(
            connect=10.0,
            read=105.0,
            write=20.0,
            pool=10.0,
        ),
        reasoning={"effort": "low"},
    )


llm = None
if __name__ != "__main__":
    _validate_openrouter_configuration(model_name, configured_base_url)
    if api_key and api_key.strip():
        llm = build_llm(api_key, FREE_OPENROUTER_MODEL, DEFAULT_OPENROUTER_BASE_URL)


class OpenRouterConfigurationError(RuntimeError):
    """Raised when inference is requested without an OpenRouter API key."""


def _config_source(name: str, defaulted: bool = False) -> str:
    if _PROCESS_ENV_AT_LOAD[name]:
        return "process environment"
    if _DOTENV_VALUES.get(name) is not None:
        return _DOTENV_PATH
    return "default" if defaulted else "missing"


def openrouter_config_diagnostic() -> dict:
    """Return configuration metadata only; never return secret material."""
    key = api_key
    key_value = key or ""
    has_outer_quote_characters = (
        len(key_value) >= 2
        and key_value[0] in {"'", '"'}
        and key_value[-1] == key_value[0]
    )
    return {
        "dotenv_path": _DOTENV_PATH or None,
        "api_key": {
            "exists": key is not None,
            "empty": not key or not key.strip(),
            "has_leading_or_trailing_whitespace": bool(key) and key != key.strip(),
            "character_length": len(key_value),
            "has_expected_openrouter_prefix": key_value.startswith("sk-or-v1-"),
            "contains_outer_quote_characters": has_outer_quote_characters,
            "source": _config_source("OPENROUTER_API_KEY"),
        },
        "model": {
            "value": model_name,
            "matches_expected": model_name == DEFAULT_OPENROUTER_MODEL,
            "source": _config_source(
                "OPENROUTER_MODEL", defaulted=True
            ),
        },
        "base_url": {
            "value": base_url,
            "matches_expected_exactly": configured_base_url == DEFAULT_OPENROUTER_BASE_URL,
            "source": _config_source(
                "OPENROUTER_BASE_URL", defaulted=True
            ),
        },
    }


def test_openrouter_authentication() -> dict:
    """Make one bounded, non-inference request to validate OpenRouter auth."""
    if not api_key or not api_key.strip():
        return {
            "http_status": None,
            "authentication_succeeded": False,
            "error_category": "missing_key",
            "message": "No API key is loaded; no request was sent.",
        }

    try:
        response = httpx.get(
            f"{base_url}/key",
            headers={"Authorization": f"Bearer {api_key}"},
            timeout=httpx.Timeout(15.0, connect=5.0),
        )
        status = response.status_code
        if 200 <= status < 300:
            return {
                "http_status": status,
                "authentication_succeeded": True,
                "error_category": None,
                "message": "OpenRouter accepted the configured API key.",
            }
        category, message = _safe_status_result(status)
        return {
            "http_status": status,
            "authentication_succeeded": False,
            "error_category": category,
            "message": message,
        }
    except httpx.TimeoutException:
        category, message = "timeout", "The OpenRouter authentication check timed out."
    except httpx.HTTPError as error:
        category = "dns" if _is_name_resolution_error(error) else "connection"
        message = "The OpenRouter authentication endpoint could not be reached."
    except OSError:
        category, message = "connection", "The OpenRouter authentication endpoint could not be reached."

    return {
        "http_status": None,
        "authentication_succeeded": False,
        "error_category": category,
        "message": message,
    }


def _safe_status_result(status: int) -> tuple[str, str]:
    if status == 401:
        return "authentication", "OpenRouter rejected the configured API key."
    if status == 403:
        return "authorization", "OpenRouter denied access for the configured API key."
    if status == 429:
        return "rate_limit", "OpenRouter rate-limited the authentication check."
    if status >= 500:
        return "provider_error", "OpenRouter returned a provider error."
    return "http_error", "OpenRouter rejected the authentication check."


def _exception_chain(error: BaseException):
    current = error
    visited = set()
    while current is not None and id(current) not in visited:
        visited.add(id(current))
        yield current
        current = current.__cause__ or current.__context__


def _is_name_resolution_error(error: BaseException) -> bool:
    return any(
        isinstance(cause, socket.gaierror)
        or type(cause).__name__ in {"NameResolutionError", "DNSException"}
        for cause in _exception_chain(error)
    )


def invoke_llm(messages, client=None):
    """Retry only DNS lookup failures, with bounded exponential backoff.

    A DNS failure happens before an HTTP request can reach OpenRouter, so
    retrying this specific failure cannot duplicate a completed model request.
    Other connection, timeout, HTTP, and model errors are returned immediately.
    """
    configured_client = client if client is not None else llm
    if configured_client is None:
        raise OpenRouterConfigurationError(
            "OPENROUTER_API_KEY is required for model requests."
        )

    for attempt in range(len(DNS_RETRY_DELAYS_SECONDS) + 1):
        try:
            return configured_client.invoke(messages)
        except Exception as error:
            if (
                not _is_name_resolution_error(error)
                or attempt == len(DNS_RETRY_DELAYS_SECONDS)
            ):
                raise

            delay = DNS_RETRY_DELAYS_SECONDS[attempt]
            logger.warning(
                "OpenRouter name resolution failed; retrying (%d/%d).",
                attempt + 1,
                len(DNS_RETRY_DELAYS_SECONDS),
            )
            time.sleep(delay)


def describe_llm_failure(error: BaseException) -> str:
    """Return a safe diagnostic without exception messages or request data."""
    chain = list(_exception_chain(error))[:8]
    status_codes = [
        getattr(cause, "status_code", None)
        for cause in chain
        if isinstance(getattr(cause, "status_code", None), int)
    ]

    if any(isinstance(cause, socket.gaierror) for cause in chain):
        category = "dns"
    elif any(isinstance(cause, ssl.SSLError) for cause in chain):
        category = "tls"
    elif status_codes:
        status = status_codes[0]
        category = (
            "authentication" if status == 401
            else "access_denied" if status == 403
            else "credits_or_spend_limit" if status == 402
            else "rate_limit" if status == 429
            else "model_or_provider_unavailable" if status == 404
            else "invalid_request" if status == 400
            else "provider_error" if status >= 500
            else "http_error"
        )
    elif any(isinstance(cause, (TimeoutError,)) for cause in chain) or any(
        "timeout" in type(cause).__name__.lower() for cause in chain
    ):
        category = "timeout"
    elif any(
        marker in type(cause).__name__.lower()
        for cause in chain
        for marker in ("connection", "connecterror", "connecttimeout")
    ) or any(isinstance(cause, OSError) for cause in chain):
        category = "connection"
    else:
        category = "llm_error"

    cause_names = []
    for cause in chain:
        name = type(cause).__name__
        if isinstance(cause, socket.gaierror):
            name += f"(errno={cause.errno}"
            resolver_code = next(
                (
                    code_name
                    for code_name in (
                        "EAI_AGAIN",
                        "EAI_NONAME",
                        "EAI_FAIL",
                        "EAI_FAMILY",
                        "EAI_MEMORY",
                    )
                    if getattr(socket, code_name, None) == cause.errno
                ),
                None,
            )
            if resolver_code:
                name += f", {resolver_code}"
            name += ")"
        elif isinstance(getattr(cause, "status_code", None), int):
            name += f"(status={cause.status_code})"
        elif isinstance(getattr(cause, "errno", None), int):
            name += f"(errno={cause.errno})"
        cause_names.append(name)

    detail = " -> ".join(cause_names) or type(error).__name__
    return f"category={category} cause={detail}"[:500]


def test_llm_connection() -> str:
    """Send a simple test prompt to the configured OpenRouter model."""
    response = invoke_llm(
        "Reply with exactly this text: CostPilot LLM connection successful."
    )
    return str(response.content)


def _run_diagnostic_cli() -> int:
    if len(sys.argv) != 2 or sys.argv[1] not in {
        "--diagnose-config",
        "--test-openrouter-auth",
    }:
        print("Usage: python -m app.llm --diagnose-config | --test-openrouter-auth")
        return 2

    if sys.argv[1] == "--diagnose-config":
        result = openrouter_config_diagnostic()
    else:
        result = test_openrouter_authentication()

    print(json.dumps(result, sort_keys=True))
    return 0


if __name__ == "__main__":
    raise SystemExit(_run_diagnostic_cli())
