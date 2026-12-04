"""LAN試作品用HTTPサーバー。既定は疑似出力、実機は明示有効化のみ。"""
import argparse
from contextlib import closing
from dataclasses import dataclass
import hmac
import json
import logging
import os
import signal
import socket
from pathlib import Path
import sqlite3
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from uuid import UUID

from .actuators import (
    AlarmActuator, LogActuator, MotorBusyError, MotorSettings, MotorUartError, MotorVoltageError, create_actuator
)
from .study_assistant import StudyAssistant

MAX_AGE_MS = 10_000
MAX_CLOCK_SKEW_MS = 5_000
MAX_BODY_BYTES = 4096
MAX_ASK_BODY_BYTES = 352 * 1024
WARNING_LEASE_SECONDS = 4.0


@dataclass
class LiveWarning:
    event_id: str
    deadline: float
    sequence: int = 0

    def active(self):
        return time.monotonic() < self.deadline


class AlarmApplication:
    def __init__(self, token: str, database: Path, actuator: AlarmActuator, assistant=None):
        if not 16 <= len(token) <= 256 or not all(33 <= ord(c) <= 126 for c in token):
            raise ValueError("FOCUSGUARD_TOKEN must be 16-256 printable ASCII characters without spaces")
        self._authorization = ("Bearer " + token).encode("utf-8")
        self.database = database
        self.actuator = actuator
        self.assistant = assistant if assistant is not None else StudyAssistant.from_environment()
        self._lock = threading.Lock()
        self._output = threading.Lock()
        self._commands = threading.Lock()
        self._live = {}
        self._started_at_ms = time.time_ns() // 1_000_000
        self._closing = False
        self.allow_live_output = isinstance(actuator, LogActuator)
        database.parent.mkdir(parents=True, exist_ok=True)
        with closing(sqlite3.connect(database)) as connection:
            connection.execute("CREATE TABLE IF NOT EXISTS alarm_events (event_id TEXT PRIMARY KEY, received_at_ms INTEGER NOT NULL)")
            connection.commit()

    def authorized(self, authorization: str) -> bool:
        return hmac.compare_digest(authorization.encode("utf-8"), self._authorization)

    def alarm(self, body: object) -> tuple[int, dict]:
        if not isinstance(body, dict):
            return 400, {"error": "JSON object required"}
        event_id = body.get("event_id")
        created = body.get("created_at_ms")
        try:
            if not isinstance(event_id, str) or str(UUID(event_id)) != event_id:
                raise ValueError()
        except (ValueError, AttributeError):
            return 400, {"error": "canonical UUID event_id required"}
        if type(created) is not int:
            return 400, {"error": "integer created_at_ms required"}
        now = time.time_ns() // 1_000_000
        if not -MAX_CLOCK_SKEW_MS <= now - created <= MAX_AGE_MS:
            return 408, {"error": "expired or future event; synchronize clocks"}
        # 実行前に永続化。同時受信・再起動・応答消失でも同一IDを再実行しない。
        inserted = self._remember_event(event_id, now)
        if not inserted:
            return 200, {"event_id": event_id, "result": "duplicate"}
        if not self._output.acquire(blocking=False):
            return 503, {"event_id": event_id, "error": "motor busy; event discarded, no retry"}
        try:
            if created < self._started_at_ms or self._closing or self._actuator_faulted():
                return 503, {"event_id": event_id, "error": "motor unavailable; no retry"}
            self.actuator.activate(event_id)
        except MotorBusyError:
            return 503, {"event_id": event_id, "error": "motor busy; event discarded, no retry"}
        except MotorVoltageError:
            return 503, {"event_id": event_id, "error": "voltage protection; local rearm required"}
        except Exception as error:
            # 出力が途中で失敗しても同一イベントは再実行しない。
            # activateにはトークンを渡さない。tracebackはローカル変数を出力しない。
            logging.exception("Actuator failed (%s), event_id=%s; will not retry", type(error).__name__, event_id)
            return 500, {"event_id": event_id, "error": "actuator failed; event retained, no retry"}
        finally:
            self._output.release()
        return 200, {"event_id": event_id, "result": "executed", "mode": type(self.actuator).__name__}

    def _remember_event(self, event_id, now):
        with closing(sqlite3.connect(self.database, timeout=3)) as connection:
            inserted = connection.execute(
                "INSERT OR IGNORE INTO alarm_events(event_id, received_at_ms) VALUES (?, ?)",
                (event_id, now),
            ).rowcount == 1
            connection.commit()
        return inserted

    def warning(self, body, source="android"):
        if not isinstance(body, dict):
            return 400, {"error": "JSON object required"}
        event_id, action, sequence = (body.get(key) for key in ("event_id", "action", "sequence"))
        created = body.get("created_at_ms")
        try:
            if not isinstance(event_id, str) or str(UUID(event_id)) != event_id:
                raise ValueError()
        except ValueError:
            return 400, {"error": "canonical UUID event_id required"}
        if (action not in ("start", "heartbeat", "stop") or type(sequence) is not int or
                not 0 <= sequence <= 2**31 - 1 or (action == "start") != (sequence == 0) or type(created) is not int):
            return 400, {"error": "invalid warning command"}
        now = time.time_ns() // 1_000_000
        age_ms = now - created
        if not -MAX_CLOCK_SKEW_MS <= age_ms <= MAX_AGE_MS:
            return 408, {"error": "expired or future event; synchronize clocks"}
        deadline = time.monotonic() + WARNING_LEASE_SECONDS - max(0, age_ms) / 1000
        response = {"event_id": event_id, "result": action}
        # Serialize persistent ID reservations without blocking the motor watchdog on SQLite.
        with self._commands:
            with self._lock:
                self._expire_warnings()
                current = self._live.get(source)
                if action == "stop" and current is not None and current.event_id == event_id:
                    self._end_warning(source, "stop")
                    return 200, response
                if action != "stop" and deadline <= time.monotonic():
                    return 408, {"error": "warning update expired"}
                if action == "heartbeat":
                    if (current is None or current.event_id != event_id or sequence <= current.sequence
                            or self._actuator_faulted()):
                        return 409, {"error": "warning inactive or update repeated"}
                    current.deadline = max(current.deadline, deadline)
                    current.sequence = sequence
                    return 200, response
                if action == "start":
                    if created < self._started_at_ms:
                        return 408, {"error": "warning predates server startup"}
                    if current is not None:
                        return 409, {"error": "warning source already active"}
                    if self._closing or not self.allow_live_output or self._actuator_faulted():
                        return 503, {"error": "continuous output unavailable"}
            inserted = self._remember_event(event_id, now)
            if action == "stop":
                # A stop arriving before its start permanently invalidates that ID.
                return 200, response
            if not inserted:
                return 409, {"error": "warning already seen"}
            with self._lock:
                if deadline <= time.monotonic():
                    return 408, {"error": "warning start expired"}
                if self._closing or self._actuator_faulted():
                    return 503, {"error": "continuous output unavailable"}
                if not self._live and not self._output.acquire(blocking=False):
                    return 409, {"error": "alarm output busy"}
                first = not self._live
                self._live[source] = LiveWarning(event_id, deadline)
                logging.info("Warning started: event_id=%s source=%s mode=%s",
                             event_id, source, type(self.actuator).__name__)
                if first:
                    try:
                        threading.Thread(target=self._run_warning, args=(event_id,), daemon=True).start()
                    except RuntimeError:
                        self._end_warning(source, "output_error")
                        self._output.release()
                        raise
                return 200, response

    def _actuator_faulted(self):
        return getattr(self.actuator, "status", lambda: {})().get("faulted", False)

    def rearm_voltage(self):
        with self._commands:
            if self._closing or not self._output.acquire(blocking=False):
                return 409, {"error": "stop active warnings before rearming"}
            try:
                if not getattr(self.actuator, "status", lambda: {})().get("manual_rearm"):
                    return 409, {"error": "motor is ready or requires hardware inspection"}
                self.actuator.rearm_voltage()
                self._started_at_ms = time.time_ns() // 1_000_000
                return 200, {"status": "ready", "actuator": self.actuator.status()}
            except MotorVoltageError:
                return 409, {"error": "voltage remains outside limits", "actuator": self.actuator.status()}
            except Exception:
                logging.exception("Motor rearm failed")
                return 503, {"error": "hardware fault; inspection required", "actuator": self.actuator.status()}
            finally:
                self._output.release()

    def _end_warning(self, source, reason):
        warning = self._live.pop(source)
        logging.info("Warning ended: event_id=%s source=%s reason=%s", warning.event_id, source, reason)

    def _expire_warnings(self):
        for source, warning in tuple(self._live.items()):
            if not warning.active():
                self._end_warning(source, "timeout")

    def _has_live_warning(self):
        with self._lock:
            self._expire_warnings()
            return bool(self._live)

    def _run_warning(self, event_id):
        reason = "output_stopped"
        try:
            self.actuator.run_warning(event_id, self._has_live_warning)
        except MotorVoltageError as error:
            reason = "voltage_hold"
            logging.warning("Warning output inhibited by voltage: event_id=%s %s", event_id, error)
        except MotorUartError:
            reason = "uart_fault"
            logging.exception("Warning stopped due to UART: event_id=%s", event_id)
        except Exception:
            reason = "output_error"
            logging.exception("Warning output failed: event_id=%s", event_id)
        finally:
            with self._lock:
                for source in tuple(self._live):
                    self._end_warning(source, reason)
                self._output.release()

    def stop_warnings(self):
        with self._lock:
            self._closing = True
            for source in tuple(self._live):
                self._end_warning(source, "shutdown")


