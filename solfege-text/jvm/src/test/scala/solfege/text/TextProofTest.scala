package solfege.text

import java.lang.Float.{floatToIntBits, intBitsToFloat}

import scala.collection.mutable

import solfege.ir.{TextOverflow, TextWrap, Utf8Text}
import solfege.proof.{Proof, ProofRandom}

/** Lean で証明した関数 (`proofs/Solfege/` の Chars・Shaping・Memo・Lines) と、ここの実装が、同じ入力に同じ答えを出すこと。
  * 入力の作り方は `proofs/Answers/Text.lean` と同じにしてある。
  */
class TextProofTest extends munit.FunSuite:
  import Proof.add

  test("文字の分類が、証明した関数と同じ答えを出す (すべての文字)") {
    val Kana = 0x3042
    Proof.lines("text").filter(_.startsWith("chars ")).foreach { line =>
      val plane = line.split(' ')(1).toInt
      var h     = 0L
      for i <- 0 until 65536 do
        val c = plane * 65536 + i
        def bit(b: Boolean, k: Int) = if b then 1L << k else 0L
        h = add(
          h,
          bit(Chars.isControl(c), 0) | bit(Chars.isSpace(c), 1) | bit(Chars.isAttached(c), 2) | bit(Chars.isIgnorable(c), 3) | bit(Chars.isWide(c), 4) |
            bit(Chars.isSkipped(c), 5) | bit(Chars.canBreak(Kana, c), 6) | bit(Chars.canBreak(c, Kana), 7) | bit(Chars.canBreak(c, c), 8)
        )
        if c < 0xd800 || c > 0xdfff then
          val b = Character.toString(c).getBytes("UTF-8")
          h = add(h, Chars.at(b, 0).toLong | Chars.length(b, 0).toLong << 32)
      assertEquals(s"chars $plane ${Proof.hex(h)}", line)
    }
  }

  test("字形に直して組むところが、証明した関数と同じ答えを出す") {
    var cuts, dotted, broken = 0L
    Proof.lines("text").filter(_.startsWith("text ")).foreach { line =>
      val t = TextProof(line.split(' ')(1).toInt)
      t.run(_ => ())
      assertEquals(t.answer, line)
      cuts += t.engine.cuts
      dotted += t.dotted
      broken += t.broken
    }
    // 空振りしていないこと: 飛ばされる文字が続いて区切った所、「…」を付けた所、幅で行を分けた所の、どれも起きている
    assert(cuts > 100 && dotted > 1000 && broken > 1000, (cuts, dotted, broken))
  }

  test("字形に直した文字列を覚えておく表が、証明した関数と同じ答えを出す") {
    Proof.lines("text").filter(_.startsWith("memo ")).foreach { line =>
      val seed   = line.split(' ')(1).toInt
      val engine = ProofEngine(1L)
      java.util.Arrays.fill(engine.faces, 5L)
      val shaper = Shaper(engine, Fonts(engine))
      val r      = ProofRandom(11000L + seed)
      var h      = 0L
      var most   = 0L
      for _ <- 0 until 4000 do
        val k = r.below(1000)
        val n = r.below(3000)
        val l = r.chance(50)
        val s =
          if k < 4 * (seed % 3) then "\n" * (20000 + n)
          else if k >= 980 then TextProof.Twins(n % TextProof.Twins.length)
          else (if k < 500 then n % 300 else n).toString
        val x = shaper(Utf8Text.of(s), FontEngine.Builtin, l)
        most = math.max(most, shaper.kept)
        h = add(TextProof.add(h, x), shaper.newer + shaper.shaped * 65536L)
        if k % 16 == 0 then h = add(h, shaper.kept)
      assertEquals(s"memo $seed ${shaper.shaped} $most ${Proof.hex(h)}", line)
    }
  }

  test("上の試験で使う文字列の組は、どれもハッシュが同じ") {
    TextProof.Twins.grouped(2).foreach { p =>
      assert(p(0) != p(1))
      assertEquals(Utf8Text.of(p(0)).hash, Utf8Text.of(p(1)).hash)
    }
  }

