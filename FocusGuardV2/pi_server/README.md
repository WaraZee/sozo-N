# FocusGuard Wi-Fi警告サーバー

通常の疑似モードはPython標準ライブラリのみ。WindowsとRaspberry Piで同じコードを使います。
Python 3.9以降に対応。WindowsのPython 3.9.10と3.13.3でコンパイル・全モジュールのimport・疑似テストを確認しています。疑似モードはpipによるインストール不要です。
初期状態ではGPIO・モーター・音声出力を駆動しません。明示的に有効化したPi上でのみBuild HATベルを使えるコードを備えています。

## AI学習支援：テキスト質問（POST /ask）

この節は従来のクライアント用です。新しいAndroid APKはGemini REST APIに直接接続します。Piをベル専用で起動する場合、Gemini用SDKとAPIキーの設定は不要です。

### Android の AI学習チャット

1. Windows PC または Raspberry Pi で更新した Python サーバーを起動する。Pi での初回確認は「Raspberry PiへのAI配備と確認」の手順を使う。スマホから接続する場合は、起動コマンドの `--host` に `0.0.0.0` またはサーバー機器のLANアドレスを指定する。
2. スマホとサーバー機器を同じ Wi-Fi に接続する。アプリの「接続設定」にサーバー機器の IPv4 アドレス・ポート・既存の認証トークンを設定し、「接続テスト」を実行する。Windowsの場合は必要に応じてプライベートネットワークからの接続をファイアウォールで許可する。
3. 「AI学習チャット」で「微分の意味を教えて」と送信し、`Gemini` と表示された日本語回答を確認する。続けて「具体例を1つ挙げて」と送信し、微分の例が返ることを確認する。キー未設定時は `モック回答` と表示される。

従来の `{"question":"..."}` に加え、`POST /ask` は省略可能な `history` を受け取る。古い順に最大3組の `{"question":"...","answer":"..."}` を指定する。各質問は最大1000文字、各回答は最大8000文字。Android は最大50往復をメモリ内に保持し、直近3往復を送る。接続先や認証トークンを変更すると会話はリセットされる。サーバーは履歴を保存せず、従来の単発クライアントも利用できる。

既存の `FOCUSGUARD_TOKEN` で認証し、`{"question":"微分の意味を教えて"}` をPOSTします。
成功応答は既存の `service=focusguard`, `protocol=1` に `answer`、`mode=mock/gemini`、`model` を加えたJSONです。
質問は1〜1000文字。ベル出力を呼ばず、AI回答待ちでも `/alarm`・`/status` は別スレッドで処理します。
質問・回答・APIキー・SDK例外本文をログへ保存しません。会話履歴も保存しません。

### 最初にWindowsでモックを試す

GEMINI_API_KEYが未設定ならSDK不要・外部API呼出しなしで、明示的な日本語モック回答を返します。
既存のWindows起動手順でFOCUSGUARD_TOKENを設定し、ターミナルAでログモードのサーバーを起動してください。

```powershell
py -3.9 -m pi_server.server --host 127.0.0.1 --port 8000 --actuator log
```

ターミナルBでもサーバーと同じFOCUSGUARD_TOKENを環境変数に設定し、次を実行します。クライアントにGeminiのAPIキーは不要です。

```powershell
py -3.9 -m pi_server.ask_client
# 1回だけ試す場合
py -3.9 -m pi_server.ask_client --question "微分の意味を教えて"
# Piのサーバーへ質問する場合は --host PiのIPv4 を追加
```

対話入力は空行で終了。エラー時は日本語のメッセージとHTTPコードを表示します。
GEMINI_API_KEYが設定済みならモックではありません。モックで試したい場合はキー未設定の新しいサーバー環境を使ってください。

### 実APIのモデル・無料枠条件

