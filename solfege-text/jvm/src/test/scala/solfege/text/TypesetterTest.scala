package solfege.text

import org.scalacheck.Gen
import org.scalacheck.Prop.forAll
import solfege.ir.{TextAlign, TextOverflow, TextWrap, Utf8Text}

class TypesetterTest extends munit.ScalaCheckSuite:
  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(1000)

  private val engine = FakeEngine()
  private val fonts  = Fonts(engine)
  assertEquals(fonts.load(0, "all".getBytes("UTF-8"), 400), Right(()))
  private val shaper = Shaper(engine, fonts)
  private val setter = Typesetter()
  private val dots   = shaper(Utf8Text.of("…"), 0, true)

  private def compose(s: String, width: Float, style: TextStyle = TextStyle(size = 10f)): TextBlock =
    setter.compose(shaper(Utf8Text.of(s), 0, style.letterSpacing == 0f), style, fonts.metrics(0), width, dots)
  private def lines(b: TextBlock): List[String] =
    b.lines.toList.map(l => (l.first until l.until).map(g => Character.toString(Shaped.glyph(b.codes(g)))).mkString)

  // 全角 10px、半角 5px
  test("和文は文字ごと、欧文は単語ごとに折り返す") {
    assertEquals(lines(compose("あいうえおかきくけこ", 40f)), List("あいうえ", "おかきく", "けこ"))
    assertEquals(lines(compose("the quick brown fox", 50f)), List("the quick", "brown fox"))
    assertEquals(lines(compose("HPが100回復した", 40f)), List("HPが100", "回復した"))
  }

  test("行末の空白は幅に数えず、段落の先頭の空白は残す") {
    val b = compose("the quick brown fox", 45f)
    assertEquals(lines(b), List("the quick", "brown fox"))
    assertEquals(b.lines.toList.map(_.width), List(45f, 45f))
    assertEquals(lines(compose("　はじめに", 30f)), List("　はじ", "めに"))
  }

  test("禁則に当たる文字は、前の文字ごと次の行へ送る") {
    assertEquals(lines(compose("あいうえ。おか", 40f)), List("あいう", "え。おか"))
    assertEquals(lines(compose("あいう「えお」", 40f)), List("あいう", "「えお」"))
    assertEquals(lines(compose("行くぞ……さあ", 40f)), List("行く", "ぞ……さ", "あ"))
  }

  test("分けてよい所がなければ、入るところまでで切る") {
    assertEquals(lines(compose("abcdefghij", 20f)), List("abcd", "efgh", "ij"))
    assertEquals(lines(compose("あ abcdefgh", 20f)), List("あ", "abcd", "efgh"))
    // 1 文字も入らない幅でも、1 行に 1 文字は置く
    assertEquals(lines(compose("漢字", 3f)), List("漢", "字"))
    assertEquals(lines(compose("漢字", 0f)), List("漢", "字"))
  }

  test("改行は必ず守り、空の行も高さを持つ") {
    val b = compose("a\n\nb\n", Float.PositiveInfinity)
    assertEquals(lines(b), List("a", "", "b", ""))
    assertEquals(b.height, 4 * 13f)
    assertEquals(compose("", 100f).height, 13f)
  }

  test("行の高さとベースラインは整数の px に載る") {
    // ascent 0.8, descent 0.2, gap 0.25
    val b = compose("あ\nい", 100f)
    assertEquals(b.lines.toList.map(_.baseline), List(10, 23))
    val c = compose("あ\nい\nう", 100f, TextStyle(size = 10f, lineHeight = 14.4f))
    assertEquals(c.lines.toList.map(_.baseline), List(2, 17, 31).map(_ + 8))
    assertEquals(c.height, 14.4f * 3)
  }

  test("行数の上限を超えた分は出さない。省略記号を付けるときは、入るところまで削る") {
    val clip = TextStyle(size = 10f, maxLines = 2)
    assertEquals(lines(compose("あいうえおかきくけこ", 40f, clip)), List("あいうえ", "おかきく"))
    val dot = clip.copy(overflow = TextOverflow.Ellipsis)
    assertEquals(lines(compose("あいうえおかきくけこ", 40f, dot)), List("あいうえ", "おかき…"))
    assertEquals(lines(compose("あいうえおかき", 40f, dot)), List("あいうえ", "おかき"))
    assertEquals(lines(compose("あい\nうえ\nお", 40f, dot)), List("あい", "うえ…"))
    assertEquals(lines(compose("ab cd ef", 25f, dot.copy(maxLines = 1))), List("ab…"))
    // 省略記号さえ入らない幅
    assertEquals(lines(compose("あいう", 5f, dot.copy(maxLines = 1))), List("…"))
  }

  test("折り返さない設定では、幅を超えた行だけを省略する") {
    val s = TextStyle(size = 10f, wrap = TextWrap.NoWrap, overflow = TextOverflow.Ellipsis)
    assertEquals(lines(compose("あいうえお\nかき", 40f, s)), List("あいう…", "かき"))
    assertEquals(lines(compose("あいうえ", 40f, s)), List("あいうえ"))
    assertEquals(lines(compose("あいうえお", 40f, s.copy(overflow = TextOverflow.Clip))), List("あいうえお"))
  }

  test("字間は文字の間にだけ入る") {
    val b = compose("あいう", Float.PositiveInfinity, TextStyle(size = 10f, letterSpacing = 2f))
    assertEquals(b.width, 34f)
    assertEquals(b.xs.toList, List(0f, 12f, 24f))
    assertEquals(lines(compose("あいう", 34f, b.style)), List("あいう"))
    assertEquals(lines(compose("あいう", 33f, b.style)), List("あい", "う"))
    // 結合文字の前には入れない
    val c = compose("か\u3099き", Float.PositiveInfinity, b.style)
    assertEquals(c.xs.toList, List(0f, 10f, 12f))
    val e = compose("あいうえ", 34f, b.style.copy(overflow = TextOverflow.Ellipsis, maxLines = 1))
    assertEquals(lines(e), List("あい…"))
    assertEquals(e.width, 34f)
  }

  // ---- でたらめな文字列 ----
  private val piece = Gen.oneOf("あ", "漢", "ア", "、", "。", "「", "」", "ー", "…", " ", "　", "a", "bc", "def", "12", "!", "\n", "か\u3099", "fi")
  private val source = Gen.listOf(piece).map(_.mkString)
  private val style =
    for
      size  <- Gen.oneOf(10f, 13f, 16.5f)
      gap   <- Gen.oneOf(0f, 0f, 1.5f, -1f)
      max   <- Gen.oneOf(0, 0, 1, 2, 3)
      wrap  <- Gen.oneOf(TextWrap.Wrap, TextWrap.Wrap, TextWrap.NoWrap)
      over  <- Gen.oneOf(TextOverflow.Clip, TextOverflow.Ellipsis)
    yield TextStyle(size = size, letterSpacing = gap, maxLines = max, wrap = wrap, overflow = over, align = TextAlign.Start)
  private val width = Gen.oneOf(Gen.chooseNum(0f, 200f), Gen.const(Float.PositiveInfinity))

  private def glyphs(b: TextBlock) = b.lines.toList.map(l => (l.first until l.until).toList.map(g => Shaped.glyph(b.codes(g))))
  private def shape(b: TextBlock) =
    (glyphs(b), b.lines.toList.map(l => (b.xs.slice(l.first, l.until).toList, l.width, l.baseline)), b.width, b.height)

  property("上限がなければ、空白のほかの文字は順番どおりに全部出る") {
    forAll(source, style, width) { (s, st, w) =>
      val b = compose(s, w, st.copy(maxLines = 0, overflow = TextOverflow.Clip))
      val shaped = shaper(Utf8Text.of(s), 0, st.letterSpacing == 0f)
      val want = shaped.codes.toList.map(Shaped.glyph(_)).filter(g => !Chars.isSpace(g))
      assertEquals(glyphs(b).flatten.filter(g => !Chars.isSpace(g)), want)
    }
  }

  property("行は幅に収まる。収まらないのは 1 文字も入らないときだけ") {
    forAll(source, style, width) { (s, st, w) =>
      val b = compose(s, w, st.copy(wrap = TextWrap.Wrap))
      b.lines.foreach { l =>
        val clusters = (l.first until l.until).count(g => Shaped.glyph(b.codes(g)) != 0x3099)
        assert(l.width <= w + 0.1f || clusters <= 1, s"$l ${l.width} > $w")
      }
      assert(st.maxLines == 0 || b.lines.length <= st.maxLines)
    }
  }

  property("折り返しは、行ごとに入るだけ入れたものと同じ") {
    // 別の書き方: 行頭から 1 文字ずつ増やしながら、分けてよい所のうち幅に収まる最後のものを探す
    def naive(s: Shaped, a: Int, b: Int, size: Float, gap: Float, w: Float): List[(Int, Int)] =
      val starts = (a until b).filter(g => (s.codes(g) & Shaped.Start) != 0).toList :+ b
      def inkEnd(from: Int, to: Int): Int =
        starts.sliding(2).collect { case List(x, y) if x >= from && y <= to && (s.codes(x) & Shaped.Space) == 0 => y }.toList.lastOption.getOrElse(from)
      def wide(from: Int, to: Int): Float =
        val n = starts.count(g => g > from && g < to)
        (from until to).map(s.advances(_)).sum * size + n * gap
      def go(from: Int): List[(Int, Int)] =
        val fits = starts.filter(_ > from).takeWhile { to =>
          // 途中の分け目で一度でもはみ出したら、その先は見ない
          starts.filter(x => x > from && x <= to).forall(x => wide(from, inkEnd(from, x)) <= w + Typesetter.Slack || inkEnd(from, x) == from)
        }
        if from == b || fits.lastOption.contains(b) then List((from, inkEnd(from, b)))
        else
          // 1 文字も入らなくても 1 文字は置く。後ろに続く空白はその行に付く
          val first = starts.find(g => g > from && (g == b || (s.codes(g) & Shaped.Space) == 0)).getOrElse(b)
          val soft  = fits.filter(g => (s.codes(g) & Shaped.Break) != 0)
          val cut   = soft.lastOption.orElse(fits.lastOption).getOrElse(first)
          (from, inkEnd(from, cut)) :: (if cut == b then Nil else go(cut))
      go(a)
    forAll(source, Gen.oneOf(0f, 1.5f), Gen.chooseNum(5f, 120f)) { (s, gap, w) =>
      val st     = TextStyle(size = 10f, letterSpacing = gap)
      val shaped = shaper(Utf8Text.of(s), 0, gap == 0f)
      val b      = compose(s, w, st)
      val want   = shaped.ends.toList.zip(0 :: shaped.ends.toList).flatMap((end, start) => naive(shaped, start, end, 10f, gap, w))
      assertEquals(lines(b), want.map((x, y) => (x until y).map(g => Character.toString(Shaped.glyph(shaped.codes(g)))).mkString))
    }
  }

  property("fits が真の幅なら、組み直しても同じ") {
    forAll(source, style, width, Gen.chooseNum(0f, 1f), Gen.chooseNum(0f, 60f)) { (s, st, w, t, extra) =>
      val b = compose(s, w, st)
      val wider = if b.widest.isInfinite then b.width + extra else b.width + (b.widest - b.width) * t
      List(b.width, wider, w).filter(b.fits(_)).foreach(v => assertEquals(shape(compose(s, v, st)), shape(b), s"幅 $w → $v"))
    }
  }

  property("測った幅で組み直しても、行は変わらない") {
    forAll(source, style, width) { (s, st, w) =>
      val b = compose(s, w, st)
      val v = math.ceil(b.width - Typesetter.Slack).toFloat
      if v <= w then assertEquals(shape(compose(s, v, st)), shape(b))
    }
  }