/** でたらめなフォント。まとまりを前の字に付けたり、字を落としたり、2 つに増やしたり、順を入れ替えたりする。 */
final class ProofEngine(salt: Long) extends FontEngine:
  import Proof.mix
  /** フォントの番号ごとの値 */
  val faces: Array[Long] = Array.fill(FontEngine.Slots)(salt)
  /** 次に読み込むフォントの値 */
  var next = 0L
  /** 同じフォントと用字系のまま続けて渡された回数。飛ばされる文字が続いて区切った所。 */
  var cuts = 0
  private var last = (-1, 0, 0)

  def load(font: Int, data: Array[Byte], weight: Int): Either[String, FontMetrics] =
    if weight < 0 then Left("読めません")
    else
      faces(font) = next
      Right(builtin)
  val builtin: FontMetrics = FontMetrics(0.75f, 0.25f, 0f)
  def covers(font: Int, cp: Int): Boolean =
    if font == FontEngine.Builtin then cp >= 0x20 && cp < 0x7f
    else
      val s = faces(font)
      java.lang.Long.remainderUnsigned(s, 5).toInt match
        case 0 => cp >= 0x20
        case 1 => cp >= 0x20 && cp < 0x7f
        case 2 => (mix(s ^ (cp >>> 8)) & 1) == 0
        case 3 => java.lang.Long.remainderUnsigned(mix(s ^ cp), 10) < 7
        case _ => cp >= 0x20 && cp < 0x3000 && cp != 0x41

  private val scripts = Array("Zyyy", "Zyyy", "Zinh", "Zzzz", "Latn", "Latn", "Hani", "Hira", "Kana", "Hang", "Arab", "Zyyy").map(_.foldLeft(0)((a, c) => a << 8 | c))
  def scriptOf(cp: Int): Int = scripts(java.lang.Long.remainderUnsigned(mix(salt ^ (cp >>> 5)), 12).toInt)

  private def advance(r: Long): Float =
    val a = ((r >>> 32) % 2048).toInt
    if a == 0 then Float.NaN
    else if a == 1 then Float.PositiveInfinity
    else if a == 2 then Float.NegativeInfinity
    else if a == 3 then intBitsToFloat(0x7149f2ca)
    else if a == 4 then -1.5f
    else if a == 5 then -0f
    else if a < 64 then a.toFloat / 3f
    else (a % 33).toFloat / 16f

  private def put(out: GlyphBuffer, shifted: Boolean, r: Long, cluster: Int): Unit =
    val d = if shifted then ((r >>> 44) & 63).toInt else 63
    out.add(
      (r >>> 8 & 0xffffff).toInt, cluster, advance(r),
      if d == 0 || d == 2 then 0.25f else if d == 3 then -0f else 0f,
      if d == 1 || d == 2 then -0.3f else 0f
    )

  def shape(font: Int, script: Int, utf8: Array[Byte], length: Int, from: Int, until: Int, ligatures: Boolean, out: GlyphBuffer): Unit =
    // 本物は C のライブラリなので、渡す範囲を間違えてはならない
    assert(0 <= from && from < until && until <= length && length <= utf8.length, (from, until, length))
    assert((utf8(from) & 0xc0) != 0x80 && (until == length || (utf8(until) & 0xc0) != 0x80), (from, until))
    if last == (font, script, from) then cuts += 1
    last = (font, script, until)
    val s       = faces(font)
    val t       = mix(s ^ (script & 0xffffffffL) ^ (if ligatures then 0x100000000L else 0L))
    val shifted = ((s >>> 40) & 1) == 0
    val first   = out.count
    var i       = from
    var cluster = from
    while i < until do
      val r    = mix(t ^ (Chars.at(utf8, i) * 0x10001L) ^ (if i == from then 0x5a5a5a5a5aL else 0L))
      val k    = (r & 31).toInt
      var next = i + Chars.length(utf8, i)
      if k == 0 && i > from then put(out, shifted, r, cluster)
      else if k != 1 then
        cluster = i
        put(out, shifted, r, i)
        if k == 2 then put(out, shifted, mix(r), i)
        else if k == 3 && out.count - first >= 2 then swap(out, out.count - 1)
        else if k == 4 && ligatures && next < until then next += Chars.length(utf8, next)
      i = next

  /** g 番目と、その前を入れ替える。 */
  private def swap(o: GlyphBuffer, g: Int): Unit =
    def f(a: Array[Float]) = { val x = a(g); a(g) = a(g - 1); a(g - 1) = x }
    def n(a: Array[Int])   = { val x = a(g); a(g) = a(g - 1); a(g - 1) = x }
    n(o.glyphs)
    n(o.clusters)
    f(o.advances)
    f(o.dxs)
    f(o.dys)

  def render(font: Int, glyph: Int, size: Float, phase: Int, hinted: Boolean, out: GlyphImage): Unit = ()
  def requestSdf(font: Int, glyph: Int): Boolean = false
  def takeSdf(out: SdfImage): Boolean = false
  def copy(dst: Array[Byte], at: Int, stride: Int): Unit = ()
  def close(): Unit = ()

