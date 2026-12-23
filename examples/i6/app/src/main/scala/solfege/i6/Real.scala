package solfege.i6

import scala.collection.mutable.ArrayBuffer

import solfege.game.*
import solfege.gfx.ImageData
import solfege.host.Clock
import solfege.ir.KeyCode
import solfege.kit.*
import solfege.stage.*

import Contract.*

/** 本物のウィンドウで動かす。Linux は X サーバー (CI では Xvfb) が要る。 */
object Real:
  import Check.section

  /** `i6 window`: ウィンドウを開き、OS の側から台本どおりに操作して、ゲームと UI に届くことを確かめる。 */
  def check(args: Args): Unit =
    section("本物のウィンドウ")
    val d = Drill(args)
    Window.run("灯守 (検査)", Main.Width, Main.Height, d)((w, h) => Main.open(args, w, h, Main.Seed)()).left.foreach(Main.fail("ウィンドウ", _))
    Check(d.closed, "ウィンドウの「閉じる」で、片付けて終わる")
    Check(d.troubles.isEmpty, s"UI は一度も止まらず、例外も出していない ${d.troubles.headOption.getOrElse("")}")
    Check(Window.problems == 0, s"sokol の警告とエラーが 0 件 (${Window.problems})")

  /** 台本の 1 行。act を行い、done が成り立つまでフレームを進める。 */
  private final class Step(val what: String)(act: => Unit)(done: => Boolean):
    def begin(): Unit = act
    def over(): Boolean = done

  private final class Drill(args: Args) extends Watch:
    private val W = KeyCode.char('W')
    private var log    = Option.empty[Troubles]
    private var script = Vector.empty[Step]
    private var at     = 0
    private var waited = 0
    /** いまの行が始まってから届いた入力。 */
    private val inputs = ArrayBuffer.empty[Input]
    private var frozen = true
    private var gaveUp = false

    def troubles: Vector[String] = log.fold(Vector.empty)(_.all)
    /** 台本を終わりまで進み、最後の「閉じる」で終わったか。 */
    def closed: Boolean = script.nonEmpty && at == script.length && !gaveUp

    override def validate: Boolean = true
    override def step: Option[Long] = Some(if frozen then 0L else Hand.StepUs)
    override def heard(e: Input): Unit = inputs += e
    override def drawn(g: Game): Unit =
      if script.isEmpty then
        println(s"描画: ${Probe.backend} / ${Probe.renderer}")
        log = Some(Troubles(g.ui))
        script = write(g)
        script(0).begin()
      else
        waited += 1
        if at == script.length then
          // もう「閉じる」を押した。待っても終わらなければ、こちらから終わらせる
          if waited >= Real.Patience then
            gaveUp = true
            Window.close()
        else if script(at).over() || waited >= Real.Patience then
          val late = waited >= Real.Patience
          if script(at).what.nonEmpty || late then Check(!late, s"${script(at).what} ($waited フレーム)${if late then state(g) else ""}")
          at += 1
          waited = 0
          inputs.clear()
          if at < script.length then script(at).begin() else Probe.close()

    /** 落ちたときに調べる手がかり。 */
    private def state(g: Game): String =
      s" ウィンドウ ${Window.width} × ${Window.height}、UI ${g.ui.host.surfaceWidth} × ${g.ui.host.surfaceHeight}、最小化 ${Probe.minimized}、場面 ${g.mode}、届いた入力 ${inputs.takeRight(8).mkString(" ")}"

    private def write(g: Game): Vector[Step] =
      val ui = g.ui
      def shown(m: Mode): Boolean = g.mode == m && Hand.screen(ui) == m
      def press(x: Int, y: Int): Unit =
        Probe.move(x, y)
        Probe.button(true)
      def click(x: Int, y: Int): Unit =
        press(x, y)
        Probe.button(false)
      def sized(w: Int, h: Int): Boolean = Window.width == w && Window.height == h && ui.host.surfaceWidth == w && ui.host.surfaceHeight == h
      var before = ImageData(1, 1, new Array[Byte](4))
      var n = 0
      var y = 0f
      Vector(
        Step("頼んだ大きさで開く")(())(sized(Main.Width, Main.Height)),
        Step("")(())(ui.lettersPending == 0 && waited > 1),
        // 画面のない舞台と同じだけ進めて、同じ絵になるかを見る
        Step("")({ frozen = false })(waited == Main.TitleFrames),
        Step("マウスを乗せると、ボタンの色が変わる") {
          before = Probe.look()
          Golden(args.get("golden").getOrElse("examples/i6/golden"), args.get("out").getOrElse("out/i6/window"), Probe.backend, update = false)("title", before)
          Probe.move(196, 318)
        }(Pixel.changed(before, Probe.look(), 90, 300, 40, 36) > 0),
        Step("「はじめる」を押しただけでは、まだ始まらない")(press(196, 318))(waited > 5 && inputs.exists(_.isInstanceOf[Input.Down]) && shown(Mode.Title)),
        Step("離すと、戦いが始まる")(Probe.button(false))(shown(Mode.Playing)),
        Step("W を押している間、上へ歩く") {
          y = g.sim.y
          Probe.key(W, true)
        }(g.sim.y < y - 20f),
        Step("離すと止まる")(Probe.key(W, false)) {
          n = if g.sim.y == y then n + 1 else 0
          y = g.sim.y
          n >= 10
        },
        Step("森を押すと、玉が飛ぶ")(press(600, 330))(g.sim.balls.count > 0),
        Step("ホイールを手前へ 1 目盛り回すと、-1 が届く") {
          Probe.button(false)
          Probe.wheel(-1)
        }(inputs.exists { case Input.Wheel(_, _, dx, dy, WheelUnit.Notch, _) => dx == 0f && dy == -1f; case _ => false }),
        Step("「薬」のボタンで、体力が戻る") {
          g.sim.hp = 40
          click(745, 487)
        }(g.sim.potions == 2 && Hand.texts(ui).contains("× 2")),
        Step("ウィンドウが後ろへ回ると、ひとりでに休む")(Probe.focus(false))(shown(Mode.Paused)),
        Step("前に戻っても、選ぶまでは休んだまま")(Probe.focus(true))(waited > 5 && inputs.contains(Input.AppFocus(true)) && shown(Mode.Paused)),
        Step("「続ける」で戻る")(click(480, 220))(shown(Mode.Playing)),
        // GitHub の Windows の画面は 1024 × 768 で、ウィンドウは画面より大きくできない
        Step("ウィンドウの大きさを変えると、UI の大きさも変わる")(Probe.resize(980, 660))(sized(980, 660)),
        Step("右下のボタンは、右下に付いてくる") {
          g.sim.hp = 40
          click(765, 607)
        }(g.sim.potions == 1 && Hand.texts(ui).contains("× 1")),
        Step("Esc で休む")(Probe.key(KeyCode.Escape, true))(shown(Mode.Paused)),
        Step("もう一度 Esc で戻る") {
          Probe.key(KeyCode.Escape, false)
          Probe.key(KeyCode.Escape, true)
          Probe.key(KeyCode.Escape, false)
        }(shown(Mode.Playing))
      ) ++ (
        if Probe.backend != "d3d11" then Vector.empty // Xvfb にはウィンドウマネージャがいないので、最小化できない
        else
          Vector(
            // sokol_app は、最小化している間も前の大きさを答え、フレームも呼び続ける
            Step("最小化すると休む")(Probe.minimize(true))(waited > 10 && Probe.minimized && shown(Mode.Paused)),
            Step("元に戻すと、元の大きさで続けられる")(Probe.minimize(false))(waited > 10 && !Probe.minimized && sized(980, 660) && shown(Mode.Paused))
          )
      )

  /** 何フレーム待っても起きなければ不合格とするか。OS からは、ふつう次かその次のフレームに届く。 */
  private inline val Patience = 240

  /** `i6 play`: 自動操作で遊びながら、実際の速さで動かしたときの UI の時間を測る。実物の GPU で測るためのもの。 */
  def play(args: Args): Unit =
    val seconds = args.int("seconds", 20)
    section(s"本物のウィンドウで $seconds 秒")
    val times = FrameTimes(seconds * 1000)
    val own   = Samples("  (ゲーム自身)", seconds * 1000)
    val gap   = Samples("画面を出す間隔", seconds * 1000)
    var tools = Option.empty[(Pilot, Troubles)]
    var cpu   = false
    var began = 0L
    var last  = 0L
    val watch = new Watch:
      override def drawn(g: Game): Unit =
        val now = Clock.nowNs()
        g.quitting = false // 自動操作が「終わる」を選んでも続ける
        val (pilot, _) = tools.getOrElse {
          println(s"描画: ${Probe.backend} / ${Probe.renderer}")
          cpu = Stage.isCpu(Probe.renderer)
          val made = (Pilot(g), Troubles(g.ui))
          tools = Some(made)
          began = now
          made
        }
        // 始めの 2 秒は数えない
        if now - began > 2_000_000_000L then
          times.add(g.ui, g.beginNs, g.uiNs)
          own.add(g.gameNs)
          gap.add(now - last)
        last = now
        if now - began > (seconds + 2) * 1_000_000_000L then
          times.print("自動操作で遊んでいる間のすべてのフレーム", g.ui)
          println(own.line)
          println(gap.line)
          Window.close()
        else pilot.next().foreach(g.input)
    Window.run("灯守 (計測)", 1280, 720, watch)((w, h) => Main.open(args, w, h, Main.Seed)()).left.foreach(Main.fail("ウィンドウ", _))
    val troubles = tools.fold(Vector("一度も描いていない"))(_._2.all)
    Check(troubles.isEmpty, s"UI は一度も止まらず、例外も出していない ${troubles.headOption.getOrElse("")}")
    Check(Window.problems == 0, s"sokol の警告とエラーが 0 件 (${Window.problems})")
    if cpu then println("参考: CPU で描くドライバなので、しきい値は判定しない")
    else FrameTimes.within(times.all, 0.8, "UI の合計")
