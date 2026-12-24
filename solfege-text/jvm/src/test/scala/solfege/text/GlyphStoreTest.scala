package solfege.text

import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink
import solfege.gfx.GlyphPages

class GlyphStoreTest extends munit.ScalaCheckSuite:
  private class Rig:
    val engine = FakeEngine()
    val pages  = GlyphPages()
    val store  = GlyphStore(engine, pages)
    assertEquals(engine.load(0, "all".getBytes("UTF-8"), 400).isRight, true)
    store.begin()
    def cell(ch: Char, size: Float = 16f, phase: Int = 0): Cell = store.cell(0, ch.toInt, size, phase)
    /** glyphs を 1 つの画面に描く。1 フレームで描ききれなければ、次のフレームで続ける。戻り値は絵とフレームの数。 */
    def paint(glyphs: Seq[Int], size: Float): (Seq[Cell], Int) =
      var cells  = glyphs.map(store.cell(0, _, size, 0))
      var frames = 1
      while store.behind do
        assert(store.collect())
        store.begin()
        cells = glyphs.map(store.cell(0, _, size, 0))
        frames += 1
      (cells, frames)
    def finish(): Boolean =
      engine.finish()
      store.collect()

  test("小さい字は、大きさと横の端数ごとに濃さの絵を 1 度だけ描く") {
    val r = Rig()
    val a = r.cell('漢')
    assert(r.cell('漢') eq a)
    assert(!(r.cell('漢', phase = 1) eq a))
    assert(!(r.cell('漢', size = 17f) eq a))
    assertEquals(r.engine.renders, 3)
    assertEquals((a.w, a.h, a.sdf), (16, 16, false))
    assertEquals(r.engine.asked.size, 0)
    assert(r.cell(' ') eq Cell.blank)
    assert(r.cell(' ') eq Cell.blank)
    assertEquals(r.engine.renders, 4)
  }

  test("大きい字は、距離の絵ができるまで濃さの絵で代用する") {
    val r = Rig()
    val a = r.cell('漢', 32f)
    assert(!a.sdf && a.w == 32 && r.store.waiting)
    val _ = r.cell('漢', 40f)
    assertEquals(r.engine.asked.size, 1) // 大きさが違っても頼むのは 1 度
    assertEquals(r.store.inFlight, 1)
    assert(!r.store.collect())
    assert(r.finish())
    assertEquals((r.store.inFlight, r.store.arrivals), (0, 1))
    val b = r.cell('漢', 32f)
    assert(b.sdf && !r.store.waiting)
    assert(r.cell('漢', 512f) eq b)
    // 空白は頼まない
    assert(r.cell('　', 32f) eq Cell.blank)
    assertEquals(r.engine.asked.size, 0)
  }

  test("距離の絵では痩せる字は、濃さの絵のまま") {
    val r = Rig()
    r.engine.poor = Set('細'.toInt)
    val a = r.cell('細', 40f)
    assert(r.finish())
    assert(r.cell('細', 40f) eq a)
    assert(!r.store.waiting)
    assertEquals(r.engine.asked.size, 0)
  }

  test("板に収まらない幅の字は、痩せても距離の絵を使い、できるまでは描かない") {
    val r = Rig()
    r.engine.poor = Set(FakeEngine.Wide)
    val a = r.store.cell(0, FakeEngine.Wide, 64f, 0)
    assert((a eq Cell.none) && r.store.waiting)
    assertEquals(r.store.missing, 0)
    r.engine.finish()
    val _ = r.store.collect() // 40em の絵は 48px でも板より広い
    val b = r.store.cell(0, FakeEngine.Wide, 64f, 0)
    assert(b eq Cell.none)
  }

  test("フォントを入れ替えた後に届いた古い依頼は捨てる") {
    val r = Rig()
    val _ = r.cell('漢', 40f)
    r.engine.finish()
    r.store.clear()
    assertEquals(r.store.inFlight, 0)
    assert(r.store.collect())
    assertEquals(r.store.inFlight, 0)
    assert(!r.cell('漢', 40f).sdf)
    assertEquals(r.engine.asked.size, 1)
  }

  test("絵は板に写され、書き換えた行だけが送る対象になる") {
    val r = Rig()
    val a = r.cell('漢')
    val p = r.pages.page(a.page)
    def at(x: Int, y: Int) = p(y * GlyphPages.Size + x)
    for y <- -1 to 16; x <- -1 to 16 do
      val inside = x >= 0 && x < 16 && y >= 0 && y < 16
      assertEquals(at(a.x + x, a.y + y), (if inside then 0xff else 0).toByte, s"$x $y")
    assert(r.pages.dirty)
    r.pages.clean()
    assert(!r.pages.dirty)
    val b = r.cell('字')
    assertEquals((r.pages.dirtyFrom(b.page), r.pages.dirtyUntil(b.page)), (b.y, b.y + 16))
  }

  test("板がいっぱいになったら、いちばん長く使っていない板から空にする。今の画面が使う板は残す") {
    val r = Rig()
    // 500px の字は 1 枚の板に 4 つ (2 × 2) 入る
    val size = 31.5f
    def fill(from: Int, n: Int): Seq[Cell] = r.paint(from until from + n, size)._1
    // 32 × 32 (余白込み 33) が 31 × 31 個で 1 枚
    val perPage = 31 * 31
    val first = fill(0x4e00, perPage)
    assertEquals(first.map(_.page).distinct, Seq(0))
    for p <- 1 until GlyphPages.Max do
      r.store.begin()
      assertEquals(fill(0x4e00 + p * perPage, perPage).map(_.page).distinct, Seq(p))
    assertEquals(r.store.evictions, 0)
    r.store.begin()
    assert(r.store.cell(0, 0x4e00, size, 0) eq first(0)) // 0 番を使った
    val next = r.store.cell(0, 0x4e00 + GlyphPages.Max * perPage, size, 0)
    assertEquals((next.page, r.store.evictions), (1, 1)) // 次に古いのは 1 番
    assert(r.store.cell(0, 0x4e00, size, 0) eq first(0))
    val renders = r.engine.renders
    val again = r.store.cell(0, 0x4e00 + perPage, size, 0) // 消えた字は描き直す
    assertEquals(r.engine.renders, renders + 1)
    assert(again.w > 0)
    assertEquals(r.store.missing, 0)
  }

  test("1 つの画面で全部の板を使い切ったら、入らない字を数える") {
    val r = Rig()
    val n = 31 * 31 * GlyphPages.Max
    assert(r.paint(0x4e00 until 0x4e00 + n, 31.5f)._1.forall(_.w > 0))
    assert(r.store.cell(0, 0x3042, 31.5f, 0) eq Cell.none)
    assertEquals((r.store.missing, r.store.evictions), (1, 0))
    // 次の画面では古いものを捨てて入る
    r.store.begin()
    assert(r.store.cell(0, 0x3042, 31.5f, 0).w > 0)
    assertEquals((r.store.missing, r.store.evictions), (0, 1))
  }

  test("1 フレームに描く絵の量には上限があり、残りは次のフレームで描く。描いてある字はいつでも出る") {
    val r = Rig()
    val old = r.cell('漢')
    r.store.begin()
    // 大きさをすべて変えて、使い回せないようにする
    def all() = (0 until 5000).map(i => r.store.cell(0, 0x4e00 + i, 1f + i / 512f, 0))
    val first = all()
    val drawn = r.engine.renders - 1
    assert(drawn > 900 && drawn <= 1024, drawn.toString)
    assertEquals(first.indexWhere(_ eq Cell.none), drawn)
    assert(first.drop(drawn).forall(_ eq Cell.none))
    assert(r.store.behind && r.store.waiting)
    assertEquals(r.store.missing, 0) // 描けなかったのではなく、待っている
    assert(r.cell('漢') eq old)
    assert(!r.store.waiting)
    // 描いたものは描き直さずに、何フレームかで追いつく
    val (done, frames) = r.paint((0 until 5000).map(0x4e00 + _), 1f)
    assert(done.forall(_.w > 0))
    assert(frames >= 4 && frames <= 7, frames.toString)
  }

  test("大きな絵は、画素の数に応じて数える") {
    val r = Rig()
    (0 until 200).foreach(i => r.store.cell(0, 0x4e00 + i, 500f + i, 0): Unit)
    // 1 枚で 1024 + 500 × 500 / 64 = 4930 あまり
    assert(r.engine.renders > 150 && r.engine.renders <= 200, r.engine.renders.toString)
    assert(r.store.behind)
  }

  test("同時に頼む距離の絵の数には上限があり、受け取ると続きを頼む") {
    val r = Rig()
    val n = 3000
    def all() = (0 until n).map(i => r.store.cell(0, 0x4e00 + i, 40f, 0))
    var frames = 0
    while all().exists(!_.sdf) && frames < 200 do
      assert(r.store.inFlight <= 1024)
      assertEquals(r.engine.asked.size + r.engine.done.size, r.store.inFlight)
      frames += 1
      assert(r.finish())
      r.store.begin()
    assert(all().forall(_.sdf))
    assertEquals(r.store.inFlight, 0)
    assert(frames >= n / 64, frames.toString) // 1 フレームに 64 個まで
  }

  test("空白をどんな大きさで描いても、覚えておく数は増え続けない") {
    val r = Rig()
    // 32 px 未満の大きさ (1/64 px ごと) と横の端数は、空白 1 つにつき 8,188 通り。上限を超えるだけのフォントで描く
    var n = 0
    for font <- 0 until 40; s <- 1 until 2048; phase <- 0 until 4 do
      if n % 1024 == 0 then r.store.begin()
      assert(r.store.cell(font, 0x20, s / 64f, phase) eq Cell.blank)
      n += 1
    assertEquals(r.engine.renders, n) // どれも初めてのもの
    assert(n > 262_144)
    assert(r.store.remembered <= 262_144, r.store.remembered.toString)
  }

  property("四角はいちばん低い所に重ならずに置き、断るのは本当に入らないときだけ") {
    val side = 200
    // 縮めると幅が負の四角まで試してしまうので、縮めない
    forAllNoShrink(Gen.listOf(Gen.zip(Gen.chooseNum(1, 60), Gen.chooseNum(1, 60)))) { sizes =>
      val s   = Skyline(side)
      val top = new Array[Int](side) // 列ごとの、置いたものの上端
      for (w, h) <- sizes do
        val lowest = (0 to side - w).map(x => top.slice(x, x + w).max).min
        val at     = s.place(w, h)
        if at < 0 then assert(lowest + h > side, s"$w × $h は高さ $lowest に入る")
        else
          val (x, y) = (at & 0xffff, at >>> 16)
          assertEquals(y, lowest)
          assert(x + w <= side && y + h <= side, s"$w × $h が ($x, $y) ではみ出す")
          for c <- x until x + w do
            assert(top(c) <= y, s"$w × $h が ($x, $y) で重なる")
            top(c) = y + h
    }
  }

  property("字形の表は、番号で引く Map と同じもの。板ごとに忘れられる") {
    val glyph = Gen.oneOf(Gen.choose(0, 40), Gen.choose(250, 260), Gen.choose(0, 65535))
    val op = Gen.zip(Gen.choose(0, 29), Gen.oneOf(0, 1, FontEngine.Slots - 1), glyph, Gen.choose(0, 3))
    forAllNoShrink(Gen.listOf(op)) { ops =>
      val t = GlyphTable()
      var m = Map.empty[(Int, Int), Cell]
      ops.foreach { (what, font, glyph, page) =>
        if what == 0 then
          t.forget(page)
          m = m.filter((_, c) => c.w == 0 || c.page != page)
        else if what == 1 then
          t.clear()
          m = Map.empty
        else
          val c = if what < 6 then Cell.blank else Cell(page, 0, 0, 1, 1, 0, 0, what % 2 == 0)
          t(font, glyph) = c
          m += (font, glyph) -> c
        assert(t.capacity <= FontEngine.Slots * 65536)
      }
      ops.forall((_, font, glyph, _) => t(font, glyph) eq m.getOrElse((font, glyph), Cell.unknown))
    }
  }

  test("字の絵くらいの大きさなら、板の 9 割は埋まる") {
    val side = GlyphPages.Size - 1
    for seed <- 0 until 20 do
      val r = scala.util.Random(seed)
      val s = Skyline(side)
      def length(em: Int) = 1 + math.max(1, (em * (0.1 + 0.9 * r.nextDouble())).toInt) // 余白 1 px 込み
      val area = Iterator.continually { val em = 12 + r.nextInt(20); (length(em), length(em)) }.takeWhile((w, h) => s.place(w, h) >= 0).map(_ * _).sum
      assert(area >= side * side * 0.9, s"種 $seed: ${100.0 * area / (side * side)}%")
  }
