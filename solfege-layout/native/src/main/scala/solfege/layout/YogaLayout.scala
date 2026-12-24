package solfege.layout

import scala.scalanative.unsafe.*
import scala.util.control.NonFatal

import solfege.ir.*

/** フレックスボックスのレイアウト (SPEC §6.1)。計算は Yoga が行う。1 つのスレッドから、1 つの木だけに使うこと。
  *
  * 木の変化を `TreeListener` で受け取って Yoga の木に写し、変わった所と、その影響を受ける所だけを計算し直す。
  * 位置がずれただけ (名札や当たった数字のように、`left` / `top` だけが毎フレーム変わるもの) なら、Yoga を呼ばずに置き直す。
  * 結果は、木をはじめから計算した場合と同じになる (差分適用 = 全置換)。
  *
  * 1 回の計算にかける手間には上限 (`Limits.maxLayoutWork`) がある。Yoga の計算は、入れ子の深さの指数で増えることがあるため。
  */
final class YogaLayout private (handle: YogaShim.Handle, measure: Measure) extends LayoutEngine:
  import YogaLayout.*
  import YogaShim.*

  val rects: Rects = Rects()
  /** Yoga に計算し直させた回数。変化がないフレームと、位置がずれただけのフレームでは増えない。 */
  var runs = 0L
  /** 文字の大きさを測った回数。 */
  var measured = 0L

  private var tree: Option[RetainedTree] = None
  private var stale   = true  // Yoga の木を作り直す (最初と、フォントが変わったときと、失敗した後)
  private var pending = true  // 前の計算から、レイアウトに関わる変化があった
  private var dirty   = true  // そのうち、Yoga に計算し直させるものがあった
  private var changed = false // 前に報告してから、矩形が変わった
  private var closed  = false
  private var lastW   = -1f
  private var lastH   = -1f
  private var exceeded = false // 直近の計算で、手間が上限を超えた
  /** 計算の途中で起きた例外。C++ のフレームを越えて投げるわけにいかないので、ここに控える。 */
  private var failure: Option[Throwable] = None
  // 丸める前の、画面上の位置と、外側の余白まで含めた右端と下端
  private var xs   = new Array[Float](0)
  private var ys   = new Array[Float](0)
  private var ends = new Array[Float](0)
  private var tail = new Array[Float](0)
  /** 位置の指定を Yoga にどう伝えてあるか (`held(番号 * 2 + 軸)`)。 */
  private var held = new Array[Int](0)
  /** 置き直す要素と、その先祖。印の付いた要素の先祖には、必ず印が付いている。 */
  private var stirred = new Array[Boolean](0)
  private val out  = new Array[Float](10)

  /** 直近の計算でかかった手間。上限を超えたときは、やめるまでにかけた量。 */
  def work: Long = if closed then 0L else slf_layout_work(handle)

  def run(t: RetainedTree, width: Float, height: Float): Either[LayoutError, Boolean] =
    if closed then Left(LayoutError.Failed("終了したレイアウトは使えません"))
    else if tree.exists(_ ne t) then Left(LayoutError.Failed("別の木には使えません"))
    else
      if tree.isEmpty then
        tree = Some(t)
        t.addListener(follower)
      reserve(t.capacity)
      if width != lastW || height != lastH then
        lastW = width
        lastH = height
        pending = true
        dirty = true
      if !pending then Right(false)
      else
        pending = false
        val most = t.limits.maxLayoutWork
        if (!stale || rebuild(t)) && (!dirty || compute(width, height, most)) then
          dirty = false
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
          Left(if exceeded then LayoutError.TooMuchWork(most) else LayoutError.Failed(reason))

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
      held = java.util.Arrays.copyOf(held, capacity * 2)
      stirred = java.util.Arrays.copyOf(stirred, capacity)

  // ---- 木を写す ----
  /** Yoga を呼んだ結果を受け取る。失敗したら、作り直すまで写すのをやめる。 */
  private def tell(code: Int): Unit =
    pending = true
    dirty = true
    if code != 0 then stale = true

  /** 大きさも、ほかの要素の並びも変わらず、n の位置だけがずれた。次の `run` で、n とその子孫を置き直す。 */
  private def stir(n: TreeNode): Unit =
    pending = true
    var a = n
    while !stirred(a.index) do
      stirred(a.index) = true
      a = a.parent // 層の根の親は、根自身

  private object follower extends TreeListener:
    override def nodeAdded(n: TreeNode, index: Int): Unit =
      tree.foreach(t => reserve(t.capacity))
      vanish(n) // 計算に失敗しても、前にこの番号を使っていた要素の場所には描かない
      pending = true
      if !stale then create(n, index)
    override def nodeRemoving(n: TreeNode, index: Int): Unit =
      pending = true
      if !stale then tell(slf_layout_remove(handle, n.index, index))
    override def nodeMoved(n: TreeNode, from: TreeNode, fromIndex: Int, index: Int): Unit =
      vanish(n)
      pending = true
      if !stale then tell(slf_layout_move(handle, n.index, fromIndex, n.parent.index, index))
    override def propChanged(n: TreeNode, propId: Int): Unit = if inLayout(propId) then
      pending = true
      if !stale then put(n, propId)
    override def textChanged(n: TreeNode): Unit =
      pending = true
      if !stale then tell(slf_layout_touch(handle, n.index))

  private def create(n: TreeNode, at: Int): Unit =
    held(n.index * 2) = Loose
    held(n.index * 2 + 1) = Loose
    tell(slf_layout_add(handle, n.index, n.parent.index, at, n.kind))

  /** 1 つの値を写す。 */
  private def put(n: TreeNode, propId: Int): Unit =
    if (PropTable.groupOf(propId) & PropTable.GText) != 0 then tell(slf_layout_touch(handle, n.index))
    else if propId == Props.Overflow.id || propId == Props.ScrollAxis.id then
      send(n, Props.Overflow.id, if n.get(Props.ScrollAxis) != ScrollAxis.None then OverflowScroll else n.raw(Props.Overflow))
    else if propId == Props.PositionType.id then
      send(n, propId, n.valueOf(propId))
      aim(n, 0, Props.Left, Props.Right)
      aim(n, 1, Props.Top, Props.Bottom)
    else if propId == Props.Left.id || propId == Props.Right.id then aim(n, 0, Props.Left, Props.Right)
    else if propId == Props.Top.id || propId == Props.Bottom.id then aim(n, 1, Props.Top, Props.Bottom)
    else if n.kind == NodeKind.Image.code && (propId == Props.Width.id || propId == Props.Height.id ||
        propId == Props.AspectRatio.id || propId == Props.ImageSrcSize.id)
    then image(n)
    else if propId == Props.MinWidth.id || propId == Props.MaxWidth.id then limits(n, Props.MinWidth, Props.MaxWidth)
    else if propId == Props.MinHeight.id || propId == Props.MaxHeight.id then limits(n, Props.MinHeight, Props.MaxHeight)
    else send(n, propId, n.valueOf(propId))

  private def send(n: TreeNode, propId: Int, raw: Long): Unit = tell(slf_layout_set(handle, n.index, propId, raw))

  /** 1 つの軸の位置の指定を写す。大きさに関わらない指定なら、Yoga には「その端に付ける」とだけ伝えて、端からのずれは
    * 並べた後でこちらが足す。ずれだけが変わったときは、Yoga に知らせることがない。
    */
  private def aim(n: TreeNode, axis: Int, start: Prop[?, Dim], end: Prop[?, Dim]): Unit =
    val how  = hold(n, n.get(start), n.get(end))
    val slot = n.index * 2 + axis
    if how == Own || how != held(slot) then
      held(slot) = how
      send(n, start.id, if how == Own then n.raw(start) else if how == AtStart then Zero else Unset)
      send(n, end.id, if how == Own then n.raw(end) else if how == AtEnd then Zero else Unset)
    if how != Own then stir(n)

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
    exceeded = false
    tell(slf_layout_reset(handle))
    def add(n: TreeNode, at: Int): Unit =
      create(n, at)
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
    stirred(i) = false
    var k = 0
    while k < n.childCount do
      vanish(n.child(k))
      k += 1

  // ---- 計算する ----
  private def compute(width: Float, height: Float, most: Int): Boolean =
    runs += 1
    running = Some(this)
    val code = slf_layout_run(handle, width, height, most.toLong)
    running = None
    exceeded = code == TooMuchWork
    code == 0

  /** 結果を読む。計算し直したノードと、親の位置が変わった (forced) ノード、置き直すノードだけをたどる。
    *
    * (px, py) は親の画面上の位置、(pw, ph) は親の中身を置く範囲の大きさ (枠と余白の内側)。
    */
  private def visit(n: TreeNode, px: Float, py: Float, pw: Float, ph: Float, forced: Boolean): Unit =
    val i = n.index
    if slf_layout_read(handle, i, out.at(0)) == 0 && !forced && !stirred(i) then ()
    else if n.get(Props.Display) == Display.None then vanish(n)
    else
      stirred(i) = false
      // Yoga が並べた位置と、そこから left などの分だけずらした位置。ずらしても、ほかの要素の並びは変わらない
      val flowX = px + out(0)
      val flowY = py + out(1)
      val x = if held(i * 2) == Own then flowX else flowX + shift(n.get(Props.Left), n.get(Props.Right), pw)
      val y = if held(i * 2 + 1) == Own then flowY else flowY + shift(n.get(Props.Top), n.get(Props.Bottom), ph)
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

  /** 文字の大きさを測って out に書く。戻り値はかかった手間。 */
  private def size(n: TreeNode, width: Float, out: Ptr[CFloat]): Int =
    measured += 1
    val s = measure(n, width)
    // 大きさは px に切り上げてあるので、幅いっぱいに入った行が端数のぶんだけはみ出して見えることがある
    out(0) = if s.x > width && s.x - width < 1f then width else s.x
    out(1) = s.y
    reading(n)

  private def base(n: TreeNode, width: Float, out: Ptr[CFloat]): Int =
    out(0) = measure.baseline(n, width)
    reading(n)

