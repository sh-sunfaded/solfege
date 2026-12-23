package solfege.text

import scala.scalanative.unsafe.*

/** HarfBuzz (整形) と FreeType (絵) による `FontEngine`。1 つのスレッドから使うこと。 */
final class NativeFontEngine private (handle: TextShim.Handle) extends FontEngine:
  import TextShim.*
  private var closed = false
  // 結果を受け取る場所。毎回確保しないように使い回す
  private val ints   = new Array[Int](7)
  private val floats = new Array[Float](3)

  val builtin: FontMetrics = metrics(FontEngine.Builtin)

  private def metrics(font: Int): FontMetrics =
    slf_text_metrics(handle, font, floats.at(0))
    FontMetrics(floats(0), floats(1), floats(2))

  def load(font: Int, data: Array[Byte], weight: Int): Either[String, FontMetrics] =
    if slf_text_load(handle, font, data.at(0), data.length, weight) == 0 then Right(metrics(font))
    else Left(fromCString(slf_text_error(handle)))

  def covers(font: Int, cp: Int): Boolean = slf_text_covers(handle, font, cp) != 0

  def scriptOf(cp: Int): Int = slf_text_script(cp)

  def shape(font: Int, script: Int, utf8: Array[Byte], length: Int, from: Int, until: Int, ligatures: Boolean, out: GlyphBuffer): Unit =
    val n = slf_text_shape(handle, font, script, utf8.at(0), length, from, until, if ligatures then 1 else 0)
    if n > 0 then
      out.reserve(n)
      val c = out.count
      slf_text_glyphs(handle, out.glyphs.at(c), out.clusters.at(c), out.advances.at(c), out.dxs.at(c), out.dys.at(c))
      out.count = c + n

  def render(font: Int, glyph: Int, size: Float, phase: Int, hinted: Boolean, out: GlyphImage): Unit =
    slf_text_render(handle, font, glyph, size, phase, if hinted then 1 else 0, ints.at(0))
    read(out, 0)

  def requestSdf(font: Int, glyph: Int): Boolean = slf_text_request(handle, font, glyph) == 0

  def takeSdf(out: SdfImage): Boolean =
    slf_text_take(handle, ints.at(0)) != 0 && {
      out.font = ints(0)
      out.glyph = ints(1)
      out.usable = ints(2) != 0
      read(out.image, 3)
      true
    }

  private def read(out: GlyphImage, i: Int): Unit =
    out.w = ints(i)
    out.h = ints(i + 1)
    out.left = ints(i + 2)
    out.top = ints(i + 3)

  def copy(dst: Array[Byte], at: Int, stride: Int): Unit = slf_text_copy(handle, dst.at(at), stride)

  def close(): Unit =
    if !closed then
      closed = true
      slf_text_free(handle)

object NativeFontEngine:
  private inline val ErrCap = 256
  def create(): Either[String, NativeFontEngine] =
    val err = stackalloc[CChar](ErrCap)
    !err = 0.toByte
    val h = TextShim.slf_text_new(err, ErrCap)
    if h == null then Left(fromCString(err)) else Right(NativeFontEngine(h))
