package solfege.benchgame

import java.io.{BufferedWriter, FileWriter}
import java.nio.file.{Files, Paths}

import solfege.game.Input
import solfege.host.Clock

import Contract.*

/** 比べるための小さな「灯守」を、本物のウィンドウで動かして記録する。
  *
  * {{{
  * bench-game record --frames 60000 --script out.txt [--out dir]   自動で遊び、入力を台本に書く
  *   --pilot dawn を付けると、休まず朝まで戦う (夜明けの画面を出す台本)
  * bench-game run    --frames 5000  --script s.txt --out dir       台本どおりに遊び、毎フレームの時間・状態の指紋・目印の矩形を書く
  * bench-game start                                                 最初のフレームを出したら終わる (起動の時間を外から測る)
  * }}}
  * 共通の指定は `--assets` (フォントのフォルダ、既定 deps/vendor) と `--width` `--height` (既定 1280 × 720)。
  * 書くもの (`--out` の下。GPUI の側も同じ書式):
  *  - `frames.csv`: 1 フレーム 1 行の時間 (ナノ秒) と、60 フレームごとのメモリ
  *  - `trace.txt`: 1 フレーム 1 行の `フレーム 場面 指紋`
  *  - `landmarks.txt`: 場面が変わって 5 フレーム後と、500 フレームごとの `フレーム 名前 x y 幅 高さ`
  *  - `info.txt`: 描画の仕組みと GPU の名前、ノードの数など
  */
object Main:
  def main(raw: Array[String]): Unit =
    val args = Args(raw)
    val width  = args.int("width", 1280)
    val height = args.int("height", 720)
    val assets = args.get("assets").getOrElse("deps/vendor")
    val runner = args.positional.headOption match
      case Some("record") => Runner(args, record = true)
      case Some("run")    => Runner(args, record = false)
      case Some("start")  => Runner(args, record = false, startOnly = true)
      case other =>
        System.err.println(s"使い方: bench-game record|run|start [--frames N] [--script 台本] [--out 出力先] [--pilot dawn] (${other.getOrElse("指定なし")})")
        sys.exit(2)
    Window.run("灯守 (比べる)", width, height, runner)((w, h) => Game.open(w, h, assets, 1)).left.foreach { e =>
      System.err.println(s"始められません: $e")
      sys.exit(1)
    }
    runner.finish()

/** `--name value` と `--flag`、それ以外は順に並ぶ引数。 */
final class Args(raw: Array[String]):
  private val (named, rest) =
    var m = Map.empty[String, String]
    var r = Vector.empty[String]
    var i = 0
    while i < raw.length do
      val a = raw(i)
      if a.startsWith("--") then
        if i + 1 < raw.length && !raw(i + 1).startsWith("--") then
          m += a.drop(2) -> raw(i + 1)
          i += 1
        else m += a.drop(2) -> ""
      else r :+= a
      i += 1
    (m, r)
  def positional: Vector[String] = rest
  def get(k: String): Option[String] = named.get(k)
  def int(k: String, default: Int): Int = named.get(k).flatMap(_.toIntOption).getOrElse(default)

