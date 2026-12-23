package solfege.game

import munit.FunSuite

import solfege.ir.{KeyCode, Mods}

class InputQueueTest extends FunSuite:
  import Input.*
  private val a = KeyCode.char('a')
  private def fill(cap: Int)(es: Input*): InputQueue =
    val q = InputQueue(cap)
    es.foreach(e => assert(q.push(e), e.toString))
    q
  private def drain(q: InputQueue): List[Input] = List.unfold(())(_ => q.pop().map((_, ())))

  test("空きがあるうちは、届いたままの順で残る") {
    val es = List(Move(1f, 1f), Move(2f, 2f), Wheel(2f, 2f, 0f, 1f), Down(2f, 2f), Up(2f, 2f), Leave)
    val q  = fill(6)(es*)
    assertEquals(q.takeMerged(), 0)
    assertEquals(drain(q), es)
    assertEquals(q.pop(), None)
  }

  test("いっぱいになったら、ボタンやキーに挟まれた区間ごとに移動は最後だけ、ホイールは合計にする") {
    val q = fill(8)(
      Move(1f, 1f), Move(2f, 2f), Down(2f, 2f), Move(3f, 3f), Move(4f, 4f), Up(4f, 4f), Move(5f, 5f), Move(6f, 6f), KeyDown(a)
    )
    assertEquals(q.takeMerged(), 3)
    assertEquals(q.takeMerged(), 0)
    assertEquals(drain(q), List(Move(2f, 2f), Down(2f, 2f), Move(4f, 4f), Up(4f, 4f), Move(6f, 6f), KeyDown(a)))
  }

  test("単位や修飾キーの違うホイールは混ぜない") {
    val px = WheelUnit.Pixel
    val q = fill(5)(
      Wheel(1f, 1f, 0f, 1f), Wheel(1f, 1f, 0f, 3f, px), Move(2f, 2f), Wheel(3f, 3f, 1f, 2f), Wheel(4f, 4f, 0f, 1f, mods = Mods.Shift), Leave
    )
    assertEquals(q.takeMerged(), 1)
    assertEquals(
      drain(q),
      List(Wheel(3f, 3f, 1f, 3f), Wheel(1f, 1f, 0f, 3f, px), Wheel(4f, 4f, 0f, 1f, mods = Mods.Shift), Move(2f, 2f), Leave)
    )
  }

  test("ボタンとキーは決して捨てず、入りきらなければ断る") {
    val q = fill(4)(KeyDown(a), KeyUp(a), Down(1f, 1f), Up(1f, 1f))
    assert(!q.push(KeyDown(a)))
    assert(!q.push(Move(1f, 1f)))
    assertEquals(q.takeMerged(), 0)
    assertEquals(q.length, 4)
    q.pop(): Unit
    assert(q.push(KeyDown(a)))
    q.clear()
    assertEquals(q.length, 0)
  }
