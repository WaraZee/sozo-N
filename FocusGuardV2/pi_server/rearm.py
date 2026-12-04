"""Request local manual rearming without printing or passing the token as an argument."""

import http.client
import json
from pathlib import Path
import shlex
import sys


def main():
    try:
        settings = Path("/etc/focusguard/bell.env").read_text(encoding="utf-8")
        value = next(line.partition("=")[2] for line in settings.splitlines()
                     if line.startswith("FOCUSGUARD_TOKEN="))
        token, = shlex.split(value)
    except (OSError, StopIteration, ValueError):
        sys.exit("Piの認証設定を読み込めません。sudoで実行してください。")

    connection = http.client.HTTPConnection("127.0.0.1", 8000, timeout=20)
    try:
        connection.request("POST", "/alarm/rearm", b"{}",
                           {"Authorization": "Bearer " + token, "Content-Type": "application/json"})
        with connection.getresponse() as response:
            status = response.status
            result = json.load(response)
    except (OSError, ValueError, http.client.HTTPException):
        sys.exit("Piのベル用サービスに接続できないか、応答がありません。")
    finally:
        connection.close()
    if status != 200:
        voltage = result.get("actuator", {}).get("last_voltage")
        if voltage is not None:
            print(f"最新の電圧: {voltage:.3f} V")
        sys.exit("復帰できません: " + result.get("error", "unknown error"))
    print(f"待機状態へ復帰しました（最新の電圧 {result['actuator']['last_voltage']:.3f} V）。")


if __name__ == "__main__":
    main()