def make_server(host: str, port: int, application: AlarmApplication) -> ThreadingHTTPServer:
    class Handler(BaseHTTPRequestHandler):
        def setup(self):
            super().setup()
            self.connection.settimeout(3)

        def log_message(self, format, *args):
            # Authorization・本文・任意パスをログに出さない。
            pass

        def reply(self, code: int, data: dict):
            payload = json.dumps({"service": "focusguard", "protocol": 1, **data}).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(payload)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("Connection", "close")
            self.end_headers()
            self.close_connection = True
            self.wfile.write(payload)

        def authenticate(self) -> bool:
            if application.authorized(self.headers.get("Authorization", "")):
                return True
            # WindowsではPOST本文を未読のまま閉じると401の前にTCP RSTとなる。
            # 小さな既知長の本文だけを読み捨て、認証エラー応答を受け取れるようにする。
            if self.command == "POST" and not self.headers.get("Transfer-Encoding"):
                try:
                    length = int(self.headers.get("Content-Length", "0"))
                    if 0 < length <= self.body_limit():
                        self.rfile.read(length)
                except (ValueError, TimeoutError, socket.timeout):
                    pass
            self.reply(401, {"error": "unauthorized"})
            return False

        def body_limit(self):
            return MAX_ASK_BODY_BYTES if self.path == "/ask" else MAX_BODY_BYTES

        def do_GET(self):
            if not self.authenticate():
                return
            if self.path != "/status":
                self.reply(404, {"error": "not found"})
                return
            state = getattr(application.actuator, "status", lambda: {"enabled": False})()
            self.reply(200, {"status": "ok", "mode": type(application.actuator).__name__, "actuator": state,
                             "continuous_warning": application.allow_live_output})

        def do_POST(self):
            if not self.authenticate():
                return
            if self.path not in ("/alarm", "/alarm/session", "/alarm/sleep/session", "/alarm/rearm", "/ask"):
                self.reply(404, {"error": "not found"})
                return
            if self.path in ("/alarm/sleep/session", "/alarm/rearm") and self.client_address[0] != "127.0.0.1":
                self.reply(403, {"error": "local requests only"})
                return
            if self.headers.get("Transfer-Encoding") or self.headers.get_content_type() != "application/json":
                self.reply(400, {"error": "Content-Length JSON required"})
                return
            try:
                length = int(self.headers.get("Content-Length", "0"))
                if not 0 < length <= self.body_limit():
                    self.reply(413, {"error": "invalid body size"})
                    return
                data = self.rfile.read(length)
                if len(data) != length:
                    raise ValueError("incomplete body")
                body = json.loads(data)
            except (ValueError, UnicodeError, TimeoutError, socket.timeout):
                self.reply(400, {"error": "invalid JSON body"})
                return
            try:
                if self.path == "/alarm/rearm":
                    code, result = application.rearm_voltage()
                    self.reply(code, result)
                    return
                if self.path == "/ask":
                    code, result = application.assistant.ask(body)
                    self.reply(code, result)
                    return
                if self.path == "/alarm":
                    code, result = application.alarm(body)
                else:
                    source = "sleep" if self.path == "/alarm/sleep/session" else "android"
                    code, result = application.warning(body, source)
            except sqlite3.Error:
                self.reply(503, {"error": "event storage unavailable; not executed"})
                return
            self.reply(code, result)

    return ThreadingHTTPServer((host, port), Handler)


