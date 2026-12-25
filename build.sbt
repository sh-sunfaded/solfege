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

/** Lean で証明した関数と実装を突き合わせる試験 (`*ProofTest`) が共通で使う部品 (proofs/README.md)。 */
val proofDeps = testDeps ++ Seq(Test / unmanagedSourceDirectories += file("proofs/scala").getAbsoluteFile)

// ---- IR / ABI 定数 (JS / Native / JVM 共通) ----
lazy val ir = crossProject(JSPlatform, NativePlatform, JVMPlatform)
  .crossType(CrossType.Full)
  .in(file("solfege-ir"))
  .settings(name := "solfege-ir")
  .settings(commonScala3)
  .jvmSettings(proofDeps)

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
/** Boehm GC の置き場 (include/ と lib/)。Windows は vcpkg の導入先を渡す。Linux はふつう OS のパッケージを使うので不要だが、
  * libgc.a を配らない Linux (Fedora など) では、`scripts/gc-static.sh` が作る deps/vendor/gc-static を使う。
  */
val gcHome       = sys.env.get("SOLFEGE_GC_HOME").orElse {
  val built = file("deps/vendor/gc-static").getAbsoluteFile
  if (!isWindows && (built / "lib" / "libgc.a").isFile) Some(built.toPath.normalize.toString) else None
}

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

/** 画面を持つアプリ (Solfege を組み込んだゲーム) の設定。wasmtime に加えて描画のライブラリをつなぐ。 */
val gameSettings = nativeSettings ++ Seq(
  nativeConfig ~= { c =>
    val includes = Seq("sokol", "stb", "freetype/include", "freetype", "harfbuzz/src", "yoga").map(n => s"-I${vendor(n)}")
    // Windows の d3d11 / dxgi は sokol のヘッダが自分でリンクを指示する。C++ の標準ライブラリは Yoga だけが使う
    c.withCompileOptions(_ ++ includes).withLinkingOptions(_ ++ (if (isWindows) Nil else Seq("-lGL", "-lstdc++")))
  }
)

/** 自分でも sokol を使うアプリの設定。組み込み方をそろえるヘッダ slf_sokol.h は solfege-gfx のものを使う。 */
val sokolSettings = gameSettings ++ Seq(
  nativeConfig ~= { c =>
    val header = file("solfege-gfx/native/src/main/resources/scala-native").getAbsoluteFile.toPath.normalize.toString.replace('\\', '/')
    c.withCompileOptions(_ :+ s"-I$header")
  }
)
/** 画面のない舞台 (examples/stage) を使う検査ランナーの設定。 */
val stageSettings = sokolSettings ++ Seq(
  nativeConfig ~= { c => if (isWindows) c else c.withLinkingOptions(_ :+ "-lEGL") }
)
/** sokol_app でウィンドウを開き、配布もするゲームの設定。Windows のライブラリは sokol_app.h が自分で指示する。
  *
  * Boehm GC の共有ライブラリは入っていない Linux が多いので、実行ファイルに入れる (Windows は vcpkg の時点で静的)。
  * Scala Native は `-lgc` と書いてリンクするので、静的なほうを選ばせる指示書 (deps/link) を先に見つけさせる。
  */
val windowSettings = sokolSettings ++ Seq(
  nativeConfig ~= { c =>
    if (isWindows) c
    else c.withLinkingOptions(_ ++ Seq("-lX11", "-lXi", "-lXcursor", s"-L${file("deps/link").getAbsoluteFile.toPath.normalize}"))
  }
)

// ---- host: wasmtime の埋め込み・フレームの調停・復旧。OS に依存しない部分は JVM で単体テストする ----
lazy val host = crossProject(NativePlatform, JVMPlatform)
  .crossType(CrossType.Full)
  .in(file("solfege-host"))
  .dependsOn(ir)
  .settings(name := "solfege-host")
  .settings(commonScala3)
  .jvmSettings(proofDeps)
  .jvmSettings(Test / parallelExecution := false)
  .nativeSettings(nativeSettings)
lazy val hostJVM    = host.jvm.dependsOn(ui.jvm % Test)
lazy val hostNative = host.native

// ---- レイアウトと描画。計算は JVM で単体テストし、native に残すのは C ライブラリとの境界だけにする ----
lazy val layout = crossProject(NativePlatform, JVMPlatform)
  .crossType(CrossType.Full)
  .in(file("solfege-layout"))
  .dependsOn(ir)
  .settings(name := "solfege-layout")
  .settings(commonScala3)
  .jvmSettings(testDeps)
  .nativeSettings(gameSettings)

