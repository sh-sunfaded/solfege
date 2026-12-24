package fuda.art

/** 塗り方。場所から色が決まる。 */
trait Paint:
  def at(x: Float, y: Float): Ink

/** 色。0〜1 で、alpha は掛けていない。そのまま渡せば、一色で塗る。 */
final case class Ink(r: Float, g: Float, b: Float, a: Float = 1f) extends Paint:
  def at(x: Float, y: Float): Ink = this
  def fade(k: Float): Ink = copy(a = a * k)
  def to(o: Ink, t: Float): Ink = Ink(r + (o.r - r) * t, g + (o.g - g) * t, b + (o.b - b) * t, a + (o.a - a) * t)
object Ink:
  def hex(rgb: Int, a: Float = 1f): Ink = Ink(((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f, a)

object Paint:
  /** 場所ごとの 0〜1 の値を、色の並びに当てはめる。 */
  private final class Ramp(inks: Seq[Ink], field: Path.Field) extends Paint:
    // 画素ごとに色を作らないように、先に 256 段に分けておく
    private val steps = Array.tabulate(256) { i =>
      val t = i / 255f * (inks.size - 1)
      val k = math.min(t.toInt, inks.size - 2)
      inks(k).to(inks(k + 1), t - k)
    }
    def at(x: Float, y: Float): Ink =
      val t = field.at(x, y)
      steps(if t <= 0f then 0 else if t >= 1f then 255 else (t * 255f + 0.5f).toInt)

  /** (x0, y0) から (x1, y1) へ移る。 */
  def linear(x0: Float, y0: Float, x1: Float, y1: Float)(inks: Ink*): Paint =
    val dx = x1 - x0
    val dy = y1 - y0
    val n  = dx * dx + dy * dy
    Ramp(inks, (x, y) => ((x - x0) * dx + (y - y0) * dy) / n)
  /** (cx, cy) から外へ移る。 */
  def radial(cx: Float, cy: Float, r: Float)(inks: Ink*): Paint =
    Ramp(inks, (x, y) => math.sqrt((x - cx) * (x - cx) + (y - cy) * (y - cy)).toFloat / r)
  /** 細かなむら。sx と sy は、むらの幅と高さ。 */
  def grain(sx: Float, sy: Float, seed: Int)(inks: Ink*): Paint =
    Ramp(inks, (x, y) => noise(x / sx, y / sy, seed) * 0.65f + noise(x / sx * 2.3f, y / sy * 2.3f, seed + 7) * 0.35f)

  /** なめらかにつながる乱数 (0〜1)。 */
  def noise(x: Float, y: Float, seed: Int): Float =
    val ix = math.floor(x).toInt
    val iy = math.floor(y).toInt
    def soft(t: Float): Float = t * t * (3f - 2f * t)
    val u = soft(x - ix)
    val v = soft(y - iy)
    def dot(i: Int, j: Int): Float =
      var h = i * 374761393 + j * 668265263 + seed * 1274126177
      h = (h ^ (h >>> 13)) * 1274126177
      ((h ^ (h >>> 16)) & 0xffff) / 65535f
    val top = dot(ix, iy) + (dot(ix + 1, iy) - dot(ix, iy)) * u
    val low = dot(ix, iy + 1) + (dot(ix + 1, iy + 1) - dot(ix, iy + 1)) * u
    top + (low - top) * v
