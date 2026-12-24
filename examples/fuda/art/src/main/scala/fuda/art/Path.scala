package fuda.art

/** 塗る形。閉じた線の集まりで、曲線は短い線に分けて持つ。 */
final class Path private (private[art] val loops: Vector[Array[Float]]):
  def ++(o: Path): Path = Path(loops ++ o.loops)

  def moved(dx: Float, dy: Float): Path = map((x, _) => x + dx, (_, y) => y + dy)
  /** (cx, cy) を中心に、時計回りに回す (度)。 */
  def turned(deg: Double, cx: Float, cy: Float): Path =
    val s = math.sin(math.toRadians(deg)).toFloat
    val c = math.cos(math.toRadians(deg)).toFloat
    map((x, y) => cx + (x - cx) * c - (y - cy) * s, (x, y) => cy + (x - cx) * s + (y - cy) * c)
  def scaled(k: Float, cx: Float, cy: Float): Path = map((x, _) => cx + (x - cx) * k, (_, y) => cy + (y - cy) * k)
  /** x = cx で左右を返す。 */
  def flipped(cx: Float): Path = map((x, _) => 2f * cx - x, (_, y) => y)

  private def map(fx: Path.Field, fy: Path.Field): Path = Path(loops.map { a =>
    val b = new Array[Float](a.length)
    for i <- a.indices by 2 do
      b(i) = fx.at(a(i), a(i + 1))
      b(i + 1) = fy.at(a(i), a(i + 1))
    b
  })

object Path:
  /** 場所で決まる値。 */
  trait Field:
    def at(x: Float, y: Float): Float

  type Dot = (Float, Float)

  def polygon(dots: Dot*): Path = Path(Vector(dots.flatMap((x, y) => Seq(x, y)).toArray))
  def circle(cx: Float, cy: Float, r: Float): Path = ellipse(cx, cy, r, r)
  def ellipse(cx: Float, cy: Float, rx: Float, ry: Float): Path =
    val n = 24 + (math.max(rx, ry) * 0.6f).toInt
    polygon(Seq.tabulate(n) { i =>
      val t = 2 * math.Pi * i / n
      (cx + rx * math.cos(t).toFloat, cy + ry * math.sin(t).toFloat)
    }*)
  /** 角を丸めた四角。 */
  def box(x: Float, y: Float, w: Float, h: Float, r: Float = 0f): Path =
    val quarters = Seq((x + w - r, y + r, -90), (x + w - r, y + h - r, 0), (x + r, y + h - r, 90), (x + r, y + r, 180))
    val steps    = if r > 0f then 10 else 0
    polygon(quarters.flatMap { (cx, cy, from) =>
      (0 to steps).map { i =>
        val t = math.toRadians(from + 90.0 * i / math.max(1, steps))
        (cx + r * math.cos(t).toFloat, cy + r * math.sin(t).toFloat)
      }
    }*)

  /** 点をなめらかに結んで囲む。 */
  def blob(dots: Dot*): Path = polygon(smooth(dots.toVector, closed = true)*)
  /** 点をなめらかに結ぶ線。太さは始めから終わりまで、width の並びに沿って変わる。 */
  def brush(width: Float*)(dots: Dot*): Path =
    val line = smooth(dots.toVector, closed = false)
    def thick(i: Int): Float =
      val t = i.toFloat / math.max(1, line.size - 1) * (width.size - 1)
      val k = math.min(t.toInt, width.size - 1)
      width(k) + (width(math.min(k + 1, width.size - 1)) - width(k)) * (t - k)
    // 円を並べるのではなく、左右の縁をたどって 1 つの形にする
    val sides = line.indices.map { i =>
      val (ax, ay) = line(math.max(0, i - 1))
      val (bx, by) = line(math.min(line.size - 1, i + 1))
      val len = math.max(1e-4, math.hypot(bx - ax, by - ay)).toFloat
      val h   = thick(i) / 2f
      ((by - ay) / len * h, -(bx - ax) / len * h)
    }
    val (x0, y0) = line.head
    val (x1, y1) = line.last
    val edge = line.indices.map(i => (line(i)._1 + sides(i)._1, line(i)._2 + sides(i)._2)) ++
      line.indices.reverse.map(i => (line(i)._1 - sides(i)._1, line(i)._2 - sides(i)._2))
    // 両端を丸める。同じ向きに回る形どうしは、重なっても 1 つに見える
    polygon(edge*) ++ circle(x0, y0, width.head / 2f).turning(edge) ++ circle(x1, y1, width.last / 2f).turning(edge)

  extension (p: Path)
    /** edge と同じ向きに回る形にする。 */
    private def turning(edge: Seq[Dot]): Path =
      def area(ds: Seq[Dot]): Float = ds.indices.map { i =>
        val (ax, ay) = ds(i)
        val (bx, by) = ds((i + 1) % ds.size)
        ax * by - bx * ay
      }.sum
      if area(edge) >= 0f then p else Path(p.loops.map(a => a.grouped(2).toArray.reverse.flatten))

  /** Catmull-Rom で点の間を補う。 */
  private def smooth(d: Vector[Dot], closed: Boolean): Vector[Dot] =
    val n = d.size
    def at(i: Int): Dot = if closed then d(((i % n) + n) % n) else d(math.max(0, math.min(n - 1, i)))
    val spans = if closed then n else n - 1
    val curve = (0 until spans).toVector.flatMap { i =>
      val (ax, ay) = at(i - 1); val (bx, by) = at(i); val (cx, cy) = at(i + 1); val (ex, ey) = at(i + 2)
      val steps = math.max(3, math.min(24, (math.hypot(cx - bx, cy - by) / 5).toInt))
      (0 until steps).map { s =>
        val t = s.toFloat / steps
        def mix(a: Float, b: Float, c: Float, e: Float): Float =
          0.5f * (2f * b + (c - a) * t + (2f * a - 5f * b + 4f * c - e) * t * t + (3f * b - a - 3f * c + e) * t * t * t)
        (mix(ax, bx, cx, ex), mix(ay, by, cy, ey))
      }
    }
    if closed then curve else curve :+ d.last