lazy val gfx = crossProject(NativePlatform, JVMPlatform)
  .crossType(CrossType.Full)
  .in(file("solfege-gfx"))
  .settings(name := "solfege-gfx")
  .settings(commonScala3)
  .jvmSettings(proofDeps)
  .nativeSettings(gameSettings)

lazy val text = crossProject(NativePlatform, JVMPlatform)
  .crossType(CrossType.Full)
  .in(file("solfege-text"))
  .dependsOn(ir, gfx)
  .settings(name := "solfege-text")
  .settings(commonScala3)
  .jvmSettings(proofDeps)
  .nativeSettings(gameSettings)

// ---- ゲームに組み込む入口 (公開 API)。host・レイアウト・テキスト・描画を束ねる ----
lazy val game = crossProject(NativePlatform, JVMPlatform)
  .crossType(CrossType.Full)
  .in(file("solfege-game"))
  .dependsOn(host, layout, gfx, text)
  .settings(name := "solfege-game")
  .settings(commonScala3)
  .jvmSettings(testDeps)
  .jvmSettings(Test / parallelExecution := false)
  .nativeSettings(gameSettings)
lazy val gameJVM    = game.jvm.dependsOn(ui.jvm % Test, hostJVM % "test->test", text.jvm % "test->test")
lazy val gameNative = game.native

