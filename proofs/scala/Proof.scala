package solfege.proof

import java.nio.file.{Files, Path}

/** `proofs/Answers` (Lean) と同じ乱数。引き方を変えるときは、両方を直すこと。
  *
  * 証明した関数と実装を突き合わせる試験 (`*ProofTest`) が、どのモジュールからも使う。
  */
final class ProofRandom(seed: Long):
  private var s = Proof.mix(seed)
  def next(): Long =
    val r = Proof.mix(s)
    s += 0x9e3779b97f4a7c15L
    r
  def below(n: Int): Int = ((next() >>> 1) % n).toInt
  def chance(percent: Int): Boolean = below(100) < percent
  def pick(xs: Array[Long]): Long = xs(below(xs.length))

object Proof:
  /** splitmix64 の仕上げ */
  def mix(x: Long): Long =
    var z = x + 0x9e3779b97f4a7c15L
    z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L
    z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL
    z ^ (z >>> 31)

  /** 要約に 1 語を足す。 */
  def add(h: Long, x: Long): Long = mix(h ^ x)

  def hex(x: Long): String = String.format("%016x", Long.box(x))

  /** 答えのファイル `proofs/expected/<name>.txt` (見出しを除いた行)。`scripts/run-proofs.sh` が書き出す。 */
  def lines(name: String): Vector[String] =
    val file = Iterator.iterate(Path.of("").toAbsolutePath)(_.getParent).takeWhile(_ != null).map(_.resolve(s"proofs/expected/$name.txt")).find(Files.exists(_))
    val path = file.getOrElse(throw new AssertionError(s"proofs/expected/$name.txt が見つからない"))
    Files.readString(path).linesIterator.filterNot(_.startsWith("#")).toVector
