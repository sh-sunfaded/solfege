#!/usr/bin/env bash
# usage: run.sh <scalaVersion> <runNo>
# 前提: sbt 2.1.2 と wasm-tools のパスは実験環境のもの。HOME とキャッシュを毎回専用ディレクトリに向け、手元のキャッシュの影響を除く。
set -u
mkdir -p ${LOGS:-/tmp/repro-logs}
SV=$1; N=$2
C=${CACHE:-/tmp/repro-cache}
export COURSIER_CACHE=$C/coursier
export HOME=$C/home; mkdir -p $HOME; export PATH=/opt/tools/sbt/bin:$PATH
WT=/opt/tools/wasm-tools-1.243.0-x86_64-linux/wasm-tools
cd $(dirname "$0")/proj
rm -rf target project/target project/project .bsp
LOG=${LOGS:-/tmp/repro-logs}/$SV-run$N.log
sbt -batch --server -Dsv=$SV \
  -Dsbt.global.base=$C/sbt-global -Dsbt.boot.directory=$C/sbt-boot -Dsbt.ivy.home=$C/ivy \
  -Dsbt.server.forcestart=false \
  "fullLinkJS" > $LOG 2>&1
RC=$?
W=$(find target -name main.wasm 2>/dev/null | head -1)
OUT=$(find target -path '*opt*' -type d -name '*-opt' 2>/dev/null | head -1)
if [ -n "$W" ]; then
  EXP=$($WT print "$W" | grep -oE '\((export|import) "[^"]*"( "[^"]*")?' | sed 's/^(//' | tr '\n' ';')
  SZ=$(stat -c %s "$W")
else EXP="-"; SZ="-"; fi
FILES=$( [ -n "$OUT" ] && ls -A "$OUT" | tr '\n' ' ' || echo "(no output dir)")
ERR=$(grep -m1 -E "Uses JS interop|\[error\]" $LOG | sed 's/\x1b\[[0-9;]*m//g' | cut -c1-140)
SUC=$(grep -cE "\[success\]" $LOG)
echo "$SV | run$N | sbt_rc=$RC | success_lines=$SUC | wasm_bytes=$SZ | outdir_files=[$FILES] | exports/imports=$EXP | first_error=${ERR:-none}"
