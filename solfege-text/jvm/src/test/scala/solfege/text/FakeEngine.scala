package solfege.text

import scala.collection.mutable

/** 決まりきった形のフォント。字形番号は文字そのもので、幅は全角 1em・半角 0.5em。濁点などの結合文字は前の字に付く。
  *
  * フォントのデータは、使える文字を選ぶ合言葉: "all" (何でも)、"ascii"、"kana" (仮名だけ)、"bad" (壊れている)。
  */
final class FakeEngine extends FontEngine:
  private val sets = mutable.Map[Int, Int => Boolean](FontEngine.Builtin -> ascii)
  private def ascii(cp: Int): Boolean = cp >= 0x20 && cp < 0x7f

  /** `shape` の呼び出しの記録 (フォント, 用字系, 文字列)。 */
  val runs = mutable.ArrayBuffer[(Int, String, String)]()
  /** 頼まれた距離の絵。 */
  val asked = mutable.Queue[(Int, Int)]()
  /** できあがった距離の絵。 */
  val done = mutable.Queue[(Int, Int)]()
  /** 距離の絵にすると痩せる字。 */
  var poor = Set.empty[Int]
  /** 付いて働く文字を、前の字に付けずに 1 つずつのまとまりにするか。HarfBuzz は、任意のハイフンや書字方向の指定をこう扱う。 */
  var loose = false
  var renders = 0
  var closed  = false
  private var shown = GlyphImage()

  def load(font: Int, data: Array[Byte], weight: Int): Either[String, FontMetrics] = String(data, "UTF-8") match
    case "all"   => set(font, cp => cp >= 0x20)
    case "ascii" => set(font, ascii)
    case "kana"  => set(font, cp => cp >= 0x3041 && cp <= 0x30ff)
    case _       => Left("読めません")
  private def set(font: Int, f: Int => Boolean): Either[String, FontMetrics] =
    sets(font) = f
    asked.dequeueAll(_._1 == font)
    done.dequeueAll(_._1 == font)
    Right(FontMetrics(0.8f, 0.2f, 0.25f))

  val builtin: FontMetrics = FontMetrics(0.75f, 0.25f, 0f)
  def covers(font: Int, cp: Int): Boolean = sets(font)(cp)

  def scriptOf(cp: Int): Int =
    def tag(s: String) = s.foldLeft(0)((a, c) => a << 8 | c)
    if cp >= 'A' && cp <= 'z' then tag("Latn")
    else if cp == 0x3099 || cp == 0x309a || (cp >= 0xe0100 && cp <= 0xe01ef) then tag("Zinh")
    else if cp >= 0x3041 && cp <= 0x309f then tag("Hira")
    else if cp >= 0x30a1 && cp <= 0x30fa then tag("Kana")
    else if cp >= 0x4e00 && cp <= 0x9fff then tag("Hani")
    else if cp >= 0xac00 && cp <= 0xd7a3 then tag("Hang")
    else tag("Zyyy")

  def shape(font: Int, script: Int, utf8: Array[Byte], length: Int, from: Int, until: Int, ligatures: Boolean, out: GlyphBuffer): Unit =
    val tag = List(24, 16, 8, 0).map(s => (script >>> s & 0xff).toChar).mkString
    runs += ((font, tag, String(utf8, from, until - from, "UTF-8")))
    var i = from
    var cluster = from
    while i < until do
      val cp = Chars.at(utf8, i)
      val n  = Chars.length(utf8, i)
      if cp == 0x3099 || (Chars.isAttached(cp) && !loose) then out.add(cp, cluster, 0f, 0f, 0.1f)
      else if ligatures && cp == 'f' && i + 1 < until && utf8(i + 1) == 'i' then
        out.add(0xfb01, i, 0.75f, 0f, 0f)
        cluster = i
        i += 1
      else
        out.add(cp, i, FakeEngine.advance(cp), 0f, 0f)
        cluster = i
      i += n

  def render(font: Int, glyph: Int, size: Float, phase: Int, hinted: Boolean, out: GlyphImage): Unit =
    renders += 1
    if Chars.isSpace(glyph) then
      out.w = 0
      out.h = 0
    else
      out.w = math.max(1, math.ceil(FakeEngine.advance(glyph) * size).toInt + (if phase > 0 then 1 else 0))
      out.h = math.max(1, math.ceil(size).toInt)
      out.left = 0
      out.top = math.round(size * 0.8f)
    shown = out

  def requestSdf(font: Int, glyph: Int): Boolean =
    asked.enqueue((font, glyph))
    true
  /** 頼まれた分を n 個まで仕上げる。 */
  def finish(n: Int = Int.MaxValue): Unit =
    var i = 0
    while i < n && asked.nonEmpty do
      done.enqueue(asked.dequeue())
      i += 1

  def takeSdf(out: SdfImage): Boolean = done.nonEmpty && {
    val (font, glyph) = done.dequeue()
    out.font = font
    out.glyph = glyph
    out.usable = !poor(glyph)
    val pad = FontEngine.SdfSpread
    out.image.w = (FakeEngine.advance(glyph) * FontEngine.SdfSize).toInt + 2 * pad
    out.image.h = FontEngine.SdfSize + 2 * pad
    out.image.left = -pad
    out.image.top = 38 + pad
    shown = out.image
    true
  }

  def copy(dst: Array[Byte], at: Int, stride: Int): Unit =
    for y <- 0 until shown.h do java.util.Arrays.fill(dst, at + y * stride, at + y * stride + shown.w, 0xff.toByte)

  def close(): Unit = closed = true

object FakeEngine:
  /** 幅の広い字 (`Wide`) は 40em。 */
  val Wide = 0xfdfd
  def advance(cp: Int): Float = if cp == Wide then 40f else if Chars.isWide(cp) || cp == 0x2026 then 1f else 0.5f
