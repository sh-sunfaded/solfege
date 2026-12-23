#!/usr/bin/env bash
# I1 の検査一式。
#
#   scripts/run-i1.sh build        依存の取得、単体テスト、wasm とランナーのビルド、ABI 検証
#   scripts/run-i1.sh check [出力先]  ランナーの検査・計測・soak・fuzz (ログを出力先に置く。既定 out/i1)
#   scripts/run-i1.sh              両方
#
# CI など他の仕事と相乗りする環境では SOLFEGE_PERF=report (時間のしきい値を判定しない) と
# SOLFEGE_DEADLINE=ミリ秒 (soak と fuzz の 1 フレームの制限時間) を付ける。
set -euo pipefail
cd "$(dirname "$0")/.."

wasm=target/out/sjs1/scala-3.10.1/i1-ui/i1-ui-opt/main.wasm
dev=target/out/sjs1/scala-3.10.1/i1-ui/i1-ui-fastopt/main.wasm
exe=target/out/native0.5/scala-3.10.1/i1/i1
[ -x "$exe" ] || exe="$exe.exe"

build() {
  python3 -I deps/fetch.py wasmtime
  sbt "irJVM/testFull; uiJVM/testFull; hostJVM/testFull; irNegative/checkNegative; i1Ui/fullLinkJS; i1Ui/fastLinkJS; i1/nativeLink"
  python3 -I scripts/abi_check.py "$wasm" --release --max-bytes 1048576
}

check() {
  local out=${1:-out/i1} deadline=${SOLFEGE_DEADLINE:-20} failed=0
  mkdir -p "$out"
  # verify 以外は、出荷時と同じく事前コンパイル済みの .cwasm で動かす
  local pre=("$wasm" --cwasm "$out/main.cwasm")
  "$exe" precompile "$wasm" --out "$out/main.cwasm"
  # 時間を測るものは単独で、長く回すだけのものは並べて動かす
  "$exe" verify "$wasm" --dev "$dev" --fixtures examples/i1/testdata >"$out/verify.log" 2>&1 || failed=1
  "$exe" bench "${pre[@]}" --frames 10000 >"$out/bench.log" 2>&1 || failed=1
  local pids=()
  "$exe" soak "${pre[@]}" --frames "${SOLFEGE_SOAK_FRAMES:-200000}" --deadline "$deadline" >"$out/soak.log" 2>&1 & pids+=($!)
  "$exe" fuzz "${pre[@]}" --frames 20000 --seed 1 --deadline "$deadline" >"$out/fuzz-1.log" 2>&1 & pids+=($!)
  "$exe" fuzz "${pre[@]}" --frames 20000 --seed 2 --deadline "$deadline" >"$out/fuzz-2.log" 2>&1 & pids+=($!)
  for p in "${pids[@]}"; do wait "$p" || failed=1; done
  cat "$out"/{verify,bench,soak,fuzz-1,fuzz-2}.log
  return $failed
}

case "${1:-all}" in
  build) build ;;
  check) check "${2:-}" ;;
  all) build; check ;;
  *) sed -n '2,11p' "$0"; exit 2 ;;
esac
