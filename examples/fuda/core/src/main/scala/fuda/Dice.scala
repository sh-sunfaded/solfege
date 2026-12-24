package fuda

/** 種から決まる乱数 (SplitMix64)。同じ種なら、旅の中身も同じになる。 */
final class Dice(seed: Long):
  private var state = seed

  /** 0 以上 n 未満。 */
  def below(n: Int): Int =
    state += 0x9e3779b97f4a7c15L
    val a = (state ^ (state >>> 30)) * 0xbf58476d1ce4e5b9L
    val b = (a ^ (a >>> 27)) * 0x94d049bb133111ebL
    (((b ^ (b >>> 31)) >>> 33) % n).toInt

  def shuffle[A](xs: Vector[A]): Vector[A] =
    val a = scala.collection.mutable.ArrayBuffer.from(xs)
    for i <- a.indices.reverse do
      val j = below(i + 1)
      val t = a(i)
      a(i) = a(j)
      a(j) = t
    a.toVector
