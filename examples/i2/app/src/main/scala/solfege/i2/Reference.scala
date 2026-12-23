package solfege.i2

import scala.util.Random

import solfege.gfx.{ImageData, Scene}

/** 場面への 1 つの指示。 */
enum Op:
  case Push(x0: Float, y0: Float, x1: Float, y1: Float)
  case Pop
  case Box(x: Float, y: Float, w: Float, h: Float, fill: Int, border: Int, radius: Float, line: Float, opacity: Float)

object Op:
  /** 重なり・端数・半透明・角丸・枠・入れ子の切り抜きが混ざった、でたらめな場面。 */
  def random(rnd: Random, n: Int, width: Int, height: Int): Vector[Op] =
    def pos(max: Int): Float = if rnd.nextInt(3) == 0 then rnd.nextFloat() * (max + 80) - 40 else (rnd.nextInt(max + 80) - 40).toFloat
    def len(max: Int): Float = if rnd.nextInt(3) == 0 then rnd.nextFloat() * max + 0.25f else (rnd.nextInt(max) + 1).toFloat
    def color(): Int = (rnd.nextInt() & ~0xff) | (if rnd.nextBoolean() then 255 else rnd.nextInt(256))
    var depth = 0
    Vector.fill(n) {
      rnd.nextInt(14) match
        case 0 =>
          val (x, y) = (pos(width), pos(height))
          depth += 1
          Op.Push(x, y, x + len(400), y + len(300))
        case 1 | 2 if depth > 0 =>
          depth -= 1
          Op.Pop
        case _ =>
          Op.Box(
            pos(width), pos(height), len(160), len(120), color(), color(),
            radius = if rnd.nextBoolean() then 0f else rnd.nextFloat() * 40,
            line = rnd.nextInt(4) match
              case 0 => (rnd.nextInt(6) + 1).toFloat
              case 1 => rnd.nextFloat() * 12
              case _ => 0f,
            opacity = if rnd.nextInt(3) == 0 then rnd.nextFloat() else 1f
          )
    }

  def feed(ops: Vector[Op], s: Scene, width: Int, height: Int): Unit =
    s.begin(width, height)
    ops.foreach {
      case Push(x0, y0, x1, y1) => s.pushClip(x0, y0, x1, y1)
      case Pop                  => s.popClip()
      case Box(x, y, w, h, fill, border, radius, line, opacity) => s.box(x, y, w, h, fill, border, radius, line, opacity): Unit
    }
    s.finish()

/** 図形を受け取った順に 1 つずつ、CPU で塗る参照実装。
  *
  * まとめ描きも GPU も通らないので、これと一致すれば Scene の並べ替え・転送・シェーダ・混ぜ方がそろって正しい。
  */
object Reference:
  private def clamp01(v: Double): Double = math.max(0.0, math.min(1.0, v))

  /** 画素 (x, y) のうち、四角が覆う割合。角の近くでは、角丸の円までの距離を 1px の幅でぼかす。 */
  private def coverage(x: Int, y: Int, x0: Double, y0: Double, x1: Double, y1: Double, r: Double): Double =
    val area = math.max(0.0, math.min(x + 1.0, x1) - math.max(x.toDouble, x0)) * math.max(0.0, math.min(y + 1.0, y1) - math.max(y.toDouble, y0))
    // 角の円の中心より外側にいるときだけ、円が効く
    val dx = math.max(x0 + r - (x + 0.5), (x + 0.5) - (x1 - r))
    val dy = math.max(y0 + r - (y + 0.5), (y + 0.5) - (y1 - r))
    if dx > 0 && dy > 0 then math.min(area, clamp01(0.5 + r - math.hypot(dx, dy))) else area

  def render(ops: Vector[Op], width: Int, height: Int, background: Int): ImageData =
    val px = new Array[Byte](width * height * 4)
    for i <- 0 until width * height; k <- 0 until 4 do px(i * 4 + k) = (background >>> (24 - k * 8)).toByte
    var clips = List((0, 0, width, height))
    ops.foreach {
      case Op.Push(x0, y0, x1, y1) =>
        val c = clips.head
        clips = (math.max(c._1, math.round(x0)), math.max(c._2, math.round(y0)), math.min(c._3, math.round(x1)), math.min(c._4, math.round(y1))) :: clips
      case Op.Pop => clips = clips.tail
      case b: Op.Box => paint(px, width, b, clips.head)
    }
    ImageData(width, height, px)

  private def paint(px: Array[Byte], width: Int, b: Op.Box, clip: (Int, Int, Int, Int)): Unit =
    val (x0, y0, x1, y1) = (b.x.toDouble, b.y.toDouble, b.x.toDouble + b.w, b.y.toDouble + b.h)
    val r = math.min(b.radius.toDouble, math.min(b.w, b.h) / 2.0)
    val l = b.line.toDouble
    def channel(c: Int, k: Int): Double = ((c >>> (24 - k * 8)) & 0xff) / 255.0
    val fa = channel(b.fill, 3) * b.opacity
    val ba = channel(b.border, 3) * b.opacity
    var y = math.max(clip._2, math.floor(y0 - 1).toInt)
    val yEnd = math.min(clip._4, math.ceil(y1 + 1).toInt)
    while y < yEnd do
      var x = math.max(clip._1, math.floor(x0 - 1).toInt)
      val xEnd = math.min(clip._3, math.ceil(x1 + 1).toInt)
      while x < xEnd do
        val outer = coverage(x, y, x0, y0, x1, y1, r)
        if outer > 0 then
          val inside = math.min(outer, coverage(x, y, x0 + l, y0 + l, x1 - l, y1 - l, math.max(0.0, r - l)))
          val ring = if l > 0 then outer - inside else 0.0
          val at = (y * width + x) * 4
          // 画素のうち outer の割合を図形が覆い、そのうち ring の割合では枠が地の上に重なる
          val alpha = ba * ring + fa * (outer - ba * ring)
          var k = 0
          while k < 4 do
            val src =
              if k == 3 then alpha
              else channel(b.border, k) * ba * ring + channel(b.fill, k) * fa * (outer - ba * ring)
            val dst = (px(at + k) & 0xff) / 255.0
            px(at + k) = math.round(clamp01(src + dst * (1 - alpha)) * 255).toByte
            k += 1
        x += 1
      y += 1
