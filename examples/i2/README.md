# examples/i2 — 描画の検査と計測 (I2)

SPEC §11 の I2。`solfege-ui` で書いた画面を wasm にし、sokol_gfx で描いた画素を読み返して確かめる。結果は `docs/increments/2026-12-23-i2.md`。

## 構成

| ディレクトリ | 内容 |
|---|---|
| `ui/` | 検査用の画面 5 枚 (図形 / 切り抜き / 重なりの順 / 画像 / HUD)。topic で切り替える |
| `app/` | ランナー `i2`。CHECK が 1 つでも FAIL なら終了コード 1 |
| `golden/gl/` `golden/d3d11/` | ゴールデン画像。Linux の OpenGL (llvmpipe) と Windows の Direct3D 11 (WARP) |
| `logs/` | 記録に使った実行のログ |

画面のない環境で sokol を動かす部分は `examples/stage/` にある。どちらの OS も CPU で描くドライバを使うので、GPU も画面も要らない。

## 動かし方

リポジトリのルートで実行する。前提は [README](../../README.md#必要環境) と同じ。

```sh
scripts/run-i2.sh          # ビルド → 単体テスト → ABI 検証 → 画素の検査と計測 (結果は out/i2/)
scripts/run-i2.sh check    # ビルド済みのものを検査だけ
scripts/run-i2.sh golden   # いまの出力をゴールデン画像として保存する。差を目で確かめてからコミットする
```

Windows のゴールデン画像は CI で作る。検査に落ちると描いた画像がログに書かれるので、そこから取り込む (目で確かめてからコミットする):

```sh
python3 -I scripts/images.py load <Windows の job のログ> i2 examples/i2/golden
```

ランナーを直接呼ぶ場合:

```sh
i2 verify main.wasm [--golden examples/i2/golden] [--out out/i2] [--update] [--hardware]
i2 bench  main.wasm [--frames 5000] [--hardware]
```

`--hardware` は実物の GPU で描く。ゴールデン画像と合わない画素があると、違いを強調した画像が `out/i2/<バックエンド>/<画面>.diff.png` に出る。

描画命令を出す費用だけを測るには、Linux で `GALLIUM_NOOP=1 GALLIUM_THREAD=0` を付ける (命令を捨てるドライバになる)。CPU で描くドライバでは、頂点の計算が描画命令の時間に混ざるため。