object YogaLayout:
  private val layers: Array[Layer] = Layer.values
  /** 手間が上限を超えたときに、`slf_layout_run` が返す値。 */
  private inline val TooMuchWork = 2

  /** n の文字を 1 回組むのにかかる手間。1 は、要素を 1 つ計算するくらいの量。 */
  private def reading(n: TreeNode): Int = 1 + n.text.length / BytesPerStep
  private inline val BytesPerStep = 4
  /** スクロールする入れ物を表す Overflow の値 (Yoga の列挙)。 */
  private inline val OverflowScroll = 2L

  private val Unset = summon[Bits[Dim]].to(Dim.auto)
  private val Zero  = summon[Bits[Dim]].to(Dim.px(0f))

  /** 流れの中に並べるノードか。 */
  private def relative(n: TreeNode): Boolean = n.get(Props.PositionType) == Position.Relative

  // ---- 位置の指定 (left と right、top と bottom) を、Yoga にどう伝えるか ----
  /** 何も伝えず、並べた後でこちらがずらす。流れの中の要素。Yoga 3.0.2 は、入れ物と向きの違う子の割合を縦横逆の大きさで計算し、
    * 折り返す入れ物の中ではずらすのを忘れるため。
    */
  private inline val Loose = 0
  /** 始めの側 (left / top) が 0 だと伝え、並べた後でこちらがずらす。流れから外れていて、始めの側だけが px で決まっている要素。 */
  private inline val AtStart = 1
  /** 同じく、終わりの側 (right / bottom) だけが px で決まっている要素。 */
  private inline val AtEnd = 2
  /** そのまま伝えて、Yoga に任せる。割合や、大きさまで決めることのある両側の指定。どちらの側も決まっていないもの。 */
  private inline val Own = 3

  private def hold(n: TreeNode, start: Dim, end: Dim): Int =
    if relative(n) then Loose
    else if start.unit == Dim.UnitPx && end == Dim.auto then AtStart
    else if end.unit == Dim.UnitPx && start == Dim.auto then AtEnd
    else Own

  /** 始めの側か終わりの側の指定によるずれ。始めの側が優先。 */
  private def shift(start: Dim, end: Dim, base: Float): Float =
    def px(d: Dim) = if d.unit == Dim.UnitPercent then d.value * base / 100f else d.value
    if start != Dim.auto then px(start) else if end != Dim.auto then -px(end) else 0f

  /** いま計算しているもの。C から呼び返される関数はクロージャにできないので、ここから取る。 */
  private var running: Option[YogaLayout] = None

  private val onMeasure: YogaShim.Measure =
    (node: CInt, width: CFloat, size: Ptr[CFloat]) => guarded(node)((l, n) => l.size(n, width, size))
  private val onBaseline: YogaShim.Baseline =
    (node: CInt, width: CFloat, out: Ptr[CFloat]) => guarded(node)((l, n) => l.base(n, width, out))

  /** 測れなければ 0 を返す。C++ の側は、それで計算をやめる。計算のたびに文字の要素ごとに呼ばれるので、クロージャを作らない。 */
  private inline def guarded(node: Int)(inline f: (YogaLayout, TreeNode) => Int): Int = running match
    case Some(l) =>
      try
        l.tree match
          case Some(t) => f(l, t.nodeAt(node))
          case None    => 0
      catch
        case NonFatal(e) =>
          l.failure = Some(e)
          0
    case None => 0

  /** 大きさや位置に影響するプロパティか。 */
  private def inLayout(propId: Int): Boolean =
    propId == Props.ScrollAxis.id || propId == Props.ImageSrcSize.id ||
      (propId != Props.TextAlign.id && propId != Props.ImageAtlas.id && propId != Props.ImageSrcPos.id &&
        (PropTable.groupOf(propId) & PropTable.GLayout) != 0)

  def create(measure: Measure): Either[String, YogaLayout] =
    val h = YogaShim.slf_layout_new(Layer.Count, onMeasure, onBaseline)
    if h == null then Left("レイアウトの作業領域を確保できません") else Right(YogaLayout(h, measure))
