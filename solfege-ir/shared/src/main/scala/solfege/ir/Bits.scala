package solfege.ir

/** i64 で過不足なく表せる型の表現変換。
  *
  * ABI の値 (プロパティ・topic) と、リアクティブコアの数値セルの両方がこの表現を使う。
  * インスタンスは「具体クラス + inline メソッド」で書く。`summonFrom` で具体クラスのまま解決すると
  * 呼び出しが展開され、boxing も仮想呼び出しも残らない (SPEC §16、数値特化)。
  */
trait Bits[A]:
  def to(a: A): Long
  def from(b: Long): A

object Bits:
  given long: LongBits     = LongBits()
  given int: IntBits       = IntBits()
  given double: DoubleBits = DoubleBits()
  given float: FloatBits   = FloatBits()
  given bool: BoolBits     = BoolBits()

  final class LongBits extends Bits[Long]:
    inline def to(a: Long): Long   = a
    inline def from(b: Long): Long = b

  /** 符号拡張して i64 に載せる。 */
  final class IntBits extends Bits[Int]:
    inline def to(a: Int): Long   = a.toLong
    inline def from(b: Long): Int = b.toInt

  final class DoubleBits extends Bits[Double]:
    inline def to(a: Double): Long   = java.lang.Double.doubleToRawLongBits(a)
    inline def from(b: Long): Double = java.lang.Double.longBitsToDouble(b)

  /** 下位 32bit に f32 のビット列、上位は 0。 */
  final class FloatBits extends Bits[Float]:
    inline def to(a: Float): Long   = F32.pack(a)
    inline def from(b: Long): Float = F32.unpack(b)

  final class BoolBits extends Bits[Boolean]:
    inline def to(a: Boolean): Long   = if a then 1L else 0L
    inline def from(b: Long): Boolean = b != 0L

/** f32 を i64 に載せる規約 (SPEC §17: 座標は f32×2 で `x bits | y<<32`)。 */
object F32:
  inline def pack(x: Float): Long = java.lang.Float.floatToRawIntBits(x).toLong & 0xffffffffL
  inline def unpack(b: Long): Float = java.lang.Float.intBitsToFloat(b.toInt)
  inline def pack2(x: Float, y: Float): Long =
    (java.lang.Float.floatToRawIntBits(x).toLong & 0xffffffffL) |
      (java.lang.Float.floatToRawIntBits(y).toLong << 32)
  inline def x(b: Long): Float = java.lang.Float.intBitsToFloat(b.toInt)
  inline def y(b: Long): Float = java.lang.Float.intBitsToFloat((b >>> 32).toInt)
  /** 有限かつ |v| ≤ 1e6 (A10)。NaN は比較が偽になるので落ちる。 */
  inline def ok(v: Float): Boolean = v >= -Limits.MaxAbsFloat && v <= Limits.MaxAbsFloat
