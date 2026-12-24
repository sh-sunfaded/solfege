package solfege.game

import solfege.ir.*
import solfege.layout.Rects

/** スクロールする入れ物の位置を動かす (SPEC §16 F3)。
  *
  * 位置は host が持つ。ホイールを回すと行き先だけが先に進み、見えている位置は残りの距離に比例した速さで追いついて、
  * 滑らかに止まる。フレームの間隔が変わっても同じ動きになる。
  */
final class Scroller(tree: RetainedTree, rects: Rects):
  import Scroller.*

  /** 動いている途中の入れ物と、その行き先。行き先の添字は `TreeNode.index` で、`glides` にいるものだけが正しい。 */
  private val glides = NodeSet()
  private var toX    = new Array[Float](0)
  private var toY    = new Array[Float](0)
  /** 位置を動かしたことのある入れ物。中身が縮んだときに戻すために覚えておく。 */
  private val held = NodeSet()
  /** 位置が変わった入れ物。読む側が空にする。 */
  val moved: NodeSet = NodeSet()

  /** 動いている途中のものがあるか。 */
  def moving: Boolean = glides.nonEmpty

  def limitX(n: TreeNode): Float = n.get(Props.ScrollAxis) match
    case ScrollAxis.Horizontal | ScrollAxis.Both => math.max(0f, rects.contentW(n.index) - viewW(n))
    case _                                       => 0f
  def limitY(n: TreeNode): Float = n.get(Props.ScrollAxis) match
    case ScrollAxis.Vertical | ScrollAxis.Both => math.max(0f, rects.contentH(n.index) - viewH(n))
    case _                                     => 0f
  /** 見えている範囲 (枠の内側) の大きさ。 */
  def viewW(n: TreeNode): Float = math.max(0f, rects.w(n.index) - n.f32(Props.BorderWidth) * 2f)
  def viewH(n: TreeNode): Float = math.max(0f, rects.h(n.index) - n.f32(Props.BorderWidth) * 2f)

  /** 止まったときの位置。 */
  def goalX(n: TreeNode): Float = if glides.has(n) then toX(n.index) else n.scrollX
  def goalY(n: TreeNode): Float = if glides.has(n) then toY(n.index) else n.scrollY

  /** from から外側へ向かって、その向きにまだ動ける入れ物を軸ごとに探して送る。動かせたら true。 */
  def push(from: TreeNode, dx: Float, dy: Float, smooth: Boolean): Boolean =
    var x = dx
    var y = dy
    var n = from
    while (x != 0f || y != 0f) && !n.isLayerRoot do
      if NodeRules.scrolls(n) then
        val gx = goalX(n)
        val gy = goalY(n)
        val tx = if x == 0f then gx else clamp(gx + x, limitX(n))
        val ty = if y == 0f then gy else clamp(gy + y, limitY(n))
        if tx != gx || ty != gy then to(n, tx, ty, smooth)
        if tx != gx then x = 0f
        if ty != gy then y = 0f
      n = n.parent
    x != dx || y != dy

  /** 決まった位置へ動かす。端を超えた分は切り詰める。 */
  def to(n: TreeNode, x: Float, y: Float, smooth: Boolean): Unit =
    val tx = clamp(x, limitX(n))
    val ty = clamp(y, limitY(n))
    if !smooth then
      glides.remove(n)
      place(n, tx, ty)
    else if glides.has(n) || tx != n.scrollX || ty != n.scrollY then glide(n, tx, ty)

  private def glide(n: TreeNode, x: Float, y: Float): Unit =
    if toX.length < tree.capacity then
      toX = java.util.Arrays.copyOf(toX, tree.capacity)
      toY = java.util.Arrays.copyOf(toY, tree.capacity)
    glides.add(n)
    toX(n.index) = x
    toY(n.index) = y

  /** n が見えるところまで、外側の入れ物をそれぞれ動かす。 */
  def reveal(n: TreeNode): Unit =
    val w = rects.w(n.index)
    val h = rects.h(n.index)
    var x = 0f
    var y = 0f
    var c = n
    while !c.isLayerRoot do
      x += rects.x(c.index)
      y += rects.y(c.index)
      c = c.parent
      if NodeRules.scrolls(c) then
        val b = c.f32(Props.BorderWidth)
        to(c, fit(x - b, w, goalX(c), viewW(c)), fit(y - b, h, goalY(c), viewH(c)), smooth = true)
        x -= goalX(c)
        y -= goalY(c)

  /** 時間を進める。 */
  def advance(dtUs: Long): Unit =
    if glides.nonEmpty && dtUs > 0L then
      val k = (1.0 - math.exp(-dtUs.toDouble / GlideUs)).toFloat
      glides.retain { n =>
        tree.isLive(n) && {
          val gx = toX(n.index)
          val gy = toY(n.index)
          val x  = near(n.scrollX + (gx - n.scrollX) * k, gx)
          val y  = near(n.scrollY + (gy - n.scrollY) * k, gy)
          place(n, x, y)
          x != gx || y != gy
        }
      }

  /** レイアウトが変わった後で、端を超えた位置を戻す。 */
  def settle(): Unit =
    glides.foreach { n =>
      if tree.isLive(n) then
        toX(n.index) = clamp(toX(n.index), limitX(n))
        toY(n.index) = clamp(toY(n.index), limitY(n))
    }
    held.retain(tree.isLive)
    held.foreach(n => move(n, clamp(n.scrollX, limitX(n)), clamp(n.scrollY, limitY(n))): Unit)

  /** 木が作り直された。位置は木が引き継いでいるので、控えだけを取り直す。 */
  def rebind(again: TreeNode => TreeNode): Unit =
    val going = glides.toVector.map(n => (again(n), toX(n.index), toY(n.index)))
    glides.clear()
    going.foreach((n, x, y) => if tree.isLive(n) then glide(n, x, y))
    val old = held.toVector
    held.clear()
    old.foreach { n =>
      val m = again(n)
      if tree.isLive(m) then held.add(m)
    }

  /** 動いている途中のものをその場で止める。 */
  def halt(): Unit = glides.clear()

  private def place(n: TreeNode, x: Float, y: Float): Unit =
    if move(n, x, y) then held.add(n)

  /** 動いたら true。 */
  private def move(n: TreeNode, x: Float, y: Float): Boolean =
    val differs = x != n.scrollX || y != n.scrollY
    if differs then
      n.scrollX = x
      n.scrollY = y
      moved.add(n)
    differs

object Scroller:
  /** 残りの距離が 1/e になるまでの時間 (µs)。0.3 秒ほどで止まる。 */
  private inline val GlideUs = 70_000.0
  /** 見えるところまで動かすときに、端との間に空ける幅。 */
  private inline val Margin = 8f

  private def clamp(v: Float, max: Float): Float = if v > max then max else if v > 0f then v else 0f
  private def near(v: Float, goal: Float): Float = if math.abs(goal - v) < 0.5f then goal else v
  /** 位置 p、大きさ size のものが見えるように、範囲 view の先頭 at を動かした位置。 */
  private def fit(p: Float, size: Float, at: Float, view: Float): Float =
    if size + Margin * 2f > view || p - Margin < at then p - Margin
    else if p + size + Margin > at + view then p + size + Margin - view
    else at
