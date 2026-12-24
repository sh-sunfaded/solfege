#!/usr/bin/env bash
# できたゲームを本物のウィンドウで開き、自動で旅を 1 つ通す。同じ種なら、どの OS でも同じ終わり方をするはず。
#
#   examples/fuda/check.sh
#
# 画面のない Linux では、X サーバー (Xvfb) を自分で立てて、その中で行う。
set -euo pipefail
cd "$(dirname "$0")"

game=target/out/native0.5/scala-3.10.1/fuda/fuda
[ -x "$game" ] || game="$game.exe"
log=target/check.log

if [ "$(uname -s)" = Linux ] && [ -z "${DISPLAY:-}" ]; then
  : >target/display
  Xvfb -displayfd 9 -screen 0 1280x720x24 -nolisten tcp 9>target/display 2>target/xvfb.log & server=$!
  trap 'kill "$server"' EXIT
  for _ in $(seq 100); do [ -s target/display ] && break; sleep 0.1; done
  DISPLAY=":$(cat target/display)"
  export DISPLAY LIBGL_ALWAYS_SOFTWARE=1
fi

# この旅では、五つの妖がすべて出る。使った札が、混ぜ直した山札からすぐ戻ってくる場面もある
"$game" --auto --once --seed 376 2>&1 | tee "$log"
grep -q "夜が明けた。はらった妖 5、番の数 15" "$log" || { echo "旅の終わり方が違います"; exit 1; }
if grep "UI からの報告" "$log"; then exit 1; fi
echo "旅を最後まで通しました"
