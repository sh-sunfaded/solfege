package solfege.text

import scala.collection.mutable

import solfege.gfx.GlyphPages
import solfege.proof.{Proof, ProofRandom}

/** Lean で証明した関数 (`proofs/Solfege/` の Cache・Skyline・Glyphs) と、ここの実装が、同じ入力に同じ答えを出すこと。
  * 入力の作り方は `proofs/Answers/Glyphs.lean` と同じにしてある。
  */
class GlyphProofTest extends munit.FunSuite:
  import Proof.add

  /** 表の掛け算の逆。これの倍数は、どれも同じ所から探し始める。 */
  private val inverse = (1 to 6).foldLeft(0x9e3779b97f4a7c15L)((x, _) => x * (2 - 0x9e3779b97f4a7c15L * x))

  private def cacheKey(r: ProofRandom): Long =
    val k = r.below(10)
    val x = r.next()
    val i = x >>> 1
    if k < 5 then i % 3000 + 1
    else if k < 8 then (i % 200 + 1) * inverse
    else if k < 9 then (i % 40) << 41
    else x

  test("忘れてもよいものの表が、証明した関数と同じ答えを出す") {
    Proof.lines("glyphs").filter(_.startsWith("cache ")).foreach { line =>
      val seed = line.split(' ')(1).toInt
      val none = Integer.valueOf(-1)
      val c    = Cache[Integer](none, 512)
      val r    = ProofRandom(5000L + seed)
      var h     = 0L
      var found = 0
      for k <- 0 until 6000 do
        val what = r.below(1000)
        val key  = cacheKey(r)
        if what < 500 then c(key) = Integer.valueOf(k)
        else if what < 998 then
          val v = c(key)
          if !(v eq none) then found += 1
          h = add(h, v.longValue + 1)
        else c.retain(v => v % 3 > 0)
        h = add(h, c.size + c.capacity * 65536L)
      assertEquals(s"cache $seed $found ${Proof.hex(h)}", line)
    }
  }

  test("字形の絵の置き場が、証明した関数と同じ答えを出す") {
    val seen = new Array[Long](4)
    Proof.lines("glyphs").filter(_.startsWith("store ")).foreach { line =>
      val r = GlyphProof(line.split(' ')(1).toInt)
      r.run(_ => ())
      assertEquals(r.answer, line)
      seen.indices.foreach(i => seen(i) += r.seen(i))
    }
    // 空振りしていないこと: 置いた絵・空白・置けない・手間切れの、どれも起きている
    assert(seen.forall(_ > 100), seen.toList)
  }

