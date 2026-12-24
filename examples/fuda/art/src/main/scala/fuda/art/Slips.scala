package fuda.art

import Paint.*
import Path.*

/** 札の絵。1 枚の画像に、紙・枠・裏を横に並べる。枠は白で塗り、UI が札の種類の色を付ける。 */
object Slips:
  inline val Width  = 140
  inline val Height = 196

  def all(): Sheet =
    val s = Sheet(Width * 3, Height)
    Seq(paper(), frame(), back()).zipWithIndex.foreach((o, i) => s.place(o, i * Width, 0))
    s

  private def whole(d: Float, r: Float): Path = box(d, d, Width - d * 2, Height - d * 2, r)
  /** 太さ w の枠線。 */
  private def rim(d: Float, w: Float, r: Float): Path =
    // 内側を逆に回すと、そこが抜ける
    whole(d, r) ++ whole(d + w, math.max(0f, r - w)).flipped(Width / 2f)

  private def paper(): Sheet =
    val s = Sheet(Width, Height)
    val p = whole(0f, 9f)
    s.fill(p, Ink.hex(0xf2e7cf))
    s.fill(p, grain(26f, 5f, 3)(Ink.hex(0xfffaea, 0.8f), Ink.hex(0xefe2c6, 0.2f), Ink.hex(0xd8c49c, 0.55f)))
    s.fill(p, grain(2.2f, 2.2f, 12)(Ink.hex(0x8a6c40, 0f), Ink.hex(0x8a6c40, 0f), Ink.hex(0x8a6c40, 0.22f)))
    s.fill(rim(-14f, 16f, 20f), Ink.hex(0x7a5424, 0.5f), blur = 5, in = Some(p))
    s.fill(rim(0f, 1.5f, 9f), Ink.hex(0x3a2614, 0.85f))
    s

  private def frame(): Sheet =
    val s = Sheet(Width, Height)
    val ink = Ink.hex(0xffffff)
    s.fill(rim(5f, 2.5f, 6f) ++ rim(9.5f, 1f, 3f), ink)
    // 四隅の波
    val inner = Some(whole(10.5f, 2f))
    for x <- Seq(10f, 130f); y <- Seq(10f, 186f); r <- Seq(26f, 18f, 10f) do
      s.fill(circle(x, y, r) ++ circle(x, y, r - 2.2f).flipped(x), ink.fade(0.42f), in = inner)
    // 大きな字の後ろの、かすれた丸
    val seal = circle(70f, 82f, 37f)
    s.fill(seal, ink.fade(0.17f))
    s.fill(circle(70f, 82f, 37f) ++ circle(70f, 82f, 34.5f).flipped(70f), ink.fade(0.55f))
    s.fill(seal, grain(5f, 5f, 40)(ink.fade(0f), ink.fade(0f), ink.fade(0.12f)))
    // 名前の上下の線
    s.fill(box(20f, 126f, 100f, 1.2f) ++ box(20f, 147f, 100f, 1.2f), ink.fade(0.6f))
    s

  private def back(): Sheet =
    val s = Sheet(Width, Height)
    val p = whole(0f, 9f)
    s.fill(p, linear(0f, 0f, 0f, Height)(Ink.hex(0x2a3270), Ink.hex(0x151a40)))
    // 青海波
    val field = Some(whole(9f, 4f))
    for j <- -1 to 14; i <- -1 to 6 do
      val x = i * 28f + (if j % 2 == 0 then 0f else 14f)
      val y = j * 14f + 12f
      s.fill(circle(x, y + 14f, 14f), Ink.hex(0x1c2356), in = field)
      for r <- Seq(13.4f, 9f, 4.6f) do
        s.fill(circle(x, y + 14f, r) ++ circle(x, y + 14f, r - 1.3f).flipped(x), Ink.hex(0x6c7cc4, 0.65f), in = field)
    s.fill(rim(4f, 2f, 6f) ++ rim(8f, 1f, 4f), Ink.hex(0xd8a850))
    val mark = polygon((70f, 58f), (100f, 98f), (70f, 138f), (40f, 98f))
    s.fill(mark, Ink.hex(0x8c2a2a))
    s.fill(mark ++ mark.scaled(0.9f, 70f, 98f).flipped(70f), Ink.hex(0xd8a850))
    s.fill(circle(70f, 98f, 11f) ++ circle(70f, 98f, 8f).flipped(70f) ++ circle(70f, 98f, 3.4f), Ink.hex(0xf0d08c))
    s.fill(rim(0f, 1.5f, 9f), Ink.hex(0x0a0c20, 0.9f))
    s
