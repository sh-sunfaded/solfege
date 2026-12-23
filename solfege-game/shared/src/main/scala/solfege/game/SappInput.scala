package solfege.game

import solfege.ir.{KeyCode, Mods}

/** sokol_app の出来事 (`sapp_event`) を `Input` に変える (SPEC §8)。
  *
  * sokol_app を自分で組み込むゲームが、`event_cb` に届いた値をそのまま渡すためのもの。Solfege は sokol_app を呼ばない。
  */
object SappInput:
  /** 番号は `sapp_event_type`。UI に関係のない出来事 (大きさの変化、文字、終了の要求など) は None。
    *
    * @param kind     `type`
    * @param key      `key_code`
    * @param button   `mouse_button`
    * @param mods     `modifiers`。マウスのボタンのビットが入っていてもよい
    * @param x        `mouse_x` を UI サーフェスの論理ピクセルに直したもの。フレームバッファと同じ大きさなら、そのままの値
    * @param y        `mouse_y` を同じように直したもの
    * @param scrollX  `scroll_x`。1 目盛りが 1
    * @param scrollY  `scroll_y`
    */
  def of(kind: Int, key: Int, repeat: Boolean, button: Int, mods: Int, x: Float, y: Float, scrollX: Float, scrollY: Float): Option[Input] =
    def held = Mods.of(mods)
    kind match
      case KeyDown            => Some(Input.KeyDown(KeyCode.of(key), repeat, held))
      case KeyUp              => Some(Input.KeyUp(KeyCode.of(key), held))
      case MouseDown          => Some(Input.Down(x, y, button, held))
      case MouseUp            => Some(Input.Up(x, y, button, held))
      case MouseMove | MouseEnter => Some(Input.Move(x, y, held))
      case MouseLeave         => Some(Input.Leave)
      case MouseScroll        => Some(Input.Wheel(x, y, scrollX, scrollY, WheelUnit.Notch, held))
      case Focused            => Some(Input.AppFocus(true))
      case Unfocused          => Some(Input.AppFocus(false))
      case _                  => None

  // sapp_event_type
  inline val KeyDown     = 1
  inline val KeyUp       = 2
  inline val MouseDown   = 4
  inline val MouseUp     = 5
  inline val MouseScroll = 6
  inline val MouseMove   = 7
  inline val MouseEnter  = 8
  inline val MouseLeave  = 9
  inline val Resized     = 14
  inline val Focused     = 17
  inline val Unfocused   = 18
