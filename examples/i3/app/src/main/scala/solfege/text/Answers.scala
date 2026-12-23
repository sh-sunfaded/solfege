package solfege.text

import java.nio.file.{Files, Paths}

import solfege.ir.Utf8Text
import solfege.kit.Check

/** シェーピングの既知答案 (examples/i3/answers/shaping.txt) との照合。
  *
  * 答案は `scripts/shaping_answers.py` が別の道具で作ったもの。整形の結果は外へ公開していないので、同じ package から見る。
  */
object Answers:
  private val Em = 65536f

  private final case class Glyph(font: Int, glyph: Int, at: Int, advance: Int, dx: Int, dy: Int):
    override def toString: String = s"f$font:$glyph@$at+$advance${if dx != 0 || dy != 0 then s":$dx,$dy" else ""}"

  def run(path: String, data: Map[String, Array[Byte]]): Unit =
    Check.section(s"シェーピングの既知答案 ($path)")
    val lines = String(Files.readAllBytes(Paths.get(path)), "UTF-8").split("\n").toVector.filterNot(_.startsWith("#")).map(_.stripSuffix("\r").split("\t", -1).toVector)
    val names = lines.collect { case Vector("font", name, _*) => name }
    val engine = NativeFontEngine.create().fold(e => throw IllegalStateException(e), identity)
    val fonts  = Fonts(engine)
    val shaper = Shaper(engine, fonts)
    for case Vector("font", name, _, weight, vertical, count, hash, odd) <- lines do
      val f = names.indexOf(name)
      fonts.load(f, data(name), weight.toInt).fold(e => throw IllegalStateException(e), identity)
      val m = fonts.metrics(f)
      Check(Vector(m.ascent, m.descent, m.gap).map(units) == vertical.split(",").toVector.map(_.toInt), s"$name: 上・下・行間の寸法")
      val (n, h) = every(engine, f, odd.split(" ").filter(_.nonEmpty).map(Integer.parseInt(_, 16)).toSet)
      Check(n == count.toInt && f"$h%016x" == hash, s"$name: 収録された $count 字すべての、字形の番号と送り幅")

    var i     = 0
    var cases = 0
    var plain = 0
    while i < lines.length do
      if lines(i).head == "case" then
        val Vector(_, base, mode, escaped) = lines(i): @unchecked
        val runs = lines.drop(i + 1).takeWhile(_.head == "run")
        val want = runs.flatMap(r => parse(names.indexOf(r(1)), r(4)))
        val text = unescape(escaped)
        val got  = glyphs(shaper(Utf8Text.of(text), names.indexOf(base), mode == "合字"))
        // 元の位置そのものは持っていないので、まとまりの切れ目が同じかで比べる
        val starts = want.indices.map(k => k == 0 || want(k).at != want(k - 1).at)
        val ok = got.length == want.length && got.lazyZip(want).lazyZip(starts).forall((g, w, s) => g._1.copy(at = 0) == w.copy(at = 0) && g._2 == s)
        Check.quiet(ok, s"$base ($mode) $escaped\n    答え ${want.mkString(" ")}\n    実際 ${got.map(_._1.copy(at = -1)).mkString(" ")}")
        cases += 1
        if ok && runs.forall(_(3) == "素") then plain += 1
        i += runs.length
      i += 1
    Check(cases > 40, s"文字列 $cases 件 (うち $plain 件は、フォントの表だけからも確かめた答え)")
    engine.close()

  private def units(em: Float): Int = math.round(em * Em)

  private def glyphs(s: Shaped): Vector[(Glyph, Boolean)] = (0 until s.count).toVector.map { g =>
    (Glyph(Shaped.font(s.codes(g)), Shaped.glyph(s.codes(g)), 0, units(s.advances(g)), units(s.dx(g)), units(s.dy(g))), (s.codes(g) & Shaped.Start) != 0)
  }

  private def parse(font: Int, list: String): Vector[Glyph] = list.split(" ").toVector.filter(_.nonEmpty).map { g =>
    val Array(id, rest)     = g.split("@"): @unchecked
    val Array(at, moves)    = rest.split("\\+", 2): @unchecked
    val Array(adv, shift*)  = moves.split(":"): @unchecked
    val Array(dx, dy)       = shift.headOption.getOrElse("0,0").split(","): @unchecked
    Glyph(font, id.toInt, at.toInt, adv.toInt, dx.toInt, dy.toInt)
  }

  private def unescape(s: String): String =
    """\\u\{([0-9a-f]+)\}""".r.replaceAllIn(s, m => java.util.regex.Matcher.quoteReplacement(Character.toString(Integer.parseInt(m.group(1), 16))))

  /** 収録された文字を 1 つずつ字形に直した結果のハッシュ (FNV-1a 64)。 */
  private def every(engine: FontEngine, font: Int, odd: Set[Int]): (Int, Long) =
    val buf  = GlyphBuffer()
    var hash = 0xcbf29ce484222325L
    var n    = 0
    def add(v: Int): Unit =
      var k = 0
      while k < 32 do
        hash = (hash ^ ((v >>> k) & 0xff)) * 0x100000001b3L
        k += 8
    var cp = 0x20
    while cp < 0x110000 do
      if cp == 0xd800 then cp = 0xe000
      if engine.covers(font, cp) && !odd(cp) then
        val utf8 = Character.toString(cp).getBytes("UTF-8")
        buf.count = 0
        engine.shape(font, 0x4c61746e, utf8, utf8.length, 0, utf8.length, true, buf)
        Check.quiet(buf.count == 1, f"U+$cp%04x の字形が ${buf.count} 個")
        add(cp)
        add(buf.glyphs(0))
        add(units(buf.advances(0)))
        n += 1
      cp += 1
    (n, hash)
