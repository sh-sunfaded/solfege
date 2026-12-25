package solfege.benchgame

import scala.scalanative.unsafe.*
import scala.util.control.NonFatal

import solfege.game.{Input, SappInput}

/** window.c への FFI。 */
@extern
private object WindowShim:
  type Fn    = CFuncPtr0[Unit]
  type Event = CFuncPtr9[CInt, CInt, CInt, CInt, CInt, CFloat, CFloat, CFloat, CFloat, Unit]
  def window_run(title: CString, width: CInt, height: CInt, init: Fn, frame: Fn, cleanup: Fn, event: Event): CInt = extern
  def window_open_gfx(validate: CInt): Unit = extern
  def window_close_gfx(): Unit = extern
  def window_width(): CInt = extern
  def window_height(): CInt = extern
  def window_dt(): CDouble = extern
  def window_quit(): Unit = extern
  def window_problems(): CInt = extern
  def window_begin(rgba: CInt): CInt = extern
  def window_end(): Unit = extern
  def window_commit(): Unit = extern
  def window_renderer(): CString = extern
  def window_backend(): CString = extern

/** 検査や計測のときに、動いているゲームをのぞく所。 */
trait Watch:
  /** sokol の検査 (使い方の誤りの報告) を行うか。 */
  def validate: Boolean = false
  /** 1 フレームの長さ (µs) を決め打ちにする。None なら、前のフレームから実際にたった時間。 */
  def step: Option[Long] = None
  /** フレームの始め (`Game.frame` の前) に呼ばれる。台本の入力はここで渡す。 */
  def before(g: Game): Unit = ()
  /** 入力が届いた。ゲームに渡す前に呼ばれる。 */
  def heard(e: Input): Unit = ()
  /** OS からの入力 (キー、マウス、フォーカス) をゲームに渡さない。台本や自動操作で遊ぶとき、
    * 手元の操作やフォーカスの移動が混ざらないように。ウィンドウの大きさの変化は渡す。 */
  def ignoresOsInput: Boolean = false
  /** 1 フレーム描いた。画面に出す直前に呼ばれる。 */
  def drawn(g: Game): Unit = ()

/** 本物のウィンドウで遊ぶ。examples/i6 の Window の写しに、フレームの始めの呼び出しと、GPU の名前を足したもの。
  *
  * C から呼ばれる関数は何も捕まえられないので、動いているゲームはここに 1 つだけ置く。
  */
object Window:
  import WindowShim.*

  private var make: (Int, Int) => Either[String, Game] = (_, _) => Left("まだ始まっていません")
  private var game: Option[Game] = None
  private var failure: Option[String] = None
  private var watch: Watch = new Watch {}

  /** ウィンドウを開き、閉じられるまで遊ぶ。
    * @param open ゲームを用意する。ウィンドウの大きさ (画素) を受け取る
    */
  def run(title: String, width: Int, height: Int, watching: Watch = new Watch {})(open: (Int, Int) => Either[String, Game]): Either[String, Unit] =
    make = open
    watch = watching
    failure = None
    val opened = Zone {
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
    if opened != 0 then Left(noDisplay) else failure.toLeft(())

  /** X の画面につなげないときの理由。sokol_app は Linux では X11 でしか開けない。 */
  private def noDisplay: String =
    val display = sys.env.get("DISPLAY").filter(_.nonEmpty).getOrElse("未設定")
    s"X の画面につなげません (DISPLAY=$display)。Wayland のセッションでは Xwayland が要ります"

  def width: Int    = window_width()
  def height: Int   = window_height()
  /** sokol がこれまでに出した警告とエラーの数。 */
  def problems: Int = window_problems()
  def close(): Unit = window_quit()
  /** 描いている GPU の名前 (GL_RENDERER) と、描画の仕組み。 */
  def renderer: String = fromCString(window_renderer())
  def backend: String  = fromCString(window_backend())

  /** 例外を C へ抜けさせない。 */
  private def guard(body: => Unit): Unit =
    try body
    catch case NonFatal(e) => stop(e.toString)
  private def stop(why: String): Unit =
    if failure.isEmpty then failure = Some(why)
    window_quit()

  private def init(): Unit =
    window_open_gfx(if watch.validate then 1 else 0)
    make(width, height) match
      case Right(g) => game = Some(g)
      case Left(e)  => stop(e)

  private def frame(): Unit = game.foreach { g =>
    watch.before(g)
    // UI が止まっても、ゲームは続ける (理由は onUiFault に届く)
    g.frame(watch.step.getOrElse((window_dt() * 1e6).toLong)): Unit
    if window_begin(Scenery.Night) != 0 then
      g.draw(width, height): Unit
      window_end()
    window_commit()
    watch.drawn(g)
    if g.quitting then window_quit()
  }

  private def event(kind: Int, key: Int, repeat: Boolean, button: Int, mods: Int, x: Float, y: Float, dx: Float, dy: Float): Unit = game.foreach { g =>
    if kind == SappInput.Resized then g.ui.resize(width, height): Unit
    else
      SappInput.of(kind, key, repeat, button, mods, x, y, dx, dy).foreach { e =>
        watch.heard(e)
        if !watch.ignoresOsInput then g.input(e)
      }
  }

  private def cleanup(): Unit =
    game.foreach(_.close())
    game = None
    window_close_gfx()
