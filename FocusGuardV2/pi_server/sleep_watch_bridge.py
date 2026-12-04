"""Optional motor adapter for sozo-N/sleep_watch on the same Raspberry Pi."""

import http.client
import json
import os
import threading
import time
import uuid


class FocusGuardBell:
    def __init__(self):
        self._token = os.environ.get("FOCUSGUARD_TOKEN", "")
        if not 16 <= len(self._token) <= 256 or not all(33 <= ord(c) <= 126 for c in self._token):
            raise SystemExit("FocusGuardの既存認証トークンを設定してください")
        self._worker = None
        self._cancel = None

    def start(self):
        if self._worker is not None and self._worker.is_alive():
            return
        self._cancel = threading.Event()
        self._worker = threading.Thread(target=self._run, args=(self._cancel,), daemon=True)
        self._worker.start()

    def stop(self):
        if self._worker is not None:
            self._cancel.set()
            self._worker.join(timeout=2.5)

    def _send(self, event_id, action, sequence):
        connection = http.client.HTTPConnection("127.0.0.1", 8000, timeout=1)
        try:
            connection.request(
                "POST", "/alarm/sleep/session",
                json.dumps({
                    "event_id": event_id,
                    "action": action,
                    "sequence": sequence,
                    "created_at_ms": time.time_ns() // 1_000_000,
                }),
                {"Authorization": "Bearer " + self._token, "Content-Type": "application/json"},
            )
            with connection.getresponse() as response:
                return response.status
        except (OSError, http.client.HTTPException):
            return None
        finally:
            connection.close()

    def _run(self, cancel):
        if cancel.is_set():
            return
        event_id = str(uuid.uuid4())
        sequence = 0
        status = self._send(event_id, "start", sequence)
        if status == 409:
            print("居眠り警報を開始できませんでした (HTTP 409)", flush=True)
            return
        if status not in (200, None):
            print(f"ベルの開始を受け付けませんでした (HTTP {status})", flush=True)
            return
        try:
            if status is None:
                print("ベルの開始応答を受信できませんでした", flush=True)
                return
            while not cancel.wait(1):
                sequence += 1
                if self._send(event_id, "heartbeat", sequence) != 200:
                    print("ベルの更新を終了します", flush=True)
                    return
        finally:
            self._send(event_id, "stop", sequence + 1)
