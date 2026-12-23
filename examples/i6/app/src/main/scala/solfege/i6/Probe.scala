package solfege.i6

import scala.scalanative.unsafe.*

import solfege.gfx.ImageData
import solfege.ir.KeyCode

/** probe.c への FFI。 */
@extern
private object ProbeShim:
  def probe_backend(): CString = extern
  def probe_renderer(): CString = extern
  def probe_read(out: Ptr[Byte], width: CInt, height: CInt): CInt = extern
  def probe_move(x: CInt, y: CInt): Unit = extern
  def probe_button(down: CInt): Unit = extern
  def probe_wheel(notches: CInt): Unit = extern
  def probe_key(code: CInt, down: CInt): Unit = extern
  def probe_focus(on: CInt): Unit = extern
  def probe_resize(width: CInt, height: CInt): Unit = extern
  def probe_minimize(on: CInt): Unit = extern
  def probe_minimized(): CInt = extern
  def probe_close(): Unit = extern

/** 開いているウィンドウを、OS の側からのぞき、操作する。操作の結果は、次かその次のフレームに届く。 */
object Probe:
  import ProbeShim.*

  /** "gl" か "d3d11"。 */
  def backend: String  = fromCString(probe_backend())
  def renderer: String = fromCString(probe_renderer())

  /** 描き終えて、まだ画面に出していない絵。`Watch.drawn` の中で呼ぶこと。 */
  def look(): ImageData =
    val (w, h) = (Window.width, Window.height)
    val px = new Array[Byte](w * h * 4)
    if probe_read(px.at(0), w, h) != 0 then throw IllegalStateException("ウィンドウの絵を読み返せません")
    ImageData(w, h, px)

  def move(x: Int, y: Int): Unit         = probe_move(x, y)
  /** マウスの左ボタン。いまの位置で押す・離す。 */
  def button(down: Boolean): Unit        = probe_button(bit(down))
  /** 奥へ回すと正。 */
  def wheel(notches: Int): Unit          = probe_wheel(notches)
  def key(k: KeyCode, down: Boolean): Unit = probe_key(k.code, bit(down))
  def focus(on: Boolean): Unit           = probe_focus(bit(on))
  def resize(w: Int, h: Int): Unit       = probe_resize(w, h)
  /** 最小化する・戻す。Windows だけ。 */
  def minimize(on: Boolean): Unit        = probe_minimize(bit(on))
  def minimized: Boolean                 = probe_minimized() != 0
  /** ウィンドウの「閉じる」を押す。 */
  def close(): Unit                      = probe_close()

  private def bit(b: Boolean): Int = if b then 1 else 0
