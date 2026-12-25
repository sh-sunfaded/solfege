#!/usr/bin/env bash
# 静的な Boehm GC (libgc.a) を作り、deps/vendor/gc-static/ に置く (Linux のみ)。
#
# ウィンドウを開くゲームは、GC を実行ファイルに入れるので libgc.a が要る (build.sbt の windowSettings)。
# Ubuntu などは libgc-dev が libgc.a を入れるので、これは要らない。Fedora のように libgc.a を配らない Linux で使う。
# deps/vendor/gc-static/ があれば、build.sbt はそれを使う (環境変数 SOLFEGE_GC_HOME を渡したときは、そちらが先)。
#
#   scripts/gc-static.sh          取得してビルドする (作り済みなら何もしない)
#   scripts/gc-static.sh --force  作り直す
set -euo pipefail
cd "$(dirname "$0")/.."

if [ "$(uname -s)" != Linux ]; then
  echo "Linux 専用です (Windows は vcpkg の bdwgc を SOLFEGE_GC_HOME で渡す)" >&2
  exit 2
fi

out=deps/vendor/gc-static
src=deps/vendor/bdwgc
stamp=$out/.built-from
python3 -I deps/fetch.py bdwgc
want=$(cat deps/vendor/bdwgc.lock)
if [ "${1:-}" != --force ] && [ -f "$out/lib/libgc.a" ] && [ "$(cat "$stamp" 2>/dev/null)" = "$want" ]; then
  echo "作り済み: $out/lib/libgc.a"
  exit 0
fi

build=$(mktemp -d)
trap 'rm -rf "$build"' EXIT
rm -rf "$out"
# 設定は、Ubuntu と Fedora の libgc に合わせる: 大きなヒープ向け、POSIX のスレッド。C++ の部分 (libgccpp) は使わない。
# -fPIC は、位置に依らない実行ファイル (PIE) にもリンクできるように
(
  cd "$build"
  CC="${CC:-clang}" CFLAGS="-O2 -fPIC" CPPFLAGS="-DUSE_GET_STACKBASE_FOR_MAIN -DDONT_UNDEF_EXCEPTIONS" \
    "$OLDPWD/$src/configure" --prefix="$OLDPWD/$out" --disable-docs --enable-large-config --enable-threads=posix \
    --enable-static --disable-shared >configure.log 2>&1 || { cat configure.log; exit 1; }
  make -j"$(nproc)" >make.log 2>&1 || { tail -50 make.log; exit 1; }
  make install >install.log 2>&1 || { cat install.log; exit 1; }
)
echo "$want" >"$stamp"
echo "作りました: $out/lib/libgc.a ($(wc -c <"$out/lib/libgc.a") バイト)"
