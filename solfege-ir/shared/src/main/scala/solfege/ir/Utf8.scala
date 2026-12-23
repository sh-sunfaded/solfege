package solfege.ir

/** 配列を作らない UTF-8 の書き出しと、厳密な検証 (SPEC §5.2 / §9 A10)。 */
object Utf8:
  /** `s` を UTF-8 にした各バイト (0〜255) を順に `f` へ渡す。
    *
    * 対になっていないサロゲートは U+FFFD にする (送信側で必ず正当な UTF-8 にするため。
    * 受信側は不正なバイト列を置換せず拒否する)。
    */
  inline def foreachByte(s: String)(inline f: Int => Unit): Unit =
    val n = s.length
    var i = 0
    while i < n do
      val c = s.charAt(i).toInt
      i += 1
      if c < 0x80 then f(c)
      else if c < 0x800 then
        f(0xc0 | (c >>> 6))
        f(0x80 | (c & 0x3f))
      else
        var cp = c
        if c >= 0xd800 && c <= 0xdfff then
          cp = 0xfffd
          if c <= 0xdbff && i < n then
            val d = s.charAt(i).toInt
            if d >= 0xdc00 && d <= 0xdfff then
              cp = 0x10000 + ((c - 0xd800) << 10) + (d - 0xdc00)
              i += 1
        if cp >= 0x10000 then
          f(0xf0 | (cp >>> 18))
          f(0x80 | ((cp >>> 12) & 0x3f))
          f(0x80 | ((cp >>> 6) & 0x3f))
          f(0x80 | (cp & 0x3f))
        else
          f(0xe0 | (cp >>> 12))
          f(0x80 | ((cp >>> 6) & 0x3f))
          f(0x80 | (cp & 0x3f))

  def length(s: String): Int =
    var n = 0
    foreachByte(s)(_ => n += 1)
    n

  def encode(s: String): Array[Byte] =
    val out = new Array[Byte](length(s))
    var i = 0
    foreachByte(s) { b =>
      out(i) = b.toByte
      i += 1
    }
    out

  /** 正当な UTF-8 か (過長表現・サロゲート・U+10FFFF 超・途中切れを拒否)。 */
  def isValid(b: Array[Byte], len: Int): Boolean =
    var i = 0
    var ok = true
    while ok && i < len do
      val c = b(i) & 0xff
      if c < 0x80 then i += 1
      else if c < 0xc2 then ok = false
      else if c < 0xe0 then
        ok = cont(b, i + 1, len)
        i += 2
      else if c < 0xf0 then
        ok = cont(b, i + 1, len) && cont(b, i + 2, len) && {
          val c1 = b(i + 1) & 0xff
          !(c == 0xe0 && c1 < 0xa0) && !(c == 0xed && c1 >= 0xa0)
        }
        i += 3
      else if c < 0xf5 then
        ok = cont(b, i + 1, len) && cont(b, i + 2, len) && cont(b, i + 3, len) && {
          val c1 = b(i + 1) & 0xff
          !(c == 0xf0 && c1 < 0x90) && !(c == 0xf4 && c1 >= 0x90)
        }
        i += 4
      else ok = false
    ok

  private def cont(b: Array[Byte], i: Int, len: Int): Boolean = i < len && (b(i) & 0xc0) == 0x80

  /** 検証済みの UTF-8 を String に戻す (テスト・診断用。描画経路はバイト列のまま扱う)。 */
  def decode(b: Array[Byte], len: Int): String =
    val sb = new StringBuilder(len)
    var i = 0
    while i < len do
      val c = b(i) & 0xff
      if c < 0x80 then
        sb.append(c.toChar)
        i += 1
      else if c < 0xe0 then
        sb.append((((c & 0x1f) << 6) | (b(i + 1) & 0x3f)).toChar)
        i += 2
      else if c < 0xf0 then
        sb.append((((c & 0x0f) << 12) | ((b(i + 1) & 0x3f) << 6) | (b(i + 2) & 0x3f)).toChar)
        i += 3
      else
        val cp = ((c & 0x07) << 18) | ((b(i + 1) & 0x3f) << 12) | ((b(i + 2) & 0x3f) << 6) | (b(i + 3) & 0x3f)
        sb.append((0xd800 + ((cp - 0x10000) >> 10)).toChar)
        sb.append((0xdc00 + ((cp - 0x10000) & 0x3ff)).toChar)
        i += 4
    sb.toString

/** 受信した文字列。UTF-8 のまま持ち、ハッシュをシェーピングキャッシュのキーに使う (SPEC §7)。 */
final class Utf8Text private (private val data: Array[Byte], val hash: Long):
  def length: Int = data.length
  def isEmpty: Boolean = data.length == 0
  def byteAt(i: Int): Int = data(i) & 0xff
  /** 中身の写し (FFI へ渡すときに使う)。 */
  def copyTo(dst: Array[Byte], at: Int): Unit = System.arraycopy(data, 0, dst, at, data.length)
  def sameBytes(o: Utf8Text): Boolean =
    (this eq o) || (hash == o.hash && data.length == o.data.length && {
      var i = 0
      while i < data.length && data(i) == o.data(i) do i += 1
      i == data.length
    })
  override def equals(o: Any): Boolean = o match
    case t: Utf8Text => sameBytes(t)
    case _           => false
  override def hashCode: Int = (hash ^ (hash >>> 32)).toInt
  override def toString: String = Utf8.decode(data, data.length)

object Utf8Text:
  val empty: Utf8Text = Utf8Text(new Array[Byte](0), Fnv.bytes(new Array[Byte](0), 0))
  def of(s: String): Utf8Text =
    val b = Utf8.encode(s)
    Utf8Text(b, Fnv.bytes(b, b.length))
  /** 検証済みのバイト列から作る (写しを取る)。 */
  private[ir] def fromValid(src: Array[Byte], len: Int): Utf8Text =
    val b = new Array[Byte](len)
    System.arraycopy(src, 0, b, 0, len)
    Utf8Text(b, Fnv.bytes(b, len))
