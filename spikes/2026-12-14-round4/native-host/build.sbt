import scala.scalanative.build._
scalaVersion := sys.props.getOrElse("sv", "3.9.0")
enablePlugins(ScalaNativePlugin)
nativeConfig ~= { c =>
  val gc = sys.props.getOrElse("gc", "boehm")
  c.withGC(GC(gc))
   .withMode(Mode.releaseFast)
   .withLTO(LTO.none)
   .withCompileOptions(c.compileOptions ++ Seq("-I/opt/tools/wasmtime-v51.0.0-x86_64-linux-c-api/include", "-O2"))
   .withLinkingOptions(c.linkingOptions ++ Seq("/opt/tools/wasmtime-v51.0.0-x86_64-linux-c-api/lib/libwasmtime.a", "-lpthread", "-ldl", "-lm"))
}
