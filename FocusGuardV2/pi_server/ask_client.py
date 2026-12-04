"""Windows / Pi共通の文字入力クライアント。APIキーは不要。"""
import argparse
import ipaddress
import json
import os
from urllib.error import HTTPError, URLError
from urllib.request import Request, build_opener, ProxyHandler, HTTPRedirectHandler


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", default="127.0.0.1", help="PythonサーバーのローカルIPv4")
    parser.add_argument("--port", type=int, default=8000)
    parser.add_argument("--question", help="省略時は対話入力")
    args = parser.parse_args()
    try:
        address = ipaddress.IPv4Address(args.host)
        if not (address.is_private or address.is_loopback) or not 1 <= args.port <= 65535:
            raise ValueError()
    except ValueError:
        parser.error("ローカルIPv4と有効なポートを指定してください")
    token = os.environ.get("FOCUSGUARD_TOKEN", "")
    if not token:
        parser.error("サーバーと同じFOCUSGUARD_TOKENを環境変数に設定してください")
    opener = build_opener(ProxyHandler({}), NoRedirect())
    try:
        while True:
            question = args.question if args.question is not None else input("質問（空行で終了）> ")
            if not question.strip():
                return
            if len(question.strip()) > 1000:
                print("質問は1000文字までです。")
                if args.question is not None:
                    return
                continue
            request = Request("http://%s:%d/ask" % (args.host, args.port),
                data=json.dumps({"question": question}, ensure_ascii=False).encode("utf-8"),
                headers={"Authorization": "Bearer " + token, "Content-Type": "application/json"})
            try:
                with opener.open(request, timeout=20) as response:
                    body = json.load(response)
                print("[%s] %s" % (body.get("mode", ""), body.get("answer", "回答なし")))
            except HTTPError as error:
                try:
                    body = json.loads(error.read(4096).decode("utf-8"))
                    print("エラー HTTP %d: %s" % (error.code, body.get("error", "応答エラー")))
                    diagnostics = body.get("diagnostics", {})
                    if isinstance(diagnostics, dict):
                        for field in ("exception", "google_http", "google_status", "google_reason"):
                            if field in diagnostics:
                                print("%s=%s" % (field, diagnostics[field]))
                except (ValueError, UnicodeError):
                    print("エラー HTTP %d" % error.code)
                finally:
                    error.close()
            except (URLError, OSError, ValueError):
                print("通信エラー。接続先・トークン・サーバー起動状態を確認してください。")
            if args.question is not None:
                return
    except (EOFError, KeyboardInterrupt):
        print()


if __name__ == "__main__":
    main()
