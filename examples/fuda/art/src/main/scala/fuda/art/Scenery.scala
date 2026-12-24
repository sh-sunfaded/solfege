package fuda.art

import Paint.*
import Path.*

/** 後ろの景色: 鳥居の立つ参道。 */
object Scenery:
  inline val Width  = 1280
  inline val Height = 720

  /** 時刻で変わる色。上から下、または奥から手前の順。 */
  private final case class Hour(
      sky: Seq[Ink], cloud: Ink, far: (Ink, Ink), near: (Ink, Ink), haze: Ink, ground: Seq[Ink], way: Seq[Ink], joint: Ink,
      bark: Ink, leaf: Seq[Ink], blade: Ink, ear: Ink, shade: Float
  )

  /** 月夜。 */
  def night(): Sheet = paint(
    Hour(
      sky = Seq(Ink.hex(0x060919), Ink.hex(0x10173c), Ink.hex(0x272c60), Ink.hex(0x5a4a7c), Ink.hex(0x8a6480)), cloud = Ink.hex(0xb0a0d2),
      far = (Ink.hex(0x4a4474), Ink.hex(0x6c5a82)), near = (Ink.hex(0x2c2c58), Ink.hex(0x453e6c)), haze = Ink.hex(0xc8b0d0, 0.30f),
      ground = Seq(Ink.hex(0x23264a), Ink.hex(0x12142c), Ink.hex(0x090a18)), way = Seq(Ink.hex(0x4e4a74), Ink.hex(0x33345c), Ink.hex(0x1c1e3c)), joint = Ink.hex(0x0c0e22),
      bark = Ink.hex(0x0b0c1e), leaf = Seq(Ink.hex(0x26305a), Ink.hex(0x0f1430), Ink.hex(0x090b1c)), blade = Ink.hex(0x1a1c36), ear = Ink.hex(0xa89cb8, 0.5f), shade = 0.82f
    ),
    lit = true
  ) { s =>
    stars(s)
    moon(s, 962f, 142f, 78f)
  }

  /** 夜明け。朝日が、鳥居の向こうの山から昇る。 */
  def dawn(): Sheet = paint(
    Hour(
      sky = Seq(Ink.hex(0x4a76b4), Ink.hex(0x7ea2cc), Ink.hex(0xd8bcc4), Ink.hex(0xffc898), Ink.hex(0xffe0a4)), cloud = Ink.hex(0xffe8dc),
      far = (Ink.hex(0xb08aa0), Ink.hex(0xc898a0)), near = (Ink.hex(0x7a6c90), Ink.hex(0x94809a)), haze = Ink.hex(0xfff0cc, 0.55f),
      ground = Seq(Ink.hex(0x9a9a72), Ink.hex(0x66725a), Ink.hex(0x3c4a40)), way = Seq(Ink.hex(0xe0ccb0), Ink.hex(0xaa9c92), Ink.hex(0x746c72)), joint = Ink.hex(0x4c4650),
      bark = Ink.hex(0x3a2c30), leaf = Seq(Ink.hex(0x6c9068), Ink.hex(0x3c6450), Ink.hex(0x24443e)), blade = Ink.hex(0x4c5a44), ear = Ink.hex(0xfff0d0, 0.75f), shade = 0.35f
    ),
    lit = false
  )(sun(_, 640f, 366f, 74f))

  /** @param lit 灯籠に火が入っているか */
  private def paint(c: Hour, lit: Boolean)(heaven: Sheet => Unit): Sheet =
    val s = Sheet(Width, Height)
    s.fill(box(0f, 0f, Width, Height), linear(0f, 0f, 0f, 470f)(c.sky*))
    heaven(s)
    clouds(s, c.cloud)
    ridge(s, 400f, 74f, 0.0062f, 3, c.far)
    ridge(s, 432f, 58f, 0.0095f, 11, c.near)
    s.fill(ellipse(640f, 452f, 760f, 26f), c.haze, blur = 14)
    // 地面と参道
    s.fill(box(0f, 452f, Width, 268f), linear(0f, 452f, 0f, 720f)(c.ground*))
    path(s, c)
    for (x, side) <- Seq((80f, 1f), (1200f, -1f)) do pine(s, x, side, c)
    torii(s)
    for x <- Seq(352f, 928f) do lantern(s, x, 470f, lit)
    grass(s, c)
    // 札や棒の置かれる下のほうは、暗く落とす
    s.fill(box(0f, 440f, Width, 280f), linear(0f, 440f, 0f, 720f)(Ink.hex(0x05060f, 0f), Ink.hex(0x05060f, c.shade * 0.67f), Ink.hex(0x05060f, c.shade)))
    s

  private def stars(s: Sheet): Unit =
    for i <- 0 until 150 do
      val x = noise(i * 7.31f, 0.5f, 5) * 1500f - 110f
      val y = noise(i * 3.77f, 9.5f, 8) * 420f - 40f
      val r = 0.5f + noise(i * 5.13f, 3.5f, 2) * 1.1f
      s.fill(circle(x, y, r), Ink.hex(0xf4f0ff, 0.35f + noise(i * 1.7f, 1f, 4) * 0.6f))

  private def moon(s: Sheet, x: Float, y: Float, r: Float): Unit =
    s.fill(circle(x, y, r * 1.5f), Ink.hex(0xffe8b0, 0.22f), blur = 34)
    s.fill(circle(x, y, r + 4f), Ink.hex(0xfff0c8, 0.55f), blur = 9)
    val disc = circle(x, y, r)
    s.fill(disc, radial(x - r * 0.25f, y - r * 0.2f, r * 1.5f)(Ink.hex(0xfffbe8), Ink.hex(0xfcecc0), Ink.hex(0xe8c98c)))
    s.fill(disc, grain(34f, 26f, 21)(Ink.hex(0xc8a468, 0f), Ink.hex(0xc8a468, 0f), Ink.hex(0xc09a60, 0.42f)))

  private def sun(s: Sheet, x: Float, y: Float, r: Float): Unit =
    s.fill(circle(x, y, r * 3.4f), Ink.hex(0xfff0b8, 0.40f), blur = 60)
    // 放つ光
    val ray = polygon((x - 5f, y - r), (x + 5f, y - r), (x + 34f, y - 660f), (x - 34f, y - 660f))
    s.fill((0 until 20).map(i => ray.turned(i * 18.0 + 9.0, x, y)).reduce(_ ++ _), radial(x, y, 660f)(Ink.hex(0xfff6d0, 0.42f), Ink.hex(0xfff6d0, 0.12f), Ink.hex(0xfff6d0, 0f)), blur = 3)
    s.fill(circle(x, y, r + 5f), Ink.hex(0xfffbe0, 0.8f), blur = 9)
    s.fill(circle(x, y, r), radial(x, y, r * 1.1f)(Ink.hex(0xffffff), Ink.hex(0xfff6cc), Ink.hex(0xffd884)))

  /** 横に長い、絵巻のような雲。 */
  private def clouds(s: Sheet, color: Ink): Unit =
    for (x, y, w, a) <- Seq((60f, 118f, 300f, 0.30f), (180f, 146f, 240f, 0.22f), (820f, 196f, 330f, 0.40f), (950f, 222f, 260f, 0.30f), (420f, 70f, 210f, 0.18f), (1080f, 84f, 230f, 0.22f), (-40f, 268f, 260f, 0.28f), (1070f, 300f, 300f, 0.26f)) do
      val c = box(x, y, w, 15f, 7.5f) ++ box(x + w * 0.2f, y - 14f, w * 0.52f, 15f, 7.5f) ++ box(x + w * 0.32f, y + 14f, w * 0.56f, 13f, 6.5f)
      s.fill(c, linear(x, 0f, x + w, 0f)(color.fade(a * 0.2f), color.fade(a), color.fade(a * 0.2f)), blur = 1)

  /** 山なみ。base を中心に、high だけ上下する。 */
  private def ridge(s: Sheet, base: Float, high: Float, rate: Float, seed: Int, colors: (Ink, Ink)): Unit =
    val line = (0 to Width by 8).map(x => (x.toFloat, base - (noise(x * rate, 0.5f, seed) * 0.72f + noise(x * rate * 3.3f, 4.5f, seed) * 0.2f + noise(x * rate * 11f, 8.5f, seed) * 0.08f) * high * 1.8f + high * 0.6f))
    s.fill(polygon((line :+ (Width.toFloat, 480f) :+ (0f, 480f))*), linear(0f, base - high, 0f, 470f)(colors._2, colors._1))

  /** 敷石の道。奥へ細くなる。 */
  private def path(s: Sheet, c: Hour): Unit =
    val way = polygon((566f, 456f), (714f, 456f), (1010f, 720f), (270f, 720f))
    s.fill(way, linear(0f, 456f, 0f, 720f)(c.way*))
    for i <- 1 to 9 do
      val y = 456f + i * i * 3.4f
      s.fill(box(0f, y, Width, 1.2f + i * 0.35f), c.joint.fade(0.6f), in = Some(way))
      val half = 74f + (y - 456f) * 1.12f
      for k <- -2 to 2 do
        val x = 640f + (k + (if i % 2 == 0 then 0.25f else -0.25f)) * half * 0.46f
        s.fill(polygon((x, y), (x + 2.2f, y), (x + 2.2f + (x - 640f) * 0.07f, y + i * 6.8f + 3f), (x + (x - 640f) * 0.07f, y + i * 6.8f + 3f)), c.joint.fade(0.5f), in = Some(way))

  private def torii(s: Sheet): Unit =
    val red   = linear(0f, 120f, 0f, 470f)(Ink.hex(0xb4402e), Ink.hex(0x8e2c28), Ink.hex(0x50182a))
    val black = linear(0f, 100f, 0f, 150f)(Ink.hex(0x3a3148), Ink.hex(0x17122a))
    // 柱はわずかに内へ傾く
    val post = polygon((452f, 470f), (466f, 150f), (490f, 150f), (486f, 470f))
    val beam = polygon((420f, 196f), (860f, 196f), (860f, 220f), (420f, 220f))
    val top  = blob((640f, 138f), (500f, 134f), (396f, 116f), (384f, 122f), (398f, 146f), (500f, 162f), (640f, 164f), (780f, 162f), (882f, 146f), (896f, 122f), (884f, 116f), (780f, 134f))
    val roof = blob((640f, 122f), (500f, 118f), (388f, 98f), (374f, 104f), (384f, 122f), (500f, 140f), (640f, 143f), (780f, 140f), (896f, 122f), (906f, 104f), (892f, 98f), (780f, 118f))
    val gate = post ++ post.flipped(640f) ++ beam ++ top
    s.fill(gate ++ roof, Ink.hex(0x05060f, 0.45f), blur = 8)
    Seq(post, post.flipped(640f), beam, top).foreach(s.fill(_, red))
    for p <- Seq(post, post.flipped(640f)) do
      s.fill(box(400f, 448f, 480f, 24f), black, in = Some(p))
      s.fill(p.moved(9f, 0f), Ink.hex(0x2a0c1c, 0.35f), blur = 2, in = Some(p))
    s.fill(beam.moved(0f, 15f), Ink.hex(0x2a0c1c, 0.4f), blur = 2, in = Some(beam))
    s.fill(roof, black)
    // 額と、しめ縄
    s.fill(box(620f, 158f, 40f, 46f, 3f), linear(0f, 158f, 0f, 204f)(Ink.hex(0x4a3a50), Ink.hex(0x1c1428)))
    s.fill(box(624f, 162f, 32f, 38f, 2f), Ink.hex(0xc89a4c, 0.7f))
    s.fill(box(627f, 165f, 26f, 32f, 1f), Ink.hex(0x231a34))
    s.fill(brush(5f, 13f, 5f)((484f, 214f), (560f, 236f), (640f, 243f), (720f, 236f), (796f, 214f)), linear(0f, 210f, 0f, 250f)(Ink.hex(0xe4cf9c), Ink.hex(0x9c8354)))
    for x <- Seq(548f, 640f, 732f) do
      val y = 246f - math.abs(x - 640f) * 0.09f
      s.fill(polygon((x - 7f, y), (x + 5f, y), (x + 5f, y + 13f), (x + 13f, y + 13f), (x + 13f, y + 30f), (x + 1f, y + 30f), (x + 1f, y + 15f), (x - 7f, y + 15f)), Ink.hex(0xece4f4, 0.92f))

  /** 灯籠。 */
  private def lantern(s: Sheet, x: Float, y: Float, lit: Boolean): Unit =
    if lit then s.fill(circle(x, y - 74f, 64f), Ink.hex(0xffa040, 0.42f), blur = 22)
    val stone = linear(x - 28f, 0f, x + 28f, 0f)(Ink.hex(0x2c2c4c), Ink.hex(0x5c5a80), Ink.hex(0x24243e))
    s.fill(polygon((x - 9f, y - 48f), (x + 9f, y - 48f), (x + 11f, y), (x - 11f, y)) ++ polygon((x - 24f, y - 2f), (x + 24f, y - 2f), (x + 28f, y + 8f), (x - 28f, y + 8f)), stone)
    s.fill(polygon((x - 22f, y - 56f), (x + 22f, y - 56f), (x + 18f, y - 47f), (x - 18f, y - 47f)), stone)
    s.fill(box(x - 16f, y - 90f, 32f, 35f, 2f), stone)
    s.fill(box(x - 11f, y - 85f, 22f, 26f, 2f), if lit then radial(x, y - 71f, 20f)(Ink.hex(0xfff4c4), Ink.hex(0xffc85c), Ink.hex(0xf08430)) else Ink.hex(0x1e1c30))
    s.fill(polygon((x - 34f, y - 88f), (x - 14f, y - 102f), (x + 14f, y - 102f), (x + 34f, y - 88f), (x + 30f, y - 84f), (x - 30f, y - 84f)) ++ circle(x, y - 106f, 6f), stone)

  /** 両わきの松。side は枝の伸びる向き。 */
  private def pine(s: Sheet, x: Float, side: Float, c: Hour): Unit =
    s.fill(brush(46f, 34f, 26f, 16f)((x, 640f), (x + side * 10f, 470f), (x - side * 14f, 320f), (x + side * 26f, 170f)), c.bark)
    s.fill(brush(16f, 10f, 5f)((x - side * 8f, 360f), (x + side * 60f, 318f), (x + side * 132f, 322f)) ++ brush(14f, 9f, 5f)((x + side * 4f, 250f), (x + side * 60f, 214f), (x + side * 110f, 222f)), c.bark)
    for (dx, y, w) <- Seq((26f, 146f, 96f), (104f, 204f, 74f), (-20f, 226f, 84f), (134f, 306f, 80f), (62f, 288f, 62f), (-34f, 330f, 76f)) do
      val cx = x + side * dx
      val tuft = blob((cx - w, y + 12f), (cx - w * 0.7f, y - 14f), (cx - w * 0.2f, y - 28f), (cx + w * 0.3f, y - 26f), (cx + w * 0.8f, y - 8f), (cx + w, y + 12f), (cx + w * 0.4f, y + 18f), (cx - w * 0.4f, y + 18f))
      s.fill(tuft, linear(0f, y - 28f, 0f, y + 18f)(c.leaf*))

  /** 手前のすすき。 */
  private def grass(s: Sheet, c: Hour): Unit =
    for i <- 0 until 26 do
      val left = i % 2 == 0
      val far  = noise(i * 3.1f, 2f, 9) * 240f
      val x    = if left then far - 10f else Width + 10f - far
      val lean = (if left then 1f else -1f) * (24f + noise(i * 1.9f, 7f, 3) * 60f)
      val top  = 470f + noise(i * 2.3f, 5f, 6) * 110f
      s.fill(brush(3f, 2.2f, 1.4f)((x, 720f), (x + lean * 0.3f, (720f + top) / 2f), (x + lean, top)), c.blade)
      s.fill(brush(2f, 9f, 7f, 1f)((x + lean * 0.8f, top + 22f), (x + lean * 1.02f, top - 6f), (x + lean * 1.4f, top - 26f), (x + lean * 1.9f, top - 32f)), c.ear, blur = 1)
