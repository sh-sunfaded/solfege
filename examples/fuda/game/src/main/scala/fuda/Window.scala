package fuda

import scala.scalanative.unsafe.*
import scala.util.control.NonFatal

import solfege.game.SappInput

/** fuda_window.c への FFI。 */
@extern
private object WindowShim:
  type Fn    = CFuncPtr0[Unit]
  type Event = CFuncPtr9[CInt, CInt, CInt, CInt, CInt, CFloat, CFloat, CFloat, CFloat, Unit]
  def fuda_run(title: CString, width: CInt, height: CInt, init: Fn, frame: Fn, cleanup: Fn, event: Event): Unit = extern
  def fuda_open_gfx(): Unit = extern
  def fuda_close_gfx(): Unit = extern
  def fuda_width(): CInt = extern
  def fuda_height(): CInt = extern
  def fuda_dt(): CDouble = extern
  def fuda_quit(): Unit = extern
  def fuda_begin(): CInt = extern
  def fuda_end(): Unit = extern
  def fuda_commit(): Unit = extern

/** ウィンドウを開いて、閉じられるまで動かす。
  *
  * C から呼ばれる関数は何も捕まえられないので、動いているゲームはここに 1 つだけ置く。
  */
object Window:
  import WindowShim.*

  private var make: (Int, Int) => Either[String, Game] = (_, _) => Left("まだ始まっていません")
  private var game: Option[Game] = None
  private var failure: Option[String] = None

  /** @param open ゲームを用意する。ウィンドウの大きさ (画素) を受け取る */
  def run(title: String, width: Int, height: Int)(open: (Int, Int) => Either[String, Game]): Either[String, Unit] =
    make = open
    Zone {
      fuda_run(
        toCString(title), width, height,
        CFuncPtr0.fromScalaFunction(() => guard(init())),
        CFuncPtr0.fromScalaFunction(() => guard(frame())),
        CFuncPtr0.fromScalaFunction(() => guard(cleanup())),
        CFuncPtr9.fromScalaFunction((kind, key, repeat, button, mods, x, y, dx, dy) =>
          guard(event(kind, key, repeat != 0, button, mods, x, y, dx, dy))
        )
      )
    }
    failure.toLeft(())

  /** 例外を C へ抜けさせない。 */
  private def guard(body: => Unit): Unit =
    try body
    catch case NonFatal(e) => stop(e.toString)
  private def stop(why: String): Unit =
    if failure.isEmpty then failure = Some(why)
    fuda_quit()

  private def init(): Unit =
    fuda_open_gfx()
    make(fuda_width(), fuda_height()) match
      case Right(g) => game = Some(g)
      case Left(e)  => stop(e)

  private def frame(): Unit = game.foreach { g =>
    // UI の計算と GPU への転送は、レンダーパスの外で済ませる
    g.frame((fuda_dt() * 1e6).toLong)
    if fuda_begin() != 0 then
      g.ui.draw(fuda_width(), fuda_height()): Unit
      fuda_end()
    fuda_commit()
    if g.quitting then fuda_quit()
  }

  private def event(kind: Int, key: Int, repeat: Boolean, button: Int, mods: Int, x: Float, y: Float, dx: Float, dy: Float): Unit = game.foreach { g =>
    if kind == SappInput.Resized then g.ui.resize(fuda_width(), fuda_height()): Unit
    else SappInput.of(kind, key, repeat, button, mods, x, y, dx, dy).foreach(g.input)
  }

  private def cleanup(): Unit =
    game.foreach(_.ui.shutdown(): Unit)
    game = None
    fuda_close_gfx()
