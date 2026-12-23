package solfege.game

import scala.collection.mutable

import munit.Assertions.*

import solfege.gfx.*
import solfege.host.*
import solfege.ir.*
import solfege.layout.AbsoluteLayout
import solfege.ui.Element

/** 呼び出しを記録するだけの偽の GPU。 */
final class FakeGfx extends Gfx:
  val calls = mutable.ArrayBuffer.empty[String]
  var refuse: Option[String] = None
  private def did(what: String): Either[String, Unit] =
    calls += what
    refuse.toLeft(())
  def loadAtlas(atlas: Int, image: ImageData): Either[String, Unit] = did(s"load $atlas")
  def unloadAtlas(atlas: Int): Unit = did(s"unload $atlas"): Unit
  def upload(scene: Scene): Either[String, Unit] = did("upload")
  def draw(scene: Scene, width: Int, height: Int): Either[String, Int] = did("draw").map(_ => scene.batchCount)
  def close(): Unit = did("close"): Unit

/** 描かれた四角 1 つ。 */
final case class Quad(x: Float, y: Float, w: Float, h: Float, fill: Int, border: Int, radius: Float, line: Float, opacity: Float) derives CanEqual

/** wasm も GPU も使わずに、UI の組み立てから Scene までを通す。 */
final class Rig(module: UiModule, val cfg: HostConfig = HostConfig(surfaceWidth = 320, surfaceHeight = 240)):
  var now = 1_000_000_000L
  val gpu = FakeGfx()
  val layout = AbsoluteLayout()
  val ui = Solfege(SolfegeHost(module, cfg, () => now), layout, gpu, () => now)
  assertEquals(ui.init(), Right(()))

  def frame(dtMs: Long = 16)(body: => Unit = ()): Result[SolfegeError, FrameInfo] =
    now += dtMs * 1_000_000L
    assertEquals(ui.beginFrame(dtMs * 1000L), Right(()))
    body
    val r = ui.endFrame()
    assertEquals(ui.draw(), Right(()))
    r

  def quads: Vector[Quad] = (0 until ui.scene.count).map { i =>
    val (x, y, w, h) = ui.scene.rectAt(i)
    Quad(x, y, w, h, ui.scene.fillAt(i), ui.scene.borderAt(i), ui.scene.paramAt(i, 0), ui.scene.paramAt(i, 1), ui.scene.paramAt(i, 2))
  }.toVector

object Rig:
  def of(v: => Element): Rig = Rig(DirectModule.of(v))
