package solfege.kit

import java.nio.file.{Files, Path, Paths}

import solfege.host.*

/** 検査の結果を数えて、最後に終了コードへ変える。 */
object Check:
  private var passed = 0
  private var failures = Vector.empty[String]
  def section(t: String): Unit = println(s"\n## $t")
  def apply(ok: Boolean, what: String): Unit =
    println(s"CHECK ${if ok then "PASS" else "FAIL"} $what")
    if ok then passed += 1 else failures = failures :+ what
  /** 何度も確かめるもの。合格なら黙って進む。 */
  def quiet(ok: Boolean, what: => String): Unit = if !ok then apply(false, what)
  /** 時間のしきい値。`SOLFEGE_PERF=report` なら結果を書くだけで不合格にしない (他の仕事と相乗りする CI の計測は当てにならないため)。 */
  def perf(ok: Boolean, what: String): Unit =
    if ok || !reportOnly then apply(ok, what) else println(s"CHECK 参考 $what (しきい値を超えたが、この環境では判定しない)")
  private val reportOnly = sys.env.get("SOLFEGE_PERF").contains("report")
  /** 続けられない失敗。 */
  def must[A](r: Result[SolfegeError, A], what: String): A = r match
    case Right(a) => a
    case Left(e) =>
      println(s"FATAL $what: ${e.message}")
      sys.exit(2)
  def finish(): Nothing =
    println(s"\n結果: 合格 $passed / 不合格 ${failures.size}")
    failures.foreach(f => println(s"  FAIL $f"))
    sys.exit(if failures.isEmpty then 0 else 1)

/** 計測値の集まり。 */
final class Samples(name: String, capacity: Int):
  private val xs = new Array[Long](capacity)
  private var n = 0
  def add(v: Long): Unit =
    if n < capacity then
      xs(n) = v
      n += 1
  private lazy val sorted: Array[Long] = java.util.Arrays.copyOf(xs, n).sorted
  /** 分位点 (nearest-rank)。 */
  def pct(p: Double): Long = sorted(math.min(n - 1, math.max(0, math.ceil(p / 100.0 * n).toInt - 1)))
  def max: Long = sorted(n - 1)
  def line: String =
    f"$name%-28s p50 ${pct(50) / 1e6}%.4f  p90 ${pct(90) / 1e6}%.4f  p99 ${pct(99) / 1e6}%.4f  p99.9 ${pct(99.9) / 1e6}%.4f  最大 ${max / 1e6}%.4f ms  (n=$n)"

object Memory:
  /** 使っているメモリ (KiB)。使い終わったものを片付けてから測る。
    *
    * ゲーム側の GC (Boehm) は、空いた所を、GC が 7 回ほど回る間だれも触らなければ OS に返す。いつ返すかは決まっていないので、
    * そこまで進めておかないと、起動のときに使い終わった数 MB (読み込んだ `.cwasm` など) が、途中で「減った」ように見える。
    */
  def usedKiB(): Long =
    for _ <- 1 to 10 do System.gc()
    Clock.memoryKiB()

object Io:
  def read(path: String): Array[Byte] = Files.readAllBytes(Paths.get(path))
  def write(path: String, b: Array[Byte]): Unit =
    val p = Paths.get(path)
    Option(p.getParent).foreach(d => Files.createDirectories(d))
    val _ = Files.write(p, b)

/** `--name value` と `--flag` の引数。 */
final class Args(raw: Array[String]):
  private val (named, rest) =
    val m = scala.collection.mutable.Map.empty[String, String]
    val r = Vector.newBuilder[String]
    var i = 0
    while i < raw.length do
      if raw(i).startsWith("--") then
        if i + 1 < raw.length && !raw(i + 1).startsWith("--") then
          m(raw(i).drop(2)) = raw(i + 1)
          i += 1
        else m(raw(i).drop(2)) = "true"
      else r += raw(i)
      i += 1
    (m.toMap, r.result())
  def positional: Vector[String] = rest
  def get(k: String): Option[String] = named.get(k)
  def int(k: String, default: Int): Int = named.get(k).flatMap(_.toIntOption).getOrElse(default)
  def flag(k: String): Boolean = named.contains(k)
