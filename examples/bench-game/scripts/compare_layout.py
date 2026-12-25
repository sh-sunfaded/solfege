#!/usr/bin/env python3
"""Compares landmarks.txt from the Solfege and GPUI runs: same frames, same names, rectangles within a tolerance.

Usage: compare_layout.py SOLFEGE_DIR GPUI_DIR [--tolerance PX]
Prints the largest differences per landmark and exits 1 if any landmark is missing on one side or differs by more than the tolerance.
"""
import sys
from collections import defaultdict


def load(path):
    out = defaultdict(dict)
    for line in open(path, encoding="utf-8"):
        p = line.split()
        if len(p) != 6:
            continue
        out[int(p[0])][p[1]] = tuple(float(v) for v in p[2:])
    return out


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    tol = 1.0
    if "--tolerance" in sys.argv:
        tol = float(sys.argv[sys.argv.index("--tolerance") + 1])
        args = [a for a in args if a != sys.argv[sys.argv.index("--tolerance") + 1]]
    a, b = load(f"{args[0]}/landmarks.txt"), load(f"{args[1]}/landmarks.txt")
    frames = sorted(set(a) | set(b))
    worst = defaultdict(lambda: (0.0, None))
    missing = []
    compared = 0
    for f in frames:
        for name in sorted(set(a.get(f, {})) | set(b.get(f, {}))):
            ra, rb = a.get(f, {}).get(name), b.get(f, {}).get(name)
            if ra is None or rb is None:
                missing.append((f, name, "solfege" if ra is None else "gpui"))
                continue
            compared += 1
            d = max(abs(x - y) for x, y in zip(ra, rb))
            if d >= worst[name][0]:
                worst[name] = (d, (f, ra, rb))
    bad = 0
    print(f"frames with landmarks: {len(frames)}, rectangles compared: {compared}, tolerance: {tol} px")
    print(f"{'landmark':40} {'max diff':>8}  frame  solfege (x y w h) / gpui (x y w h)")
    for name in sorted(worst):
        d, (f, ra, rb) = worst[name]
        flag = "" if d <= tol else "  <-- over"
        if d > tol:
            bad += 1
        print(f"{name:40} {d:8.1f}  {f:5}  {ra} / {rb}{flag}")
    for f, name, side in missing[:20]:
        print(f"missing on {side}: frame {f} {name}")
    print(f"missing: {len(missing)}, over tolerance: {bad}")
    sys.exit(1 if bad or missing else 0)


if __name__ == "__main__":
    main()