/** 台本どおりに (または自動で) 遊ばせて、毎フレームを書き留める。 */
final class Runner(args: Args, record: Boolean, startOnly: Boolean = false) extends Watch:
  private val frames  = args.int("frames", 5000)
  private val out     = args.get("out").getOrElse("out/bench-game/solfege")
  private val script  = args.get("script")
  private val plan    = if record || startOnly then Map.empty[Int, Vector[Script.Event]] else Script.byFrame(Script.read(script.getOrElse(sys.error("--script が要ります"))))
  private val tape    = Recorder()
  private var pilot   = Option.empty[Pilot]
  /** 数え始めてからのフレーム。0 の間は、フォントの用意を待っている (ゲームの時間は止めておく)。 */
  private var f       = 0
  private var waited  = 0
  private var last    = 0L
  private var patches = 0L
  private var lastMode = Mode.Title
  private var lookAt   = 5
  private var troubles = Vector.empty[String]
  private var csv: BufferedWriter = null
  private var trace: BufferedWriter = null
  private var marks: BufferedWriter = null
  private var firstNs = 0L
  private var closing = false
  /** このフレームの始め (台本の入力を渡す直前)。 */
  private var began = 0L

  private def ready(g: Game): Boolean = f > 0 || (waited > 1 && g.ui.lettersPending == 0)
  override def step: Option[Long] = Some(if f == 0 then 0L else Game.StepUs)
  // 台本と自動操作の入力だけで遊ぶ (OS のフォーカスの移動で休む、などが混ざると、同じ台本で同じことが起きなくなる)
  override def ignoresOsInput: Boolean = true

  override def before(g: Game): Unit =
    // 起動の時間: 最初のフレームを画面に出した後の、次のフレームの始め (GPUI の側も同じ所で測る)
    if waited >= 1 && firstNs == 0L then
      firstNs = Clock.nowNs()
      println(s"FIRST_FRAME_MONO_NS=$firstNs")
    if startOnly then
      if f == 1 && !closing then
        // 文字がそろって、数え始めたフレームを出し終えた
        println(s"READY_MONO_NS=${Clock.nowNs()}")
        info(g)
        closing = true
        Window.close()
      else if f == 0 && ready(g) then f = 1
      return
    if f == 0 && ready(g) then
      f = 1
      open(g)
    else if f > 0 then f += 1
    began = Clock.nowNs()
    if f > 0 && !startOnly then
      val es =
        if record then
          val made = pilot.getOrElse { val p = Pilot(g, toDawn = args.get("pilot").contains("dawn")); pilot = Some(p); p }.next()
          // 記録する台本と同じ (丸めた) 入力で遊ぶ。後で台本どおりに遊んでも、同じことが起きる
          made.flatMap(i => Script.event(f, i)).map { e => tape.events += e; Script.input(e) }
        else plan.getOrElse(f, Vector.empty).map(Script.input)
      es.foreach(g.input)

  private def open(g: Game): Unit =
    Files.createDirectories(Paths.get(out))
    csv = BufferedWriter(FileWriter(s"$out/frames.csv"))
    csv.write("frame,mode,ui_ns,begin_ns,wasm_ns,apply_ns,layout_ns,scene_ns,upload_ns,draw_ns,game_ns,interval_ns,latency_ns,patches,nodes,shapes,rss_kib,anon_kib\n")
    trace = BufferedWriter(FileWriter(s"$out/trace.txt"))
    marks = BufferedWriter(FileWriter(s"$out/landmarks.txt"))
    g.ui.host.onUiFault = (e, _) => troubles :+= e.message
    g.ui.host.onReport = r => troubles :+= r.toString
    patches = g.ui.host.totalPatches

  override def drawn(g: Game): Unit =
    val now = Clock.nowNs()
    g.quitting = false // 台本や自動操作が「終わる」を押しても続ける (押さない台本にしてある)
    waited += 1
    if !startOnly && f > 0 then
      val ui = g.ui
      val h  = ui.host
      val total = h.totalPatches
      val (rss, anon) = if f % 60 == 0 || f == 1 then Look.memory() else (-1L, -1L)
      csv.write(s"$f,${g.mode.ordinal},${g.uiNs},${g.beginNs},${h.wasmNs},${h.applyNs},${ui.layoutNs},${ui.sceneNs},${ui.uploadNs},${ui.drawNs},${g.gameNs}," +
        s"${if f == 1 then 0L else now - last},${now - began},${total - patches},${h.tree.nodeCount},${ui.scene.count},${if rss >= 0 then rss.toString else ""},${if anon >= 0 then anon.toString else ""}\n")
      patches = total
      trace.write(s"$f ${g.mode.ordinal} ${java.lang.Long.toHexString(g.fingerprint)}\n")
      if g.mode != lastMode then
        lastMode = g.mode
        lookAt = f + 5
      if f == lookAt || f % 500 == 0 then
        Look.landmarks(g).foreach((n, x, y, w, hh) => marks.write(f"$f $n $x%.1f $y%.1f $w%.1f $hh%.1f\n"))
      if f == 1 then info(g)
      if f >= frames then Window.close()
    last = now

  private def info(g: Game): Unit =
    val text = Vector(
      s"impl=solfege",
      s"backend=${Window.backend}",
      s"renderer=${Window.renderer}",
      s"window=${Window.width}x${Window.height}",
      s"surface=${g.ui.host.surfaceWidth}x${g.ui.host.surfaceHeight}",
      s"nodes_at_start=${g.ui.host.tree.nodeCount}"
    ).mkString("", "\n", "\n")
    if !startOnly then Files.write(Paths.get(s"$out/info.txt"), text.getBytes("UTF-8")): Unit
    else print(text)

  def finish(): Unit =
    Seq(csv, trace, marks).filter(_ != null).foreach(_.close())
    if record then
      val path = script.getOrElse(s"$out/script.txt")
      Script.write(path, s"bench-game の台本。${tape.events.size} 行、$f フレーム。bench-game record --frames $frames${args.get("pilot").fold("")(p => s" --pilot $p")} で作った", tape.events)
      println(s"台本を書いた: $path ($f フレーム)")
    if !startOnly then
      println(s"フレーム: $f、UI の問題: ${troubles.size}${troubles.headOption.fold("")(t => s" (最初: $t)")}、sokol の警告とエラー: ${Window.problems}")
      if troubles.nonEmpty || Window.problems != 0 || f < frames then sys.exit(1)
