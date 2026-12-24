package solfege.game

import solfege.ir.*
import solfege.layout.{LayoutEngine, Rects}

/** ノードの性質の判定。描画・ヒットテスト・フォーカスが同じ答えを使うように、ここに集める。 */
object NodeRules:
  private inline val Box   = 1
  private inline val Image = 3

  /** ポインタの操作で届くイベント。 */
  private val pointerKinds: Int =
    import Abi.EventKind as K
    List(K.PointerDown, K.PointerUp, K.PointerMove, K.PointerEnter, K.PointerLeave, K.PointerCancel, K.Wheel).map(1 << _).sum
  private val action = 1 << Abi.EventKind.Action
  private val hover  = StyleState.column(StyleState.Hover.code)
  private val active = StyleState.column(StyleState.Active.code)

  /** 操作を受けるノードか。ボタンの中の文字のように自分では操作を受けないノードは、
    * いちばん近い「操作を受ける祖先」の状態を引き継ぐ。
    */
  def interactive(n: TreeNode): Boolean =
    n.get(Props.Focusable) || n.get(Props.Disabled) || (n.get(Props.EventMask) & (pointerKinds | action)) != 0

  def scrolls(n: TreeNode): Boolean = n.get(Props.ScrollAxis) != ScrollAxis.None

  /** 中身を枠の内側で切り取るか。スクロールする入れ物は必ず切り取る。 */
  def clips(n: TreeNode): Boolean = LayoutEngine.clips(n)

  /** 子孫も含めて見えないか。完全に透明なものも、画面に見えないので操作させない (ポインタが載ると現れる要素を除く)。 */
  def hidden(n: TreeNode): Boolean =
    n.get(Props.Display) == Display.None ||
      (n.f32(Props.Opacity) <= 0f && !n.hasOverride(hover, PropTable.paintIndex(Props.Opacity.id)))

  /** 画面で場所を占めるか。この上での操作は、ハンドラがなくても後ろのゲームに渡さない。 */
  def solid(n: TreeNode): Boolean =
    (n.get(Props.EventMask) & action) != 0 || n.get(Props.Focusable) || n.get(Props.Disabled) || scrolls(n) ||
      n.hasOverridesIn(hover) || n.hasOverridesIn(active) || (n.kind match
        case Box   => opaque(n, Props.BackgroundColor) || (n.f32(Props.BorderWidth) > 0f && opaque(n, Props.BorderColor))
        case Image => opaque(n, Props.ImageTint)
        case _     => false
      )
  private def opaque(n: TreeNode, color: Prop[?, Color]): Boolean = (n.raw(color) & 0xffL) != 0L

  /** ポインタが当たるか。見た目もハンドラも持たない入れ物と、ただの文字は素通しする。 */
  def touchable(n: TreeNode): Boolean = (n.get(Props.EventMask) & pointerKinds) != 0 || solid(n)

  /** 自分も祖先も、見えていて disabled でないか。 */
  def reachable(n: TreeNode): Boolean =
    var x = n
    while !x.isLayerRoot && !x.get(Props.Disabled) && !hidden(x) do x = x.parent
    x.isLayerRoot

  /** a が b 自身か b の子孫か。 */
  def within(a: TreeNode, b: TreeNode): Boolean =
    var x = a
    while (x ne b) && !x.isLayerRoot do x = x.parent
    x eq b

/** ノードの画面上の位置 (スクロールと親の位置を足したもの)。`locate` してから読む。 */
final class Locator(rects: Rects):
  var x = 0f
  var y = 0f
  var w = 0f
  var h = 0f
  def locate(n: TreeNode): Unit =
    x = rects.x(n.index)
    y = rects.y(n.index)
    w = rects.w(n.index)
    h = rects.h(n.index)
    var p = n
    while !p.isLayerRoot do
      p = p.parent
      x += rects.x(p.index) - math.round(p.scrollX)
      y += rects.y(p.index) - math.round(p.scrollY)
  def center: Vec2 = Vec2.of(x + w / 2f, y + h / 2f)

