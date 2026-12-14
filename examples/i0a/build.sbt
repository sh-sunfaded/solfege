// Solfege I0a: 数値のみ Hello wasm (Scala.js 1.23 bare WasmModule) と
// Scala Native ホスト (wasmtime v51 C API) の往復。SPEC v0.9 §3 / §11 / §17 / §19。
import org.scalajs.linker.interface.ModuleKind
import scala.scalanative.build._
import sbtcrossproject.CrossPlugin.autoImport.{crossProject, CrossType}

val scala3   = "3.10.1"  // 本体 (host / IR / solfege-ui)
val scala213 = "2.13.18" // solfege-ui-abi 専用。Scala 3.11.0 で撤去 (SPEC §3)

val wasmtimeHome =
  sys.env.getOrElse("WASMTIME_C_API", "/opt/tools/wasmtime-v51.0.0-x86_64-linux-c-api")

ThisBuild / scalaVersion := scala3
ThisBuild / scalacOptions ++= Seq("-deprecation", "-feature")

// IR / ABI 定数 (JS / Native / JVM 共通)
lazy val ir = crossProject(JSPlatform, NativePlatform, JVMPlatform)
  .crossType(CrossType.Pure)
  .in(file("solfege-ir"))
  .settings(name := "solfege-ir")

// wasm の @WasmExport / @WasmImport 宣言だけを置く Scala 2.13 境界 (暫定)
lazy val uiAbi = project
  .in(file("solfege-ui-abi"))
  .enablePlugins(ScalaJSPlugin)
  .settings(name := "solfege-ui-abi", scalaVersion := scala213)

// UI 計算層 (Scala 3、bare WasmModule)
lazy val ui = project
  .in(file("solfege-ui"))
  .enablePlugins(ScalaJSPlugin)
  .dependsOn(ir.js)
  .settings(
    name := "solfege-ui",
    scalaJSLinkerConfig ~= (_.withESFeatures(_.withUseWebAssembly(true)).withModuleKind(ModuleKind.WasmModule)),
    scalaJSUseMainModuleInitializer := true,
    Compile / mainClass := Some("solfege.ui.Main"),
    // dependsOn は Scala 2.13 / 3 の混在を拒否するため、境界の成果物を直接 classpath に載せる
    Compile / unmanagedClasspath ++= (uiAbi / Compile / exportedProducts).value
  )

val nativeSettings = Seq(
  nativeConfig ~= { c =>
    c.withGC(GC(sys.props.getOrElse("gc", "boehm")))
      .withMode(Mode.releaseFast)
      .withLTO(LTO.none)
      .withCompileOptions(c.compileOptions ++ Seq(s"-I$wasmtimeHome/include", "-O2"))
      .withLinkingOptions(c.linkingOptions ++ Seq(s"$wasmtimeHome/lib/libwasmtime.a", "-lpthread", "-ldl", "-lm"))
  }
)

// wasmtime 埋め込み・ブリッジ・状態機械・trap 復旧
lazy val host = project
  .in(file("solfege-host"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(ir.native)
  .settings(name := "solfege-host")
  .settings(nativeSettings)

// I0a の計測ランナー
lazy val i0a = project
  .in(file("i0a-app"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(host)
  .settings(name := "i0a", Compile / mainClass := Some("solfege.i0a.Main"))
  .settings(nativeSettings)
