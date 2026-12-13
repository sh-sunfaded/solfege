import scala.scalanative.build._
scalaVersion := sys.props.getOrElse("sv", "3.10.1")
enablePlugins(ScalaNativePlugin)
nativeConfig ~= { c =>
  c.withGC(GC(sys.props.getOrElse("gc", "boehm"))).withMode(Mode.releaseFast).withLTO(LTO.none)
   .withCompileOptions(c.compileOptions ++ Seq("-I/work/deps/yoga", "-O2"))
   .withLinkingOptions(c.linkingOptions ++ Seq("/work/deps/yoga/build/libyogacore.a", "-lstdc++", "-lm"))
}