/** 画面上の点にある要素を探す (SPEC §8)。
  *
  * 描いた順の逆に、手前の層・後の子から調べて、最初に当たったものを返す。
  */
final class HitTest(tree: RetainedTree, rects: Rects):
  private val nil = tree.noNode
  private var px = 0f
  private var py = 0f
  /** 直近の `topModal` が見つけたものと、それより手前に出ているもの。 */
  private val front = NodeSet()

  /** いちばん手前のモーダル。なければ番兵。 */
  def topModal: TreeNode =
    val r = tree.root(Layer.Popup)
    front.clear()
    var top = nil
    var i   = r.childCount - 1
    while i >= 0 && (top eq nil) do
      val c = r.child(i)
      front.add(c)
      if HitTest.isModal(c) then top = c
      i -= 1
    top

  /** 直近の `topModal` が見つけたモーダルを開いたままでも、押せる所にあるか (`at` が当たりを調べる範囲)。モーダルの中か、
    * それより手前に出ているもの。
    */
  def inFront(n: TreeNode): Boolean =
    var top = n
    while !top.isLayerRoot && !top.parent.isLayerRoot do top = top.parent
    !top.isLayerRoot && (top.parent.index > Layer.Popup.code || front.has(top))

  /** (x, y) にある要素。modal があれば、それより奥のものには当たらない。なければ番兵。 */
  def at(x: Float, y: Float, modal: TreeNode): TreeNode =
    px = x
    py = y
    var hit = children(tree.root(Layer.Tooltip), 0f, 0f, false, nil)
    if hit eq nil then hit = children(tree.root(Layer.Popup), 0f, 0f, false, modal)
    if (hit eq nil) && (modal eq nil) then hit = children(tree.root(Layer.Base), 0f, 0f, false, nil)
    hit

  /** 子を手前から調べる。last まで来たらそこで止める。 */
  private def children(n: TreeNode, ox: Float, oy: Float, inert: Boolean, last: TreeNode): TreeNode =
    var hit = nil
    var i = n.childCount - 1
    while i >= 0 && (hit eq nil) do
      val c = n.child(i)
      hit = node(c, ox, oy, inert)
      i = if c eq last then -1 else i - 1
    hit

  private def node(n: TreeNode, ox: Float, oy: Float, inert: Boolean): TreeNode =
    if NodeRules.hidden(n) then nil
    else
      val i = n.index
      val x = ox + rects.x(i)
      val y = oy + rects.y(i)
      val w = rects.w(i)
      val h = rects.h(i)
      // CSS と同じで、none は子孫へ引き継ぎ、auto と書いた子孫から戻る
      val off = if n.isSet(Props.PointerEvents) then n.get(Props.PointerEvents) == PointerEvents.None else inert
      val hit =
        if n.childCount == 0 || (NodeRules.clips(n) && !inner(x, y, w, h, n.f32(Props.BorderWidth))) then nil
        else children(n, x - math.round(n.scrollX), y - math.round(n.scrollY), off, nil)
      if !(hit eq nil) then hit
      else if !off && px >= x && py >= y && px < x + w && py < y + h && NodeRules.touchable(n) then n
      else nil

  /** 枠の内側か。丸め方は描画の切り取りと同じ。 */
  private def inner(x: Float, y: Float, w: Float, h: Float, b: Float): Boolean =
    px >= math.round(x + b) && py >= math.round(y + b) && px < math.round(x + w - b) && py < math.round(y + h - b)

object HitTest:
  def isModal(n: TreeNode): Boolean = n.get(Props.Modal) && !NodeRules.hidden(n)

