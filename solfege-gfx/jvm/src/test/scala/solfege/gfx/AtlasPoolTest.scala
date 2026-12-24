package solfege.gfx

import scala.collection.mutable

import munit.FunSuite

/** 呼び出しを記録するだけの偽の GPU。 */
final class FakeGfx extends Gfx:
  val loaded = mutable.LinkedHashSet.empty[Int]
  val calls = mutable.ArrayBuffer.empty[String]
  var broken = Set.empty[Int]
  def loadAtlas(atlas: Int, image: ImageData): Either[String, Unit] =
    calls += s"load $atlas"
    if broken(atlas) then Left(s"$atlas は壊れています")
    else
      assert(loaded.add(atlas), s"$atlas は置いてある")
      Right(())
  def unloadAtlas(atlas: Int): Unit =
    calls += s"unload $atlas"
    assert(loaded.remove(atlas))
  def uploadGlyphs(pages: GlyphPages): Either[String, Unit] =
    calls += "glyphs"
    Right(pages.clean())
  def upload(scene: Scene): Either[String, Unit] =
    calls += "upload"
    Right(())
  def draw(scene: Scene, width: Int, height: Int): Either[String, Int] =
    calls += s"draw ${width}x$height"
    Right(scene.batchCount)
  def close(): Unit = calls += "close"

class AtlasPoolTest extends FunSuite:
  private def image(w: Int, h: Int = 256) = ImageData(w, h, new Array[Byte](w * h * 4))
  private def scene(atlases: Int*): Scene =
    val s = Scene()
    s.begin(100, 100)
    // 重ねて別々のバッチにする
    atlases.foreach(a => assert(s.box(0f, 0f, 10f, 10f, -1, 0, 0f, 0f, 1f, a, 0f, 0f, 1f, 1f)))
    s.finish()
    s
  private val MiB = 1L << 20

  test("必要になったときに送り、上限を超えたら最後に使ったのが古いものから降ろす") {
    val g = FakeGfx()
    val p = AtlasPool(g, MiB) // 256×256 の画像 4 枚ぶん
    (0 until 6).foreach(a => assertEquals(p.register(a, image(256)), Right(())))
    assertEquals(g.loaded.toSet, Set.empty[Int], "登録だけでは送らない")
    assertEquals(p.prepare(scene(0, 1)), Right(()))
    assertEquals(p.prepare(scene(2, 3)), Right(()))
    assertEquals(p.usedBytes, MiB)
    assertEquals(p.prepare(scene(0)), Right(()))
    g.calls.clear()
    assertEquals(p.prepare(scene(4)), Right(()))
    assertEquals(g.calls.toVector, Vector("unload 1", "load 4"))
    assertEquals(p.prepare(scene(1, 5)), Right(()))
    assertEquals(g.loaded.toSet, Set(0, 1, 4, 5))
    assertEquals(p.usedBytes, MiB)
  }

  test("今の場面だけで上限を超えるなら、入らないぶんを描かずに知らせる") {
    val g = FakeGfx()
    val p = AtlasPool(g, MiB)
    (0 until 6).foreach(a => assertEquals(p.register(a, image(256)), Right(())))
    assert(p.prepare(scene(0, 1, 2, 3, 4)).isLeft)
    assertEquals(g.loaded.toSet, Set(0, 1, 2, 3))
    assertEquals(p.prepare(scene(4, 5)), Right(()), "次の場面では入る")
  }

  test("登録の誤り") {
    val g = FakeGfx()
    val p = AtlasPool(g, MiB)
    assert(p.register(256, image(1)).isLeft)
    assert(p.register(0, ImageData(2, 2, new Array[Byte](15))).isLeft)
    assert(p.register(0, image(1024, 1024)).isLeft, "1 枚で上限を超える")
    // 画素の数を 32 ビットで掛けると 0 になる大きさ。通すと、空の配列の外を読むことになる
    for (w, h) <- Seq((65536, 65536), (1 << 30, 4), (1 << 30, 1 << 30), (Int.MaxValue, Int.MaxValue)) do
      assert(p.register(0, ImageData(w, h, new Array[Byte](0))).isLeft, s"$w × $h")
    assert(p.register(0, ImageData(-1, -1, new Array[Byte](4))).isLeft)
    assertEquals(p.prepare(scene(7)), Right(()), "登録していない画像は描かれないだけ")
    assertEquals(g.calls.toVector, Vector.empty)
  }

  test("置き換えると古い画素は降ろす。GPU の失敗は知らせて、次の場面でまた試す") {
    val g = FakeGfx()
    val p = AtlasPool(g, MiB)
    p.register(0, image(256)): Unit
    p.prepare(scene(0)): Unit
    assertEquals(p.register(0, image(128)), Right(()))
    assertEquals(p.usedBytes, 0L)
    assertEquals(p.prepare(scene(0)), Right(()))
    assertEquals(p.usedBytes, 128L * 256 * 4)
    p.register(1, image(16)): Unit
    g.broken = Set(1)
    assertEquals(p.prepare(scene(1)), Left("1 は壊れています"))
    g.broken = Set.empty
    assertEquals(p.prepare(scene(1)), Right(()))
  }
