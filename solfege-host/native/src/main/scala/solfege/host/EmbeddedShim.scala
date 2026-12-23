package solfege.host

import scala.scalanative.unsafe.*

/** `solfege-precompile` が作る solfege_ui.c への FFI。`WasmModule.embedded` を使うゲームだけがリンクする。 */
@extern
private[host] object EmbeddedShim:
  def slf_embedded_wasm(len: Ptr[CSize]): Ptr[Byte] = extern
  def slf_embedded_cwasm(len: Ptr[CSize]): Ptr[Byte] = extern
  /** .cwasm の SHA-256 (16 進 64 文字)。 */
  def slf_embedded_sha256(): CString = extern