/** フォーカスを受けられる要素の一覧 (SPEC §8 A5)。 */
final class FocusSpots(tree: RetainedTree, rects: Rects):
  private val nil = tree.noNode
  private var nodes = Array.fill(32)(nil)
  private var xs = new Array[Float](32) // 中心
  private var ys = new Array[Float](32)
  private var n = 0

  def length: Int = n
  def apply(i: Int): TreeNode = nodes(i)
  def indexOf(x: TreeNode): Int =
    var i = 0
    while i < n && (nodes(i) ne x) do i += 1
    if i < n then i else -1

  /** 木の順に集める。modal があればその中だけ。 */
  def collect(modal: TreeNode): Unit =
    val before = n
    n = 0
    if modal eq nil then
      Layer.values.foreach { l =>
        val r = tree.root(l)
        under(r, 0f, 0f, 0f, 0f, rects.w(r.index), rects.h(r.index))
      }
    else visit(modal, 0f, 0f, 0f, 0f, rects.w(Layer.Popup.code), rects.h(Layer.Popup.code))
    // 前に集めたものを残さない。もう木にいない要素は、その子孫と文字まで抱えている
    var i = n
    while i < before do
      nodes(i) = nil
      i += 1

  private def under(p: TreeNode, ox: Float, oy: Float, x0: Float, y0: Float, x1: Float, y1: Float): Unit =
    var i = 0
    while i < p.childCount do
      visit(p.child(i), ox, oy, x0, y0, x1, y1)
      i += 1

  /** x0〜y1 は見える範囲。スクロールすれば出せるものは候補に残す。 */
  private def visit(c: TreeNode, ox: Float, oy: Float, x0: Float, y0: Float, x1: Float, y1: Float): Unit =
    if !NodeRules.hidden(c) && !c.get(Props.Disabled) then
      val i = c.index
      val x = ox + rects.x(i)
      val y = oy + rects.y(i)
      val w = rects.w(i)
      val h = rects.h(i)
      if c.get(Props.Focusable) && w > 0f && h > 0f && x < x1 && y < y1 && x + w > x0 && y + h > y0 then
        add(c, x + w / 2f, y + h / 2f)
      if c.childCount > 0 then
        val cx = x - math.round(c.scrollX)
        val cy = y - math.round(c.scrollY)
        if NodeRules.scrolls(c) then under(c, cx, cy, FocusSpots.Low, FocusSpots.Low, FocusSpots.High, FocusSpots.High)
        else if NodeRules.clips(c) then under(c, cx, cy, math.max(x0, x), math.max(y0, y), math.min(x1, x + w), math.min(y1, y + h))
        else under(c, cx, cy, x0, y0, x1, y1)

  private def add(c: TreeNode, x: Float, y: Float): Unit =
    if n == nodes.length then
      val a = Array.fill(n * 2)(nil)
      System.arraycopy(nodes, 0, a, 0, n)
      nodes = a
      xs = java.util.Arrays.copyOf(xs, n * 2)
      ys = java.util.Arrays.copyOf(ys, n * 2)
    nodes(n) = c
    xs(n) = x
    ys(n) = y
    n += 1

  /** from から (dx, dy) の向き (上下左右のどれか) へ移る先。なければ -1。
    *
    * その向きの正面 (左右に 45 度まで) にあるもののうち、中心どうしがいちばん近いもの。
    * 正面に何もなければ、その向きの側にあるものから同じように選ぶ。
    */
  def toward(from: Int, dx: Int, dy: Int): Int =
    var ahead = -1
    var aheadD = Float.PositiveInfinity
    var side  = -1
    var sideD  = Float.PositiveInfinity
    var i = 0
    while i < n do
      val ex = xs(i) - xs(from)
      val ey = ys(i) - ys(from)
      val along = ex * dx + ey * dy
      if i != from && along > 0f then
        val across = math.abs(ex * dy) + math.abs(ey * dx)
        val d = ex * ex + ey * ey
        if across <= along && d < aheadD then
          ahead = i
          aheadD = d
        if d < sideD then
          side = i
          sideD = d
      i += 1
    if ahead >= 0 then ahead else side

object FocusSpots:
  private inline val Low  = Float.NegativeInfinity
  private inline val High = Float.PositiveInfinity
