// Solfege: Scala Native 製ゲームのための UI フレームワーク (SPEC.md)。
// モジュール構成は SPEC §3 / §19、版のピン留めは §18。
import org.scalajs.linker.interface.ModuleKind
import scala.scalanative.build._
import sbtcrossproject.CrossPlugin.autoImport.{crossProject, CrossType}

val scala3   = "3.10.1"  // 本体 (host / IR / solfege-ui)
val scala213 = "2.13.18" // solfege-ui-abi 専用。Scala 3.11.0 で撤去 (SPEC §3)

// テスト専用の依存 (配布物には入らない)
val munitVersion      = "1.3.7"
val munitCheckVersion = "1.3.1"

ThisBuild / scalaVersion := scala3
ThisBuild / organization := "solfege"
ThisBuild / version      := "0.1.0-SNAPSHOT"

val commonScala3 = Seq(
  scalacOptions ++= Seq(
    "-deprecation",
    "-feature",
    "-unchecked",
    "-Wvalue-discard",
    // sealed ADT の扱い漏れ (E029) と到達しない分岐をエラーにする (SPEC §4: 契約違反はコンパイル時に潰す)
    "-Wconf:id=E029:error",
    "-Wconf:id=E030:error"
  )
)

val testDeps = Seq(
  libraryDependencies ++= Seq(
    "org.scalameta" %% "munit"            % munitVersion      % Test,
    "org.scalameta" %% "munit-scalacheck" % munitCheckVersion % Test
  )
)

// ---- IR / ABI 定数 (JS / Native / JVM 共通) ----
lazy val ir = crossProject(JSPlatform, NativePlatform, JVMPlatform)
  .crossType(CrossType.Full)
  .in(file("solfege-ir"))
  .settings(name := "solfege-ir")
  .settings(commonScala3)
  .jvmSettings(testDeps)

// ---- コンパイルできてはいけないコード。集約に入れず、checkNegative が「狙った理由で失敗すること」を確かめる ----
val checkNegative = taskKey[Unit]("負例が、印 (// E029 など) を付けた行だけ、その番号のエラーで落ちることを確かめる")
lazy val irNegative = project
  .in(file("solfege-ir/negative"))
  .dependsOn(ir.jvm)
  .settings(name := "solfege-ir-negative")
  .settings(commonScala3)
  .settings(checkNegative := Def.uncached(NegativeCheck.run((Compile / sources).value, (Compile / compile).result.value)))

// ---- wasm の @WasmExport / @WasmImport 宣言だけを置く Scala 2.13 境界 (暫定、SPEC §3) ----
lazy val uiAbi = project
  .in(file("solfege-ui-abi"))
  .enablePlugins(ScalaJSPlugin)
  .settings(name := "solfege-ui-abi", scalaVersion := scala213)

// ---- UI 計算層。本番は wasm、ロジックの単体テストは JVM ----
lazy val ui = crossProject(JSPlatform, JVMPlatform)
  .crossType(CrossType.Full)
  .in(file("solfege-ui"))
  .dependsOn(ir)
  .settings(name := "solfege-ui")
  .settings(commonScala3)
  // UI コードの例外は種類を問わず受け止めて報告する (SPEC §16 F9)。Throwable を捕まえるのは意図どおり
  .settings(scalacOptions += "-Wconf:id=E235:silent")
  .jvmSettings(testDeps)
  .jvmSettings(Test / parallelExecution := false) // Rx / Tree は wasm と同じく 1 つきりの object
  .jsSettings(
    // dependsOn は Scala 2.13 / 3 の混在を拒否するため、境界の成果物を直接 classpath に載せる。
    // unmanagedJars はプロジェクト依存をたどって伝わるので、UI アプリ側での指定は要らない
    Compile / unmanagedJars ++= (uiAbi / Compile / exportedProducts).value
  )

/** UI アプリ (bare WasmModule) の共通設定。 */
val uiAppSettings = Seq(
  scalaJSLinkerConfig ~= (_.withESFeatures(_.withUseWebAssembly(true)).withModuleKind(ModuleKind.WasmModule)),
  scalaJSUseMainModuleInitializer := true
)

