package solfege.gfx

import scala.collection.mutable

import solfege.proof.{Proof, ProofRandom}

/** Lean で証明した関数 (`proofs/Solfege/Atlas.lean`) と `AtlasPool` が、同じ入力に同じ答えを出すこと。
  * 入力の作り方は `proofs/Answers/Atlas.lean` と同じにしてある。
  */
class AtlasProofTest extends munit.FunSuite:
  test("画像の置き場が、証明した関数と同じ答えを出す") {
    val seen = new Array[Int](5)
    Proof.lines("atlas").foreach { line =>
      val r = AtlasProof(line.takeWhile(_ != ' ').toInt)
      r.run(_ => ())
      assertEquals(r.answer, line)
      for i <- seen.indices do seen(i) += r.seen(i)
    }
    // 空振りしていないこと: 送る・断られる・降ろす・入らない・後に回す、のどれも起きている
    assert(seen.forall(_ > 1000), seen.toList)
  }

/** 頼まれたことを覚えておく偽の GPU。何回目の頼みを受け取るかを、始めに決めておく。 */
private final class ScriptedGfx(accepts: Int => Boolean) extends Gfx:
  /** 頼まれたことを 1 つの数にしたもの */
  val calls = mutable.ArrayBuffer.empty[Long]
  def loadAtlas(atlas: Int, image: ImageData): Either[String, Unit] =
    val ok = accepts(calls.length)
    calls += atlas + (image.rgba.length.toLong << 16) + (if ok then 1L << 48 else 0L) + (1L << 56)
    if ok then Right(()) else Left(s"gpu $atlas")
  def unloadAtlas(atlas: Int): Unit                          = calls += atlas
  def uploadGlyphs(pages: GlyphPages): Either[String, Unit]  = Right(())
  def upload(scene: Scene): Either[String, Unit]             = Right(())
  def draw(scene: Scene, w: Int, h: Int): Either[String, Int] = Right(0)
  def close(): Unit                                          = ()

final class AtlasProof(seed: Int):
  import Proof.add

  private val images = Array(6, 40, 256)(seed % 3)
  private val budget = Array(400, 900, 4000, 20000)(seed / 3 % 4)
  private val refuse = Array(0, 3, 30, 100)(seed / 12 % 4)
  private val gpu    = ScriptedGfx(k => (Proof.mix(seed * 1000003L + k) >>> 1) % 100 >= refuse)
  private val pool   = AtlasPool(gpu, budget)
  private val sizes  = new Array[Int](AtlasPool.Slots) // 登録してあるものの大きさ
  private val scene  = Scene()
  private val rnd    = ProofRandom(21000L + seed)
  private var hash   = 0L
  /** 受け取られた・受け取られなかった・降ろした・上限を超えた画面・後回しにした画像の数 */
  val seen = new Array[Int](5)

  private def pick(xs: Int*): Int = xs(rnd.below(xs.length))
  private def side(): Int = if rnd.chance(95) then 1 + rnd.below(12) else pick(0, -1, 1, 4, 65536, 1 << 30, Int.MaxValue, Int.MinValue)

  private def length(w: Int, h: Int): Int =
    val n = if 0 <= w * h * 4 && w * h * 4 <= 4000 then w * h * 4 else 0
    if rnd.chance(95) then n else math.max(0, n + pick(-4, -1, 1, 4))

  private def register(atlas: Int): Int =
    val w   = side()
    val h   = side()
    val len = length(w, h)
    val ok  = pool.register(atlas, ImageData(w, h, new Array[Byte](len))).isRight
    if ok then sizes(atlas) = len
    if ok then 1 else 0

  private def prepare(from: Int): Int =
    val used = mutable.BitSet.empty
    scene.begin(100, 100)
    for _ <- 0 until rnd.below(if rnd.chance(80) then 12 else 300) do
      val kind = if rnd.below(10) == 0 then Scene.KindText else Scene.KindShape
      val t    = if rnd.chance(95) then rnd.below(images) else pick(-1, -5, 256, 1000, Int.MaxValue, Int.MinValue)
      // 重ねて置く。続けて同じ画像を使うもののほかは、別々のバッチになる
      scene.put(scene.open(kind, t, 0f, 0f, 10f, 10f), 0f, 0f, 10f, 10f, 0f, 0f, 0f, 0f, 0, 0, 0f, 0f, 0f, 0f)
      if kind == Scene.KindShape && t >= 0 && t < AtlasPool.Slots then used += t
    scene.finish()
    val e     = pool.prepare(scene)
    val tried = gpu.calls.drop(from).filter(_ >= (1L << 56)).map(c => (c & 0xffff).toInt).toSet
    seen(4) += used.count(i => sizes(i) > 0 && !pool.isResident(i) && !tried(i) && pool.usedBytes + sizes(i) <= budget)
    e match
      case Right(_)           => 2
      case Left(s"gpu $i")    => 2000 + i.toInt
      case Left(s"$_、アトラス $i を描けません") =>
        seen(3) += 1
        1000 + i.toInt
      case Left(other)        => throw new AssertionError(other)

  def run(say: String => Unit): Unit =
    for k <- 0 until images + 200 do
      val from = gpu.calls.length
      val answer =
        if k < images then register(k)
        else if rnd.chance(10) then register(if rnd.chance(90) then rnd.below(images) else pick(-1, 255, 256, Int.MaxValue, Int.MinValue))
        else prepare(from)
      hash = add(hash, answer)
      for c <- gpu.calls.drop(from) do
        hash = add(hash, c)
        seen(if c < (1L << 56) then 2 else if (c & (1L << 48)) != 0 then 0 else 1) += 1
      hash = add(hash, pool.usedBytes)
      for w <- 0 until 4 do hash = add(hash, (0 until 64).foldLeft(0L)((bits, i) => if pool.isResident(w * 64 + i) then bits | (1L << i) else bits))
      say(s"$k: GPU の ${pool.usedBytes} バイト、数 #${seen.mkString("[", ", ", "]")}, 要約 ${Proof.hex(hash)}")

  def answer: String = s"$seed ${seen.mkString(" ")} ${Proof.hex(hash)}"

object AtlasProof:
  /** 1 つの種について、1 回ごとの様子を出す (`lake exe answers atlas <種>` と見比べる)。 */
  def main(args: Array[String]): Unit = AtlasProof(args(0).toInt).run(println)