/** `proofs/Answers/Text.lean` の `textRun` と同じ入力を、実物の `Shaper` と `Typesetter` に当てる。 */
final class TextProof(seed: Int):
  import TextProof.*

  private val r       = ProofRandom(9000L + seed)
  val engine          = ProofEngine(r.next())
  private val fonts   = Fonts(engine)
  private val shaper  = Shaper(engine, fonts)
  private val setter  = Typesetter()
  private val ellipsis = Utf8Text.of("…")
  private var h       = 0L
  private var lines   = 0
  var dotted          = 0
  var broken          = 0

  def answer: String = s"text $seed ${shaper.shaped} $lines $dotted $broken ${Proof.hex(h)}"

  private def many(n: Int, c: Int, s: StringBuilder): Unit = for _ <- 0 until n do s.underlying.appendCodePoint(c)
  private def pick(xs: Array[Int]): Int = xs(r.below(xs.length))

  private def piece(s: StringBuilder): Unit = r.below(12) match
    case 0 | 1 =>
      for _ <- 0 to r.below(8) do many(1, 0x61 + r.below(26), s)
      many(1, ' ', s)
    case 2 | 3 =>
      for _ <- 0 to r.below(6) do
        val c = r.below(4000)
        many(1, if c < 160 then 0x3041 + c else 0x4e00 + c, s)
    case 4 | 5 => many(1, pick(Marks), s)
    case 6     => many(1, '\n', s)
    case 7 =>
      val n = r.below(3) + 1
      many(n, pick(Array(0x20, 0x3000, 0x2009, 9)), s)
    case 8 =>
      val c = pick(Oddities)
      many(pick(Repeats), c, s)
    case 9  => many(1, pick(Array(0x3099, 0x301, 0x309a)), s)
    case 10 => many(1, 0x1f300 + r.below(512), s)
    case _ =>
      val c = r.below(0x110000)
      many(1, if c >= 0xd800 && c < 0xe000 then 0xfffd else c, s)

  private def sentence(): Utf8Text =
    val s = StringBuilder()
    for _ <- 0 until r.below(24) do piece(s)
    Utf8Text.of(s.toString)

  private def float(xs: Array[Int]): Float = intBitsToFloat(pick(xs))

  private def style(): TextStyle =
    val size    = float(Sizes)
    val height  = float(Heights)
    val wrap    = r.chance(70)
    val limited = r.chance(50)
    val most    = r.below(4)
    val dots    = r.chance(50)
    val spacing = float(Gaps)
    TextStyle(
      size = size, lineHeight = height, wrap = if wrap then TextWrap.Wrap else TextWrap.NoWrap, maxLines = if limited then most + 1 else 0,
      overflow = if dots then TextOverflow.Ellipsis else TextOverflow.Clip, letterSpacing = spacing
    )

  private def limit(size: Float): Float =
    val k    = r.below(10)
    val w    = r.below(400)
    val near = r.chance(30)
    val x    = float(Limits)
    if k < 8 then w.toFloat / 16f * size - (if near then 0.0078125f else 0f) else x

  private def metrics(): FontMetrics =
    val a = r.below(20)
    val d = r.below(8)
    val g = r.below(5)
    FontMetrics(a.toFloat / 16f, d.toFloat / 16f, g.toFloat / 16f)

  private def put(b: TextBlock): Unit =
    h = add(h, b.lines.length)
    b.lines.foreach { l =>
      h = add(h, l.first * 65536L + l.until)
      h = add(h, bits(l.width) << 32 | (l.baseline & 0xffffffffL))
    }
    h = add(add(add(h, b.codes), b.xs), b.rises)
    h = add(add(add(h, bits(b.width)), bits(b.height)), bits(b.widest))

  def run(log: String => Unit): Unit =
    val pool = mutable.ArrayBuffer(Utf8Text.empty)
    val data = new Array[Byte](1)
    for k <- 0 until 160 do
      if r.below(100) < (if k < 4 then 60 else 3) then
        val font = Array(0, 1, 2, 3, 5, 100, 255, 256, 300)(r.below(9))
        engine.next = r.next()
        // 読めなかったときは、何も変わらない
        assert(fonts.load(font, data, -1).isLeft)
        if fonts.load(font, data, 400).isRight then shaper.clear()
      val old = r.chance(40)
      val i   = r.below(pool.length)
      val s   = sentence()
      val b   = if old then pool(i) else s
      if !old then pool += b
      val n         = r.below(257)
      val ligatures = r.chance(50)
      val font      = if n < 200 then n % 6 else n
      val f         = fonts.resolve(font)
      val x         = shaper(b, f, ligatures)
      h = add(add(add(h, f), shaper.shaped * 65536 + shaper.newer), x)
      log(s"$k ${b.length} $f $ligatures ${shaper.shaped} ${shaper.newer} ${x.count} ${x.ends.length} ${Proof.hex(h)}")
      for _ <- 0 until 3 do
        val st = style()
        val m  = metrics()
        val l  = limit(st.size)
        // ここから 5 行は `TextEngine.block` と同じ
        val f    = fonts.resolve(font)
        val lig  = st.letterSpacing == 0f
        val s    = shaper(b, f, lig)
        val dots = if st.overflow == TextOverflow.Ellipsis then shaper(ellipsis, f, lig) else Shaped.none
        val t    = setter.compose(s, st, m, l, dots)
        put(t)
        lines += t.lines.length
        if t.codes.length > x.codes.length then dotted += 1
        if bits(t.widest) == bits(l) && l != Float.PositiveInfinity then broken += 1
        log(s"  ${st.size} ${st.lineHeight} ${st.wrap} ${st.maxLines} ${st.overflow} ${st.letterSpacing} $l -> ${t.lines.length} ${t.codes.length} ${t.width} ${t.height} ${t.widest} ${Proof.hex(h)}")

