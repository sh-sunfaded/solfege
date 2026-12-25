#!/usr/bin/env bash
# Runs every measurement of the Solfege / GPUI comparison, one after another, on a quiet desktop.
#   SOLFEGE=path/to/bench-game GPUI=path/to/bench_game SCRIPT=script-60000.txt OUT=dir run-all.sh
# ONLY=gpui runs only the GPUI side (ONLY=solfege only the Solfege side).
# Writes OUT/<run>/ (frames.csv, trace.txt, landmarks.txt, info.txt), OUT/<run>.log and OUT/load.log.
set -u
: "${SOLFEGE:?}" "${GPUI:?}" "${SCRIPT:?}" "${OUT:?}"
ASSETS=${ASSETS:-deps/vendor}
ONLY=${ONLY:-}
want() { [ -z "$ONLY" ] || [ "$ONLY" = "$1" ]; }
HERE=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$OUT"
gpu_busy() { cat /sys/class/drm/card*/device/gpu_busy_percent 2>/dev/null | tr '\n' ' '; }
note() { echo "$(date +%T) $1 load: $(cut -d' ' -f1-3 /proc/loadavg) gpu_busy: $(gpu_busy)" >> "$OUT/load.log"; }
run() { # name frames command...
  local name=$1 frames=$2; shift 2
  sleep 5
  note "before $name"
  ( while sleep 10; do echo "$(date +%T) during $name gpu_busy: $(gpu_busy)"; done ) >> "$OUT/load.log" &
  local sampler=$!
  "$@" run --frames "$frames" --script "$SCRIPT" --out "$OUT/$name" > "$OUT/$name.log" 2>&1
  echo "rc=$?" >> "$OUT/$name.log"
  kill $sampler 2>/dev/null; wait $sampler 2>/dev/null
  note "after $name"
}
for i in 1 2 3; do
  want solfege && run bench-solfege-$i 5000 "$SOLFEGE"
  want gpui && run bench-gpui-wayland-$i 5000 "$GPUI" --assets "$ASSETS"
  want gpui && run bench-gpui-x11-$i 5000 env -u WAYLAND_DISPLAY "$GPUI" --assets "$ASSETS"
done
want solfege && run soak-solfege 60000 "$SOLFEGE"
want gpui && run soak-gpui-wayland 60000 "$GPUI" --assets "$ASSETS"
want gpui && run soak-gpui-x11 60000 env -u WAYLAND_DISPLAY "$GPUI" --assets "$ASSETS"
# GPUI's profiler keeps its trace in memory and grows; memory is measured with it off
want gpui && run soak-gpui-wayland-noprofiler 60000 env BENCH_NO_TRACE=1 "$GPUI" --assets "$ASSETS"
note "before startup"
want solfege && python3 -I "$HERE/startup.py" --times 10 -- "$SOLFEGE" start > "$OUT/startup-solfege.txt" 2>&1
want gpui && python3 -I "$HERE/startup.py" --times 10 -- "$GPUI" start --assets "$ASSETS" > "$OUT/startup-gpui-wayland.txt" 2>&1
want gpui && python3 -I "$HERE/startup.py" --times 10 -- env -u WAYLAND_DISPLAY "$GPUI" start --assets "$ASSETS" > "$OUT/startup-gpui-x11.txt" 2>&1
note "after startup"
echo done >> "$OUT/load.log"
