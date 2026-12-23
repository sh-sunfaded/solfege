package solfege.i6

/** 森の絵。進行 (Sim) の今を、図形に並べて `Canvas` へ渡す。 */
final class Scenery(canvas: Canvas):
  import Scenery.*
  private var camX = 0f
  private var camY = 0f

  /** 見えている範囲の左上 (森の座標)。 */
  def left: Float = camX
  def top: Float  = camY

  /** 守り手が真ん中に来るように見る。森の外は見せない。 */
  def follow(sim: Sim, w: Float, h: Float, shakeX: Float, shakeY: Float): Unit =
    camX = whole(along(sim.x, w, Sim.Width) + shakeX)
    camY = whole(along(sim.y, h, Sim.Height) + shakeY)

  /** @param tick 炎のゆらぎに使う、始まってからのフレーム数 */
  def paint(sim: Sim, w: Float, h: Float, tick: Int): Unit =
    canvas.begin()
    ground.foreach((x, y, r, c) => canvas.shape(x - camX, y - camY, r * 0.4f, r * 0.4f, r, r, 0f, c))
    // 広場
    canvas.shape(fx, fy, 60f, 60f, 60f, 110f, 0f, 0x2a3328ff)
    tufts.foreach { (x, y) =>
      canvas.box(x - camX - 4f, y - camY, 1f, 4f, 1f, 0x2c4a33ff)
      canvas.box(x - camX, y - camY - 2f, 1f, 6f, 1f, 0x35583cff)
      canvas.box(x - camX + 4f, y - camY + 1f, 1f, 3f, 1f, 0x2c4a33ff)
    }
    val heat = sim.fire / 100f
    canvas.light(fx, fy, 150f + 190f * heat + 14f * wave(tick, 47), 0xff8a3000 | (70 + (50 * heat).toInt))
    canvas.light(fx, fy, 70f + 90f * heat + 8f * wave(tick, 29), 0xffb04a00 | 110)
    if sim.burst > 0 then
      val gone = 1f - sim.burst / Sim.BurstSteps.toFloat
      canvas.light(sim.x - camX, sim.y - camY, 40f + (Sim.FlareReach - 10f) * gone * 1.4f, 0xffd98000 | (230 * (1f - gone)).toInt)
    bonfire(heat, tick)
    Story.people.foreach(person(_, tick))
    sim.foes.each(i => foe(sim, i, tick))
    keeper(sim, tick)
    sim.sparks.each(i => canvas.light(sim.sparks.x(i) - camX, sim.sparks.y(i) - camY, 5f, 0xffc46000 | math.min(255, sim.sparks.age(i) * 11)))
    sim.balls.each { i =>
      val x = sim.balls.x(i) - camX
      val y = sim.balls.y(i) - camY
      canvas.light(x, y, 46f, 0xffb45078)
      canvas.light(x, y, 14f, 0xffe0a0ff)
      canvas.disc(x, y, 4.5f, 0xfff6dcff)
    }
    trees.foreach(tree(sim, _, _, _))
    // 画面の端を暗く落とす
    canvas.shape(w / 2f, -60f, w, 30f, 0f, 150f, 0f, 0x02060ab0)
    canvas.shape(w / 2f, h + 60f, w, 30f, 0f, 150f, 0f, 0x02060ab0)
    canvas.shape(-60f, h / 2f, 30f, h, 0f, 170f, 0f, 0x02060ab0)
    canvas.shape(w + 60f, h / 2f, 30f, h, 0f, 170f, 0f, 0x02060ab0)
    // 終わりの 20 秒で空が白む
    val light = 1f - math.min(1f, sim.left / (20f * 60f))
    if light > 0f then canvas.shape(w / 2f, h / 2f, w, h, 0f, 0f, 0.6f, 0x9c84c000 | (light * 90f).toInt)

  private def fx: Float = Sim.FireX - camX
  private def fy: Float = Sim.FireY - camY

  private def shadow(x: Float, y: Float, r: Float): Unit = canvas.shape(x, y, r, r * 0.35f, r, 5f, 0f, 0x00000070)

  private def bonfire(heat: Float, tick: Int): Unit =
    canvas.box(fx - 4f, fy + 9f, 21f, 4.5f, 4f, 0x4a3020ff)
    canvas.box(fx + 5f, fy + 14f, 19f, 4.5f, 4f, 0x5c3c26ff)
    val s = 0.55f + 0.45f * heat
    def flame(dx: Float, up: Float, r: Float, period: Int, c: Int): Unit =
      val v = wave(tick + period * 3, period)
      canvas.shape(fx + dx + (v - 0.5f) * 4f, fy + 6f - up * s - v * 5f, r * s * 0.7f, r * s * (1f + v * 0.25f), r, 4f, 0.35f, c)
    flame(0f, 10f, 19f, 37, 0xe8501cff)
    flame(-8f, 10f, 12f, 23, 0xf07a24ff)
    flame(9f, 12f, 11f, 31, 0xf07a24ff)
    flame(0f, 12f, 11f, 19, 0xffc04cff)
    flame(1f, 9f, 6f, 13, 0xfff0b8ff)

  private def person(p: Person, tick: Int): Unit =
    val x = p.x - camX
    val y = p.y - camY
    val robe = if p.tag == 4 then 0x5d7f56ff else 0x5a6f98ff
    shadow(x, y + 17f, 13f)
    canvas.box(x, y + 4f + wave(tick, 97) * 1.2f, 10f, 13f, 9f, robe)
    canvas.disc(x, y - 13f + wave(tick, 97) * 1.2f, 8.5f, 0xe8c8a4ff)
    canvas.box(x, y - 18f + wave(tick, 97) * 1.2f, 9f, 5f, 5f, if p.tag == 4 then 0xd8d8d0ff else 0x4a3626ff)
    canvas.light(x, y, 60f, 0xffc87826)

  private def foe(sim: Sim, i: Int, tick: Int): Unit =
    val k = sim.foes.kind(i)
    val r = Sim.Radius(k)
    val x = sim.foes.x(i) - camX
    val y = sim.foes.y(i) - camY - wave(tick + i * 17, 53) * 3f
    shadow(x, sim.foes.y(i) - camY + r, r * 0.9f)
    canvas.shape(x, y, r * 0.75f, r * 0.8f, r, r * 0.45f, 0f, 0x1c1030ff)
    canvas.shape(x, y + r * 0.35f, r * 0.6f, r * 0.5f, r, r * 0.35f, 0f, 0x2c1a4cff)
    // 目は進む方を見る
    val dx = sim.foes.dx(i) * 1.6f
    val dy = sim.foes.dy(i) * 1.2f
    val e  = r * 0.14f + 1f
    val c  = if k == Sim.Big then 0xff5a5aff else if k == Sim.Quick then 0x7ae0ffff else 0xd9a8ffff
    canvas.light(x + dx, y + dy - r * 0.1f, r * 1.1f, (c & 0xffffff00) | 60)
    canvas.box(x + dx - r * 0.3f, y + dy - r * 0.1f, e, e * 1.4f, e, c)
    canvas.box(x + dx + r * 0.3f, y + dy - r * 0.1f, e, e * 1.4f, e, c)

  private def keeper(sim: Sim, tick: Int): Unit =
    val x = sim.x - camX
    val y = sim.y - camY
    canvas.light(x, y, 150f + 6f * wave(tick, 41), 0xffc07034)
    shadow(x, y + 17f, 13f)
    // 傷ついた直後は点滅する
    val shown = if sim.safe > 0 && (sim.safe / 4) % 2 == 0 then 0x90 else 0xff
    canvas.box(x, y + 3f, 11f, 14f, 10f, 0xb8452e00 | shown)
    canvas.box(x, y + 11f, 11f, 5f, 4f, 0x93342400 | shown)
    canvas.disc(x, y - 13f, 10.5f, 0xb8452e00 | shown)
    canvas.disc(x + sim.faceX * 2.5f, y - 12f + sim.faceY * 2f, 7f, 0xf0d2b0ff)
    val hx = x + sim.faceX * 16f
    val hy = y + sim.faceY * 12f
    canvas.light(hx, hy, 34f, 0xffc060a0)
    canvas.box(hx, hy, 4f, 5f, 2f, 0xffe6a8ff)

  private def tree(sim: Sim, x: Float, y: Float, r: Float): Unit =
    val sx = x - camX
    val sy = y - camY
    // 守り手が隠れるときは透かす
    val dx = sim.x - x
    val dy = sim.y - (y - r * 0.8f)
    val a  = if dx * dx + dy * dy < r * r * 1.7f then 0x60 else 0xff
    shadow(sx, sy + 6f, r * 0.7f)
    canvas.box(sx, sy - r * 0.1f, r * 0.13f, r * 0.45f, 3f, 0x3a2a20ff)
    canvas.disc(sx - r * 0.42f, sy - r * 0.75f, r * 0.55f, 0x15301f00 | a)
    canvas.disc(sx + r * 0.42f, sy - r * 0.7f, r * 0.58f, 0x15301f00 | a)
    canvas.disc(sx, sy - r * 1.05f, r * 0.68f, 0x1b3d2700 | a)
    canvas.disc(sx - r * 0.12f, sy - r * 1.2f, r * 0.42f, 0x24503300 | a)

