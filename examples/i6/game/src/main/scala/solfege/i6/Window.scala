package solfege.i6

import scala.scalanative.unsafe.*
import scala.util.control.NonFatal

import solfege.game.SappInput

/** window.c への FFI。 */
@extern
private object WindowShim:
  type Fn    = CFuncPtr0[Unit]
  type Event = CFuncPtr9[CInt, CInt, CInt, CInt, CInt, CFloat, CFloat, CFloat, CFloat, Unit]
  def window_run(title: CString, width: CInt, height: CInt, init: Fn, frame: Fn, cleanup: Fn, event: Event): Unit = extern
  def window_open_gfx(): Unit = extern
  def window_close_gfx(): Unit = extern
  def window_width(): CInt = extern
  def window_height(): CInt = extern
  def window_dt(): CDouble = extern
  def window_quit(): Unit = extern
  def window_problems(): CInt = extern
  def window_begin(rgba: CInt): CInt = extern
  def window_end(): Unit = extern
  def window_commit(): Unit = extern

/** 本物のウィンドウで遊ぶ。
  *
  * C から呼ばれる関数は何も捕まえられないので、動いているゲームはここに 1 つだけ置く。
  */
object Window:
  import WindowShim.*

  private var make: (Int, Int) => Either[String, Game] = (_, _) => Left("まだ始まっていません")
  private var game: Option[Game] = None
  private var failure: Option[String] = None
  private var after: Game => Unit = _ => ()

  /** ウィンドウを開き、閉じられるまで遊ぶ。
    * @param open  ゲームを用意する。ウィンドウの大きさ (画素) を受け取る
    * @param drawn 1 フレーム描くたびに、画面に出す直前に呼ばれる (検査用)
    */
  def run(title: String, width: Int, height: Int, drawn: Game => Unit = _ => ())(open: (Int, Int) => Either[String, Game]): Either[String, Unit] =
    make = open
    after = drawn
    Zone {
      window_run(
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

  def width: Int    = window_width()
  def height: Int   = window_height()
  /** sokol がこれまでに出した警告とエラーの数。 */
  def problems: Int = window_problems()
  def close(): Unit = window_quit()

  /** 例外を C へ抜けさせない。 */
  private def guard(body: => Unit): Unit =
    try body
    catch case NonFatal(e) => stop(e.toString)
  private def stop(why: String): Unit =
    if failure.isEmpty then failure = Some(why)
    window_quit()

  private def init(): Unit =
    window_open_gfx()
    make(width, height) match
      case Right(g) => game = Some(g)
      case Left(e)  => stop(e)

  private def frame(): Unit = game.foreach { g =>
    // UI が止まっても、ゲームは続ける (理由は onUiFault に届く)
    g.frame((window_dt() * 1e6).toLong): Unit
    if window_begin(Scenery.Night) != 0 then
      g.draw(width, height): Unit
      window_end()
    window_commit()
    after(g)
    if g.quitting then window_quit()
  }

  private def event(kind: Int, key: Int, repeat: Boolean, button: Int, mods: Int, x: Float, y: Float, dx: Float, dy: Float): Unit = game.foreach { g =>
    if kind == SappInput.Resized then g.ui.resize(width, height): Unit
    else SappInput.of(kind, key, repeat, button, mods, x, y, dx, dy).foreach(g.input)
  }

  private def cleanup(): Unit =
    game.foreach(_.close())
    game = None
    window_close_gfx()
