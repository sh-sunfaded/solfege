package solfege.gfx

import solfege.proof.{Proof, ProofRandom}

/** Lean で証明した関数 (`proofs/Solfege/Scene.lean`) と `Scene` が、同じ入力に同じ答えを出すこと。
  * 入力の作り方は `proofs/Answers/Scene.lean` と同じにしてある。
  */
class SceneProofTest extends munit.FunSuite:
  test("描く図形の組み立てが、証明した関数と同じ答えを出す") {
    val cut = new Array[Int](4)
    Proof.lines("scene").foreach { line =>
      val seed = line.takeWhile(_ != ' ').toInt
      val r = SceneProof(seed)
      r.run(_ => ())
      assertEquals(r.answer, line)
      cut(seed % 4) += r.cut
    }
    // 空振りしていないこと: 図形の数・描画命令の数・塗る量の、どの上限にも届いている
    assert(cut(0) == 0 && cut.tail.forall(_ > 100), cut.toList)
  }

/** 1/4 px を 1 とする矩形 */
private final case class Quarters(x0: Int, y0: Int, x1: Int, y1: Int)

final class SceneProof(seed: Int):
  import Proof.add

  private val s = seed % 4 match
    case 0 => Scene()
    case 1 => Scene(maxShapes = 60)
    case 2 => Scene(maxShapes = 100000, maxDraws = 12)
    case _ => Scene(maxShapes = 100000, maxCover = 2)
  private val rnd  = ProofRandom(9000L + seed)
  private var hash = 0L
  private var shapes, draws = 0
  var cut = 0

  private def side(): Int =
    val i = rnd.below(10)
    if seed % 4 == 3 then 990 + i else SceneProof.sides(i)

  private def rect(w: Int, h: Int): Quarters =
    val k = rnd.below(if seed % 4 == 3 then 4 else 16)
    val x = rnd.below(4 * w + 160) - 80
    val y = rnd.below(4 * h + 160) - 80
    val a = rnd.below(200)
    val b = rnd.below(200)
    k match
      case 0 => Quarters(-a, -b, 3990 - b, 3990 - a)
      case 1 => Quarters(-20, y, 4 * w + 20 - a, y + b)
      case 2 => Quarters(x, -20, x + b, 4 * h + 20 - a)
      case _ => Quarters(x, y, x + a, y + b)

  private def frame(): Unit =
    val w = side()
    val h = side()
    s.begin(w, h)
    var depth = 0
    for _ <- 0 until rnd.below(600) do
      val what = rnd.below(20)
      if what < 2 then
        val r = rect(w, h)
        s.pushClip(r.x0 / 4f, r.y0 / 4f, r.x1 / 4f, r.y1 / 4f)
        depth += 1
      else if what < 4 && depth > 0 then
        s.popClip()
        depth -= 1
      else
        val kind    = rnd.below(2)
        val texture = rnd.below(5)
        val r       = rect(w, h)
        val parts   = Vector.fill(rnd.below(4))((rect(w, h), rnd.next()))
        if s.visible(r.x0 / 4f, r.y0 / 4f, r.x1 / 4f, r.y1 / 4f) then
          val b = s.open(kind, texture - 1, r.x0 / 4f, r.y0 / 4f, r.x1 / 4f, r.y1 / 4f)
          for (p, c) <- parts do
            s.put(b, p.x0 / 4f, p.y0 / 4f, (p.x1 - p.x0) / 4f, (p.y1 - p.y0) / 4f, 0f, 0f, 0f, 0f, c.toInt, (c >>> 32).toInt, 0f, 0f, 0f, 0f)
    s.finish()
    hash = add(hash, s.count + (s.batchCount.toLong << 32))
    hash = add(hash, (s.cover * 16).toLong * 2 + (if s.truncated then 1 else 0))
    for b <- 0 until s.batchCount do
      val t = b * Scene.BatchWords
      hash = add(hash, s.batches(t))
      hash = add(hash, s.batches(t + 1))
      hash = add(hash, s.batches(t + 2) + (s.batches(t + 3).toLong << 32))
      for k <- 4 until 8 do hash = add(hash, s.batches(t + k))
    for i <- 0 until s.count do
      val (x, y, w, h) = s.rectAt(i)
      for v <- Array(x, y, x + w, y + h) do hash = add(hash, (v * 4).toLong)
      hash = add(hash, (s.fillAt(i) & 0xffffffffL) | (s.borderAt(i).toLong << 32))
    shapes += s.count
    draws += s.batchCount
    if s.truncated then cut += 1

  def run(say: String => Unit): Unit =
    for k <- 0 until 120 do
      frame()
      say(s"$k: ${s.surfaceWidth} x ${s.surfaceHeight}, 図形 ${s.count}, 描画命令 ${s.batchCount}, 塗った量 ${(s.cover * 16).toLong}, 打ち切り ${s.truncated}, " +
        s"要約 ${Proof.hex(hash)}")

  def answer: String = s"$seed $shapes $draws $cut ${Proof.hex(hash)}"

object SceneProof:
  private val sides = Array(0, 1, 7, 63, 64, 100, 641, 1000, 1920, 16384)
  /** 1 つの種について、フレームごとの様子を出す (`lake exe answers scene <種>` と見比べる)。 */
  def main(args: Array[String]): Unit = SceneProof(args(0).toInt).run(println)