object TextProof:
  /** ハッシュ (FNV-1a の 64 ビット) が同じになる、別々の文字列の組 */
  val Twins = Array(
    "8yn0iYCKYHlIj4-BwPqk", "GReLUrM4wMqfg9yzV3KQ", "gMPflVXtwGDXbIhP73TX", "LtHf1prlU1bCeYZEdqWf", "pFuM83THhM-Qw8FI5FKo", ".jPx7rOtTDteKAwvfOEo",
    "7mohtcOFVz", "c1E51sSEyx", "6a5x-VbtXk", "f_2k7GG-4v"
  )

  def bits(x: Float): Long = floatToIntBits(x) & 0xffffffffL
  def add(h: Long, x: Long): Long = Proof.add(h, x)
  def add(h: Long, xs: Array[Float]): Long = xs.foldLeft(add(h, xs.length))((h, x) => add(h, bits(x)))
  def add(h: Long, xs: Array[Int]): Long = xs.foldLeft(add(h, xs.length))((h, x) => add(h, x & 0xffffffffL))
  def add(h: Long, s: Shaped): Long = s.ends.foldLeft(add(add(add(h, s.codes), s.advances), s.shifts))((h, e) => add(h, e))

  private val Marks    = Array(0x3001, 0x3002, 0x300c, 0x300d, 0xff08, 0xff09, 0x2026, 0x2025, 0x2014, 0x2015, 0x30fc, 0x3063, 0x21, 0x3f, 0x28, 0x29, 0x5b, 0x7b, 0x2c, 0x2e, 0x25)
  private val Oddities = Array(
    0xad, 0x200c, 0x200d, 0x200e, 0x202a, 0x2060, 0xfe0f, 0xfeff, 0x180b, 0xe0100, 0x34f, 0x61c, 0x17b4, 0x180f, 0x200b, 0xfff0, 0x1d173, 0xe0001, 0xa0, 0x202f, 0x2007, 13
  )
  private val Repeats = Array(1, 2, 3, 3, 62, 63, 64, 65, 66, 130)
  // 小数はビット列で持つ
  private val Sizes   = Array(0x41800000, 0x41800000, 0x41480000, 0x3f800000, 0x42c80000, 0x45800000, 0, 0xc0400000, 0x7fc00000, 0x7f800000)
  private val Heights = Array(0, 0, 0, 0x41a00000, 0x3e99999a, 0xbf800000, 0x7fc00000, 0x4e6e6b28)
  private val Gaps    = Array(0, 0, 0, 0x3f800000, 0xbf000000, 0x3e800000, 0x80000000, 0x7fc00000)
  private val Limits  = Array(0, 0x7f800000, 0x7fc00000, 0xbf800000, 0x7149f2ca)

  /** 1 つの種について、詳しい様子を出す。`lake exe answers text <種>` と比べる。 */
  def main(args: Array[String]): Unit = TextProof(args(0).toInt).run(println)
