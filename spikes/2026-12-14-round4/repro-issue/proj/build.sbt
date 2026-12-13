import org.scalajs.linker.interface.ModuleKind

scalaVersion := sys.props.getOrElse("sv", "3.10.1")
enablePlugins(ScalaJSPlugin)
scalaJSLinkerConfig := scalaJSLinkerConfig.value
  .withESFeatures(_.withUseWebAssembly(true))
  .withModuleKind(ModuleKind.WasmModule)
