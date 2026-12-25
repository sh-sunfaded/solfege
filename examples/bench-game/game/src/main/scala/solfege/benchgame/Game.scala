package solfege.benchgame

import java.io.IOException
import java.nio.file.{Files, Paths}
import scala.collection.mutable.ArrayBuffer

import solfege.game.{Handled, Input, Solfege, TextMeasure}
import solfege.gfx.{PassFormat, SokolGfx}
import solfege.host.*
import solfege.ir.*
import solfege.layout.{LayoutEngine, YogaLayout}
import solfege.text.{NativeFontEngine, TextEngine}

import Contract.*

/** 比べるための小さな「灯守」。examples/i6 の Game から、題名・戦い・休む・終わりに要るものだけを残した。
  *
  * 1 フレームは `frame` (レンダーパスの外) → `draw` (パスの中)。入力は、届いたらいつでも `input` へ渡す。
  * 1 フレームに 1 歩だけ進める (`frame` に渡す時間は、計測では決め打ちの 1/60 秒)。GPUI の側も同じ順で同じことをする:
  *
  *  1. 前のフレームに UI が届けた求め (はじめる・続ける・題名へ・終わる・はらい火) を行う
  *  2. このフレームの入力を UI に通し、UI が使わなかったものをゲームが使う
  *  3. 遊んでいれば 1 歩進める
  *  4. 森を見る所を決め、UI に値を渡す
  */
