package solfege.game

import munit.FunSuite

import solfege.host.*
import solfege.ir.*
import solfege.ui.*

class TransitionTest extends FunSuite:
  private def at(x: Int, y: Int, w: Int, h: Int): Mod[NodeKind] =
    style(left := x.px, top := y.px, width := w.px, height := h.px)
  /** 明るさ v (0〜255) の灰色。 */
  private def gray(v: Int): Color = Color.rgb(v * 0x010101)
  private def level(q: Quad): Int = (q.fill >>> 8) & 0xff
  private val on  = Input.Move(10f, 10f)
  private val off = Input.Move(300f, 200f)

  test("hover の見た目は、指定した時間をかけて変わる。wasm は呼ばず、終わったら止まる") {
    val r = Rig.of(box(
      box(at(0, 0, 50, 50), backgroundColor := gray(0), backgroundColor.hover := gray(200), backgroundColor.transition(100, Easing.Linear))
    ))
    def next(dtMs: Long)(body: => Unit = ()): (Int, Boolean, Boolean) =
      val f = r.frame(dtMs)(body).fold(e => fail(e.message), identity)
      (level(r.quads.head), f.uiRan, f.needsNextFrame)
    r.frame()(): Unit
    assertEquals(next(10)(r.send(on): Unit), (20, false, true), "載ったフレームから動き始める")
    assertEquals(next(40)(), (100, false, true))
    assertEquals(next(30)(), (160, false, true))
    assertEquals(next(30)(), (200, false, false))
    assertEquals(next(30)(), (200, false, false))
    assert(!r.ui.repainted, "止まったら描き直さない")
  }

  test("途中で目標が変わったら、いまの値から動き直す") {
    val r = Rig.of(box(
      box(at(0, 0, 50, 50), backgroundColor := gray(0), backgroundColor.hover := gray(200), backgroundColor.transition(100, Easing.Linear))
    ))
    r.frame()(): Unit
    r.frame(10)(r.send(on): Unit): Unit
    r.frame(40)(): Unit
    assertEquals(level(r.quads.head), 100)
    r.frame(20)(r.send(off): Unit): Unit
    assertEquals(level(r.quads.head), 80, "100 から 0 へ 100 ms")
    r.frame(20)(r.send(on): Unit): Unit
    assertEquals(level(r.quads.head), 104, "80 から 200 へ 100 ms")
    r.frame(80)(): Unit
    assertEquals(level(r.quads.head), 200)
  }

  test("長さ 0 の指定は「移り変わりなし」と同じ。時間が進まないフレームでも、すぐ目標の値になる") {
    for dt <- Seq(0L, 16L); easing <- Easing.values do
      val r = Rig.of(box(
        box(
          at(0, 0, 50, 50), backgroundColor := gray(0), backgroundColor.hover := gray(200), backgroundColor.transition(0, easing),
          opacity := 1f, opacity.hover := 0.5f, opacity.transition(0, easing)
        )
      ))
      def shown = r.quads.map(q => (level(q), q.opacity))
      r.frame()(): Unit
      r.frame(dt)(r.send(on): Unit): Unit
      assertEquals(shown, Vector((200, 0.5f)))
      r.frame(dt)(r.send(off): Unit): Unit
      assertEquals(shown, Vector((0, 1f)))
  }

  test("止まっていたものが動き出すフレームが長くても、動きの始めを飛ばさない") {
    val r = Rig.of(box(
      box(at(0, 0, 50, 50), backgroundColor := gray(0), backgroundColor.hover := gray(240), backgroundColor.transition(100, Easing.Linear)),
      box(at(100, 0, 50, 50), scrollAxis := ScrollAxis.Vertical, box(at(0, 0, 50, 1000), backgroundColor := gray(9)))
    ))
    r.frame()(): Unit
    r.frame(1000)(r.send(on): Unit): Unit
    assertEquals(level(r.quads.head), 40)
    r.frame(50)(): Unit
    assertEquals(level(r.quads.head), 160, "動いている間は、かかった時間のとおりに進む")
    r.frame(1000)(): Unit
    r.frame()(): Unit
    r.frame(1000)(r.send(Input.Wheel(110f, 10f, 0f, -10f)): Unit): Unit
    val y = -r.quads(1).y
    assert(y > 100f && y < 200f, s"$y / 720")
  }

  test("wasm が値を変えたときも、文字の色も、ボタンの状態を引き継ぐ子も、同じように移り変わる") {
    val n = NumTopic(0, 1)
    val r = Rig(
      DirectModule.of(box(
        box(
          at(0, 0, 100, 40), focusable := true,
          backgroundColor <-- n.int(0).map(gray), backgroundColor.transition(100, Easing.Linear),
          text("決定", at(0, 0, 40, 20), textColor := gray(0), textColor.active := gray(100), textColor.transition(50, Easing.Linear))
        )
      )),
      HostConfig(surfaceWidth = 320, surfaceHeight = 240, fonts = Vector("main"))
    )
    assertEquals(r.ui.setFont("main", "all".getBytes("UTF-8")), Right(()))
    def ink = (r.letters.head._5 >>> 8) & 0xff
    r.frame()(r.ui.topics.put(n, Array(100L)): Unit): Unit
    assertEquals(level(r.quads.head), 100, "現れたばかりの要素は、最初から目標の値")
    r.frame(10)(r.ui.topics.put(n, Array(200L)): Unit): Unit
    assertEquals(level(r.quads.head), 110)
    r.frame(20)(r.send(Input.Down(90f, 30f)): Unit): Unit
    assertEquals((level(r.quads.head), ink), (130, 40), "別々の時間で進む")
    r.frame(30)(): Unit
    assertEquals((level(r.quads.head), ink), (160, 100))
  }

  test("不透明度も移り変わる。薄くなっていく途中でも操作でき、透明で見えなかった値はすぐ目標になる") {
    var clicked = 0
    val r = Rig.of(box(
      box(
        at(0, 0, 100, 40), backgroundColor := gray(1), opacity := 0f, opacity.hover := 1f, opacity.transition(100, Easing.Linear),
        cornerRadius := 0f, cornerRadius.hover := 10f, cornerRadius.transition(100, Easing.Linear),
        box(at(0, 0, 20, 20), backgroundColor := gray(2), onClick --> (_ => clicked += 1))
      )
    ))
    r.frame()(): Unit
    assertEquals(r.quads, Vector.empty)
    r.frame(10)(r.send(on): Unit): Unit
    assertEquals(r.quads.map(q => (q.radius, q.opacity)), Vector((10f, 0.1f), (0f, 0.1f)))
    r.frame(40)(): Unit
    assertEquals(r.quads.map(q => (q.radius, q.opacity)), Vector((10f, 0.5f), (0f, 0.5f)))
    r.play(Input.Down(10f, 10f), Input.Up(10f, 10f)): Unit
    assertEquals(clicked, 1)
    r.frame(50)(): Unit
    r.frame(10)(r.send(off): Unit): Unit
    assertEquals(r.quads.map(q => (q.radius, q.opacity)), Vector((9f, 0.9f), (0f, 0.9f)))
    r.frame(100)(): Unit
    assertEquals(r.quads, Vector.empty)
  }

  test("隠れていた間に変わった値と、入れ替わった要素の値は、すぐ目標になる") {
    val n = NumTopic(0, 3)
    val r = Rig.of(box(
      box(
        at(0, 0, 50, 50), display <-- n.bool(0).map(b => if b then Display.Flex else Display.None),
        backgroundColor <-- n.int(1).map(gray), backgroundColor.transition(100, Easing.Linear)
      ),
      switch(n.int(2)) { k =>
        box(at(100, 0, 50, 50), backgroundColor := gray(10 + k * 100), backgroundColor.transition(100, Easing.Linear))
      }
    ))
    def put(shown: Long, v: Long, k: Long): Vector[Int] =
      r.frame(10)(r.ui.topics.put(n, Array(shown, v, k)): Unit): Unit
      r.quads.map(level)
    assertEquals(put(1, 100, 0), Vector(100, 10))
    assertEquals(put(0, 200, 1), Vector(110))
    assertEquals(put(1, 200, 0), Vector(200, 10))
    assertEquals(put(1, 100, 0), Vector(190, 10), "見えているものは移り変わる")
  }

  test("色は不透明度を掛けた値で混ぜる") {
    // 透明な赤から不透明な青へ: 途中に紫が出ない
    assertEquals(Transitions.mix(0xff000000L, 0x0000ffffL, 0.5f), 0x0000ff80L)
    assertEquals(Transitions.mix(0xff0000ffL, 0x0000ffffL, 0.5f), 0x800080ffL)
    assertEquals(Transitions.mix(0x11223344L, 0x55667788L, 0f), 0x11223344L)
    assertEquals(Transitions.mix(0x11223344L, 0x55667788L, 1f), 0x55667788L)
    assertEquals(Transitions.mix(0x11223300L, 0x55667700L, 0.5f), 0L)
  }

  test("イージングは始まりと終わりが一致し、戻らない") {
    for e <- Easing.all do
      val r = Rig.of(box(
        box(at(0, 0, 50, 50), backgroundColor := gray(0), backgroundColor.hover := gray(250), backgroundColor.transition(200, e))
      ))
      r.frame()(): Unit
      r.frame(10)(r.send(on): Unit): Unit
      val seen = (1 to 19).map { _ =>
        val v = level(r.quads.head)
        r.frame(10)(): Unit
        v
      }
      assertEquals(seen.toVector, seen.sorted.toVector, e.toString)
      assertEquals(level(r.quads.head), 250, e.toString)
      val half = seen(9) // 半分の時間
      e match
        case Easing.Linear    => assertEquals(half, 125)
        case Easing.EaseIn    => assertEquals(half, 31)
        case Easing.EaseOut   => assertEquals(half, 219)
        case Easing.EaseInOut => assertEquals(half, 125)
  }
