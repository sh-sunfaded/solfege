package solfege.i3

import scala.scalanative.unsafe.*

import solfege.gfx.*
import solfege.ir.Utf8Text
import solfege.kit.*
import solfege.stage.*
import solfege.text.{NativeFontEngine, TextEngine, TextStyle}

@extern
private object OutlineShim:
  def i3_outline_open(ttf: Ptr[Byte], length: CInt): CInt = extern
  def i3_outline_draw(cp: CInt, size: CFloat, x: CInt, y: CInt, out: Ptr[Byte], w: CInt, h: CInt): Unit = extern
  def i3_outline_close(): Unit = extern

/** 描いた文字を、別の実装 (stb_truetype) が輪郭の面積どおりに塗ったものと比べる。
  *
  * 位置・大きさ・濃さが、板への写し方やシェーダまで含めて正しいかを、ゴールデン画像とは独立に確かめる。
  */
object Outline:
  private val Letters = "永鬱鷹轟龍国語顔三王田一二十口日目森林風雨雪あいうえおかきくぱガギグゲゴッャュー々「」、。！？ABCgjkRQ&@0123456789"
  private val Sizes   = Vector(10, 12, 14, 16, 18, 20, 24, 28, 31, 32, 40, 48, 64, 96, 128)
  /** 距離の絵に切り替わる大きさ (GlyphStore)。 */
  private val Boundary = 32

  /** 1 字ぶんの比較。 */
  private final case class Cell(ink: Double, want: Double, diff: Double, dx: Double, dy: Double):
    def ratio: Double = ink / want

  def run(stage: Stage, fonts: Fonts): Unit =
    Check.section("描いた文字と、輪郭の面積をそのまま塗ったもの (stb_truetype、ヒントなし) の比較 (M PLUS 1p Regular)")
    if fonts.mplus.isEmpty || OutlineShim.i3_outline_open(fonts.mplus.at(0), fonts.mplus.length) != 0 then
      throw IllegalStateException("stb_truetype がフォントを読めません")
    val engine = NativeFontEngine.create().fold(e => throw IllegalStateException(e), identity)
    val gfx    = SokolGfx.create().fold(e => throw IllegalStateException(e), identity)
    val text   = TextEngine(engine)
    val metric = engine.load(0, fonts.mplus, 400).fold(e => throw IllegalStateException(e), identity)
    text.load(0, fonts.mplus, 400).fold(e => throw IllegalStateException(e), identity)
    val scene = Scene()
    println("大きさ  字数   濃さの合計の比   1 字ごとの比 (最小〜最大)   差の合計   重心のずれの最大 (横, 縦) px")
    var small = Vector.empty[Cell]
    var large = Vector.empty[Cell]
    for size <- Sizes do
      val pitch = math.ceil(size * 1.3).toInt + 4
      val cols  = stage.width / pitch
      val rows  = stage.height / pitch
      val cps   = Letters.codePoints().toArray.toVector.take(cols * rows)
      val style = TextStyle(size = size.toFloat)
      val base  = math.floor(math.round(metric.gap * size) / 2f + 0.5f).toInt + math.round(metric.ascent * size)
      def paint(): Unit =
        scene.begin(stage.width, stage.height)
        text.begin()
        for (cp, i) <- cps.zipWithIndex do
          text.draw(scene, Utf8Text.of(Character.toString(cp)), style, (i % cols * pitch + 2).toFloat, (i / cols * pitch).toFloat, pitch.toFloat, -1)
        scene.finish()
      paint()
      while text.pending > 0 do
        text.collect(): Unit
        Thread.sleep(1)
      paint()
      Check.quiet(gfx.uploadGlyphs(text.pages).flatMap(_ => gfx.upload(scene)).isRight, s"$size px を送る")
      stage.pass(0x000000ff)(Check.quiet(gfx.draw(scene, stage.width, stage.height).isRight, s"$size px を描く"))
      stage.commit()
      val got  = stage.read()
      val want = new Array[Byte](stage.width * stage.height)
      for (cp, i) <- cps.zipWithIndex do
        OutlineShim.i3_outline_draw(cp, size.toFloat, i % cols * pitch + 2, i / cols * pitch + base, want.at(0), stage.width, stage.height)
      val cells = cps.indices.toVector.map(i => compare(got, want, i % cols * pitch, i / cols * pitch, pitch)).filter(_.want > 0)
      val ink = cells.map(_.ink).sum / cells.map(_.want).sum
      val dif = cells.map(_.diff).sum / cells.map(_.want).sum
      println(
        f"$size%4d px ${cells.size}%5d ${ink}%14.3f ${cells.map(_.ratio).min}%14.3f 〜 ${cells.map(_.ratio).max}%.3f ${dif * 100}%12.2f%% " +
          f"${cells.map(c => math.abs(c.dx)).max}%14.2f, ${cells.map(c => math.abs(c.dy)).max}%.2f"
      )
      if size < Boundary then small ++= cells else large ++= cells
    def within(cells: Vector[Cell], lo: Double, hi: Double, x: Double, y: Double): Boolean =
      cells.forall(c => c.ratio >= lo && c.ratio <= hi && math.abs(c.dx) <= x && math.abs(c.dy) <= y)
    // 線を画素の格子に寄せるので、画素ごとの差は大きい。和文は横方向にも寄せる (FreeType の autofit/afcjk.c)
    Check(within(small, 0.80, 1.25, 0.5, 0.9), s"$Boundary px 未満 (濃さの絵): どの字も、濃さは輪郭の 0.80〜1.25 倍、重心のずれは横 0.5・縦 0.9 px まで")
    Check(within(large, 0.95, 1.05, 0.3, 0.3), s"$Boundary px 以上 (距離の絵): どの字も、濃さは輪郭の 0.95〜1.05 倍、重心のずれは 0.3 px まで")
    val dif = large.map(_.diff).sum / large.map(_.want).sum
    Check(dif <= 0.035, f"$Boundary%d px 以上: 画素ごとの差の合計は濃さの 3.5%% まで (${dif * 100}%.2f%%)")
    OutlineShim.i3_outline_close()
    text.close()
    gfx.close()

  private def compare(got: ImageData, want: Array[Byte], x0: Int, y0: Int, pitch: Int): Cell =
    var (a, b, d, ax, ay, bx, by) = (0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
    for y <- y0 until math.min(got.height, y0 + pitch); x <- x0 until math.min(got.width, x0 + pitch) do
      val p = got.rgba((y * got.width + x) * 4) & 0xff
      val q = want(y * got.width + x) & 0xff
      a += p; ax += p * x; ay += p * y
      b += q; bx += q * x; by += q * y
      d += math.abs(p - q)
    if a == 0 || b == 0 then Cell(a, b, d, 0, 0) else Cell(a, b, d, ax / a - bx / b, ay / a - by / b)
