import org.scalajs.linker.interface.ModuleKind

// wasm 境界 (@WasmExport/@WasmImport) だけを Scala 2.13 の薄いモジュールに置き、
// アプリ本体は Scala 3 (既定 3.10.1, -Dsv で切替) で書く回避策。
val wasmCfg = Seq(scalaJSLinkerConfig := scalaJSLinkerConfig.value
  .withESFeatures(_.withUseWebAssembly(true))
  .withModuleKind(ModuleKind.WasmModule))

lazy val glue = project.enablePlugins(ScalaJSPlugin)
  .settings(scalaVersion := "2.13.18")

lazy val app = project.enablePlugins(ScalaJSPlugin).settings(wasmCfg).settings(
  scalaVersion := sys.props.getOrElse("sv", "3.10.1"),
  scalaJSUseMainModuleInitializer := true,
  // dependsOn だと sbt が Scala 2.13 / 3 の混在を拒否するため、成果物を直接 classpath に載せる
  Compile / unmanagedClasspath ++= (glue / Compile / exportedProducts).value,
  Compile / mainClass := Some("solfege.app.Main"))
