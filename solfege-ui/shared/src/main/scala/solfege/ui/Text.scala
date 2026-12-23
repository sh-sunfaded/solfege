package solfege.ui

import solfege.ir.{Bits, F32, Limits, UiErrorSite, Utf8, Utf8Text}

/** 文字列を組み立てる作業領域。UTF-8 を i64 に詰めながら書くので、String も配列も作らない (SPEC §16 数値特化)。 */
object TextBuf:
  private var max = Limits().maxStringBytes
  /** 詰めた結果 (リトルエンディアン、余りは 0)。 */
  var words: Array[Long] = new Array[Long](max / 8 + 4)
  private var n = 0
  private var cur = 0L
  private var over = false

  def length: Int = n
  /** 上限を変える (`set_config` の MaxStringBytes)。 */
  def setMax(bytes: Int): Unit =
    max = bytes
    words = new Array[Long](max / 8 + 4)

  def begin(): Unit =
    n = 0
    cur = 0L
    over = false

  def byte(b: Int): Unit =
    if !over then
      if n < max then
        cur |= (b & 0xffL) << ((n & 7) << 3)
        n += 1
        if (n & 7) == 0 then
          words((n >> 3) - 1) = cur
          cur = 0L
      else over = true

  /** 1〜8 バイトをまとめて足す (`fmt` の固定部分)。w の余りのバイトは 0 であること。 */
  def lit(w: Long, count: Int): Unit =
    if !over then
      if n + count > max then
        var i = 0
        while i < count do
          byte((w >>> (i << 3)).toInt & 0xff)
          i += 1
      else
        val at = n & 7
        cur |= w << (at << 3)
        if at + count >= 8 then
          words(n >> 3) = cur
          cur = if at == 0 then 0L else w >>> ((8 - at) << 3)
        n += count

  /** 書き終わり。上限で切れたら文字の途中を捨てて報告する。 */
  def end(node: Int): Unit =
    if (n & 7) != 0 then words(n >> 3) = cur
    if over then
      n = wholeChars(n)
      if (n & 7) != 0 then words(n >> 3) &= (1L << ((n & 7) * 8)) - 1L
      UiErrors.report(UiErrorSite.TextTooLong, node, new IllegalArgumentException(s"文字列が上限 $max バイトを超えたので切りました"))

  /** 先頭から len バイトのうち、最後の文字が途中で切れていない長さ。 */
  private def wholeChars(len: Int): Int =
    def at(i: Int): Int = (words(i >> 3) >>> ((i & 7) << 3)).toInt & 0xff
    var i = len - 1
    while i >= 0 && (at(i) & 0xc0) == 0x80 do i -= 1
    if i < 0 then 0
    else
      val c = at(i)
      val size = if c < 0x80 then 1 else if c < 0xe0 then 2 else if c < 0xf0 then 3 else 4
      if i + size <= len then len else i

  def str(s: String): Unit = Utf8.foreachByte(s)(b => byte(b))
  def bytes(bs: Array[Byte]): Unit =
    var i = 0
    while i < bs.length do
      byte(bs(i).toInt)
      i += 1
  def utf8(t: Utf8Text): Unit =
    var i = 0
    while i < t.length do
      byte(t.byteAt(i))
      i += 1

  private val digits = new Array[Byte](24)

  /** 0 以上の整数。minDigits まで 0 で埋め、group なら 3 桁ごとに `,` を入れる。 */
  private def unsigned(v: Long, minDigits: Int, group: Boolean): Unit =
    var k = 0
    var hi = v
    while hi > 0x7fffffffL do
      digits(k) = (hi % 10L).toByte
      hi /= 10L
      k += 1
    var x = hi.toInt
    while x > 0 || k < minDigits do
      digits(k) = (x % 10).toByte
      x /= 10
      k += 1
    while k > 0 do
      k -= 1
      byte('0' + digits(k))
      if group && k > 0 && k % 3 == 0 then byte(',')

  def long(v: Long, group: Boolean): Unit =
    if v >= 0L then unsigned(v, 1, group)
    else if v == Long.MinValue then str(if group then "-9,223,372,036,854,775,808" else "-9223372036854775808")
    else
      byte('-')
      unsigned(-v, 1, group)

  private val pow10: Array[Long] = Array(1L, 10L, 100L, 1000L, 10_000L, 100_000L, 1_000_000L)

  /** 小数点以下 decimals 桁 (0〜6)。端数は 0 から遠い方へ丸める。 */
  def fixed(v: Double, decimals: Int, group: Boolean): Unit =
    val scale = pow10(decimals)
    val x = math.abs(v) * scale.toDouble
    if v != v then str("NaN")
    else if !(x < 9.0e17) then str(if math.abs(v) > Double.MaxValue then (if v > 0 then "∞" else "-∞") else v.toString)
    else
      val r = (x + 0.5).toLong
      if v < 0.0 && r != 0L then byte('-')
      unsigned(r / scale, 1, group)
      if decimals > 0 then
        byte('.')
        unsigned(r % scale, decimals, false)

/** `fmt"HP $hp"` の差し込み。 */
into sealed abstract class TextArg:
  def write(): Unit
  /** 差し込んだ Signal を step の上流につなぐ。つないだ数を返す (固定値なら 0)。 */
  def linkTo(step: Int): Int

