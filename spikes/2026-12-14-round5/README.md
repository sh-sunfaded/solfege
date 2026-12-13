# spikes/2026-12-14-round5 (使い捨て実験)

第5回実測 (`docs/review/2026-12-14-review-round4.md` §8) の最小コード。本実装ではない。数値は Linux x86_64 のクラウド環境 (CPU のみ、GPU なし) で取った。

| ディレクトリ | 内容 | 主な結果 |
|---|---|---|
| `reactive/` | 自前リアクティブコアの最小実装 (Rx、Var/Mapped/Combined/Observer/Owner、ランク順 flush) を wasm で回す (C6)。glue は 2.13.18、本体は Scala 3.10.1 | HUD 100 行全更新 p50 0.9 ms / p99 1.3 ms。数値のみ 0.10 ms。グリッチ 0 件。GC 停止 1.5〜5 ms |
| `reactive/harness/c6.c` | wasmtime v51 で bench_frame を回すハーネス。`PULLEY=1` で Pulley インタプリタ | Pulley は約 9 倍遅い (`c6-pulley.log`) |
| `yoga/` | Yoga v3.0.2 の C ベンチ (C11/C13 のレイアウト部分) と measure 呼び出し回数 | 211 ノードで 1 テキスト dirty 0.065 ms、全体 0.46 ms |
| `yoga-sn/` | Scala Native 0.5.13 + Scala 3.10.1 から Yoga をリンクし、measure を C shim → Scala `CFuncPtr` で呼ぶ (C11) | C の measure とほぼ同じ速さ。`-lstdc++` でリンク可 |
| `text/` | HarfBuzz 15.1.0 + FreeType 2.15.0 のシェーピング・ラスタ計測 (`bench.c`)、SDF の spread 別コスト (`sdf.c`)、AA と SDF の見比べ画像 (`render.c`、C10) | 100 行シェーピング 0.115 ms、SDF 生成 0.4〜4 ms/グリフ |
| `sokol/` | sokol_gfx @2d763a0 の GL core を EGL surfaceless (Mesa llvmpipe) で動かし、staging buffer → `sg_copy_buffer_to_image` のアトラス更新と、transient 頂点 + scissor 切替の CPU 送出時間を測る (C9) | 2000 クワッド + 10 グリフ更新で CPU 送出 p50 0.22 ms。GPU 時間は llvmpipe なので参考外 |

ホスト側の Scala 3.10.1 確認は `spikes/2026-12-14-round4/native-host/` をそのまま `-Dsv=3.10.1` で使った (下記)。

## 再現手順 (Linux x86_64)

```sh
# 前提: round4 の README と同じ (JDK 21, sbt 2.1.2, clang, libgc-dev, wasmtime v51.0.0 C API)
C=/opt/tools/wasmtime-v51.0.0-x86_64-linux-c-api
DEPS=/work/deps   # 依存のソースを置く場所 (yoga-sn/build.sbt がこのパスを参照する)

# 依存の取得とビルド
git clone --branch v3.0.2 --depth 1 https://github.com/facebook/yoga $DEPS/yoga
cmake -S $DEPS/yoga/yoga -B $DEPS/yoga/build -G Ninja -DCMAKE_BUILD_TYPE=Release && ninja -C $DEPS/yoga/build
git clone --branch VER-2-15-0 --depth 1 https://gitlab.freedesktop.org/freetype/freetype $DEPS/freetype
git clone --branch 15.1.0 --depth 1 https://github.com/harfbuzz/harfbuzz $DEPS/harfbuzz
#   freetype と harfbuzz は CMake で静的ビルド (harfbuzz は -DHB_HAVE_FREETYPE=ON)
git clone https://github.com/floooh/sokol $DEPS/sokol && git -C $DEPS/sokol checkout 2d763a0
#   フォント: google/fonts の ofl/notosansjp と ofl/mplus1p (sparse clone)

# host を Scala 3.10.1 で (round4 の native-host)
cd ../2026-12-14-round4/native-host && sbt -batch -Dsv=3.10.1 -Dgc=immix nativeLink

# C6 自前コア
cd reactive && sbt -batch "app/fullLinkJS"
gcc -O2 -I$C/include harness/c6.c $C/lib/libwasmtime.a -lpthread -ldl -lm -o c6
W=target/out/sjs1/scala-3.10.1/app/app-opt/main.wasm
DEADLINE=1000 ./c6 $W 20000          # 計測用に deadline を長く
DEADLINE=4 ./c6 $W 20000             # 既定 4ms: シナリオ 2 以降で GC 停止による trap が出る
PULLEY=1 DEADLINE=100000 ./c6 $W 1000

# Yoga
g++ -O2 -I$DEPS/yoga yoga/bench.c $DEPS/yoga/build/libyogacore.a -o ybench && ./ybench
cd yoga-sn && sbt -batch run

# テキスト (FreeType / HarfBuzz の include と静的 lib を指定)
gcc -O2 text/bench.c -I$DEPS/freetype/include -I$DEPS/harfbuzz/src \
    $DEPS/harfbuzz/build/libharfbuzz.a $DEPS/freetype/build/libfreetype.a -lstdc++ -lm -o tbench
./tbench NotoSansJP[wght].ttf; ./tbench MPLUS1p-Regular.ttf

# sokol (要 libgl-dev libegl-dev、Mesa)
gcc -O2 -I$DEPS/sokol sokol/c9.c -lGL -lEGL -lm -o c9 && ./c9 1000
```

ログ: `reactive/c6-*.log`、`yoga/*.log`、`text/*.log`、`sokol/c9.log`。画像: `text/c10-*.png` (各行の上が AA ビットマップ、下が SDF)。
