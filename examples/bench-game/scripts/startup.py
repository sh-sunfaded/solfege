#!/usr/bin/env python3
"""Measures startup from outside: CLOCK_MONOTONIC just before exec, to the times the program prints.

Usage: startup.py --times N -- COMMAND...

The program (bench-game start / bench_game start) prints
  FIRST_FRAME_MONO_NS=<ns>  at the start of the frame after the first one was presented,
  READY_MONO_NS=<ns>        once the fonts are ready and the first counted frame was presented.
Both are CLOCK_MONOTONIC, the clock time.monotonic_ns() reads. Prints per run and p50 / min / max.
"""
import subprocess
import sys
import time


def main():
    argv = sys.argv[1:]
    times = 10
    if "--times" in argv:
        i = argv.index("--times"); times = int(argv[i + 1]); del argv[i:i + 2]
    if argv and argv[0] == "--":
        argv = argv[1:]
    first, ready = [], []
    for n in range(times):
        t0 = time.monotonic_ns()
        p = subprocess.run(argv, capture_output=True, text=True, timeout=120)
        vals = {}
        for l in p.stdout.splitlines():
            if "_MONO_NS=" in l:
                k, v = l.split("=", 1)
                vals[k] = int(v)
        if "FIRST_FRAME_MONO_NS" not in vals or "READY_MONO_NS" not in vals:
            print(f"run {n + 1}: rc {p.returncode}, no timestamps\n{p.stdout}\n{p.stderr}")
            sys.exit(1)
        a = (vals["FIRST_FRAME_MONO_NS"] - t0) / 1e6
        b = (vals["READY_MONO_NS"] - t0) / 1e6
        first.append(a)
        ready.append(b)
        print(f"run {n + 1}: first frame presented {a:8.1f} ms, ready {b:8.1f} ms (rc {p.returncode})")
        time.sleep(1.0)
    s = lambda v: sorted(v)[len(v) // 2]
    print(f"first frame: p50 {s(first):.1f} ms  min {min(first):.1f}  max {max(first):.1f}")
    print(f"ready:       p50 {s(ready):.1f} ms  min {min(ready):.1f}  max {max(ready):.1f}")


if __name__ == "__main__":
    main()
