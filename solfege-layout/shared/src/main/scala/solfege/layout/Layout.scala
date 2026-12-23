package solfege.layout

import solfege.ir.*

/** 計算済みの矩形。添字は `TreeNode.index`。位置は親の左上の角からで、スクロールは含まない。
  *
  * 画面上の角が画素の格子に載るように丸めてある (枠線や文字がにじまないように)。
  */
final class Rects:
  private var xs = new Array[Float](0)
  private var ys = new Array[Float](0)
  private var ws = new Array[Float](0)
  private var hs = new Array[Float](0)
  // 中身の広がり (枠の内側の角から、子の右端・下端まで)
  private var cw = new Array[Float](0)
  private var ch = new Array[Float](0)

  def x(i: Int): Float = xs(i)
  def y(i: Int): Float = ys(i)
  def w(i: Int): Float = ws(i)
  def h(i: Int): Float = hs(i)
  def contentW(i: Int): Float = cw(i)
  def contentH(i: Int): Float = ch(i)

  private[layout] def ensure(capacity: Int): Unit =
    if xs.length < capacity then
      def grow(a: Array[Float]) = java.util.Arrays.copyOf(a, capacity)
      xs = grow(xs)
      ys = grow(ys)
      ws = grow(ws)
      hs = grow(hs)
      cw = grow(cw)
      ch = grow(ch)

  /** 書き込む。前と違ったら true。桁あふれと非数は端に寄せて、描画側に渡さない。 */
  private[layout] def set(i: Int, x: Float, y: Float, w: Float, h: Float): Boolean =
    val nx = Rects.bounded(x)
    val ny = Rects.bounded(y)
    val nw = math.max(0f, Rects.bounded(w))
    val nh = math.max(0f, Rects.bounded(h))
    if xs(i) == nx && ys(i) == ny && ws(i) == nw && hs(i) == nh then false
    else
      xs(i) = nx
      ys(i) = ny
      ws(i) = nw
      hs(i) = nh
      true

  private[layout] def setContent(i: Int, w: Float, h: Float): Unit =
    cw(i) = Rects.bounded(w)
    ch(i) = Rects.bounded(h)

object Rects:
  /** 入れ子で掛け合わさっても i32 に収まる上限。 */
  inline val Max = 1.0e7f
  private def bounded(v: Float): Float =
    if v != v then 0f else if v > Max then Max else if v < -Max then -Max else v

/** 木の大きさと位置を決める部品。 */
trait LayoutEngine:
  /** 木の変化を反映して計算し直す。矩形が 1 つでも変わったら true。大きさは UI サーフェス (px)。
    *
    * `tree` の dirty は、前回呼んでからの変化をすべて含んでいること。
    */
  def run(tree: RetainedTree, width: Float, height: Float): Either[String, Boolean]
  def rects: Rects
  /** 文字の寸法が変わった (フォントを読み込んだ)。次の `run` ですべて計算し直す。 */
  def invalidate(): Unit
  def close(): Unit

/** 位置と大きさをそのまま読むだけのレイアウト。フレックスボックス (Yoga) を使わない単体テストと、内蔵のフォールバック画面で使う。
  *
  * 見るのは Left / Top / Right / Bottom / Width / Height と BorderWidth、Display だけ。基準は親の枠の内側で、
  * CSS の `position: absolute` と同じ値になる。大きさが auto のときは、両側の位置が決まっていればその間を埋め、
  * 決まっていなければ中身 (文字列など) の大きさ、それも無ければ 0 にする。端数は画面上の角の位置で丸めるので、
  * 隣り合う要素の間に隙間や重なりはできない。
  */
