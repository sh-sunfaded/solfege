package solfege.game

import solfege.gfx.Scene
import solfege.ir.*
import solfege.layout.Rects
import solfege.text.TextEngine

/** ノードの見た目を決める値。ポインタやフォーカスの状態と、進行中のアニメーションを重ねる側が実装する。 */
trait Look:
  /** そのノード自身の状態 (`StyleState` のビットの和)。 */
  def stateOf(n: TreeNode): Int
  /** 状態を重ねた後の値。 */
  def value(n: TreeNode, prop: PaintProp[?, ?], state: Int): Long

object Look:
  /** 操作もアニメーションもない見た目。 */
  object Plain extends Look:
    def stateOf(n: TreeNode): Int = if n.get(Props.Disabled) then StyleState.Disabled.code else StyleState.Normal
    def value(n: TreeNode, prop: PaintProp[?, ?], state: Int): Long = n.resolved(prop, state)

  /** 操作を受けるノードか。ボタンの中の文字のように自分では操作を受けないノードは、
    * いちばん近い「操作を受ける祖先」の状態を引き継ぐ。
    */
  def interactive(n: TreeNode): Boolean =
    n.get(Props.Focusable) || n.get(Props.EventMask) != 0 || n.get(Props.Disabled)

/** 保持型ツリーと計算済みの矩形から Scene を作る (SPEC §6 の Paint)。
  *
  * 下の層から順に、親 → 子の順で描く。不透明度は部分木へ掛け合わせる (重なった子どうしは透けて見える)。
  */
final class Painter(tree: RetainedTree, rects: Rects, scene: Scene, look: Look, letters: TextEngine):
  /** 画面全体を作り直す。 */
  def paint(width: Int, height: Int): Unit =
    scene.begin(width, height)
    letters.begin()
    var l = 0
    while l < Layer.Count do
      node(tree.root(Painter.layers(l)), 0f, 0f, 1f, 0)
      l += 1
    scene.finish()

  /** (ox, oy) は親の左上 (スクロールを引いた後)、inherited は操作を受ける祖先の状態。 */
  private def node(n: TreeNode, ox: Float, oy: Float, parentOpacity: Float, inherited: Int): Unit =
    val i = n.index
    val own = look.stateOf(n)
    val state = if Look.interactive(n) then own else own | inherited
    val opacity = parentOpacity * F32.unpack(look.value(n, Props.Opacity, state))
    if opacity > 0f && n.get(Props.Display) != Display.None then
      val x = ox + rects.x(i)
      val y = oy + rects.y(i)
      val w = rects.w(i)
      val h = rects.h(i)
      n.kind match
        case Painter.Box   => shape(n, x, y, w, h, opacity, state)
        case Painter.Image => image(n, x, y, w, h, opacity, state)
        case Painter.Text  => text(n, x, y, w, h, opacity, state)
        case _             => ()
      if n.childCount > 0 then
        val clip = n.get(Props.Overflow) == Overflow.Hidden
        if clip then
          val b = n.f32(Props.BorderWidth)
          scene.pushClip(x + b, y + b, x + w - b, y + h - b)
        if !scene.clippedOut then
          val cx = x - math.round(n.scrollX)
          val cy = y - math.round(n.scrollY)
          // 状態を引き継ぐのは、操作を受けるノードから子孫へだけ
          val down = if Look.interactive(n) then own else inherited
          var k = 0
          while k < n.childCount do
            node(n.child(k), cx, cy, opacity, down)
            k += 1
        if clip then scene.popClip()

  private def shape(n: TreeNode, x: Float, y: Float, w: Float, h: Float, opacity: Float, state: Int): Unit =
    val fill   = look.value(n, Props.BackgroundColor, state).toInt
    val border = n.f32(Props.BorderWidth)
    val line   = if border > 0f then look.value(n, Props.BorderColor, state).toInt else 0
    if ((fill | line) & 0xff) != 0 then
      val _ = scene.box(x, y, w, h, fill, line, F32.unpack(look.value(n, Props.CornerRadius, state)), border, opacity)

  private def image(n: TreeNode, x: Float, y: Float, w: Float, h: Float, opacity: Float, state: Int): Unit =
    val pos  = n.get(Props.ImageSrcPos)
    val size = n.get(Props.ImageSrcSize)
    if size.x > 0f && size.y > 0f then
      val border = n.f32(Props.BorderWidth)
      val _ = scene.box(
        x, y, w, h,
        look.value(n, Props.ImageTint, state).toInt,
        if border > 0f then look.value(n, Props.BorderColor, state).toInt else 0,
        F32.unpack(look.value(n, Props.CornerRadius, state)), border, opacity,
        n.get(Props.ImageAtlas).id, pos.x, pos.y, pos.x + size.x, pos.y + size.y
      )

  private def text(n: TreeNode, x: Float, y: Float, w: Float, h: Float, opacity: Float, state: Int): Unit =
    val border = n.f32(Props.BorderWidth)
    if border > 0f then
      val _ = scene.box(
        x, y, w, h, 0, look.value(n, Props.BorderColor, state).toInt, F32.unpack(look.value(n, Props.CornerRadius, state)), border, opacity
      )
    letters.draw(scene, n, x + border, y + border, math.max(0f, w - border * 2f), look.value(n, Props.TextColor, state).toInt, opacity)

object Painter:
  private val layers: Array[Layer] = Layer.values
  private inline val Box   = 1
  private inline val Text  = 2
  private inline val Image = 3
