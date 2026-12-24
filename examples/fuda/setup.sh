#!/usr/bin/env bash
# 見本のゲーム「祓い札」を作る。Solfege のスナップショット版を、まずこの機械に入れるところから始める。
#
#   examples/fuda/setup.sh
#
# 2 回目からは、examples/fuda で `sbt game/nativeLink` だけでよい。Solfege のソースを変えたら、もう一度これを動かす。
set -euo pipefail
cd "$(dirname "$0")/../.."

python3 -I deps/fetch.py wasmtime sokol stb yoga harfbuzz freetype mplus1p-regular mplus1p-bold

# ~/.ivy2/local に、この版の Solfege を置く
sbt "irJVM/publishLocal; irJS/publishLocal; irNative/publishLocal; uiAbi/publishLocal; uiJS/publishLocal; \
hostNative/publishLocal; layoutNative/publishLocal; gfxNative/publishLocal; textNative/publishLocal; gameNative/publishLocal; precompile/publishLocal"

cd examples/fuda
sbt "coreJVM/testFull; game/nativeLink"
echo "できました。examples/fuda で次を動かすと始まります: target/out/native0.5/scala-3.10.1/fuda/fuda"
