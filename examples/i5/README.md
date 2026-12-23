# examples/i5 — レイアウトと基本ウィジェットの検査と計測 (I5)

SPEC §11 の I5。フレックスボックスのレイアウトが CSS と同じ答えになること、変わった所だけを計算した結果が全体を計算した結果とちょうど同じになること、基本ウィジェットがマウスでもキーボードでも使えることを確かめる。結果は `docs/increments/2026-12-23-i5.md`、レイアウトの決まりは SPEC §6.1。

ウィジェット 1 つずつの動きは `solfege-ui` の単体テスト (`WidgetTest`) が見る。

## 構成

| ディレクトリ | 内容 |
|---|---|
| `answers/` | レイアウトの答案。例と、すべての要素の位置と大きさの答え |
| `ui/` | 設定の画面 (ウィジェット)、並べ方の見本、会話、HUD、長い一覧、でたらめな画面。topic で切り替える |
| `app/` | ランナー `i5`。設定の画面の相手をするゲームの役も兼ねる。CHECK が 1 つでも FAIL なら終了コード 1 |
| `golden/gl/` `golden/d3d11/` | ゴールデン画像。Linux の OpenGL (llvmpipe) と Windows の Direct3D 11 (WARP) |
| `logs/` | 記録に使った実行のログ |

## 動かし方

リポジトリのルートで実行する。前提は [README](../../README.md#必要環境) と同じ。

```sh
scripts/run-i5.sh          # ビルド → 単体テスト → ABI 検証 → 検査と計測 (結果は out/i5/)
scripts/run-i5.sh check    # ビルド済みのものを検査だけ
scripts/run-i5.sh golden   # いまの出力をゴールデン画像として保存する。差を目で確かめてからコミットする
```

ランナーを直接呼ぶ場合:

```sh
i5 layout examples/i5/answers/*.txt       # 答案と照らし合わせる
i5 same   [--from 0] [--worlds 400]       # でたらめな木をでたらめに変え、差分の計算と全体の計算を比べる
i5 faults                                 # 計算できない指定から立ち直る
i5 moves                                  # 位置だけの変化では、Yoga も文字の計測も呼ばない (I6 で追加)
i5 verify main.wasm [--golden examples/i5/golden] [--out out/i5] [--fonts deps/vendor] [--update] [--frames N] [--seed N] [--deadline ミリ秒] [--hardware]
i5 bench  main.wasm [--frames N] [--hardware]
```

`same` の `--from` は種の始まり。レイアウトを直したときは、種を変えて 1 万本ほど通す。`verify` の `--frames` と `--seed` は、でたらめに変わる画面で「差分を当て続けた画面」と「全量から作り直した画面」を比べる試験の長さと種。Windows のゴールデン画像の取り込み方、描画命令だけの費用の測り方は [examples/i2](../i2/README.md) と同じ。

## 答案

| ファイル | 例の数 | 答え |
|---|---|---|
| `flex.txt` | 110 | Chromium に測らせたもの。例は手で書いた |
| `random.txt` | 216 | 同じ。例はでたらめに作ったもので、CSS との違いに当たるものは除いてある |
| `differs.txt` | 29 | CSS と違う結果になる例。Yoga の答えを固定してある |
| `images.txt` | 10 | 画像の大きさ。決まりが CSS と違うので、手で計算した |

答えは、レイアウトの実装とは別に作られたブラウザーから取る。例を足したら、答えを埋めて確かめる (Node.js と Playwright が要る)。

```sh
node scripts/flex_answers.js            # flex.txt と random.txt の答えを書き直す
node scripts/flex_answers.js --check    # 答えがいまの Chromium と同じか、differs.txt の例が本当に違うかを調べる
i5 record examples/i5/answers/differs.txt   # differs.txt の答えを、いまの結果で書き直す
```

例の書き方は `scripts/flex_answers.js` の先頭にある。
