"""実機ライブラリをロードせず、疑似Motorだけで制御手順を確認する。"""
import threading
import time
import unittest
from types import SimpleNamespace
from unittest.mock import patch

from .actuators import BuildHatActuator, LogActuator, MotorBusyError, MotorSettings, create_actuator
from .actuators import _BuildHatVoltage


class FakeHat:
    voltage = 8
    def get_vin(self):
        return self.voltage


class FakeMotor:
    def __init__(self):
        self.calls = []
        self.stops = 0

    def start(self, speed):
        self.calls.append(speed)
        self.started_at = time.monotonic()

    def stop(self):
        self.stops += 1
        self.stopped_at = time.monotonic()


class ActuatorTest(unittest.TestCase):
    def settings(self, **changes):
        changes.setdefault("duration_seconds", 0.01)
        return MotorSettings(min_voltage=7.5, max_voltage=8.5, **changes)

    def build(self, motor=None, **changes):
        self.motor = motor or FakeMotor()
        self.hat = FakeHat()
        return BuildHatActuator(self.settings(**changes), enabled=True,
                                devices=lambda: (self.hat, lambda: self.motor))

    def test_default_and_missing_enable_never_load_hardware(self):
        with patch("pi_server.actuators._real_devices", side_effect=AssertionError("no hardware")):
            self.assertIsInstance(create_actuator(), LogActuator)
            with self.assertRaises(ValueError):
                create_actuator("buildhat", settings=self.settings())
            with self.assertRaises(ValueError):
                BuildHatActuator(self.settings())

    def test_voltage_read_does_not_wait_for_dead_uart_reader(self):
        interface = SimpleNamespace(
            vincond=threading.Condition(), vin=8,
            write=lambda _: None, th=threading.Thread(),
        )
        with self.assertRaisesRegex(RuntimeError, "UART reader stopped"):
            _BuildHatVoltage(interface, 5).get_vin()
        self.assertIsNone(interface.vin)

    def test_configured_timed_rotation_and_final_stop(self):
        self.assertEqual((20, 1.0), (MotorSettings().speed, MotorSettings().duration_seconds))
        actuator = self.build(speed=10, duration_seconds=0.03)
        actuator.activate("test")
        self.assertEqual([10], self.motor.calls)
        self.assertGreaterEqual(self.motor.stopped_at - self.motor.started_at, 0.03)
        self.assertEqual(1, self.motor.stops)
        self.assertFalse(actuator.status()["faulted"])
        actuator.close()
        with self.assertRaises(RuntimeError):
            actuator.activate("after-close")

    def test_invalid_settings_do_not_initialize_hardware(self):
        for changes in ({"duration_seconds": 0}, {"duration_seconds": float("nan")},
                        {"speed": 101}, {"duration_seconds": 31}, {"timeout_seconds": float("inf")},
                        {"duration_seconds": 1, "timeout_seconds": 1}):
            with self.subTest(changes=changes), self.assertRaises(ValueError):
                BuildHatActuator(self.settings(**changes), enabled=True,
                    devices=lambda: self.fail("must validate before hardware initialization"))
        with self.assertRaises(ValueError):
            MotorSettings().validate()  # 実電源の条件未指定。

    def test_warning_keeps_single_rotation_until_cancelled(self):
        started = threading.Event()
        cancelled = threading.Event()

        class StartedMotor(FakeMotor):
            def start(self, speed):
                super().start(speed)
                started.set()

        actuator = self.build(motor=StartedMotor(), duration_seconds=0.05, timeout_seconds=0.35)
        worker = threading.Thread(target=actuator.run_warning,
                                  args=("test", lambda: not cancelled.is_set()), daemon=True)
        worker.start()
        try:
            self.assertTrue(started.wait(1))
            time.sleep(0.45)
            self.assertEqual([20], self.motor.calls)
            self.assertEqual(0, self.motor.stops)
        finally:
            cancelled.set()
            worker.join(1)
        self.assertFalse(worker.is_alive())
        self.assertEqual([20], self.motor.calls)
        self.assertEqual(1, self.motor.stops)
        self.assertFalse(actuator.status()["faulted"])

    def test_voltage_fault_prevents_motion_and_latches(self):
        actuator = self.build()
        self.hat.voltage = 6
        with self.assertRaises(RuntimeError):
            actuator.activate("low-voltage")
        self.hat.voltage = 8
        with self.assertRaises(RuntimeError):
            actuator.activate("no-auto-restart")
        self.assertEqual([], self.motor.calls)
        self.assertTrue(actuator.status()["faulted"])
        self.assertGreaterEqual(self.motor.stops, 1)

    def test_overvoltage_keeps_first_cause_without_expanding_bounds(self):
        actuator = self.build()
        self.hat.voltage = 8.81
        with self.assertRaisesRegex(RuntimeError, r"8\.810V.*7\.500, 8\.500"):
            actuator.activate("overvoltage")
        before = actuator.status()
        self.assertEqual("voltage_check:MotorVoltageError", before["fault_reason"])
        self.assertEqual(8.81, before["last_voltage"])
        self.assertEqual(8.5, before["max_voltage"])
        self.hat.voltage = 8
        with self.assertRaises(RuntimeError):
            actuator.activate("latched")
        self.assertEqual(before["fault_reason"], actuator.status()["fault_reason"])
        self.assertEqual([], self.motor.calls)

    def test_movement_failure_stops_and_does_not_continue(self):
        class FailingMotor(FakeMotor):
            def start(self, speed):
                super().start(speed)
                raise OSError("fake motor disconnected")
        actuator = self.build(FailingMotor())
        with self.assertRaises(OSError):
            actuator.activate("failed")
        self.assertEqual(1, len(self.motor.calls))
        self.assertEqual(1, self.motor.stops)
        self.assertTrue(actuator.status()["faulted"])

    def test_concurrent_call_is_rejected_without_queue(self):
        entered, release = threading.Event(), threading.Event()
        class WaitingMotor(FakeMotor):
            def start(self, speed):
                super().start(speed)
                entered.set()
                if not release.wait(2):
                    raise TimeoutError("test synchronization")
        actuator = self.build(WaitingMotor())
        errors = []
        def run():
            try:
                actuator.activate("first")
            except Exception as error:
                errors.append(error)
        worker = threading.Thread(target=run)
        worker.start()
        try:
            self.assertTrue(entered.wait(1))
            with self.assertRaises(MotorBusyError):
                actuator.activate("second")
        finally:
            release.set()
            worker.join(2)
        self.assertFalse(worker.is_alive())
        self.assertEqual([], errors)
        self.assertEqual(1, len(self.motor.calls))

    def test_watchdog_attempts_stop_and_blocks_future_operations(self):
        stopped = threading.Event()
        class SlowMotor(FakeMotor):
            def start(self, speed):
                super().start(speed)
                if not stopped.wait(2):
                    raise TimeoutError("watchdog did not stop fake motor")
            def stop(self):
                super().stop()
                stopped.set()
        actuator = self.build(SlowMotor(), timeout_seconds=0.03)
        with self.assertLogs(level="ERROR"), self.assertRaises(TimeoutError):
            actuator.activate("slow")
        self.assertTrue(stopped.is_set())
        self.assertEqual(1, len(self.motor.calls))
        with self.assertRaises(RuntimeError):
            actuator.activate("faulted")

    def test_stop_failure_is_reported_and_latched(self):
        class StopFailureMotor(FakeMotor):
            def stop(self):
                raise OSError("fake stop failed")
        actuator = self.build(StopFailureMotor())
        with self.assertLogs(level="ERROR"), self.assertRaises(OSError):
            actuator.activate("stop-failure")
        self.assertTrue(actuator.status()["faulted"])


if __name__ == "__main__":
    unittest.main()
