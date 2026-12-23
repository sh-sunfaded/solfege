package solfege.game

import solfege.gfx.Scene
import solfege.ir.*
import solfege.layout.Rects
import solfege.text.TextEngine

/** 保持型ツリーと計算済みの矩形から Scene を作る (SPEC §6 の Paint)。
  *
  * 下の層から順に、親 → 子の順で描く。不透明度は部分木へ掛け合わせる (重なった子どうしは透けて見える)。
  */
final class Painter(
    tree: RetainedTree, rects: Rects, scene: Scene, letters: TextEngine, router: InputRouter, transitions: Transitions
):
  /** 今の層でフォーカスの枠を付ける要素。 */
  private var ring: Option[Painter.Ring] = None

  /** 画面全体を作り直す。stepUs は前の描画からアニメーションを進める時間。 */
  def paint(width: Int, height: Int, stepUs: Long): Unit =
    scene.begin(width, height)
    letters.begin()
    transitions.begin(stepUs)
    var l = 0
    while l < Layer.Count do
      node(tree.root(Painter.layers(l)), 0f, 0f, 1f, 0)
      ring.foreach(focusRing)
      ring = None
      l += 1
    scene.finish()

  /** (ox, oy) は親の左上 (スクロールを引いた後)、inherited は操作を受ける祖先の状態。 */
  private def node(n: TreeNode, ox: Float, oy: Float, parentOpacity: Float, inherited: Int): Unit =
    if n.get(Props.Display) != Display.None then
      // 自分で操作を受けるノードは、祖先の状態のうち disabled だけを引き継ぐ
      val whole = NodeRules.interactive(n)
      val state = router.stateOf(n) | (if whole then inherited & StyleState.Disabled.code else inherited)
      val opacity = parentOpacity * F32.unpack(transitions.value(n, Props.Opacity, state))
      if opacity > 0f then
        val i = n.index
        val x = ox + rects.x(i)
        val y = oy + rects.y(i)
        val w = rects.w(i)
        val h = rects.h(i)
        n.kind match
          case Painter.Box   => shape(n, x, y, w, h, opacity, state)
          case Painter.Image => image(n, x, y, w, h, opacity, state)
          case Painter.Text  => text(n, x, y, w, h, opacity, state)
          case _             => ()
        if router.ringed(n) then
          ring = Some(Painter.Ring(x, y, w, h, F32.unpack(transitions.value(n, Props.CornerRadius, state)), opacity, scene.clip))
        if n.childCount > 0 then
          val clip = NodeRules.clips(n)
          if clip then
            val b = n.f32(Props.BorderWidth)
            scene.pushClip(x + b, y + b, x + w - b, y + h - b)
          if !scene.clippedOut then
            val cx = x - math.round(n.scrollX)
            val cy = y - math.round(n.scrollY)
            // 子孫へ渡すのは、操作を受けるノードの状態だけ
            val down = if whole then state else inherited
            var k = 0
            while k < n.childCount do
              node(n.child(k), cx, cy, opacity, down)
              k += 1
          if clip then scene.popClip()

  /** フォーカスの枠。どんな色の上でも見えるように、明るい線の外側に暗い線を重ねる。
    *
    * 一覧の幅いっぱいの行でも枠が欠けないように、祖先のクリップを枠の太さだけ広げて描く。
    */
  private def focusRing(r: Painter.Ring): Unit =
    val (x0, y0, x1, y1) = r.clip
    if x0 < x1 && y0 < y1 then
      scene.pushClip(x0 - 3f, y0 - 3f, x1 + 3f, y1 + 3f)
      def line(gap: Float, width: Float, color: Int) =
        scene.box(r.x - gap, r.y - gap, r.w + gap * 2f, r.h + gap * 2f, 0, color, r.radius + gap, width, r.opacity): Unit
      line(3f, 1f, 0x000000b3)
      line(2f, 2f, 0xffffffff)
      scene.popClip()

  private def shape(n: TreeNode, x: Float, y: Float, w: Float, h: Float, opacity: Float, state: Int): Unit =
    val fill   = transitions.value(n, Props.BackgroundColor, state).toInt
    val border = n.f32(Props.BorderWidth)
    val line   = if border > 0f then transitions.value(n, Props.BorderColor, state).toInt else 0
    if ((fill | line) & 0xff) != 0 then
      val _ = scene.box(x, y, w, h, fill, line, F32.unpack(transitions.value(n, Props.CornerRadius, state)), border, opacity)

  private def image(n: TreeNode, x: Float, y: Float, w: Float, h: Float, opacity: Float, state: Int): Unit =
    val pos  = n.get(Props.ImageSrcPos)
    val size = n.get(Props.ImageSrcSize)
    if size.x > 0f && size.y > 0f then
      val border = n.f32(Props.BorderWidth)
      val _ = scene.box(
        x, y, w, h,
        transitions.value(n, Props.ImageTint, state).toInt,
        if border > 0f then transitions.value(n, Props.BorderColor, state).toInt else 0,
        F32.unpack(transitions.value(n, Props.CornerRadius, state)), border, opacity,
        n.get(Props.ImageAtlas).id, pos.x, pos.y, pos.x + size.x, pos.y + size.y
      )

  private def text(n: TreeNode, x: Float, y: Float, w: Float, h: Float, opacity: Float, state: Int): Unit =
    val border = n.f32(Props.BorderWidth)
    if border > 0f then
      val _ = scene.box(
        x, y, w, h, 0, transitions.value(n, Props.BorderColor, state).toInt, F32.unpack(transitions.value(n, Props.CornerRadius, state)), border, opacity
      )
    val i = n.index
    letters.draw(
      scene, n, x + rects.textX(i), y + rects.textY(i), rects.textW(i), rects.wrapW(i), transitions.value(n, Props.TextColor, state).toInt, opacity
    )

object Painter:
  /** フォーカスの枠を付ける矩形と、そこでのクリップ。 */
  private final class Ring(
      val x: Float, val y: Float, val w: Float, val h: Float, val radius: Float, val opacity: Float, val clip: (Int, Int, Int, Int)
  )
  private val layers: Array[Layer] = Layer.values
  private inline val Box   = 1
  private inline val Text  = 2
  private inline val Image = 3
