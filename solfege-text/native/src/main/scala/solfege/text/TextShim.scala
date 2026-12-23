package solfege.text

import scala.scalanative.unsafe.*

/** slf_text.c への FFI。1 ライブラリ 1 ファイル (SPEC §19)。 */
@extern
private[text] object TextShim:
  type Handle = Ptr[Byte]

  def slf_text_new(errbuf: CString, errcap: CInt): Handle = extern
  def slf_text_free(t: Handle): Unit = extern
  def slf_text_error(t: Handle): CString = extern
  def slf_text_metrics(t: Handle, font: CInt, out: Ptr[CFloat]): Unit = extern
  def slf_text_load(t: Handle, font: CInt, data: Ptr[Byte], size: CInt, weight: CInt): CInt = extern
  def slf_text_covers(t: Handle, font: CInt, cp: CInt): CInt = extern
  def slf_text_script(cp: CInt): CInt = extern
  def slf_text_shape(t: Handle, font: CInt, script: CInt, text: Ptr[Byte], length: CInt, from: CInt, until: CInt, ligatures: CInt): CInt = extern
  def slf_text_glyphs(t: Handle, glyphs: Ptr[CInt], clusters: Ptr[CInt], advances: Ptr[CFloat], dxs: Ptr[CFloat], dys: Ptr[CFloat]): Unit = extern
  def slf_text_render(t: Handle, font: CInt, glyph: CInt, size: CFloat, phase: CInt, hinted: CInt, box: Ptr[CInt]): Unit = extern
  def slf_text_request(t: Handle, font: CInt, glyph: CInt): CInt = extern
  def slf_text_take(t: Handle, out: Ptr[CInt]): CInt = extern
  def slf_text_copy(t: Handle, dst: Ptr[Byte], stride: CInt): Unit = extern
