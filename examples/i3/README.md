# examples/i3 — 文字の検査と計測 (I3)

SPEC §11 の I3。日本語の整形・行分割・字形の絵を、既知答案と別の実装の両方に照らして確かめる。結果は `docs/increments/2026-12-23-i3.md`。

## 構成

| ディレクトリ | 内容 |
|---|---|
| `ui/` | 検査用の画面 (大きさごとの見え方 / 組み方 / 図形との混在 / HUD / 本文)。topic で切り替える |
| `app/` | ランナー `i3`。CHECK が 1 つでも FAIL なら終了コード 1 |
| `answers/shaping.txt` | 整形の答案。`scripts/shaping_answers.py` が、別の版の HarfBuzz とフォントの表から作る |
| `golden/gl/` `golden/d3d11/` | ゴールデン画像。Linux の OpenGL (llvmpipe) と Windows の Direct3D 11 (WARP) |
| `logs/` | 記録に使った実行のログ |

検査に使うフォント (M PLUS 1p、Noto Sans JP) は repo に入れず、`deps/fetch.py` が `deps/vendor/` に置く。

## 動かし方

リポジトリのルートで実行する。前提は [README](../../README.md#必要環境) と同じ。

```sh
scripts/run-i3.sh          # ビルド → 単体テスト → ABI 検証 → 検査と計測 (結果は out/i3/)
scripts/run-i3.sh check    # ビルド済みのものを検査だけ
scripts/run-i3.sh golden   # いまの出力をゴールデン画像として保存する。差を目で確かめてからコミットする
```

ランナーを直接呼ぶ場合:

```sh
i3 verify main.wasm [--golden examples/i3/golden] [--out out/i3] [--fonts deps/vendor] [--update] [--hardware]
i3 bench  main.wasm [--frames 5000] [--hardware]
```

Windows のゴールデン画像の取り込み方、描画命令だけの費用の測り方は [examples/i2](../i2/README.md) と同じ。

答案と内蔵フォントを作り直すには、fontTools 4.69.1 と uharfbuzz 0.57.0 の入った Python で次を実行する (`--check` を付けると照合だけ)。

```sh
python3 scripts/shaping_answers.py
python3 scripts/builtin_font.py
```
