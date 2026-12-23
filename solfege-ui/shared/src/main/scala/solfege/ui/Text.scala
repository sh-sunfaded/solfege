package solfege.ui

import solfege.ir.{Bits, F32, Limits, UiErrorSite, Utf8}

/** 文字列を組み立てる作業領域。UTF-8 を i64 に詰めながら書くので、String も配列も作らない (SPEC §16 数値特化)。 */
object TextBuf:
  private var max = Limits().maxStringBytes
  /** 詰めた結果 (リトルエンディアン、余りは 0)。 */
  var words: Array[Long] = new Array[Long](max / 8 + 4)
  private var n = 0
  private var cur = 0L
  private var charStart = 0
  private var over = false

  def length: Int = n
  /** 上限を変える (`set_config` の MaxStringBytes)。 */
  def setMax(bytes: Int): Unit =
    max = bytes
    words = new Array[Long](max / 8 + 4)

  def begin(): Unit =
    n = 0
    cur = 0L
    charStart = 0
    over = false

  def byte(b: Int): Unit =
    if !over then
      if (b & 0xc0) != 0x80 then charStart = n
      if n < max then
        cur |= (b & 0xffL) << ((n & 7) << 3)
        n += 1
        if (n & 7) == 0 then
          words((n >> 3) - 1) = cur
          cur = 0L
      else over = true

  /** 書き終わり。上限で切れたら文字の途中を捨てて報告する。 */
  def end(node: Int): Unit =
    if (n & 7) != 0 then words(n >> 3) = cur
    if over then
      n = math.min(charStart, n)
      if (n & 7) != 0 then words(n >> 3) &= (1L << ((n & 7) * 8)) - 1L
      UiErrors.report(UiErrorSite.TextTooLong, node, new IllegalArgumentException(s"文字列が上限 $max バイトを超えたので切りました"))

  def str(s: String): Unit = Utf8.foreachByte(s)(b => byte(b))
  def bytes(bs: Array[Byte]): Unit =
    var i = 0
    while i < bs.length do
      byte(bs(i).toInt)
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
  /** 依存する Signal。固定値なら None。 */
  def source: Option[Source[?]]

object TextArg:
  final class Fixed(s: String) extends TextArg:
    private val bs = Utf8.encode(s)
    def write(): Unit = TextBuf.bytes(bs)
    def source: Option[Source[?]] = None
  /** Int と Long は同じ表現 (符号拡張した i64) なので 1 つで足りる。 */
  final class Whole(s: Source[?], group: Boolean) extends TextArg:
    def write(): Unit = TextBuf.long(Rx.num(s.id), group)
    def source: Option[Source[?]] = Some(s)
  final class OfDouble(s: Source[?], decimals: Int, group: Boolean) extends TextArg:
    def write(): Unit = TextBuf.fixed(java.lang.Double.longBitsToDouble(Rx.num(s.id)), decimals, group)
    def source: Option[Source[?]] = Some(s)
  final class OfFloat(s: Source[?], decimals: Int, group: Boolean) extends TextArg:
    def write(): Unit = TextBuf.fixed(F32.unpack(Rx.num(s.id)).toDouble, decimals, group)
    def source: Option[Source[?]] = Some(s)
  final class OfString(s: Source[String]) extends TextArg:
    def write(): Unit = TextBuf.str(s.generic)
    def source: Option[Source[?]] = Some(s)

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

/** 固定部分と差し込みの並び。値が変わるたびに `TextBuf` へ直接書く。 */
final class TextFormat(parts: Array[Array[Byte]], args: Array[TextArg]):
  def sources: List[Source[?]] = args.toList.flatMap(_.source.toList)
  def write(): Unit =
    TextBuf.bytes(parts(0))
    var i = 0
    while i < args.length do
      args(i).write()
      TextBuf.bytes(parts(i + 1))
      i += 1

object TextFormat:
  def of(s: String): TextFormat = TextFormat(Array(Utf8.encode(s)), Array.empty)
  def of(s: Signal[String]): TextFormat = TextFormat(Array(new Array[Byte](0), new Array[Byte](0)), Array(TextArg.OfString(s)))

extension (sc: StringContext)
  /** `fmt"HP $hp / $max"`。差し込めるのは Signal (Int / Long / Double / Float / String) と固定値。 */
  def fmt(args: TextArg*): TextFormat =
    TextFormat(sc.parts.map(p => Utf8.encode(StringContext.processEscapes(p))).toArray, args.toArray)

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
