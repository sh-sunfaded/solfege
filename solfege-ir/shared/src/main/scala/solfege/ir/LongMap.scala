package solfege.ir

/** Long → Int の開番地ハッシュ表 (boxing なし)。入れる数の上限を先に決めて使う。値は 0 以上であること。
  *
  * 安定キー → ノード番号のような、作っては捨てる表に使う。キー 0 も入れられる。
  */
final class LongMap:
  private var keys = new Array[Long](8)
  private var vals = Array.fill(8)(-1) // -1 = 空
  private var n    = 0
  /** 引いたり入れたりするときに、別のキーが入っていて読み飛ばした場所の数 (これまでの合計)。キーを選べば、いくらでも 1 か所に
    * 集められる。外から来たキーを入れる側は、これで手間を数えること。
    */
  var skipped = 0L

  def size: Int = n
  /** 用意してある場所の数。 */
  private[ir] def capacity: Int = vals.length

  /** 空にして、`room` 個まで入れられるようにする。 */
  def reset(room: Int): Unit =
    // 半分より多くは詰めない
    if vals.length < room * 2 then
      val cap = Integer.highestOneBit(room * 2 - 1) * 2
      keys = new Array[Long](cap)
      vals = new Array[Int](cap)
    java.util.Arrays.fill(vals, -1)
    n = 0

  /** 見つからなければ -1。 */
  def get(k: Long): Int = vals(place(k))

  /** まだないキーなら入れる。`reset` で決めた数を超えて入れてはならない。 */
  def add(k: Long, v: Int): Unit =
    val i = place(k)
    if vals(i) < 0 then
      keys(i) = k
      vals(i) = v
      n += 1

  /** k のある場所。なければ、入れるべき空き。空きは必ずある。 */
  private def place(k: Long): Int =
    val mask  = vals.length - 1
    val first = LongMap.mix(k).toInt & mask
    var i     = first
    while vals(i) >= 0 && keys(i) != k do i = (i + 1) & mask
    skipped += (i - first) & mask
    i

object LongMap:
  /** splitmix64 の仕上げ。連番キーでも偏らせない。 */
  def mix(x: Long): Long =
    var z = x + 0x9e3779b97f4a7c15L
    z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L
    z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL
    z ^ (z >>> 31)
