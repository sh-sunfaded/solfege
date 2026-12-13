import org.scalajs.sbtplugin.ScalaJSPlugin.autoImport._
import org.scalajs.linker.interface.ModuleKind
scalaVersion := sys.props.getOrElse("sv", "2.13.18")
enablePlugins(ScalaJSPlugin)
libraryDependencies += "com.raquo" %% "airstream" % "17.2.0"
scalaJSLinkerConfig ~= (_.withExperimentalUseWebAssembly(true).withModuleKind(ModuleKind.WasmModule))
