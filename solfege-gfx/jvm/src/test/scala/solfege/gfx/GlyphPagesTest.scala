package solfege.gfx

import munit.FunSuite

class GlyphPagesTest extends FunSuite:
  import GlyphPages.{Max, Size}
  private def ranges(p: GlyphPages) = (0 until p.count).map(i => (p.dirtyFrom(i), p.dirtyUntil(i)))

  test("足した板と消した板は全体を、書いた板はその行だけを送る") {
    val p = GlyphPages()
    assert(!p.dirty)
    assertEquals(p.add(), 0)
    assertEquals(p.add(), 1)
    assert(p.dirty)
    assertEquals(ranges(p).toList, List((0, Size), (0, Size)))
    p.clean()
    assert(!p.dirty)
    p.touch(1, 10, 20)
    p.touch(1, 15, 30)
    p.touch(1, 12, 13)
    assert(p.dirty)
    assertEquals((p.dirtyFrom(1), p.dirtyUntil(1)), (10, 30))
    assert(p.dirtyFrom(0) >= p.dirtyUntil(0), "触れていない板は送らない")
    p.clean()
    p.page(0)(5) = 1
    p.wipe(0)
    assertEquals(p.page(0)(5), 0.toByte)
    assertEquals((p.dirtyFrom(0), p.dirtyUntil(0)), (0, Size))
  }

  test("板は 1 枚ずつ増やし、上限まで足せる") {
    val p = GlyphPages()
    (0 until Max).foreach(i => assertEquals(p.add(), i))
    assertEquals(p.count, Max)
    assertEquals(p.page(Max - 1).length, Size * Size)
  }
