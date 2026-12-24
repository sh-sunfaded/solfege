// 見本のゲーム「祓い札」。スナップショット版の Solfege を、外のプロジェクトとして使う。
//
// 先に、Solfege のリポジトリのルートで ./examples/fuda/setup.sh を動かしておくこと (README)。
import org.scalajs.linker.interface.ModuleKind
import sbtcrossproject.CrossPlugin.autoImport.{crossProject, CrossType}
import scala.scalanative.build._

/** 使う Solfege の版。 */
val solfege = "0.1.0-SNAPSHOT"
/** Solfege のソースの場所。jar に入らないもの (C のライブラリ、ヘッダ、フォント) を、ここから読む。 */
val home = file(sys.env.getOrElse("SOLFEGE_HOME", "../..")).toPath.toAbsolutePath.normalize.toString.replace('\\', '/')

ThisBuild / scalaVersion := "3.10.1"
ThisBuild / organization := "fuda"
ThisBuild / version      := "1.0.0"

val common = Seq(scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked", "-Wvalue-discard"))

// ---- 規則と、ゲームと UI の約束。両方が同じものをコンパイルする。試験は JVM で ----
lazy val core = crossProject(JSPlatform, JVMPlatform, NativePlatform)
  .crossType(CrossType.Pure)
  .in(file("core"))
  .settings(common, name := "fuda-core", libraryDependencies += "solfege" %% "solfege-ir" % solfege)
  .jvmSettings(libraryDependencies += "org.scalameta" %% "munit" % "1.3.7" % Test)

// ---- 絵。素材のファイルは持たず、始めるときに Scala で塗る ----
lazy val art = crossProject(JVMPlatform, NativePlatform)
  .crossType(CrossType.Pure)
  .in(file("art"))
  .settings(common, name := "fuda-art")

// ---- UI。Scala.js で wasm になる ----
lazy val ui = project
  .in(file("ui"))
  .enablePlugins(ScalaJSPlugin)
  .dependsOn(core.js)
  .settings(
    common, name := "fuda-ui",
    // solfege-ui-abi は wasm の入口だけを置いたモジュールで、Scala 2.13 の名前で公開されている
    libraryDependencies ++= Seq("solfege" %% "solfege-ui" % solfege, "solfege" % "solfege-ui-abi_sjs1_2.13" % solfege),
    scalaJSLinkerConfig ~= (_.withESFeatures(_.withUseWebAssembly(true)).withModuleKind(ModuleKind.WasmModule)),
    scalaJSUseMainModuleInitializer := true
  )

// ---- ネイティブ側。Solfege の C のソースは jar に入っていて、ここの設定でコンパイルされる ----
val isWindows = sys.props("os.name").toLowerCase.contains("windows")
/** Boehm GC の置き場。Linux は OS のパッケージを使うので不要、Windows は vcpkg の導入先を渡す。 */
val gcHome = sys.env.get("SOLFEGE_GC_HOME")

val native = Seq(
  nativeConfig ~= { c =>
    val headers = Seq("wasmtime/include", "sokol", "stb", "freetype/include", "freetype", "harfbuzz/src", "yoga").map(d => s"$home/deps/vendor/$d") ++
      gcHome.map(_ + "/include") :+ s"$home/solfege-gfx/native/src/main/resources/scala-native"
    val base = c
      .withGC(GC.boehm).withMode(Mode.releaseFast).withLTO(LTO.none)
      .withCompileOptions(_ ++ headers.map("-I" + _) :+ "-O2")
    if (isWindows)
      base
        .withCompileOptions(_ ++ Seq("-fms-runtime-lib=dll", "-DGC_NOT_DLL", "-DWASM_API_EXTERN=", "-DWASI_API_EXTERN=", "-D_ALLOW_COMPILER_AND_STL_VERSION_MISMATCH"))
        .withLinkingOptions(_ ++ gcHome.map(h => s"-L$h/lib") ++
          Seq(s"$home/deps/vendor/wasmtime/lib/wasmtime.lib", "-Wl,/NODEFAULTLIB:libcmt", "-Wl,/DEFAULTLIB:msvcrt") ++
          Seq("ws2_32", "advapi32", "userenv", "ntdll", "shell32", "ole32", "bcrypt", "winmm", "psapi", "synchronization").map("-l" + _))
    else
      base.withLinkingOptions(_ ++ Seq(s"$home/deps/vendor/wasmtime/lib/libwasmtime.a", s"-L$home/deps/link") ++
        Seq("pthread", "dl", "m", "GL", "stdc++", "X11", "Xi", "Xcursor").map("-l" + _))
  }
)

/** UI の wasm を機械語にする、Solfege の道具。 */
lazy val precompile = project
  .in(file("precompile"))
  .enablePlugins(ScalaNativePlugin)
  .settings(native, libraryDependencies += "solfege" %% "solfege-precompile" % solfege, Compile / mainClass := Some("solfege.precompile.Main"))

// ---- ゲーム。UI は実行ファイルに入る ----
lazy val game = project
  .in(file("game"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(core.native, art.native)
  .settings(
    common, native, name := "fuda",
    libraryDependencies += "solfege" %% "solfege-game" % solfege,
    Compile / resourceGenerators += Def.task {
      EmbedUi.run(
        tool = fileConverter.value.toPath((precompile / Compile / nativeLink).value),
        wasm = (ui / Compile / fullLinkJSOutput).value.toPath.resolve("main.wasm"),
        out = (Compile / resourceManaged).value.toPath
      )
    }.taskValue
  )

lazy val root = project.in(file(".")).aggregate(core.jvm, art.jvm, ui, game).settings(name := "fuda-root")
