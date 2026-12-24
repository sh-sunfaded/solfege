package solfege.text

import scala.collection.mutable

import munit.ScalaCheckSuite
import org.scalacheck.{Gen, Prop}

class CacheTest extends ScalaCheckSuite:
  private final class Item(val tag: Int)
  private val none = Item(-1)

  /** 置き場が最大のときに、いつも同じ所から探し始めるキー。ハッシュの逆算で作る。 */
  private def crowded(n: Int): Vector[Long] =
    // キー × 定数 の上位 32 ビットを 0 にそろえる。定数は奇数なので、2^64 を法とする逆数がある
    val golden = 0x9e3779b97f4a7c15L
    val inverse = (1 to 6).foldLeft(golden)((x, _) => x * (2L - golden * x))
    assertEquals(golden * inverse, 1L)
    Vector.tabulate(n)(i => (i + 1).toLong * inverse)

  property("ふつうの Map と同じものを返すか、忘れているかのどちらか。最後に入れたものは必ずある") {
    val key = Gen.oneOf(Gen.choose(0L, 40L), Gen.choose(0L, 40L).map(_ << 41), Gen.long, Gen.oneOf(crowded(200)))
    Prop.forAll(Gen.listOf(Gen.zip(key, Gen.choose(0, 5), Gen.choose(0, 19)))) { ops =>
      val t = Cache(none, 512)
      val m = mutable.HashMap.empty[Long, Item]
      ops.forall { (k, tag, op) =>
        if op == 0 then
          t.retain(_.tag != tag)
          m.filterInPlace((_, v) => v.tag != tag)
        else
          val v = Item(tag)
          t(k) = v
          m(k) = v
          assert(t(k) eq v)
        t.size <= m.size && ops.forall((q, _, _) => (t(q) eq none) || (t(q) eq m.getOrElse(q, none))) &&
          // 1 か所から見る数までなら、何も忘れない
          (m.size > Cache.Reach || t.size == m.size)
      }
    }
  }

  test("ふつうのキーなら、置き場が大きくなっても忘れない") {
    val t = Cache(none, 1 << 18)
    val items = Array.tabulate(100_000)(Item(_))
    def key(i: Int) = (((768L + i % 1000) << 2 | i % 4) << 9 | i % 3) << 32 | i
    items.indices.foreach(i => t(key(i)) = items(i))
    assertEquals(t.size, items.length)
    assert(items.indices.forall(i => t(key(i)) eq items(i)))
    t.clear()
    assertEquals((t.size, t.capacity), (0, 256))
    assert(t(key(7)) eq none)
  }

  test("1 か所に集まるキーばかりでも、置き場は上限までしか増えず、見る数も増えない") {
    val keys = crowded(200_000)
    val t = Cache(none, 1 << 12)
    keys.foreach(k => t(k) = Item(1))
    assertEquals(t.size, Cache.Reach)
    assert(t(keys.last).tag == 1)
    // 散らばるキーを、置き場の何倍も入れる
    (0 until 100_000).foreach(i => t(i.toLong << 20) = Item(i))
    assertEquals(t.capacity, 1 << 12)
    assert(t.size <= t.capacity)
    assertEquals(t(99_999L << 20).tag, 99_999)
  }

  test("四捨五入は math.round と同じ") {
    (-4000 to 4000).foreach(i => assertEquals(rounded(i / 16f), math.round(i / 16f)))
  }
