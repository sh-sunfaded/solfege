package solfege.gfx

import scala.scalanative.unsafe.*

/** slf_gfx.c への FFI。1 ライブラリ 1 ファイル (SPEC §19)。 */
@extern
private[gfx] object GfxShim:
  type Handle = Ptr[Byte]

  def slf_gfx_new(atlases: CInt, colorFormat: CInt, depthFormat: CInt, sampleCount: CInt, errbuf: CString, errcap: CInt): Handle = extern
  def slf_gfx_free(g: Handle): Unit = extern
  def slf_gfx_error(g: Handle): CString = extern
  def slf_gfx_load_atlas(g: Handle, slot: CInt, w: CInt, h: CInt, rgba: Ptr[Byte]): CInt = extern
  def slf_gfx_unload_atlas(g: Handle, slot: CInt): Unit = extern
  def slf_gfx_upload_glyphs(g: Handle, n: CInt, ranges: Ptr[CInt], pages: Ptr[Ptr[Byte]]): CInt = extern
  def slf_gfx_upload(g: Handle, words: Ptr[CInt], count: CInt): CInt = extern
  def slf_gfx_draw(g: Handle, batches: Ptr[CInt], n: CInt, surfaceW: CInt, surfaceH: CInt, width: CInt, height: CInt): CInt = extern
