#!/usr/bin/env bash
# I2 (描画) の検査一式。
#
#   scripts/run-i2.sh build        依存の取得、単体テスト、wasm とランナーのビルド、ABI 検証
#   scripts/run-i2.sh check [出力先]  画素の検査と計測 (ログと画像を出力先に置く。既定 out/i2)
#   scripts/run-i2.sh golden       いまの出力をゴールデン画像として保存する (目で確かめてからコミットすること)
#   scripts/run-i2.sh              build と check
#
# 描画は CPU で動くドライバ (Linux は Mesa の llvmpipe、Windows は WARP) で行うので、GPU も画面も要らない。
# CI など他の仕事と相乗りする環境では SOLFEGE_PERF=report を付ける (時間のしきい値を判定しない)。
set -euo pipefail
cd "$(dirname "$0")/.."

wasm=target/out/sjs1/scala-3.10.1/i2-ui/i2-ui-opt/main.wasm
exe=target/out/native0.5/scala-3.10.1/i2/i2
[ -x "$exe" ] || exe="$exe.exe"

build() {
  python3 -I deps/fetch.py wasmtime sokol stb
  scripts/shaders.sh --check
  sbt "gfxJVM/testFull; layoutJVM/testFull; gameJVM/testFull; i2Ui/fullLinkJS; i2/nativeLink"
  python3 -I scripts/abi_check.py "$wasm" --release --max-bytes 1048576
}

check() {
  local out=${1:-out/i2} failed=0
  mkdir -p "$out"
  "$exe" verify "$wasm" --out "$out" >"$out/verify.log" 2>&1 || failed=1
  "$exe" bench "$wasm" --frames 3000 >"$out/bench.log" 2>&1 || failed=1
  local logs=("$out"/verify.log "$out"/bench.log)
  # 描画命令を出す費用だけを測る。CPU 描画のドライバでは頂点の計算が混ざるため
  if [ "$(uname -s)" = Linux ]; then
    GALLIUM_NOOP=1 GALLIUM_THREAD=0 "$exe" bench "$wasm" --frames 3000 >"$out/bench-noop.log" 2>&1 || failed=1
    logs+=("$out"/bench-noop.log)
  fi
  cat "${logs[@]}"
  return $failed
}

case "${1:-all}" in
  build) build ;;
  check) check "${2:-}" ;;
  golden) "$exe" verify "$wasm" --out out/i2 --update ;;
  all) build; check ;;
  *) sed -n '2,11p' "$0"; exit 2 ;;
esac
