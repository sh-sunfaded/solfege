package solfege.stage

import solfege.game.Solfege
import solfege.host.*
import solfege.ir.NumTopic
import solfege.kit.Check.must

/** UI 1 つと、それを描く舞台。
  *
  * 検査用の UI は topic 0 を共通の約束として持つ: 語 0 = 場面の番号、語 1 = 1 なら無限ループに入る。
  */
final class Screen(val stage: Stage, val ui: Solfege):
  private val head = new Array[Long](2)

  def show(scene: Int, stop: Boolean = false): Unit =
    head(0) = scene.toLong
    head(1) = if stop then 1L else 0L
    must(ui.topics.put(Screen.scene, head), "put")

  /** 1 フレーム進めて描く。UI の計算の結果を返す (止まっていても、描くところまでは必ず行う)。 */
  def frame(dtUs: Long = 16_667L)(body: => Unit = ()): Result[SolfegeError, FrameInfo] =
    must(ui.beginFrame(dtUs), "beginFrame")
    body
    val r = ui.endFrame()
    stage.pass()(must(ui.draw(stage.width, stage.height), "draw"))
    stage.commit()
    r
  def ok(body: => Unit = ()): FrameInfo = must(frame()(body), "frame")

  /** 別のスレッドで作っている文字がそろうまで進める。 */
  def settle(): Unit =
    ok(): Unit
    var left = 10_000
    while ui.lettersPending > 0 && left > 0 do
      Thread.sleep(1)
      ok(): Unit
      left -= 1
    if ui.lettersPending > 0 then throw IllegalStateException("文字の用意が 10 秒たっても終わりません")

object Screen:
  val scene = NumTopic(0, 2)
