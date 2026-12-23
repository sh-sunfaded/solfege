package solfege.i6

import solfege.game.*
import solfege.gfx.ImageData
import solfege.host.*
import solfege.ir.*
import solfege.kit.*
import solfege.kit.Check.must
import solfege.stage.*

import Contract.*

/** 止まるはずのない UI が止まった理由と、UI のコードの例外を集める。 */
final class Troubles(ui: Solfege):
  var all = Vector.empty[String]
  ui.host.onUiFault = (e, _) => all :+= e.message
  ui.host.onReport = r => all :+= r.toString

/** 画面のない舞台でゲームを動かす人。 */
final class Hand(val stage: Stage, val game: Game):
  val ui: Solfege = game.ui
  private val log = Troubles(ui)
  def troubles: Vector[String] = log.all

  /** 直近のフレームで UI に起きたこと。 */
  var last: Result[SolfegeError, FrameInfo] = Right(FrameInfo(false, false, 0, false, 0, false))

  /** 1 フレーム終わるたびに呼ぶ。 */
  var after: () => Unit = () => ()
  /** 何フレームに 1 度描くか。 */
  var drawEvery = 1
  private var count = 0
  /** 直近のフレームを描いたか。 */
  def drew: Boolean = count % drawEvery == 0

  /** 入力を渡して 1 フレーム進め、描く。どのフレームでも、UI が見せている場面はゲームの場面と同じであること。 */
  def frame(es: Input*)(dtUs: Long = Hand.StepUs): Unit =
    es.foreach(game.input)
    last = game.frame(dtUs)
    count += 1
    if drew then stage.pass(Scenery.Night)(must(game.draw(stage.width, stage.height), "draw"))
    stage.commit()
    after()
    if ui.host.attached then Check.quiet(Hand.screen(ui) == game.mode, s"ゲームは ${game.mode} なのに、UI は ${Hand.screen(ui)} を見せている")
  def apply(es: Input*): Unit = frame(es*)()
  def run(frames: Int): Unit = (1 to frames).foreach(_ => apply())

  /** ゲームの時間を止めたまま、別のスレッドで作っている文字がそろうまで待つ。 */
  def settle(): Unit =
    frame()(0L)
    var left = 10_000
    while ui.lettersPending > 0 && left > 0 do
      Thread.sleep(1)
      frame()(0L)
      left -= 1
    if ui.lettersPending > 0 then throw IllegalStateException("文字の用意が 10 秒たっても終わりません")

  def look(): ImageData =
    settle()
    stage.read()

  def click(x: Int, y: Int): Unit =
    apply(Input.Move(x.toFloat, y.toFloat), Input.Down(x.toFloat, y.toFloat))
    apply(Input.Up(x.toFloat, y.toFloat))
    apply()
  def press(k: KeyCode): Unit =
    apply(Input.KeyDown(k), Input.KeyUp(k))
    apply()
  /** 題名の画面から、キーボードだけで始める。 */
  def begin(): Unit =
    press(KeyCode.Tab)
    press(KeyCode.Enter)
  def shows(text: String): Boolean = Hand.texts(ui).contains(text)

object Hand:
  /** 1/60 秒。 */
  inline val StepUs = 16_667L

  /** UI が見せている文字。隠しているものは除く。 */
  def texts(ui: Solfege): Vector[String] =
    val out = Vector.newBuilder[String]
    def walk(n: TreeNode): Unit =
      if n.isLayerRoot || n.get(Props.Display) != Display.None then
        if !n.text.isEmpty then out += n.text.toString
        var i = 0
        while i < n.childCount do
          walk(n.child(i))
          i += 1
    Seq(Layer.Base, Layer.Popup).foreach(l => walk(ui.host.tree.root(l)))
    out.result()

  /** UI が見せている場面。 */
  def screen(ui: Solfege): Mode =
    val all = texts(ui)
    if all.contains("影の森で、かがり火を朝まで守る") then Mode.Title
    else if all.contains("灯が消えた") then Mode.Over
    else if all.contains("夜が明けた") then Mode.Dawn
    else if all.contains("ひと休み") || all.contains("設定") then Mode.Paused
    else if ui.host.tree.root(Layer.Popup).childCount > 0 then Mode.Talking
    else Mode.Playing
