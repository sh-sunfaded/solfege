package solfege.gfx

/** 字形の絵を並べる板の束 (SPEC §7)。1 枚は `Size` × `Size` で 1 画素 1 バイト。
  *
  * 画素は CPU 側にも持ち、書き換えた行だけを覚えておく。GPU へ渡す側はそこだけを送ればよい。
  */
final class GlyphPages:
  import GlyphPages.*
  private val pages = Array.fill(Max)(new Array[Byte](0))
  private val from  = new Array[Int](Max)
  private val until = new Array[Int](Max)
  private var n     = 0

  def count: Int = n
  def page(i: Int): Array[Byte] = pages(i)

  /** 空の板を足す。戻り値はその番号。`count` が `Max` 未満のときだけ呼べる。 */
  def add(): Int =
    pages(n) = new Array[Byte](Size * Size)
    from(n) = 0
    until(n) = Size
    n += 1
    n - 1

  /** 板 i を消して空にする。 */
  def wipe(i: Int): Unit =
    java.util.Arrays.fill(pages(i), 0.toByte)
    touch(i, 0, Size)

  /** 板 i の行 y0 から y1 の手前までを書き換えた。 */
  def touch(i: Int, y0: Int, y1: Int): Unit =
    from(i) = math.min(from(i), y0)
    until(i) = math.max(until(i), y1)

  /** まだ送っていない行の範囲。なければ `dirtyFrom >= dirtyUntil`。 */
  def dirtyFrom(i: Int): Int  = from(i)
  def dirtyUntil(i: Int): Int = until(i)
  def dirty: Boolean =
    var i = 0
    while i < n && from(i) >= until(i) do i += 1
    i < n

  /** 送り終えた。 */
  def clean(): Unit =
    var i = 0
    while i < n do
      from(i) = Size
      until(i) = 0
      i += 1

object GlyphPages:
  /** 板の一辺 (px)。 */
  inline val Size = 1024
  /** 板の枚数の上限。 */
  inline val Max = 16
