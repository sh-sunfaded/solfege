package solfege.text

import solfege.gfx.Scene
import solfege.ir.*

class TextEngineTest extends munit.FunSuite:
  private class Rig(names: String*):
    val engine = FakeEngine()
    val text   = TextEngine(engine)
    names.zipWithIndex.foreach((n, i) => assertEquals(text.load(i, n.getBytes("UTF-8"), 400), Right(())))
    val scene  = Scene()
    def draw(s: String, style: TextStyle, x: Float = 0f, y: Float = 0f, w: Float = 300f)(clip: => Unit = ()): List[(Float, Float, Float, Float)] =
      scene.begin(320, 240)
      clip
      text.begin()
      text.draw(scene, Utf8Text.of(s), style, x, y, w, 0xffffffff)
      scene.finish()
      quads
    def quads: List[(Float, Float, Float, Float)] = (0 until scene.count).toList.map(scene.rectAt)
  private val s10 = TextStyle(size = 10f)

  test("字は、行頭とベースラインから決まる整数の位置に置く") {
    val r = Rig("all")
    // 行の高さ 13、ascent 8、descent 2 → ベースラインは上から 10 px、絵の上端はその 8 px 上
    assertEquals(r.draw("あい\nう", s10, x = 5f, y = 20f)(), List((5f, 22f, 10f, 10f), (15f, 22f, 10f, 10f), (5f, 35f, 10f, 10f)))
    assertEquals(r.scene.batchCount, 1)
    assertEquals(r.scene.batches(0), Scene.KindText)
  }

  test("寄せ方は行ごと。入りきらない行は行頭から見せて、右を切り落とす") {
    val r = Rig("all")
    def xs(a: TextAlign) = r.draw("あい\nう", s10.copy(align = a), w = 55f)().map(_._1)
    assertEquals(xs(TextAlign.Center), List(17f, 27f, 22f))
    assertEquals(xs(TextAlign.End), List(35f, 45f, 45f))
    val q = r.draw("あいう", s10.copy(align = TextAlign.End, wrap = TextWrap.NoWrap), x = 3f, w = 24f)()
    assertEquals(q.map((x, _, w, _) => (x, w)), List((3f, 10f), (13f, 10f), (23f, 4f)))
  }

  test("端数のある位置は 1/4 px まで絵で表す") {
    val r = Rig("all")
    // 半角 5.5 px ずつ
    val q = r.draw("abc", TextStyle(size = 11f))()
    assertEquals(q.map(_._1), List(0f, 5f, 11f))
    assertEquals(r.engine.renders, 3)
    val cells = (0 until 3).map(i => r.scene.data(i * Scene.Stride + 4))
    assertEquals(cells.distinct.size, 3)
  }

  test("大きい字は、作り終わった距離の絵に差し替わる") {
    val r = Rig("all")
    val big = TextStyle(size = 96f)
    assertEquals(r.draw("漢", big)().map(_._3), List(96f))
    assertEquals(r.text.pending, 1)
    assert(!r.text.collect())
    r.engine.finish()
    assert(r.text.collect())
    assertEquals(r.text.pending, 0)
    val List((x, _, w, h)) = r.draw("漢", big)(): @unchecked
    assertEquals((x, w, h), (-4f, 104f, 104f)) // 48 px の絵 (まわり 2 px) を 2 倍に
    assertEquals(r.scene.paramAt(0, 1), 128f / 255f)
    assertEquals(r.scene.paramAt(0, 2), 255f / 128f * 4f)
    // 画面に代用品がなければ、届いても描き直さない
    val _ = r.draw("字", big)()
    val _ = r.draw("小", s10)()
    r.engine.finish()
    assert(!r.text.collect())
  }

  test("見えない行は、絵も作らない") {
    val r = Rig("all")
    val q = r.draw("あ\nい\nう\nえ\nお\nか\nき\nく", s10)(r.scene.pushClip(0f, 0f, 320f, 13f))
    assert(q.length < 5, q.toString)
    assert(r.engine.renders < 5)
    r.scene.popClip()
  }

  test("透明な文字は、絵も作らない") {
    val r = Rig("all")
    r.scene.begin(320, 240)
    r.text.begin()
    r.text.draw(r.scene, Utf8Text.of("あ"), s10, 0f, 0f, 100f, 0xffffff00)
    r.scene.finish()
    assertEquals((r.scene.count, r.engine.renders), (0, 0))
  }

  test("フォントを読み直すと、寸法と絵を作り直す") {
    val r = Rig()
    assertEquals(r.draw("AB", s10)().length, 2)
    assertEquals(r.engine.runs.last._1, FontEngine.Builtin)
    assertEquals(r.text.load(0, "all".getBytes("UTF-8"), 400), Right(()))
    assertEquals(r.draw("AB", s10)().length, 2)
    assertEquals(r.engine.runs.last._1, 0)
    assert(r.text.load(0, "bad".getBytes("UTF-8"), 400).isLeft)
    r.text.close()
    assert(r.engine.closed)
  }

  test("木からいなくなった要素の、組んだ結果を残さない") {
    val r = Rig("all")
    val t = RetainedTree()
    var frame = 0L
    /** パッチを 1 フレームぶん適用し、いる文字をすべて測る。戻り値は、組んだ結果を持っている要素の数。 */
    def turn(head: Long => Patch, ps: Iterable[Patch], tail: Long => Option[Patch] = _ => None): Int =
      frame += 1
      val b = PatchBuffer()
      PatchCodec.encodeAll(head(frame) +: (ps.toVector ++ tail(frame)), b)
      t.clearDirty()
      assertEquals(PatchError.describe(t.apply(b, frame)), "ok")
      r.text.refresh(t)
      for i <- 0 until t.capacity; n = t.nodeAt(i) if !t.isNil(n) do r.text.measure(n, 100f): Unit
      r.text.kept
    def delta(ps: Patch*): Int = turn(Patch.DeltaBegin(_), ps)
    def full(count: Int, ps: Patch*): Int = turn(Patch.SnapshotBegin(_, count), ps, f => Some(Patch.SnapshotEnd(f)))
    val base = Id.layer(1, Layer.Base)
    def id(i: Int) = Id.make(1, 0, Layer.Count + i)
    def add(i: Int, parent: Id = base, kind: NodeKind = NodeKind.Text) = Vector(Patch.Add(id(i), parent, 0, kind)) ++
      (if kind == NodeKind.Text then Vector(Patch.text(id(i), Props.TextContent, s"文字 $i")) else Vector.empty)

    assertEquals(full(3, add(0) ++ add(1) ++ add(2)*), 3)
    // 番号を変えながら、出しては消す
    for k <- 0 until 400 do assertEquals(delta(Patch.Remove(id(k)) +: add(k + 3)*), 3)
    // 入れ物ごと消す
    assertEquals(delta(add(500, kind = NodeKind.Box) ++ add(501, id(500)) ++ add(502, id(500))*), 5)
    assertEquals(delta(Patch.Remove(id(500))), 3)
    // 同じ番号が、文字でない要素になる
    assertEquals(delta(Patch.Remove(id(400)) +: add(400, kind = NodeKind.Box)*), 2)
    // 画面全体を送り直す
    assertEquals(full(1, add(600)*), 1)
    // UI を諦める
    t.clear()
    r.text.refresh(t)
    assertEquals(r.text.kept, 0)
  }
