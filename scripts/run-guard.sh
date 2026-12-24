#!/usr/bin/env bash
# 信頼できない UI への守りの検査 (SPEC §9)。host の仕事とメモリを使い切ろうとする UI の役を動かし、上限で止まることを確かめる。
#
#   scripts/run-guard.sh build        依存の取得とランナーのビルド
#   scripts/run-guard.sh check [出力先]  検査 (ログを出力先に置く。既定 out/guard)
#   scripts/run-guard.sh              両方
#
# GPU も画面も wasm も要らない。時間のしきい値は「止まったように見えるほど (2 秒) ではない」ことだけなので、並べて動かす。
set -euo pipefail
cd "$(dirname "$0")/.."

exe=target/out/native0.5/scala-3.10.1/guard/guard
[ -x "$exe" ] || exe="$exe.exe"
parts=3

build() {
  python3 -I deps/fetch.py
  sbt "guard/nativeLink"
}

check() {
  local out=${1:-out/guard} failed=0 pids=() logs=() k
  mkdir -p "$out"
  for ((k = 0; k < parts; k++)); do
    "$exe" --part "$k" --parts "$parts" >"$out/part-$k.log" 2>&1 & pids+=($!)
    logs+=("$out/part-$k.log")
  done
  for k in "${pids[@]}"; do wait "$k" || failed=1; done
  cat "${logs[@]}"
  return $failed
}

case "${1:-all}" in
  build) build ;;
  check) check "${2:-}" ;;
  all) build; check ;;
  *) sed -n '2,8p' "$0"; exit 2 ;;
esac