object Scenery:
  /** レンダーパスの始めに塗る色。 */
  inline val Night = 0x0d1a17ff

  private def whole(v: Float): Float = math.floor(v + 0.5f).toFloat
  private def along(at: Float, view: Float, size: Float): Float =
    if view >= size then (size - view) / 2f else math.max(0f, math.min(size - view, at - view / 2f))
  /** 0 と 1 の間を行き来する、なめらかな波。 */
  private def wave(t: Int, period: Int): Float =
    val p = (t % period).toFloat / period * 2f
    val v = if p < 1f then p else 2f - p
    v * v * (3f - 2f * v)

  // 木や草の場所は、いつも同じ
  private var seed = 20261223
  private def dice(n: Int): Int =
    seed = seed * 1103515245 + 12345
    ((seed >>> 8) & 0x7fffff) % n
  private def far(x: Float, y: Float, r: Float): Boolean =
    val dx = x - Sim.FireX
    val dy = y - Sim.FireY
    dx * dx + dy * dy > r * r
  private val ground: Vector[(Float, Float, Float, Int)] = Vector.fill(70)(
    (dice(1700) - 50f, dice(1100) - 50f, 90f + dice(130), if dice(2) == 0 then 0x13251fd0 else 0x18302490)
  )
  private val tufts: Vector[(Float, Float)] =
    Vector.fill(220)((dice(1600).toFloat, dice(1000).toFloat)).filter((x, y) => far(x, y, 80f))
  private val trees: Vector[(Float, Float, Float)] =
    Vector.fill(46)((dice(1600).toFloat, dice(1040).toFloat, 34f + dice(26))).filter((x, y, _) => far(x, y, 270f)).sortBy(_._2)
