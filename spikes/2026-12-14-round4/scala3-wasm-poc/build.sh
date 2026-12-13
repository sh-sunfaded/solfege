#!/usr/bin/env bash
# Scala 3.10.1 の Scala.js バックエンドを Scala.js IR 1.23 に差し替え、
# @WasmExport / @WasmImport を出力できるようにした PoC コンパイラを手元で組み立てる。
# 本格実装ではない。upstream (scala/scala3) への提案の下書き。
#
# 前提: coursier (cs), java 17+, sbt 2.x (link/ で fullLinkJS)
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
W=${WORK:-$HERE/work}
SV=3.10.1
SJS=1.23.0
CS=${CS:-cs}
rm -rf "$W"; mkdir -p "$W"/{src/ir,src/backend,src/transform,outir,out,classes,dl}
cd "$W/dl"
# 1) ソース取得 (scala3-compiler の sources jar と scalajs-ir の sources jar)
DOTTY_SRC=$($CS fetch --sources --default=false "org.scala-lang:scala3-compiler_3:$SV" | grep "/scala3-compiler_3-$SV-sources.jar")
IR_SRC=$($CS fetch --sources --default=false "org.scala-js:scalajs-ir_2.13:$SJS" | grep "/scalajs-ir_2.13-$SJS-sources.jar")
mkdir dotty ir && (cd dotty && jar xf "$DOTTY_SRC") && (cd ir && jar xf "$IR_SRC")
# 2) IR 1.23 を dotty.tools.sjs.ir に再配置 (Scala 3 の同梱 IR と同じ流儀)
for f in ir/org/scalajs/ir/*.scala; do
  sed -e 's/^package org\.scalajs\.ir/package dotty.tools.sjs.ir/' \
      -e 's/org\.scalajs\.ir\./dotty.tools.sjs.ir./g' "$f" > "$W/src/ir/$(basename "$f")"
done
cp dotty/dotty/tools/backend/sjs/*.scala "$W/src/backend/"
cp dotty/dotty/tools/dotc/transform/sjs/*.scala "$W/src/transform/"
# 3) ClassDef.jsNativeMembers -> topLevelImportDefs (IR 1.23 の改名) + wasm 対応パッチ
patch -p5 -d "$W/src/backend" < "$HERE/scala3-$SV-sjs-1.23-wasm.patch"
# 4) コンパイル: IR は explicit-nulls なし、バックエンドは explicit-nulls あり (dotty 本体と同じ)
CP=$($CS fetch "org.scala-lang:scala3-compiler_3:$SV" | tr '\n' ':')
java -cp "$CP" dotty.tools.dotc.Main -classpath "$CP" -d "$W/outir" -nowarn "$W"/src/ir/*.scala
java -cp "$CP" dotty.tools.dotc.Main -Yexplicit-nulls -classpath "$W/outir:$CP" -d "$W/out" -nowarn \
  "$W"/src/backend/*.scala "$W"/src/transform/*.scala
# 5) 改造コンパイラ (差し替えクラスを先頭に置く) で Hello.scala を Scala 3 としてコンパイル
LIBCP=$($CS fetch "org.scala-lang:scala3-library_sjs1_3:$SV" "org.scala-js:scalajs-library_2.13:$SJS" | tr '\n' ':')
java -cp "$W/outir:$W/out:$CP" dotty.tools.dotc.Main -scalajs -classpath "$LIBCP" -d "$W/classes" \
  "$HERE/../hello-wasm/src/main/scala/Hello.scala"
# 6) 普通の sbt-scalajs 1.23 でリンク (lib/ の jar を unmanaged として拾わせる)
mkdir -p "$HERE/link/lib" && (cd "$W/classes" && jar cf "$HERE/link/lib/app.jar" .)
echo "next: cd $HERE/link && sbt fullLinkJS  ->  target/out/sjs1/scala-$SV/link/link-opt/main.wasm"
