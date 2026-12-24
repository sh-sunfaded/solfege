#!/usr/bin/env python3
"""deps/lock に書かれた依存を取得し、ハッシュを確かめて deps/vendor/ に展開する。

使い方: python3 -I deps/fetch.py [名前 ...]   (省略するとこの環境に要るものすべて。対象が tools の行は名前を指定したときだけ)
取得済みで lock の行が変わっていなければ何もしない。
"""
import hashlib
import http.client
import platform
import shutil
import subprocess
import sys
import tarfile
import tempfile
import time
import urllib.error
import urllib.request
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
VENDOR = HERE / "vendor"
# やり直すまでに待つ秒数。取得元は、混んでいると 429 で断る (CI の機械は、出口の番地をほかの利用者と分け合っている)
WAITS = (5, 15, 45, 90)


def target() -> str:
    system = platform.system().lower()
    machine = platform.machine().lower()
    if machine not in ("x86_64", "amd64") or system not in ("linux", "windows"):
        sys.exit(f"対象外の環境です: {system} {machine} (v1 は Linux x64 と Windows x64 のみ)")
    return f"{system}-x64"


def entries():
    for line in (HERE / "lock").read_text(encoding="utf-8").splitlines():
        if line.strip() and not line.startswith("#"):
            name, where, kind, digest, url = line.split()
            yield name, where, kind, digest, url


def save(url: str, path: Path) -> str:
    """url の中身を path に書き、SHA-256 を返す。"""
    sha = hashlib.sha256()
    with urllib.request.urlopen(url, timeout=120) as src, open(path, "wb") as dst:
        while block := src.read(1 << 20):
            sha.update(block)
            dst.write(block)
    return sha.hexdigest()


def patiently(url: str, path: Path) -> str:
    """save と同じ。混んでいて断られたときと、つながらないときは、間を空けてやり直す。"""
    for wait in WAITS:
        try:
            return save(url, path)
        except (OSError, http.client.HTTPException) as e:
            # 4xx は、429 のほかはやり直しても同じ
            if isinstance(e, urllib.error.HTTPError) and e.code < 500 and e.code != 429:
                raise
            print(f"{e} ({url})。{wait} 秒後にやり直します", file=sys.stderr, flush=True)
            time.sleep(wait)
    return save(url, path)


def download(url: str, digest: str, into: Path) -> Path:
    url, _, name = url.partition("#")
    path = into / (name or url.rsplit("/", 1)[1])
    got = patiently(url, path)
    if got != digest:
        sys.exit(f"SHA-256 が違います: {url}\n  lock: {digest}\n  実物: {got}")
    return path


def unpack(archive: Path, into: Path) -> Path:
    if archive.suffix == ".zip":
        with zipfile.ZipFile(archive) as z:
            z.extractall(into)
    elif archive.suffix == ".zst":
        # Python の標準に zstd が入るのは 3.14 から。使うのは Linux だけで動かす道具なので、tar に任せる
        subprocess.run(["tar", "--zstd", "-xf", str(archive), "-C", str(into)], check=True)
    else:
        with tarfile.open(archive) as t:
            t.extractall(into, filter="data")
    tops = [p for p in into.iterdir()]
    return tops[0] if len(tops) == 1 and tops[0].is_dir() else into


def checkout(url: str, commit: str, into: Path) -> Path:
    def git(*args: str) -> str:
        return subprocess.run(["git", "-C", str(into), *args], check=True, capture_output=True, text=True).stdout.strip()

    git("init", "-q")
    git("-c", "protocol.version=2", "fetch", "-q", "--depth", "1", url, commit)
    git("-c", "advice.detachedHead=false", "checkout", "-q", "FETCH_HEAD")
    if git("rev-parse", "HEAD") != commit:
        sys.exit(f"commit が違います: {url}")
    # git は取得物を読み取り専用で置く。Windows ではそのままだと消せない
    for p in (into / ".git").rglob("*"):
        p.chmod(0o700)
    shutil.rmtree(into / ".git")
    return into


def main() -> None:
    # Windows の既定の文字コードでは日本語を出力できない
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
    here, wanted = target(), set(sys.argv[1:])
    rows = [e for e in entries() if (e[0] in wanted and e[1] in (here, "all", "tools")) or (not wanted and e[1] in (here, "all"))]
    if missing := wanted - {r[0] for r in rows}:
        sys.exit(f"deps/lock に無い名前です: {', '.join(sorted(missing))}")
    VENDOR.mkdir(exist_ok=True)
    for name, _, kind, digest, url in rows:
        dest, stamp = VENDOR / name, VENDOR / f"{name}.lock"
        if dest.is_dir() and stamp.is_file() and stamp.read_text() == digest:
            print(f"{name}: 取得済み")
            continue
        with tempfile.TemporaryDirectory(dir=VENDOR) as tmp:
            work, out = Path(tmp) / "work", Path(tmp) / "out"
            work.mkdir()
            out.mkdir()
            if kind == "git":
                top = checkout(url, digest, out)
            elif kind == "file":
                download(url, digest, out).chmod(0o755)
                top = out
            else:
                top = unpack(download(url, digest, work), out)
            shutil.rmtree(dest, ignore_errors=True)
            shutil.move(str(top), str(dest))
        stamp.write_text(digest)
        print(f"{name}: {url}")


main()
