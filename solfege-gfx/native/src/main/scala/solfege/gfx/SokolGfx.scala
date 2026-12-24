package solfege.gfx

import scala.scalanative.unsafe.*

/** 描く先のレンダーパスの形式。UI を描くパスと同じものを渡す。値は `sg_pixel_format` で、0 は `sg_setup` に渡した既定。 */
final case class PassFormat(color: Int = 0, depth: Int = 0, samples: Int = 0)

object PassFormat:
  // sg_pixel_format の値。sokol の版を上げてずれたら slf_gfx.c のコンパイルが落ちる
  inline val None         = 1
  inline val Rgba8        = 23
  inline val Bgra8        = 28
  inline val Depth        = 44
  inline val DepthStencil = 45

/** sokol_gfx での描画 (SPEC §6)。ゲームが `sg_setup` を済ませた後に作り、`sg_shutdown` の前に閉じる。
  *
  * sokol の画像と view の枠は、作るときに、登録する画像の数 + 2 ずつ取る。閉じるまで増えも減りもしない。
  */
final class SokolGfx private (handle: GfxShim.Handle) extends Gfx:
  import GfxShim.*
  private var closed = false

  private def result(rc: Int): Either[String, Unit] =
    if rc == 0 then Right(()) else Left(fromCString(slf_gfx_error(handle)))

  def loadAtlas(atlas: Int, image: ImageData): Either[String, Unit] =
    result(slf_gfx_load_atlas(handle, atlas, image.width, image.height, image.rgba.at(0)))

  def unloadAtlas(atlas: Int): Unit = slf_gfx_unload_atlas(handle, atlas)

  def uploadGlyphs(pages: GlyphPages): Either[String, Unit] =
    if !pages.dirty then Right(())
    else
      val n      = pages.count
      val ranges = stackalloc[CInt](GlyphPages.Max * 2)
      val pixels = stackalloc[Ptr[Byte]](GlyphPages.Max)
      var i = 0
      while i < n do
        ranges(i * 2) = pages.dirtyFrom(i)
        ranges(i * 2 + 1) = pages.dirtyUntil(i)
        pixels(i) = pages.page(i).at(0)
        i += 1
      result(slf_gfx_upload_glyphs(handle, n, ranges, pixels)).map(_ => pages.clean())

  def upload(scene: Scene): Either[String, Unit] = result(slf_gfx_upload(handle, scene.data.at(0), scene.count))

  def draw(scene: Scene, width: Int, height: Int): Either[String, Int] =
    val n = slf_gfx_draw(handle, scene.batches.at(0), scene.batchCount, scene.surfaceWidth, scene.surfaceHeight, width, height)
    if n >= 0 then Right(n) else Left(fromCString(slf_gfx_error(handle)))

  def close(): Unit =
    if !closed then
      closed = true
      slf_gfx_free(handle)

object SokolGfx:
  private inline val ErrCap = 256
  /** @param atlases 登録する画像の数。`loadAtlas` に使える番号は、0 からこの手前まで */
  def create(atlases: Int = 0, pass: PassFormat = PassFormat()): Either[String, SokolGfx] =
    val err = stackalloc[CChar](ErrCap)
    !err = 0.toByte
    val h = GfxShim.slf_gfx_new(atlases, pass.color, pass.depth, pass.samples, err, ErrCap)
    if h == null then Left(fromCString(err)) else Right(SokolGfx(h))
