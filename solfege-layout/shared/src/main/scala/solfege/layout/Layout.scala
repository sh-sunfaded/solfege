package solfege.layout

import solfege.ir.*

/** 計算済みの矩形。添字は `TreeNode.index`。位置は親の左上の角からで、スクロールは含まない。
  *
  * 画面上の角が画素の格子に載るように丸めてある (枠線や文字がにじまないように)。丸めるのは大きさではなく角の位置なので、
  * 隣り合う要素の間に隙間や重なりはできない。
  */
final class Rects:
  private var xs = new Array[Float](0)
  private var ys = new Array[Float](0)
  private var ws = new Array[Float](0)
  private var hs = new Array[Float](0)
  // 中身の広がり (枠の内側の角から)
  private var cw = new Array[Float](0)
  private var ch = new Array[Float](0)
  // 文字を組む範囲
  private var tx = new Array[Float](0)
  private var ty = new Array[Float](0)
  private var tw = new Array[Float](0)
  private var tl = new Array[Float](0)
  // はみ出した子孫まで含めた右端と下端 (丸める前の画面上の位置)
  private var farX = new Array[Float](0)
  private var farY = new Array[Float](0)

  def x(i: Int): Float = xs(i)
  def y(i: Int): Float = ys(i)
  def w(i: Int): Float = ws(i)
  def h(i: Int): Float = hs(i)

  /** スクロールして見せる中身の大きさ。流れの中の子の外側の余白、入れ物の内側の余白、切り取られずにはみ出した子孫を含む。 */
  def contentW(i: Int): Float = cw(i)
  def contentH(i: Int): Float = ch(i)

  // ---- 文字を組む範囲 (テキストのノードだけ)。枠と余白の内側 ----
  /** ノードの左上から、文字を組む範囲の左上まで。 */
  def textX(i: Int): Float = tx(i)
  def textY(i: Int): Float = ty(i)
  /** 行を寄せる幅。 */
  def textW(i: Int): Float = tw(i)
  /** 折り返す幅。丸める前の値なので、大きさを測ったときと同じ所で折り返す。 */
  def wrapW(i: Int): Float = tl(i)

  private[layout] def ensure(capacity: Int): Unit =
    if xs.length < capacity then
      def grow(a: Array[Float]) = java.util.Arrays.copyOf(a, capacity)
      xs = grow(xs)
      ys = grow(ys)
      ws = grow(ws)
      hs = grow(hs)
      cw = grow(cw)
      ch = grow(ch)
      tx = grow(tx)
      ty = grow(ty)
      tw = grow(tw)
      tl = grow(tl)
      farX = grow(farX)
      farY = grow(farY)

  /** 画面上の位置 (x, y) と大きさから矩形を書き込む。(px, py) は親の画面上の位置で、どれも丸める前の値。前と違ったら true。
    *
    * 桁あふれと非数は端に寄せて、描画側に渡さない。
    */
  private[layout] def place(i: Int, px: Float, py: Float, x: Float, y: Float, w: Float, h: Float): Boolean =
    val sx = Rects.snap(x)
    val sy = Rects.snap(y)
    val nx = Rects.bounded(sx - Rects.snap(px))
    val ny = Rects.bounded(sy - Rects.snap(py))
    val nw = math.max(0f, Rects.bounded(Rects.snap(x + w) - sx))
    val nh = math.max(0f, Rects.bounded(Rects.snap(y + h) - sy))
    if xs(i) == nx && ys(i) == ny && ws(i) == nw && hs(i) == nh then false
    else
      xs(i) = nx
      ys(i) = ny
      ws(i) = nw
      hs(i) = nh
      true

  /** 大きさのない要素にする (display = none と、まだ計算していないもの)。前と違ったら true。 */
  private[layout] def vanish(i: Int): Boolean =
    cw(i) = 0f
    ch(i) = 0f
    place(i, 0f, 0f, 0f, 0f, 0f, 0f)

  /** 文字を組む範囲。(x, y) はノードの画面上の位置、(left, top) はそこから範囲の左上まで、w は範囲の幅で、どれも丸める前の値。 */
  private[layout] def placeText(i: Int, x: Float, y: Float, left: Float, top: Float, w: Float): Unit =
    val sx = Rects.snap(x + left)
    tx(i) = Rects.bounded(sx - Rects.snap(x))
    ty(i) = Rects.bounded(Rects.snap(y + top) - Rects.snap(y))
    tw(i) = math.max(0f, Rects.bounded(Rects.snap(x + left + w) - sx))
    tl(i) = math.max(0f, Rects.bounded(w))

  /** 中身の広がり。(right, bottom) は中身の終わり、(endX, endY) は枠の内側の右下で、どちらも丸める前の画面上の位置。
    *
    * 2 つが同じなら、広がりは見えている範囲とちょうど同じになる (丸めのせいで 1 px だけ動くことがないように)。
    */
  private[layout] def placeContent(i: Int, border: Float, right: Float, bottom: Float, endX: Float, endY: Float): Unit =
    cw(i) = math.max(0f, Rects.bounded(ws(i) - border * 2f + Rects.snap(right) - Rects.snap(endX)))
    ch(i) = math.max(0f, Rects.bounded(hs(i) - border * 2f + Rects.snap(bottom) - Rects.snap(endY)))

  private[layout] def far(i: Int, x: Float, y: Float): Unit =
    farX(i) = x
    farY(i) = y
  private[layout] def farRight(i: Int): Float  = farX(i)
  private[layout] def farBottom(i: Int): Float = farY(i)