final class Game(val ui: Solfege, val layout: LayoutEngine, canvas: Canvas, seed: Int = 1):
  import Game.*

  private var now   = Mode.Title
  private var night = seed
  var sim: Sim      = fresh()
  private val scenery = Scenery(canvas)
  /** 「終わる」が押された。ループの側で終わらせる。 */
  var quitting = false

  // ---- 操作 ----
  private val command = Command()
  private val held    = new Array[Boolean](512) // 押しているキー
  private var pulling = false                   // 灯の玉を投げ続けている
  private var mouseX  = 0f
  private var mouseY  = 0f

  private var elapsedUs = 0L // 始まってからの時間
  private var clockUs  = 0L  // 進行にまだ使っていない時間
  private var shake    = 0
  private var noticed  = Vector.empty[(Message, Int)] // お知らせと、残りの歩数
  private var noticeId = 0
  private var tick     = 0

  // UI の求めは、届いたその場では溜めておき、次のフレームの始めに行う
  private val asks = ArrayBuffer.empty[() => Unit]
  private def on[A](e: AppEvent[A])(f: A => Unit): Unit = ui.host.on(e)(a => asks += (() => f(a)))
  on(start)(_ => begin())
  on(resume)(_ => if now == Mode.Paused then now = Mode.Playing)
  on(toTitle)(_ => leave())
  on(quit)(_ => quitting = true)
  on(flare)(_ => command.flare = true)

  def mode: Mode = now
  /** 画面の左上に当たる、森の座標。 */
  def viewX: Float = scenery.left
  def viewY: Float = scenery.top
  /** マウスの場所 (論理ピクセル)。 */
  def pointerX: Float = mouseX
  def pointerY: Float = mouseY

  private def fresh(): Sim =
    val s = Sim(night)
    s.news = tell
    s

  private def begin(): Unit =
    sim = fresh()
    night += 1
    noticed = Vector.empty
    release()
    now = Mode.Playing
  private def leave(): Unit =
    sim = fresh()
    noticed = Vector.empty
    now = Mode.Title
    // 夜が 1 つ終わるたびに UI を作り直し、UI の側に溜まったものを捨てる (SPEC §15.3)
    ui.recycleUi(): Unit
  /** 押しているものをすべて離したことにする。 */
  private def release(): Unit =
    java.util.Arrays.fill(held, false)
    pulling = false

  // ---- 入力 ----
  /** OS から届いた入力。UI が使わなかったものだけを、次のフレームでゲームが使う。 */
  def input(e: Input): Unit = ui.injectEvent(e) match
    case Right(false) => react(Handled(e, consumed = false)) // 溜める場所がなかった
    case _            => ()

  private def react(h: Handled): Unit = h.input match
    // 離したことと位置は、UI が使ったかによらず覚える
    case Input.KeyUp(k, _)     => set(k, false)
    case Input.Up(_, _, PointerInfo.ButtonLeft, _) => pulling = false
    case Input.Move(x, y, _)   => aim(x, y)
    case Input.AppFocus(false) =>
      release()
      if now == Mode.Playing then now = Mode.Paused
    case Input.Down(x, y, b, _) if !h.consumed && now == Mode.Playing =>
      aim(x, y)
      if b == PointerInfo.ButtonLeft then pulling = true
    case Input.KeyDown(k, repeat, mods) if !h.consumed && now == Mode.Playing && mods.value <= Mods.Shift.value =>
      set(k, true)
      if !repeat then
        if k == KeyCode.Space then command.flare = true
        else if k == KeyCode.Escape then
          release()
          now = Mode.Paused
    case _ => ()

  private def set(k: KeyCode, down: Boolean): Unit = if k.code >= 0 && k.code < held.length then held(k.code) = down
  private def aim(x: Float, y: Float): Unit =
    mouseX = x
    mouseY = y

  // ---- 1 フレーム ----
  // 直近のフレームの CPU 時間 (描画命令は含まない)
  /** `beginFrame` の時間。 */
  var beginNs = 0L
  /** UI の時間。`beginFrame` と、状態を渡してから `endFrame` が終わるまで。 */
  var uiNs = 0L
  /** 森の進行と絵の用意。 */
  var gameNs = 0L

  /** 求め → 入力 → 進行 → UI。レンダーパスの外で呼ぶ。UI が止まっても、ゲームは進む。 */
  def frame(dtUs: Long): Result[SolfegeError, FrameInfo] =
    val t0 = Clock.nowNs()
    asks.foreach(_())
    asks.clear()
    val t1 = Clock.nowNs()
    ui.beginFrame(dtUs).flatMap { _ =>
      val t2 = Clock.nowNs()
      ui.takeConsumed().foreach(react)
      // 長く止まっていた後は、その分を一気に取り戻さない
      val step = math.min(dtUs, 100_000L)
      elapsedUs += step
      tick = (elapsedUs / StepUs).toInt
      if now == Mode.Playing then play(step)
      val w = ui.host.surfaceWidth.toFloat
      val h = ui.host.surfaceHeight.toFloat
      val jolt = if shake > 0 then shake * 0.5f else 0f
      // 題名の画面では、字の右にかがり火が見えるようにする
      if now == Mode.Title then scenery.look(Sim.FireX - w * 0.2f, Sim.FireY - h * 0.04f, w, h)
      else scenery.look(sim.x + (if tick % 4 < 2 then jolt else -jolt), sim.y + (if tick % 6 < 3 then jolt else -jolt), w, h)
      val t3 = Clock.nowNs()
      publish(w, h)
      val done = ui.endFrame()
      val t4 = Clock.nowNs()
      scenery.paint(sim, w, h, tick)
      canvas.upload(): Unit
      beginNs = t2 - t1
      uiNs = beginNs + (t4 - t3)
      gameNs = Clock.nowNs() - t0 - uiNs
      done
    }

  private def play(dtUs: Long): Unit =
    clockUs += dtUs
    while clockUs >= StepUs && now == Mode.Playing do
      clockUs -= StepUs
      command.walkX = (if held(KeyCode.char('D').code) then 1 else 0) - (if held(KeyCode.char('A').code) then 1 else 0)
      command.walkY = (if held(KeyCode.char('S').code) then 1 else 0) - (if held(KeyCode.char('W').code) then 1 else 0)
      command.aimX = mouseX + scenery.left
      command.aimY = mouseY + scenery.top
      command.shoot = pulling
      val before = sim.hp
      sim.step(command, Crowd)
      command.flare = false
      shake = if sim.hp < before then 14 else math.max(0, shake - 1)
      noticed = if noticed.exists(_._2 <= 1) then noticed.collect { case (n, t) if t > 1 => (n, t - 1) } else noticed.map((n, t) => (n, t - 1))
      if sim.over || sim.dawn then
        release()
        now = if sim.over then Mode.Over else Mode.Dawn

  private def tell(n: News): Unit =
    val line = n match
      case News.Slain(k, score) => s"${Names(k)}をはらった　+$score"
      case News.FireHurt(rest)  => s"かがり火が弱まった　(残り $rest%)"
      case News.FlareReady      => "はらい火の用意ができた"
    noticeId += 1
    noticed = (noticed :+ (Message(noticeId, Utf8Text.of(line)), NoticeSteps)).takeRight(NoticeMax)

  // ---- UI に渡す値 ----
  private val modeOut   = new Array[Long](1)
  private val statusOut = new Array[Long](Status.Size)
  private val tagsOut   = new Array[Long](Tags * 4)
  private val hitsOut   = new Array[Long](Hits * 4)

  private def publish(w: Float, h: Float): Unit =
    modeOut(0) = now.ordinal.toLong
    put(Contract.mode, modeOut)
    if now != Mode.Title then
      statusOut(Status.Hp) = sim.hp.toLong
      statusOut(Status.MaxHp) = Sim.MaxHp.toLong
      statusOut(Status.Fire) = sim.fire.toLong
      statusOut(Status.Score) = sim.score.toLong
      statusOut(Status.Left) = ((sim.left + 59) / 60).toLong
      statusOut(Status.Flare) = (sim.charge * 100 / Sim.FlareSteps).toLong
      statusOut(Status.Slain) = sim.slain.toLong
      put(status, statusOut)
      var i = 0
      while i < sim.foes.size do
        val k = sim.foes.kind(i)
        tag(i, k, sim.foes.x(i), sim.foes.y(i) - (if k == 0 then 0f else Sim.Radius(k)) - 30f, if k == 0 then 0 else sim.foes.hp(i) * 100 / Sim.Health(k), w, h)
        i += 1
      put(tags, tagsOut)
      i = 0
      while i < Hits do
        val on = sim.hits.kind(i) != 0
        hitsOut(i * 4) = if on then sim.hits.hp(i).toLong else 0L
        if on then
          hitsOut(i * 4 + 1) = (sim.hits.x(i) - scenery.left).toLong
          hitsOut(i * 4 + 2) = (sim.hits.y(i) - scenery.top).toLong
          hitsOut(i * 4 + 3) = math.min(100, sim.hits.age(i) * 5).toLong
        i += 1
      put(hits, hitsOut)
      ui.topics.put(notices, noticed.map(_._1)): Unit

  /** 名札の枠 i。画面の外のものは出さない。 */
  private def tag(i: Int, name: Int, x: Float, y: Float, hp: Int, w: Float, h: Float): Unit =
    val sx = x - scenery.left
    val sy = y - scenery.top
    val shown = name != 0 && sx > -40f && sx < w + 40f && sy > -20f && sy < h
    tagsOut(i * 4) = if shown then name.toLong else 0L
    if shown then
      tagsOut(i * 4 + 1) = sx.toLong
      tagsOut(i * 4 + 2) = sy.toLong
      tagsOut(i * 4 + 3) = hp.toLong

  private def put(t: NumTopic, words: Array[Long]): Unit = ui.topics.put(t, words): Unit

  /** ゲームの絵の上に UI を重ねる。レンダーパスの中で呼ぶ。width と height は描く先の画素数。 */
  def draw(width: Int, height: Int): Result[SolfegeError, Unit] =
    canvas.draw(ui.host.surfaceWidth.toFloat, ui.host.surfaceHeight.toFloat, 1f, width, height)
    ui.draw(width, height)

  /** いまの状態の指紋 (FNV-1a 64)。GPUI の側も同じものを同じ順で混ぜる (README の「状態の指紋」)。 */
  def fingerprint: Long =
    var f = 0xcbf29ce484222325L
    def mix(v: Int): Unit =
      f = (f ^ (v.toLong & 0xffffffffL)) * 0x100000001b3L
    def bits(v: Float): Unit = mix(java.lang.Float.floatToRawIntBits(v))
    def slots(s: Slots): Unit =
      var i = 0
      while i < s.size do
        mix(s.kind(i))
        if s.kind(i) != 0 then
          bits(s.x(i)); bits(s.y(i)); bits(s.dx(i)); bits(s.dy(i)); mix(s.hp(i)); mix(s.age(i))
        i += 1
    mix(now.ordinal); mix(tick); mix(sim.steps); mix(sim.hp); mix(sim.fire); mix(sim.score); mix(sim.slain); mix(sim.left)
    mix(sim.charge); mix(sim.burst); mix(sim.safe)
    bits(sim.x); bits(sim.y); bits(sim.faceX); bits(sim.faceY)
    bits(scenery.left); bits(scenery.top); bits(mouseX); bits(mouseY); mix(if pulling then 1 else 0); mix(shake)
    slots(sim.foes); slots(sim.balls); slots(sim.sparks); slots(sim.hits)
    noticed.foreach((m, t) => { mix(m.id); mix(t) })
    f

  def close(): Unit =
    ui.shutdown(): Unit
    canvas.close()

