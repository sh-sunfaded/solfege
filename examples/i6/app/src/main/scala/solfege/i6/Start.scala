package solfege.i6

import java.nio.file.{Files, Paths}
import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import solfege.game.Launcher
import solfege.gfx.SokolGfx
import solfege.host.*
import solfege.kit.*
import solfege.kit.Check.must

/** 起動にかかる時間の内訳。`--broken` は、実行ファイルの中の .cwasm が化けているときに .wasm のコンパイルで動き続けること。 */
object Start:
  def run(args: Args): Unit =
    val broken = args.flag("broken")
    val times  = args.int("times", if broken then 3 else 10)
    val stage  = Main.stage(args, 1280, 720, validate = false)
    val cfg    = Main.config(args, 1280, 720)
    Check.section(if broken then "起動: .cwasm が化けているとき" else "起動の内訳")
    val laps = mutable.LinkedHashMap.empty[String, Vector[Long]]
    def lap[A](name: String)(f: => A): A =
      val t0 = Clock.nowNs()
      val a  = f
      laps(name) = laps.getOrElse(name, Vector.empty) :+ (Clock.nowNs() - t0)
      a

    var by: LoadPath = LoadPath.Compiled
    val before = Clock.memoryKiB()
    var loaded = 0L
    for i <- 1 to times do
      val engine = lap("wasmtime の用意")(must(WasmEngine.create(EngineConfig.of(cfg)), "engine"))
      val module = lap(Load)(must(WasmModule.embedded(engine), "module"))
      by = module.loadedBy
      if i == 1 then loaded = Clock.memoryKiB()
      module.close()
      engine.close()
      lap("描画の用意 (シェーダを含む)")(SokolGfx.create()).fold(Main.fail("描画の用意", _), _.close())
      val t0   = Clock.nowNs()
      val ui   = lap("Launcher.startEmbedded (上の 3 つを含む)")(must(Launcher.startEmbedded(cfg), "start"))
      val game = lap("フォントとゲームの絵")(Game.assemble(ui, Main.assets(args), Main.Seed).fold(Main.fail("組み立て", _), identity))
      val h    = Hand(stage, game)
      lap("最初のフレーム")(h.frame()(0L))
      lap("文字がそろうまで")(h.settle())
      laps("合計") = laps.getOrElse("合計", Vector.empty) :+ (Clock.nowNs() - t0)
      if broken && i == times then
        h.begin()
        val pilot = Pilot(game)
        for _ <- 1 to 600 do h(pilot.next()*)
        Check(h.troubles.isEmpty, "そのまま遊べる")
      game.close()
    laps.foreach { (name, xs) =>
      val s = Samples(s"  $name", xs.length)
      xs.foreach(s.add)
      println(f"${"  " + name}%-42s 1 回目 ${xs(0) / 1e6}%7.2f  p50 ${s.pct(50) / 1e6}%7.2f  最大 ${s.max / 1e6}%7.2f ms")
    }
    println(f"  UI を読み込むと増えるメモリ ${(loaded - before) / 1024.0}%.1f MiB${peak.fold("")(p => f"、ここまでの最大の常駐量 ${p / 1024.0}%.1f MiB")}")
    println(s"  読み込み方: $by")

    if broken then Check(by == LoadPath.Fallback("SHA-256 が一致しません"), ".cwasm が 1 バイトでも違えば、.wasm をその場でコンパイルする")
    else
      Check(by == LoadPath.Precompiled, "実行ファイルの .cwasm が照合を通る")
      // 照合の速さは CPU による。中身によらないので、同じ大きさの配列で測る
      val data = new Array[Byte](8_700_000)
      def digest(portable: Boolean): Samples =
        val s = Samples(if portable then "  8.7 MB の照合 (SHA 命令なし)" else "  8.7 MB の照合", 7)
        for _ <- 1 to 7 do
          val t0 = Clock.nowNs()
          Sha256.hex(data, portable): Unit
          s.add(Clock.nowNs() - t0)
        println(s.line)
        s
      val sha   = digest(portable = false).pct(50)
      val plain = digest(portable = true).pct(50)
      val fast  = sha < plain * 0.7
      val limit = if fast then 20 else 60
      val load  = laps(Load).sorted.apply(times / 2) // 回数が偶数だと真ん中は 2 つある。遅いほうで判定する (上の表の p50 は速いほう)
      Check.perf(load <= limit * 1_000_000L, f"UI の読み込み p50 ≤$limit ms (SHA 命令${if fast then "あり" else "なし"}の CPU、${load / 1e6}%.1f ms)")
    stage.close()

  private inline val Load = "UI の読み込み (照合を含む)"

  /** 常駐メモリの最大 (KiB)。Linux だけ。 */
  private def peak: Option[Long] =
    val p = Paths.get("/proc/self/status")
    if !Files.exists(p) then None
    else Files.readAllLines(p).asScala.collectFirst { case s"VmHWM:$n kB" => n.trim }.flatMap(_.toLongOption)