final class AbsoluteLayout(measure: Measure = Measure.none) extends LayoutEngine:
  val rects: Rects = Rects()
  /** 計算し直した回数。変化がないフレームでは増えない。 */
  var runs = 0L
  private var changed = false
  private var lastW = -1f
  private var lastH = -1f

  def run(tree: RetainedTree, width: Float, height: Float): Either[String, Boolean] =
    if width == lastW && height == lastH && !AbsoluteLayout.affected(tree) then Right(false)
    else
      lastW = width
      lastH = height
      changed = false
      runs += 1
      rects.ensure(tree.capacity)
      var l = 0
      while l < Layer.Count do
        val root = tree.root(AbsoluteLayout.layers(l))
        if rects.set(root.index, 0f, 0f, width, height) then changed = true
        children(root, 0f, 0f, width, height)
        l += 1
      Right(changed)

  def invalidate(): Unit = lastW = -1f
  def close(): Unit = ()

  /** n の子を並べる。(ax, ay) は n の画面上の位置、w × h は大きさで、どちらも丸める前の値。 */
  private def children(n: TreeNode, ax: Float, ay: Float, w: Float, h: Float): Unit =
    val border = n.f32(Props.BorderWidth)
    val iw = math.max(0f, w - border * 2f)
    val ih = math.max(0f, h - border * 2f)
    var right  = 0f
    var bottom = 0f
    var i = 0
    while i < n.childCount do
      val c = n.child(i)
      place(c, ax, ay, border, iw, ih)
      right = math.max(right, rects.x(c.index) + rects.w(c.index) - border)
      bottom = math.max(bottom, rects.y(c.index) + rects.h(c.index) - border)
      i += 1
    rects.setContent(n.index, right, bottom)

  private def place(c: TreeNode, ax: Float, ay: Float, border: Float, iw: Float, ih: Float): Unit =
    if c.get(Props.Display) == Display.None then hide(c)
    else
      val l = AbsoluteLayout.resolve(c.get(Props.Left), iw)
      val t = AbsoluteLayout.resolve(c.get(Props.Top), ih)
      val r = AbsoluteLayout.resolve(c.get(Props.Right), iw)
      val b = AbsoluteLayout.resolve(c.get(Props.Bottom), ih)
      var w = AbsoluteLayout.resolve(c.get(Props.Width), iw)
      var h = AbsoluteLayout.resolve(c.get(Props.Height), ih)
      if w.isNaN && !l.isNaN && !r.isNaN then w = iw - l - r
      if h.isNaN && !t.isNaN && !b.isNaN then h = ih - t - b
      if w.isNaN || h.isNaN then
        val edge = c.f32(Props.BorderWidth) * 2f
        val size = measure(c, if w.isNaN then Measure.Unbounded else math.max(0f, w - edge))
        if w.isNaN then w = size.x + edge
        if h.isNaN then h = size.y + edge
      w = math.max(0f, w)
      h = math.max(0f, h)
      val x  = ax + border + (if !l.isNaN then l else if !r.isNaN then iw - r - w else 0f)
      val y  = ay + border + (if !t.isNaN then t else if !b.isNaN then ih - b - h else 0f)
      val sx = AbsoluteLayout.snap(x)
      val sy = AbsoluteLayout.snap(y)
      if rects.set(
          c.index, sx - AbsoluteLayout.snap(ax), sy - AbsoluteLayout.snap(ay),
          AbsoluteLayout.snap(x + w) - sx, AbsoluteLayout.snap(y + h) - sy
        )
      then changed = true
      children(c, x, y, w, h)

  /** display=none の部分木は大きさ 0 にする。 */
  private def hide(c: TreeNode): Unit =
    if rects.set(c.index, 0f, 0f, 0f, 0f) then changed = true
    rects.setContent(c.index, 0f, 0f)
    var i = 0
    while i < c.childCount do
      hide(c.child(i))
      i += 1

object AbsoluteLayout:
  private val layers: Array[Layer] = Layer.values

  /** 前のフレームからレイアウトに関わる変化があったか。 */
  private[layout] def affected(tree: RetainedTree): Boolean =
    val bits = TreeNode.DirtyLayout | TreeNode.DirtyText | TreeNode.DirtyChildren | TreeNode.DirtyNew
    var i = 0
    while i < tree.dirtyCount && (tree.dirtyBitsOf(tree.dirtyNode(i)) & bits) == 0 do i += 1
    i < tree.dirtyCount

  private def snap(v: Float): Float = math.floor(v + 0.5).toFloat

  /** px に直す。auto は NaN。 */
  private def resolve(d: Dim, base: Float): Float = d.unit match
    case Dim.UnitPx      => d.value
    case Dim.UnitPercent => d.value * base / 100f
    case _               => Float.NaN

/** 中身から大きさが決まるノード (テキスト) の測り方。 */
trait Measure:
  /** 幅 maxWidth (`Unbounded` なら制限なし) に収めたときの大きさ。どちらも枠は含まない。 */
  def apply(n: TreeNode, maxWidth: Float): Vec2

object Measure:
  inline val Unbounded = Float.PositiveInfinity
  val none: Measure = (_, _) => Vec2.zero
