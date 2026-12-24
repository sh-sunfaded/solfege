package solfege.game

import solfege.ir.*

/** 見た目の値を、指定された時間をかけて移り変わらせる (SPEC §6 のホスト側アニメーション)。wasm は呼ばない。
  *
  * 目標が変わった値は、いま画面に出ている値から動き出す。途中でまた変わっても跳ばない (N13)。
  * 前の描画で使われなかった値 (現れたばかりの要素、隠れていた要素) は、すぐ目標の値になる。
  */
final class Transitions(tree: RetainedTree):
  import Transitions.*
  // 値 1 つにつき 1 要素。添字は index × 見た目のプロパティの数 + プロパティの番号
  private var owner = new Array[Long](0) // 要素の Id
  private var from  = new Array[Long](0)
  private var goal  = new Array[Long](0)
  private var start = new Array[Long](0) // 動き始めた時刻 (µs)
  private var used  = new Array[Long](0) // 最後に使った描画の番号
  private var paint = 0L
  private var nowUs = 0L
  private var lastUs = 0L
  private var going = false

  /** 直近の描画に、移り変わりの途中の値があったか。あれば次のフレームも描き直すこと。 */
  def moving: Boolean = going

  /** 描画を始める。前の描画から stepUs (µs) だけ時間が進んだことにする。 */
  def begin(stepUs: Long): Unit =
    lastUs = nowUs
    nowUs += stepUs
    paint += 1
    going = false

  /** state を重ねた値。transition を指定された値は、移り変わりの途中の値になる。 */
  def value(n: TreeNode, prop: PaintProp[?, ?], state: Int): Long =
    val to = n.resolved(prop, state)
    val spec = n.transitionOf(prop)
    if spec == 0 then to
    else
      val k = n.index * PropTable.paintCount + PropTable.paintIndex(prop.id)
      if k >= owner.length then grow(tree.capacity * PropTable.paintCount)
      val color = PropTable.typeOf(prop.id) == PropTable.TColor
      if owner(k) != n.id.raw || used(k) < paint - 1 then
        owner(k) = n.id.raw
        from(k) = to
        goal(k) = to
      else if goal(k) != to then
        from(k) = at(k, lastUs, spec, color)
        goal(k) = to
        start(k) = lastUs // このフレームのうちに動き始める
      used(k) = paint
      if from(k) == to then to
      else
        val v = at(k, nowUs, spec, color)
        if nowUs - start(k) >= span(spec) then from(k) = to else going = true
        v

  /** 時刻 t での値。 */
  private def at(k: Int, t: Long, spec: Int, color: Boolean): Long =
    val p = (t - start(k)).toFloat / span(spec)
    if !(p < 1f) then goal(k) // 長さ 0 なら、割り算は非数になることがある
    else
      val e = ease(spec & 0xff, p)
      if color then mix(from(k), goal(k), e)
      else
        val a = F32.unpack(from(k))
        F32.pack(a + (F32.unpack(goal(k)) - a) * e)

  private def grow(n: Int): Unit =
    def longer(a: Array[Long]) = java.util.Arrays.copyOf(a, n)
    owner = longer(owner)
    from = longer(from)
    goal = longer(goal)
    start = longer(start)
    used = longer(used)

object Transitions:
  /** `duration_ms<<8 | easing` の長さ (µs)。 */
  private def span(spec: Int): Long = (spec >>> 8) * 1000L

  private def ease(easing: Int, p: Float): Float =
    val q = 1f - p
    if easing == Easing.Linear.code then p
    else if easing == Easing.EaseIn.code then p * p * p
    else if easing == Easing.EaseInOut.code then (if p < 0.5f then 4f * p * p * p else 1f - 4f * q * q * q)
    else 1f - q * q * q

  /** 0xRRGGBBAA の色を混ぜる。透明な色の RGB に引きずられないように、不透明度を掛けた値で混ぜる。 */
  private[game] def mix(a: Long, b: Long, t: Float): Long =
    val aa = (a & 0xff).toFloat
    val ba = (b & 0xff).toFloat
    val alpha = aa + (ba - aa) * t
    if alpha <= 0f then 0L
    else
      var out = 0L
      var shift = 24
      while shift > 0 do
        val x = ((a >>> shift) & 0xff) * aa
        val y = ((b >>> shift) & 0xff) * ba
        out |= math.min(255, math.round((x + (y - x) * t) / alpha)).toLong << shift
        shift -= 8
      out | math.round(alpha).toLong