/** `proofs/Answers/Glyphs.lean` の `glyphRun` と同じ入力を、実物の `GlyphStore` に当てる。 */
final class GlyphProof(seed: Int):
  import Proof.add

  /** フォントが多く、字形の番号も大きくて、番号で引く表がとても大きくなる種。届く絵も大きい。 */
  private val wide  = seed % 8 == 7
  private val rnd   = ProofRandom(7000L + seed)
  private val pages = GlyphPages()
  private val jobs  = mutable.ArrayDeque[(Int, Int)]()
  private val ready = mutable.ArrayDeque[(Boolean, Int, Int)]()
  // 次の `cell` で描くことになったときの、絵の大きさと、距離の絵を頼めるか
  private var width, height = 0
  private var accept        = false

  /** 大きさも、頼めるかどうかも、こちらで決めるフォント。絵を写す先が板の外でないことも確かめる。 */
  private object engine extends FontEngine:
    private var shown = (0, 0)
    def load(font: Int, data: Array[Byte], weight: Int): Either[String, FontMetrics] = Left("使わない")
    def builtin: FontMetrics = FontMetrics(0.75f, 0.25f, 0f)
    def covers(font: Int, cp: Int): Boolean = false
    def scriptOf(cp: Int): Int = 0
    def shape(font: Int, script: Int, utf8: Array[Byte], length: Int, from: Int, until: Int, ligatures: Boolean, out: GlyphBuffer): Unit = ()
    def render(font: Int, glyph: Int, size: Float, phase: Int, hinted: Boolean, out: GlyphImage): Unit =
      out.w = width
      out.h = height
      shown = (width, height)
    def requestSdf(font: Int, glyph: Int): Boolean =
      if accept then jobs += ((font, glyph))
      accept
    def takeSdf(out: SdfImage): Boolean = ready.nonEmpty && {
      val (usable, w, h) = ready.removeHead()
      val (font, glyph)  = jobs.removeHead()
      out.font = font
      out.glyph = glyph
      out.usable = usable
      out.image.w = w
      out.image.h = h
      shown = (w, h)
      true
    }
    def copy(dst: Array[Byte], at: Int, stride: Int): Unit =
      val (w, h) = shown
      assert(at >= 0 && at % stride + w <= stride && at + (h - 1) * stride + w <= dst.length, s"板の外: at $at, $w x $h")
    def close(): Unit = ()

  private val t      = GlyphStore(engine, pages)
  private var before = 0L // 手間を数え直したときの `rendered`
  private var hash   = 0L
  val seen = new Array[Int](4)

  private def pickIn(x: Long, lo: Int, hi: Int): Int = lo + ((x >>> 1) % (hi - lo)).toInt

  private def image(): Unit =
    val k = rnd.below(20)
    val a = rnd.next()
    val b = rnd.next()
    if k == 0 then
      width = 0
      height = 0
    else
      val (lo, hi) =
        if k == 1 then (0, 3)
        else
          (1, seed % 4 match
            case 0 => 20
            case 1 => 200
            case 2 => 700
            case _ => if k < 15 then 40 else 1100)
      width = pickIn(a, lo, hi)
      height = pickIn(b, lo, hi)

  /** 外から見える数を要約に足す。 */
  private def sum(): Unit =
    hash = add(hash, t.work)
    hash = add(hash, pages.count + 32 * (t.rendered - before) + 65536L * t.inFlight)
    hash = add(hash, t.evictions + 65536L * t.arrivals)
    hash = add(hash, t.missing * 4L + (if t.waiting then 1 else 0) + (if t.behind then 2 else 0))
    hash = add(hash, t.remembered)

  private def code(c: Cell): Long =
    if c eq Cell.blank then 1
    else if c eq Cell.none then 2
    else 6 + (if c.sdf then 1 else 0) + 8 * (c.page + 16 * (c.x + 1024 * (c.y + 1024 * (c.w + 1024L * c.h))))

  def run(say: String => Unit): Unit =
    for frame <- 0 until 60 do
      if rnd.below(100) == 0 then t.clear()
      ready.clear()
      for _ <- 0 until math.min(rnd.below(100), jobs.size) do
        val usable   = rnd.below(5) > 0
        val k        = rnd.below(30)
        val (lo, hi) = if wide then (600, 1100) else if k == 0 then (0, 1100) else if k < 4 then (96, 104) else (0, 52)
        ready += ((usable, pickIn(rnd.next(), lo, hi), pickIn(rnd.next(), lo, hi)))
      val better = t.collect()
      before = t.rendered
      hash = add(hash, if better then 1 else 0)
      sum()
      t.begin()
      val u = rnd.below(20)
      if u < pages.count then t.use(1 << u)
      for _ <- 0 until rnd.below(if seed % 4 == 0 then 3000 else 150) do
        val f = rnd.below(if wide then 12 else 6)
        val g = rnd.below(100)
        val i = rnd.next() >>> 1
        val glyph = (if wide && g < 50 then 65535 - i % 100 else if g == 0 then i % 65536 else if g < 40 then i % 60 else i % (if seed % 4 == 0 then 4000 else 700)).toInt
        val z     = rnd.below(10)
        val s     = if z < 6 then 64 * (8 + z) + 7 * z else if z < 8 then 2047 + z % 2 else 2048 + 64 * z
        val phase = rnd.below(4)
        image()
        accept = rnd.chance(90)
        val c = t.cell(if wide then f else if f == 0 then FontEngine.Builtin else f % 2, glyph, s / 64f, phase)
        hash = add(hash, code(c))
        sum()
        val what = if c eq Cell.blank then 1 else if !(c eq Cell.none) then 0 else if t.behind then 3 else 2
        seen(what) += 1
      say(s"$frame: 板 ${pages.count}, 空にした ${t.evictions}, 手間 ${t.work}, 描いた ${t.rendered - before}, 頼んである ${t.inFlight}, " +
        s"覚えた ${t.remembered}, 要約 ${Proof.hex(hash)}")

  def answer: String = s"store $seed ${pages.count} ${t.evictions} ${seen.mkString(" ")} ${Proof.hex(hash)}"

object GlyphProofTrace:
  /** 1 つの種について、フレームごとの様子を出す (`lake exe answers glyphs <種>` と見比べる)。 */
  def main(args: Array[String]): Unit = GlyphProof(args(0).toInt).run(println)
