package solfege.ir

/** Long → Int の開番地ハッシュ表 (boxing なし)。値は 0 以上であること。
  *
  * 安定キー → ノード番号のような小さい表に使う。キー 0 も入れられる。
  */
final class LongMap(initialCapacity: Int = 16):
  private var cap  = LongMap.roundUp(initialCapacity)
  private var keys = new Array[Long](cap)
  private var vals = Array.fill(cap)(-1) // -1 = 空
  private var n    = 0

  def size: Int = n

  def clear(): Unit =
    if n > 0 then
      java.util.Arrays.fill(vals, -1)
      n = 0

  /** 見つからなければ -1。 */
  def get(k: Long): Int =
    var i = slot(k)
    while vals(i) >= 0 && keys(i) != k do i = (i + 1) & (cap - 1)
    vals(i)

  def contains(k: Long): Boolean = get(k) >= 0

  def put(k: Long, v: Int): Unit =
    if (n + 1) * 4 > cap * 3 then grow()
    var i = slot(k)
    while vals(i) >= 0 && keys(i) != k do i = (i + 1) & (cap - 1)
    if vals(i) < 0 then n += 1
    keys(i) = k
    vals(i) = v

  def remove(k: Long): Unit =
    var i = slot(k)
    while vals(i) >= 0 && keys(i) != k do i = (i + 1) & (cap - 1)
    if vals(i) >= 0 then
      n -= 1
      vals(i) = -1
      // 後続を詰め直す (墓標を置かない)
      var j = (i + 1) & (cap - 1)
      while vals(j) >= 0 do
        val kj = keys(j)
        val vj = vals(j)
        vals(j) = -1
        var t = slot(kj)
        while vals(t) >= 0 do t = (t + 1) & (cap - 1)
        keys(t) = kj
        vals(t) = vj
        j = (j + 1) & (cap - 1)

  private def slot(k: Long): Int = LongMap.mix(k).toInt & (cap - 1)

  private def grow(): Unit =
    val ok = keys
    val ov = vals
    cap *= 2
    keys = new Array[Long](cap)
    vals = Array.fill(cap)(-1)
    n = 0
    var i = 0
    while i < ov.length do
      if ov(i) >= 0 then put(ok(i), ov(i))
      i += 1

object LongMap:
  private def roundUp(n: Int): Int =
    var c = 8
    while c < n do c *= 2
    c

  /** splitmix64 の仕上げ。連番キーでも偏らせない。 */
  def mix(x: Long): Long =
    var z = x + 0x9e3779b97f4a7c15L
    z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L
    z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL
    z ^ (z >>> 31)
