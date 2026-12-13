import org.scalajs.linker.interface.ModuleKind
scalaVersion := sys.props.getOrElse("sv", "2.13.18")
enablePlugins(ScalaJSPlugin)
scalaJSLinkerConfig := scalaJSLinkerConfig.value
  .withExperimentalUseWebAssembly(true)
  .withModuleKind(ModuleKind.WasmModule)
