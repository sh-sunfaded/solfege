package solfege.benchgame

import scala.scalanative.unsafe.*

/** world.c への FFI。 */
@extern
private object WorldShim:
  def world_new(err: CString, cap: CInt): Ptr[Byte] = extern
  def world_free(w: Ptr[Byte]): Unit = extern
  def world_upload(w: Ptr[Byte], shapes: Ptr[CInt], count: CInt): CInt = extern
  def world_draw(w: Ptr[Byte], viewW: CFloat, viewH: CFloat, light: CFloat, width: CInt, height: CInt): Unit = extern

/** ゲーム自身の描画。角丸の箱と、にじむ光だけを、自分のパイプラインで描く (UI の描画とは何も共有しない)。 */
final class Canvas private (handle: Ptr[Byte]):
  import Canvas.*
  private var words = new Array[Int](1024 * Words)
  private var n = 0

  def begin(): Unit = n = 0
  def count: Int = n

  /** 図形を 1 つ足す。
    * @param hw    半分の幅
    * @param round 角の半径
    * @param blur  縁をぼかす幅
    * @param glow  0 なら上から塗り、1 なら光として足す
    * @param rgba  0xRRGGBBAA
    */
  def shape(x: Float, y: Float, hw: Float, hh: Float, round: Float, blur: Float, glow: Float, rgba: Int): Unit =
    if (n + 1) * Words > words.length then words = java.util.Arrays.copyOf(words, words.length * 2)
    val o = n * Words
    put(o, x)
    put(o + 1, y)
    put(o + 2, hw)
    put(o + 3, hh)
    put(o + 4, round)
    put(o + 5, blur)
    put(o + 6, glow)
    words(o + 7) = java.lang.Integer.reverseBytes(rgba)
    n += 1
  def box(x: Float, y: Float, hw: Float, hh: Float, round: Float, rgba: Int): Unit = shape(x, y, hw, hh, round, 0f, 0f, rgba)
  def disc(x: Float, y: Float, r: Float, rgba: Int): Unit = shape(x, y, r, r, r, 0f, 0f, rgba)
  /** 真ん中から外へ消えていく光。r は届く所まで。 */
  def light(x: Float, y: Float, r: Float, rgba: Int): Unit = shape(x, y, 0f, 0f, 0f, r, 1f, rgba)

  private def put(at: Int, v: Float): Unit = words(at) = java.lang.Float.floatToRawIntBits(v)

  /** GPU へ送る。レンダーパスの外で、`draw` の前に 1 フレームに 1 度だけ呼ぶ。 */
  def upload(): Boolean = WorldShim.world_upload(handle, words.at(0), n) == 0
  /** viewW × viewH の範囲を、いまのレンダーパスの width × height (px) に描く。 */
  def draw(viewW: Float, viewH: Float, light: Float, width: Int, height: Int): Unit = WorldShim.world_draw(handle, viewW, viewH, light, width, height)
  def close(): Unit = WorldShim.world_free(handle)

object Canvas:
  private inline val Words = 8
  def create(): Either[String, Canvas] =
    val err = stackalloc[CChar](256)
    !err = 0.toByte
    val h = WorldShim.world_new(err, 256)
    if h == null then Left(fromCString(err)) else Right(Canvas(h))