def notify_ready():
    address = os.environ.get("NOTIFY_SOCKET")
    if address:
        if address.startswith("@"):
            address = "\0" + address[1:]
        with socket.socket(socket.AF_UNIX, socket.SOCK_DGRAM) as notifier:
            notifier.sendto(b"READY=1", address)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=8000)
    parser.add_argument("--database", type=Path, default=Path(__file__).parent / "data" / "events.sqlite3")
    parser.add_argument("--actuator", choices=("log", "buildhat"), default="log")
    parser.add_argument("--enable-motor", action="store_true", help="配線・機構・電源を確認した場合のみ指定")
    parser.add_argument("--enable-continuous-bell", action="store_true",
                        help="連続駆動の安全を確認した場合のみ指定")
    parser.add_argument("--motor-speed", type=int, default=20)
    parser.add_argument("--motor-duration", type=float, default=1.0)
    parser.add_argument("--motor-timeout", type=float, default=5)
    parser.add_argument("--motor-min-voltage", type=float)
    parser.add_argument("--motor-max-voltage", type=float)
    args = parser.parse_args()
    if args.enable_continuous_bell and (args.actuator != "buildhat" or not args.enable_motor):
        parser.error("--enable-continuous-bell requires --actuator buildhat --enable-motor")
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(message)s")
    actuator = None
    server = None
    try:
        # 認証トークンを検証してから実機初期化へ進む。
        application = AlarmApplication(os.environ.get("FOCUSGUARD_TOKEN", ""), args.database, LogActuator())
        settings = None if args.actuator == "log" else MotorSettings(
            speed=args.motor_speed, duration_seconds=args.motor_duration,
            timeout_seconds=args.motor_timeout, min_voltage=args.motor_min_voltage,
            max_voltage=args.motor_max_voltage)
        server = make_server(args.host, args.port, application)
        actuator = create_actuator(args.actuator, enable_motor=args.enable_motor, settings=settings,
                                   hold_motor=os.environ.get("FOCUSGUARD_MOTOR_HOLD") == "1")
        if args.actuator == "buildhat":
            actuator.ensure_stopped()
        application.actuator = actuator
        application.allow_live_output = args.actuator == "log" or args.enable_continuous_bell
    except Exception as error:
        if server is not None:
            server.server_close()
        logging.exception("Server setup failed (%s)", type(error).__name__)
        parser.exit(1, f"Server setup failed ({type(error).__name__}). Check token, port, actuator flags, library and verified motor settings.\n")
    logging.info("FocusGuard server listening on %s:%s; actuator=%s", args.host, server.server_port, type(actuator).__name__)
    previous_sigterm = signal.getsignal(signal.SIGTERM)
    def terminate(signum, frame):
        raise KeyboardInterrupt
    signal.signal(signal.SIGTERM, terminate)
    try:
        notify_ready()
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        # 停止処理を先に実行。HTTPスレッド中の出力にも停止要求を出す。
        try:
            application.stop_warnings()
            getattr(actuator, "close", lambda: None)()
        finally:
            server.server_close()
            signal.signal(signal.SIGTERM, previous_sigterm)


if __name__ == "__main__":
    main()