object TextArg:
  private def link(s: Source[?], step: Int): Int =
    Rx.link(s.id, s.gen, step)
    1

  final class Fixed(s: String) extends TextArg:
    private val bs = Utf8.encode(s)
    def write(): Unit = TextBuf.bytes(bs)
    def linkTo(step: Int): Int = 0
  /** Int と Long は同じ表現 (符号拡張した i64) なので 1 つで足りる。 */
  final class Whole(s: Source[?], group: Boolean) extends TextArg:
    def write(): Unit = TextBuf.long(Rx.num(s.id), group)
    def linkTo(step: Int): Int = link(s, step)
  final class OfDouble(s: Source[?], decimals: Int, group: Boolean) extends TextArg:
    def write(): Unit = TextBuf.fixed(java.lang.Double.longBitsToDouble(Rx.num(s.id)), decimals, group)
    def linkTo(step: Int): Int = link(s, step)
  final class OfFloat(s: Source[?], decimals: Int, group: Boolean) extends TextArg:
    def write(): Unit = TextBuf.fixed(F32.unpack(Rx.num(s.id)).toDouble, decimals, group)
    def linkTo(step: Int): Int = link(s, step)
  final class OfString(s: Source[String]) extends TextArg:
    def write(): Unit = TextBuf.str(s.generic)
    def linkTo(step: Int): Int = link(s, step)
  final class OfUtf8(s: Source[Utf8Text]) extends TextArg:
    def write(): Unit = TextBuf.utf8(s.generic)
    def linkTo(step: Int): Int = link(s, step)

  // 数値の Signal は型が確定した場所で作る限り数値表現 (isNum) になる。そうでなければ文字列にしてから書く
  def whole[A](s: Signal[A], group: Boolean): TextArg = if s.isNum then Whole(s, group) else text(s)
  def double(s: Signal[Double], decimals: Int, group: Boolean): TextArg =
    if s.isNum then OfDouble(s, math.max(0, math.min(6, decimals)), group) else text(s)
  def float(s: Signal[Float], decimals: Int, group: Boolean): TextArg =
    if s.isNum then OfFloat(s, math.max(0, math.min(6, decimals)), group) else text(s)
  def text[A](s: Signal[A]): TextArg = OfString(Signal.derivedRef(() => s.generic.toString, s))

  given ofString: Conversion[String, TextArg] = s => Fixed(s)
  given ofInt: Conversion[Int, TextArg] = v => Fixed(v.toString)
  given ofLong: Conversion[Long, TextArg] = v => Fixed(v.toString)
  given ofIntSignal: Conversion[Signal[Int], TextArg] = s => whole(s, false)
  given ofLongSignal: Conversion[Signal[Long], TextArg] = s => whole(s, false)
  /** 小数は既定で 1 桁。桁数を選ぶときは `x.fixed(2)`。 */
  given ofDoubleSignal: Conversion[Signal[Double], TextArg] = s => double(s, 1, false)
  given ofFloatSignal: Conversion[Signal[Float], TextArg] = s => float(s, 1, false)
  given ofStringSignal: Conversion[Signal[String], TextArg] = s => OfString(s)
  given ofUtf8Signal: Conversion[Signal[Utf8Text], TextArg] = s => OfUtf8(s)

/** 桁の整え方を選ぶ。どれも String を作らない。`grouped` は 3 桁ごとに `,` を入れる。 */
extension (s: Signal[Double])
  def fixed(decimals: Int): TextArg = TextArg.double(s, decimals, false)
  def fixedGrouped(decimals: Int): TextArg = TextArg.double(s, decimals, true)
extension (s: Signal[Float])
  @annotation.targetName("fixedFloat")
  def fixed(decimals: Int): TextArg = TextArg.float(s, decimals, false)
extension (s: Signal[Int])
  def grouped: TextArg = TextArg.whole(s, true)
extension (s: Signal[Long])
  @annotation.targetName("groupedLong")
  def grouped: TextArg = TextArg.whole(s, true)

/** 文字列の組み立て方。値が変わるたびに `TextBuf` へ直接書く。`fmt"..."` が呼び出し箇所ごとに実装を作る。 */
abstract class TextFormat:
  def write(): Unit
  /** 差し込んだ Signal をすべて step の上流につなぐ。つないだ数を返す。 */
  def linkTo(step: Int): Int

object TextFormat:
  def of(s: String): TextFormat         = One(TextArg.Fixed(s))
  def of(s: Signal[String]): TextFormat = One(TextArg.OfString(s))
  @annotation.targetName("ofUtf8")
  def of(s: Signal[Utf8Text]): TextFormat = One(TextArg.OfUtf8(s))
  private final class One(arg: TextArg) extends TextFormat:
    def write(): Unit = arg.write()
    def linkTo(step: Int): Int = arg.linkTo(step)

extension (inline sc: StringContext)
  /** `fmt"HP $hp / $max"`。差し込めるのは Signal (Int / Long / Double / Float / String / Utf8Text) と固定値。 */
  inline def fmt(inline args: TextArg*): TextFormat = ${ FmtMacro.expand('sc, 'args) }

/** 数値 → 文字列の変換結果を覚えておく直接写像のキャッシュ (独自の書式を毎フレーム作り直さないため)。 */
final class StringCache(slots: Int, make: Long => String):
  private val size = Integer.highestOneBit(math.max(1, slots))
  private val keys = new Array[Long](size)
  private val vals = Array.fill(size)("")
  private val used = new Array[Boolean](size)
  def apply(v: Long): String =
    val i = (v ^ (v >>> 16)).toInt & (size - 1)
    if used(i) && keys(i) == v then vals(i)
    else
      val s = make(v)
      keys(i) = v
      vals(i) = s
      used(i) = true
      s
