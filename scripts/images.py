#!/usr/bin/env python3
"""検査で描いた画像を CI のログ経由で受け渡す。Windows のゴールデン画像を取り込むときに使う。

  images.py dump <フォルダ>                フォルダの下の PNG をすべて標準出力へ書く (CI が失敗したときに呼ぶ)
  images.py load <ログ> <名前> <フォルダ>   ログのうち、名前が <名前> のフォルダから書かれた PNG を、フォルダの下に戻す

成果物 (logs-*) にも同じ画像がある。ログにも書くのは、成果物の置き場所へ接続できない環境でも取り込めるようにするため。
"""
import base64
import re
import sys
from pathlib import Path

HEAD, WIDTH = "@png ", 4000


def dump(root: Path) -> None:
    for f in sorted(root.rglob("*.png")):
        text = base64.b64encode(f.read_bytes()).decode()
        name = f"{root.name}/{f.relative_to(root).as_posix()}"
        print(f"::group::{name}")
        for i in range(0, len(text), WIDTH):
            print(f"{HEAD}{name} {text[i:i + WIDTH]}")
        print("::endgroup::")


def load(log: Path, source: str, root: Path) -> None:
    parts: dict[str, list[str]] = {}
    for line in log.read_text(encoding="utf-8", errors="replace").splitlines():
        # ログの各行の先頭には時刻が付く
        if m := re.search(re.escape(f"{HEAD}{source}/") + r"([A-Za-z0-9_][A-Za-z0-9_/.-]*\.png) ([A-Za-z0-9+/=]+)$", line):
            parts.setdefault(m[1], []).append(m[2])
    for name, chunks in parts.items():
        if ".." in name:
            sys.exit(f"使えない名前です: {name}")
        data = base64.b64decode("".join(chunks), validate=True)
        if not data.startswith(b"\x89PNG\r\n\x1a\n"):
            sys.exit(f"PNG ではありません: {name}")
        (root / name).parent.mkdir(parents=True, exist_ok=True)
        (root / name).write_bytes(data)
        print(f"{root / name} ({len(data)} バイト)")


def main() -> None:
    sys.stdout.reconfigure(encoding="utf-8")
    match sys.argv[1:]:
        case ["dump", root]:
            dump(Path(root))
        case ["load", log, source, root]:
            load(Path(log), source, Path(root))
        case _:
            sys.exit(__doc__)


main()
