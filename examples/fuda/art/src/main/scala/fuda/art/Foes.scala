package fuda.art

import Paint.{linear, radial}
import Path.*

/** 妖の絵。`Foes.road` と同じ順で、どれも Size × Size。 */
object FoeArt:
  inline val Size = 420
  private inline val Mid = 210f

  def all: Vector[Sheet] = Vector(lantern(), wisp(), umbrella(), cat(), fox())

  private def sheet(draw: Sheet => Unit): Sheet =
    val s = Sheet(Size, Size)
    draw(s)
    s
  private val Night = Ink.hex(0x120c1c)
  private val White = Ink.hex(0xffffff)

  /** まん丸の目。 */
  private def eye(s: Sheet, x: Float, y: Float, r: Float, iris: Ink): Unit =
    s.fill(circle(x, y, r + 5f), Night.fade(0.55f), blur = 3)
    s.fill(circle(x, y, r), radial(x, y - r * 0.2f, r * 1.1f)(White, Ink.hex(0xfff6de), Ink.hex(0xd9b98c)))
    s.fill(circle(x, y + r * 0.08f, r * 0.52f), radial(x, y + r * 0.2f, r * 0.55f)(iris.to(White, 0.35f), iris, iris.to(Night, 0.6f)))
    s.fill(circle(x, y + r * 0.08f, r * 0.25f), Night)
    s.fill(circle(x - r * 0.2f, y - r * 0.18f, r * 0.13f), White)

  /** 舌。dots は根元から先まで。 */
  private def tongue(s: Sheet, w: Float, dots: Dot*): Unit =
    val shape = brush(w * 0.8f, w, w * 0.9f, w * 0.5f)(dots*)
    s.fill(shape.moved(3f, 4f), Night.fade(0.4f), blur = 3)
    s.fill(shape, linear(dots.head._1, dots.head._2, dots.last._1, dots.last._2)(Ink.hex(0x8e1f2b), Ink.hex(0xd9465a), Ink.hex(0xf08a90)))
    s.fill(brush(2.5f, 1f)(dots.dropRight(1)*), Ink.hex(0x8e1f2b, 0.6f))

  /** 提灯お化け。 */
  private def lantern(): Sheet = sheet { s =>
    s.fill(circle(Mid, 210f, 150f), Ink.hex(0xff9a3c, 0.45f), blur = 26)
    val body = blob((158f, 98f), (112f, 146f), (98f, 212f), (112f, 278f), (158f, 324f), (262f, 324f), (308f, 278f), (322f, 212f), (308f, 146f), (262f, 98f))
    s.fill(brush(5f)((170f, 86f), (176f, 44f), (Mid, 26f), (244f, 44f), (250f, 86f)), Ink.hex(0x2a1a1c))
    s.fill(body, radial(Mid, 205f, 150f)(Ink.hex(0xfff3c4), Ink.hex(0xffd37a), Ink.hex(0xf58f45), Ink.hex(0xb53a24)))
    for i <- 0 to 12 do
      val y = 104f + i * 18f
      s.fill(brush(1.6f)((92f, y - 6f), (150f, y + 3f), (Mid, y + 6f), (270f, y + 3f), (328f, y - 6f)), Ink.hex(0x7c2414, 0.45f), in = Some(body))
    s.fill(blob((98f, 212f), (112f, 278f), (158f, 330f), (262f, 330f), (322f, 270f), (330f, 212f), (286f, 268f), (Mid, 292f), (134f, 268f)), Ink.hex(0x6e1a14, 0.35f), blur = 6, in = Some(body))
    // 裂けた口
    val mouth = polygon((108f, 236f), (130f, 246f), (142f, 238f), (166f, 252f), (184f, 243f), (Mid, 254f), (236f, 243f), (254f, 252f), (278f, 238f), (290f, 246f), (312f, 236f),
      (300f, 272f), (282f, 284f), (268f, 276f), (248f, 296f), (228f, 286f), (Mid, 300f), (192f, 286f), (172f, 296f), (152f, 276f), (138f, 284f), (120f, 272f))
    s.fill(mouth, linear(0f, 236f, 0f, 300f)(Ink.hex(0x2a0a10), Ink.hex(0x5e1418)), in = Some(body))
    for (y, w) <- Seq((84f, 124f), (318f, 116f)) do
      s.fill(box(Mid - w / 2f, y, w, 22f, 6f), linear(0f, y, 0f, y + 22f)(Ink.hex(0x4a3a40), Ink.hex(0x1c1216), Ink.hex(0x0e080c)))
      s.fill(box(Mid - w / 2f + 5f, y + 4f, w - 10f, 2.5f, 1f), Ink.hex(0xd8a850))
    tongue(s, 40f, (Mid, 262f), (206f, 310f), (224f, 356f), (204f, 398f))
    eye(s, 166f, 178f, 30f, Ink.hex(0xc23a24))
    eye(s, 254f, 178f, 30f, Ink.hex(0xc23a24))
    s.fill(brush(3f, 9f, 6f)((132f, 146f), (160f, 136f), (192f, 156f)) ++ brush(3f, 9f, 6f)((288f, 146f), (260f, 136f), (228f, 156f)), Ink.hex(0x4a1410))
  }

  /** 鬼火。 */
  private def wisp(): Sheet = sheet { s =>
    val flame = blob((Mid, 356f), (140f, 330f), (108f, 268f), (124f, 204f), (160f, 156f), (166f, 104f), (196f, 34f), (214f, 100f), (252f, 128f), (262f, 84f), (296f, 150f), (316f, 228f), (308f, 292f), (270f, 342f))
    s.fill(circle(Mid, 236f, 140f), Ink.hex(0x3a7cff, 0.5f), blur = 28)
    for (x, y, k) <- Seq((74f, 300f, 0.2f), (350f, 130f, 0.17f), (344f, 330f, 0.13f), (84f, 120f, 0.12f)) do
      val small = flame.scaled(k, Mid, 236f).moved(x - Mid, y - 236f)
      s.fill(small, Ink.hex(0x4a90ff, 0.7f), blur = 6)
      s.fill(small, radial(x, y + 8f, 46f * k * 4f)(White, Ink.hex(0x8fe0ff), Ink.hex(0x3a78f0)))
    s.fill(flame, Ink.hex(0x2f62e8, 0.9f), blur = 9)
    s.fill(flame, linear(0f, 40f, 0f, 356f)(Ink.hex(0x2a50d0), Ink.hex(0x3c84f4), Ink.hex(0x4fb4ff), Ink.hex(0x3a78f0)))
    s.fill(flame.scaled(0.8f, Mid, 300f), Ink.hex(0x7fdcff, 0.85f), blur = 6)
    s.fill(flame.scaled(0.6f, Mid, 304f), Ink.hex(0xe6fbff, 0.95f), blur = 8)
    // 吊り上がった目と、笑った口
    val left = blob((152f, 224f), (180f, 236f), (196f, 260f), (172f, 264f), (154f, 248f))
    s.fill(left ++ left.flipped(Mid), Ink.hex(0x0f1f58))
    s.fill(circle(176f, 250f, 5f) ++ circle(244f, 250f, 5f), Ink.hex(0xbdf4ff))
    val mouth = blob((164f, 284f), (188f, 296f), (Mid, 299f), (232f, 296f), (256f, 284f), (240f, 316f), (Mid, 328f), (180f, 316f))
    s.fill(mouth, Ink.hex(0x0f1f58))
    s.fill(polygon((182f, 294f), (190f, 308f), (198f, 298f)) ++ polygon((222f, 298f), (230f, 308f), (238f, 294f)), Ink.hex(0xe6fbff))
  }

  /** からかさ小僧。 */
  private def umbrella(): Sheet = sheet { s =>
    s.fill(circle(Mid, 200f, 140f), Ink.hex(0x9a5ad0, 0.28f), blur = 28)
    // 足と下駄
    s.fill(brush(40f, 34f, 24f, 22f)((Mid, 262f), (212f, 312f), (208f, 350f), (212f, 372f)), linear(190f, 0f, 236f, 0f)(Ink.hex(0xe8b48c), Ink.hex(0xd29468), Ink.hex(0x8e5638)))
    s.fill(blob((188f, 366f), (200f, 358f), (226f, 360f), (258f, 372f), (260f, 384f), (190f, 384f)), linear(0f, 356f, 0f, 384f)(Ink.hex(0xe0a67c), Ink.hex(0x9c6040)))
    s.fill(box(176f, 382f, 96f, 11f, 3f) ++ box(190f, 391f, 14f, 20f, 2f) ++ box(240f, 391f, 14f, 20f, 2f), linear(0f, 382f, 0f, 411f)(Ink.hex(0x9a6038), Ink.hex(0x4a2818)))
    s.fill(brush(6f)((226f, 382f), (232f, 366f), (246f, 382f)), Ink.hex(0xb02c30))
    // 腕
    val arm = brush(16f, 13f, 11f)((132f, 236f), (94f, 246f), (66f, 214f)) ++ circle(64f, 208f, 12f)
    s.fill(arm ++ arm.flipped(Mid), linear(0f, 196f, 0f, 256f)(Ink.hex(0xe8b48c), Ink.hex(0xa86a46)))
    // 傘。すそは骨と骨の間でたるむ
    val hem   = Vector(100f, 144f, 188f, 232f, 276f, 320f)
    val shade = polygon(((Mid - 8f, 46f) +: (Mid + 8f, 46f) +: hem.reverse.zip(hem.reverse.tail).flatMap { (a, b) =>
      (0 to 6).map(i => (a + (b - a) * i / 6f, 278f - 14f * (1f - math.pow((i - 3) / 3.0, 2).toFloat) - math.abs((a + b) / 2f - Mid) * 0.08f))
    })*)
    s.fill(shade, linear(100f, 0f, 320f, 0f)(Ink.hex(0x4c1c4e), Ink.hex(0x9c3a72), Ink.hex(0xc25a86), Ink.hex(0x8a2f66), Ink.hex(0x3c143e)))
    s.fill(polygon((60f, 118f), (Mid, 130f), (360f, 118f), (360f, 146f), (Mid, 160f), (60f, 146f)), Ink.hex(0xf4e6d0, 0.85f), in = Some(shade))
    hem.foreach(x => s.fill(brush(1.4f, 2.6f)((Mid + (x - Mid) * 0.06f, 50f), (x, 280f)), Ink.hex(0x2a0c2c, 0.55f), in = Some(shade)))
    s.fill(polygon((60f, 250f), (Mid, 262f), (360f, 250f), (360f, 300f), (60f, 300f)), Ink.hex(0x2a0c2c, 0.4f), blur = 5, in = Some(shade))
    s.fill(blob((186f, 66f), (Mid, 22f), (234f, 66f), (Mid, 74f)), linear(186f, 0f, 234f, 0f)(Ink.hex(0x5a4a54), Ink.hex(0x1c1218)))
    // 口と舌
    s.fill(blob((156f, 232f), (Mid, 242f), (264f, 232f), (246f, 262f), (Mid, 270f), (174f, 262f)), Ink.hex(0x2a0a14))
    tongue(s, 32f, (Mid, 250f), (202f, 288f), (184f, 322f), (196f, 346f))
    eye(s, Mid, 184f, 42f, Ink.hex(0x3c6a30))
    s.fill(brush(3f, 10f, 3f)((160f, 146f), (Mid, 128f), (260f, 146f)), Ink.hex(0x2a0c2c))
  }

  /** 化け猫。 */
  private def cat(): Sheet = sheet { s =>
    val coat = Ink.hex(0x3a2d4e)
    val dark = Ink.hex(0x1a1226)
    s.fill(circle(Mid, 220f, 150f), Ink.hex(0x7c4ab8, 0.35f), blur = 28)
    // 二またの尾。先に火がともる
    for side <- Seq(1f, -1f) do
      def at(x: Float, y: Float): Dot = (Mid + (x - Mid) * side, y)
      val tail = brush(34f, 32f, 26f, 18f, 10f)(at(262f, 356f), at(338f, 340f), at(368f, 262f), at(334f, 196f), at(352f, 128f))
      s.fill(tail, Ink.hex(0x8a6ab8, 0.8f), blur = 3)
      s.fill(tail, linear(0f, 120f, 0f, 360f)(Ink.hex(0x6a4c8c), coat, dark))
      val (fx, fy) = at(353f, 104f)
      val fire = blob((fx, fy + 28f), (fx - 20f, fy + 10f), (fx - 12f, fy - 14f), (fx - 2f, fy - 44f), (fx + 8f, fy - 14f), (fx + 20f, fy + 8f))
      s.fill(fire, Ink.hex(0xff7a3c, 0.9f), blur = 7)
      s.fill(fire, radial(fx, fy + 12f, 40f)(Ink.hex(0xfff4c0), Ink.hex(0xffc050), Ink.hex(0xf06a30)))
    // 体
    val body = blob((Mid, 190f), (140f, 226f), (112f, 300f), (108f, 372f), (150f, 396f), (Mid, 398f), (270f, 396f), (312f, 372f), (308f, 300f), (280f, 226f))
    s.fill(body, Ink.hex(0x8a6ab8, 0.7f), blur = 3)
    s.fill(body, radial(Mid, 240f, 190f)(Ink.hex(0x4e3c68), coat, dark))
    s.fill(blob((Mid, 256f), (176f, 296f), (180f, 360f), (Mid, 380f), (240f, 360f), (244f, 296f)), Ink.hex(0xb8a4cc, 0.35f), blur = 6, in = Some(body))
    val paw = blob((140f, 390f), (146f, 360f), (176f, 354f), (200f, 366f), (202f, 392f), (172f, 402f))
    s.fill(paw ++ paw.flipped(Mid), linear(0f, 350f, 0f, 404f)(Ink.hex(0x6a5486), Ink.hex(0x33264a)))
    for x <- Seq(162f, 180f, 240f, 258f) do s.fill(brush(2f)((x, 380f), (x, 398f)), dark.fade(0.8f))
    // 頭
    val ear  = blob((138f, 122f), (126f, 40f), (152f, 52f), (196f, 84f))
    val face = blob((Mid, 72f), (150f, 84f), (112f, 136f), (104f, 178f), (136f, 220f), (Mid, 238f), (284f, 220f), (316f, 178f), (308f, 136f), (270f, 84f))
    val head = ear ++ ear.flipped(Mid)
    s.fill(head ++ face, Ink.hex(0x8a6ab8, 0.8f), blur = 3)
    s.fill(ear, coat)
    s.fill(ear.flipped(Mid), coat)
    s.fill(blob((146f, 104f), (138f, 58f), (152f, 64f), (176f, 88f)), Ink.hex(0xc06a86, 0.8f))
    s.fill(blob((146f, 104f), (138f, 58f), (152f, 64f), (176f, 88f)).flipped(Mid), Ink.hex(0xc06a86, 0.8f))
    s.fill(face, radial(Mid, 140f, 130f)(Ink.hex(0x5c4878), Ink.hex(0x463660), Ink.hex(0x2a1e3c)))
    for dx <- Seq(-22f, 0f, 22f) do s.fill(brush(9f, 2f)((Mid + dx, 72f), (Mid + dx * 0.7f, 104f)), dark.fade(0.75f), in = Some(face))
    // 光る目
    val lid = blob((132f, 142f), (154f, 126f), (182f, 140f), (190f, 166f), (162f, 172f), (138f, 162f))
    s.fill(lid ++ lid.flipped(Mid), Ink.hex(0xe8f060, 0.7f), blur = 7)
    for (e, x) <- Seq((lid, 163f), (lid.flipped(Mid), 257f)) do
      s.fill(e, radial(x, 150f, 34f)(Ink.hex(0xfdffc0), Ink.hex(0xe6e24a), Ink.hex(0x9a9420)))
      s.fill(ellipse(x, 150f, 5.5f, 20f), Night, in = Some(e))
      s.fill(circle(x - 7f, 142f, 3.5f), White)
    // 口と牙
    s.fill(blob((198f, 180f), (Mid, 176f), (222f, 180f), (Mid, 192f)), Ink.hex(0xe08a9a))
    val grin = blob((150f, 190f), (184f, 200f), (Mid, 196f), (236f, 200f), (270f, 190f), (246f, 220f), (Mid, 228f), (174f, 220f))
    s.fill(grin, Ink.hex(0x7a1428))
    s.fill(polygon((172f, 198f), (180f, 216f), (188f, 200f)) ++ polygon((232f, 200f), (240f, 216f), (248f, 198f)), Ink.hex(0xfff8ea))
    for (y, d) <- Seq((184f, -10f), (194f, 2f), (204f, 14f)) do
      val w = brush(1.8f, 0.8f)((150f, y), (104f, y + d * 0.5f), (62f, y + d))
      s.fill(w ++ w.flipped(Mid), Ink.hex(0xe8dcf4, 0.85f))
    // 首輪と鈴
    s.fill(brush(12f)((150f, 228f), (Mid, 246f), (270f, 228f)), linear(0f, 226f, 0f, 254f)(Ink.hex(0xe0404a), Ink.hex(0x8e1c28)))
    s.fill(circle(Mid, 256f, 14f), radial(206f, 250f, 18f)(Ink.hex(0xfff0b0), Ink.hex(0xe8b040), Ink.hex(0x8a5a18)))
    s.fill(brush(2.4f)((199f, 259f), (221f, 259f)) ++ circle(Mid, 264f, 2.6f), Ink.hex(0x4a2c10))
  }

  /** 九尾の狐。 */
  private def fox(): Sheet = sheet { s =>
    s.fill(circle(Mid, 200f, 165f), Ink.hex(0xffd890, 0.4f), blur = 26)
    val tail = blob((Mid, 330f), (190f, 270f), (172f, 190f), (176f, 110f), (202f, 40f), (218f, 24f), (236f, 60f), (246f, 120f), (246f, 200f), (230f, 280f))
    for i <- Seq(-4, 4, -3, 3, -2, 2, -1, 1, 0) do
      // 外側ほど短く、寝かせる
      val k   = 0.98f - 0.065f * math.abs(i)
      val one = tail.scaled(k, Mid, 320f).turned(i * 19.0, Mid, 320f)
      val dx  = math.sin(math.toRadians(i * 19.0)).toFloat * k
      val dy  = -math.cos(math.toRadians(i * 19.0)).toFloat * k
      s.fill(one, Ink.hex(0x6a3414, 0.55f), blur = 4)
      s.fill(one, linear(Mid, 320f, Mid + dx * 296f, 320f + dy * 296f)(Ink.hex(0xd8b888), Ink.hex(0xf6e6c4), Ink.hex(0xfff6e0), Ink.hex(0xf6b45a), Ink.hex(0xe0692c)))
      s.fill(brush(1f, 3f, 1f)((Mid + dx * 90f, 320f + dy * 90f), (Mid + dx * 170f, 320f + dy * 170f), (Mid + dx * 250f, 320f + dy * 250f)), Ink.hex(0xb87a3c, 0.45f))
    // 体
    val body = blob((Mid, 196f), (160f, 236f), (136f, 310f), (130f, 376f), (164f, 398f), (Mid, 402f), (256f, 398f), (290f, 376f), (284f, 310f), (260f, 236f))
    s.fill(body, Ink.hex(0x6a3414, 0.6f), blur = 5)
    s.fill(body, linear(0f, 200f, 0f, 400f)(Ink.hex(0xfffaf0), Ink.hex(0xf4e2c0), Ink.hex(0xd2a874)))
    s.fill(blob((Mid, 250f), (182f, 268f), (176f, 310f), (Mid, 350f), (244f, 310f), (238f, 268f)), Ink.hex(0xffffff, 0.8f), blur = 5, in = Some(body))
    val leg = blob((158f, 396f), (156f, 350f), (170f, 318f), (192f, 326f), (200f, 370f), (198f, 400f))
    s.fill(leg ++ leg.flipped(Mid), linear(0f, 316f, 0f, 402f)(Ink.hex(0xfff8ea), Ink.hex(0xe8caa0)))
    for x <- Seq(172f, 184f, 236f, 248f) do s.fill(brush(1.8f)((x, 384f), (x, 399f)), Ink.hex(0x8a5a30, 0.8f))
    // 頭。頬の毛がとがる
    val ear  = polygon((148f, 150f), (136f, 40f), (204f, 116f))
    val face = blob((Mid, 104f), (164f, 116f), (134f, 152f), (112f, 196f), (150f, 204f), (178f, 232f), (Mid, 256f), (242f, 232f), (270f, 204f), (308f, 196f), (286f, 152f), (256f, 116f))
    s.fill(ear ++ ear.flipped(Mid) ++ face, Ink.hex(0x6a3414, 0.6f), blur = 5)
    for e <- Seq(ear, ear.flipped(Mid)) do s.fill(e, linear(0f, 40f, 0f, 150f)(Ink.hex(0xc85a24), Ink.hex(0xf6b45a), Ink.hex(0xfff0d0)))
    val inner = polygon((156f, 132f), (147f, 70f), (188f, 114f))
    s.fill(inner ++ inner.flipped(Mid), Ink.hex(0x9c3a30, 0.75f), blur = 1)
    s.fill(face, linear(0f, 104f, 0f, 256f)(Ink.hex(0xffe9c0), Ink.hex(0xfffaf0), Ink.hex(0xf2dcb8)))
    // 目と、朱の隈取り
    val rim = blob((140f, 158f), (166f, 160f), (194f, 186f), (170f, 190f), (148f, 180f))
    s.fill(rim ++ rim.flipped(Mid), Ink.hex(0xd0342c))
    val slit = blob((152f, 168f), (170f, 170f), (190f, 185f), (170f, 186f))
    s.fill(slit ++ slit.flipped(Mid), radial(Mid, 178f, 60f)(Ink.hex(0xffe27a), Ink.hex(0xffc030)))
    s.fill(ellipse(173f, 178f, 3.5f, 8f) ++ ellipse(247f, 178f, 3.5f, 8f), Night)
    val brow = blob((Mid, 114f), (200f, 130f), (204f, 146f), (Mid, 154f), (216f, 146f), (220f, 130f))
    s.fill(brow, Ink.hex(0xd0342c))
    val mark = brush(1f, 6f, 1f)((128f, 190f), (150f, 198f), (172f, 212f)) ++ brush(1f, 5f, 1f)((140f, 204f), (160f, 212f), (178f, 224f))
    s.fill(mark ++ mark.flipped(Mid), Ink.hex(0xd0342c), in = Some(face))
    s.fill(blob((197f, 224f), (Mid, 219f), (223f, 224f), (Mid, 238f)), Ink.hex(0x2a1418))
    s.fill(brush(2.2f, 1f)((Mid, 236f), (198f, 246f), (184f, 242f)) ++ brush(2.2f, 1f)((Mid, 236f), (222f, 246f), (236f, 242f)), Ink.hex(0x5a2418))
    // 狐火
    for (x, y) <- Seq((48f, 344f), (372f, 344f)) do
      val fire = blob((x, y + 30f), (x - 20f, y + 12f), (x - 14f, y - 10f), (x - 2f, y - 42f), (x + 10f, y - 12f), (x + 20f, y + 10f))
      s.fill(fire, Ink.hex(0x58a8ff, 0.9f), blur = 9)
      s.fill(fire, radial(x, y + 12f, 42f)(White, Ink.hex(0xa8ecff), Ink.hex(0x4a90f4)))
  }
