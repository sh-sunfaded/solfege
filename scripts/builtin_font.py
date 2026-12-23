#!/usr/bin/env python3
"""内蔵フォント (SPEC §15.3 の「UI unavailable」の表示用) を作り直す。

M PLUS 1p Regular (OFL-1.1、Reserved Font Name なし) から ASCII と「…」だけを抜き出し、C の配列にして
solfege-text/native/src/main/resources/scala-native/slf_font_builtin.h に書く。ふだんのビルドには要らない。

使い方: python3 -I deps/fetch.py mplus1p-regular && python3 -m pip install fonttools==4.69.1
        python3 scripts/builtin_font.py [--check]
"""
import hashlib
import io
import sys
from pathlib import Path

from fontTools import subset
from fontTools.ttLib import TTFont

ROOT = Path(__file__).resolve().parent.parent
SOURCE = ROOT / "deps/vendor/mplus1p-regular/MPLUS1p-Regular.ttf"
LICENSE = ROOT / "solfege-text/OFL.txt"
OUT = ROOT / "solfege-text/native/src/main/resources/scala-native/slf_font_builtin.h"
CHARS = [*range(0x20, 0x7F), 0x2026]


def build() -> bytes:
    options = subset.Options()
    options.layout_features = ["kern"]
    options.hinting = False
    options.notdef_outline = True
    options.name_IDs = [0, 1, 2, 4, 5, 6, 13, 14]
    options.recalc_timestamp = False
    font = TTFont(SOURCE, recalcTimestamp=False)
    # 名前が予約されていると、切り出したものを配れない (OFL の 3 条)。著作権表示に予約が書かれていないことを確かめる
    notices = [LICENSE.read_text(encoding="utf-8").split("SIL OPEN FONT LICENSE")[0]]
    notices += [str(r) for r in font["name"].names if r.nameID in (0, 13)]
    if any("reserved font name" in n.lower() for n in notices):
        sys.exit(f"{SOURCE.name} には Reserved Font Name があります")
    s = subset.Subsetter(options)
    s.populate(unicodes=CHARS)
    s.subset(font)
    # 元のフォントと取り違えないように、名前を変えておく
    for record in font["name"].names:
        if record.nameID in (1, 4):
            record.string = "Solfege Builtin"
        elif record.nameID == 6:
            record.string = "SolfegeBuiltin-Regular"
    data = io.BytesIO()
    font.save(data)
    return data.getvalue()


def main() -> None:
    data = build()
    lines = [", ".join(str(b) for b in data[i:i + 32]) for i in range(0, len(data), 32)]
    text = (
        "// scripts/builtin_font.py が作ったファイル。直接書き換えないこと。\n"
        "// M PLUS 1p Regular の ASCII と「…」だけの部分フォント。Copyright 2016 The M+ Project Authors.\n"
        "// SIL Open Font License 1.1 (solfege-text/OFL.txt)。\n"
        f"// 元: SHA-256 {hashlib.sha256(SOURCE.read_bytes()).hexdigest()}\n"
        "#include <stdint.h>\n"
        f"static const uint8_t slf_font_builtin[{len(data)}] = {{\n  " + ",\n  ".join(lines) + "};\n"
    )
    if "--check" in sys.argv:
        if OUT.read_text(encoding="utf-8") != text:
            sys.exit(f"{OUT.relative_to(ROOT)} が元のフォントと合っていません")
        print(f"内蔵フォント: 元と一致 ({len(data)} バイト)")
    else:
        OUT.write_text(text, encoding="utf-8", newline="\n")
        print(f"{OUT.relative_to(ROOT)}: {len(data)} バイト、{len(CHARS)} 文字")


main()
