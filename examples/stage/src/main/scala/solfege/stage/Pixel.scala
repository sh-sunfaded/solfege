package solfege.stage

import solfege.gfx.ImageData

/** 画素 1 つの色 (0xRRGGBB) の読み取りと計算。 */
object Pixel:
  val background: Int = Stage.Background >>> 8

  def at(im: ImageData, x: Int, y: Int): Int =
    val i = (y * im.width + x) * 4
    (im.rgba(i) & 0xff) << 16 | (im.rgba(i + 1) & 0xff) << 8 | (im.rgba(i + 2) & 0xff)
  /** 範囲 (左, 上, 幅, 高さ) の中で違う画素の数。 */
  def changed(a: ImageData, b: ImageData, x: Int, y: Int, w: Int, h: Int): Int =
    (for j <- y until y + h; i <- x until x + w if at(a, i, j) != at(b, i, j) yield 1).sum
  /** 範囲を切り出した画像。 */
  def crop(im: ImageData, x: Int, y: Int, w: Int, h: Int): ImageData =
    ImageData(w, h, Array.tabulate(w * h * 4)(i => im.rgba(((y + i / (w * 4)) * im.width + x) * 4 + i % (w * 4))))
  /** どの成分の差も tolerance 以下か。 */
  def near(a: Int, b: Int, tolerance: Int): Boolean =
    (0 until 3).forall(k => math.abs(((a >> (k * 8)) & 0xff) - ((b >> (k * 8)) & 0xff)) <= tolerance)
  /** 不透明度 a (0〜1) で over を under に重ねた色。 */
  def mix(over: Int, under: Int, a: Double): Int =
    (0 until 3).map(k => math.round(((over >> (k * 8)) & 0xff) * a + ((under >> (k * 8)) & 0xff) * (1 - a)).toInt << (k * 8)).sum
