"""主要HTTP動作を実際のループバック接続で確認する。GPIOは使用しない。"""
import concurrent.futures
import json
from email.message import Message
from pathlib import Path
import os
import secrets
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from unittest.mock import Mock, patch
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import uuid4

from .server import AlarmApplication, make_server
from .actuators import BuildHatActuator, MotorBusyError, MotorSettings
from .test_actuators import FakeHat, FakeMotor
from .study_assistant import StudyAssistant


class RecordingActuator:
    def __init__(self):
        self.calls = []

    def activate(self, event_id):
        self.calls.append(event_id)


class ServerTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.token = secrets.token_urlsafe(32)
        self.database = Path(self.temp.name) / "events.sqlite3"
        self.actuator = RecordingActuator()
        self.app = AlarmApplication(self.token, self.database, self.actuator, StudyAssistant())
        self.server = make_server("127.0.0.1", 0, self.app)
        self.worker = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.worker.start()

    def tearDown(self):
        if hasattr(self.app, "stop_warnings"):
            self.app.stop_warnings()
        self.server.shutdown()
        self.server.server_close()
        self.worker.join()
        self.temp.cleanup()

    def test_warning_timeout_and_stop_do_not_allow_late_restart(self):
        from unittest.mock import patch
        from .actuators import LogActuator

        self.app.actuator = LogActuator()
        self.app.allow_live_output = True
        path = "/alarm/session"
        event_id = str(uuid4())

        def send(action, sequence, authenticated=True):
            return self.request(path, {
                "event_id": event_id, "created_at_ms": time.time_ns() // 1_000_000,
                "action": action, "sequence": sequence,
            }, authenticated=authenticated)[0]

        self.assertEqual(401, send("start", 0, authenticated=False))
        with patch("pi_server.server.WARNING_LEASE_SECONDS", 0.4), self.assertLogs(level="INFO") as logs:
            self.assertEqual(200, send("start", 0))
            self.assertEqual(200, send("heartbeat", 1))
            self.assertEqual(409, send("heartbeat", 1))
            time.sleep(0.55)
            self.assertEqual(409, send("heartbeat", 2))
            self.assertEqual(409, send("start", 0))
            self.assertTrue(any("reason=timeout" in line for line in logs.output))
            event_id = str(uuid4())
            self.assertEqual(200, send("start", 0))
            self.assertEqual(200, send("stop", 1))
            self.assertEqual(409, send("heartbeat", 2))
            event_id = str(uuid4())
            self.assertEqual(200, send("stop", 1))
            self.assertEqual(409, send("start", 0))

    def request(self, path, body=None, authenticated=True):
        headers = {"Content-Type": "application/json"}
        if authenticated:
            headers["Authorization"] = "Bearer " + self.token
        data = None if body is None else json.dumps(body).encode()
        request = Request(f"http://127.0.0.1:{self.server.server_port}{path}", data=data, headers=headers)
        try:
            with urlopen(request, timeout=3) as response:
                return response.status, json.load(response)
        except HTTPError as error:
            with error:
                return error.code, json.load(error)

    def test_sleep_and_android_share_one_rotation_with_independent_expiry(self):
        motor = FakeMotor()
        self.app.actuator = BuildHatActuator(
            MotorSettings(min_voltage=7.2, max_voltage=8.8), enabled=True,
            devices=lambda: (FakeHat(), lambda: motor),
        )
        self.app.allow_live_output = True
        android, sleep = str(uuid4()), str(uuid4())

        def send(event_id, action, sequence=0):
            path = "/alarm/session" if event_id == android else "/alarm/sleep/session"
            return self.request(path, {"event_id": event_id, "action": action, "sequence": sequence,
                                       "created_at_ms": time.time_ns() // 1_000_000})[0]

        with patch("pi_server.server.WARNING_LEASE_SECONDS", 0.6):
            self.assertEqual(200, send(android, "start"))
            self.assertEqual(200, send(sleep, "start"))
            time.sleep(0.35)
            self.assertEqual(200, send(sleep, "heartbeat", 1))
            time.sleep(0.35)
            self.assertEqual(409, send(android, "heartbeat", 1))
            self.assertEqual(409, send(android, "start"))
            self.assertEqual(200, send(android, "stop", 2))
            self.assertEqual([20], motor.calls)
            self.assertEqual(0, motor.stops)
            self.assertEqual(200, send(sleep, "stop", 2))
            limit = time.monotonic() + 1
            while motor.stops == 0 and time.monotonic() < limit:
                time.sleep(0.02)
            self.assertEqual(1, motor.stops)

    def test_voltage_hold_keeps_http_available_and_requires_fresh_warning_after_rearm(self):
        hat, motor = FakeHat(), FakeMotor()
        hat.voltage = 8.82
        self.app.actuator = BuildHatActuator(
            MotorSettings(min_voltage=7.2, max_voltage=8.8), enabled=True,
            devices=lambda: (hat, lambda: motor),
        )
        self.app.allow_live_output = True
        event = dict(self.event(), action="start", sequence=0)
        code, body = self.request("/status")
        self.assertEqual(200, code)
        self.assertEqual("voltage_hold", body["actuator"]["protection"])
        self.assertEqual(503, self.request("/alarm/session", event)[0])
        self.assertEqual(401, self.request("/alarm/rearm", {}, authenticated=False)[0])
        self.assertEqual(409, self.request("/alarm/rearm", {})[0])
        hat.voltage = 8.7
        self.assertEqual(200, self.request("/alarm/rearm", {})[0])
        self.assertEqual(408, self.request("/alarm/session", event)[0])
        self.assertEqual([], motor.calls)
        self.assertFalse(self.request("/status")[1]["actuator"]["faulted"])

    def event(self):
        return {"event_id": str(uuid4()), "created_at_ms": time.time_ns() // 1_000_000}

    def test_status_and_authentication(self):
        self.assertEqual(401, self.request("/status", authenticated=False)[0])
        code, body = self.request("/status")
        self.assertEqual((200, "ok", "focusguard"), (code, body["status"], body["service"]))
        self.assertEqual([], self.actuator.calls)

    def test_socket_timeout_returns_existing_error_responses(self):
        # Python 3.9ではsocket.timeoutはTimeoutErrorの別名ではない。
        for authenticated in (False, True):
            with self.subTest(authenticated=authenticated):
                handler = object.__new__(self.server.RequestHandlerClass)
                handler.command = "POST"
                handler.path = "/alarm"
                handler.headers = Message()
                handler.headers["Content-Length"] = "1"
                handler.headers["Content-Type"] = "application/json"
                if authenticated:
                    handler.headers["Authorization"] = "Bearer " + self.token
                handler.rfile = Mock()
                handler.rfile.read.side_effect = socket.timeout("test timeout")
                handler.reply = Mock()
                handler.do_POST()
                handler.reply.assert_called_once()
                self.assertEqual(400 if authenticated else 401, handler.reply.call_args[0][0])
        self.assertEqual([], self.actuator.calls)

    def test_alarm_authentication_and_validation(self):
        self.assertEqual(401, self.request("/alarm", self.event(), authenticated=False)[0])
        self.assertEqual(400, self.request("/alarm", {"event_id": "invalid"})[0])
        self.assertEqual([], self.actuator.calls)

    def test_ask_uses_same_authentication_and_never_activates_bell(self):
        self.assertEqual(401, self.request("/ask", {"question": "質問"}, authenticated=False)[0])
        self.assertEqual(400, self.request("/ask", {"question": " "})[0])
        code, body = self.request("/ask", {"question": "微分を説明してください"})
        self.assertEqual((200, "mock", "focusguard"), (code, body["mode"], body["service"]))
        self.assertIn("モック", body["answer"])
        self.assertEqual([], self.actuator.calls)

    def test_windows_text_client_uses_authenticated_ask(self):
        environment = dict(os.environ, FOCUSGUARD_TOKEN=self.token, PYTHONIOENCODING="utf-8")
        result = subprocess.run([sys.executable, "-m", "pi_server.ask_client",
            "--port", str(self.server.server_port), "--question", "微分とは？"],
            env=environment, capture_output=True, text=True, encoding="utf-8", timeout=10)
        self.assertEqual(0, result.returncode)
        self.assertIn("[mock]", result.stdout)
        self.assertIn("モック回答", result.stdout)
        self.assertEqual([], self.actuator.calls)

    def test_ask_accepts_bounded_history_larger_than_alarm_body(self):
        turn = {"question": "最初の質問", "answer": "説" * 8000}
        body = {"question": "追加質問", "history": [turn] * 3}
        self.assertEqual(200, self.request("/ask", body)[0])
        self.assertEqual(401, self.request("/ask", body, authenticated=False)[0])
        self.assertEqual(400, self.request("/ask", {**body, "history": [turn] * 4})[0])
        self.assertEqual([], self.actuator.calls)

    def test_alarm_still_runs_while_ask_is_waiting(self):
        entered, release = threading.Event(), threading.Event()
        def generate(key, text):
            entered.set()
            release.wait(2)
            return "説明です。"
        self.app.assistant = StudyAssistant(api_key="test-only", free_tier_confirmed=True, generator=generate)
        with concurrent.futures.ThreadPoolExecutor(max_workers=1) as pool:
            question = pool.submit(self.request, "/ask", {"question": "説明して"})
            try:
                self.assertTrue(entered.wait(1))
                self.assertEqual(200, self.request("/alarm", self.event())[0])
                self.assertEqual(1, len(self.actuator.calls))
            finally:
                release.set()
            self.assertEqual(200, question.result()[0])

    def test_alarm_executes_once_even_for_concurrent_duplicates(self):
        event = self.event()
        with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
            responses = list(pool.map(lambda _: self.request("/alarm", event), range(4)))
        self.assertTrue(all(code == 200 for code, _ in responses))
        self.assertEqual(1, sum(body["result"] == "executed" for _, body in responses))
        self.assertEqual([event["event_id"]], self.actuator.calls)

    def test_deduplication_survives_application_restart(self):
        event = self.event()
        self.assertEqual("executed", self.request("/alarm", event)[1]["result"])
        restarted = AlarmApplication(self.token, self.database, self.actuator)
        self.assertEqual("duplicate", restarted.alarm(event)[1]["result"])
        self.assertEqual(1, len(self.actuator.calls))

    def test_stale_and_future_events_do_not_execute(self):
        for offset in (-20_000, 20_000):
            event = self.event()
            event["created_at_ms"] += offset
            self.assertEqual(408, self.request("/alarm", event)[0])
        self.assertEqual([], self.actuator.calls)

    def test_actuator_failure_is_not_retried(self):
        def fail(event_id):
            raise RuntimeError("mock output failure")
        self.actuator.activate = fail
        event = self.event()
        with self.assertLogs(level="ERROR"):
            self.assertEqual(500, self.request("/alarm", event)[0])
        self.assertEqual("duplicate", self.request("/alarm", event)[1]["result"])

    def test_http_alarm_drives_fake_buildhat_and_deduplicates(self):
        motor = FakeMotor()
        self.app.actuator = BuildHatActuator(
            MotorSettings(speed=5, duration_seconds=0.01, min_voltage=7.5, max_voltage=8.5),
            enabled=True, devices=lambda: (FakeHat(), lambda: motor))
        event = self.event()
        self.assertEqual("executed", self.request("/alarm", event)[1]["result"])
        self.assertEqual("duplicate", self.request("/alarm", event)[1]["result"])
        self.assertEqual([5], motor.calls)
        self.assertEqual("A", self.request("/status")[1]["actuator"]["port"])

    def test_busy_event_is_discarded_and_not_replayed(self):
        def busy(event_id):
            raise MotorBusyError()
        self.actuator.activate = busy
        event = self.event()
        self.assertEqual(503, self.request("/alarm", event)[0])
        self.assertEqual("duplicate", self.request("/alarm", event)[1]["result"])


if __name__ == "__main__":
    unittest.main()
