package solfege.gfx

import munit.ScalaCheckSuite
import org.scalacheck.Gen
import org.scalacheck.Prop.*

class SceneTest extends ScalaCheckSuite:
  private def solid(s: Scene, x: Float, y: Float, w: Float, h: Float, color: Int = 0xff0000ff, texture: Int = Scene.NoTexture) =
    s.box(x, y, w, h, color, 0, 0f, 0f, 1f, texture)
  private def scene(w: Int = 640, h: Int = 480)(f: Scene => Unit): Scene =
    val s = Scene()
    s.begin(w, h)
    f(s)
    s.finish()
    s
  private def glyphs(s: Scene, x: Float, y: Float, w: Float, h: Float): Unit =
    if s.visible(x, y, x + w, y + h) then
      s.put(s.open(Scene.KindText, 0, x, y, x + w, y + h), x, y, w, h, 0f, 0f, 1f, 1f, -1, 0, 0f, 0f, 0f, 0f)
  private def clipOf(s: Scene, b: Int): Vector[Int] = s.batches.slice(b * Scene.BatchWords + 4, b * Scene.BatchWords + 8).toVector

  test("行ごとに背景と文字が交互に並んでも、背景 1 回と文字 1 回で描ける") {
    val s = scene() { s =>
      assert(solid(s, 0f, 0f, 640f, 480f))
      for i <- 0 until 20 do
        assert(solid(s, 8f, 8f + i * 24f, 300f, 22f))
        glyphs(s, 12f, 11f + i * 24f, 120f, 16f)
        assert(solid(s, 150f, 14f + i * 24f, 100f, 8f))
    }
    assertEquals(s.count, 61)
    assertEquals(s.batchCount, 2)
    assertEquals(s.batches(0), Scene.KindShape)
    assertEquals(s.batches(3), 41)
    assertEquals(s.batches(Scene.BatchWords), Scene.KindText)
    assertEquals(s.batches(Scene.BatchWords + 2), 41)
  }

  test("文字の上に重なる四角は、文字より後に描く") {
    val s = scene() { s =>
      glyphs(s, 100f, 100f, 80f, 16f)
      solid(s, 300f, 300f, 10f, 10f): Unit
      solid(s, 150f, 104f, 80f, 40f): Unit // 文字に重なる
      solid(s, 10f, 10f, 10f, 10f): Unit
    }
    // 文字 → 四角 3 つ。四角どうしは文字を飛び越えない
    assertEquals(s.batchCount, 2)
    assertEquals((s.batches(0), s.batches(Scene.BatchWords)), (Scene.KindText, Scene.KindShape))
  }

  test("画像を使わない四角は、画像のバッチに混ぜる") {
    val s = scene() { s =>
      solid(s, 0f, 0f, 50f, 50f): Unit
      solid(s, 60f, 0f, 50f, 50f, texture = 3): Unit
      solid(s, 120f, 0f, 50f, 50f): Unit
      solid(s, 180f, 0f, 50f, 50f, texture = 4): Unit
      solid(s, 240f, 0f, 50f, 50f, texture = 3): Unit
    }
    assertEquals(s.batchCount, 2)
    assertEquals((s.batches(1), s.batches(3)), (3, 4))
    assertEquals((s.batches(Scene.BatchWords + 1), s.batches(Scene.BatchWords + 3)), (4, 1))
  }

  test("scissor はクリップからはみ出す図形にだけ使う") {
    val s = scene() { s =>
      solid(s, 0f, 0f, 640f, 480f): Unit
      s.pushClip(100f, 100f, 200f, 200f)
      solid(s, 110f, 110f, 20f, 20f): Unit // 収まっている
      solid(s, 180f, 110f, 40f, 20f): Unit // 右へはみ出す
      assert(!solid(s, 210f, 110f, 40f, 20f), "外のものは捨てる")
      s.pushClip(150f, 50f, 400f, 150f)
      solid(s, 140f, 90f, 100f, 100f): Unit // 入れ子は共通部分になる
      s.pushClip(500f, 50f, 600f, 150f)
      assert(s.clippedOut)
      s.popClip()
      s.popClip()
      s.popClip()
      solid(s, 300f, 300f, 20f, 20f): Unit
    }
    assertEquals(s.batchCount, 3)
    assertEquals((0 until 3).map(b => s.batches(b * Scene.BatchWords + 3)).toVector, Vector(3, 1, 1))
    assertEquals(clipOf(s, 0), Vector(0, 0, 640, 480))
    assertEquals(clipOf(s, 1), Vector(100, 100, 100, 100))
    assertEquals(clipOf(s, 2), Vector(150, 100, 50, 50))
  }

  test("中身のないクリップの中には何も描かない") {
    val s = scene() { s =>
      s.pushClip(100f, 100f, 100f, 200f) // 幅 0
      assert(!solid(s, 50f, 50f, 100f, 100f))
      s.popClip()
      s.pushClip(0f, 0f, 100f, 100f)
      s.pushClip(300f, 0f, 400f, 100f) // 共通部分がない
      assert(!solid(s, 50f, 50f, 300f, 100f))
      s.pushClip(0f, 0f, 640f, 480f)
      assert(!solid(s, 50f, 50f, 300f, 100f), "その中で広げても戻らない")
    }
    assertEquals(s.batchCount, 0)
  }

  test("見えないものは描かない") {
    val s = scene() { s =>
      assert(!solid(s, 0f, 0f, 10f, 10f, color = 0xff000000), "透明")
      assert(!s.box(0f, 0f, 10f, 10f, -1, 0, 0f, 0f, 0f), "不透明度 0")
      assert(!solid(s, 0f, 0f, 0f, 10f), "幅 0")
      assert(!solid(s, Float.NaN, 0f, 10f, 10f), "非数")
      assert(!solid(s, 640f, 0f, 10f, 10f), "画面の外")
      assert(s.box(0f, 0f, 10f, 10f, 0, 0xffffffff, 0f, 1f, 1f), "枠だけなら描く")
    }
    assertEquals(s.count, 1)
  }

  test("インスタンスデータの並び") {
    val s = scene() { s =>
      assert(s.box(1f, 2f, 3f, 4f, 0x11223344, 0x55667788, 5f, 6f, 0.5f, 7, 8f, 9f, 10f, 11f))
    }
    def f(i: Int) = java.lang.Float.intBitsToFloat(s.data(i))
    assertEquals((0 until 8).map(f).toVector, Vector(1f, 2f, 3f, 4f, 8f, 9f, 10f, 11f))
    // GPU がバイト順に読むと R, G, B, A になる
    assertEquals(s.data(8), 0x44332211)
    assertEquals(s.data(9), 0x88776655)
    assertEquals((10 until 14).map(f).toVector, Vector(5f, 6f, 0.5f, 1f))
  }

  /** (種類, テクスチャ, 矩形, クリップの操作)。クリップは 0 = そのまま, 1 = 絞る, 2 = 戻す。 */
  private val shape = for
    kind <- Gen.oneOf(0, 0, 1)
    texture <- Gen.choose(-1, 2)
    x <- Gen.choose(-20, 200)
    y <- Gen.choose(-20, 150)
    w <- Gen.choose(1, 120)
    h <- Gen.choose(1, 90)
    clip <- Gen.frequency(8 -> 0, 1 -> 1, 1 -> 2)
  yield (kind, texture, x, y, w, h, clip)

  property("まとめ描きをしても、どの画素でも重なる順番が変わらない") {
    forAll(Gen.listOfN(60, shape)) { shapes =>
      val W = 200
      val H = 150
      val expected = Array.fill(W * H)(Vector.empty[Int])
      var clips = List((0, 0, W, H))
      def cover(into: Array[Vector[Int]], id: Int, x: Int, y: Int, w: Int, h: Int, c: (Int, Int, Int, Int)): Unit =
        for
          py <- math.max(y, c._2) until math.min(y + h, c._4)
          px <- math.max(x, c._1) until math.min(x + w, c._3)
        do into(py * W + px) = into(py * W + px) :+ id
      val s = scene(W, H) { s =>
        for ((kind, texture, x, y, w, h, clip), i) <- shapes.zipWithIndex do
          if clip == 1 then
            s.pushClip(x.toFloat, y.toFloat, (x + w).toFloat, (y + h).toFloat)
            val o = clips.head
            clips = (math.max(o._1, x), math.max(o._2, y), math.min(o._3, x + w), math.min(o._4, y + h)) :: clips
          else if clip == 2 && clips.length > 1 then
            s.popClip()
            clips = clips.tail
          val id = i + 1
          if s.visible(x.toFloat, y.toFloat, (x + w).toFloat, (y + h).toFloat) then
            val b = s.open(kind, if kind == 1 then 0 else texture, x.toFloat, y.toFloat, (x + w).toFloat, (y + h).toFloat)
            s.put(b, x.toFloat, y.toFloat, w.toFloat, h.toFloat, 0f, 0f, 0f, 0f, id, texture, 0f, 0f, 0f, 0f)
          cover(expected, id, x, y, w, h, clips.head)
      }
      val got = Array.fill(W * H)(Vector.empty[Int])
      for b <- 0 until s.batchCount do
        val t = b * Scene.BatchWords
        val c = clipOf(s, b)
        for i <- s.batches(t + 2) until s.batches(t + 2) + s.batches(t + 3) do
          val (x, y, w, h) = s.rectAt(i)
          cover(got, s.fillAt(i), x.toInt, y.toInt, w.toInt, h.toInt, (c(0), c(1), c(0) + c(2), c(1) + c(3)))
          // 図形の求めるテクスチャとバッチのテクスチャが合っている
          if s.batches(t) == Scene.KindShape && s.borderAt(i) >= 0 then assertEquals(s.batches(t + 1), s.borderAt(i))
      got.sameElements(expected) :| "画素ごとの重なり順"
    }
  }

  /** バッチの表とインスタンスの数が合っていて、どの図形も 1 つのバッチだけに入っていること。 */
  private def consistent(s: Scene): Unit =
    var first = 0
    for b <- 0 until s.batchCount do
      assertEquals(s.batches(b * Scene.BatchWords + 2), first)
      first += s.batches(b * Scene.BatchWords + 3)
    assertEquals(first, s.count)

  test("図形の数の上限を超えたぶんは描かずに知らせる。次の場面には持ち越さない") {
    val s = Scene(maxShapes = 10)
    def fill(n: Int): Unit =
      s.begin(640, 480)
      for i <- 0 until n do solid(s, i * 4f, 0f, 3f, 3f): Unit
      s.finish()
    fill(10)
    assertEquals((s.count, s.truncated), (10, false))
    fill(11)
    assertEquals((s.count, s.truncated), (10, true))
    consistent(s)
    // まとめて置く文字は、途中で打ち切る
    s.begin(640, 480)
    val b = s.open(Scene.KindText, 0, 0f, 0f, 200f, 10f)
    for i <- 0 until 25 do s.put(b, i * 8f, 0f, 8f, 8f, 0f, 0f, 1f, 1f, -1, 0, 0f, 0f, 0f, 0f)
    s.finish()
    assertEquals((s.count, s.truncated), (10, true))
    consistent(s)
    fill(3)
    assertEquals((s.count, s.truncated), (3, false))
  }

  test("描画命令の数の上限") {
    val s = Scene(maxDraws = 5)
    s.begin(640, 480)
    // 背景と文字を交互に重ねて、まとめられないようにする
    for i <- 0 until 20 do if i % 2 == 0 then solid(s, 10f, 10f, 50f, 50f): Unit else glyphs(s, 20f, 20f, 20f, 20f)
    s.finish()
    // 上限の後の文字は描かない。背景は、最後のバッチに足せるので描く
    assertEquals(s.batchCount, 5)
    assertEquals((0 until 5).map(b => s.batches(b * Scene.BatchWords + 3)).toVector, Vector(1, 1, 1, 1, 8))
    assert(s.truncated)
    consistent(s)
  }

  test("塗る量の上限は、面の広さの何倍かで決まる。見えている部分だけを数える") {
    val s = Scene(maxCover = 3)
    val (w, h) = (2000, 1000)
    s.begin(w, h)
    for _ <- 0 until 3 do assert(solid(s, -500f, -500f, 5000f, 5000f))
    assertEquals(s.cover, 3.0 * w * h)
    s.finish()
    assert(!s.truncated)
    s.begin(w, h)
    for _ <- 0 until 100 do solid(s, 0f, 0f, 2000f, 1000f): Unit
    s.finish()
    assertEquals(s.count, 4, "上限を超えた 1 つまで")
    assertEquals(s.cover, 4.0 * w * h)
    assert(s.truncated)
    consistent(s)
    // クリップで隠れる部分は数えない
    s.begin(w, h)
    s.pushClip(0f, 0f, 100f, 100f)
    for _ <- 0 until 500 do assert(solid(s, -10f, -10f, 5000f, 5000f))
    assertEquals(s.cover, 500.0 * 100 * 100)
    assert(!s.truncated)
    // 小さな面では、小さいことを理由に減らさない
    s.begin(64, 64)
    for _ <- 0 until 700 do solid(s, 0f, 0f, 64f, 64f): Unit
    assert(!s.truncated)
  }

  test("大きさを変えて使い回しても、前の内容は残らない") {
    val s = Scene()
    for (w, h) <- Seq((1920, 1080), (320, 200), (2560, 1440)) do
      s.begin(w, h)
      for i <- 0 until 300 do
        // 1 つおきに重ねて、バッチの表が伸びるようにする
        if i % 2 == 0 then solid(s, 10f, 10f, 50f, 50f): Unit else glyphs(s, 20f, 20f, 20f, 20f)
      s.finish()
      assertEquals(s.batchCount, 300)
      assertEquals(s.count, 300)
      assert((0 until 300).forall(b => s.batches(b * Scene.BatchWords + 2) == b && clipOf(s, b) == Vector(0, 0, w, h)))
  }
