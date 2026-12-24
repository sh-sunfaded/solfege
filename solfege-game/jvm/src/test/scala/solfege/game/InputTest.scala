package solfege.game

import scala.collection.mutable

import munit.FunSuite

import solfege.host.*
import solfege.ir.*
import solfege.ui.*

class InputTest extends FunSuite:
  import Input.*
  private val Red   = Color.rgb(0xff0000)
  private val Blue  = Color.rgb(0x0000ff)
  private val Green = Color.rgb(0x00ff00)
  private def at(x: Int, y: Int, w: Int, h: Int): Mod[NodeKind] =
    style(left := x.px, top := y.px, width := w.px, height := h.px)

  private val log = mutable.ArrayBuffer.empty[String]
  override def beforeEach(context: BeforeEach): Unit = log.clear()
  /** 溜まった記録を取り出す。 */
  private def said: List[String] =
    val r = log.toList
    log.clear()
    r
  private def say[E](s: String): Observer[E] = _ => log += s
  private def tell[E](f: E => String): Observer[E] = e => log += f(e)
  private def button(name: String, mods: Mod[Props.BoxKind]*): Element =
    box(focusable := true, backgroundColor := Red, onClick --> say(name), style(mods*))

  // ---- ポインタ ----
  test("同じ要素の上で押して離すとクリックになる。UI の外の操作はゲームへ渡る") {
    val r = Rig.of(box(button("a", at(10, 10, 50, 20)), button("b", at(70, 10, 50, 20))))
    r.frame()(): Unit
    assertEquals(r.play(Move(20f, 15f), Down(20f, 15f), Up(20f, 15f)), List(true, true, true))
    assertEquals(said, List("a"))
    // 別の要素の上で離したら、どちらのクリックでもない。押したのは UI なので、離したのも UI が使う
    assertEquals(r.play(Down(20f, 15f), Up(80f, 15f), Down(20f, 15f), Up(200f, 100f)), List(true, true, true, true))
    assertEquals(said, Nil)
    // 右ボタンはクリックにならない
    assertEquals(r.play(Down(20f, 15f, PointerInfo.ButtonRight), Up(20f, 15f, PointerInfo.ButtonRight)), List(true, true))
    assertEquals(said, Nil)
    // 何もない所
    assertEquals(r.play(Move(200f, 100f), Down(200f, 100f), Up(200f, 100f), Wheel(200f, 100f, 0f, 1f)), List(false, false, false, false))
    // 押したところを見ていないボタンは、離されても使わない
    assertEquals(r.play(Up(20f, 15f)), List(false))
    assertEquals(said, Nil)
  }

  test("ゲームが始めたドラッグは、UI の上を通ってもゲームのもの") {
    val r = Rig.of(box(button("a", at(10, 10, 50, 20), backgroundColor.hover := Blue)))
    r.frame()(): Unit
    assertEquals(r.play(Down(200f, 100f), Move(20f, 15f), Wheel(20f, 15f, 0f, 1f), Down(20f, 15f, PointerInfo.ButtonRight)), List(false, false, false, false))
    assertEquals(r.quads.map(_.fill), Vector(Red.value), "ドラッグ中は反応しない")
    assertEquals(r.play(Up(20f, 15f, PointerInfo.ButtonRight)), List(false))
    assertEquals(r.quads.map(_.fill), Vector(Red.value))
    assertEquals(r.play(Up(20f, 15f)), List(false))
    assertEquals(r.quads.map(_.fill), Vector(Blue.value), "離したら、下にある要素が反応する")
    assertEquals(said, Nil)
  }

  test("見えない入れ物と文字は素通しする。passive なハンドラは、届いてもゲームから奪わない") {
    val r = Rig.of(box(
      box(at(0, 0, 100, 100), onPointerMove.passive --> say("move")),
      box(at(100, 0, 100, 100)),
      text("説明", at(100, 0, 40, 20)),
      box(at(200, 0, 100, 100), backgroundColor := Red),
      box(at(0, 100, 100, 100), onPointerDown --> say("down"))
    ))
    r.frame()(): Unit
    assertEquals(r.play(Move(50f, 50f), Down(50f, 50f), Up(50f, 50f)), List(false, false, false))
    assertEquals(said, List("move"))
    assertEquals(r.play(Down(110f, 10f), Up(110f, 10f)), List(false, false))
    // 見た目のある板は、ハンドラがなくても後ろのゲームに渡さない
    assertEquals(r.play(Move(250f, 50f), Down(250f, 50f), Up(250f, 50f), Wheel(250f, 50f, 0f, 1f)), List(true, true, true, true))
    // 見えなくても、使うと言ったら渡さない
    assertEquals(r.play(Move(50f, 150f), Down(50f, 150f), Up(50f, 150f)), List(false, true, true))
    assertEquals(said, List("down"))
  }

  test("pointerEvents=none は子孫ごと素通しし、auto と書いた子孫だけ戻る") {
    val r = Rig.of(box(
      button("under", at(0, 0, 300, 100)),
      box(
        at(0, 0, 300, 100), backgroundColor := Blue, pointerEvents := PointerEvents.None,
        button("none", at(0, 0, 100, 100)),
        button("auto", at(100, 0, 100, 100), pointerEvents := PointerEvents.Auto)
      )
    ))
    r.frame()(): Unit
    r.play(List(50f, 150f, 250f).flatMap(x => List(Down(x, 50f), Up(x, 50f)))*): Unit
    assertEquals(said, List("under", "auto", "under"))
  }

  test("手前の層・後の子から当たる。切り取られた部分と見えない要素には当たらない") {
    val r = Rig.of(box(
      layer(Layer.Tooltip)(button("tip", at(0, 0, 20, 20))),
      layer(Layer.Popup)(button("menu", at(0, 0, 40, 20))),
      button("back", at(0, 0, 80, 20)),
      button("front", at(0, 0, 60, 20)),
      box(at(0, 100, 50, 50), overflow := Overflow.Hidden, borderWidth := 5f, button("cut", at(0, 0, 100, 100))),
      button("gone", at(200, 0, 20, 20), display := Display.None),
      button("clear", at(240, 0, 20, 20), opacity := 0f),
      button("ghost", at(280, 0, 20, 20), opacity := 0f, opacity.hover := 1f)
    ))
    r.frame()(): Unit
    val clicks = List((10, 10), (30, 10), (50, 10), (70, 10), (40, 140), (47, 140), (60, 140), (210, 10), (250, 10), (290, 10))
    r.play(clicks.flatMap((x, y) => List(Down(x.toFloat, y.toFloat), Up(x.toFloat, y.toFloat)))*): Unit
    assertEquals(said, List("tip", "menu", "front", "back", "cut", "ghost"))
  }

  test("ボタンの中の文字を押しても、ボタンのクリックになり、文字の見た目も変わる") {
    val r = Rig(DirectModule.of(box(
      button("ok", at(10, 10, 100, 30), text("決定", at(5, 5, 40, 20), textColor := Red, textColor.hover := Blue, textColor.active := Green))
    )), HostConfig(surfaceWidth = 320, surfaceHeight = 240, fonts = Vector("main")))
    assertEquals(r.ui.setFont("main", "all".getBytes("UTF-8")), Right(()))
    r.frame()(): Unit
    def color = r.letters.map(_._5).distinct
    assertEquals(color, Vector(Red.value))
    r.play(Move(100f, 30f)): Unit
    assertEquals(color, Vector(Blue.value), "文字の外でも、ボタンの上なら")
    r.play(Down(20f, 20f)): Unit
    assertEquals(color, Vector(Green.value))
    r.play(Up(100f, 30f)): Unit
    assertEquals(color, Vector(Blue.value))
    assertEquals(said, List("ok"))
    r.play(Move(200f, 200f)): Unit
    assertEquals(color, Vector(Red.value))
  }

  test("載る・外れるは、出入りした要素だけに、内側と外側から順に届く") {
    def spot(name: String, mods: Mod[Props.BoxKind]*): Element =
      box(onPointerEnter --> say(s"+$name"), onPointerLeave --> say(s"-$name"), style(mods*))
    val r = Rig.of(box(
      spot("a", at(0, 0, 100, 100), spot("b", at(10, 10, 40, 40), spot("c", at(10, 10, 10, 10)))),
      spot("d", at(100, 0, 100, 100))
    ))
    r.frame()(): Unit
    r.play(Move(25f, 25f)): Unit
    assertEquals(said, List("+a", "+b", "+c"))
    r.play(Move(45f, 45f), Move(46f, 46f)): Unit
    assertEquals(said, List("-c"))
    r.play(Move(150f, 50f)): Unit
    assertEquals(said, List("-b", "-a", "+d"))
    r.play(Leave): Unit
    assertEquals(said, List("-d"))
  }

  test("押したまま窓の外へ出ると、押した見た目は戻る。押したまま戻れば、離したときクリックになる") {
    val r = Rig.of(box(button("ok", at(0, 0, 50, 50), backgroundColor.hover := Blue, backgroundColor.active := Green)))
    def color = r.quads.map(_.fill)
    r.frame()(): Unit
    r.play(Down(10f, 10f)): Unit
    assertEquals(color, Vector(Green.value))
    r.play(Leave): Unit
    assertEquals(color, Vector(Red.value))
    r.play(Move(12f, 10f)): Unit
    assertEquals(color, Vector(Green.value))
    r.play(Leave): Unit
    assertEquals(r.play(Up(-20f, 10f)), List(true), "押したのを UI が受け取っていれば、外で離したのも UI のもの")
    assertEquals(said, Nil)
    r.play(Down(10f, 10f), Leave, Up(11f, 10f)): Unit
    assertEquals(said, List("ok"))
  }

  test("ハンドラのない要素の hover では wasm を呼ばず、見た目だけ変わる") {
    val r = Rig.of(box(box(at(0, 0, 50, 50), backgroundColor := Red, backgroundColor.hover := Blue)))
    r.frame()(): Unit
    val e = r.frame()(assert(r.send(Move(10f, 10f))))
    assertEquals(e.map(_.uiRan), Right(false))
    assertEquals(r.quads.map(_.fill), Vector(Blue.value))
    r.frame()(r.send(Move(11f, 10f)): Unit): Unit
    assert(!r.ui.repainted, "同じ要素の中で動いても描き直さない")
    r.play(Leave): Unit
    assertEquals(r.quads.map(_.fill), Vector(Red.value))
  }

  test("disabled の部分木は押せないが、後ろのゲームにも渡さない。ホイールは外側の入れ物に届く") {
    val r = Rig.of(box(
      box(
        at(0, 0, 100, 100), scrollAxis := ScrollAxis.Vertical, onWheel.passive --> say("wheel"), onPointerDown --> say("outer"),
        box(at(0, 0, 100, 50), solfege.ui.disabled := true, button("no", at(0, 0, 50, 50), backgroundColor.hover := Blue)),
        box(at(0, 0, 10, 300))
      )
    ))
    r.frame()(): Unit
    assertEquals(r.play(Move(20f, 20f), Down(20f, 20f), Up(20f, 20f)), List(true, true, true))
    assertEquals(said, Nil)
    assertEquals(r.quads.map(_.fill), Vector(Red.value), "載っても反応しない")
    assertEquals(r.play(Wheel(20f, 20f, 0f, -1f, WheelUnit.Line)), List(true))
    assertEquals(said, List("wheel"))
    r.frame(1000)(): Unit
    assertEquals(r.quads.map(_.y), Vector(-24f))
  }

  test("捕捉した要素には、外へ出ても届き続ける。離すと解ける") {
    val knob = NodeRef()
    val r = Rig.of(box(
      box(
        at(0, 0, 50, 20), ref := knob, backgroundColor := Red, backgroundColor.active := Green,
        onPointerDown --> { _ => log += "down"; knob.capturePointer() },
        onPointerMove --> tell(e => s"move ${e.pos.x.toInt}"),
        onPointerUp --> say("up"), onClick --> say("click")
      ),
      button("other", at(100, 0, 50, 20), backgroundColor.hover := Blue)
    ))
    r.frame()(): Unit
    r.play(Down(10f, 10f)): Unit
    assertEquals(said, List("down"))
    assertEquals(r.play(Move(110f, 10f), Move(300f, 200f)), List(true, true))
    assertEquals(said, List("move 110", "move 300"))
    assertEquals(r.quads.map(_.fill), Vector(Green.value, Red.value), "ほかの要素は反応しない")
    // 外で離したらクリックではない
    r.play(Up(110f, 10f)): Unit
    assertEquals(said, List("up"))
    assertEquals(r.quads.map(_.fill), Vector(Red.value, Blue.value), "離したら、下にある要素が反応する")
    r.play(Down(10f, 10f)): Unit
    r.play(Move(110f, 10f), Up(12f, 10f)): Unit
    assertEquals(said, List("down", "move 110", "up", "click"))
  }

  test("押している要素が disabled になったら取り消しが届き、クリックにならない。消えた場合も同じ") {
    val state = NumTopic(0, 2)
    val r = Rig.of(box(
      box(
        at(0, 0, 100, 100), onPointerCancel --> say("cancel"), onPointerUp --> say("up"),
        when(state.bool(0))(button("x", at(0, 0, 50, 50), solfege.ui.disabled <-- state.bool(1), backgroundColor.active := Blue))
      )
    ))
    def set(shown: Long, off: Long): Unit = r.frame()(r.ui.topics.put(state, Array(shown, off)): Unit): Unit
    set(1, 0)
    r.play(Down(10f, 10f)): Unit
    assertEquals(r.quads.map(_.fill), Vector(Blue.value))
    set(1, 1)
    assertEquals(r.quads.map(_.fill), Vector(Red.value))
    r.frame()(): Unit
    assertEquals(said, List("cancel"), "祖先のハンドラにも届く")
    assertEquals(r.play(Up(10f, 10f)), List(true), "押したのは UI")
    assertEquals(said, List("up"), "disabled の外側の要素の上で離したことになる")
    set(1, 0)
    r.play(Down(10f, 10f)): Unit
    set(0, 0)
    r.frame()(): Unit
    assertEquals(r.play(Up(10f, 10f)), List(true))
    assertEquals(said, List("up"))
  }

  test("続けて押した回数を数える") {
    val r = Rig.of(box(
      box(at(0, 0, 100, 100), onPointerDown --> tell(e => s"${e.info.clickCount}")),
      box(at(100, 0, 100, 100), onPointerDown --> tell(e => s"b${e.info.clickCount}"))
    ))
    r.frame()(): Unit
    def press(x: Float, button: Int = PointerInfo.ButtonLeft): Unit = r.play(Down(x, 10f, button), Up(x, 10f, button)): Unit
    press(10f)
    press(12f)
    press(11f)
    assertEquals(said, List("1", "2", "3"))
    press(20f)
    assertEquals(said, List("1"), "離れた場所")
    press(20f, PointerInfo.ButtonRight)
    assertEquals(said, List("1"), "別のボタン")
    press(20f)
    r.frame(500)(): Unit
    press(20f)
    assertEquals(said, List("1", "1"), "間が空いた")
    press(98f)
    press(101f)
    assertEquals(said, List("1", "b1"), "別の要素")
  }

  test("ほかのボタンを押したままでも、クリックは左だけで決まる") {
    val r = Rig.of(box(button("a", at(0, 0, 50, 50), onPointerDown.passive --> tell(e => s"${e.info.button}/${e.info.buttons}"))))
    r.frame()(): Unit
    val R = PointerInfo.ButtonRight
    assertEquals(r.play(Down(10f, 10f, R), Down(10f, 10f), Move(200f, 200f), Move(10f, 10f), Up(10f, 10f, R), Up(10f, 10f)), List.fill(6)(true))
    assertEquals(said, List("1/2", "0/3", "a"))
  }

  // ---- ホイール ----
  private val rows = 10
  private def list(mods: Mod[Props.BoxKind]*): Element =
    box(at(0, 0, 100, 100), scrollAxis := ScrollAxis.Vertical, style(mods*), style((0 until rows).map(i => button(s"$i", at(0, i * 40, 100, 40)))*))

  test("ホイールで滑らかにスクロールし、端で止まる。当たる位置も動く") {
    val r = Rig.of(box(list(onScroll --> tell(e => s"${e.offset.y.toInt}/${e.max.y.toInt}"))))
    r.frame()(): Unit
    assertEquals(r.quads.map(_.y), Vector(0f, 40f, 80f))
    val e = r.frame()(assert(r.send(Wheel(50f, 50f, 0f, -1f))))
    assertEquals(e.map(f => (f.uiRan, f.needsNextFrame)), Right((false, true)))
    val first = r.quads.head.y
    assert(first < 0f && first > -72f, first.toString)
    val e2 = r.frame()()
    assertEquals(e2.map(_.uiRan), Right(true), "位置を購読しているので知らせる")
    assert(r.quads.head.y < first)
    r.frame(1000)(): Unit
    assertEquals(r.quads.head.y, 40f - 72f)
    // 最後の知らせは確定した位置で、その後は止まる
    r.frame()(): Unit
    assertEquals(said.last, "72/300")
    assertEquals(r.frame()().map(f => (f.uiRan, f.needsNextFrame)), Right((false, false)))
    assert(!r.ui.repainted)
    r.play(Down(50f, 10f), Up(50f, 10f)): Unit
    assertEquals(said, List("2"), "72 px 送ったので、上から 10 px の所は 3 行目")
    // 端で止まる
    r.play(Wheel(50f, 50f, 0f, -100f, WheelUnit.Pixel), Wheel(50f, 50f, 0f, -1000f, WheelUnit.Pixel)): Unit
    assertEquals(r.quads.last.y, 60f)
    // これ以上動かなくても、一覧の上なのでゲームには渡さない
    assertEquals(r.play(Wheel(50f, 50f, 0f, -1f)), List(true))
    assertEquals(r.quads.last.y, 60f)
  }

  test("内側が端まで来たら外側が動く。横は Shift か横のホイールで動く") {
    val r = Rig.of(box(
      box(
        at(0, 0, 100, 100), scrollAxis := ScrollAxis.Both,
        box(at(0, 0, 100, 60), scrollAxis := ScrollAxis.Vertical, box(at(0, 0, 100, 80), backgroundColor := Red)),
        box(at(0, 0, 300, 300), pointerEvents := PointerEvents.None, backgroundColor := Blue, opacity := 0.5f)
      )
    ))
    r.frame()(): Unit
    def inner = (r.quads(0).x, r.quads(0).y)
    def outer = (r.quads(1).x, r.quads(1).y)
    val px = WheelUnit.Pixel
    r.play(Wheel(50f, 30f, 0f, -15f, px)): Unit
    assertEquals((inner, outer), ((0f, -15f), (0f, 0f)))
    r.play(Wheel(50f, 30f, 0f, -15f, px)): Unit
    assertEquals((inner, outer), ((0f, -20f), (0f, 0f)), "余りは次へ回さない")
    r.play(Wheel(50f, 30f, 0f, -15f, px)): Unit
    assertEquals((inner, outer), ((0f, -35f), (0f, -15f)))
    r.play(Wheel(50f, 30f, 0f, -15f, px, Mods.Shift)): Unit
    assertEquals((inner, outer), ((-15f, -35f), (-15f, -15f)))
    r.play(Wheel(50f, 30f, 10f, 0f, px)): Unit
    assertEquals((inner, outer), ((-5f, -35f), (-5f, -15f)))
  }

  test("onWheel が使ったらスクロールしない") {
    val r = Rig.of(box(list(onWheel --> tell(e => s"${e.delta.x} ${e.delta.y}"))))
    r.frame()(): Unit
    assertEquals(r.play(Wheel(50f, 50f, 0f, -1f), Wheel(50f, 50f, 2f, 1f, WheelUnit.Pixel)), List(true, true))
    assertEquals(said, List("0.0 72.0", "-2.0 -1.0"))
    r.frame(500)(): Unit
    assertEquals(r.quads.head.y, 0f)
  }

  test("UI からのスクロールの指示。中身が縮んだら位置も戻る") {
    val n = NumTopic(0, 2)
    val area = NodeRef()
    val r = Rig.of(box(
      box(
        at(0, 0, 100, 100), scrollAxis := ScrollAxis.Vertical, ref := area,
        box(style(left := 0.px, top := 0.px, width := 100.px), height <-- n.int(0).map(_.px), backgroundColor := Red)
      ),
      box(at(200, 0, 50, 50), onClick --> (_ => area.scrollTo(0f, 150f, animated = true)))
    ))
    r.frame()(r.ui.topics.put(n, Array(400L, 0L)): Unit): Unit
    r.play(Down(210f, 10f), Up(210f, 10f)): Unit
    assert(r.quads.head.y < 0f && r.quads.head.y > -150f, r.quads.head.toString)
    r.frame(1000)(): Unit
    assertEquals(r.quads.head.y, -150f)
    r.frame()(r.ui.topics.put(n, Array(180L, 0L)): Unit): Unit
    assertEquals(r.quads.head.y, -80f)
    r.frame()(r.ui.topics.put(n, Array(50L, 0L)): Unit): Unit
    assertEquals(r.quads.head.y, 0f)
  }

  test("レイアウトの知らせは、変わったときだけ、画面上の位置で届く") {
    val n = NumTopic(0, 1)
    val r = Rig.of(box(
      box(
        at(10, 20, 100, 100), scrollAxis := ScrollAxis.Vertical, borderWidth := 1f,
        onLayoutContent --> tell(e => s"中身 ${e.content.y.toInt} / ${e.viewport.y.toInt}"),
        box(
          style(left := 5.px, top := 5.px, width := 50.px), height <-- n.int(0).map(_.px),
          onLayout --> tell(e => s"${e.pos.x.toInt},${e.pos.y.toInt} ${e.size.x.toInt}x${e.size.y.toInt}")
        )
      )
    ))
    r.frame()(r.ui.topics.put(n, Array(30L)): Unit): Unit
    assert(r.frame()().exists(_.uiRan))
    assertEquals(said, List("中身 35 / 98", "16,26 50x30"))
    assertEquals(r.frame()().map(_.uiRan), Right(false))
    r.frame()(r.ui.topics.put(n, Array(200L)): Unit): Unit
    r.frame()(): Unit
    assertEquals(said, List("中身 205 / 98", "16,26 50x200"))
    r.play(Wheel(50f, 50f, 0f, -10f, WheelUnit.Pixel)): Unit
    r.frame()(): Unit
    assertEquals(said, List("16,16 50x200"))
  }

  // ---- キーボードとフォーカス ----
  private def tab: Input = KeyDown(KeyCode.Tab)
  private def back: Input = KeyDown(KeyCode.Tab, mods = Mods.Shift)
  private def hit(k: KeyCode): Input = KeyDown(k)

  test("Tab で木の順に移り、Enter と Space で押せる") {
    val r = Rig.of(box(
      button("a", at(0, 0, 40, 20)),
      button("無効", at(50, 0, 40, 20), solfege.ui.disabled := true),
      button("消えている", at(50, 0, 40, 20), display := Display.None),
      box(at(100, 0, 40, 20), solfege.ui.disabled := true, button("無効の中", at(0, 0, 40, 20))),
      button("b", at(150, 0, 40, 20), onFocus --> tell(e => s"+${e.reason}"), onBlur --> tell(e => s"-${e.reason}")),
      button("画面の外", at(400, 0, 40, 20)),
      box(onClick --> say("フォーカスできない"), at(200, 0, 10, 10))
    ))
    r.frame()(): Unit
    // フォーカスを示していない間、ほかのキーはゲームのもの
    assertEquals(r.play(hit(KeyCode.Enter), hit(KeyCode.Right), hit(KeyCode.Escape)), List(false, false, false))
    assertEquals(r.play(tab, hit(KeyCode.Enter), tab, hit(KeyCode.Space)), List(true, true, true, true))
    assertEquals(said, List("a", "+Tab", "b"))
    assertEquals(r.play(tab, hit(KeyCode.KpEnter), back, hit(KeyCode.Enter), back, hit(KeyCode.Enter)), List.fill(6)(true))
    assertEquals(said, List("-Tab", "a", "+Tab", "b", "-Tab", "a"))
    // 押し続けても 1 回だけ。Ctrl などと一緒なら決まった働きはしない
    assertEquals(r.play(KeyDown(KeyCode.Enter, repeat = true), KeyDown(KeyCode.Tab, mods = Mods.Ctrl)), List(true, false))
    assertEquals(said, Nil)
    // Esc で消すと、キーボードはゲームに戻る
    assertEquals(r.play(hit(KeyCode.Escape), hit(KeyCode.Enter)), List(true, false))
  }

  test("フォーカスの枠は、キーボードで移ったときだけ付く") {
    val r = Rig.of(box(
      button("a", at(10, 10, 40, 20), cornerRadius := 4f),
      button("自前", at(60, 10, 40, 20), backgroundColor.focused := Blue)
    ))
    r.frame()(): Unit
    r.play(Down(20f, 15f), Up(20f, 15f)): Unit
    assertEquals(r.quads.length, 2, "押しただけなら付かない")
    r.play(back): Unit
    assertEquals(r.quads.map(_.fill), Vector(Red.value, Blue.value), "見た目を自分で決めている要素には付けない")
    r.play(tab): Unit
    assertEquals(r.quads.map(_.fill), Vector(Red.value, Red.value, 0, 0))
    assertEquals(r.quads.drop(2), Vector(
      Quad(7f, 7f, 46f, 26f, 0, 0x000000b3, 7f, 1f, 1f),
      Quad(8f, 8f, 44f, 24f, 0, 0xffffffff, 6f, 2f, 1f)
    ))
    // マウスで別の所を押すと消える
    r.play(Down(300f, 200f), Up(300f, 200f)): Unit
    assertEquals(r.quads.length, 2)
  }

  test("方向キーは、その向きでいちばん近い要素へ移る") {
    //  a  b
    //     c     d (少し下)
    val r = Rig.of(box(
      button("a", at(0, 0, 20, 20)), button("b", at(100, 0, 20, 20)),
      button("c", at(100, 100, 20, 20)), button("d", at(200, 130, 20, 20))
    ))
    r.frame()(): Unit
    def go(keys: KeyCode*): List[String] =
      r.play(keys.flatMap(k => List(hit(k), hit(KeyCode.Enter)))*): Unit
      said
    r.play(tab): Unit
    import KeyCode.{Down as South, Left as West, Right as East, Up as North}
    assertEquals(go(East, South, East, West, North, West), List("b", "c", "d", "c", "b", "a"))
    assertEquals(go(West, North), List("a", "a"), "先がなければ動かない。それでもゲームには渡さない")
    assertEquals(r.play(hit(West)), List(true))
  }

  test("フォーカスした要素が見えるところまでスクロールする") {
    val r = Rig.of(box(list()))
    r.frame()(): Unit
    r.play(tab, tab, tab): Unit
    r.frame(1000)(): Unit
    // 3 行目 (80〜120) の下に 8 px 空ける
    assertEquals(r.quads.head.y, -28f)
    // 枠は一覧の幅いっぱいでも切れない
    val ring = r.ui.scene.batches.grouped(solfege.gfx.Scene.BatchWords).take(r.ui.scene.batchCount).toVector.last
    assertEquals(ring.slice(4, 8).toVector, Vector(0, 0, 103, 103))
    r.play(back, back): Unit
    r.frame(1000)(): Unit
    assertEquals(r.quads.head.y, 0f)
    // 端まで来たら 8 px の余白は取れない
    r.play(back): Unit
    r.frame(1000)(): Unit
    r.play(hit(KeyCode.Enter)): Unit
    assertEquals(said, List("9"))
  }

  test("UI からフォーカスを移せる。要素が消えたら外れる") {
    val state = NumTopic(0, 1)
    val target = NodeRef()
    val r = Rig.of(box(
      button("go", at(0, 0, 20, 20), onClick --> (_ => target.focus())),
      box(at(50, 0, 100, 100), switch(state.int(0)) { k =>
        if k == 1 then box()
        else button("t", at(0, 0, 20, 20), ref := target, onFocus --> tell(e => s"+${e.reason}"), onBlur --> tell(e => s"-${e.reason}"))
      })
    ))
    r.frame()(r.ui.topics.put(state, Array(0L)): Unit): Unit
    r.play(Down(10f, 10f), Up(10f, 10f)): Unit
    assertEquals(r.play(hit(KeyCode.Enter)), List(true))
    assertEquals(said, List("go", "+Program", "t"))
    r.frame()(r.ui.topics.put(state, Array(1L)): Unit): Unit
    assertEquals(r.play(hit(KeyCode.Enter)), List(false), "キーボードはゲームに戻る")
    assertEquals(said, Nil)
  }

  test("キーはフォーカスのある要素から祖先へ届く。離したときは、押したときに使った側のもの") {
    val r = Rig.of(box(
      box(
        at(0, 0, 100, 100),
        onKeyDown.passive --> tell(e => s"外 ${e.key.code}"),
        onKeyUp --> tell(e => s"離した ${e.key.code}"),
        box(
          at(0, 0, 50, 50), focusable := true,
          onKeyDown.stopPropagation --> (e => log += s"内 ${e.key.code} ${e.repeat}")
        )
      )
    ))
    r.frame()(): Unit
    val a = KeyCode.char('a')
    assertEquals(r.play(KeyDown(a), KeyUp(a)), List(false, false))
    assertEquals(said, Nil)
    r.play(Down(10f, 10f), Up(10f, 10f)): Unit
    assertEquals(r.play(KeyDown(a), KeyDown(a, repeat = true), KeyUp(a)), List(true, true, true))
    assertEquals(said, List("内 65 false", "内 65 true", "離した 65"))
    // ゲームで押し始めたキーは、途中でフォーカスが移っても UI のものにならない
    r.play(Down(300f, 200f), Up(300f, 200f)): Unit
    assertEquals(r.play(KeyDown(a), Down(10f, 10f), Up(10f, 10f), KeyDown(a, repeat = true), KeyUp(a)), List(false, true, true, false, false))
  }

  // ---- モーダル ----
  private def dialog(show: Signal[Boolean]): Child = when(show)(box(
    modal := true, at(100, 100, 100, 100), backgroundColor := Blue, onCancel --> say("閉じる"),
    button("はい", at(0, 0, 50, 20)), button("いいえ", at(50, 0, 50, 20))
  ))

  test("モーダルが開いている間は、下の層もゲームも操作できない") {
    val open = NumTopic(0, 1)
    val r = Rig.of(box(button("下", at(0, 0, 50, 50)), layer(Layer.Popup)(button("前からある", at(0, 60, 50, 20)), dialog(open.bool(0)))))
    def show(b: Boolean): Unit = r.frame()(r.ui.topics.put(open, Array(if b then 1L else 0L)): Unit): Unit
    show(true)
    assertEquals(r.play(Move(10f, 10f), Down(10f, 10f), Up(10f, 10f), Wheel(300f, 200f, 0f, 1f)), List.fill(4)(true))
    r.play(Down(10f, 65f), Up(10f, 65f)): Unit
    assertEquals(said, Nil)
    r.play(Down(110f, 105f), Up(110f, 105f)): Unit
    assertEquals(said, List("はい"))
    // キーもすべて UI が取る。Tab は中だけを回る
    assertEquals(r.play(KeyDown(KeyCode.char('w')), KeyUp(KeyCode.char('w'))), List(true, true))
    r.play(tab, hit(KeyCode.Enter), tab, hit(KeyCode.Enter), back, hit(KeyCode.Enter)): Unit
    assertEquals(said, List("いいえ", "はい", "いいえ"))
    r.play(hit(KeyCode.Escape)): Unit
    assertEquals(said, List("閉じる"))
    show(false)
    r.play(Down(10f, 10f), Up(10f, 10f)): Unit
    assertEquals(said, List("下"))
  }

  test("モーダルの上に出ている要素も押せるが、フォーカスはモーダルの中に残る") {
    val r = Rig.of(box(
      layer(Layer.Popup)(box(modal := true, at(0, 50, 100, 50), backgroundColor := Blue, button("中", at(0, 0, 50, 20)))),
      layer(Layer.Tooltip)(button("上", at(0, 0, 50, 20)))
    ))
    r.frame()(): Unit
    r.play(tab, Down(10f, 10f), Up(10f, 10f), hit(KeyCode.Enter), tab, hit(KeyCode.Enter)): Unit
    assertEquals(said, List("上", "中", "中"))
  }

  test("モーダルを開いている間は、中と手前のものだけを、押している間に画面が変わっても続けて押せる") {
    val state = NumTopic(0, 2)
    val r = Rig.of(box(
      button("後ろ", at(0, 0, 50, 20)),
      box(at(0, 200, 10, 10), backgroundColor <-- state.bool(1).map(b => if b then Blue else Red)),
      layer(Layer.Popup)(
        button("奥", at(60, 0, 50, 20)),
        when(state.bool(0))(box(key := NodeKey.of("窓"), modal := true, at(0, 50, 200, 50), backgroundColor := Blue, button("中", at(0, 0, 50, 20)))),
        button("手前", at(120, 0, 50, 20))
      ),
      layer(Layer.Tooltip)(button("上", at(180, 0, 50, 20)))
    ))
    /** (x, y) を押し、押したまま画面を変えてから離す。 */
    def press(x: Float, y: Float, opened: Boolean): List[String] =
      r.frame()(r.ui.topics.put(state, Array(0L, 0L)): Unit): Unit
      r.play(Down(x, y)): Unit
      r.frame()(r.ui.topics.put(state, Array(if opened then 1L else 0L, 1L)): Unit): Unit
      r.play(Up(x, y)): Unit
      said
    assertEquals(List(10f, 70f, 130f, 190f).map(press(_, 10f, opened = false)), List(List("後ろ"), List("奥"), List("手前"), List("上")))
    assertEquals(List(10f, 70f, 130f, 190f).map(press(_, 10f, opened = true)), List(Nil, Nil, List("手前"), List("上")))
    // 開いてから押し、押している間に画面が変わる
    r.frame()(r.ui.topics.put(state, Array(1L, 0L)): Unit): Unit
    r.play(Down(10f, 60f)): Unit
    r.frame()(r.ui.topics.put(state, Array(1L, 1L)): Unit): Unit
    r.play(Up(10f, 60f)): Unit
    assertEquals(said, List("中"))
  }

  test("キーボードで開いたら中の最初の要素へ、閉じたら元の要素へフォーカスが移る") {
    val open = NumTopic(0, 1)
    val r = Rig.of(box(button("下1", at(0, 0, 50, 20)), button("下2", at(0, 30, 50, 20)), layer(Layer.Popup)(dialog(open.bool(0)))))
    def show(b: Boolean): Unit = r.frame()(r.ui.topics.put(open, Array(if b then 1L else 0L)): Unit): Unit
    show(false)
    r.play(tab, tab): Unit
    show(true)
    r.play(hit(KeyCode.Enter)): Unit
    show(false)
    r.play(hit(KeyCode.Enter)): Unit
    assertEquals(said, List("はい", "下2"))
    // マウスで開いたら、キーを押すまで枠を出さない
    r.play(Down(10f, 10f), Up(10f, 10f)): Unit
    show(true)
    assertEquals(r.quads.length, 5)
    r.play(hit(KeyCode.Enter)): Unit
    assertEquals(said, List("下1"), "まだどれも選んでいない")
    r.play(hit(KeyCode.Down), hit(KeyCode.Enter)): Unit
    assertEquals(said, List("はい"))
    assertEquals(r.quads.length, 7)
    show(false)
    // 閉じても、キーボードを使っていたので元の場所を示す
    r.play(hit(KeyCode.Enter)): Unit
    assertEquals(said, List("下1"))
  }

  test("重なったモーダルは手前から効き、閉じる順によらず元の場所へ戻る") {
    val open = NumTopic(0, 2)
    def level(name: String, i: Int): Child = when(open.bool(i))(box(
      modal := true, at(i * 100, 50, 80, 80), backgroundColor := Blue, onCancel --> say(s"$name を閉じる"), button(name, at(0, 0, 50, 20))
    ))
    val r = Rig.of(box(button("下", at(0, 0, 50, 20)), layer(Layer.Popup)(level("1", 0), level("2", 1))))
    def show(a: Boolean, b: Boolean): List[String] =
      r.frame()(r.ui.topics.put(open, Array(if a then 1L else 0L, if b then 1L else 0L)): Unit): Unit
      r.play(hit(KeyCode.Enter)): Unit
      said
    show(false, false): Unit
    r.play(tab): Unit
    assertEquals(show(true, false), List("1"))
    assertEquals(show(true, true), List("2"))
    r.play(hit(KeyCode.Escape)): Unit
    assertEquals(said, List("2 を閉じる"))
    assertEquals(show(true, false), List("1"))
    assertEquals(show(true, true), List("2"))
    assertEquals(show(false, true), List("2"), "奥が先に閉じても手前は続く")
    assertEquals(show(false, false), List("下"))
    assertEquals(show(true, true), List("2"))
    assertEquals(show(false, false), List("下"))
  }

  // ---- フレームの外の入力 ----
  test("フレームの外の入力は次の beginFrame で処理し、結果を順に返す") {
    val r = Rig.of(box(button("a", at(0, 0, 50, 50))))
    r.frame()(): Unit
    val es = List(Down(10f, 10f), Up(10f, 10f), KeyDown(KeyCode.char('w')))
    es.foreach(e => assertEquals(r.ui.injectEvent(e), Right(true)))
    assertEquals(r.ui.takeConsumed(), Vector.empty)
    assertEquals(said, Nil)
    r.frame() {
      assertEquals(r.ui.takeConsumed(), Vector(Handled(es(0), true), Handled(es(1), true), Handled(es(2), false)))
      // フレームの中ならその場で処理する
      assertEquals(r.ui.injectEvent(Move(200f, 200f)), Right(true))
      assertEquals(r.ui.takeConsumed(), Vector(Handled(Move(200f, 200f), false)))
    }: Unit
    assertEquals(said, List("a"))
    assertEquals(r.ui.handleInput(Leave), Left(SolfegeError.InvalidState("InFrame", "Idle")))
    assertEquals(r.ui.shutdown(), Right(()))
    assertEquals(r.ui.handleInput(Leave), Left(SolfegeError.Shutdown))
    assertEquals(r.ui.injectEvent(Leave), Left(SolfegeError.Shutdown))
  }

  test("続けて届いた移動は、最後のものだけを UI に渡し、結果はすべてに返す") {
    val r = Rig.of(box(
      box(at(0, 0, 100, 100), onPointerMove --> tell(e => s"${e.pos.x.toInt}"), onPointerDown --> tell(e => s"down ${e.pos.x.toInt}")),
      box(at(100, 0, 100, 100), onPointerEnter --> say("in"))
    ))
    r.frame()(): Unit
    val es = Vector(
      Move(150f, 5f), Move(10f, 5f), Move(20f, 5f), Down(20f, 5f), Up(20f, 5f), Move(30f, 5f), Move(300f, 5f),
      Move(40f, 5f), Move(Float.NaN, 5f), KeyDown(KeyCode.char('a')), Move(50f, 5f)
    )
    es.foreach(e => assertEquals(r.ui.injectEvent(e), Right(true)))
    r.frame() {
      val used = List(true, true, true, true, true, true, true, true, true, false, true)
      assertEquals(r.ui.takeConsumed(), es.zip(used).map(Handled(_, _)))
    }: Unit
    // 通り過ぎただけの要素には知らせない。数でない位置の移動は、その前の移動を消さない
    assertEquals(said, List("20", "down 20", "40", "40", "50"))
  }

  test("ゲームのコールバックの中で渡した入力は、次のフレームで処理する") {
    val done = AppEvent[Unit](0x1000)
    val r = Rig.of(box(button("a", at(0, 0, 50, 20), onClick --> (_ => done.emit(())))))
    r.ui.host.on(done) { _ =>
      assertEquals(r.ui.handleInput(Leave), Left(SolfegeError.InvalidState("InFrame", "Delivering")))
      assertEquals(r.ui.injectEvent(Down(10f, 10f)), Right(true))
    }
    r.frame()(): Unit
    val f = r.frame()(List(Down(10f, 10f), Up(10f, 10f)).foreach(r.send(_): Unit))
    assertEquals(f.map(_.needsNextFrame), Right(true), "溜まった入力があれば、次のフレームも要る")
    r.frame()(assertEquals(r.ui.takeConsumed(), Vector(Handled(Down(10f, 10f), true)))): Unit
  }

  test("離した処理の途中で UI が止まっても、離したのは UI のもの。溜めた入力の結果も欠けない") {
    var broken = false
    val r = Rig(
      Flaky(DirectModule.of(box(button("a", at(0, 0, 50, 20)))), call => if broken && call == "event" then Some(Flaky.trap()) else None),
      HostConfig(surfaceWidth = 320, surfaceHeight = 240, restart = RestartPolicy(backoffMs = Vector(1000L)))
    )
    r.frame()(): Unit
    assertEquals(r.play(Down(10f, 10f)), List(true))
    broken = true
    val es = Vector(Up(10f, 10f), Down(10f, 10f), Up(10f, 10f))
    es.foreach(e => assertEquals(r.ui.injectEvent(e), Right(true)))
    r.frame()(assertEquals(r.ui.takeConsumed(), es.zip(List(true, false, false)).map(Handled(_, _)))): Unit
    assertEquals(r.ui.host.health, UiHealth.Restarting)
    // フレームの中で渡しても同じ
    broken = false
    r.frame(1100)(): Unit
    assertEquals(r.play(Down(10f, 10f)), List(true))
    broken = true
    r.frame() {
      es.foreach(e => assertEquals(r.ui.injectEvent(e), Right(true)))
      assertEquals(r.ui.takeConsumed(), es.zip(List(true, false, false)).map(Handled(_, _)))
    }: Unit
    assertEquals(said, Nil)
  }

  test("いっぱいになったら移動とホイールだけを畳み、UI に知らせる") {
    val r = Rig(
      DirectModule.of(box(box(at(0, 0, 320, 240), onPointerMove --> tell(e => s"${e.pos.x.toInt}")))),
      HostConfig(surfaceWidth = 320, surfaceHeight = 240, limits = Limits(inputQueueCap = 16))
    )
    r.frame()(): Unit
    (0 until 40).foreach(i => assertEquals(r.ui.injectEvent(Move(i.toFloat, 5f)), Right(true)))
    r.frame()(): Unit
    val got = said.map(_.toInt)
    assert(got.length <= 16 && got == got.sorted && got.last == 39, got.toString)
    val a = KeyCode.char('a')
    (0 until 16).foreach(i => assertEquals(r.ui.injectEvent(if i % 2 == 0 then KeyDown(a) else KeyUp(a)), Right(true)))
    assertEquals(r.ui.injectEvent(KeyDown(a)), Right(false), "キーは捨てずに断る")
    r.frame()(assertEquals(r.ui.takeConsumed().length, 16)): Unit
  }

  // ---- UI の停止と作り直し ----
  test("UI が止まっている間の入力はゲームのもの。戻ったら、フォーカスとスクロールは同じキーの要素へ引き継ぐ") {
    var broken = false
    val fault = SolfegeError.UiFault(FaultKind.WasmTrap(10), "試験")
    def item(name: String, y: Int): Element =
      button(name, at(0, y, 100, 40), key := NodeKey.of(name), backgroundColor.active := Green, onFocus --> tell(e => s"+$name ${e.reason}"))
    val r = Rig(
      Flaky(
        DirectModule.of(box(box(
          at(0, 0, 100, 100), key := NodeKey.of("list"), scrollAxis := ScrollAxis.Vertical, onWheel.passive --> say("wheel"),
          item("x", 0), item("y", 200)
        ))),
        call => if broken && call == "event" then Some(fault) else None
      ),
      HostConfig(surfaceWidth = 320, surfaceHeight = 240, restart = RestartPolicy(backoffMs = Vector(1000L)))
    )
    r.frame()(): Unit
    r.play(tab, tab): Unit
    r.frame(1000)(): Unit
    assertEquals(r.quads.head.y, 60f, "中身の端まで")
    assertEquals(r.play(Down(10f, 70f)), List(true))
    assertEquals(r.quads.head.fill, Green.value)
    assertEquals(said, List("+x Tab", "+y Tab"))
    // 押している途中で止まる
    broken = true
    r.frame() {
      assertEquals(r.ui.handleInput(Wheel(10f, 70f, 0f, 1f)), Left(fault))
      assertEquals(r.send(Down(10f, 70f, PointerInfo.ButtonRight)), false)
      assertEquals(r.send(Move(12f, 70f)), true, "左ボタンはまだ UI のもの")
    }: Unit
    assertEquals(r.quads.map(q => (q.y, q.fill)).head, (60f, Red.value), "押した見た目は戻り、ほかは最後の画面のまま")
    assertEquals(r.play(hit(KeyCode.Escape), Wheel(10f, 70f, 0f, 1f)), List(false, false))
    assertEquals(r.play(Move(12f, 70f), Up(10f, 70f), Move(12f, 70f)), List(true, true, false), "押したのを受け取ったのは UI")
    assertEquals(r.ui.host.health, UiHealth.Restarting)
    // 作り直す
    broken = false
    r.frame(1100)(): Unit
    assertEquals(r.ui.host.health, UiHealth.Running)
    assertEquals(r.quads.head.y, 60f)
    r.frame()(): Unit
    assertEquals(said, List("+y Program"), "新しい UI に、フォーカスの場所を知らせ直す")
    // 止まっている間にゲームで押したボタンは、離すまでゲームのもの
    assertEquals(r.play(Move(12f, 70f), Up(12f, 70f, PointerInfo.ButtonRight)), List(false, false))
    assertEquals(r.play(Down(10f, 70f), Up(10f, 70f)), List(true, true))
    assertEquals(said, List("y"))
  }

  test("計画的な作り直しでは、スクロールの途中でも位置が続く") {
    val r = Rig.of(box(box(
      at(0, 0, 100, 100), key := NodeKey.of("list"), scrollAxis := ScrollAxis.Vertical, box(at(0, 0, 100, 1000), backgroundColor := Red)
    )))
    r.frame()(): Unit
    r.play(Wheel(50f, 50f, 0f, -2f)): Unit
    val y = r.quads.head.y
    assertEquals(r.ui.recycleUi(), Right(()))
    r.frame()(): Unit
    assert(r.quads.head.y < y, "止まらずに続く")
    r.frame(1000)(): Unit
    assertEquals(r.quads.head.y, -144f)
  }

  test("ウィンドウが後ろへ回ったら、押している操作をやめる") {
    val r = Rig.of(box(
      button("a", at(0, 0, 50, 50), backgroundColor.active := Blue, onPointerCancel --> say("cancel")),
      box(at(100, 0, 10, 10), backgroundColor <-- Ui.appFocused.map(f => if f then Green else Blue))
    ))
    r.frame()(): Unit
    assertEquals(r.play(Down(10f, 10f), AppFocus(false)), List(true, false))
    assertEquals(said, List("cancel"))
    assertEquals(r.quads.map(_.fill), Vector(Red.value, Blue.value))
    assertEquals(r.play(Up(10f, 10f)), List(false))
    assertEquals(r.ui.recycleUi(), Right(()))
    r.frame()(): Unit
    r.frame()(): Unit
    assertEquals(r.quads.map(_.fill), Vector(Red.value, Blue.value), "作り直した UI にも伝わる")
    r.play(AppFocus(true)): Unit
    assertEquals(r.quads.map(_.fill), Vector(Red.value, Green.value))
  }

  test("面の大きさを変えると、同じフレームで UI にもレイアウトにも効く") {
    val r = Rig.of(box(
      style(width := 100.pct, height := 100.pct), backgroundColor := Red,
      box(at(0, 0, 10, 10), backgroundColor <-- Ui.surface.map(s => if s.x > 400f then Blue else Green))
    ))
    r.frame()(): Unit
    assertEquals(r.quads.map(q => (q.w, q.fill)), Vector((320f, Red.value), (10f, Green.value)))
    assertEquals(r.ui.resize(640, 480), Right(()))
    r.frame()(): Unit
    assertEquals(r.quads.map(q => (q.w, q.fill)), Vector((640f, Red.value), (10f, Blue.value)))
    assertEquals(r.ui.resize(640, 480), Right(()))
    assertEquals(r.frame()().map(_.uiRan), Right(false))
    assertEquals(r.ui.resize(0, 480), Left(SolfegeError.ConfigInvalid("surfaceWidth", "1〜16384")))
    assertEquals(r.ui.recycleUi(), Right(()))
    r.frame()(): Unit
    assertEquals(r.quads.map(q => (q.w, q.fill)), Vector((640f, Red.value), (10f, Blue.value)), "作り直しても今の大きさ")
  }

  test("最初の画面が出るまでの入力はゲームのもの") {
    val r = Rig.of(box(button("a", at(0, 0, 50, 50))))
    assertEquals(r.ui.injectEvent(tab), Right(true))
    r.frame() {
      assertEquals(r.ui.takeConsumed(), Vector(Handled(tab, false)))
      assertEquals(List(Move(10f, 10f), Down(10f, 10f), hit(KeyCode.Down)).map(r.send), List(false, false, false))
    }: Unit
    assertEquals(r.play(Up(10f, 10f), Down(10f, 10f), Up(10f, 10f)), List(false, true, true))
    assertEquals(said, List("a"))
  }

  test("離した知らせが届かないまま押し直しても、押しっぱなしにならない") {
    val r = Rig.of(box(button("a", at(0, 0, 50, 50), onPointerCancel --> say("cancel"))))
    r.frame()(): Unit
    assertEquals(r.play(Down(10f, 10f), Down(20f, 20f), Up(20f, 20f), Up(20f, 20f)), List(true, true, true, false))
    assertEquals(said, List("cancel", "a"))
    // UI の上で押したまま離したところを見失い、ゲームの上で押し直した
    assertEquals(r.play(Down(10f, 10f), Down(200f, 200f), Up(200f, 200f)), List(true, false, false))
    assertEquals(said, List("cancel"))
    val a = KeyCode.char('a')
    r.play(Down(10f, 10f), Up(10f, 10f)): Unit
    assertEquals(r.play(tab, hit(KeyCode.Enter), hit(KeyCode.Escape), hit(KeyCode.Enter), KeyUp(KeyCode.Enter), hit(a), KeyUp(a)), List(true, true, true, false, false, false, false))
  }

  test("数でない座標は直前の位置のまま、数でないホイールの量は 0 として扱う") {
    val r = Rig.of(box(box(
      at(10, 10, 100, 40), scrollAxis := ScrollAxis.Vertical, onWheel.passive --> tell(e => s"wheel ${e.delta.x} ${e.delta.y}"),
      button("a", at(0, 0, 100, 20), backgroundColor.hover := Blue), box(at(0, 20, 100, 300))
    )))
    r.frame()(): Unit
    val bad = List(Float.NaN, Float.PositiveInfinity, Float.NegativeInfinity, 2e6f)
    // まだ位置が分からない間は、UI の上ではない
    assertEquals(r.play(bad.flatMap(v => List(Move(v, 15f), Down(15f, v), Up(v, v), Wheel(v, 15f, 0f, -1f)))*), List.fill(16)(false))
    assertEquals(said, Nil)
    // 位置が分かっていれば、そこで起きたことにする
    assertEquals(r.play(Move(20f, 15f), Down(Float.NaN, 15f), Move(Float.NaN, 15f), Up(20f, Float.NaN)), List(true, true, true, true))
    assertEquals(said, List("a"))
    assertEquals(r.quads.map(q => (q.y, q.fill)), Vector((10f, Blue.value)))
    // 使える方の量だけ動く
    assertEquals(r.play(bad.map(v => Wheel(20f, 15f, v, v))*), List.fill(4)(true))
    assertEquals(r.play(Wheel(20f, 15f, Float.NaN, -10f, WheelUnit.Pixel)), List(true))
    assertEquals(said, List.fill(4)("wheel 0.0 0.0") :+ "wheel 0.0 10.0")
    assertEquals(r.quads.map(_.y), Vector(0f))
  }

  test("作り直しと同時にモーダルが開いても、知らせていないフォーカスの取り消しは送らない") {
    val open = NumTopic(0, 1)
    val r = Rig.of(box(
      button("a", at(0, 0, 50, 20), key := NodeKey.of("a"), onFocus --> say("+a"), onBlur --> say("-a")),
      layer(Layer.Popup)(when(open.bool(0))(box(
        modal := true, at(0, 50, 100, 50), backgroundColor := Blue, button("b", at(0, 0, 50, 20), onFocus --> say("+b"), onBlur --> say("-b"))
      )))
    ))
    r.frame()(): Unit
    r.play(tab): Unit
    assertEquals(said, List("+a"))
    assertEquals(r.ui.recycleUi(), Right(()))
    r.frame()(r.ui.topics.put(open, Array(1L)): Unit): Unit
    r.frame()(): Unit
    assertEquals(said, List("+b"))
    r.frame()(r.ui.topics.put(open, Array(0L)): Unit): Unit
    r.frame()(): Unit
    assertEquals(said, List("+a"))
  }

  test("フォーカスの候補を集め直すと、前に集めた要素を残さない") {
    val few = NumTopic(0, 1)
    val r = Rig.of(box((0 until 40).map(i => when(few.bool(0).map(!_ || i == 0))(button(s"$i", at(i * 5, 0, 4, 20))))*))
    val spots = FocusSpots(r.ui.host.tree, r.layout.rects)
    def collect(): Int =
      spots.collect(r.ui.host.tree.noNode)
      spots.length
    r.frame()(): Unit
    assertEquals(collect(), 40)
    r.frame()(r.ui.topics.put(few, Array(1L)): Unit): Unit
    assertEquals(collect(), 1)
    assert((1 until 40).forall(i => spots(i) eq r.ui.host.tree.noNode))
  }

  test("モーダルを開いたままでも、消えてしまった「元の場所」は残さない") {
    val Levels = 60
    val top = NumTopic(0, 1) // 開いているモーダルの数
    def level(i: Int): Child = when(top.int(0).map(_ > i))(box(
      modal := true, at(i, 0, 100, 100), backgroundColor := Blue,
      when(top.int(0).map(_ == i + 1))(button(s"$i", at(0, 0, 50, 20)))
    ))
    val r = Rig.of(box(layer(Layer.Popup)((0 until Levels).map(level)*)))
    val gone = Afterlife(r.ui.host.tree)
    (0 to Levels).foreach { n =>
      r.frame()(r.ui.topics.put(top, Array(n.toLong)): Unit): Unit
      r.play(tab): Unit // フォーカスは、いちばん手前のモーダルのボタンへ。次のフレームで消える
    }
    val left = gone.count(2)
    assert(left <= 2, s"消えたボタン ${Levels - 1} 個のうち $left 個が残っている")
  }
