package solfege.game

import scala.collection.mutable
import scala.ref.WeakReference

import munit.Assertions.*

import solfege.gfx.*
import solfege.host.*
import solfege.ir.*
import solfege.layout.{AbsoluteLayout, LayoutEngine, LayoutError, Rects}
import solfege.text.{FakeEngine, TextEngine}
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
  /** 何か変わったときだけ記録する。 */
  def uploadGlyphs(pages: GlyphPages): Either[String, Unit] =
    if !pages.dirty then Right(())
    else
      pages.clean()
      did("glyphs")
  def upload(scene: Scene): Either[String, Unit] = did("upload")
  def draw(scene: Scene, width: Int, height: Int): Either[String, Int] = did("draw").map(_ => scene.batchCount)
  def close(): Unit = did("close"): Unit

/** 描かれた四角 1 つ。 */
final case class Quad(x: Float, y: Float, w: Float, h: Float, fill: Int, border: Int, radius: Float, line: Float, opacity: Float) derives CanEqual

/** 言われたときだけ、手間が上限を超えたことにするレイアウト。 */
final class Weary(inner: AbsoluteLayout) extends LayoutEngine:
  var tired = false
  def run(tree: RetainedTree, width: Float, height: Float): Either[LayoutError, Boolean] =
    if tired then Left(LayoutError.TooMuchWork(tree.limits.maxLayoutWork)) else inner.run(tree, width, height)
  def runs: Long = inner.runs
  def rects: Rects = inner.rects
  def invalidate(): Unit = inner.invalidate()
  def close(): Unit = inner.close()

/** wasm も GPU も使わずに、UI の組み立てから Scene までを通す。 */
final class Rig(module: UiModule, val cfg: HostConfig = HostConfig(surfaceWidth = 320, surfaceHeight = 240)):
  var now = 1_000_000_000L
  val gpu = FakeGfx()
  val fonts = FakeEngine()
  val text = TextEngine(fonts)
  val layout = Weary(AbsoluteLayout(TextMeasure(text)))
  val ui = Solfege(SolfegeHost(module, cfg, () => now), layout, text, gpu, () => now)
  assertEquals(ui.init(), Right(()))

  def frame(dtMs: Long = 16)(body: => Unit = ()): Result[SolfegeError, FrameInfo] =
    now += dtMs * 1_000_000L
    assertEquals(ui.beginFrame(dtMs * 1000L), Right(()))
    body
    val r = ui.endFrame()
    assertEquals(ui.draw(), Right(()))
    r

  /** 入力を渡し、UI が使ったかを返す。`frame` の中で使う。 */
  def send(e: Input): Boolean = ui.handleInput(e).fold(e => fail(e.message), identity)
  /** 入力をまとめて渡して 1 フレーム進める。戻り値は、それぞれを UI が使ったか。 */
  def play(es: Input*): List[Boolean] =
    var used = List.empty[Boolean]
    val r = frame() { used = es.map(send).toList }
    assert(r.isRight, r.toString)
    used

  /** 種類 kind の図形の番号。 */
  private def shapes(kind: Int): Vector[Int] =
    val t = ui.scene.batches
    (0 until ui.scene.batchCount).map(_ * Scene.BatchWords).filter(t(_) == kind).flatMap(b => t(b + 2) until t(b + 2) + t(b + 3)).toVector

  /** 文字のほかの図形。 */
  def quads: Vector[Quad] = shapes(Scene.KindShape).map { i =>
    val (x, y, w, h) = ui.scene.rectAt(i)
    Quad(x, y, w, h, ui.scene.fillAt(i), ui.scene.borderAt(i), ui.scene.paramAt(i, 0), ui.scene.paramAt(i, 1), ui.scene.paramAt(i, 2))
  }

  /** 文字 1 つずつの矩形・色・不透明度。偽のフォントでは、全角が大きさどおりの正方形、半角がその半分の幅になる。 */
  def letters: Vector[(Float, Float, Float, Float, Int, Float)] = shapes(Scene.KindText).map { i =>
    val (x, y, w, h) = ui.scene.rectAt(i)
    (x, y, w, h, ui.scene.fillAt(i), ui.scene.paramAt(i, 3))
  }

object Rig:
  def of(v: => Element): Rig = Rig(DirectModule.of(v))

/** 木からいなくなったのに、まだどこかから参照されている要素を数える。作ったらすぐ、木が変わる前に付ける。 */
final class Afterlife(tree: RetainedTree):
  private val all = mutable.ArrayBuffer.empty[WeakReference[TreeNode]]
  /** これまでに木に足された要素の数。 */
  var added = 0
  tree.addListener(new TreeListener:
    override def nodeAdded(n: TreeNode, index: Int): Unit =
      all += WeakReference(n)
      added += 1
  )
  /** 参照の残っている数。most を超えていたら、ごみ集めを何度かやり直す。 */
  def count(most: Int): Int =
    def now(): Int =
      System.gc()
      all.filterInPlace(_.get.nonEmpty): Unit
      all.count(_.get.exists(n => !tree.isLive(n)))
    var n = now()
    var i = 0
    while n > most && i < 20 do
      Thread.sleep(5)
      n = now()
      i += 1
    n
