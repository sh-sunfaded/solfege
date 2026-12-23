package solfege.text

import org.scalacheck.Gen
import org.scalacheck.Prop.forAll
import solfege.gfx.GlyphPages

class GlyphStoreTest extends munit.ScalaCheckSuite:
  private class Rig:
    val engine = FakeEngine()
    val pages  = GlyphPages()
    val store  = GlyphStore(engine, pages)
    assertEquals(engine.load(0, "all".getBytes("UTF-8"), 400).isRight, true)
    store.begin()
    def cell(ch: Char, size: Float = 16f, phase: Int = 0): Cell = store.cell(0, ch.toInt, size, phase)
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
    def fill(from: Int, n: Int): List[Cell] = (0 until n).toList.map(i => r.store.cell(0, from + i, size, 0))
    // 32 × 32 (余白込み 33) が 31 × 31 個で 1 枚
    val perPage = 31 * 31
    val first = fill(0x4e00, perPage)
    assertEquals(first.map(_.page).distinct, List(0))
    for p <- 1 until GlyphPages.Max do
      r.store.begin()
      assertEquals(fill(0x4e00 + p * perPage, perPage).map(_.page).distinct, List(p))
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
    for i <- 0 until n do assert(r.store.cell(0, 0x4e00 + i, 31.5f, 0).w > 0, i.toString)
    assert(r.store.cell(0, 0x3042, 31.5f, 0) eq Cell.none)
    assertEquals((r.store.missing, r.store.evictions), (1, 0))
    // 次の画面では古いものを捨てて入る
    r.store.begin()
    assert(r.store.cell(0, 0x3042, 31.5f, 0).w > 0)
    assertEquals((r.store.missing, r.store.evictions), (0, 1))
  }

  property("詰めた四角は重ならず、板からはみ出さない") {
    forAll(Gen.listOf(Gen.zip(Gen.chooseNum(1, 60), Gen.chooseNum(1, 60)))) { sizes =>
      val s = Skyline(200)
      val placed = sizes.flatMap { (w, h) =>
        val at = s.place(w, h)
        if at < 0 then None else Some((at & 0xffff, at >>> 16, w, h))
      }
      placed.foreach((x, y, w, h) => assert(x >= 0 && y >= 0 && x + w <= 200 && y + h <= 200))
      for case List((ax, ay, aw, ah), (bx, by, bw, bh)) <- placed.combinations(2) do
        assert(ax + aw <= bx || bx + bw <= ax || ay + ah <= by || by + bh <= ay)
      // 入らなかった四角があるなら、面積の半分は埋まっている
      if placed.length < sizes.length then assert(placed.map((_, _, w, h) => w * h).sum >= 200 * 200 / 2, placed.map((_, _, w, h) => w * h).sum.toString)
    }
  }
