import threading
import unittest
from unittest.mock import Mock

from .study_assistant import MODEL, StudyAssistant


class AssistantTest(unittest.TestCase):
    def test_missing_key_returns_explicit_japanese_mock_without_sdk(self):
        generate = Mock(side_effect=AssertionError("no API call"))
        code, body = StudyAssistant(generator=generate).ask({"question": "微分とは？"})
        self.assertEqual(200, code)
        self.assertEqual("mock", body["mode"])
        self.assertIn("モック回答", body["answer"])
        generate.assert_not_called()

    def test_real_call_requires_free_project_confirmation(self):
        generate = Mock(side_effect=AssertionError("no API call"))
        assistant = StudyAssistant(api_key="test-only", generator=generate)
        self.assertEqual(503, assistant.ask({"question": "質問"})[0])
        generate.assert_not_called()

    def test_input_validation_and_fixed_model(self):
        assistant = StudyAssistant(api_key="test-only", free_tier_confirmed=True,
                                   generator=lambda key, text: "日本語の説明です。")
        for body in (None, {}, {"question": 1}, {"question": " "}, {"question": "字" * 1001}):
            self.assertEqual(400, assistant.ask(body)[0])
        code, body = assistant.ask({"question": "質問", "model": "paid-model"})
        self.assertEqual((200, MODEL), (code, body["model"]))

    def test_quota_limit_latches_without_retry_or_secret_disclosure(self):
        class QuotaError(Exception):
            code = 429
        generate = Mock(side_effect=QuotaError("private-key-value"))
        assistant = StudyAssistant(api_key="private-key-value", free_tier_confirmed=True, generator=generate)
        for _ in range(2):
            code, body = assistant.ask({"question": "質問"})
            self.assertEqual(429, code)
            self.assertNotIn("private-key-value", str(body))
        self.assertEqual(1, generate.call_count)

    def test_timeout_and_unavailable_errors_do_not_disclose_details(self):
        for error, expected in ((TimeoutError("secret"), 504), (ImportError("secret"), 503),
                                (RuntimeError("secret"), 502)):
            assistant = StudyAssistant(api_key="secret", free_tier_confirmed=True,
                                       generator=Mock(side_effect=error))
            code, body = assistant.ask({"question": "質問"})
            self.assertEqual(expected, code)
            self.assertNotIn("secret", str(body))

    def test_concurrent_ask_is_rejected_without_queue(self):
        entered, release = threading.Event(), threading.Event()
        def generate(key, question):
            entered.set()
            release.wait(2)
            return "説明です。"
        assistant = StudyAssistant(api_key="test-only", free_tier_confirmed=True, generator=generate)
        worker = threading.Thread(target=lambda: assistant.ask({"question": "最初"}))
        worker.start()
        try:
            self.assertTrue(entered.wait(1))
            self.assertEqual(503, assistant.ask({"question": "次"})[0])
        finally:
            release.set()
            worker.join(2)


if __name__ == "__main__":
    unittest.main()
