package solfege.layout

import scala.scalanative.unsafe.*
import scala.util.control.NonFatal

import solfege.ir.*

/** フレックスボックスのレイアウト (SPEC §6.1)。計算は Yoga が行う。1 つのスレッドから、1 つの木だけに使うこと。
  *
  * 木の変化を `TreeListener` で受け取って Yoga の木に写し、変わった所と、その影響を受ける所だけを計算し直す。
  * 結果は、木をはじめから計算した場合と同じになる (差分適用 = 全置換)。
  */
final class YogaLayout private (handle: YogaShim.Handle, measure: Measure) extends LayoutEngine:
  import YogaLayout.*
  import YogaShim.*

  val rects: Rects = Rects()
  /** 計算し直した回数。変化がないフレームでは増えない。 */
  var runs = 0L
  /** 文字の大きさを測った回数。 */
  var measured = 0L

  private var tree: Option[RetainedTree] = None
  private var stale   = true  // Yoga の木を作り直す (最初と、フォントが変わったときと、失敗した後)
  private var pending = true  // 前の計算から、レイアウトに関わる変化があった
  private var changed = false // 前に報告してから、矩形が変わった
  private var closed  = false
  private var lastW   = -1f
  private var lastH   = -1f
  /** 計算の途中で起きた例外。C++ のフレームを越えて投げるわけにいかないので、ここに控える。 */
  private var failure: Option[Throwable] = None
  // 丸める前の、画面上の位置と、外側の余白まで含めた右端と下端
  private var xs   = new Array[Float](0)
  private var ys   = new Array[Float](0)
  private var ends = new Array[Float](0)
  private var tail = new Array[Float](0)
  private val out  = new Array[Float](10)

  def run(t: RetainedTree, width: Float, height: Float): Either[String, Boolean] =
    if closed then Left("終了したレイアウトは使えません")
    else if tree.exists(_ ne t) then Left("別の木には使えません")
    else
      if tree.isEmpty then
        tree = Some(t)
        t.addListener(follower)
      reserve(t.capacity)
      if width == lastW && height == lastH && !pending then Right(false)
      else
        lastW = width
        lastH = height
        pending = false
        runs += 1
        if (!stale || rebuild(t)) && compute(width, height) then
          var l = 0
          while l < Layer.Count do
            visit(t.root(layers(l)), 0f, 0f, 0f, 0f, false)
            l += 1
          val any = changed
          changed = false
          Right(any)
        else
          // Yoga の木は途中まで変わっているかもしれない。次に変化があったときに作り直す
          stale = true
          val reason = failure.fold(fromCString(slf_layout_error(handle)))(_.toString)
          failure = None
          Left(reason)

  def invalidate(): Unit =
    stale = true
    pending = true

  def close(): Unit =
    if !closed then
      closed = true
      slf_layout_free(handle)

  private def reserve(capacity: Int): Unit =
    rects.ensure(capacity)
    if xs.length < capacity then
      xs = java.util.Arrays.copyOf(xs, capacity)
      ys = java.util.Arrays.copyOf(ys, capacity)
      ends = java.util.Arrays.copyOf(ends, capacity)
      tail = java.util.Arrays.copyOf(tail, capacity)

  // ---- 木を写す ----
  /** Yoga を呼んだ結果を受け取る。失敗したら、作り直すまで写すのをやめる。 */
  private def tell(code: Int): Unit =
    pending = true
    if code != 0 then stale = true

  private object follower extends TreeListener:
    override def nodeAdded(n: TreeNode, index: Int): Unit =
      tree.foreach(t => reserve(t.capacity))
      vanish(n) // 計算に失敗しても、前にこの番号を使っていた要素の場所には描かない
      pending = true
      if !stale then tell(slf_layout_add(handle, n.index, n.parent.index, index, n.kind))
    override def nodeRemoving(n: TreeNode): Unit =
      pending = true
      if !stale then tell(slf_layout_remove(handle, n.index))
    override def nodeMoved(n: TreeNode, from: TreeNode, index: Int): Unit =
      vanish(n)
      pending = true
      if !stale then tell(slf_layout_move(handle, n.index, n.parent.index, index))
    override def propChanged(n: TreeNode, propId: Int): Unit = if inLayout(propId) then
      pending = true
      if !stale then put(n, propId)
    override def textChanged(n: TreeNode): Unit =
      pending = true
      if !stale then tell(slf_layout_touch(handle, n.index))

  /** 1 つの値を写す。 */
  private def put(n: TreeNode, propId: Int): Unit =
    if (PropTable.groupOf(propId) & PropTable.GText) != 0 then tell(slf_layout_touch(handle, n.index))
    else if propId == Props.Overflow.id || propId == Props.ScrollAxis.id then
      send(n, Props.Overflow.id, if n.get(Props.ScrollAxis) != ScrollAxis.None then OverflowScroll else n.raw(Props.Overflow))
    else if propId == Props.PositionType.id then
      send(n, propId, n.valueOf(propId))
      Insets.foreach(p => send(n, p.id, if relative(n) then Unset else n.raw(p)))
    else if propId >= Props.Left.id && propId <= Props.Bottom.id && relative(n) then tell(slf_layout_touch(handle, n.index))
    else if n.kind == NodeKind.Image.code && (propId == Props.Width.id || propId == Props.Height.id ||
        propId == Props.AspectRatio.id || propId == Props.ImageSrcSize.id)
    then image(n)
    else if propId == Props.MinWidth.id || propId == Props.MaxWidth.id then limits(n, Props.MinWidth, Props.MaxWidth)
    else if propId == Props.MinHeight.id || propId == Props.MaxHeight.id then limits(n, Props.MinHeight, Props.MaxHeight)
    else send(n, propId, n.valueOf(propId))

  private def send(n: TreeNode, propId: Int, raw: Long): Unit = tell(slf_layout_set(handle, n.index, propId, raw))

  /** 最小が最大より大きければ、最小に合わせる (CSS と同じ)。Yoga は、そのどちらを取るかが計算の途中で変わる。 */
  private def limits(n: TreeNode, min: Prop[?, Dim], max: Prop[?, Dim]): Unit =
    val lo = n.get(min)
    val hi = n.get(max)
    send(n, min.id, n.raw(min))
    send(n, max.id, if lo.unit == hi.unit && lo.unit != Dim.UnitAuto && lo.value > hi.value then n.raw(min) else n.raw(max))

  private def image(n: TreeNode): Unit =
    val size = ImageSize(n)
    send(n, Props.Width.id, summon[Bits[Dim]].to(size.width))
    send(n, Props.Height.id, summon[Bits[Dim]].to(size.height))
    send(n, Props.AspectRatio.id, F32.pack(size.ratio))

  /** Yoga の木をはじめから作る。 */
  private def rebuild(t: RetainedTree): Boolean =
    stale = false
    tell(slf_layout_reset(handle))
    def add(n: TreeNode, at: Int): Unit =
      tell(slf_layout_add(handle, n.index, n.parent.index, at, n.kind))
      if n.kind == NodeKind.Image.code then image(n)
      var p = Props.Display.id
      while p <= Props.Overflow.id do
        if n.valueOf(p) != PropTable.default(p) then put(n, p)
        p += 1
      if n.get(Props.ScrollAxis) != ScrollAxis.None then put(n, Props.ScrollAxis.id)
      kids(n)
    def kids(n: TreeNode): Unit =
      var i = 0
      while i < n.childCount && !stale do
        add(n.child(i), i)
        i += 1
    layers.foreach(l => kids(t.root(l)))
    pending = false
    !stale

  /** 子孫まで、大きさのない要素にする。消えている要素と、まだ並べていないもの。 */
  private def vanish(n: TreeNode): Unit =
    val i = n.index
    if rects.vanish(i) then changed = true
    xs(i) = Float.NaN // 次に並べるときは、子孫までたどる
    var k = 0
    while k < n.childCount do
      vanish(n.child(k))
      k += 1

  // ---- 計算する ----
  private def compute(width: Float, height: Float): Boolean =
    running = Some(this)
    val code = slf_layout_run(handle, width, height)
    running = None
    code == 0 && failure.isEmpty

  /** 結果を読む。計算し直したノードと、親の位置が変わった (forced) ノードだけをたどる。
    *
    * (px, py) は親の画面上の位置、(pw, ph) は親の中身を置く範囲の大きさ (枠と余白の内側)。
    */
  private def visit(n: TreeNode, px: Float, py: Float, pw: Float, ph: Float, forced: Boolean): Unit =
    val i = n.index
    if slf_layout_read(handle, i, out.at(0)) == 0 && !forced then ()
    else if n.get(Props.Display) == Display.None then vanish(n)
    else
      // 並べた位置と、そこから相対位置 (left など) だけずらした位置。ずらしても、ほかの要素の並びは変わらない
      val flowX = px + out(0)
      val flowY = py + out(1)
      val shifts = relative(n)
      val x = if shifts then flowX + shift(n.get(Props.Left), n.get(Props.Right), pw) else flowX
      val y = if shifts then flowY + shift(n.get(Props.Top), n.get(Props.Bottom), ph) else flowY
      val w = out(2)
      val h = out(3)
      val left   = out(4)
      val top    = out(5)
      val right  = out(6)
      val bottom = out(7)
      val moved  = x != xs(i) || y != ys(i)
      val border = n.f32(Props.BorderWidth)
      xs(i) = x
      ys(i) = y
      ends(i) = flowX + w + out(8)
      tail(i) = flowY + h + out(9)
      if rects.place(i, px, py, x, y, w, h) then changed = true
      if n.kind == NodeKind.Text.code then
        rects.placeText(i, x, y, border + left, border + top, w - border * 2f - left - right)
      // 子孫の右端と下端。見えているところと、入れ物の余白まで含めてスクロールで見せるところ
      var farX  = x + border
      var farY  = y + border
      var endX  = farX
      var endY  = farY
      val innerW = math.max(0f, w - border * 2f - left - right)
      val innerH = math.max(0f, h - border * 2f - top - bottom)
      var k = 0
      while k < n.childCount do
        val c = n.child(k)
        visit(c, x, y, innerW, innerH, moved)
        if c.get(Props.Display) != Display.None then
          val j = c.index
          farX = math.max(farX, rects.farRight(j))
          farY = math.max(farY, rects.farBottom(j))
          if relative(c) then
            endX = math.max(endX, ends(j) + right)
            endY = math.max(endY, tail(j) + bottom)
        k += 1
      rects.placeContent(i, border, math.max(farX, endX), math.max(farY, endY), x + w - border, y + h - border)
      if LayoutEngine.clips(n) then rects.far(i, x + w, y + h)
      else rects.far(i, math.max(farX, x + w), math.max(farY, y + h))

  private def size(node: Int, width: Float): Vec2 =
    measured += 1
    tree.fold(Vec2.zero) { t =>
      val s = measure(t.nodeAt(node), width)
      // 大きさは px に切り上げてあるので、幅いっぱいに入った行が端数のぶんだけはみ出して見えることがある
      if s.x > width && s.x - width < 1f then Vec2.of(width, s.y) else s
    }

  private def base(node: Int, width: Float): Float =
    tree.fold(0f)(t => measure.baseline(t.nodeAt(node), width))