object Rects:
  /** 入れ子で掛け合わさっても i32 に収まる上限。 */
  inline val Max = 1.0e7f
  private def bounded(v: Float): Float =
    if v != v then 0f else if v > Max then Max else if v < -Max then -Max else v
  private def snap(v: Float): Float = math.floor(v + 0.5).toFloat

/** 位置と大きさを決められなかった理由。 */
enum LayoutError derives CanEqual:
  /** 手間が上限 (`Limits.maxLayoutWork`) を超えたので、途中でやめた。機械の速さにはよらず、同じ木なら何度やっても同じ。 */
  case TooMuchWork(most: Int)
  case Failed(reason: String)

/** 木の大きさと位置を決める部品。 */
trait LayoutEngine:
  /** 木の変化を反映して計算し直す。矩形が 1 つでも変わったら true。大きさは UI サーフェス (px)。
    *
    * `tree` の dirty は、前回呼んでからの変化をすべて含んでいること。失敗しても `rects` は読める (増えた要素の大きさは 0)。
    */
  def run(tree: RetainedTree, width: Float, height: Float): Either[LayoutError, Boolean]
  def rects: Rects
  /** 文字の寸法が変わった (フォントを読み込んだ)。次の `run` ですべて計算し直す。 */
  def invalidate(): Unit
  def close(): Unit

object LayoutEngine:
  /** 中身を枠の内側で切り取るか。スクロールする入れ物は必ず切り取る。 */
  def clips(n: TreeNode): Boolean = n.get(Props.Overflow) == Overflow.Hidden || n.get(Props.ScrollAxis) != ScrollAxis.None

/** 中身から大きさが決まるノード (テキスト) の測り方。 */
trait Measure:
  /** 幅 maxWidth (`Unbounded` なら制限なし) に収めたときの大きさ。どちらも枠と余白は含まない。 */
  def apply(n: TreeNode, maxWidth: Float): Vec2
  /** 幅 width に組んだときの、中身の上端から 1 行目のベースラインまで。 */
  def baseline(n: TreeNode, width: Float): Float = apply(n, width).y

object Measure:
  inline val Unbounded = Float.PositiveInfinity
  val none: Measure = (_, _) => Vec2.zero

/** 画像に指定された大きさ。幅も高さも指定がなければ切り出しの大きさ (px)、片方だけなら、もう片方を縦横比で決める。
  *
  * 入れ物の `alignItems` が `Stretch` でも引き伸ばさない (CSS と違い、アイコンが入れ物の幅いっぱいに広がらない)。
  */
private[layout] final class ImageSize(n: TreeNode):
  private val natural = n.get(Props.ImageSrcSize)
  private val known   = natural.x > 0f && natural.y > 0f
  private val aspect  = n.f32(Props.AspectRatio)
  private val w       = n.get(Props.Width)
  private val h       = n.get(Props.Height)
  private val free    = known && w == Dim.auto && h == Dim.auto

  val width: Dim  = if free then Dim.px(natural.x) else w
  val height: Dim = if free && aspect == 0f then Dim.px(natural.y) else h
  /** 幅 ÷ 高さ。0 なら縦横比では決めない。 */
  val ratio: Float = if aspect == 0f && known && (width == Dim.auto) != (height == Dim.auto) then natural.x / natural.y else aspect

