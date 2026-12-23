package solfege.layout

import scala.scalanative.unsafe.*

/** slf_layout.cpp への FFI。1 ライブラリ 1 ファイル (SPEC §19)。 */
@extern
private[layout] object YogaShim:
  type Handle   = Ptr[Byte]
  type Measure  = CFuncPtr3[CInt, CFloat, Ptr[CFloat], Unit]
  type Baseline = CFuncPtr2[CInt, CFloat, CFloat]

  def slf_layout_new(roots: CInt, measure: Measure, baseline: Baseline): Handle = extern
  def slf_layout_free(h: Handle): Unit = extern
  def slf_layout_error(h: Handle): CString = extern
  def slf_layout_reset(h: Handle): CInt = extern
  def slf_layout_add(h: Handle, node: CInt, parent: CInt, at: CInt, kind: CInt): CInt = extern
  def slf_layout_move(h: Handle, node: CInt, parent: CInt, at: CInt): CInt = extern
  def slf_layout_remove(h: Handle, node: CInt): CInt = extern
  def slf_layout_set(h: Handle, node: CInt, prop: CInt, raw: CLongLong): CInt = extern
  def slf_layout_touch(h: Handle, node: CInt): CInt = extern
  def slf_layout_run(h: Handle, width: CFloat, height: CFloat): CInt = extern
  def slf_layout_read(h: Handle, node: CInt, out: Ptr[CFloat]): CInt = extern
