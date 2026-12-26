#!/usr/bin/env bash
# GPUI の側の bench_game を作る。GPUI を clone して (計測に使ったコミットに合わせ)、
# このディレクトリの .rs を crates/gpui/examples/bench_game/ に写し、ビルドする。
#
#   examples/bench-game/gpui/setup.sh DIR    # DIR に GPUI を clone する (既にあれば使う)
#
# できたもの: DIR/target/release/examples/bench_game
# 使い方は examples/bench-game/README.md と、このディレクトリの README.md。
set -euo pipefail
DIR=${1:?GPUI を置くディレクトリを指定してください}
HERE=$(cd "$(dirname "$0")" && pwd)
REV=9b5c8f975d1888f4d4c343af726f7a463d027bba
if [ ! -d "$DIR/.git" ]; then
  git clone https://github.com/zed-industries/gpui.git "$DIR"
fi
git -C "$DIR" fetch --quiet origin
git -C "$DIR" checkout --quiet "$REV"
mkdir -p "$DIR/crates/gpui/examples/bench_game"
cp "$HERE"/*.rs "$DIR/crates/gpui/examples/bench_game/"
cd "$DIR"
cargo build --release -p gpui --example bench_game --features profiler
echo "built: ${CARGO_TARGET_DIR:-$DIR/target}/release/examples/bench_game"
