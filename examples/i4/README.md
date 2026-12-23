# examples/i4 — 操作の検査と計測 (I4)

SPEC §11 の I4。マウスやキーの入力が、イベント → 差分 → 描画と進んで同じフレームの画素になるまでを、本物の wasm と描画で通して確かめる。結果は `docs/increments/2026-12-23-i4.md`。

入力の規則の細かい所 (当たり判定、フォーカスの移り方、モーダル、スクロールの引き継ぎなど) は `solfege-game` の単体テストが見る。でたらめな操作で不変条件を確かめるのもそちら (`InputFuzzTest`)。

## 構成

| ディレクトリ | 内容 |
|---|---|
| `ui/` | 店の画面 (一覧・個数・確認の窓・お礼) と、計測用の画面。topic で切り替える |
| `app/` | ランナー `i4`。店の相手をするゲームの役も兼ねる。CHECK が 1 つでも FAIL なら終了コード 1 |
| `golden/gl/` `golden/d3d11/` | ゴールデン画像。Linux の OpenGL (llvmpipe) と Windows の Direct3D 11 (WARP) |
| `logs/` | 記録に使った実行のログ |

買い物の規則 (値段の足し引きや、買えるかどうか) は `app/` にあり、`ui/` は「これを何個買いたい」と頼むだけ。ゲームに組み込むときの分担の見本でもある。

## 動かし方

リポジトリのルートで実行する。前提は [README](../../README.md#必要環境) と同じ。

```sh
scripts/run-i4.sh          # ビルド → 単体テスト → ABI 検証 → 検査と計測 (結果は out/i4/)
scripts/run-i4.sh check    # ビルド済みのものを検査だけ
scripts/run-i4.sh golden   # いまの出力をゴールデン画像として保存する。差を目で確かめてからコミットする
```

ランナーを直接呼ぶ場合:

```sh
i4 verify main.wasm [--golden examples/i4/golden] [--out out/i4] [--fonts deps/vendor] [--update] [--frames 1500] [--hardware]
i4 bench  main.wasm [--frames 5000] [--hardware]
```

`verify` の `--frames` は、でたらめな操作を続けるフレームの数。Windows のゴールデン画像の取り込み方、描画命令だけの費用の測り方は [examples/i2](../i2/README.md) と同じ。
