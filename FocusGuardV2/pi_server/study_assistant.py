"""テキスト学習支援。ベル出力・音声I/O・課金操作から独立する。"""
import logging
import os
import threading
from importlib import metadata

MODEL = "gemini-3.5-flash-lite"
SDK_VERSION = "1.47.0"  # Google公式SDKのPython 3.9対応版。
API_VERSION = "v1beta"
MAX_QUESTION_CHARS = 1000
MAX_ANSWER_CHARS = 8000
MAX_HISTORY_TURNS = 3
LOGGER = logging.getLogger(__name__)
GOOGLE_STATUSES = frozenset({
    "INVALID_ARGUMENT", "FAILED_PRECONDITION", "UNAUTHENTICATED", "PERMISSION_DENIED",
    "NOT_FOUND", "RESOURCE_EXHAUSTED", "INTERNAL", "UNAVAILABLE", "DEADLINE_EXCEEDED",
    "CANCELLED", "UNKNOWN", "ALREADY_EXISTS", "ABORTED", "OUT_OF_RANGE",
    "UNIMPLEMENTED", "DATA_LOSS",
})
GOOGLE_REASONS = frozenset({
    "API_KEY_INVALID", "API_KEY_SERVICE_BLOCKED", "API_KEY_IP_ADDRESS_BLOCKED",
    "API_KEY_HTTP_REFERRER_BLOCKED", "SERVICE_DISABLED", "BILLING_DISABLED",
    "FREE_TIER_VERIFICATION_REQUIRED", "RATE_LIMIT_EXCEEDED", "QUOTA_EXCEEDED",
    "API_KEY_EXPIRED", "API_KEY_NOT_FOUND", "API_KEY_ANDROID_APP_BLOCKED",
    "API_KEY_IOS_APP_BLOCKED", "CONSUMER_INVALID", "PROJECT_INVALID",
    "ACCESS_TOKEN_SCOPE_INSUFFICIENT",
})
BAD_REQUEST_HINTS = {
    "api key not valid": "invalid_api_key",
    "api key is invalid": "invalid_api_key",
    "api key expired": "expired_api_key",
    "api key is missing": "missing_api_key",
    "api key must be provided": "missing_api_key",
    "not supported for this api version": "unsupported_api_version",
}


def _safe_diagnostics(error):
    fields = {"exception": type(error).__name__}
    code = getattr(error, "code", None)
    if type(code) is int and 400 <= code <= 599:
        fields["google_http"] = code
    payload = getattr(error, "details", None)
    payload = payload.get("error", payload) if isinstance(payload, dict) else {}
    payload = payload if isinstance(payload, dict) else {}
    for status in (getattr(error, "status", None), payload.get("status")):
        if isinstance(status, str) and status in GOOGLE_STATUSES:
            fields["google_status"] = status
            break
    details = payload.get("details")
    if isinstance(details, list):
        for item in details:
            if not isinstance(item, dict) or item.get("@type") != "type.googleapis.com/google.rpc.ErrorInfo":
                continue
            reason = item.get("reason")
            if isinstance(reason, str) and reason in GOOGLE_REASONS:
                fields["google_reason"] = reason
                break
    if fields.get("google_http") == 400 and "google_reason" not in fields:
        message = getattr(error, "message", None) or payload.get("message")
        if isinstance(message, str):
            for phrase, hint in BAD_REQUEST_HINTS.items():
                if phrase in message.casefold():
                    fields["hint"] = hint
                    break
    return fields


def _key_format(api_key):
    if not api_key:
        return "missing"
    if '"' in api_key or "'" in api_key:
        return "contains_quotes"
    if any(char.isspace() for char in api_key):
        return "contains_internal_whitespace"
    if any(not 33 <= ord(char) <= 126 for char in api_key):
        return "contains_non_ascii_or_control_characters"
    return "ok"


def _gemini_client(api_key: str):
    # キーなしの疑似モードではSDKも読み込まない。
    if metadata.version("google-genai") != SDK_VERSION:
        raise ImportError("install the pinned Google SDK")
    from google import genai
    from google.genai import types
    return genai.Client(
        api_key=api_key, vertexai=False,
        http_options=types.HttpOptions(
            base_url="https://generativelanguage.googleapis.com/",
            api_version=API_VERSION, timeout=15_000,
            retry_options=types.HttpRetryOptions(attempts=1),
        ),
    )


def generate_with_sdk(api_key: str, contents) -> str:
    from google.genai import types
    import httpx

    client = _gemini_client(api_key)
    try:
        response = client.models.generate_content(
            model=MODEL, contents=contents,
            config=types.GenerateContentConfig(
                system_instruction="あなたは学習を支援する家庭教師です。必ず日本語で、考え方を順序立てて簡潔に説明してください。不確かなことは明示してください。",
                max_output_tokens=1024, temperature=0.3,
                response_mime_type="text/plain",
                # 検索・ツール・キャッシュ・音声等の追加機能は使わない。
                automatic_function_calling=types.AutomaticFunctionCallingConfig(disable=True),
            ),
        )
        return response.text or ""
    except httpx.TimeoutException:
        raise TimeoutError("Gemini request timed out") from None
    finally:
        client.close()


