import io
import json
import socket
import unittest
from contextlib import redirect_stdout
from types import SimpleNamespace
from unittest.mock import Mock, call, patch

import httpx
import httpx2

from app.llm import (
    DNS_RETRY_DELAYS_SECONDS,
    FREE_OPENROUTER_MODEL,
    OpenRouterConfigurationError,
    _validate_openrouter_configuration,
    build_llm,
    describe_llm_failure,
    invoke_llm,
    llm,
    openrouter_config_diagnostic,
    test_openrouter_authentication as run_safe_openrouter_auth_check,
)


class LlmNetworkResilienceTests(unittest.TestCase):
    def test_client_uses_bounded_timeout_and_explicit_dns_retry_policy(self):
        with patch("app.llm.ChatOpenAI") as chat_openai:
            build_llm("test-key", "test-model", "https://openrouter.example/v1")

        options = chat_openai.call_args.kwargs
        timeout = options["timeout"]
        self.assertEqual(0, options["max_retries"])
        self.assertEqual({"effort": "low"}, options["reasoning"])
        self.assertIsInstance(timeout, httpx2.Timeout)
        self.assertEqual(10.0, timeout.connect)
        self.assertEqual(105.0, timeout.read)
        self.assertEqual(20.0, timeout.write)
        self.assertEqual(10.0, timeout.pool)

    def test_configured_client_is_not_relying_on_sdk_retry_defaults(self):
        self.assertEqual(0, llm.max_retries)

    def test_configuration_diagnostic_contains_only_safe_key_metadata(self):
        synthetic_key = "sk-or-v1-synthetic-diagnostic-secret"
        with patch("app.llm.api_key", synthetic_key), patch(
            "app.llm.model_name", FREE_OPENROUTER_MODEL
        ), patch("app.llm.base_url", "https://openrouter.ai/api/v1"):
            diagnostic = openrouter_config_diagnostic()

        self.assertTrue(diagnostic["api_key"]["exists"])
        self.assertFalse(diagnostic["api_key"]["empty"])
        self.assertFalse(
            diagnostic["api_key"]["has_leading_or_trailing_whitespace"]
        )
        self.assertEqual(len(synthetic_key), diagnostic["api_key"]["character_length"])
        self.assertTrue(diagnostic["api_key"]["has_expected_openrouter_prefix"])
        self.assertEqual(FREE_OPENROUTER_MODEL, diagnostic["model"]["value"])
        self.assertTrue(diagnostic["base_url"]["matches_expected_exactly"])
        self.assertNotIn(synthetic_key, json.dumps(diagnostic))

    def test_configuration_diagnostic_marks_whitespace_only_key_empty(self):
        with patch("app.llm.api_key", "   "):
            diagnostic = openrouter_config_diagnostic()

        self.assertTrue(diagnostic["api_key"]["exists"])
        self.assertTrue(diagnostic["api_key"]["empty"])
        self.assertTrue(
            diagnostic["api_key"]["has_leading_or_trailing_whitespace"]
        )

    def test_safe_auth_check_maps_401_without_exposing_key_or_body(self):
        synthetic_key = "sk-or-v1-synthetic-auth-secret"
        response = SimpleNamespace(status_code=401, text=synthetic_key)
        with patch("app.llm.api_key", synthetic_key), patch(
            "app.llm.httpx.get", return_value=response
        ) as request:
            result = run_safe_openrouter_auth_check()

        request.assert_called_once()
        self.assertEqual(401, result["http_status"])
        self.assertFalse(result["authentication_succeeded"])
        self.assertEqual("authentication", result["error_category"])
        self.assertNotIn(synthetic_key, json.dumps(result))

    def test_safe_auth_check_reports_403_as_authorization_denial(self):
        with patch("app.llm.api_key", "sk-or-v1-synthetic-auth-secret"), patch(
            "app.llm.httpx.get", return_value=SimpleNamespace(status_code=403)
        ):
            result = run_safe_openrouter_auth_check()

        self.assertEqual(403, result["http_status"])
        self.assertEqual("authorization", result["error_category"])

    def test_safe_auth_check_reports_success_without_reading_key_response(self):
        response = SimpleNamespace(status_code=200, text='{"data":{"label":"sensitive"}}')
        with patch("app.llm.api_key", "sk-or-v1-synthetic-auth-secret"), patch(
            "app.llm.httpx.get", return_value=response
        ) as request:
            result = run_safe_openrouter_auth_check()

        request.assert_called_once()
        self.assertEqual(200, result["http_status"])
        self.assertTrue(result["authentication_succeeded"])
        self.assertNotIn("sensitive", json.dumps(result))

    def test_transient_name_resolution_errors_retry_with_backoff(self):
        client = SimpleNamespace(invoke=Mock())
        client.invoke.side_effect = [
            self._wrapped_dns_error(),
            self._wrapped_dns_error(),
            SimpleNamespace(content="synthetic success"),
        ]

        with patch("app.llm.time.sleep") as sleep:
            result = invoke_llm("synthetic prompt", client=client)

        self.assertEqual("synthetic success", result.content)
        self.assertEqual(3, client.invoke.call_count)
        sleep.assert_has_calls(
            [
                call(DNS_RETRY_DELAYS_SECONDS[0]),
                call(DNS_RETRY_DELAYS_SECONDS[1]),
            ]
        )

    def test_non_dns_failure_is_not_retried(self):
        client = SimpleNamespace(invoke=Mock(side_effect=RuntimeError("synthetic failure")))

        with patch("app.llm.time.sleep") as sleep:
            with self.assertRaisesRegex(RuntimeError, "synthetic failure"):
                invoke_llm("synthetic prompt", client=client)

        self.assertEqual(1, client.invoke.call_count)
        sleep.assert_not_called()

    def test_paid_model_override_is_rejected(self):
        with self.assertRaisesRegex(RuntimeError, "Only .*:free is enabled"):
            _validate_openrouter_configuration(
                "nvidia/nemotron-3.5-super-vl",
                "https://openrouter.ai/api/v1",
            )

    def test_non_openrouter_endpoint_is_rejected(self):
        with self.assertRaisesRegex(RuntimeError, "OPENROUTER_BASE_URL"):
            _validate_openrouter_configuration(
                FREE_OPENROUTER_MODEL,
                "https://example.invalid/v1",
            )

    def test_inference_without_key_is_a_configuration_error(self):
        with patch("app.llm.llm", None):
            with self.assertRaises(OpenRouterConfigurationError):
                invoke_llm("synthetic prompt")

    def test_failure_diagnostic_reports_dns_cause_without_exception_message(self):
        error = self._wrapped_dns_error()
        diagnostic = describe_llm_failure(error)

        self.assertIn("category=dns", diagnostic)
        self.assertIn("gaierror(errno=", diagnostic)
        self.assertNotIn("synthetic private message", diagnostic)

    def test_recommendation_validation_uses_shared_retry_wrapper_without_printing(self):
        from app.recommendation_validator import validate_recommendation

        valid_response = {
            "validation_status": "NEEDS_MORE_EVIDENCE",
            "technically_valid": False,
            "confidence_adjustment": 0.0,
            "reasoning": "Synthetic test response.",
            "missing_evidence": ["memory metrics"],
            "suggested_action": "Collect more evidence.",
            "safety_concerns": [],
        }
        output = io.StringIO()
        with patch(
            "app.recommendation_validator.invoke_llm",
            return_value=SimpleNamespace(content=json.dumps(valid_response)),
        ) as invoke:
            with redirect_stdout(output):
                result = validate_recommendation({"synthetic": "recommendation"})

        self.assertEqual(valid_response, result)
        self.assertEqual("", output.getvalue())
        invoke.assert_called_once()

    @staticmethod
    def _wrapped_dns_error():
        try:
            raise socket.gaierror(socket.EAI_AGAIN, "synthetic private message")
        except socket.gaierror as cause:
            try:
                raise RuntimeError("synthetic private message") from cause
            except RuntimeError as wrapped:
                return wrapped


if __name__ == "__main__":
    unittest.main()