// ---- ネイティブ側の共通設定 ----
/** `deps/fetch.py` が置いた依存。clang は別の作業ディレクトリで動くので絶対パスにする。 */
def vendor(name: String): String = file("deps/vendor").getAbsoluteFile.toPath.resolve(name).normalize.toString.replace('\\', '/')
val wasmtimeHome = sys.env.getOrElse("WASMTIME_C_API", vendor("wasmtime"))
val isWindows    = sys.props("os.name").toLowerCase.contains("windows")
/** Boehm GC の置き場 (include/ と lib/)。Linux は OS のパッケージを使うので不要、Windows は vcpkg の導入先を渡す。 */
val gcHome       = sys.env.get("SOLFEGE_GC_HOME")

val nativeSettings = Seq(
  nativeConfig ~= { c =>
    // GC は boehm か none に固定 (SPEC §13)。環境変数は計測用
    val base = c.withGC(GC(sys.env.getOrElse("SOLFEGE_GC", "boehm"))).withMode(Mode.releaseFast).withLTO(LTO.none)
    val compile = Seq(s"-I$wasmtimeHome/include", "-O2") ++ gcHome.map(h => s"-I$h/include")
    val link    = gcHome.map(h => s"-L$h/lib").toSeq
    if (isWindows)
      // wasmtime.lib は動的 CRT (/MD) 向けなので全体を揃える。clang が既定で足す静的 CRT は外す。
      // MSVC の標準ライブラリは新しい Clang だけを受け付けるので、Scala Native の eh.cpp のために版の確認を外す
      base
        .withCompileOptions(_ ++ compile ++ Seq("-fms-runtime-lib=dll", "-DGC_NOT_DLL", "-DWASM_API_EXTERN=", "-DWASI_API_EXTERN=",
          "-D_ALLOW_COMPILER_AND_STL_VERSION_MISMATCH"))
        .withLinkingOptions(_ ++ link ++ Seq(s"$wasmtimeHome/lib/wasmtime.lib", "-Wl,/NODEFAULTLIB:libcmt", "-Wl,/DEFAULTLIB:msvcrt") ++
          Seq("ws2_32", "advapi32", "userenv", "ntdll", "shell32", "ole32", "bcrypt", "winmm", "psapi", "synchronization").map("-l" + _))
    else
      base
        .withCompileOptions(_ ++ compile)
        .withLinkingOptions(_ ++ link ++ Seq(s"$wasmtimeHome/lib/libwasmtime.a", "-lpthread", "-ldl", "-lm"))
  }
)

// ---- host: wasmtime の埋め込み・フレームの調停・復旧。OS に依存しない部分は JVM で単体テストする ----
lazy val host = crossProject(NativePlatform, JVMPlatform)
  .crossType(CrossType.Full)
  .in(file("solfege-host"))
  .dependsOn(ir)
  .settings(name := "solfege-host")
  .settings(commonScala3)
  .jvmSettings(testDeps)
  .jvmSettings(Test / parallelExecution := false)
  .nativeSettings(nativeSettings)
lazy val hostJVM    = host.jvm.dependsOn(ui.jvm % Test)
lazy val hostNative = host.native

// ---- examples の共通部品 (検査の集計と分位点) ----
lazy val kit = project
  .in(file("examples/kit"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(host.native)
  .settings(name := "solfege-example-kit")
  .settings(commonScala3)
  .settings(nativeSettings)

// ---- examples/i1: HUD 100 ノードなどの計測用 UI とランナー ----
lazy val i1Ui = project
  .in(file("examples/i1/ui"))
  .enablePlugins(ScalaJSPlugin)
  .dependsOn(ui.js)
  .settings(name := "i1-ui", Compile / mainClass := Some("solfege.i1.ui.Main"))
  .settings(commonScala3)
  .settings(uiAppSettings)

lazy val i1 = project
  .in(file("examples/i1/app"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(kit)
  .settings(name := "i1", Compile / mainClass := Some("solfege.i1.Main"))
  .settings(commonScala3)
  .settings(nativeSettings)

// ---- まとめ (`sbt test` などの対象)。負例は入れない ----
lazy val root = project
  .in(file("."))
  .settings(name := "solfege", publish / skip := true)
  .aggregate(ir.js, ir.native, ir.jvm, uiAbi, ui.js, ui.jvm, host.native, hostJVM, kit, i1Ui, i1)
