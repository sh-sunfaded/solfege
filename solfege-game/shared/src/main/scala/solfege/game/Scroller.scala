package solfege.game

import scala.collection.mutable.ArrayBuffer

import solfege.ir.*
import solfege.layout.Rects

/** スクロールする入れ物の位置を動かす (SPEC §16 F3)。
  *
  * 位置は host が持つ。ホイールを回すと行き先だけが先に進み、見えている位置は残りの距離に比例した速さで追いついて、
  * 滑らかに止まる。フレームの間隔が変わっても同じ動きになる。
  */
final class Scroller(tree: RetainedTree, rects: Rects):
  import Scroller.*

  private final class Glide(var node: TreeNode, var x: Float, var y: Float)
  private val glides = ArrayBuffer.empty[Glide]
  /** 位置が 0 でない入れ物。中身が縮んだときに戻すために覚えておく。 */
  private val held = ArrayBuffer.empty[TreeNode]
  /** 位置が変わった入れ物。読む側が空にする。 */
  val moved: ArrayBuffer[TreeNode] = ArrayBuffer.empty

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

  private def glideOf(n: TreeNode): Option[Glide] = glides.find(_.node eq n)
  /** 止まったときの位置。 */
  def goalX(n: TreeNode): Float = glideOf(n).fold(n.scrollX)(_.x)
  def goalY(n: TreeNode): Float = glideOf(n).fold(n.scrollY)(_.y)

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
    val g  = glideOf(n)
    if smooth then
      g match
        case Some(v) =>
          v.x = tx
          v.y = ty
        case None => if tx != n.scrollX || ty != n.scrollY then glides += Glide(n, tx, ty)
    else
      g.foreach(glides -= _)
      place(n, tx, ty)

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
      var i = glides.length - 1
      while i >= 0 do
        val g = glides(i)
        val n = g.node
        if !tree.isLive(n) then glides.remove(i): Unit
        else
          val x = near(n.scrollX + (g.x - n.scrollX) * k, g.x)
          val y = near(n.scrollY + (g.y - n.scrollY) * k, g.y)
          place(n, x, y)
          if x == g.x && y == g.y then glides.remove(i): Unit
        i -= 1

  /** レイアウトが変わった後で、端を超えた位置を戻す。 */
  def settle(): Unit =
    glides.foreach { g =>
      if tree.isLive(g.node) then
        g.x = clamp(g.x, limitX(g.node))
        g.y = clamp(g.y, limitY(g.node))
    }
    var i = held.length - 1
    while i >= 0 do
      val n = held(i)
      if !tree.isLive(n) then held.remove(i): Unit
      else place(n, clamp(n.scrollX, limitX(n)), clamp(n.scrollY, limitY(n)))
      i -= 1

  /** 木が作り直された。位置は木が引き継いでいるので、控えだけを取り直す。 */
  def rebind(again: TreeNode => TreeNode): Unit =
    glides.foreach(g => g.node = again(g.node))
    glides.filterInPlace(g => tree.isLive(g.node)): Unit
    val old = held.toVector
    held.clear()
    old.foreach { n =>
      val m = again(n)
      if tree.isLive(m) then held += m
    }

  /** 動いている途中のものをその場で止める。 */
  def halt(): Unit = glides.clear()

  private def place(n: TreeNode, x: Float, y: Float): Unit =
    if x != n.scrollX || y != n.scrollY then
      n.scrollX = x
      n.scrollY = y
      if !held.exists(_ eq n) then held += n
      if !moved.exists(_ eq n) then moved += n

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
