# examples/i6 — 見本のゲーム「灯守」と、つないだ状態での検査 (I6)

SPEC §11 の I6。小さなアクションゲームに Solfege をつなぎ、本物のウィンドウで操作できること、UI のフレーム時間、起動にかかる時間を確かめる。結果は `docs/increments/2026-12-23-i6.md`。

ゲームに組み込むときの手本としても読める。UI の側は `ui/`、ゲームの側は `game/` の `Game.scala` (UI とのやり取り) と `Window.scala` (sokol_app のウィンドウ)。

## 遊ぶ

影の森で、かがり火を 90 秒守るゲーム。リポジトリのルートで実行する (フォントを `deps/vendor/` から読む)。

```sh
python3 deps/fetch.py && sbt i6Game/nativeLink
target/out/native0.5/scala-3.10.1/i6-game/i6-game
```

Linux ではウィンドウを X11 で開く。Wayland のセッションでは Xwayland が要る (無ければ、理由を出して終了コード 1 で終わる)。

W A S D で歩く、左クリックで灯の玉を投げる、Space ではらい火、1 で薬、E で近くの人と話す、Esc で休む。

## 構成

| ディレクトリ | 内容 |
|---|---|
| `contract/` | ゲームと UI の約束。topic とイベントの番号と型。両方からコンパイルされる |
| `ui/` | UI (Scala.js → wasm)。題名、HUD、名札と数字、お知らせ、会話、休む画面、設定、終わりの画面 |
| `game/` | ゲーム本体 (`Sim`・`Scenery`)、UI とのつなぎ (`Game`)、ウィンドウ (`Window`)。UI の `.cwasm` は実行ファイルに入る |
| `app/` | ランナー `i6`。ゲームを台本や自動操作で動かして確かめる。CHECK が 1 つでも FAIL なら終了コード 1 |
| `golden/gl/` `golden/d3d11/` | ゴールデン画像。Linux の OpenGL (llvmpipe) と Windows の Direct3D 11 (WARP) |
| `logs/` | 記録に使った実行のログ |

## 検査

前提は [README](../../README.md#必要環境) と同じ。Linux では、本物のウィンドウの検査に Xvfb と XTEST (`apt install xvfb libxtst-dev`) も使う。

```sh
scripts/run-i6.sh          # ビルド → 単体テスト → ABI 検証 → 検査と計測 (結果は out/i6/)
scripts/run-i6.sh check    # ビルド済みのものを検査だけ
scripts/run-i6.sh golden   # いまの出力をゴールデン画像として保存する。差を目で確かめてからコミットする
```

ランナーを直接呼ぶ場合:

```sh
i6 verify [--golden examples/i6/golden] [--out out/i6] [--update]   # 画面のない舞台で、台本どおりに遊ぶ
i6 window [--golden dir] [--out dir]                                # 本物のウィンドウを開き、OS の側から操作する
i6 soak   [--frames 60000]                                          # 自動操作で長く遊ぶ
i6 bench  [--frames 5000]                                           # 遊びながら UI のフレーム時間を測る
i6 start  [--times 10] [--broken]                                   # 起動の内訳
i6 play   [--seconds 20]                                            # 本物のウィンドウで、自動操作で遊びながら測る
```

共通の指定は `--assets` (フォントのフォルダ) と `--deadline` (1 フレームの制限時間、ミリ秒)。`window` と `play` のほかは `--hardware` で GPU を使う。

**実物の GPU で測る**には、画面のある機械で `i6 play --seconds 60` を動かす。

`start --broken` は、中の `.cwasm` が 1 バイト化けた実行ファイルで使う (`run-i6.sh` が写しを作る)。照合で気づき、`.wasm` をその場でコンパイルして遊べることを確かめる。
