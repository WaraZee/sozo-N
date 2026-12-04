"""開発者向け: 生成済みAPKを実機へ更新し、一時トークンでHTTP確認する。"""
import argparse
from pathlib import Path
import secrets
import subprocess
import tempfile
import threading

from .server import AlarmApplication, make_server


class RecordingActuator:
    def __init__(self):
        self.calls = []

    def activate(self, event_id):
        self.calls.append(event_id)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--host", required=True, help="PCのWi-Fi側IPv4（USB検証なら127.0.0.1）")
    parser.add_argument("--usb", action="store_true", help="adb reverseを使う。Wi-Fiの検証にはならない")
    args = parser.parse_args()
    adb = [args.adb, "-s", args.serial]
    root = Path(__file__).resolve().parent.parent
    for apk in ("app/build/outputs/apk/debug/app-debug.apk", "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"):
        result = subprocess.run(adb + ["install", "-r", str(root / apk)], capture_output=True, text=True, timeout=60)
        if result.returncode:
            raise RuntimeError("APK install failed: " + result.stdout + result.stderr)
    with tempfile.TemporaryDirectory() as temporary:
        token = secrets.token_urlsafe(32)
        actuator = RecordingActuator()
        server = make_server("0.0.0.0", 0, AlarmApplication(token, Path(temporary) / "events.sqlite3", actuator))
        port = str(server.server_port)
        worker = threading.Thread(target=server.serve_forever, daemon=True)
        worker.start()
        try:
            if args.usb:
                subprocess.run(adb + ["reverse", f"tcp:{port}", f"tcp:{port}"], check=True, capture_output=True, timeout=10)
            result = subprocess.run(adb + ["shell", "am", "instrument", "-w", "-r",
                "-e", "class", "com.example.focusguardv2.RobotHttpInstrumentedTest",
                "-e", "robotHost", args.host, "-e", "robotPort", port, "-e", "robotToken", token,
                "com.example.focusguardv2.test/androidx.test.runner.AndroidJUnitRunner"],
                capture_output=True, text=True, timeout=60)
            # 一時トークンが万一出力に含まれても表示しない。
            print((result.stdout + result.stderr).replace(token, "<redacted>"))
            if result.returncode or "OK (1 test)" not in result.stdout or len(actuator.calls) != 1:
                raise RuntimeError("Device HTTP smoke test failed")
            print(f"PASS: {'USB reverse' if args.usb else 'Wi-Fi/LAN'}; status + alarm + duplicate; actuator calls=1")
        finally:
            if args.usb:
                subprocess.run(adb + ["reverse", "--remove", f"tcp:{port}"], capture_output=True, timeout=10)
            server.shutdown()
            server.server_close()
            worker.join()


if __name__ == "__main__":
    try:
        main()
    except subprocess.TimeoutExpired:
        # instrumentationコマンドの引数には一時トークンがあるため、例外のargvを表示しない。
        raise SystemExit("Device operation timed out; check installation approval on the device.") from None
    except RuntimeError as error:
        raise SystemExit(str(error)) from None