object Game:
  /** 影の多さ (examples/i6 の設定の「多い」)。 */
  inline val Crowd = 3
  /** 使うフォント。名前は UI の `Ui.font(…)` と同じ。 */
  val fonts = Vector("body" -> "mplus1p-regular/MPLUS1p-Regular.ttf", "bold" -> "mplus1p-bold/MPLUS1p-Bold.ttf", "noto" -> "notosansjp/NotoSansJP-wght.ttf")
  def config(width: Int, height: Int): HostConfig = HostConfig(surfaceWidth = width, surfaceHeight = height, fonts = fonts.map(_._1))

  /** 実行ファイルに入れた UI でゲームを始める。`sg_setup` の後に呼ぶ。assets はフォントのフォルダ。
    *
    * `Launcher.startEmbedded` と同じ組み立てを、公開されている部品で行う。違いは、レイアウトの結果を検査のために手元に持つことだけ。
    */
  def open(width: Int, height: Int, assets: String, seed: Int): Either[String, Game] =
    val cfg = config(width, height)
    val made: Result[SolfegeError, (Solfege, LayoutEngine)] =
      for
        engine <- WasmEngine.create(EngineConfig.of(cfg))
        module <- WasmModule.embedded(engine).left.map(closing(engine.close()))
        close = () =>
          module.close()
          engine.close()
        fonts <- NativeFontEngine.create().left.map(e => closing(close())(SolfegeError.InitFailed(e)))
        text = TextEngine(fonts)
        layout <- YogaLayout.create(TextMeasure(text)).left.map(e => closing { text.close(); close() }(SolfegeError.LayoutFailed(e)))
        gfx <- SokolGfx.create(cfg.atlases.length, PassFormat()).left.map(e => closing { layout.close(); text.close(); close() }(SolfegeError.GfxFailed(e)))
        ui = Solfege(SolfegeHost(module, cfg, () => Clock.nowNs()), layout, text, gfx, () => Clock.nowNs(), close)
        _ <- ui.init().left.map { e =>
          ui.shutdown(): Unit
          e
        }
      yield (ui, layout)
    made.left.map(_.message).flatMap((ui, layout) => assemble(ui, layout, assets, seed))

  private def closing(f: => Unit)(e: SolfegeError): SolfegeError =
    f
    e

  /** 起動した UI にフォントを渡し、ゲームを組み立てる。 */
  private def assemble(ui: Solfege, layout: LayoutEngine, assets: String, seed: Int): Either[String, Game] =
    val ready = for
      _ <- fonts.foldLeft[Either[String, Unit]](Right(())) { case (done, (name, file)) =>
        done.flatMap(_ => read(s"$assets/$file")).flatMap(data => ui.setFont(name, data).left.map(_.message))
      }
      canvas <- Canvas.create()
    yield Game(ui, layout, canvas, seed)
    if ready.isLeft then ui.shutdown(): Unit
    ready

  private def read(path: String): Either[String, Array[Byte]] =
    try Right(Files.readAllBytes(Paths.get(path)))
    catch case e: IOException => Left(e.toString)

  inline val StepUs = 16_667L
  private inline val NoticeSteps = 240
  private inline val NoticeMax   = 5
