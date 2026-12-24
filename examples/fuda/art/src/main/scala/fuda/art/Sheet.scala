package fuda.art

/** 絵を塗る板。後から塗ったものが上に重なる。 */
final class Sheet(val width: Int, val height: Int):
  /** R, G, B, A の順。0〜1 で、色には alpha を掛けてある。 */
  private val px = new Array[Float](width * height * 4)
  private val cover = Mask()
  private val clip  = Mask()

  /** 形を塗る。
    * @param blur 縁をぼかす幅 (画素)。光や影に使う
    * @param in   この形の中だけに塗る
    */
  def fill(shape: Path, paint: Paint, blur: Int = 0, in: Option[Path] = None): Unit =
    cover.trace(shape, blur, width, height)
    in.foreach(clip.trace(_, 0, width, height))
    val left  = math.max(0, cover.x)
    val right = math.min(width, cover.x + cover.w)
    // 画素の数だけ回るので、ここは while で書く
    var y = math.max(0, cover.y)
    while y < math.min(height, cover.y + cover.h) do
      var x = left
      var i = (y * width + left) * 4
      while x < right do
        val part = if in.isEmpty then cover.at(x, y) else cover.at(x, y) * clip.at(x, y)
        if part > 0.002f then
          val c = paint.at(x + 0.5f, y + 0.5f)
          val a = c.a * part
          px(i) = px(i) * (1f - a) + c.r * a
          px(i + 1) = px(i + 1) * (1f - a) + c.g * a
          px(i + 2) = px(i + 2) * (1f - a) + c.b * a
          px(i + 3) = px(i + 3) * (1f - a) + a
        x += 1
        i += 4
      y += 1

  /** ほかの板を、左上を (x, y) に合わせて重ねる。 */
  def place(o: Sheet, x: Int, y: Int): Unit =
    for sy <- 0 until o.height; sx <- 0 until o.width do
      val tx = x + sx
      val ty = y + sy
      if tx >= 0 && tx < width && ty >= 0 && ty < height then
        val s = (sy * o.width + sx) * 4
        val d = (ty * width + tx) * 4
        val k = 1f - o.px(s + 3)
        for c <- 0 until 4 do px(d + c) = px(d + c) * k + o.px(s + c)

  /** 左上から R, G, B, A の順の 1 バイトずつ。色には alpha を掛けていない。 */
  def rgba: Array[Byte] =
    val out = new Array[Byte](px.length)
    var i = 0
    while i < px.length do
      val a = px(i + 3)
      if a > 0f then
        out(i) = byte(px(i) / a)
        out(i + 1) = byte(px(i + 1) / a)
        out(i + 2) = byte(px(i + 2) / a)
        out(i + 3) = byte(a)
      i += 4
    out
  private def byte(v: Float): Byte = (math.max(0f, math.min(1f, v)) * 255f + 0.5f).toInt.toByte

/** 形が各画素をどれだけ覆うか (0〜1)。(x, y) から w × h の範囲だけを持つ。
  *
  * 塗るたびに大きな配列を作り直さないように、1 つを使い回す。
  */
