# スマホ（Termux）に置くスクリプト

居眠りを検知したときにスマホとバンドを鳴らし、停止通知から止めるスクリプトです。
スマホ本体の `~/maneki/` に置いて使います。

| ファイル | 役割 |
|---|---|
| `wake.sh` | バンドを着信のように振動させ、通知とスマホのアラームを鳴らす |
| `stop.sh` | バンドの振動、スマホのアラーム、通知を止めて音量を元に戻す |

このフォルダにあるファイルは、スマホ本体の実機から取得した内容です。

## 必要なもの

- Termux
- Termux:API
- Gadgetbridge
- ポート8022で動く `sshd`
- ラズパイから鍵認証でスマホへ接続できること

## スマホへの配置

スマホでTermuxを開き、次のコマンドを実行します。

```sh
mkdir -p ~/maneki
chmod 700 ~/maneki
pkg install openssh termux-api
sshd
```

PCからラズパイ経由でなく、このリポジトリのファイルを直接スマホへ送る場合は、
ラズパイで次のコマンドを使います。

```sh
scp -P 8022 phone/wake.sh u0@スマホのIP:~/maneki/wake.sh
scp -P 8022 phone/stop.sh u0@スマホのIP:~/maneki/stop.sh
ssh -p 8022 u0@スマホのIP 'chmod 700 ~/maneki/wake.sh ~/maneki/stop.sh'
```

スマホの通知から `stop.sh` を呼ぶため、スマホ側の通知権限と
Termux:APIの権限も確認してください。

## 動作確認

スマホでTermuxを開いたまま `sshd` を起動し、ラズパイで確認します。

```sh
python3 ~/sozo-N/sleep_watch/phone_finder.py
ssh -p 8022 u0@スマホのIP 'sh -n ~/maneki/wake.sh && sh -n ~/maneki/stop.sh'
```

## タイマーの読み上げにスマホを使う

タイマーの音声入力と認識はラズパイのUSBマイクで行い、案内と終了音声だけスマホのスピーカーから読み上げます。
スマホでTermuxとTermux:APIを使える状態にし、`sshd`を起動してから、ラズパイで実行します。
音声認識の準備ができると、スマホが「起動しました」と読み上げます。

```sh
python3 ~/sozo-N/mic/maneki_timer.py
```

### ラズパイ起動時に自動で待ち受ける

ラズパイで一度だけ次を実行すると、起動時にタイマーが開始し、停止するまで自動で再起動します。
スマホのTermux/`sshd`がまだ使えない場合も、タイマーは10秒おきに再試行します。

```sh
sudo install -m 644 ~/sozo-N/tools/maneki-timer.service /etc/systemd/system/maneki-timer.service
sudo systemctl daemon-reload
sudo systemctl enable --now maneki-timer.service
```

状態とログは次で確認できます。

```sh
systemctl status maneki-timer.service
journalctl -u maneki-timer.service -f
```

### 居眠り判定をラズパイ起動中ずっと動かす

居眠り監視とカメラ解析は、タイマーとは独立してラズパイ起動時に開始します。
タイマーが未設定でも監視を続け、目を開けてアラームが止まった後も判定は継続します。
カメラと心拍数を組み合わせて判定します（`sleep_watch/judges.py` の案3）。

- 心拍がふだんより下がっているとき：目を3秒閉じる、または顔が10秒見えないとアラーム
- 心拍がふつう、または心拍が届いていないとき：目を20秒閉じるとアラーム

アラームではモーターとスマホのアラームが動作します。

スマホが見つからない場合もカメラ判定とモーター警報は継続し、スマホ通知は利用できません。
誤検知でもモーターが動く可能性があるため、実機確認では動作範囲に注意してください。

#### 使い始める前に：バンドを着けて心拍数を共有する

1. Xiaomi Smart Band 10 を手首に着ける
2. バンドの設定で「心拍数の共有」をオンにする（しばらくすると自動でオフになるため、**使うたびに毎回オン**にする）
3. 共有を始めてから最初の2分間は、起きた状態で座っている（この2分の平均を「起きている時の心拍」の基準にする）

共有がオフのままでも止まらずに動きますが、心拍なしの「目を20秒閉じたら」の判定だけになります。
バンドの心拍の共有と、Gadgetbridge によるスマホからの振動は同時に使えます。

#### 自動起動の設定

```sh
sudo install -m 644 ~/sozo-N/tools/maneki-camera.service /etc/systemd/system/maneki-camera.service
sudo install -m 644 ~/sozo-N/tools/maneki-heart.service /etc/systemd/system/maneki-heart.service
sudo install -m 644 ~/sozo-N/tools/maneki-sleep-watch.service /etc/systemd/system/maneki-sleep-watch.service
sudo systemctl daemon-reload
sudo systemctl enable --now maneki-camera.service maneki-heart.service maneki-sleep-watch.service
```

状態やログは次で確認できます。

```sh
systemctl status maneki-camera.service maneki-heart.service maneki-sleep-watch.service
journalctl -fu maneki-camera.service -u maneki-heart.service -u maneki-sleep-watch.service
cat /tmp/maneki_heart.json   # 今の心拍・基準・判定（awake=ふつう / sleepy=下がった）
```

`maneki-heart` はバンドが見つかるまで探し続け、切れても自動でつなぎ直します。
