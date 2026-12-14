#!/usr/bin/env python3
"""I0a の ABI 検証 (SPEC v0.9 §11 / §17 / §19)。

wabt 1.0.37 の wasm-objdump は WasmGC の型を読めないため (expected valid field type)、
セクション一覧は wasm-objdump -h から、import/export の詳細はこのスクリプトの最小パーサで取る。
wasm-features の要否は host 側 (i0a-app の feature probe: 機能を 1 つずつ切った wasmtime で
検証が通るか) で判定する。

使い方: abi_check.py main.wasm [--release]
終了コード 0 = 合格。
"""
import subprocess
import sys

EXPECTED_EXPORTS = {
    "solfege_abi_version", "solfege_set_config", "solfege_init", "solfege_shutdown",
    "solfege_begin_frame", "solfege_event", "solfege_state_begin", "solfege_state_chunk",
    "solfege_state_commit", "solfege_push_state", "solfege_end_frame",
}
ALLOWED_IMPORTS = {"emit_patch", "emit_event", "subscribe_state", "now_ms", "rng"}
DEBUG_IMPORTS = {"log_i64"}
SECTION_NAMES = {0: "Custom", 1: "Type", 2: "Import", 3: "Function", 4: "Table", 5: "Memory",
                 6: "Global", 7: "Export", 8: "Start", 9: "Elem", 10: "Code", 11: "Data",
                 12: "DataCount", 13: "Tag"}
KIND = {0: "func", 1: "table", 2: "memory", 3: "global", 4: "tag"}


def uleb(b, i):
    r = s = 0
    while True:
        x = b[i]; i += 1
        r |= (x & 0x7f) << s; s += 7
        if x < 0x80:
            return r, i


def name(b, i):
    n, i = uleb(b, i)
    return b[i:i + n].decode("utf-8"), i + n


def sections(b):
    assert b[:4] == b"\0asm", "not a wasm module"
    i, out = 8, []
    while i < len(b):
        sid = b[i]; size, j = uleb(b, i + 1)
        out.append((sid, j, j + size)); i = j + size
    return out


def parse_imports(b, start):
    n, i = uleb(b, start); res = []
    for _ in range(n):
        mod, i = name(b, i); fld, i = name(b, i); k = b[i]; i += 1
        if k == 0:
            _, i = uleb(b, i)
        else:  # func 以外の import は出たら失敗にするのでここで打ち切り
            res.append((mod, fld, KIND.get(k, k))); break
        res.append((mod, fld, KIND[k]))
    return res


def parse_exports(b, start):
    n, i = uleb(b, start); res = []
    for _ in range(n):
        nm, i = name(b, i); k = b[i]; i += 1; _, i = uleb(b, i)
        res.append((nm, KIND.get(k, k)))
    return res


def main():
    path = sys.argv[1]; release = "--release" in sys.argv
    b = open(path, "rb").read()
    secs = sections(b)
    ids = [s[0] for s in secs]
    ok = True

    def check(cond, msg):
        nonlocal ok
        print(("PASS " if cond else "FAIL ") + msg)
        ok = ok and cond

    print(f"file: {path} ({len(b)} bytes)")
    print("sections: " + ", ".join(SECTION_NAMES.get(i, str(i)) for i in ids))
    try:
        h = subprocess.run(["wasm-objdump", "-h", path], capture_output=True, text=True)
        print("wasm-objdump -h:\n" + "\n".join("  " + l for l in h.stdout.splitlines() if l.strip()))
    except FileNotFoundError:
        print("wasm-objdump not found (skip)")

    check(5 not in ids, "memory section なし (線形メモリ不使用)")
    check(8 in ids, "start section あり (Scala.js の初期化、init deadline 必須)")
    check(13 in ids, "tag section あり (exceptions)")
    imps = parse_imports(b, next(s[1] for s in secs if s[0] == 2)) if 2 in ids else []
    exps = parse_exports(b, next(s[1] for s in secs if s[0] == 7)) if 7 in ids else []
    print("imports: " + ", ".join(f"{m}.{f}({k})" for m, f, k in imps))
    print("exports: " + ", ".join(f"{n}({k})" for n, k in exps))
    check(all(m == "solfege" and k == "func" for m, f, k in imps), "import はすべて solfege モジュールの関数")
    allowed = ALLOWED_IMPORTS if release else ALLOWED_IMPORTS | DEBUG_IMPORTS
    check(all(f in allowed for _, f, _ in imps), "import 名は §17 の表の範囲 (release は log_i64 なし)")
    exp_names = {n for n, k in exps if k == "func"}
    check(exp_names == EXPECTED_EXPORTS, "export は §17 の 11 関数ちょうど")
    check(all(k == "func" for _, k in exps), "関数以外の export なし (memory/table/global を出さない)")
    check(len(b) <= 1 << 20, f"サイズ ≤ 1MB ({len(b)} bytes)")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
