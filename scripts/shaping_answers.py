#!/usr/bin/env python3
"""シェーピングの既知答案 examples/i3/answers/shaping.txt を作る。

  python3 scripts/shaping_answers.py            作り直す
  python3 scripts/shaping_answers.py --check    コミット済みのものと同じになるかだけを調べる

答えは、実装とは別に入れた道具 (`pip install fonttools==4.69.1 uharfbuzz==0.57.0`) で作る。
  - 文字列をどこで分けるか (フォントと用字系) は、この下の CASES に手で書いてある
  - 字形と位置は uharfbuzz (機能を省いていない HarfBuzz 15.0.0) で求める
  - fontTools でフォントの cmap と hmtx (可変フォントは指定の太さに固定したもの) を読み、字形の置き換えも位置の調整もない区間が
    その表のとおりかを確かめる。違う区間には kind 列に「変」、同じ区間には「素」と書く
"""
import hashlib
import io
import pathlib
import sys
import unicodedata

import fontTools
import uharfbuzz as hb
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "examples/i3/answers/shaping.txt"
EM = 65536  # slf_text.c と同じ。1em をこの大きさにそろえた整数で書く
FONTS = {
    "mplus": ("mplus1p-regular/MPLUS1p-Regular.ttf", None),
    "noto": ("notosansjp/NotoSansJP-wght.ttf", 400),
}


def one(font, script, text, ligatures=True):
    return (font, ligatures, [(font, script, text)])


# (既定のフォント, 合字を使うか, [(使うフォント, 用字系, 文字列)…])。続けたものが 1 つの文字列になる
CASES = [case for f in FONTS for case in [
    one(f, "Hira", "いろはにほへとちりぬるを"),
    one(f, "Hira", "漢字仮名交じり文の、カタカナと句読点。"),
    one(f, "Hira", "「勇者」はレベルアップした！"),
    one(f, "Hira", "トヨタ、ア、イ。ウ・エ（オ）"),
    one(f, "Hira", "あのイーハトーヴォのすきとおった風、夏でも底に冷たさをもつ青いそら、"),
    one(f, "Hira", "ポーション×３"),
    one(f, "Hira", "ﾊﾝｶｸｶﾞﾅ"),
    one(f, "Hira", "𠮷野家で侃侃諤諤、鬱蒼とした林"),
    one(f, "Hira", "か\u3099 は\u309a"),  # 1 字の「が」「ぱ」になる
    one(f, "Hira", "か\u309aき\u309a"),    # 1 字のものがない (鼻濁音)
    one(f, "Hira", "葛\U000e0100城 葛\U000e0101城"),
    one(f, "Latn", "Quick brown fox, 0123456789."),
    one(f, "Latn", "office ffi fl"),
    one(f, "Latn", "office ffi fl", ligatures=False),
    one(f, "Latn", "AVATAR To Ty. LT"),
    one(f, "Latn", "e\u0301 n\u0303 a\u0323\u0308"),
    one(f, "Latn", "a\u200bb\u00adc\u2060d"),
    one(f, "Latn", "①②③♪☆→"),
    one(f, "Latn", "\u201c 100% \u201d\u2015\u2015\u2026\u2026"),
    one(f, "Grek", "Ωμεγα"),
    one(f, "Cyrl", "Привет"),
    (f, True, [(f, "Latn", "HP "), (f, "Hira", "の回復 100% ("), (f, "Latn", "max)")]),
    (f, True, [(f, "Hira", "第3章「"), (f, "Latn", "Requiem"), (f, "Hira", "」")]),
    one(f, "Latn", "🍣"),                    # どのフォントにもない字
]] + [
    ("mplus", True, [("mplus", "Hira", "株式"), ("noto", "Latn", "㍿"), ("mplus", "Hira", "と"), ("noto", "Hira", "𠀋"), ("mplus", "Hira", "夫")]),
    ("noto", True, [("noto", "Hira", "型"), ("mplus", "Latn", "‽"), ("noto", "Hira", "番")]),
    ("mplus", True, [("noto", "Hira", "\ufa19"), ("mplus", "Hira", "社の福")]),       # 互換漢字
    ("noto", True, [("noto", "Hira", "\ufa19社の福")]),
    ("mplus", True, [("mplus", "Grek", "Ωμέγα")]),
    ("noto", True, [("noto", "Grek", "Ωμ"), ("mplus", "Grek", "έ"), ("noto", "Grek", "γα")]),
]


