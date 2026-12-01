import os
import socket
import unittest
from types import SimpleNamespace
from unittest.mock import Mock, patch

from fastapi.testclient import TestClient

from app.main import app


SECRET_ENV = "COSTPILOT_AGENT_SERVICE_SECRET"
SECRET_HEADER = "X-CostPilot-Agent-Secret"
TEST_SERVICE_SECRET = "unit-test-secret-0123456789abcdef"


class InternalAgentAuthTests(unittest.TestCase):
    def setUp(self):
        self.secret_patch = patch.dict(os.environ, {SECRET_ENV: TEST_SERVICE_SECRET})
        self.secret_patch.start()
        self.client = TestClient(app)

    def tearDown(self):
        self.client.close()
        self.secret_patch.stop()

    def test_missing_config_fails_closed(self):
        with patch.dict(os.environ, {SECRET_ENV: ""}):
            response = self.client.post(
                "/api/agent/chat",
                json={"message": "Summarize costs", "billingRecords": []},
            )
        self.assertEqual(503, response.status_code)

    def test_missing_and_incorrect_secrets_are_rejected(self):
        payload = {"message": "Summarize costs", "billingRecords": []}
        missing = self.client.post("/api/agent/chat", json=payload)
        incorrect = self.client.post(
            "/api/agent/chat",
            json=payload,
            headers={SECRET_HEADER: "wrong-secret"},
        )
        self.assertEqual(401, missing.status_code)
        self.assertEqual(403, incorrect.status_code)

    def test_health_is_available_when_openrouter_key_is_not_configured(self):
        with patch("app.main.llm", None):
            response = self.client.get("/health")

        self.assertEqual(200, response.status_code)
        self.assertFalse(response.json()["llm_configured"])
        self.assertEqual(
            "nvidia/nemotron-3.5-super-vl:free",
            response.json()["model"],
        )

    def test_authenticated_chat_reports_missing_model_key_as_service_unavailable(self):
        with patch("app.main.llm", None), patch("app.llm.llm", None):
            response = self.client.post(
                "/api/agent/chat",
                json={"message": "Summarize costs", "billingRecords": []},
                headers={SECRET_HEADER: TEST_SERVICE_SECRET},
            )

        self.assertEqual(503, response.status_code)
        self.assertNotIn("sk-or-", response.text)

    def test_all_agent_routes_reject_missing_internal_auth(self):
        requests = [
            ("/api/agent/chat", {"message": "Summarize costs", "billingRecords": []}),
            ("/api/agent/analyze", {"question": "Summarize costs", "billingRecords": []}),
            ("/api/agent/validate-recommendation", {"recommendation": {}}),
        ]
        for route, payload in requests:
            with self.subTest(route=route):
                response = self.client.post(route, json=payload)
                self.assertEqual(401, response.status_code)

    def test_valid_service_secret_allows_chat_with_supplied_billing_context(self):
        payload = {
            "message": "Summarize costs",
            "billingRecords": [
                {
                    "billingDate": "2026-11-01",
                    "serviceName": "Amazon EC2",
                    "unblendedCost": "12.50",
                    "currency": "USD",
                    "recordType": "Usage",
                }
            ],
        }
        fake_llm = SimpleNamespace(invoke=Mock(return_value=SimpleNamespace(content="Costs summarized.")))
        with patch("app.main.llm", fake_llm):
            with self.assertLogs("app.main", level="INFO") as captured:
                response = self.client.post(
                    "/api/agent/chat",
                    json=payload,
                    headers={SECRET_HEADER: TEST_SERVICE_SECRET},
                )

        self.assertEqual(200, response.status_code)
        self.assertEqual({"response": "Costs summarized."}, response.json())
        self.assertIn("Amazon EC2", fake_llm.invoke.call_args.args[0][0][1])
        log_output = "\n".join(captured.output)
        self.assertIn("agent_chat.stage=request_authenticated_and_accepted", log_output)
        self.assertIn("agent_chat.stage=llm_request_started", log_output)
        self.assertIn("agent_chat.stage=request_completed", log_output)
        self.assertNotIn("Summarize costs", log_output)
        self.assertNotIn("Amazon EC2", log_output)

    def test_model_failure_returns_generic_502_and_logs_sanitized_category(self):
        payload = {
            "message": "synthetic-private-prompt",
            "billingRecords": [],
        }
        fake_llm = SimpleNamespace(
            invoke=Mock(side_effect=self._wrapped_dns_error())
        )
        with patch("app.main.llm", fake_llm), patch("app.llm.time.sleep"):
            with self.assertLogs("app.main", level="ERROR") as captured:
                response = self.client.post(
                    "/api/agent/chat",
                    json=payload,
                    headers={SECRET_HEADER: TEST_SERVICE_SECRET},
                )

        self.assertEqual(502, response.status_code)
        self.assertNotIn("synthetic-private-prompt", response.text)
        log_output = "\n".join(captured.output)
        self.assertIn("agent_chat.failure=category=dns", log_output)
        self.assertNotIn("synthetic-private-prompt", log_output)
        self.assertNotIn(TEST_SERVICE_SECRET, log_output)

    @staticmethod
    def _wrapped_dns_error():
        try:
            raise socket.gaierror(socket.EAI_AGAIN, "synthetic resolver failure")
        except socket.gaierror as cause:
            try:
                raise RuntimeError("synthetic model failure") from cause
            except RuntimeError as wrapped:
                return wrapped


if __name__ == "__main__":
    unittest.main()
