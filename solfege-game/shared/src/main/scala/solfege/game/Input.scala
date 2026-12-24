package solfege.game

import scala.collection.mutable.{ArrayBuffer, ArrayDeque}

import solfege.ir.{F32, KeyCode, Mods, PointerInfo}

/** ホイールの量の単位。環境による違いをここで吸収する (SPEC §8)。 */
enum WheelUnit(val px: Float) derives CanEqual:
  /** 1 = ホイール 1 目盛り。 */
  case Notch extends WheelUnit(72f)
  /** 1 = 1 行。 */
  case Line extends WheelUnit(24f)
  /** 論理ピクセル。タッチパッドのように細かく届くもので、OS が滑らかにしているのでそのまま動かす。 */
  case Pixel extends WheelUnit(1f)

/** ゲームのウィンドウに届いた生の入力。座標は UI サーフェスの論理ピクセル (左上が原点)。NaN や ±100 万を超える値は、
  * 位置なら直前のまま、ホイールの量なら 0 として扱う。
  *
  * どの要素に届けるか、UI が使うかどうかは Solfege が決める。ボタンの番号は `PointerInfo.ButtonLeft` など、
  * キーの番号は `KeyCode` で、どちらも sokol_app と同じ。
  */
enum Input derives CanEqual:
  /** ポインタが動いた。 */
  case Move(x: Float, y: Float, mods: Mods = Mods.none)
  case Down(x: Float, y: Float, button: Int = PointerInfo.ButtonLeft, mods: Mods = Mods.none)
  case Up(x: Float, y: Float, button: Int = PointerInfo.ButtonLeft, mods: Mods = Mods.none)
  /** ポインタがウィンドウの外へ出た。 */
  case Leave
  /** ホイール。符号は sokol_app や GLFW と同じで、奥へ回すと dy が正 (中身は上へ戻る)、左へ倒すと dx が正。 */
  case Wheel(x: Float, y: Float, dx: Float, dy: Float, unit: WheelUnit = WheelUnit.Notch, mods: Mods = Mods.none)
  /** repeat は、押し続けている間に OS が繰り返し送ってくるもの。 */
  case KeyDown(key: KeyCode, repeat: Boolean = false, mods: Mods = Mods.none)
  case KeyUp(key: KeyCode, mods: Mods = Mods.none)
  /** ウィンドウが前に出た・後ろへ回った。 */
  case AppFocus(focused: Boolean)

/** 溜めておいた入力 1 つの結果。consumed が false のものはゲームで使ってよい。 */
final case class Handled(input: Input, consumed: Boolean) derives CanEqual

/** フレームの外で届いた入力の置き場 (SPEC §8 F1)。
  *
  * いっぱいになったら、続けて届いた移動とホイールだけをまとめて場所を空ける。ボタンとキーは決して捨てない
  * (押しっぱなしになるため)。それでも空かないときは受け取りを断り、呼び出し側がゲームへ渡す。
  */
final class InputQueue(cap: Int):
  private var items = new ArrayDeque[Input]
  private var merged = 0

  def length: Int = items.length

  /** 溜める。受け取れなければ false。 */
  def push(e: Input): Boolean =
    if items.length >= cap then compact()
    if items.length >= cap then false
    else
      items += e
      true

  /** 先頭から取り出す。空なら None。 */
  def pop(): Option[Input] = items.removeHeadOption()

  /** 溜まっている入力をすべて処理し、届いた順に、1 つずつの結果を out に足す。route は、UI が使ったかを返す。
    *
    * 続けて届いた移動は、最後のものだけを route に渡して、結果はどれも同じとする。移動のたびに、ポインタの下を探して画面の要素を
    * 調べ直すため。1 秒に千回も届くマウスでは、要素が多いと、それだけでほかのことをする時間がなくなる。
    */
  def drain(out: ArrayBuffer[Handled])(route: Input => Boolean): Unit =
    var next = pop()
    var from = out.length // まだ結果の決まっていない移動の始まり
    while next.nonEmpty do
      val e = next
      next = pop()
      e.foreach { x =>
        out += Handled(x, false)
        if !InputQueue.superseded(x, next) then
          if route(x) then
            while from < out.length do
              out(from) = out(from).copy(consumed = true)
              from += 1
          from = out.length
      }

  /** 前に聞いてからまとめて消えた数。 */
  def takeMerged(): Int =
    val n = merged
    merged = 0
    n

  def clear(): Unit =
    items.clear()
    merged = 0

  /** ボタンやキーに挟まれた区間ごとに、移動は最後の 1 つ、ホイールは同じ単位と修飾キーの合計にする。 */
  private def compact(): Unit =
    val out    = new ArrayDeque[Input](cap)
    val wheels = new ArrayDeque[Input.Wheel]
    var move: Option[Input] = None
    def flush(): Unit =
      out ++= wheels
      wheels.clear()
      out ++= move
      move = None
    items.foreach {
      case m: Input.Move => move = Some(m)
      case w: Input.Wheel =>
        wheels.indexWhere(v => v.unit == w.unit && v.mods == w.mods) match
          case -1 => wheels += w
          case i  => wheels(i) = Input.Wheel(w.x, w.y, wheels(i).dx + w.dx, wheels(i).dy + w.dy, w.unit, w.mods)
      case e =>
        flush()
        out += e
    }
    flush()
    merged += items.length - out.length
    items = out

object InputQueue:
  /** x が移動で、すぐ後にも移動が届いているか。位置として扱えない移動は、前の位置を消さない。 */
  private def superseded(x: Input, next: Option[Input]): Boolean = (x, next) match
    case (_: Input.Move, Some(Input.Move(a, b, _))) => F32.ok(a) && F32.ok(b)
    case _                                          => false