class Font:
    def __init__(self, key):
        path, weight = FONTS[key]
        data = (ROOT / "deps/vendor" / path).read_bytes()
        self.sha = hashlib.sha256(data).hexdigest()
        self.path, self.weight = path, weight
        self.hb = hb.Font(hb.Face(hb.Blob(data)))
        self.hb.scale = (EM, EM)
        tables = TTFont(io.BytesIO(data))
        if weight:
            self.hb.set_variations({"wght": weight})
            tables = instantiateVariableFont(tables, {"wght": weight})
        self.cmap = tables.getBestCmap()
        self.ids = {n: i for i, n in enumerate(tables.getGlyphOrder())}
        self.hmtx = tables["hmtx"].metrics
        self.upem = tables["head"].unitsPerEm
        h, o = tables["hhea"], tables["OS/2"]
        typo = o.fsSelection & 1 << 7
        v = (o.sTypoAscender, -o.sTypoDescender, o.sTypoLineGap) if typo else (h.ascent, -h.descent, h.lineGap)
        self.vertical = [round(x * EM / self.upem) for x in v]

    def shape(self, script, text, at=0, whole=None, ligatures=True):
        """whole の中の text を字形に直す。at は text の始まり (文字数)。"""
        whole = whole or text
        b = hb.Buffer()
        b.direction, b.script, b.language = "ltr", script, "ja"
        b.add_utf8(whole.encode(), len(whole[:at].encode()), len(text.encode()))
        hb.shape(self.hb, b, {} if ligatures else {"liga": False, "clig": False})
        return [(i.codepoint, i.cluster, p.x_advance, p.x_offset, p.y_offset) for i, p in zip(b.glyph_infos, b.glyph_positions)]

    def plain(self, text, start):
        """cmap と hmtx だけから分かる答え。フォントにない字があれば None。"""
        out, at = [], start
        for c in text:
            if ord(c) not in self.cmap:
                return None
            n = self.cmap[ord(c)]
            out.append((self.ids[n], at, round(self.hmtx[n][0] * EM / self.upem), 0, 0))
            at += len(c.encode())
        return out

    def every(self):
        """収録されている文字を 1 つずつ字形に直したときの、番号と送り幅のハッシュ (FNV-1a 64)。cmap と違うものは除いて並べる。"""
        h, n, odd = 0xCBF29CE484222325, 0, []
        for cp in sorted(self.cmap):
            c = chr(cp)
            if cp < 0x20 or 0xD800 <= cp < 0xE000:
                odd.append(cp)
                continue
            got, want = self.shape("Latn", c), self.plain(c, 0)
            # 可変フォントの送り幅は、整数に丸めてから伸ばすか、伸ばしてから丸めるかで 1 単位未満ずれる
            same = len(got) == 1 and got[0][0] == want[0][0] and abs(got[0][2] - want[0][2]) <= EM / self.upem and got[0][3:] == (0, 0)
            if not same:
                odd.append(cp)
                continue
            for v in (cp, got[0][0], got[0][2]):
                for k in range(4):
                    h = (h ^ (v >> (8 * k) & 0xFF)) * 0x100000001B3 & 0xFFFFFFFFFFFFFFFF
            n += 1
        return n, h, odd


def escape(s):
    """見えない字、前の字に付く字、別の字と見分けのつかない字 (互換漢字) は番号で書く。"""
    hidden = lambda c: c == "\\" or unicodedata.category(c)[0] in "CM" or 0xF900 <= ord(c) < 0xFB00
    return "".join(f"\\u{{{ord(c):x}}}" if hidden(c) else c for c in s)


def build():
    fonts = {k: Font(k) for k in FONTS}
    lines = [
        "# シェーピングの既知答案。scripts/shaping_answers.py が作る (手で直さない)。",
        f"# fontTools {fontTools.version}、uharfbuzz {hb.__version__} (HarfBuzz {hb.version_string()})。長さは 1em = {EM}。",
        "# font    名前 / ファイル / 太さ / 上・下・行間 / 収録字のうち確かめる数 / そのハッシュ / 除いた字 (16 進)",
        "# case    既定のフォント / 合字を使うか / 文字列。続く run の行がその答え",
        "# run     フォント / 用字系 / 素 (cmap と hmtx のとおり) か 変 / 字形 (番号@元の位置+送り幅、ずらしがあれば :x,y)",
    ]
    for k, f in fonts.items():
        n, h, odd = f.every()
        lines.append("\t".join(["font", k, pathlib.PurePath(f.path).name, str(f.weight or 400), ",".join(map(str, f.vertical)), str(n), f"{h:016x}", " ".join(f"{c:x}" for c in odd)]))
    for base, ligatures, runs in CASES:
        whole = "".join(t for *_, t in runs)
        lines.append("\t".join(["case", base, "合字" if ligatures else "合字なし", escape(whole)]))
        at = 0
        for font, script, text in runs:
            got = fonts[font].shape(script, text, at, whole, ligatures)
            want = fonts[font].plain(text, len(whole[:at].encode()))
            same = want is not None and len(want) == len(got) and all(
                g[:2] == w[:2] and abs(g[2] - w[2]) <= EM / fonts[font].upem and g[3:] == w[3:] for g, w in zip(got, want))
            glyphs = " ".join(f"{g}@{c}+{a}" + (f":{x},{y}" if x or y else "") for g, c, a, x, y in got)
            lines.append("\t".join(["run", font, script, "素" if same else "変", glyphs]))
            at += len(text)
    return "\n".join(lines) + "\n"


text = build()
if "--check" in sys.argv:
    if not OUT.exists() or OUT.read_text(encoding="utf-8") != text:
        sys.exit("答案が違います。scripts/shaping_answers.py で作り直してください")
    print("答案は最新")
else:
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(text, encoding="utf-8")
    print(OUT.relative_to(ROOT), len(text), "文字")
