"""ベル出力。通常起動ではログのみ。実機は明示的な有効化時だけ初期化する。"""
from dataclasses import dataclass
import logging
import math
from pathlib import Path
import sys
import threading
import time
from typing import Optional, Protocol


class AlarmActuator(Protocol):
    def activate(self, event_id: str) -> None: ...


class LogActuator:
    def activate(self, event_id: str) -> None:
        logging.info("MOCK bell + speaker activated: event_id=%s", event_id)

    def close(self) -> None:
        pass

    def run_warning(self, event_id, should_continue):
        while should_continue():
            time.sleep(0.05)


class MotorBusyError(RuntimeError):
    pass


class MotorVoltageError(RuntimeError):
    """許容範囲外の電圧。測定値を隠さず、範囲を自動で広げない。"""
    pass


class MotorUartError(RuntimeError):
    pass


@dataclass(frozen=True)
class MotorSettings:
    speed: int = 20
    duration_seconds: float = 1.0
    timeout_seconds: float = 5
    min_voltage: Optional[float] = None
    max_voltage: Optional[float] = None

    def validate(self) -> None:
        if type(self.speed) is not int or not 1 <= self.speed <= 100:
            raise ValueError("motor speed must be an integer in [1, 100]")
        if not math.isfinite(self.duration_seconds) or not 0 < self.duration_seconds <= 30:
            raise ValueError("motor duration must be finite and in (0, 30]")
        if not math.isfinite(self.timeout_seconds) or not 0 < self.timeout_seconds <= 30:
            raise ValueError("motor timeout must be finite and in (0, 30]")
        if self.timeout_seconds <= self.duration_seconds:
            raise ValueError("motor timeout must be longer than motor duration")
        if (self.min_voltage is None or self.max_voltage is None or
                not math.isfinite(self.min_voltage) or not math.isfinite(self.max_voltage) or
                not 0 < self.min_voltage < self.max_voltage):
            raise ValueError("verified motor voltage bounds are required")


class _BuildHatVoltage:
    """Bound the SDK 0.5.10 voltage wait, including a dead UART reader."""

    def __init__(self, interface, timeout):
        self._interface = interface
        self._timeout = timeout

    def get_vin(self):
        interface = self._interface
        deadline = time.monotonic() + self._timeout
        with interface.vincond:
            interface.vin = None
            interface.write(b"vin\r")
            while interface.vin is None:
                if not interface.th.is_alive():
                    raise MotorUartError("Build HAT UART reader stopped")
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    raise MotorUartError("Build HAT voltage response timed out")
                interface.vincond.wait(min(remaining, 0.1))
            return interface.vin


def _real_devices(timeout):
    # Windowsや通常PCでは、誤って有効化してもライブラリをロードしない。
    model = Path("/proc/device-tree/model")
    if sys.platform != "linux" or not model.is_file() or b"Raspberry Pi" not in model.read_bytes():
        raise RuntimeError("Build HAT mode requires a Raspberry Pi")
    from buildhat import Hat, Motor
    from buildhat.devices import Device
    from buildhat.exc import BuildHATError
    try:
        Hat()
    except BuildHATError as error:
        if str(error) != "HAT not found":
            raise
        logging.warning("Build HAT did not answer during initialization; retrying once")
        retry = True
    else:
        retry = False
    if retry:
        # Leave the exception scope to release the failed constructor before trying again.
        time.sleep(2)
        Hat()
    return _BuildHatVoltage(Device._instance, timeout), lambda: Motor("A")


