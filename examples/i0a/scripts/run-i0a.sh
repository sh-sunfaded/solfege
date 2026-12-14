#!/usr/bin/env bash
# I0a の再現手順: wasm ビルド → ABI 検証 → host ビルド → 計測。
# 前提 (Linux x86_64): JDK 21, sbt 2.1.2, clang, libgc-dev, python3,
#   wasmtime v51.0.0 C API (WASMTIME_C_API、既定 /opt/tools/wasmtime-v51.0.0-x86_64-linux-c-api),
#   wabt 1.0.37 (wasm-objdump / wat2wasm が PATH か WABT_BIN)
set -euo pipefail
cd "$(dirname "$0")/.."
WABT_BIN=${WABT_BIN:-$(dirname "$(command -v wat2wasm || echo /opt/tools/wabt-1.0.37/bin/wat2wasm)")}
SOAK=${SOAK:-1000000}
mkdir -p out logs
sbt -batch "ui/fullLinkJS; i0a/nativeLink"
WASM=target/out/sjs1/scala-3.10.1/solfege-ui/solfege-ui-opt/main.wasm
"$WABT_BIN/wat2wasm" testdata/bad-import.wat -o out/bad-import.wasm
"$WABT_BIN/wat2wasm" testdata/abi-mismatch.wat -o out/abi-mismatch.wasm
PATH="$WABT_BIN:$PATH" python3 -I scripts/abi_check.py "$WASM" --release | tee logs/abi-check.log
target/out/native0.5/scala-3.10.1/i0a/i0a "$WASM" out out/bad-import.wasm out/abi-mismatch.wasm "$SOAK" | tee logs/i0a-run.log
