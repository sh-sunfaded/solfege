package solfege.layout

import munit.FunSuite

import solfege.ir.*

class AbsoluteLayoutTest extends FunSuite:
  private def id(i: Int): Id = Id.make(1, 1, i + Layer.Count)

  /** 木を作って計算する。parents(i) は i 番目のノードの親 (-1 = Base 層の直下)。 */
  private final class Fixture(parents: Seq[Int]):
    val tree = RetainedTree()
    tree.expectInstance(1)
    val layout = AbsoluteLayout((n, _) => if n.kind == NodeKind.Text.code then Vec2.of(40f, 20f) else Vec2.zero)
    private var frame = 0L
    def apply(patches: Patch*): Unit =
      frame += 1
      tree.clearDirty()
      val list = PatchBuffer()
      PatchCodec.encodeAll(patches, list)
      assertEquals(tree.apply(list, frame), PatchError.Ok)
    def begin(extra: Patch*): Unit =
      val adds = parents.zipWithIndex.map { (p, i) =>
        Patch.Add(id(i), if p < 0 then Id.layer(1, Layer.Base) else id(p), parents.take(i).count(_ == p), NodeKind.Box)
      }
      apply((Patch.SnapshotBegin(frame + 1, parents.length) +: adds) ++ extra :+ Patch.SnapshotEnd(frame + 1)*)
    def run(w: Float = 200f, h: Float = 100f): Boolean = layout.run(tree, w, h).fold(e => fail(e.toString), identity)
    def rect(i: Int): (Float, Float, Float, Float) =
      val k = id(i).index
      (layout.rects.x(k), layout.rects.y(k), layout.rects.w(k), layout.rects.h(k))

  test("px・割合・右と下からの距離") {
    val f = Fixture(Seq(-1, 0, 0, 0))
    f.begin(
      Patch.set(id(0), Props.Left, Dim.px(10f)), Patch.set(id(0), Props.Top, Dim.px(5f)),
      Patch.set(id(0), Props.Width, Dim.percent(50f)), Patch.set(id(0), Props.Height, Dim.px(60f)),
      Patch.set(id(0), Props.BorderWidth, 2f),
      Patch.set(id(1), Props.Right, Dim.px(3f)), Patch.set(id(1), Props.Bottom, Dim.percent(25f)),
      Patch.set(id(1), Props.Width, Dim.px(20f)), Patch.set(id(1), Props.Height, Dim.px(10f)),
      Patch.set(id(2), Props.Left, Dim.px(4f)), Patch.set(id(2), Props.Right, Dim.px(6f)),
      Patch.set(id(2), Props.Top, Dim.percent(50f)), Patch.set(id(2), Props.Bottom, Dim.px(0f)),
      Patch.set(id(3), Props.Display, Display.None), Patch.set(id(3), Props.Width, Dim.px(20f))
    )
    assert(f.run())
    assertEquals(f.rect(0), (10f, 5f, 100f, 60f))
    // 基準は枠の内側 (96 × 56)
    assertEquals(f.rect(1), (2f + 96f - 3f - 20f, 2f + 56f - 14f - 10f, 20f, 10f))
    assertEquals(f.rect(2), (6f, 30f, 86f, 28f))
    assertEquals(f.rect(3), (0f, 0f, 0f, 0f))
    val r = id(0).index
    assertEquals((f.layout.rects.contentW(r), f.layout.rects.contentH(r)), (93f, 56f))
  }

  test("端数は画面上の角で丸めるので、隣どうしに隙間ができない") {
    val f = Fixture(Seq(-1, 0, 0, 0))
    val third = 100f / 3f
    f.begin(
      (Seq(Patch.set(id(0), Props.Left, Dim.px(0.4f)), Patch.set(id(0), Props.Width, Dim.px(100f)), Patch.set(id(0), Props.Height, Dim.px(10f))) ++
        (0 until 3).flatMap(i => Seq(
          Patch.set(id(i + 1), Props.Left, Dim.percent(third * i)), Patch.set(id(i + 1), Props.Width, Dim.percent(third)),
          Patch.set(id(i + 1), Props.Height, Dim.percent(100f))
        )))*
    )
    f.run(): Unit
    val xs = (1 to 3).map(f.rect)
    assert(xs.forall(r => r._1 == r._1.round.toFloat && r._3 == r._3.round.toFloat), xs.toString)
    assertEquals(xs(0)._1 + xs(0)._3, xs(1)._1)
    assertEquals(xs(1)._1 + xs(1)._3, xs(2)._1)
    assertEquals(xs(2)._1 + xs(2)._3, 100f)
  }

  test("変化がなければ計算しない。大きさが変われば計算し直す") {
    val f = Fixture(Seq(-1))
    f.begin(Patch.set(id(0), Props.Width, Dim.percent(50f)), Patch.set(id(0), Props.Height, Dim.px(10f)))
    assert(f.run())
    f.apply(Patch.DeltaBegin(2), Patch.set(id(0), Props.BackgroundColor, Color.White))
    assert(!f.run(), "色だけの変化")
    f.apply(Patch.DeltaBegin(3), Patch.set(id(0), Props.Height, Dim.px(11f)))
    assert(f.run())
    f.apply()
    assert(!f.run())
    assert(f.run(w = 300f))
    assertEquals(f.rect(0)._3, 150f)
  }

  test("大きすぎる値は抑え、負の大きさにはしない") {
    val f = Fixture(Seq(-1, 0, 1))
    f.begin(
      (0 until 3).flatMap(i => Seq(Patch.set(id(i), Props.Width, Dim.percent(1.0e6f)), Patch.set(id(i), Props.Height, Dim.percent(1.0e6f)),
        Patch.set(id(i), Props.Left, Dim.percent(-1.0e6f))))*
    )
    f.run(): Unit
    for i <- 0 until 3 do
      val (x, y, w, h) = f.rect(i)
      assert(Seq(x, y, w, h).forall(v => math.abs(v) <= Rects.Max) && w >= 0f && h >= 0f, f.rect(i).toString)
  }
