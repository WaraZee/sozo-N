"""公式SDKを実際に使用するが、HTTPはMockTransportで外部送信しない。"""
from importlib import metadata
import json
import io
from contextlib import redirect_stdout
import unittest
from unittest.mock import patch

from .study_assistant import MODEL, SDK_VERSION, StudyAssistant, check_model


class GoogleSDKTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        try:
            if metadata.version("google-genai") != SDK_VERSION:
                raise unittest.SkipTest("fixed SDK not installed")
        except metadata.PackageNotFoundError:
            raise unittest.SkipTest("optional SDK not installed")

    def run_with_transport(self, handler, body=None):
        from google import genai
        import httpx
        real_client = genai.Client
        def make_client(**kwargs):
            kwargs["http_options"].httpx_client = httpx.Client(transport=httpx.MockTransport(handler))
            return real_client(**kwargs)
        with patch.object(genai, "Client", side_effect=make_client):
            return StudyAssistant(api_key="offline-test-only", free_tier_confirmed=True).ask(
                body if body is not None else {"question": "微分とは？"})

    def test_followup_sends_prior_turns_as_user_and_model_contents(self):
        import httpx

        def handler(request):
            contents = json.loads(request.content)["contents"]
            self.assertEqual(["user", "model", "user"], [item["role"] for item in contents])
            self.assertEqual(["微分とは？", "変化率です。", "例を挙げて"],
                             [item["parts"][0]["text"] for item in contents])
            return httpx.Response(200, json={"candidates": [{"content": {
                "role": "model", "parts": [{"text": "位置を微分すると速度です。"}]}}]})

        status, result = self.run_with_transport(handler, {"question": "例を挙げて", "history": [
            {"question": "微分とは？", "answer": "変化率です。"},
        ]})
        self.assertEqual((200, "位置を微分すると速度です。"), (status, result["answer"]))

    def test_official_sdk_request_and_japanese_response(self):
        import httpx
        def handler(request):
            self.assertEqual("generativelanguage.googleapis.com", request.url.host)
            self.assertIn(MODEL, request.url.path)
            body = json.loads(request.content)
            self.assertIn("日本語", str(body))
            self.assertNotIn("tools", body)
            return httpx.Response(200, json={"candidates": [{"content": {"role": "model", "parts": [{"text": "微分は変化率を求める方法です。"}]}, "finishReason": "STOP"}]})
        code, body = self.run_with_transport(handler)
        self.assertEqual(200, code)
        self.assertEqual("gemini", body["mode"])
        self.assertIn("変化率", body["answer"])

    def test_sdk_quota_error_is_not_retried(self):
        import httpx
        calls = []
        def handler(request):
            calls.append(request)
            return httpx.Response(429, json={"error": {"code": 429, "message": "offline quota", "status": "RESOURCE_EXHAUSTED"}})
        code, body = self.run_with_transport(handler)
        self.assertEqual(429, code)
        self.assertEqual("quota_exceeded", body["code"])
        self.assertEqual(1, len(calls))

    def test_sdk_permission_failure_exposes_only_safe_diagnostics(self):
        import httpx
        from unittest.mock import Mock

        handler = Mock(return_value=httpx.Response(403, json={"error": {
            "code": 403, "status": "PERMISSION_DENIED", "message": "offline-test-only",
            "details": [{"@type": "type.googleapis.com/google.rpc.ErrorInfo",
                         "reason": "FREE_TIER_VERIFICATION_REQUIRED",
                         "metadata": {"key": "offline-test-only"}}],
        }}))
        with self.assertLogs("pi_server.study_assistant", level="WARNING") as logs:
            code, body = self.run_with_transport(handler)
        self.assertEqual(502, code)
        self.assertEqual({"exception": "ClientError", "google_http": 403,
                          "google_status": "PERMISSION_DENIED",
                          "google_reason": "FREE_TIER_VERIFICATION_REQUIRED"}, body["diagnostics"])
        self.assertNotIn("offline-test-only", str(body) + str(logs.output))
        handler.assert_called_once()

    def test_model_diagnostics_use_single_documented_get_and_redact_400(self):
        from google import genai
        import httpx

        real_client = genai.Client
        for list_models in (False, True):
            with self.subTest(list_models=list_models):
                paths = []

                def handler(request):
                    self.assertEqual("GET", request.method)
                    self.assertEqual("generativelanguage.googleapis.com", request.url.host)
                    paths.append(request.url.path)
                    if list_models:
                        return httpx.Response(200, json={"models": [{
                            "name": "models/" + MODEL, "supportedGenerationMethods": ["generateContent"],
                        }], "nextPageToken": "unused"})
                    return httpx.Response(400, json={"error": {
                        "code": 400, "status": "INVALID_ARGUMENT",
                        "message": "API key not valid. offline-test-key",
                    }})

                def make_client(**kwargs):
                    kwargs["http_options"].httpx_client = httpx.Client(transport=httpx.MockTransport(handler))
                    return real_client(**kwargs)

                with patch.object(genai, "Client", side_effect=make_client), patch.dict(
                    "os.environ", {"GEMINI_API_KEY": " offline-test-key ",
                                   "FOCUSGUARD_GEMINI_FREE_TIER_CONFIRMED": "1"}
                ), redirect_stdout(io.StringIO()) as output:
                    result = check_model(list_models=list_models)
                self.assertEqual(0 if list_models else 1, result)
                self.assertEqual(["/v1beta/models" + ("" if list_models else "/" + MODEL)], paths)
                self.assertIn("outer_whitespace_trimmed=True", output.getvalue())
                self.assertIn("generateContent=True" if list_models else "invalid_api_key", output.getvalue())
                self.assertNotIn("offline-test-key", output.getvalue())


if __name__ == "__main__":
    unittest.main()
