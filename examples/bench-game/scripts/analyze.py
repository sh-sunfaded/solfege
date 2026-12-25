#!/usr/bin/env python3
"""Summarises frames.csv from bench-game runs (Solfege or GPUI side).

Usage: analyze.py [--skip N] [--refresh-ms MS] DIR...

Per run, prints p50 / p90 / p99 / p99.9 / max (ms) of:
  Solfege: ui (beginFrame + endFrame: wasm, apply, layout, Scene, upload), its parts, draw (the UI's draw commands),
           ui+draw, game, interval, input->present
  GPUI:    draw (Window::draw: render, layout+prepaint, paint), its phases, world (painting the forest, inside paint),
           draw-world (the UI alone), present (scene -> GPU submission), draw-world+present, game, interval, input->present
and the missed refreshes (intervals longer than 1.5 refresh periods; the period is the median interval unless given),
memory (VmRSS / RssAnon at the 10 % point and at the end, growth), modes visited, elements / nodes, patches.
The first --skip frames (default 120) are left out of the timing statistics.
"""
import csv
import math
import sys


def pct(values, p):
    if not values:
        return float("nan")
    s = sorted(values)
    i = min(len(s) - 1, max(0, math.ceil(p / 100.0 * len(s)) - 1))
    return s[i]


def line(name, ns):
    ms = [v / 1e6 for v in ns]
    if not ms:
        return f"  {name:28} (none)"
    return "  {:28} p50 {:7.3f}  p90 {:7.3f}  p99 {:7.3f}  p99.9 {:7.3f}  max {:8.3f}  (n={})".format(
        name, pct(ms, 50), pct(ms, 90), pct(ms, 99), pct(ms, 99.9), max(ms), len(ms))


def summary(path, skip, refresh_ms):
    rows = list(csv.DictReader(open(f"{path}/frames.csv", encoding="utf-8")))
    info = {}
    try:
        for l in open(f"{path}/info.txt", encoding="utf-8"):
            if "=" in l:
                k, v = l.rstrip("\n").split("=", 1)
                info[k] = v
    except FileNotFoundError:
        pass
    gpui = "draw_ns" in rows[0] and "world_ns" in rows[0]
    timed = [r for r in rows if int(r["frame"]) > skip]
    col = lambda k: [int(r[k]) for r in timed if r[k] != ""]
    print(f"\n## {path}  ({info.get('impl', '?')}, {info.get('backend', '?')} / {info.get('renderer', '?')}, frames {len(rows)}, timed {len(timed)})")
    out = {}
    if gpui:
        draw = col("draw_ns")
        world = col("world_ns")
        ui = [d - w for d, w in zip(draw, world)]
        present = col("present_ns")
        for name, v in [("draw (UI + forest)", draw), ("  request_layout", col("request_layout_ns")), ("  prepaint", col("prepaint_ns")),
                        ("  paint", col("paint_ns")), ("  world (forest paint)", world), ("UI = draw - world", ui),
                        ("present", present), ("UI + present", [a + b for a, b in zip(ui, present)]), ("game", col("game_ns"))]:
            print(line(name, v))
        out["ui"] = ui
        out["ui_plus"] = [a + b for a, b in zip(ui, present)]
        inline = col("inline_draw_ns")
        print(f"  synchronous draws inside the game step (key event on a dirty window): {sum(1 for v in inline if v > 0)} frames")
        draws = col("draws")
        print(f"  draws per frame: min {min(draws)} max {max(draws)}, frames with no draw: {sum(1 for d in draws if d == 0)}")
        counts = col("elements")
        print(f"  elements per frame: min {min(counts)} median {pct(counts, 50)} max {max(counts)}")
    else:
        ui = col("ui_ns")
        draw = col("draw_ns")
        for name, v in [("ui (begin + end frame)", ui), ("  begin (input)", col("begin_ns")), ("  wasm", col("wasm_ns")), ("  apply", col("apply_ns")),
                        ("  layout", col("layout_ns")), ("  scene", col("scene_ns")), ("  upload", col("upload_ns")),
                        ("draw (UI draw commands)", draw), ("ui + draw", [a + b for a, b in zip(ui, draw)]), ("game", col("game_ns"))]:
            print(line(name, v))
        out["ui"] = ui
        out["ui_plus"] = [a + b for a, b in zip(ui, draw)]
        nodes = col("nodes")
        patches = col("patches")
        print(f"  nodes: min {min(nodes)} median {pct(nodes, 50)} max {max(nodes)}; patches per frame: mean {sum(patches) / len(patches):.1f} max {max(patches)}")
    interval = [v for v in col("interval_ns") if v > 0]
    period = refresh_ms * 1e6 if refresh_ms else pct(interval, 50)
    missed = [v for v in interval if v > 1.5 * period]
    print(line("interval", interval))
    print(f"  refresh period {period / 1e6:.3f} ms ({'given' if refresh_ms else 'median'}); missed refreshes (> 1.5 periods): {len(missed)}"
          f" ({100.0 * len(missed) / max(1, len(interval)):.3f} %), longest {max(interval) / 1e6 if interval else 0:.1f} ms,"
          f" refreshes lost in all: {sum(round(v / period) - 1 for v in missed)}")
    print(line("input -> present", col("latency_ns")))
    mem = [(int(r["frame"]), int(r["rss_kib"]), int(r["anon_kib"])) for r in rows if r["rss_kib"] != ""]
    if mem:
        tenth = min(mem, key=lambda m: abs(m[0] - len(rows) / 10))
        end = mem[-1]
        grow = lambda a, b: 100.0 * (b - a) / max(1, a)
        print(f"  memory KiB: start (frame {mem[0][0]}) RSS {mem[0][1]} anon {mem[0][2]}; 10 % (frame {tenth[0]}) RSS {tenth[1]} anon {tenth[2]};"
              f" end (frame {end[0]}) RSS {end[1]} anon {end[2]}; max RSS {max(m[1] for m in mem)} anon {max(m[2] for m in mem)};"
              f" growth 10 %→end RSS {grow(tenth[1], end[1]):+.2f} % anon {grow(tenth[2], end[2]):+.2f} %")
    modes = {}
    last = None
    for r in rows:
        m = r["mode"]
        if m != last:
            modes[m] = modes.get(m, 0) + 1
            last = m
    names = ["Title", "Playing", "Paused", "Over", "Dawn"]
    print("  scenes entered: " + ", ".join(f"{names[int(k)]} {v}" for k, v in sorted(modes.items())))
    return out


def main():
    argv = sys.argv[1:]
    skip, refresh = 120, None
    if "--skip" in argv:
        i = argv.index("--skip"); skip = int(argv[i + 1]); del argv[i:i + 2]
    if "--refresh-ms" in argv:
        i = argv.index("--refresh-ms"); refresh = float(argv[i + 1]); del argv[i:i + 2]
    for d in argv:
        summary(d, skip, refresh)


if __name__ == "__main__":
    main()
