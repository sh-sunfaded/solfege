#!/usr/bin/env bash
# シェーダを変換して C のヘッダを作り直す (Linux のみ)。出力はリポジトリに入れてあるので、ふだんのビルドには要らない。
#
#   scripts/shaders.sh          作り直す
#   scripts/shaders.sh --check  リポジトリのものと一致するか確かめる (CI)
set -euo pipefail
cd "$(dirname "$0")/.."

src=solfege-gfx/native/src/main/shaders/slf_ui.glsl
dst=solfege-gfx/native/src/main/resources/scala-native/slf_ui.glsl.h

python3 -I deps/fetch.py sokol-shdc
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
deps/vendor/sokol-shdc/sokol-shdc --input "$src" --output "$tmp/out.h" --slang glsl430:hlsl5:metal_macos \
  --format sokol --ifdef --no-log-cmdline --tmpdir "$tmp"

if [ "${1:-}" = "--check" ]; then
  diff -u "$dst" "$tmp/out.h" && echo "シェーダは最新"
else
  cp "$tmp/out.h" "$dst"
  echo "$dst"
fi