class BuildHatActuator:
    """ポートAで単発・継続警告を駆動。異常後は再起動まで使用不可。

    ソフトウェアwatchdogはstop()を試みるが、配線・ドライバー故障や
    プロセス強制終了での物理停止は保証できない。
    """
    def __init__(self, settings: MotorSettings, *, enabled: bool = False, devices=None, hold_motor=False):
        if not enabled:
            raise ValueError("physical motor is disabled; explicit enable is required")
        settings.validate()
        self.settings = settings
        self._lock = threading.Lock()
        self._faulted = threading.Event()
        self._fault_lock = threading.Lock()
        self._fault_reason = None
        self._voltage_hold = "manual_startup_hold" if hold_motor else None
        self._last_voltage = None
        self._closed = threading.Event()
        self._motor = None
        # devicesは疑似デバイスによるテスト用の注入点。
        self._hat, self._motor_factory = devices() if devices else _real_devices(settings.timeout_seconds)
        try:
            self._check_voltage()
        except MotorVoltageError as error:
            logging.warning("Motor inhibited at startup: %s", error)
        except MotorUartError:
            self._record_fault("voltage_check:MotorUartError")
            logging.exception("Motor inhibited at startup due to UART error")
        else:
            if self._voltage_hold is None:
                self._motor = self._motor_factory()

    def _check_voltage(self):
        try:
            voltage = self._hat.get_vin()
        except OSError as error:
            raise MotorUartError("Build HAT voltage communication failed") from error
        self._last_voltage = voltage if math.isfinite(voltage) else None
        logging.info("Build HAT voltage=%.3fV, allowed=[%.3f, %.3f]V",
                     voltage, self.settings.min_voltage, self.settings.max_voltage)
        if not math.isfinite(voltage) or not self.settings.min_voltage <= voltage <= self.settings.max_voltage:
            self._voltage_hold = "voltage_check:MotorVoltageError"
            raise MotorVoltageError("Build HAT voltage %.3fV outside configured bounds [%.3f, %.3f]V" %
                                    (voltage, self.settings.min_voltage, self.settings.max_voltage))

    def rearm_voltage(self):
        """Recheck while stopped. UART/SDK faults require inspection and a service restart."""
        if not self._lock.acquire(blocking=False):
            raise MotorBusyError("motor busy")
        try:
            if self._closed.is_set() or self._faulted.is_set():
                raise RuntimeError("motor fault requires inspection and a service restart")
            if self._voltage_hold is None:
                return
            for sample in range(3):
                if sample:
                    time.sleep(0.2)
                self._check_voltage()
            if self._motor is None:
                self._motor = self._motor_factory()
            self._stop()
            if self._closed.is_set():
                raise RuntimeError("motor closed")
            self._voltage_hold = None
            logging.info("Motor rearmed after three valid voltage readings; no warning restarted")
        except MotorVoltageError:
            raise
        except Exception as error:
            if not self._closed.is_set():
                self._record_fault("rearm:" + type(error).__name__)
            raise
        finally:
            self._lock.release()

    def _check_available(self):
        if self._closed.is_set() or self._faulted.is_set():
            raise RuntimeError("motor closed or faulted; restart required; first_fault=%s" % self._fault_reason)
        if self._voltage_hold is not None:
            raise MotorVoltageError("motor held; local manual rearm required")

    def _record_fault(self, reason):
        # 最初の故障理由を、後続リクエストの「故障中」で上書きしない。
        with self._fault_lock:
            if self._fault_reason is None:
                self._fault_reason = reason
            self._faulted.set()

    def _stop(self):
        if self._motor is not None:
            try:
                self._motor.stop()
            except Exception as error:
                self._record_fault("stop_failed:" + type(error).__name__)
                logging.exception("Motor stop failed; disconnect motor power and inspect hardware")
                raise

    def activate(self, event_id: str) -> None:
        if not self._lock.acquire(blocking=False):
            raise MotorBusyError("motor busy; event discarded")
        watchdog = None
        stage = "preflight"
        try:
            self._check_available()
            deadline = time.monotonic() + self.settings.timeout_seconds

            def expire():
                self._record_fault("operation_timeout")
                logging.error("Motor timeout; attempting stop, restart required")
                try:
                    self._stop()
                except Exception:
                    pass  # faultは保持。停止失敗は_stopが記録する。

            watchdog = threading.Timer(self.settings.timeout_seconds, expire)
            watchdog.daemon = True
            watchdog.start()
            stage = "voltage_check"
            self._check_voltage()
            if self._closed.is_set() or self._faulted.is_set() or time.monotonic() >= deadline:
                raise TimeoutError("motor operation interrupted")
            stage = "motor_start"
            self._motor.start(self.settings.speed)
            stage = "rotation_wait"
            rotation_end = time.monotonic() + self.settings.duration_seconds
            while True:
                if self._closed.is_set() or self._faulted.is_set() or time.monotonic() >= deadline:
                    raise TimeoutError("motor operation interrupted")
                remaining = rotation_end - time.monotonic()
                if remaining <= 0:
                    break
                # 終了要求で即座に起床。watchdogの故障状態も短い間隔で確認する。
                self._closed.wait(min(remaining, 0.05))
            logging.info("BELL timed rotation completed: event_id=%s, speed=%d, seconds=%.3f",
                         event_id, self.settings.speed, self.settings.duration_seconds)
        except MotorVoltageError:
            raise
        except BaseException as error:
            self._record_fault(stage + ":" + type(error).__name__)
            raise
        finally:
            if watchdog is not None:
                watchdog.cancel()
                watchdog.join()
            try:
                self._stop()
            finally:
                self._lock.release()

    def run_warning(self, event_id, should_continue):
        if not self._lock.acquire(blocking=False):
            raise MotorBusyError("motor busy; event discarded")
        finished = threading.Event()
        interrupted = threading.Event()
        sdk_busy = threading.Event()
        timeout = self.settings.timeout_seconds
        poll_interval = min(0.05, timeout / 4)
        health_interval = min(1.0, timeout / 2)
        last_progress = time.monotonic()
        watchdog = None
        stage = "preflight"

        def active():
            return not (interrupted.is_set() or self._closed.is_set() or self._faulted.is_set()) and should_continue()

        def watch():
            while not finished.wait(poll_interval):
                timed_out = time.monotonic() - last_progress >= timeout
                if timed_out:
                    self._record_fault("operation_timeout")
                    logging.error("Continuous motor watchdog timed out; restart required")
                elif active():
                    continue
                interrupted.set()
                if timed_out or sdk_busy.is_set():
                    # SDK呼出しで待機中でも停止を試み、呼出しが戻ったらfinallyでも停止する。
                    try:
                        self._stop()
                    except Exception:
                        pass
                return

        def call_sdk(operation):
            nonlocal last_progress
            sdk_busy.set()
            try:
                if not active():
                    return False
                operation()
                last_progress = time.monotonic()
                return True
            finally:
                sdk_busy.clear()

        try:
            self._check_available()
            if not active():
                return
            watchdog = threading.Thread(target=watch, daemon=True)
            watchdog.start()
            stage = "voltage_check"
            if not call_sdk(self._check_voltage):
                return
            stage = "motor_start"
            if not call_sdk(lambda: self._motor.start(self.settings.speed)):
                return
            logging.info("BELL continuous rotation started: event_id=%s, speed=%d", event_id, self.settings.speed)
            stage = "voltage_check"
            next_check = time.monotonic() + health_interval
            while active():
                if time.monotonic() >= next_check:
                    if not call_sdk(self._check_voltage):
                        break
                    next_check = time.monotonic() + health_interval
                interrupted.wait(poll_interval)
            if self._faulted.is_set():
                raise RuntimeError("continuous motor fault; restart required")
        except MotorVoltageError:
            raise
        except BaseException as error:
            self._record_fault(stage + ":" + type(error).__name__)
            raise
        finally:
            finished.set()
            try:
                self._stop()
            finally:
                if watchdog is not None and watchdog.ident is not None:
                    watchdog.join()
                self._lock.release()

    def status(self) -> dict:
        hard_fault = self._faulted.is_set()
        return {"enabled": True, "busy": self._lock.locked(),
                "faulted": hard_fault or self._voltage_hold is not None, "closed": self._closed.is_set(), "port": "A",
                "fault_reason": self._fault_reason or self._voltage_hold, "last_voltage": self._last_voltage,
                "protection": ("uart_fault" if "MotorUartError" in (self._fault_reason or "") else "hardware_fault")
                if hard_fault else "voltage_hold" if self._voltage_hold else "ready",
                "manual_rearm": not hard_fault and self._voltage_hold is not None,
                "min_voltage": self.settings.min_voltage, "max_voltage": self.settings.max_voltage,
                "speed": self.settings.speed, "duration_seconds": self.settings.duration_seconds}

    def close(self) -> None:
        self._closed.set()
        self._stop()

    def ensure_stopped(self) -> None:
        self._stop()


def create_actuator(mode: str = "log", *, enable_motor: bool = False,
                    settings: Optional[MotorSettings] = None, hold_motor=False) -> AlarmActuator:
    if mode == "log":
        if enable_motor:
            raise ValueError("enable-motor requires actuator=buildhat")
        return LogActuator()
    if mode != "buildhat" or not enable_motor or settings is None:
        raise ValueError("Build HAT requires explicit mode, enable and verified settings")
    return BuildHatActuator(settings, enabled=True, hold_motor=hold_motor)
