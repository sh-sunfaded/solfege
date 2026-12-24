package solfege.stage

import scala.scalanative.unsafe.*

import solfege.gfx.{ImageData, Images}
import solfege.kit.Check

@extern
private object StageShim:
  def stage_open(w: CInt, h: CInt, hardware: CInt, validate: CInt, err: CString, cap: CInt): CInt = extern
  def stage_backend(): CString = extern
  def stage_renderer(): CString = extern
  def stage_begin(rgba: CInt): Unit = extern
  def stage_end(): Unit = extern
  def stage_commit(): Unit = extern
  def stage_finish(): Unit = extern
  def stage_read(out: Ptr[Byte]): CInt = extern
  def stage_problems(): CInt = extern
  def stage_log(): CString = extern
  def stage_log_clear(): Unit = extern
  def stage_close(): Unit = extern
  def stage_png_encode(rgba: Ptr[Byte], w: CInt, h: CInt, len: Ptr[CInt]): Ptr[Byte] = extern
  def stage_png_free(p: Ptr[Byte]): Unit = extern

/** 検査・計測用の「画面のないゲーム」。sokol と描画先の画像 1 枚を持ち、描いた画素を読み返せる。 */
final class Stage private (val width: Int, val height: Int):
  import StageShim.*
  /** "gl" か "d3d11"。ゴールデン画像のフォルダ名になる。 */
  val backend: String  = fromCString(stage_backend())
  val renderer: String = fromCString(stage_renderer())

  /** 描画命令を出した時点で CPU が頂点の計算までするドライバか。描画命令の時間に GPU の仕事が混ざる。 */
  val cpuDriver: Boolean = Stage.isCpu(renderer)

  /** 背景色 (0xRRGGBBAA) で塗り、レンダーパスの中で body を行う。 */
  def pass(clear: Int = Stage.Background)(body: => Unit): Unit =
    stage_begin(clear)
    body
    stage_end()
  /** sokol のフレームを終える。 */
  def commit(): Unit = stage_commit()
  /** GPU が仕事を終えるまで待つ。 */
  def finish(): Unit = stage_finish()

  def read(): ImageData =
    val px = new Array[Byte](width * height * 4)
    if stage_read(px.at(0)) != 0 then throw IllegalStateException("描画先を読み返せません")
    ImageData(width, height, px)

  /** 前に確かめてから、警告とエラー (sokol の検査と GPU) が出ていないこと。 */
  def noProblems(what: String): Unit =
    val n = stage_problems()
    Check(n == 0, s"$what: sokol の検査と GPU のエラーが 0 件")
    if n != 0 then println(fromCString(stage_log()))
    stage_log_clear()
  /** 溜まった報告を捨てる。わざと失敗させた後に呼ぶ。 */
  def forget(): Unit = stage_log_clear()
  def close(): Unit = stage_close()

object Stage:
  val Background = 0x20242cff

  /** CPU で描くドライバの名前か。 */
  def isCpu(renderer: String): Boolean = Seq("llvmpipe", "softpipe", "Basic Render").exists(renderer.contains(_))

  /** hardware = false なら CPU 描画 (llvmpipe / WARP)。validate = false なら sokol の検査を切る。 */
  def open(width: Int, height: Int, hardware: Boolean = false, validate: Boolean = true): Either[String, Stage] =
    val err = stackalloc[CChar](512)
    !err = 0.toByte
    if StageShim.stage_open(width, height, if hardware then 1 else 0, if validate then 1 else 0, err, 512) != 0 then Left(fromCString(err))
    else Right(Stage(width, height))

object Png:
  def decode(bytes: Array[Byte]): Either[String, ImageData] = Images.png(bytes)
  def encode(im: ImageData): Array[Byte] =
    val len = stackalloc[CInt]()
    val p = StageShim.stage_png_encode(im.rgba.at(0), im.width, im.height, len)
    if p == null then throw IllegalStateException("PNG を書き出せません")
    val out = new Array[Byte](!len)
    var i = 0
    while i < out.length do
      out(i) = p(i)
      i += 1
    StageShim.stage_png_free(p)
    out

/** 画像どうしの違い。 */
final case class Diff(
    /** どれかの成分が `tolerance` を超えて違う画素の数。 */
    pixels: Int,
    /** 成分ごとの差の最大 (0〜255)。 */
    max: Int,
    total: Int
):
  def ratio: Double = pixels.toDouble / total
  override def toString: String = f"違う画素 $pixels%d / $total%d (${ratio * 100}%.4f%%), 最大差 $max%d"

object Diff:
  /** 成分の差が tolerance 以下の画素は同じとみなす。 */
  def of(a: ImageData, b: ImageData, tolerance: Int): Diff =
    if a.width != b.width || a.height != b.height then Diff(Int.MaxValue, 255, 1)
    else
      var n = 0
      var max = 0
      var i = 0
      while i < a.rgba.length do
        var d = 0
        var k = 0
        while k < 4 do
          d = math.max(d, math.abs((a.rgba(i + k) & 0xff) - (b.rgba(i + k) & 0xff)))
          k += 1
        if d > tolerance then n += 1
        max = math.max(max, d)
        i += 4
      Diff(n, max, a.width * a.height)

  /** 違いを明るさで表した画像 (差を 8 倍に強調)。 */
  def image(a: ImageData, b: ImageData): ImageData =
    val px = new Array[Byte](a.rgba.length)
    var i = 0
    while i < px.length do
      px(i) = if i % 4 == 3 then -1 else math.min(255, math.abs((a.rgba(i) & 0xff) - (b.rgba(i) & 0xff)) * 8).toByte
      i += 1
    ImageData(a.width, a.height, px)