// ---- 配布用: UI の wasm を事前コンパイルして、ゲームの実行ファイルに入れる道具 (SPEC §10) ----
lazy val precompile = project
  .in(file("solfege-precompile"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(host.native)
  .settings(name := "solfege-precompile", Compile / mainClass := Some("solfege.precompile.Main"))
  .settings(commonScala3)
  .settings(nativeSettings)

/** UI アプリの wasm を実行ファイルに入れる。ゲームは `Launcher.startEmbedded` で起動する。
  *
  * CI は別の job がリンクした .wasm を置いてから動かすので、`SOLFEGE_PREBUILT_WASM` があればリンクし直さない。
  */
def embedUi(app: Project) = {
  val linked: Def.Initialize[Task[File]] =
    if (sys.env.contains("SOLFEGE_PREBUILT_WASM")) Def.task((app / Compile / fullLinkJS / scalaJSLinkerOutputDirectory).value)
    else app / Compile / fullLinkJSOutput
  Seq(
    Compile / resourceGenerators += Def.task {
      EmbedUi.run(
        tool = fileConverter.value.toPath((precompile / Compile / nativeLink).value),
        wasm = linked.value.toPath.resolve("main.wasm"),
        out = (Compile / resourceManaged).value.toPath
      )
    }.taskValue
  )
}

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

// ---- examples/stage: 画面のない環境で sokol を動かす舞台 (GL は EGL surfaceless、Windows は D3D11) と、画素の比較 ----
lazy val stage = project
  .in(file("examples/stage"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(kit, gameNative)
  .settings(name := "solfege-example-stage")
  .settings(commonScala3)
  .settings(stageSettings)

// ---- examples/i2: 描画の検査 (参照実装・ゴールデン画像) と計測 ----
lazy val i2Ui = project
  .in(file("examples/i2/ui"))
  .enablePlugins(ScalaJSPlugin)
  .dependsOn(ui.js)
  .settings(name := "i2-ui", Compile / mainClass := Some("solfege.i2.ui.Main"))
  .settings(commonScala3)
  .settings(uiAppSettings)

lazy val i2 = project
  .in(file("examples/i2/app"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(stage)
  .settings(name := "i2", Compile / mainClass := Some("solfege.i2.Main"))
  .settings(commonScala3)
  .settings(stageSettings)

// ---- examples/i3: 文字の検査 (シェーピングの既知答案・ゴールデン画像・別の実装との比較) と計測 ----
lazy val i3Ui = project
  .in(file("examples/i3/ui"))
  .enablePlugins(ScalaJSPlugin)
  .dependsOn(ui.js)
  .settings(name := "i3-ui", Compile / mainClass := Some("solfege.i3.ui.Main"))
  .settings(commonScala3)
  .settings(uiAppSettings)

lazy val i3 = project
  .in(file("examples/i3/app"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(stage)
  .settings(name := "i3", Compile / mainClass := Some("solfege.i3.Main"))
  .settings(commonScala3)
  .settings(stageSettings)

// ---- examples/i4: 操作の検査 (入力 → イベント → 差分 → 描画) と計測 ----
lazy val i4Ui = project
  .in(file("examples/i4/ui"))
  .enablePlugins(ScalaJSPlugin)
  .dependsOn(ui.js)
  .settings(name := "i4-ui", Compile / mainClass := Some("solfege.i4.ui.Main"))
  .settings(commonScala3)
  .settings(uiAppSettings)

lazy val i4 = project
  .in(file("examples/i4/app"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(stage)
  .settings(name := "i4", Compile / mainClass := Some("solfege.i4.Main"))
  .settings(commonScala3)
  .settings(stageSettings)

// ---- examples/i5: レイアウトの検査 (既知答案・差分適用 = 全置換・ゴールデン画像)、基本ウィジェット、計測 ----
lazy val i5Ui = project
  .in(file("examples/i5/ui"))
  .enablePlugins(ScalaJSPlugin)
  .dependsOn(ui.js)
  .settings(name := "i5-ui", Compile / mainClass := Some("solfege.i5.ui.Main"))
  .settings(commonScala3)
  .settings(uiAppSettings)

lazy val i5 = project
  .in(file("examples/i5/app"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(stage)
  .settings(name := "i5", Compile / mainClass := Some("solfege.i5.Main"))
  .settings(commonScala3)
  .settings(stageSettings)

// ---- examples/i6: 見本のゲーム「灯守」。UI の .cwasm を実行ファイルに入れる ----
/** UI とゲームの約束 (topic とイベント)。両方のソースに入れる。 */
val i6Contract = Compile / unmanagedSourceDirectories += file("examples/i6/contract").getAbsoluteFile

lazy val i6Ui = project
  .in(file("examples/i6/ui"))
  .enablePlugins(ScalaJSPlugin)
  .dependsOn(ui.js)
  .settings(name := "i6-ui", Compile / mainClass := Some("solfege.i6.ui.Main"), i6Contract)
  .settings(commonScala3)
  .settings(uiAppSettings)

lazy val i6Game = project
  .in(file("examples/i6/game"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(gameNative)
  .settings(name := "i6-game", Compile / mainClass := Some("solfege.i6.Play"), i6Contract)
  .settings(commonScala3)
  .settings(windowSettings)
  .settings(embedUi(i6Ui))

// ゲームを台本どおりに動かす検査と、フレームの予算の計測
lazy val i6 = project
  .in(file("examples/i6/app"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(i6Game, stage)
  .settings(name := "i6", Compile / mainClass := Some("solfege.i6.Main"))
  .settings(commonScala3)
  .settings(windowSettings)
  .settings(nativeConfig ~= { c => if (isWindows) c else c.withLinkingOptions(_ ++ Seq("-lEGL", "-lXtst")) })

// ---- examples/bench-game: GPUI と比べるための小さな「灯守」(題名・戦い・休む・終わり)。本物のウィンドウで台本どおりに遊ぶ ----
val benchGameContract = Compile / unmanagedSourceDirectories += file("examples/bench-game/contract").getAbsoluteFile

lazy val benchGameUi = project
  .in(file("examples/bench-game/ui"))
  .enablePlugins(ScalaJSPlugin)
  .dependsOn(ui.js)
  .settings(name := "bench-game-ui", Compile / mainClass := Some("solfege.benchgame.ui.Main"), benchGameContract)
  .settings(commonScala3)
  .settings(uiAppSettings)

lazy val benchGame = project
  .in(file("examples/bench-game/game"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(gameNative)
  .settings(name := "bench-game", Compile / mainClass := Some("solfege.benchgame.Main"), benchGameContract)
  .settings(commonScala3)
  .settings(windowSettings)
  .settings(embedUi(benchGameUi))

// ---- examples/guard: 悪意のある UI に、host がどれだけの仕事とメモリを使わされるか ----
lazy val guard = project
  .in(file("examples/guard"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(kit, gameNative)
  .settings(name := "guard", Compile / mainClass := Some("solfege.guard.Main"))
  // 悪意のある UI の役は、host の単体テストと同じもの
  .settings(Compile / unmanagedSources += file("solfege-host/jvm/src/test/scala/solfege/host/Rogue.scala").getAbsoluteFile)
  .settings(commonScala3)
  .settings(gameSettings)

// ---- まとめ (`sbt test` などの対象)。負例は入れない ----
lazy val root = project
  .in(file("."))
  .settings(name := "solfege", publish / skip := true)
  .aggregate(ir.js, ir.native, ir.jvm, uiAbi, ui.js, ui.jvm, host.native, hostJVM)
  .aggregate(layout.native, layout.jvm, gfx.native, gfx.jvm, text.native, text.jvm, gameNative, gameJVM, precompile)
  .aggregate(kit, stage, i1Ui, i1, i2Ui, i2, i3Ui, i3, i4Ui, i4, i5Ui, i5, i6Ui, i6Game, i6, benchGameUi, benchGame, guard)
