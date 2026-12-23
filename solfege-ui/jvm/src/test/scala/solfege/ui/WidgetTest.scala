package solfege.ui

import solfege.ir.*

class WidgetTest extends munit.FunSuite:
  private def screen(v: => Element): Harness =
    val h = Harness(v)
    h.frame()()
    h
  /** role の付いた要素を、木の順に。 */
  private def all(h: Harness, r: Role): Vector[TreeNode] =
    def walk(n: TreeNode): Vector[TreeNode] =
      (if n.get(Props.Role) == r then Vector(n) else Vector.empty) ++ (0 until n.childCount).toVector.flatMap(i => walk(n.child(i)))
    Layer.values.toVector.flatMap(l => walk(h.host.root(l)))
  private def one(h: Harness, r: Role): TreeNode = all(h, r) match
    case Vector(n) => n
    case ns        => fail(s"$r が ${ns.length} 個ある")
  private val left = PointerInfo.of(PointerInfo.ButtonLeft, 1)
  private def at(x: Float): Vec2 = Vec2.of(x, 10f)

  test("ボタン: 押すと届き、後ろに付けた指定が既定の見た目より優先する") {
    var n = 0
    val h = screen(column(
      button("買う", onClick --> (_ => n += 1), backgroundColor := Color.White, width := 120.px),
      button(fmt"あと ${Var(3)} 個", disabled := true),
      button(box(width := 16.px, height := 16.px))
    ))
    val bs = all(h, Role.Button)
    assertEquals(h.texts(), Vector("買う", "あと 3 個"))
    assert(bs.forall(_.get(Props.Focusable)) && bs.length == 3)
    assert(h.click(bs(0).id))
    assertEquals(n, 1)
    assertEquals(bs(0).get(Props.BackgroundColor), Color.White)
    assertEquals(bs(0).get(Props.Width), 120.px)
    assert(bs(1).get(Props.Disabled))
    h.checkSnapshotEquals()
  }

  test("チェックボックス: Var なら押すたびに入れ替わり、印は不透明度で出し入れする") {
    val on = scala.collection.mutable.Buffer.empty[Var[Boolean]]
    val h = screen {
      val v = Var(false)
      on += v
      checkbox("字幕", v)
    }
    val c = one(h, Role.Checkbox)
    def mark = c.child(0).child(0).f32(Props.Opacity)
    assertEquals(mark, 0f)
    h.frame()(assert(h.click(c.id)))
    assert(on(0).now())
    assertEquals(mark, 1f)
    h.frame()(assert(h.click(c.id)))
    assertEquals(mark, 0f)
  }

  test("ゲームが持つ値: 変えたいことを届けるだけで、表示はゲームの値のまま") {
    val wishes = scala.collection.mutable.Buffer.empty[Boolean]
    val h = screen(checkbox("全画面", Editable(Signal.const(false), wishes += _)))
    val c = one(h, Role.Checkbox)
    h.frame()(assert(h.click(c.id)))
    h.frame()(assert(h.click(c.id)))
    assertEquals(wishes.toList, List(true, true))
    assertEquals(c.child(0).child(0).f32(Props.Opacity), 0f)
  }

  /** 幅 116 px の溝が x = 100 から始まるスライダー (つまみの幅が 16 なので、動ける幅は 100 px)。 */
  private final class Slid(min: Float, max: Float, step: Float, start: Float):
    private val vars = scala.collection.mutable.Buffer.empty[Var[Float]]
    val h = screen {
      val v = Var(start)
      vars += v
      slider(v, min, max, step, width := 116.px)
    }
    val node = one(h, Role.Slider)
    def value: Float = vars(0).now()
    /** 溝・塗った所・つまみ。 */
    val rail = node.child(0)
    def fill: Dim = rail.child(0).child(0).get(Props.Width)
    def knob: Dim = rail.child(1).child(0).get(Props.Left)
    h.frame()(h.send(Event.Layout(rail.id, Vec2.of(100f, 0f), Vec2.of(116f, 16f))): Unit)
    def send(e: Event): Boolean =
      var used = false
      h.frame() { used = h.send(e) }
      used
    def key(k: KeyCode, mods: Mods = Mods.none): Boolean = send(Event.KeyDown(node.id, k, false, mods))

  test("スライダー: 押した所へ動き、離すまで外へ出ても追いかける") {
    val s = Slid(0f, 1f, 0f, 0.25f)
    assertEquals(s.fill, 25.pct)
    assert(s.send(Event.PointerDown(s.node.id, at(158f), left)))
    assert(s.h.lastPatches.contains(Patch.Capture(s.node.id, true)))
    assertEqualsFloat(s.value, 0.5f, 1e-5f)
    assertEquals(s.knob, s.fill)
    assert(s.send(Event.PointerMove(s.node.id, at(183f), left)))
    assertEqualsFloat(s.value, 0.75f, 1e-5f)
    s.send(Event.PointerMove(s.node.id, at(900f), left)): Unit
    assertEquals(s.value, 1f)
    s.send(Event.PointerMove(s.node.id, at(-900f), left)): Unit
    assertEquals(s.value, 0f)
    s.send(Event.PointerUp(s.node.id, at(-900f), PointerInfo.of(PointerInfo.ButtonLeft, 0))): Unit
    // 離した後は、上を通るだけでは変わらない
    assert(!s.send(Event.PointerMove(s.node.id, at(158f), PointerInfo.of(PointerInfo.ButtonNone, 0))))
    assertEquals(s.value, 0f)
    // 右ボタンでは動かない
    assert(!s.send(Event.PointerDown(s.node.id, at(158f), PointerInfo.of(PointerInfo.ButtonRight, 2))))
    assertEquals(s.value, 0f)
    // 取りやめになったら、離したのと同じ
    s.send(Event.PointerDown(s.node.id, at(158f), left)): Unit
    s.send(Event.PointerCancel(s.node.id, at(158f), left)): Unit
    s.send(Event.PointerMove(s.node.id, at(183f), left)): Unit
    assertEqualsFloat(s.value, 0.5f, 1e-5f)
  }

  test("スライダー: 値は step ごとになり、キーでも動く。ほかのキーは受け取らない") {
    val s = Slid(10f, 20f, 2.5f, 15f)
    s.send(Event.PointerDown(s.node.id, at(108f + 70f), left)): Unit
    assertEquals(s.value, 17.5f)
    assert(s.key(KeyCode.Right))
    assertEquals(s.value, 20f)
    assert(s.key(KeyCode.Right)) // 端でも受け取る (フォーカスが隣へ移らないように)
    assertEquals(s.value, 20f)
    assert(s.key(KeyCode.Home))
    assertEquals(s.value, 10f)
    assert(s.key(KeyCode.End) && s.key(KeyCode.Left))
    assertEquals(s.value, 17.5f)
    for k <- List(KeyCode.Up, KeyCode.Down, KeyCode.Tab, KeyCode.Enter, KeyCode.Escape) do assert(!s.key(k))
    assert(!s.key(KeyCode.Left, Mods.Ctrl))
    assertEquals(s.value, 17.5f)
    s.h.checkSnapshotEquals()
    // 刻みに乗らない端は選べない
    val t = Slid(0f, 1f, 0.4f, 0f)
    assert(t.key(KeyCode.End))
    assertEquals(t.value, 0.8f)
    t.send(Event.PointerDown(t.node.id, at(900f), left)): Unit
    assertEquals(t.value, 0.8f)
    // 数でない値からでも、操作すれば範囲に戻る
    val u = Slid(1f, 3f, 0f, Float.NaN)
    assertEquals(u.fill, 0.pct)
    assert(u.key(KeyCode.Right))
    assertEqualsFloat(u.value, 1.1f, 1e-5f)
  }

  test("進み具合: 0〜1 の外と、数でない値は端に寄せる") {
    var v: Option[Var[Float]] = None
    val h = screen {
      val x = Var(0.4f)
      v = Some(x)
      progressBar(x)
    }
    val bar = one(h, Role.ProgressBar).child(0)
    assertEquals(bar.get(Props.Width), 40.pct)
    for (x, w) <- List(1.5f -> 100, -3f -> 0, Float.NaN -> 0, Float.PositiveInfinity -> 100) do
      h.frame()(v.foreach(_.set(x)))
      assertEquals(bar.get(Props.Width), w.pct)
    assertEquals(h.notices, Vector.empty)
  }

  test("見出し: 選ぶと色が変わり、中身を切り替えられる") {
    val h = screen {
      val page = Var(0)
      column(tabBar(page, Seq("装備", "道具")), switch(page)(i => text(s"$i 番目")))
    }
    val ts = all(h, Role.Tab)
    val accent = Theme.dark.accent
    assertEquals(ts.map(_.get(Props.BackgroundColor) == accent), Vector(true, false))
    h.frame()(assert(h.click(ts(1).id)))
    assertEquals(ts.map(_.get(Props.BackgroundColor) == accent), Vector(false, true))
    assertEquals(h.texts(), Vector("装備", "道具", "1 番目"))
    h.checkSnapshotEquals()
  }

  test("窓: 手前の層にモーダルで出て、Esc で閉じる。中身は開くたびに作り直す") {
    val vars = scala.collection.mutable.Buffer.empty[Var[Boolean]]
    var made = 0
    val h = screen {
      val open = Var(false)
      vars += open
      column(dialog(open) { made += 1; panel(text("本当に？"), button("はい", onClick --> (_ => open.set(false)))) })
    }
    val popup = h.layer(Layer.Popup)
    assertEquals(popup.childCount, 0)
    for k <- 1 to 3 do
      h.frame()(vars(0).set(true))
      assertEquals(made, k)
      assert(popup.child(0).get(Props.Modal))
      assertEquals(h.texts(popup), Vector("本当に？", "はい"))
      h.frame()(if k == 2 then assert(h.click(one(h, Role.Button).id)) else assert(h.send(Event.Action(popup.child(0).id, ActionKind.Cancel, InputSource.Keyboard, Vec2.zero))))
      assertEquals(popup.childCount, 0)
  }

  test("見た目は given で差し替えられる") {
    val h = screen {
      given Theme = Theme.dark.copy(face = Color.rgb(0x102030), radius = 0f)
      row(button("a"), checkbox("b", Var(true)))
    }
    assertEquals(one(h, Role.Button).get(Props.BackgroundColor), Color.rgb(0x102030))
    assertEquals(one(h, Role.Button).f32(Props.CornerRadius), 0f)
    assertEquals(one(h, Role.Checkbox).child(0).get(Props.BackgroundColor), Color.rgb(0x102030))
  }