2026年11月20日、[Google公式料金表](https://aistudio.google.com/docs/pricing#gemini-3.5-flash-lite)のStandard / Free Tierでテキスト入出力が無料と確認した `gemini-3.5-flash-lite` だけに固定しています。
リクエストでのモデル変更は受け付けず、別モデルやVertex AIへ自動移行しません。検索・ツール・音声・キャッシュ・バッチ・課金操作は使いません。
Google公式SDKはPython 3.9対応が明記された[google-genai 1.47.0](https://github.com/googleapis/python-genai/blob/v1.47.0/pyproject.toml)に固定しています。現行最新版はPython 3.9非対応なので、単純に最新版へ置き換えないでください。

実APIを使う前にGoogle AI Studioで、キーの所属プロジェクトが**課金未設定のFree Tier**であることを確認してください。課金アカウントをリンクしないでください。
この確認後にだけ `FOCUSGUARD_GEMINI_FREE_TIER_CONFIRMED=1` を設定します。これは操作者の確認フラグで、SDKが課金状態を検証するものではありません。
同じモデルでも課金済みプロジェクトのキーを使えば料金が発生し得ます。APIキーだけではプロジェクトの課金状態を判別できないため、コードのみで任意のキーの非課金を保証することはできません。課金済みキーを利用しない運用が必須です。[Google公式の課金説明](https://aistudio.google.com/docs/billing)
無料枠・モデル提供条件は変更され得ます。利用開始時にも公式表を再確認してください。利用できない場合はエラーで停止し、有料枠へ切り替えません。

WindowsでのSDK導入例（既存のシステム環境から隔離）：

```powershell
py -3.9 -m venv .venv-ai
.\.venv-ai\Scripts\python.exe -m pip install -r pi_server/requirements-ai.txt
# 無料プロジェクトを確認してから、キーを画面に表示せず入力
$apiSecret = Read-Host 'GEMINI_API_KEY' -AsSecureString
$env:GEMINI_API_KEY = [System.Net.NetworkCredential]::new('', $apiSecret).Password
Remove-Variable apiSecret
$env:FOCUSGUARD_GEMINI_FREE_TIER_CONFIRMED = '1'
# 同じFOCUSGUARD_TOKENも設定してから起動
.\.venv-ai\Scripts\python.exe -m pi_server.server --host 127.0.0.1 --port 8000 --actuator log
```

### Raspberry PiへのAI配備と確認

Windows のプロジェクト直下の PowerShell から、既存の Pi プロジェクトへ必要なファイルを送ります。Pi の IP が変わっている場合は置き換えてください。

```powershell
scp .\pi_server\server.py .\pi_server\study_assistant.py .\pi_server\requirements-ai.txt sozo@10.27.74.177:/home/sozo/FocusGuardV2/pi_server/
ssh sozo@10.27.74.177
```

Pi の Bash で実行します。Debian 11 の `python3-venv` が未導入なら `sudo apt-get update && sudo apt-get install -y python3-venv` を先に実行してください。SDK は仮想環境に導入します。`--system-site-packages` は既存のシステム側 Build HAT ライブラリを同じ仮想環境から参照できるようにする指定です。

```bash
cd /home/sozo/FocusGuardV2
python3 --version
python3 -m venv --system-site-packages .venv-ai
.venv-ai/bin/python -m pip install --prefer-binary -r pi_server/requirements-ai.txt
```

インストールが成功し、Google AI Studio で課金未設定の Free Tier プロジェクトを確認したら、同じ Pi の SSH セッションで以下を実行します。入力には既存の認証トークンを使います。秘密情報は入力中に表示されず、このテスト用のサブシェル内だけに保持します。

```bash
(
  read -rsp 'Gemini API key: ' GEMINI_API_KEY && printf '\n' &&
  read -rsp 'Existing FocusGuard token: ' FOCUSGUARD_TOKEN && printf '\n' &&
  test -n "$GEMINI_API_KEY" && test -n "$FOCUSGUARD_TOKEN" &&
  export GEMINI_API_KEY FOCUSGUARD_TOKEN FOCUSGUARD_GEMINI_FREE_TIER_CONFIRMED=1 &&
  .venv-ai/bin/python -m pi_server.server --host 0.0.0.0 --port 8001 --actuator log --database pi_server/data/ai-check.sqlite3
)
```

`actuator=LogActuator` を確認してください。確認用ポートは `8001` で、警告用の `8000` とデータベースを分けます。Android の監視を停止し、同じ Wi-Fi で既存の「接続設定」に Pi の IPv4・`8001`・同じトークンを設定して接続テストします。「AI学習チャット」で「微分の意味を教えて」と1回送り、`Gemini` と日本語の回答が表示されれば確認完了です。確認後は Ctrl+C でテストサーバーを終了し、Android の接続設定を使用中の警告用サーバーへ戻します。

本番の警告用ポートでAIも使う場合は、確認後に既存サーバーを再起動します。起動時の Python を `.venv-ai/bin/python` に替え、同じ環境変数を渡し、ポート・認証トークン・データベース・確認済みのモーター設定は従来の値を使います。

キー設定済み・無料プロジェクト確認フラグなしなら503で拒否し、APIを呼びません。SDK未導入／固定版不一致も503で表示します。
API上限429を受けると、そのサーバープロセスでは以降の質問も429で拒否します。利用状況を確認してから手動で再起動してください。自動再試行・別モデル・課金による継続はありません。
タイムアウトは15秒、同時質問は1件だけで待ち行列は作りません。質問エラーでもベル監視は継続します。

### 継続警告と切断時の停止

新しい APK は、25秒経過時に Android の警告音を開始し、認証付き `POST /alarm/session` で `start` を送ります。禁止アプリを検出し続けると約1秒間隔で `heartbeat` を送り、許可アプリ・ホームへの切替、画面OFF、監視停止で `stop` を送ります。Androidの警告音は端末のアラーム音量・設定に従います。

Pi は有効な更新が届かなくなってから最大4秒を目安に警告を打ち切ります。終了したIDの更新・再開始は受け付けません。従来の `POST /alarm` は旧APK向けの単発警告として利用できます。新APKから旧サーバーへ接続した場合はスマホの警告が動作し、Piを動かすにはサーバーも更新します。`GET /status` と `POST /ask` は従来どおり利用できます。

#### Windowsのログモードで確認

既存トークンを環境変数に設定し、プロジェクト直下の PowerShell で実行します。

```powershell
py -3.9 -m pi_server.server --host 0.0.0.0 --port 8000 --actuator log
```

スマホを同じWi-Fiへ接続し、PCのIPv4・ポート8000・同じトークンを設定します。Chromeを25秒以上表示してスマホの警告音と `Warning started` を確認します。ホームへ戻ると音が止まり、`reason=stop` が出ます。別の警告を開始したら、スマホ画面を変えずにPC側のWi-FiまたはLANを切り、`reason=timeout` を確認します。

#### Raspberry Piでの正式運用

正式構成は `focusguard-bell.service` と、既存の `maneki-sleep-watch.service` 用の `50-focusguard-bell.conf` で構成する。設定例は `pi_server/systemd/` にある。認証はPiのroot専用 `/etc/focusguard/bell.env` を両サービスで共有する。起動ログと状態は `systemctl status focusguard-bell.service maneki-sleep-watch.service` と `journalctl -u focusguard-bell.service` で確認できる。

Androidは従来の `/alarm/session`、居眠り監視はPiのループバック専用の `/alarm/sleep/session` を使う。片方だけが停止または期限切れになっても、もう片方が有効なら回転を続ける。電圧・SDK保護は両方に優先する。

電圧が許容範囲を外れるとベル出力だけを停止し、認証付き `/status` は応答を続ける。`actuator.protection` が `voltage_hold` の場合は、電源と機構の安全を確認し、Piのプロジェクト直下で `sudo /usr/bin/python3 -m pi_server.rearm` を実行する。範囲内の読値が3回続いたときに待機状態へ戻り、以前の警告は再開しない。`uart_fault` や `hardware_fault` の場合は原因を点検してからサービスを再起動する。

直接制御に戻す場合は、居眠り監視とFocusGuardの両サービスを停止し、`focusguard-bell.service` の自動起動を解除する。その後、`/etc/systemd/system/maneki-sleep-watch.service.d/50-focusguard-bell.conf` を退避し、`systemctl daemon-reload` を実行してから居眠り監視だけを起動する。Piに配置した元のファイルとパス一覧は配備時のバックアップにある。

#### 手動で試験構成を起動する場合

既存サーバーを停止してから、Windows のプロジェクト直下で次を実行します。

```powershell
scp .\pi_server\server.py .\pi_server\actuators.py .\pi_server\study_assistant.py .\pi_server\requirements-ai.txt sozo@10.27.74.177:/home/sozo/FocusGuardV2/pi_server/
```

Pi のプロジェクト直下で、既存トークンを設定したシェルから `python3 -m pi_server.server --host 0.0.0.0 --port 8000 --actuator log` を起動し、まず同じ手順でPi側のログを確認します。Geminiと併用する環境では、従来の仮想環境のPythonと環境変数を使います。

実機の連続駆動は、機構・電源・停止手段を確認してから、従来の検証済みBuild HAT起動引数に `--enable-continuous-bell` を追加して有効化します。開始時に `motor.start(speed)` を1回呼び、停止指示・通信切断・異常時に `motor.stop()` を要求します。電圧は回転中も定期確認します。`--motor-duration` は単発警告の設定です。`--motor-timeout` は連続駆動中にはSDK処理の停滞を検出するために使います。どちらも従来の設定値を使用してください。

まず従来の単発警告時間を超えて回転が続くことと、ホームへの切替で停止することを確認します。次に警告中にPi側のネットワークだけを切り、最後の更新から約4秒で停止し、再接続で再始動しないことを確認します。モーターが止まらなければ電源を切って確認を中断してください。この方式での実機確認は来週に行います。警告音はAndroid側で、Piスピーカーの出力は今後の作業です。

AIを含めた最小テスト（SDKがない環境ではSDK固有テストだけskip）：

```powershell
.\.venv-ai\Scripts\python.exe -m unittest discover -s pi_server -t . -p 'test_*.py' -v
```

## Windowsでの起動

プロジェクト直下のPowerShellで実行してください。

```powershell
$env:FOCUSGUARD_TOKEN = python -c "import secrets; print(secrets.token_urlsafe(32))"
# 表示したトークンをスマホに入力する。外部へ共有・コミットしないこと。
Write-Output $env:FOCUSGUARD_TOKEN
python -m pi_server.server --host 0.0.0.0 --port 8000
```

起動のたびに生成するとトークンが変わるため、Android側の設定も更新してください。
サーバーは環境変数からのみトークンを読み、値をログに出しません。
16〜256文字の空白なしASCII文字列が必要です。未設定では起動しません。
終了はCtrl+Cです。サーバー起動中はそのターミナルを開いておきます。

別のPowerShellで `ipconfig` を実行し、Wi-FiアダプターのIPv4アドレスを確認します。
スマホとPCを同じWi-Fiへ接続してください。スマホにはPCのWi-Fi側IPを入力します。
`0.0.0.0` はサーバーの待受指定です。`127.0.0.1` はスマホ自身を指すため、スマホ側の接続先には使いません。
Windows Defenderファイアウォールの確認が出た場合は、信頼できるプライベートネットワークのPython受信を許可してください。
届かない場合はTCP 8000受信、ゲストWi-Fiの端末分離、VPN、PCのIP変更を確認します。ファイアウォール全体を無効化する必要はありません。

## スマホでの操作

1. 最新APKをインストールし、FocusGuardの「接続設定」を開きます。
2. PCのWi-Fi側IPv4、ポート `8000`、サーバーと同じ認証トークンを入力して保存します。
3. 「接続テスト」で成功を確認します。`GET /status` だけを呼ぶため疑似ベルも鳴りません。
4. 使用状況アクセスと通知を有効にして「監視開始」を押し、Chromeを約30秒使用します。
5. ローカル通知に加え、PCのターミナルへ `MOCK bell + speaker activated: event_id=...` が1回表示されます。
6. サーバーを停止した状態でもChromeでローカル警告されることを確認します。サーバー再起動時に過去の警告は送信されません。新たな警告を試す場合は、許可アプリ／ホームを一度挟んで新しい25秒を計測します。

画面の通信表示は「直近の通信結果」で、常時接続を保証する表示ではありません。
接続設定はアプリ専用SharedPreferencesへ保存し、クラウドバックアップ・端末転送の対象から除外しています。
Android 14・15ではINTERNET権限とHTTP許可設定を利用します。既存targetSdk 37に合わせ、Android 17以降では接続テスト時にローカルネットワーク権限も要求します（Android 17の実機動作は未検証）。

## Raspberry Piでの起動

`pi_server` フォルダーをPiへコピーし、その親ディレクトリから実行します。

```bash
export FOCUSGUARD_TOKEN="$(python3 -c 'import secrets; print(secrets.token_urlsafe(32))')"
printf '%s\n' "$FOCUSGUARD_TOKEN"
python3 -m pi_server.server --host 0.0.0.0 --port 8000
```

Androidの接続先をPiのWi-Fi側IPと同じトークンへ変更します。出力は引き続きログだけです。
`--actuator` を省略した場合は常に `LogActuator` です。Windowsでも変更なくこの疑似動作を使います。

## Build HATベル（初期状態では無効）

`actuators.py` の `BuildHatActuator` は、ポートAで `motor.start(speed)` → 指定時間待機 → `motor.stop()` を行います。
初期設定は速度20、回転時間1.0秒です。ユーザー確認の「連続回転可能なベル機構」に合わせて変更し、角度・往復回数の設定は廃止しました。
通常起動では引き続き疑似出力です。今回の開発・テストでは実機を駆動していません。

実機モードの選択、有効化フラグ、確認済み電圧上下限は必須です。速度・時間・タイムアウトには以下の既定値があります。疑似から実機への自動切替はしません。

| 引数 | 内容 |
| --- | --- |
| `--actuator buildhat` | 実出力の選択。既定値は `log` |
| `--enable-motor` | 実機モードの明示的な許可 |
| `--motor-speed` | 速度設定値。整数1〜100、既定20 |
| `--motor-duration` | 回転時間（秒）。0より大きく30以下、既定1.0 |
| `--motor-min-voltage` / `--motor-max-voltage` | 機器に合わせて確認した電圧下限／上限。既定値なし |
| `--motor-timeout` | 全体のソフトウェア監視時間。既定5秒、回転時間より長く30秒以下 |

上の数値検証範囲は入力ミス防止のための制限であり、機構・電源の定格を示すものではありません。
実機モードはRaspberry Pi上だけで `buildhat` を遅延importします。Windowsでは有効化してもエラーとなります。
Piでは別途buildhatライブラリとUART設定が必要です。今回、インストールやPi設定の変更はしていません。
起動時と各警告の前に `Hat().get_vin()` を確認し、指定範囲外なら駆動を拒否します。起動だけではstart命令を出さず、POST /alarmで初めて回転します。

### 更新転送と実機での時間指定回転

Pi上の既存サーバーを停止し、PCのプロジェクト直下のPowerShellで実行します。ユーザー名・IP・配置先は実環境に置き換えてください。

```powershell
scp .\pi_server\actuators.py .\pi_server\server.py .\pi_server\test_actuators.py .\pi_server\test_server.py .\pi_server\README.md "ユーザー名@PiのIP:~/FocusGuardV2/pi_server/"
```

SQLiteの `data/events.sqlite3` やトークンは転送・上書きしません。Piのbashで、Androidと同じトークンと、使用電源で確認済みの電圧下限・上限を入力して起動します。電圧値はコードから推測しません。

```bash
cd ~/FocusGuardV2
read -r -s -p 'Androidと同じ認証トークン: ' FOCUSGUARD_TOKEN
printf '\n'
export FOCUSGUARD_TOKEN
read -r -p '確認済みの電圧下限(V): ' MOTOR_MIN_VOLTAGE
read -r -p '確認済みの電圧上限(V): ' MOTOR_MAX_VOLTAGE
python3 -m pi_server.server --host 0.0.0.0 --port 8000 \
  --actuator buildhat --enable-motor \
  --motor-speed 20 --motor-duration 1.0 --motor-timeout 5 \
  --motor-min-voltage "$MOTOR_MIN_VOLTAGE" --motor-max-voltage "$MOTOR_MAX_VOLTAGE"
```

その後、Androidで監視を開始しChromeを約30秒使用すると、警告受信時に速度20で1秒回転し停止します。
GET /statusやAndroidの接続テストでは回転しません。速度・時間は `--motor-speed`／`--motor-duration` で変更できます。
旧 `--motor-angle`／`--motor-cycles` は受け付けません。既存の起動スクリプトにあれば削除してください。

### 排他・停止・障害時の扱い

- 同時に操作できるのは1件だけです。別IDが動作中に届いた場合は503で破棄し、IDを記録して後から再実行しません。同一IDは既存のSQLite重複排除で抑止します。
- 正常終了・例外時には `motor.stop()` を呼びます。例外・電圧異常・停止失敗・タイムアウト後は故障状態を保持し、再起動まで新たな動作を拒否します。
- 独立したTimerが全体の時間超過を検知して `stop()` を試みます。Ctrl+C・SIGTERMでも停止を試みます。
- これはソフトウェア上の停止要求です。ライブラリや通信の停止処理自体が固まる場合、プロセス強制終了、機器・配線の故障に対する物理停止は保証しません。独立した電源遮断手段を用意し、機構・停止方法を実機で確認する必要があります。
- sozo-Nの居眠り監視など、同じBuild HATを操作する別プログラムは同時起動しないでください。排他はこのサーバープロセス内を対象にしています。
- 動作中の警告をため込むキューはありません。スピーカー出力は引き続き未実装です。

GET /statusは駆動せず、`mode=BuildHatActuator` と `actuator.enabled/busy/faulted/closed/port` を返します。
診断用に `fault_reason`（最初の故障段階と例外種別）、`last_voltage`、`min_voltage`、`max_voltage`、`speed`、`duration_seconds` も返します。GETのために新たなHAT操作は行いません。
POST /alarmは回転・停止要求の終了後に、既存の `result=executed` と `mode=BuildHatActuator` を返します。HTTP形式は変更していません。
通信と処理の合計がAndroidの読取タイムアウト1.5秒を超えると、スマホ側では応答不明でもPi側の動作が続く場合があります。自動再送は行いません。ソフトウェア監視時間とは別の制約です。
今回Androidコードは変更していないため、既存アプリの成功表示に旧方式の「ベル往復完了」という文言が残ります。実際の出力は時間指定回転です。

### RuntimeErrorで動かない場合の診断

出力例外と初期化例外はPiのログへtracebackを残します。電圧範囲外の場合は実測値と上下限を記録します。
最初の故障理由を `/status` に保持するため、後続要求の「故障中」で原因を失いません。
例: `fault_reason=voltage_check:MotorVoltageError` は電圧チェックによる停止です。`last_voltage` と上下限を比較してください。
故障状態は自動解除しません。原因を確認・対処してから、操作者が再起動してください。SQLiteの警告履歴を消して再送する必要はありません。

2026年11月13日の実機では、設定7.2〜8.8Vに対して8.75〜8.82Vの揺れを確認しました。
上限を広げず、チェックを通った要求で速度20・1秒、その後既存機構に合わせて速度100・1秒を試験しました。
Android 14のChrome監視からの警告で速度100・1秒の回転ログと、ユーザーによる実際のベル鳴動を確認済みです。
Piの今回の稼働設定は `--motor-speed 100 --motor-duration 1.0 --motor-timeout 5 --motor-min-voltage 7.2 --motor-max-voltage 99`（2026-12-04 変更。充電直後の電池が8.82V前後で上限8.8Vに引っかかり鳴らなかったため、チームの判断で上限を実質なしにした。上限は値が必須なので99を入れている。下限7.2Vは維持）。コードの既定速度は20を維持しています。
電圧の揺れ自体は未解消なので、将来の同じ保護停止が起こらないことを保証するものではありません。

## HTTP仕様

両エンドポイントで `Authorization: Bearer <トークン>` が必要です。

| エンドポイント | 内容 |
| --- | --- |
| GET /status | 200: `service=focusguard`, `protocol=1`, `status=ok`, 出力モジュール名 |
| POST /alarm | JSONの `event_id`（正規形UUID文字列）と `created_at_ms`（Unix時刻ミリ秒）を受信 |

POST成功は200で `result=executed`、同じIDは200で `result=duplicate`。両方に `event_id` を返します。
不正トークン401、不正データ400、大きすぎる本文413、古い／未来のイベント408、出力失敗500、記録失敗／モーター動作中503です。
スマホとPC／Piは自動日時設定を有効にしてください。受信時に10秒を超えて古いイベントや、5秒を超えて未来のイベントは作動させません。小さな機器間の時刻差には5秒の許容を設けています。

Androidは1警告につきUUIDを1つ作成し、1回だけPOSTします。接続・読取のタイムアウトはそれぞれ1.5秒、リダイレクト・自動再送は無効です。未設定・通信中・失敗時の警告は保存しません。
通信は監視とは別のIO処理で、停止・再開後や再接続時のまとめ送りを行いません。
送信済みの要求がタイムアウトした場合、サーバーで処理されたかは不明になる場合があります。この場合も再送しません。

サーバーは実行前にIDをSQLiteへ保存し、同時受信やプロセス再起動をまたいで同じIDを再実行しません。
`data/events.sqlite3` はローカル専用・Git対象外です。削除すると重複記録が失われます。
出力途中の障害や保存直後のクラッシュでは警告を失う可能性があります。重複実行防止を優先し、自動復旧で再作動させません。
将来の実出力モジュールは、受信した要求を内部キューへ長時間ため込まない構成にしてください。

HTTPのトークンと内容は暗号化されません。信頼できるLAN内の試作品用であり、外部インターネットへの公開やポート転送は行わないでください。
Androidの入力先はRFC1918のIPv4とループバックに限定し、ホスト名・公開IP・リダイレクト先へは送りません。

## 基本テスト

```powershell
python -m unittest pi_server.test_actuators pi_server.test_server -v
```

疑似Motorで速度・回転時間・停止、排他、異常停止・時間超過・故障保持を確認し、実際のループバックHTTPで接続確認、認証、同時重複、永続記録の再利用、古い／未来の警告拒否、出力失敗後の再実行防止を確認します。実機ライブラリをロードせず、モーターは動かしません。
これはスマホのWi-Fi経由やPiのハードウェア動作の確認ではありません。

## Bullseye / Python 3.9への更新転送

OSやPythonのアップグレードは不要です。稼働中サーバーをCtrl+Cで停止してから、PCのプロジェクト直下のPowerShellで次の変更ファイルを転送してください。
`ユーザー名`、`PiのIP`、保存先の `~/FocusGuardV2` は実際の値・配置に置き換えます。

```powershell
scp .\pi_server\actuators.py .\pi_server\server.py .\pi_server\test_actuators.py .\pi_server\test_server.py .\pi_server\README.md "ユーザー名@PiのIP:~/FocusGuardV2/pi_server/"
```

これは既存のpi_server一式が配置済みの環境向けの差分転送です。`data/events.sqlite3`、認証トークン、Pi側の環境設定は転送・削除・上書きしません。
既存の `test_actuators.py` など他のPythonファイルも保持してください。
Pi側ではpi_serverの親フォルダーに移動し、次を実行します。

```bash
cd ~/FocusGuardV2
python3 --version
python3 -m compileall -q pi_server
python3 -m unittest pi_server.test_actuators pi_server.test_server -v
```

テストは疑似Motorのみを使い、実機を動かしません。既存と同じ `FOCUSGUARD_TOKEN` を環境変数に設定してから、明示的にログモードで再起動してください。

```bash
python3 -m pi_server.server --host 0.0.0.0 --port 8000 --actuator log
```

`--enable-motor` は指定しません。既存の起動スクリプト／サービスを使う場合も、実機モードの引数を付けずに起動してください。
今回の修正はOptional型注釈とPython 3.9のsocket.timeout例外の互換対応です。HTTP認証・重複排除・モーターの有効化条件や制御手順は変更していません。

### 開発者向けの実機HTTPテスト

`:app:assembleDebug` と `:app:assembleDebugAndroidTest` でAPKを生成した後、接続した実機を指定できます。

```powershell
python -m pi_server.device_smoke --adb "Android SDKのplatform-tools/adb.exeのパス" --serial "adb devicesの端末ID" --host "PCのWi-Fi側IPv4"
```

生成APKを実機へ更新インストールし、一時トークン・一時DB・疑似出力でGET、POST、同一ID重複を検証します。
アプリの保存済み接続設定は変更しませんが、APK更新・テストによって実行中の監視は中断されます。終了後は必要に応じて画面から監視を開始してください。
テスト完了後に一時サーバーを停止します。USBインストール時に端末上で許可が必要な機種もあります。
`--host 127.0.0.1 --usb` ではUSB経由の同じテストができますが、Wi-Fiやファイアウォールの確認にはなりません。

公式参照: [Android HTTP設定](https://developer.android.com/privacy-and-security/security-config)、[ローカルネットワーク権限](https://developer.android.com/privacy-and-security/local-network-permission)。
