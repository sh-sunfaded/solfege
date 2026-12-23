package solfege.text

import scala.collection.mutable

import munit.ScalaCheckSuite
import org.scalacheck.{Gen, Prop}

class CellTableTest extends ScalaCheckSuite:
  private def cell(p: Int) = Cell(p, 0, 0, 1, 1, 0, 0, false)

  property("ふつうの Map と同じ答えを返す") {
    // 下位の桁が同じキー (同じ字の別のフォント) が並んでも遅くなるだけで、答えは変わらない
    val key = Gen.oneOf(Gen.choose(0L, 40L), Gen.choose(0L, 40L).map(_ << 41), Gen.long)
    Prop.forAll(Gen.listOf(Gen.zip(key, Gen.choose(0, 5), Gen.choose(0, 19)))) { ops =>
      val t = CellTable()
      val m = mutable.HashMap.empty[Long, Cell]
      ops.forall { (k, p, op) =>
        if op == 0 then
          t.retain((_, c) => c.page != p)
          m.filterInPlace((_, c) => c.page != p)
        else
          val c = cell(p)
          t(k) = c
          m(k) = c
        t.size == m.size && ops.forall((q, _, _) => t(q) eq m.getOrElse(q, Cell.unknown))
      }
    }
  }

  test("表が大きくなっても引ける") {
    val t = CellTable()
    val cells = Array.tabulate(10_000)(cell)
    cells.indices.foreach(i => t(i.toLong << 32 | 7L) = cells(i))
    assertEquals(t.size, cells.length)
    assert(cells.indices.forall(i => t(i.toLong << 32 | 7L) eq cells(i)))
    t.clear()
    assertEquals(t.size, 0)
    assert(t(7L) eq Cell.unknown)
  }

  test("四捨五入は math.round と同じ") {
    (-4000 to 4000).foreach(i => assertEquals(rounded(i / 16f), math.round(i / 16f)))
  }
