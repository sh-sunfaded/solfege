package solfege.game

import solfege.ir.*

class SappInputTest extends munit.FunSuite:
  /** `sapp_event` のほかの欄には、意味のない値を入れておく。 */
  private def of(kind: Int, key: Int = 999, repeat: Boolean = false, button: Int = 256, mods: Int = 0, x: Float = 7f, y: Float = 8f, dx: Float = 0f, dy: Float = 0f) =
    SappInput.of(kind, key, repeat, button, mods, x, y, dx, dy)

  test("マウス"):
    assertEquals(of(8), Some(Input.Move(7f, 8f)), "入ってきたときの位置も届く")
    assertEquals(of(7), Some(Input.Move(7f, 8f)))
    assertEquals(of(9), Some(Input.Leave))
    assertEquals(of(4, button = 0), Some(Input.Down(7f, 8f, PointerInfo.ButtonLeft)))
    assertEquals(of(5, button = 1), Some(Input.Up(7f, 8f, PointerInfo.ButtonRight)))
    assertEquals(of(4, button = 2), Some(Input.Down(7f, 8f, PointerInfo.ButtonMiddle)))
    assertEquals(of(6, dx = 0.5f, dy = -1f), Some(Input.Wheel(7f, 8f, 0.5f, -1f, WheelUnit.Notch)))

  test("キー"):
    assertEquals(of(1, key = 87), Some(Input.KeyDown(KeyCode.char('W'))))
    assertEquals(of(1, key = 256, repeat = true), Some(Input.KeyDown(KeyCode.Escape, repeat = true)))
    assertEquals(of(2, key = 257, mods = 1), Some(Input.KeyUp(KeyCode.Enter, Mods.Shift)))

  test("修飾キーに混ざるマウスのボタンのビットは落とす"):
    // SAPP_MODIFIER_LMB = 0x100、RMB = 0x200、MMB = 0x400
    assertEquals(of(4, button = 0, mods = 0x102), Some(Input.Down(7f, 8f, PointerInfo.ButtonLeft, Mods.Ctrl)))
    assertEquals(of(7, mods = 0x700), Some(Input.Move(7f, 8f)))

  test("ウィンドウの前後"):
    assertEquals(of(17), Some(Input.AppFocus(true)))
    assertEquals(of(18), Some(Input.AppFocus(false)))

  test("UI に関係のない出来事"):
    // 無効・文字・タッチ・大きさの変化・最小化・復帰・中断・再開・終了の要求・貼り付け・ファイル・将来の番号
    for kind <- Seq(-1, 0, 3, 10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 1000) do assertEquals(of(kind), None, s"番号 $kind")
