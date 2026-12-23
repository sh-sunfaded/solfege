#!/usr/bin/env bash
# I5 (レイアウトと基本ウィジェット) の検査一式。
#
#   scripts/run-i5.sh build        依存の取得、単体テスト、wasm とランナーのビルド、ABI 検証
#   scripts/run-i5.sh check [出力先]  レイアウトの答案から画素までの検査と計測 (ログと画像を出力先に置く。既定 out/i5)
#   scripts/run-i5.sh golden       いまの出力をゴールデン画像として保存する (目で確かめてからコミットすること)
#   scripts/run-i5.sh              build と check
#
# 描画は CPU で動くドライバ (Linux は Mesa の llvmpipe、Windows は WARP) で行うので、GPU も画面も要らない。
# CI など他の仕事と相乗りする環境では SOLFEGE_PERF=report (時間のしきい値を判定しない) と
# SOLFEGE_DEADLINE=ミリ秒 (画面の検査の 1 フレームの制限時間) を付ける。
# 答案そのものが Chromium と合っているかは node scripts/flex_answers.js --check で確かめる (答案を変えたときだけ)。
set -euo pipefail
cd "$(dirname "$0")/.."

wasm=target/out/sjs1/scala-3.10.1/i5-ui/i5-ui-opt/main.wasm
exe=target/out/native0.5/scala-3.10.1/i5/i5
[ -x "$exe" ] || exe="$exe.exe"
answers=examples/i5/answers

build() {
  python3 -I deps/fetch.py
  scripts/shaders.sh --check
  sbt "layoutJVM/testFull; uiJVM/testFull; hostJVM/testFull; gameJVM/testFull; i5Ui/fullLinkJS; i5/nativeLink"
  python3 -I scripts/abi_check.py "$wasm" --release --max-bytes 1048576
}

check() {
  local out=${1:-out/i5} failed=0
  mkdir -p "$out"
  {
    "$exe" layout "$answers"/{flex,random,differs,images}.txt || failed=1
    "$exe" faults || failed=1
    "$exe" moves || failed=1
  } >"$out/layout.log" 2>&1
  # 長く回すだけのものは並べて動かし、制限時間のあるものと時間を測るものは単独で動かす
  local pids=() k
  for k in 0 1 2; do
    "$exe" same --from $((k * 1000)) --worlds 1000 >"$out/same-$k.log" 2>&1 & pids+=($!)
  done
  for k in "${pids[@]}"; do wait "$k" || failed=1; done
  "$exe" verify "$wasm" --out "$out" --deadline "${SOLFEGE_DEADLINE:-20}" >"$out/verify.log" 2>&1 || failed=1
  "$exe" bench "$wasm" --frames 1000 >"$out/bench.log" 2>&1 || failed=1
  local logs=("$out"/{layout,same-0,same-1,same-2,verify,bench}.log)
  # 描画命令を出す費用だけを測る。CPU 描画のドライバでは頂点の計算が混ざるため
  if [ "$(uname -s)" = Linux ]; then
    GALLIUM_NOOP=1 GALLIUM_THREAD=0 "$exe" bench "$wasm" --frames 5000 >"$out/bench-noop.log" 2>&1 || failed=1
    logs+=("$out"/bench-noop.log)
  fi
  cat "${logs[@]}"
  return $failed
}

case "${1:-all}" in
  build) build ;;
  check) check "${2:-}" ;;
  golden) "$exe" verify "$wasm" --out out/i5 --update ;;
  all) build; check ;;
  *) sed -n '2,13p' "$0"; exit 2 ;;
esac