class StudyAssistant:
    def __init__(self, api_key="", free_tier_confirmed=False, generator=None):
        self._api_key = api_key.strip()
        self._free_tier_confirmed = free_tier_confirmed
        self._generate = generator or generate_with_sdk
        self._lock = threading.Lock()
        self._quota_exhausted = False

    @classmethod
    def from_environment(cls):
        assistant = cls(os.environ.get("GEMINI_API_KEY", ""),
                        os.environ.get("FOCUSGUARD_GEMINI_FREE_TIER_CONFIRMED") == "1")
        LOGGER.info("Gemini configuration: key_present=%s free_tier_confirmed=%s model=%s",
                    bool(assistant._api_key), assistant._free_tier_confirmed, MODEL)
        return assistant

    def ask(self, body):
        if not isinstance(body, dict) or not isinstance(body.get("question"), str):
            return self._error(400, "invalid_question", "questionに質問文を指定してください。")
        question = body["question"].strip()
        if not question or len(question) > MAX_QUESTION_CHARS:
            return self._error(400, "invalid_question", "質問は1〜1000文字にしてください。")
        history = body.get("history", [])
        if not isinstance(history, list) or len(history) > MAX_HISTORY_TURNS:
            return self._error(400, "invalid_history", "会話履歴は3往復まで指定できます。")
        contents = question
        if history:
            contents = []
            for turn in history:
                if not isinstance(turn, dict):
                    return self._error(400, "invalid_history", "会話履歴の形式が正しくありません。")
                for field, role, limit in (("question", "user", MAX_QUESTION_CHARS),
                                           ("answer", "model", MAX_ANSWER_CHARS)):
                    value = turn.get(field)
                    if not isinstance(value, str) or len(value) > limit or not value.strip():
                        return self._error(400, "invalid_history", "会話履歴の内容が正しくありません。")
                    contents.append({"role": role, "parts": [{"text": value}]})
            contents.append({"role": "user", "parts": [{"text": question}]})
        if not self._api_key:
            return 200, {"mode": "mock", "model": None,
                "answer": "【モック回答】APIキーが未設定です。質問「%s」を受け付けました。実APIでは、定義・考え方・具体例の順に日本語で説明します。" % question}
        if not self._free_tier_confirmed:
            return self._error(503, "free_tier_not_confirmed",
                "課金未設定のFree Tierプロジェクトであることを確認してください。確認設定なしではAPIを呼びません。")
        if not self._lock.acquire(blocking=False):
            return self._error(503, "ai_busy", "別の質問に回答中です。質問は待ち行列へ保存しません。")
        try:
            if self._quota_exhausted:
                return self._error(429, "quota_exceeded", "APIの利用上限に達しています。課金・自動再送は行いません。利用状況を確認後にサーバーを再起動してください。")
            try:
                answer = self._generate(self._api_key, contents)
            except Exception as error:
                # SDK例外にはURL・キー・質問が含まれ得る。本文やtracebackを記録しない。
                diagnostics = _safe_diagnostics(error)
                LOGGER.warning("Gemini request failed: model=%s diagnostics=%s", MODEL, diagnostics)
                if diagnostics.get("google_http") == 429:
                    self._quota_exhausted = True
                    return self._error(429, "quota_exceeded", "APIの利用上限に達しました。課金や有料モデルへの切替は行いません。", diagnostics)
                if isinstance(error, (ImportError, metadata.PackageNotFoundError)):
                    return self._error(503, "sdk_unavailable", "Python 3.9対応の固定SDKをrequirements-ai.txtからインストールしてください。", diagnostics)
                if isinstance(error, TimeoutError):
                    return self._error(504, "ai_timeout", "AIの応答がタイムアウトしました。自動再送は行いません。", diagnostics)
                return self._error(502, "ai_unavailable", "AIリクエストに失敗しました。", diagnostics)
            if not isinstance(answer, str) or not answer.strip():
                return self._error(502, "empty_answer", "回答を取得できませんでした。自動再送は行いません。")
            return 200, {"mode": "gemini", "model": MODEL, "answer": answer.strip()[:MAX_ANSWER_CHARS]}
        finally:
            self._lock.release()

    @staticmethod
    def _error(status, code, message, diagnostics=None):
        body = {"code": code, "error": message}
        if diagnostics:
            body["diagnostics"] = diagnostics
        return status, body


def check_model(*, list_models=False):
    """Read model metadata without making a generation request."""
    raw_key = os.environ.get("GEMINI_API_KEY", "")
    api_key = raw_key.strip()
    confirmed = os.environ.get("FOCUSGUARD_GEMINI_FREE_TIER_CONFIRMED") == "1"
    key_format = _key_format(api_key)
    print("key_present=%s free_tier_confirmed=%s outer_whitespace_trimmed=%s key_format=%s" %
          (bool(api_key), confirmed, raw_key != api_key, key_format))
    print("model=%s api_version=%s sdk_required=%s" % (MODEL, API_VERSION, SDK_VERSION))
    if key_format != "ok" or not confirmed:
        return 1
    try:
        with _gemini_client(api_key) as client:
            if list_models:
                # 一覧は先頭ページのみ。追加ページや生成リクエストを送らない。
                page = client.models.list(config={"page_size": 100})
                model = next((item for item in page.page if item.name == "models/" + MODEL), None)
                if model is None:
                    print("model_list=ok target_on_first_page=False")
                    return 1
                print("model_list=ok target_on_first_page=True")
            else:
                model = client.models.get(model=MODEL)
        supports_generation = "generateContent" in (model.supported_actions or [])
        print("model_metadata=ok generateContent=%s" % supports_generation)
        return 0 if supports_generation else 1
    except Exception as error:
        print(_safe_diagnostics(error))
        return 1


if __name__ == "__main__":
    import argparse

    parser = argparse.ArgumentParser(description="Check Gemini model metadata without generating text.")
    operation = parser.add_mutually_exclusive_group(required=True)
    operation.add_argument("--check-model", action="store_true")
    operation.add_argument("--list-models", action="store_true")
    args = parser.parse_args()
    raise SystemExit(check_model(list_models=args.list_models))
