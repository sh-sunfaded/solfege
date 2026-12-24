package solfege.text

import solfege.ir.Utf8Text

class ShaperTest extends munit.FunSuite:
  private def bytes(s: String) = s.getBytes("UTF-8")
  private class Rig(names: String*):
    val engine = FakeEngine()
    val fonts  = Fonts(engine)
    names.zipWithIndex.foreach((n, i) => assertEquals(fonts.load(i, bytes(n), 400), Right(())))
    val shaper = Shaper(engine, fonts)
    def apply(s: String, font: Int = 0, ligatures: Boolean = true): Shaped = shaper(Utf8Text.of(s), fonts.resolve(font), ligatures)
    def runs(s: String, font: Int = 0): List[(Int, String, String)] =
      engine.runs.clear()
      val _ = apply(s, font)
      engine.runs.toList

  test("指定のフォントになければ登録順に探し、どこにもなければ指定のフォントに任せる") {
    val r = Rig("ascii", "kana", "all")
    assertEquals(r.runs("HPかな漢字"), List((0, "Latn", "HP"), (1, "Hira", "かな"), (2, "Hira", "漢字")))
    val s = Rig("ascii", "kana")
    assertEquals(s.runs("a漢b"), List((0, "Latn", "a"), (0, "Hira", "漢"), (0, "Latn", "b")))
  }

  test("読み込んでいないフォントは、登録がいちばん早いものか内蔵フォントで代わりにする") {
    val r = Rig()
    assertEquals(r.runs("HP", font = 3), List((FontEngine.Builtin, "Latn", "HP")))
    assertEquals(r.fonts.load(2, bytes("all"), 400), Right(()))
    assertEquals(r.runs("MP", font = 3), List((2, "Latn", "MP")))
    assertEquals(r.runs("LV", font = FontEngine.Builtin), List((FontEngine.Builtin, "Latn", "LV")))
  }

  test("漢字と仮名は 1 つにまとめ、欧文とは分ける。記号や数字は隣に合わせる") {
    val r = Rig("all")
    assertEquals(r.runs("「攻撃」が100上がった！"), List((0, "Hira", "「攻撃」が100上がった！")))
    assertEquals(r.runs("123"), List((0, "Latn", "123")))
    assertEquals(r.runs("…？"), List((0, "Latn", "…？")))
    assertEquals(r.runs("Lv.5 勇者"), List((0, "Latn", "Lv.5 "), (0, "Hira", "勇者")))
    assertEquals(r.runs("한글と"), List((0, "Hang", "한글"), (0, "Hira", "と")))
  }

  test("結合文字と異体字セレクタは、前の文字と同じフォントで扱う") {
    // 指定のフォントは仮名だけで、異体字セレクタの字形を持たない
    val r = Rig("kana", "all")
    assertEquals(r.runs("か\u3099\udb40\udd00き"), List((0, "Hira", "か\u3099\udb40\udd00き")))
    val s = r("か\u3099き")
    assertEquals(s.codes.toList.map(_ & (Shaped.Start | Shaped.Break | Shaped.Space)), List(Shaped.Start, 0, Shaped.Start | Shaped.Break))
  }

  test("付いて働く文字が別のまとまりになっても、行を分けてよいかは、付いている先の文字で決まる") {
    val r = Rig("all")
    r.engine.loose = true
    /** 分けてよい所に | を入れる。 */
    def cut(s: String): String =
      r(s).codes.map(c => (if (c & Shaped.Break) != 0 then "|" else "") + Character.toString(Shaped.glyph(c))).mkString
    assertEquals(cut("葛\u00ad\u200e\u00ad城"), "葛\u00ad\u200e\u00ad|城")
    assertEquals(cut("「\u00ad\u00ad葛"), "「\u00ad\u00ad葛")
    assertEquals(cut("漢\u00ad\u2060字"), "漢\u00ad\u2060字")
    assertEquals(cut("a\u00ad\u00adb c"), "a\u00ad\u00adb |c")
    // 段落の先頭から付いて働く文字ばかりなら、先頭の文字で決まる
    assertEquals(cut("\u00ad\u00ada"), "\u00ad\u00ada")
    assertEquals(cut("漢\n\u00ad\u00ada"), "漢\u00ad\u00ada")
  }

  test("飛ばされる文字が続きすぎたら、そこで区切って字形に直す") {
    val r = Rig("all")
    val most = Shaper.MaxIgnored
    for c <- List("\u00ad", "\r", "\u200d", "\ufe0f", "\udb40\udd00") do
      assertEquals(r.runs("あ" + c * most + "い").map(_._3), List("あ" + c * most + "い"))
      assertEquals(r.runs("あ" + c * (most * 2 + 1) + "い").map(_._3), List("あ" + c * most, c * most, c + "い"))
      // 途中で切れれば数え直す
      assertEquals(r.runs((c * most + "a") * 3).map(_._3), List((c * most + "a") * 3))
    // 区切っても、字形の並びは変わらない
    val s = "a" + "\u00ad" * 200 + "b"
    assertEquals(r(s).codes.toList.map(Shaped.glyph(_)), s.map(_.toInt).toList)
  }

  test("改行で段落に分ける") {
    val r = Rig("all")
    assertEquals(r("ab\n\n漢").ends.toList, List(2, 2, 3))
    assertEquals(r("").ends.toList, List(0))
    assertEquals(r("a\n").ends.toList, List(1, 1))
    assertEquals(r("\n").ends.toList, List(0, 0))
  }

  test("合字は 1 つのまとまりになり、字間があるときは使わない") {
    val r = Rig("all")
    assertEquals(r("fix").codes.toList.map(Shaped.glyph(_)), List(0xfb01, 'x'.toInt))
    assertEquals(r("fix", ligatures = false).codes.toList.map(Shaped.glyph(_)), "fix".map(_.toInt).toList)
  }

  test("同じ文字列は 1 度だけ字形に直す。中身が違えばハッシュが同じでも別のもの") {
    val r = Rig("all")
    val a = r("こんにちは")
    assert(r("こんにちは") eq a)
    assertEquals(r.shaper.shaped, 1L)
    val _ = r("こんにちは", ligatures = false)
    assertEquals(r.shaper.shaped, 2L)
    r.shaper.clear()
    assert(!(r("こんにちは") eq a))
  }

  test("覚えるのは 2 世代まで。使い続けているものは残る") {
    val r = Rig("all")
    val hot = r("いつも使う")
    for i <- 0 until 5000 do
      val _ = r(s"値 $i")
      if i % 100 == 0 then assert(r("いつも使う") eq hot, i.toString)
    val before = r.shaper.shaped
    val _ = r("値 0")
    assertEquals(r.shaper.shaped, before + 1)
  }

  test("覚えておく量は、字形にならない文字ばかりでも、大きさで決まる") {
    val r = Rig("all")
    // 改行は字形にならないが、段落の数だけ場所を取る。1 つが 0.3 MB あまり
    for i <- 0 until 300 do
      val s = r(s"$i" + "\n" * 65_000)
      assert(s.count <= 3 && s.bytes > 300_000)
      assert(r.shaper.kept <= 2L * (Shaper.MaxBytes + s.bytes), r.shaper.kept.toString)
    // 短いものなら、数の上限まで覚えている
    for i <- 0 until 1000 do r(s"短い $i"): Unit
    val before = r.shaper.shaped
    for i <- 0 until 1000 do r(s"短い $i"): Unit
    assertEquals(r.shaper.shaped, before)
  }

  test("ハッシュが 1 か所に集まる文字列ばかりでも、違うものを返さない") {
    val r = Rig("all")
    // 表は、キーに定数を掛けた上位の桁で場所を決める。同じ場所から始まる文字列を探して集める (2048 個の場所のうちの 1 つ)
    def slot(s: String): Long = ((Utf8Text.of(s).hash * 31 + 1) * 0x9e3779b97f4a7c15L) >>> 53
    val crowd = Iterator.from(0).map(i => i.toString).filter(slot(_) == 7L).take(400).toVector
    for _ <- 0 until 2; s <- crowd do
      assertEquals(r(s).codes.toList.map(Shaped.glyph(_)), s.map(_.toInt).toList)
    // 直前に使ったものは残っている
    val before = r.shaper.shaped
    val last = r(crowd.last)
    assert(r(crowd.last) eq last)
    assertEquals(r.shaper.shaped, before)
  }

  test("壊れたフォントは断り、前のフォントを使い続ける") {
    val r = Rig("all")
    assertEquals(r.fonts.load(0, bytes("bad"), 400), Left("読めません"))
    assertEquals(r.runs("漢"), List((0, "Hira", "漢")))
    assert(r.fonts.load(0, new Array[Byte](0), 400).isLeft)
    assert(r.fonts.load(256, bytes("all"), 400).isLeft)
    assert(r.fonts.load(-1, bytes("all"), 400).isLeft)
  }