private final class Mask:
  var x = 0
  var y = 0
  var w = 0
  var h = 0
  private var acc = new Array[Float](0)
  private var tmp = new Array[Float](0) // ぼかしの途中
  private var sum = new Array[Float](0)

  /** この形に置き換える。width × height の板から、ぼかしても届かない所は省く。 */
  def trace(shape: Path, blur: Int, width: Int, height: Int): Unit =
    val pad = blur * 3 + 1
    var (x0, y0, x1, y1) = (Float.MaxValue, Float.MaxValue, -Float.MaxValue, -Float.MaxValue)
    shape.loops.foreach { a =>
      var i = 0
      while i < a.length do
        x0 = math.min(x0, a(i))
        x1 = math.max(x1, a(i))
        y0 = math.min(y0, a(i + 1))
        y1 = math.max(y1, a(i + 1))
        i += 2
    }
    x = math.max(math.floor(x0).toInt - pad, -2 * pad)
    y = math.max(math.floor(y0).toInt - pad, -2 * pad)
    w = math.max(0, math.min(math.ceil(x1).toInt + pad, width + 2 * pad) - x + 1)
    h = math.max(0, math.min(math.ceil(y1).toInt + pad, height + 2 * pad) - y + 1)
    val size = w * h + 2
    if acc.length < size then
      acc = new Array[Float](size)
      tmp = new Array[Float](size)
    else java.util.Arrays.fill(acc, 0, size, 0f)
    if sum.length < w then sum = new Array[Float](w)

    shape.loops.foreach { a =>
      val n = a.length
      var i = 0
      while i < n do
        edge(a(i) - x, a(i + 1) - y, a((i + 2) % n) - x, a((i + 3) % n) - y)
        i += 2
    }
    // 左から足していくと、その画素が形の中にある割合になる
    var i = 0
    while i < w * h do
      val end = i + w
      var area = 0f
      while i < end do
        area += acc(i)
        acc(i) = math.min(1f, math.abs(area))
        i += 1
    // 四角いぼかしを 3 回かけると、なめらかな山の形に近くなる
    if blur > 0 then
      for _ <- 1 to 3 do
        smearRows(blur)
        smearColumns(blur)

  def at(px: Int, py: Int): Float =
    val i = px - x
    val j = py - y
    if i < 0 || j < 0 || i >= w || j >= h then 0f else acc(j * w + i)

  /** 1 本の線の右側にできる面積の変わり目を、画素ごとに足す。範囲の外は、上下なら捨て、左右なら端に寄せる。 */
  private def edge(ax: Float, ay: Float, bx: Float, by: Float): Unit = if ay != by then
    val dir   = if ay < by then 1f else -1f
    val tx    = if ay < by then ax else bx
    val ex    = if ay < by then bx else ax
    val top   = math.min(ay, by)
    val end   = math.min(math.max(ay, by), h.toFloat)
    val slope = (ex - tx) / (math.max(ay, by) - top)
    val ty    = math.max(0f, top)
    var at    = tx + (ty - top) * slope
    var row   = ty.toInt
    while row < end do
      val dy   = math.min(row + 1f, end) - math.max(row.toFloat, ty)
      val next = at + slope * dy
      across(row * w, math.max(0f, math.min(w - 1f, at)), math.max(0f, math.min(w - 1f, next)), dy * dir)
      at = next
      row += 1

  /** 1 行の中を a から b へ横切る線。d は、その行で進む高さ。 */
  private def across(from: Int, a: Float, b: Float, d: Float): Unit =
    val lo = math.min(a, b)
    val hi = math.max(a, b)
    val l  = lo.toInt
    val r  = math.ceil(hi).toInt
    val i  = from + l
    if r <= l + 1 then
      val mid = (a + b) / 2f - l
      acc(i) += d * (1f - mid)
      acc(i + 1) += d * mid
    else
      val s  = 1f / (hi - lo)
      val lf = lo - l
      val rf = hi - r + 1f
      val a0 = 0.5f * s * (1f - lf) * (1f - lf)
      val am = 0.5f * s * rf * rf
      acc(i) += d * a0
      if r == l + 2 then acc(i + 1) += d * (1f - a0 - am)
      else
        val a1 = s * (1.5f - lf)
        acc(i + 1) += d * (a1 - a0)
        var k = 2
        while k < r - l - 1 do
          acc(i + k) += d * s
          k += 1
        acc(i + r - l - 1) += d * (1f - (a1 + (r - l - 3) * s) - am)
      acc(i + r - l) += d * am

  /** 横にならす。 */
  private def smearRows(blur: Int): Unit =
    val k = 1f / (2 * blur + 1)
    var from = 0
    while from < w * h do
      var total = 0f
      var i = 0
      while i < math.min(blur, w) do
        total += acc(from + i)
        i += 1
      i = 0
      while i < w do
        if i + blur < w then total += acc(from + i + blur)
        if i - blur - 1 >= 0 then total -= acc(from + i - blur - 1)
        tmp(from + i) = total * k
        i += 1
      from += w
    swap()

  /** 縦にならす。1 列ずつではなく、行ごとにすべての列を進める (メモリを順に読むので速い)。 */
  private def smearColumns(blur: Int): Unit =
    val k = 1f / (2 * blur + 1)
    java.util.Arrays.fill(sum, 0, w, 0f)
    def add(row: Int, sign: Float): Unit = if row >= 0 && row < h then
      val from = row * w
      var i = 0
      while i < w do
        sum(i) += acc(from + i) * sign
        i += 1
    for row <- 0 until blur do add(row, 1f)
    var row = 0
    while row < h do
      add(row + blur, 1f)
      add(row - blur - 1, -1f)
      val from = row * w
      var i = 0
      while i < w do
        tmp(from + i) = sum(i) * k
        i += 1
      row += 1
    swap()

  private def swap(): Unit =
    val t = acc
    acc = tmp
    tmp = t