object YogaLayout:
  private val layers: Array[Layer] = Layer.values
  /** スクロールする入れ物を表す Overflow の値 (Yoga の列挙)。 */
  private inline val OverflowScroll = 2L

  private val Insets = Vector(Props.Left, Props.Top, Props.Right, Props.Bottom)
  private val Unset  = summon[Bits[Dim]].to(Dim.auto)

  /** 流れの中に並べるノードか。その left などは Yoga に渡さず、並べた後でこちらがずらす。
    *
    * Yoga 3.0.2 は、入れ物と向きの違う子の割合を縦横逆の大きさで計算し、折り返す入れ物の中ではずらすのを忘れるため。
    */
  private def relative(n: TreeNode): Boolean = n.get(Props.PositionType) == Position.Relative

  /** 相対位置によるずれ。始めの側 (left / top) の指定が優先。 */
  private def shift(start: Dim, end: Dim, base: Float): Float =
    def px(d: Dim) = if d.unit == Dim.UnitPercent then d.value * base / 100f else d.value
    if start != Dim.auto then px(start) else if end != Dim.auto then -px(end) else 0f

  /** いま計算しているもの。C から呼び返される関数はクロージャにできないので、ここから取る。 */
  private var running: Option[YogaLayout] = None

  private val onMeasure: YogaShim.Measure = (node: CInt, width: CFloat, size: Ptr[CFloat]) =>
    val s = guarded(Vec2.zero)(_.size(node, width))
    size(0) = s.x
    size(1) = s.y
  private val onBaseline: YogaShim.Baseline = (node: CInt, width: CFloat) => guarded(0f)(_.base(node, width))

  private inline def guarded[A](otherwise: A)(inline f: YogaLayout => A): A = running match
    case Some(l) =>
      try f(l)
      catch
        case NonFatal(e) =>
          l.failure = Some(e)
          otherwise
    case None => otherwise

  /** 大きさや位置に影響するプロパティか。 */
  private def inLayout(propId: Int): Boolean =
    propId == Props.ScrollAxis.id || propId == Props.ImageSrcSize.id ||
      (propId != Props.TextAlign.id && propId != Props.ImageAtlas.id && propId != Props.ImageSrcPos.id &&
        (PropTable.groupOf(propId) & PropTable.GLayout) != 0)

  def create(measure: Measure): Either[String, YogaLayout] =
    val h = YogaShim.slf_layout_new(Layer.Count, onMeasure, onBaseline)
    if h == null then Left("レイアウトの作業領域を確保できません") else Right(YogaLayout(h, measure))
