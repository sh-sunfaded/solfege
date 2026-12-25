#!/usr/bin/env bash
# I6 (見本のゲーム「灯守」) の検査一式。
#
#   scripts/run-i6.sh build        依存の取得、単体テスト、wasm とゲームとランナーのビルド、ABI 検証
#   scripts/run-i6.sh check [出力先]  台本どおりの操作・本物のウィンドウ・長く遊ぶ検査・計測・起動 (ログと画像を出力先に置く。既定 out/i6)
#   scripts/run-i6.sh golden       いまの出力をゴールデン画像として保存する (目で確かめてからコミットすること)
#   scripts/run-i6.sh              build と check
#
# 描画は CPU で動くドライバ (Linux は Mesa の llvmpipe、Windows は WARP) で行うので、GPU は要らない。
# 本物のウィンドウの検査は、Linux では画面のない X サーバー (Xvfb) を自分で立てて、その中で行う。
# CI など他の仕事と相乗りする環境では SOLFEGE_PERF=report (時間のしきい値を判定しない) と
# SOLFEGE_DEADLINE=ミリ秒 (1 フレームの制限時間) を付ける。
# 実物の GPU で測るには、画面のある機械で i6 play --seconds 60 を動かす。
set -euo pipefail
cd "$(dirname "$0")/.."

native=target/out/native0.5/scala-3.10.1
wasm=target/out/sjs1/scala-3.10.1/i6-ui/i6-ui-opt/main.wasm
exe=$native/i6/i6
game=$native/i6-game/i6-game
# Windows の bash は、i6 があるかと聞くと i6.exe でも「ある」と答える。Python には通じないので、拡張子まで書く
[ -f "$exe.exe" ] && { exe="$exe.exe"; game="$game.exe"; }

build() {
  python3 -I deps/fetch.py
  scripts/shaders.sh --check
  sbt "gameJVM/testFull; uiJVM/testFull; hostJVM/testFull; i6Ui/fullLinkJS; i6Game/nativeLink; i6/nativeLink"
  python3 -I scripts/abi_check.py "$wasm" --release --max-bytes 1048576
}

# 画面のある所で動かす。Linux では、画面のない X サーバーを空いている番号で立て、終わったら止める
on_screen() {
  if [ "$(uname -s)" != Linux ]; then
    "$@"
    return
  fi
  local dir server rc=0
  dir=$(mktemp -d)
  Xvfb -displayfd 9 -screen 0 1400x900x24 -nolisten tcp 9>"$dir/number" >"$dir/log" 2>&1 & server=$!
  for _ in $(seq 100); do [ -s "$dir/number" ] && break; sleep 0.1; done
  if [ -s "$dir/number" ]; then
    DISPLAY=":$(cat "$dir/number")" LIBGL_ALWAYS_SOFTWARE=1 "$@" || rc=$?
  else
    echo "Xvfb が始まりません:"; cat "$dir/log"; rc=1
  fi
  kill "$server" 2>/dev/null || true
  wait "$server" || true
  rm -rf "${dir:?}"
  return $rc
}

# 実行ファイルの中の .cwasm を 1 バイトだけ化けさせた写しを作る
break_cwasm() {
  python3 -I - "$exe" "$1" "$native/i6-game/resource_managed/main/solfege_ui.cwasm" <<'PY'
import shutil, sys
exe, out, code = sys.argv[1:]
data, part = bytearray(open(exe, "rb").read()), open(code, "rb").read()
at = data.find(part)
if at < 0 or data.find(part, at + 1) >= 0:
    sys.exit("実行ファイルの中の .cwasm が 1 つに決まりません")
data[at + len(part) // 2] ^= 1
open(out, "wb").write(data)
shutil.copymode(exe, out)
PY
}

# 配布するゲームが要る共有ライブラリ (README の「配布する」)。GC は実行ファイルに入っていること
needs() {
  echo "## 配布するゲームが要るもの"
  echo "$game: $(wc -c <"$game") バイト"
  if [ "$(uname -s)" != Linux ]; then
    llvm-readobj --needed-libs "$game" || objdump -p "$game" | grep "DLL Name"
    return
  fi
  objdump -p "$game" | sed -n 's/^ *NEEDED */  /p'
  local set
  for set in GLIBC GLIBCXX CXXABI; do
    echo "  $set: $(objdump -T "$game" | grep -oE "\\b${set}_[0-9.]+" | sort -uV | tail -1) まで"
  done
  if objdump -p "$game" | grep -q 'NEEDED.*libgc\.'; then
    echo "CHECK FAIL 共有ライブラリの libgc が要る"
    return 1
  fi
  echo "CHECK PASS 共有ライブラリの libgc は要らない"
}

# X の画面が無いとき (Wayland だけのセッションで Xwayland が無いなど)、落ちずに理由を出して終わること (Linux のみ)
no_display() {
  echo "## X の画面が無いとき"
  local log rc=0
  log=$(env -u DISPLAY timeout 30 "$game" 2>&1) || rc=$?
  echo "$log"
  if [ "$rc" = 1 ] && grep -q "X の画面につなげません" <<<"$log"; then
    echo "CHECK PASS X の画面が無いときは、理由を出して終了コード 1 で終わる"
  else
    echo "CHECK FAIL X の画面が無いときの終了コード $rc (1 で、理由を出して終わること)"
    return 1
  fi
}

check() {
  local out=${1:-out/i6} deadline=${SOLFEGE_DEADLINE:-20} failed=0
  mkdir -p "$out"
  "$exe" verify --out "$out" --deadline "$deadline" >"$out/verify.log" 2>&1 || failed=1
  on_screen "$exe" window --out "$out/window" --deadline "$deadline" >"$out/window.log" 2>&1 || failed=1
  "$exe" soak --frames "${SOLFEGE_SOAK_FRAMES:-60000}" --deadline "$deadline" >"$out/soak.log" 2>&1 || failed=1
  "$exe" bench --frames 1000 --deadline "$deadline" >"$out/bench.log" 2>&1 || failed=1
  "$exe" start --deadline "$deadline" >"$out/start.log" 2>&1 || failed=1
  break_cwasm "$out/i6-broken.exe" || failed=1
  "$out/i6-broken.exe" start --broken --deadline "$deadline" >"$out/start-broken.log" 2>&1 || failed=1
  rm -f "$out/i6-broken.exe"
  needs >"$out/needs.log" 2>&1 || failed=1
  local logs=("$out"/{verify,window,soak,bench,start,start-broken,needs}.log)
  if [ "$(uname -s)" = Linux ]; then
    no_display >"$out/no-display.log" 2>&1 || failed=1
    logs+=("$out"/no-display.log)
  fi
  # 描画命令を出す費用だけを測る。CPU 描画のドライバでは頂点の計算が混ざるため
  if [ "$(uname -s)" = Linux ]; then
    GALLIUM_NOOP=1 GALLIUM_THREAD=0 "$exe" bench --frames 5000 --deadline "$deadline" >"$out/bench-noop.log" 2>&1 || failed=1
    logs+=("$out"/bench-noop.log)
  fi
  cat "${logs[@]}"
  return $failed
}

case "${1:-all}" in
  build) build ;;
  check) check "${2:-}" ;;
  golden) "$exe" verify --out out/i6 --update ;;
  all) build; check ;;
  *) sed -n '2,14p' "$0"; exit 2 ;;
esac