/** 位置と大きさをそのまま読むだけのレイアウト。フレックスボックス (Yoga) を使わない単体テストで使う。
  *
  * 見るのは Left / Top / Right / Bottom / Width / Height と BorderWidth、Display、画像の AspectRatio だけ。基準は親の枠の内側で、
  * CSS の `position: absolute` と同じ値になる。大きさが auto のときは、両側の位置が決まっていればその間を埋め、
  * 決まっていなければ中身 (文字列や画像) の大きさ、それも無ければ 0 にする。
  */
final class AbsoluteLayout(measure: Measure = Measure.none) extends LayoutEngine:
  val rects: Rects = Rects()
  /** 計算し直した回数。変化がないフレームでは増えない。 */
  var runs = 0L
  private var changed = false
  private var lastW = -1f
  private var lastH = -1f

  def run(tree: RetainedTree, width: Float, height: Float): Either[LayoutError, Boolean] =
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
        if rects.place(root.index, 0f, 0f, 0f, 0f, width, height) then changed = true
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
    var right  = ax + border
    var bottom = ay + border
    var i = 0
    while i < n.childCount do
      val c = n.child(i)
      if c.get(Props.Display) == Display.None then hide(c)
      else
        place(c, ax, ay, border, iw, ih)
        right = math.max(right, rects.farRight(c.index))
        bottom = math.max(bottom, rects.farBottom(c.index))
      i += 1
    rects.placeContent(n.index, border, right, bottom, ax + w - border, ay + h - border)
    if LayoutEngine.clips(n) then rects.far(n.index, ax + w, ay + h)
    else rects.far(n.index, math.max(ax + w, right), math.max(ay + h, bottom))

  private def place(c: TreeNode, ax: Float, ay: Float, border: Float, iw: Float, ih: Float): Unit =
    val l = AbsoluteLayout.resolve(c.get(Props.Left), iw)
    val t = AbsoluteLayout.resolve(c.get(Props.Top), ih)
    val r = AbsoluteLayout.resolve(c.get(Props.Right), iw)
    val b = AbsoluteLayout.resolve(c.get(Props.Bottom), ih)
    var w = Float.NaN
    var h = Float.NaN
    if c.kind == NodeKind.Image.code then
      val size = ImageSize(c)
      w = AbsoluteLayout.resolve(size.width, iw)
      h = AbsoluteLayout.resolve(size.height, ih)
      if w.isNaN && size.ratio > 0f then w = h * size.ratio
      if h.isNaN && size.ratio > 0f then h = w / size.ratio
    else
      w = AbsoluteLayout.resolve(c.get(Props.Width), iw)
      h = AbsoluteLayout.resolve(c.get(Props.Height), ih)
    if w.isNaN && !l.isNaN && !r.isNaN then w = iw - l - r
    if h.isNaN && !t.isNaN && !b.isNaN then h = ih - t - b
    val edge = c.f32(Props.BorderWidth)
    if w.isNaN || h.isNaN then
      val size = measure(c, if w.isNaN then Measure.Unbounded else math.max(0f, w - edge * 2f))
      if w.isNaN then w = size.x + edge * 2f
      if h.isNaN then h = size.y + edge * 2f
    w = math.max(0f, w)
    h = math.max(0f, h)
    val x = ax + border + (if !l.isNaN then l else if !r.isNaN then iw - r - w else 0f)
    val y = ay + border + (if !t.isNaN then t else if !b.isNaN then ih - b - h else 0f)
    if rects.place(c.index, ax, ay, x, y, w, h) then changed = true
    if c.kind == NodeKind.Text.code then rects.placeText(c.index, x, y, edge, edge, w - edge * 2f)
    children(c, x, y, w, h)

  /** display = none の部分木は大きさ 0 にする。 */
  private def hide(c: TreeNode): Unit =
    if rects.vanish(c.index) then changed = true
    var i = 0
    while i < c.childCount do
      hide(c.child(i))
      i += 1

object AbsoluteLayout:
  private val layers: Array[Layer] = Layer.values

  /** 前のフレームからレイアウトに関わる変化があったか。 */
  private def affected(tree: RetainedTree): Boolean =
    val bits = TreeNode.DirtyLayout | TreeNode.DirtyText | TreeNode.DirtyChildren | TreeNode.DirtyNew
    var i = 0
    while i < tree.dirtyCount && (tree.dirtyBitsOf(tree.dirtyNode(i)) & bits) == 0 do i += 1
    i < tree.dirtyCount

  /** px に直す。auto は NaN。 */
  private def resolve(d: Dim, base: Float): Float = d.unit match
    case Dim.UnitPx      => d.value
    case Dim.UnitPercent => d.value * base / 100f
    case _               => Float.NaN
