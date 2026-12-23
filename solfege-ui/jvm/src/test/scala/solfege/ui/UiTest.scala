package solfege.ui

import scala.compiletime.testing.typeCheckErrors
import scala.util.Random

import solfege.ir.*

class UiTest extends munit.FunSuite:
  test("最初のフレームは full snapshot、変化がなければ何も送らない") {
    val h = Harness(column(width := 200.px, padding := 4.px, backgroundColor := Color.rgb(0x202020), text("設定", fontSize := 20f)))
    h.frame()()
    assertEquals(h.host.dump(withIds = false),
      """Base
        |  Box Width=43480000 PaddingLeft=40800000 PaddingTop=40800000 PaddingRight=40800000 PaddingBottom=40800000 BackgroundColor=202020ff
        |    Text FontSize=41a00000 text="設定"
        |Popup
        |Tooltip
        |""".stripMargin)
    h.frame()()
    assertEquals(h.lastPatches, Vector.empty)
    assert(!h.wantsNext)
  }

  test("束縛: 値が変わったプロパティと文字列だけを送る。同じフレームの (id, prop) は最後の 1 つ") {
    var v: Option[Var[Int]] = None
    val h = Harness {
      val hp = Var(100)
      v = Some(hp)
      row(text(fmt"HP $hp"), box(width <-- hp.map(_.px), backgroundColor <-- hp.map(x => if x < 30 then Color.rgb(0xff0000) else Color.rgb(0x00ff00))))
    }
    h.frame()()
    h.frame()(v.foreach { x => x.set(50); x.set(80) })
    val bar = h.base.child(1).id
    assertEquals(h.lastPatches, Vector(Patch.DeltaBegin(2), Patch.text(h.base.child(0).id, Props.TextContent, "HP 80"), Patch.set(bar, Props.Width, 80.px)))
    h.frame()(v.foreach(_.set(20)))
    assertEquals(h.texts(), Vector("HP 20"))
    assertEquals(h.base.child(1).get(Props.BackgroundColor), Color.rgb(0xff0000))
    h.frame()(v.foreach { x => x.set(21); x.set(20) })
    assertEquals(h.lastPatches, Vector.empty) // 元に戻れば送らない
    h.checkSnapshotEquals()
  }

  test("ノードの種類と合わない指定はコンパイルが通らない") {
    assertEquals(typeCheckErrors("box(width := 3.px, hover(opacity) := 0.5f); text(\"a\", fontSize := 3f)"), Nil)
    for code <- List(
        typeCheckErrors("box(fontSize := 3f)"),                 // 文字の指定を Box に
        typeCheckErrors("text(\"a\", flexDirection := FlexDirection.Row)"), // 子の並べ方を Text に
        typeCheckErrors("box(width := Color.White)"),            // 型違い
        typeCheckErrors("box(width := 3f)"),                     // 単位なし
        typeCheckErrors("box(hover(width) := 3.px)"),            // レイアウト系に状態
        typeCheckErrors("text(\"a\", box())")                    // Text の中に要素
      )
    do assert(code.nonEmpty)
  }

  test("flex は、伸びる比・縮む・中身の大きさを数えない、の 3 つをまとめたもの") {
    val h = Harness(row(box(flex := 2f), box(flex := 1f, flexShrink := 0f), text("a", flex := 1f)))
    h.frame()()
    def all(i: Int) = { val n = h.base.child(i); (n.get(Props.FlexGrow), n.get(Props.FlexShrink), n.get(Props.FlexBasis)) }
    assertEquals((0 to 2).map(all).toList, List((2f, 1f, 0.px), (1f, 0f, 0.px), (1f, 1f, 0.px)), "後から書いたものが勝つ")
  }

  test("値は if や match で選んで、どこにでも書ける") {
    val Red   = Color.rgb(0xff0000)
    val Blue  = Color.rgb(0x0000ff)
    val Wide  = 20.px
    val Half  = 50.pct
    val Left  = Vec2.of(0f, 0f)
    val Right = Vec2.of(16f, 0f)
    val Icons = AtlasRef.of(0)
    val Maps  = AtlasRef.of(1)
    var next = () => ()
    val h = Harness {
      val on = Var(false)
      val n = Var(0)
      val pick = Var(if on.now() then Red else Blue)
      next = () =>
        on.set(true)
        n.set(1)
        pick.set(if on.now() then Red else Blue)
      box(
        backgroundColor := (if n.now() == 0 then Red else Blue),
        backgroundColor.hover := (if n.now() == 0 then Red else Blue),
        borderColor <-- on.map(v => if v then Red else Blue),
        width := (if n.now() == 0 then Wide else Half),
        height <-- on.map(v => if v then Wide else Half),
        left <-- on.combineWith(n)((a, b) => if a && b > 0 then Wide else Half),
        image(
          if n.now() == 0 then Icons else Maps, if n.now() == 0 then Left else Right, Vec2.of(16f, 16f),
          imageSrcPos <-- on.map(v => if v then Left else Right),
          imageTint <-- pick
        ),
        text("x", textColor <-- n.map {
          case 0 => Red
          case _ => Blue
        })
      )
    }
    h.frame()()
    def node = h.base
    def is[V](n: TreeNode, p: Prop[?, V], v: V)(using b: Bits[V]): Unit = assertEquals(n.raw(p), b.to(v), p.toString)
    is(node, Props.BackgroundColor, Red)
    is(node, Props.BorderColor, Blue)
    is(node, Props.Width, Wide)
    is(node, Props.Height, Half)
    is(node, Props.Left, Half)
    is(node.child(0), Props.ImageAtlas, Icons)
    is(node.child(0), Props.ImageSrcPos, Right)
    is(node.child(0), Props.ImageTint, Blue)
    h.frame()(next())
    is(node, Props.BorderColor, Red)
    is(node, Props.Height, Wide)
    is(node, Props.Left, Wide)
    is(node.child(0), Props.ImageSrcPos, Left)
    is(node.child(0), Props.ImageTint, Red)
    is(node.child(1), Props.TextColor, Blue)
  }

  test("長さの変わり続ける文字列: 詰め直しても中身が混ざらない") {
    val rnd = Random(5)
    def word(): String = "あaé🎮".repeat(rnd.nextInt(60)).drop(rnd.nextInt(3) * 5) + rnd.nextInt(1000)
    var set: Vector[(Int, String)] => Unit = _ => ()
    val h = Harness {
      val rows = Var(Vector.empty[(Int, String)])
      set = rows.set(_)
      column(children <-- rows.split(_._1)((k, r) => box(text(r.map(_._2)), text(fmt"$k:${r.map(_._2.length)}"))))
    }
    var now = Vector.tabulate(40)(i => (i, word()))
    for f <- 0 until 300 do
      h.frame()(set(now))
      assertEquals(h.texts(), now.flatMap((k, s) => Vector(s, s"$k:${s.length}")), s"frame $f")
      if f % 50 == 0 then h.checkSnapshotEquals()
      now = rnd.shuffle(now).drop(rnd.nextInt(4)).map((k, s) => if rnd.nextInt(3) == 0 then (k, word()) else (k, s))
      while now.size < 40 && rnd.nextInt(5) > 0 do now = now :+ (1000 * (f + 1) + now.size, word())
  }

  test("範囲外の値は送らず、前の値を保って報告する") {
    var v: Option[Var[Float]] = None
    val h = Harness {
      val x = Var(0.5f)
      v = Some(x)
      box(opacity <-- x, width := (-5).px)
    }
    h.frame()()
    assertEquals(h.base.get(Props.Width), Dim.auto)
    Seq(Float.NaN, 2f).foreach { bad =>
      h.frame()(v.foreach(_.set(bad)))
      assertEquals(h.base.get(Props.Opacity), 0.5f)
    }
    h.frame()(v.foreach(_.set(0.25f)))
    assertEquals(h.base.get(Props.Opacity), 0.25f)
    assertEquals(h.notices.length, 3)
  }

  test("when / otherwise / switch: 要素とスコープが入れ替わり、後片付けが走る") {
    var open: Option[Var[Boolean]] = None
    var tab: Option[Var[Int]] = None
    var cleaned = 0
    val h = Harness {
      val o = Var(false)
      val t = Var(0)
      open = Some(o)
      tab = Some(t)
      column(
        text("top"),
        when(o)(box(onRemoved { cleaned += 1 }, text(t.map(i => s"open$i")))).otherwise(text("closed")),
        switch(t)(i => text(s"tab$i")),
        when(o)(text("tail"))
      )
    }
    h.frame()()
    assertEquals(h.texts(), Vector("top", "closed", "tab0"))
    val quiet = (Rx.nodeCount, Rx.edgeCount, Rx.ownerCount)
    h.frame()(open.foreach(_.set(true)))
    assertEquals(h.texts(), Vector("top", "open0", "tab0", "tail"))
    h.frame()(tab.foreach(_.set(3)))
    assertEquals(h.texts(), Vector("top", "open3", "tab3", "tail"))
    h.checkSnapshotEquals()
    h.frame()(open.foreach(_.set(false)))
    assertEquals(h.texts(), Vector("top", "closed", "tab3"))
    assertEquals(cleaned, 1)
    assertEquals((Rx.nodeCount, Rx.edgeCount, Rx.ownerCount), quiet)
  }

  final case class Row(id: Int, name: String, hp: Int)

  test("split: 残るキーは作り直さず値だけを流す。並べ替えは最小の MOVE") {
    var items: Option[Var[Seq[Row]]] = None
    var built = List.empty[Int]
    val h = Harness {
      val v = Var[Seq[Row]]((1 to 5).map(i => Row(i, s"n$i", i)))
      items = Some(v)
      column(text("head"), children <-- v.split(_.id) { (id, it) =>
        built = id :: built
        row(text(it.map(_.name)), text(fmt"${it.map(_.hp)}"))
      }, text("foot"))
    }
    def names: Vector[String] = h.texts().filter(_.startsWith("n"))
    def set(f: Seq[Row] => Seq[Row]): Unit = h.frame()(items.foreach(v => v.set(f(v.now()))))
    h.frame()()
    assertEquals(names, Vector("n1", "n2", "n3", "n4", "n5"))
    built = Nil
    set(_.map(r => if r.id == 3 then r.copy(hp = 99) else r))
    assertEquals(h.lastPatches.length, 2) // DELTA_BEGIN と文字列 1 つ
    set(xs => xs.last +: xs.init)
    assertEquals(names, Vector("n5", "n1", "n2", "n3", "n4"))
    assertEquals(h.lastPatches.count { case _: Patch.Move => true; case _ => false }, 1)
    assertEquals(h.lastPatches.length, 2)
    set(xs => xs.filter(_.id != 2) :+ Row(9, "n9", 0))
    assertEquals(names, Vector("n5", "n1", "n3", "n4", "n9"))
    assertEquals(built, List(9))
    set(xs => xs :+ xs.head) // 重複したキー
    assertEquals(names, Vector("n5", "n1", "n3", "n4", "n9"))
    assert(h.notices.exists { case Notice.UiError(_, UiErrorSite.DuplicateKey, _, _) => true; case _ => false })
    assertEquals(h.texts().last, "foot")
    h.checkSnapshotEquals()
  }

  test("乱数の画面操作: 差分を当て続けた木 = 期待する木 = full snapshot (冪等性)") {
    (1 to 40).foreach { seed =>
      val rnd = Random(seed)
      var st: Option[(Var[Seq[Row]], Var[Boolean], Var[Int])] = None
      val h = Harness {
        val xs = Var[Seq[Row]](Seq.empty)
        val on = Var(false)
        val n = Var(0)
        st = Some((xs, on, n))
        column(
          when(on)(text(n.map(i => s"on$i"))),
          children <-- xs.split(_.id) { (id, it) =>
            box(
              text(it.map(_.name)),
              when(it.combineWith(n)((r, k) => (r.hp + k) % 3 == 0))(box(text(fmt"$n"), when(on)(text("deep")))),
              switch(n.map(_ % 2))(m => text(s"m$m"))
            )
          },
          layer(Layer.Popup)(when(on)(box(modal := true, children <-- xs.split(_.name)((k, _) => text(k)))))
        )
      }
      h.frame()()
      val base = (Rx.nodeCount, Rx.edgeCount, Rx.ownerCount)
      def expected(xs: Seq[Row], on: Boolean, n: Int): Vector[String] =
        (if on then Vector(s"on$n") else Vector.empty) ++ xs.flatMap { r =>
          Vector(r.name) ++ (if (r.hp + n) % 3 == 0 then Vector(n.toString) ++ (if on then Vector("deep") else Vector.empty) else Vector.empty) ++ Vector(s"m${n % 2}")
        }
      st.foreach { (xs, on, n) =>
        (0 until 60).foreach { k =>
          h.frame(full = rnd.nextInt(12) == 0) {
            (0 to rnd.nextInt(3)).foreach { _ =>
              rnd.nextInt(6) match
                case 0 => on.update(!_)
                case 1 => n.update(_ + 1)
                case 2 => xs.set(rnd.shuffle(xs.now()))
                case 3 => xs.set(xs.now().filter(_ => rnd.nextInt(3) != 0))
                case 4 => xs.set(xs.now().map(r => if rnd.nextInt(2) == 0 then r.copy(hp = rnd.nextInt(9)) else r))
                case _ =>
                  val (a, b) = xs.now().splitAt(rnd.nextInt(xs.now().length + 1))
                  val id = 1 + rnd.nextInt(30)
                  if !xs.now().exists(_.id == id) then xs.set(a ++ Seq(Row(id, s"r$id", rnd.nextInt(9))) ++ b)
            }
          }
          assertEquals(h.texts(), expected(xs.now(), on.now(), n.now()), s"seed=$seed step=$k")
          assertEquals(h.texts(h.layer(Layer.Popup)), if on.now() then xs.now().map(_.name).toVector else Vector.empty)
          if k % 10 == 0 then h.checkSnapshotEquals()
        }
        h.frame() { xs.set(Seq.empty); on.set(false) }
        assertEquals((Rx.nodeCount, Rx.edgeCount, Rx.ownerCount), base, s"seed=$seed: 後片付けの漏れ")
      }
    }
  }

  test("Esc は、いちばん内側で受けた 1 つだけに届く") {
    var log = List.empty[String]
    def note(s: String): Observer[Any] = _ => log = s :: log
    val h = Harness {
      box(
        onCancel --> note("窓"),
        box(onCancel --> note("中の板"), onClick --> note("押した"), text("a")),
        box(onCancel.filter(_ => false) --> note("受けない"), text("b"))
      )
    }
    h.frame()()
    def cancel(t: String): (Boolean, List[String]) =
      log = Nil
      var used = false
      h.frame() { used = h.send(Event.Action(h.find(t).fold(Id.none)(_.id), ActionKind.Cancel, InputSource.Keyboard, Vec2.zero)) }
      (used, log.reverse)
    assertEquals(cancel("a"), (true, List("中の板")))
    assertEquals(cancel("b"), (true, List("窓")))
  }

  test("イベント: capture → target → bubble、stopPropagation、passive、消費の判定") {
    var log = List.empty[String]
    def note(s: String): Observer[Any] = _ => log = s :: log
    val h = Harness {
      box(
        onClick.capture.passive --> note("root-capture"),
        onClick --> note("root"),
        box(onClick --> note("mid"), onPointerEnter --> note("enter"), text("inner", onClick.passive --> note("inner"))),
        box(onClick.stopPropagation --> note("stop"), text("s")),
        text("plain")
      )
    }
    h.frame()()
    def id(t: String): Id = h.find(t).fold(Id.none)(_.id)
    def run(f: => Boolean): (Boolean, List[String]) =
      log = Nil
      var r = false
      h.frame() { r = f }
      (r, log.reverse)
    assertEquals(run(h.click(id("inner"))), (true, List("root-capture", "inner", "mid", "root")))
    assertEquals(run(h.click(id("s"))), (true, List("root-capture", "stop")))
    assertEquals(run(h.click(id("plain"))), (true, List("root-capture", "root")))
    val mid = h.base.child(0).id
    assertEquals(run(h.send(Event.PointerEnter(mid, Vec2.zero, PointerInfo.of(0, 0)))), (false, List("enter")))
    assertEquals(run(h.send(Event.PointerEnter(id("inner"), Vec2.zero, PointerInfo.of(0, 0)))), (false, Nil)) // 上らない
    assertEquals(run(h.click(Id.make(9, 1, 4))), (false, Nil)) // 別インスタンス
    // host は EventMask にない種類では wasm を呼ばなくてよい
    assertEquals(h.base.child(0).get(Props.EventMask), (1 << Abi.EventKind.Action) | (1 << Abi.EventKind.PointerEnter))
    assertEquals(h.base.child(2).get(Props.EventMask), 0)
  }

  test("ハンドラの例外は報告して続行する。ハンドラの中の now() は最新の値") {
    var seen = 0
    val h = Harness {
      val n = Var(0)
      val twice = n.map(_ * 2)
      column(
        text("a", onClick --> { _ => n.update(_ + 1); seen = twice.now() }),
        text("b", onClick --> (_ => throw new RuntimeException("x"))),
        text(fmt"$n/$twice")
      )
    }
    h.frame()()
    val (a, b) = (h.base.child(0).id, h.base.child(1).id)
    h.frame() { h.click(b): Unit; h.click(a): Unit; h.click(a): Unit }
    assertEquals(seen, 4)
    assertEquals(h.texts().last, "2/4")
    assert(h.notices.exists { case Notice.UiError(n, UiErrorSite.Handler, _, _) => n == b; case _ => false })
  }

  private def push(topic: Int, ver: Int, words: Array[Long], len: Int): Int =
    val b = UiRuntime.stateBegin(topic, ver, len)
    if b != Abi.StateResult.Ok then b
    else
      words.grouped(4).foreach { g =>
        val x = g.padTo(4, 0L)
        assertEquals(UiRuntime.stateChunk(x(0), x(1), x(2), x(3)), 0)
      }
      UiRuntime.stateCommit()
  private def payload[A](t: Topic[A], a: A): (Array[Long], Int) =
    val w = StateWriter()
    t.codec.write(w, a)
    (Array.tabulate((w.byteLength + 7) / 8)(w.word), w.byteLength)

  test("topic: 型付き・数値だけ・版の逆行・購読前の値・壊れた payload") {
    final case class Party(names: Vector[String], gold: Long) derives StateCodec
    val party = Topic[Party](3, Party(Vector.empty, 0L))
    val nums = NumTopic(5, 40)
    var late: Option[Var[Boolean]] = None
    val h = Harness {
      val show = Var(false)
      late = Some(show)
      val p = party.signal
      column(
        text(p.map(_.names.mkString(","))),
        text(fmt"${nums.long(39)} ${nums.double(0).fixed(2)}"),
        when(show)(text(fmt"${nums.long(39)} ${party.signal.map(_.gold)}"))
      )
    }
    h.frame()()
    assertEquals(Port.subscriptions, (1 << 3) | (1 << 5))
    val (ws, len) = payload(party, Party(Vector("アリス", "ボブ"), 777L))
    val ns = Array.tabulate(40)(i => if i == 0 then Bits.double.to(1.5) else i.toLong)
    h.frame() {
      assertEquals(push(3, 1, ws, len), Abi.StateResult.Ok)
      assertEquals(push(5, 1, ns, 320), Abi.StateResult.Ok)
    }
    assertEquals(h.texts(), Vector("アリス,ボブ", "39 1.50"))
    h.frame()(late.foreach(_.set(true))) // 後から購読しても最新の値が見える
    assertEquals(h.texts().last, "39 777")
    h.frame() {
      assertEquals(push(5, 1, ns, 320), Abi.StateResult.StaleVersion)
      assertEquals(push(3, 2, Array(99L), 8), Abi.StateResult.Ok) // 壊れている
      assertEquals(UiRuntime.stateBegin(40, 1, 8), Abi.StateResult.Invalid)
      assertEquals(UiRuntime.stateBegin(5, 9, 5000), Abi.StateResult.Invalid)
      assertEquals(UiRuntime.stateCommit(), Abi.StateResult.Invalid)
      assertEquals(UiRuntime.pushState(9, 1, 1L, 2L, 3L), Abi.StateResult.NotSubscribed)
      assertEquals(UiRuntime.stateBegin(5, 7, 64), Abi.StateResult.Ok) // commit しないまま終える
    }
    assertEquals(h.texts(), Vector("アリス,ボブ", "39 1.50", "39 777"))
    assertEquals(h.notices.count { case Notice.UiError(_, UiErrorSite.StateDecode, _, _) => true; case _ => false }, 2)
    h.frame()(late.foreach(_.set(false)))
    h.frame()(assertEquals(push(5, 8, ns.map(_ + 1), 320), Abi.StateResult.Ok))
    assertEquals(h.texts().last.takeWhile(_ != ' '), "40")
  }

  test("topic: Utf8Text はそのまま出し、同じ内容なら何も送らない") {
    final case class Line(speaker: String, words: Utf8Text) derives StateCodec
    val line = Topic[Line](4, Line("", Utf8Text.empty))
    val h = Harness {
      val words = line.signal.map(_.words)
      column(text(words), text(fmt"「$words」"))
    }
    h.frame()()
    assertEquals(h.texts(), Vector("", "「」"))
    def say(ver: Int, s: String): Unit =
      val (ws, len) = payload(line, Line("アリス", Utf8Text.of(s)))
      assertEquals(push(4, ver, ws, len), Abi.StateResult.Ok)
    h.frame()(say(1, "寿司 🍣 と\nお茶"))
    assertEquals(h.texts(), Vector("寿司 🍣 と\nお茶", "「寿司 🍣 と\nお茶」"))
    h.frame()(say(2, "寿司 🍣 と\nお茶"))
    assertEquals(h.lastPatches.count { case _: Patch.SetString => true; case _ => false }, 0)
  }

  test("Ticker: 購読している間だけ次のフレームを要求する") {
    var on: Option[Var[Boolean]] = None
    val h = Harness {
      val o = Var(false)
      on = Some(o)
      column(when(o)(text(Ticker.frames.foldLeft(0.0)(_ + _).map(t => f"$t%.2f"))))
    }
    h.frame()()
    assert(!h.wantsNext)
    h.frame()(on.foreach(_.set(true)))
    assert(h.wantsNext)
    h.frame(dtUs = 500_000L)()
    h.frame(dtUs = 250_000L)()
    assertEquals(h.texts(), Vector("0.75"))
    h.frame()(on.foreach(_.set(false)))
    assert(!h.wantsNext)
  }

  test("要求 (focus / scroll / capture) は最後に送り、消えた要素への要求は捨てる") {
    val a = NodeRef()
    val b = NodeRef()
    var on: Option[Var[Boolean]] = None
    val h = Harness {
      val o = Var(true)
      on = Some(o)
      column(box(ref := a, scrollAxis := ScrollAxis.Vertical), when(o)(box(ref := b, focusable := true)))
    }
    h.frame() { a.scrollTo(0f, 30f, animated = true) }
    val (ia, ib) = (h.base.child(0).id, h.base.child(1).id)
    assertEquals(h.host.takeRequests(), List(HostRequest.Scroll(ia, 0f, 30f, true)))
    h.frame() { b.focus(); b.capturePointer(); Ui.blur() }
    assertEquals(h.host.takeRequests(), List(HostRequest.Focus(ib), HostRequest.Capture(ib, true), HostRequest.Focus(Id.none)))
    h.frame() { b.focus(); on.foreach(_.set(false)) }
    assertEquals(h.host.takeRequests(), Nil)
    h.frame()(b.focus())
    assertEquals(h.lastPatches, Vector.empty)
  }

  test("組み立て中の例外は場所を空にして続行する。直れば戻る") {
    var n: Option[Var[Int]] = None
    val h = Harness {
      val v = Var(0)
      n = Some(v)
      column(switch(v)(i => if i == 1 then throw new RuntimeException("view") else text(s"v$i")), text("ok"))
    }
    h.frame()()
    h.frame()(n.foreach(_.set(1)))
    assertEquals(h.texts(), Vector("ok"))
    h.frame()(n.foreach(_.set(2)))
    assertEquals(h.texts(), Vector("v2", "ok"))
    h.checkSnapshotEquals()
  }

  test("set_config: 範囲外・未知・init 後") {
    val app = new SolfegeApp:
      def view(): Element = text(Ui.font("main").fold("none")(f => s"font${f.id}") + Ui.locale)
    UiRuntime.shutdown()
    UiRuntime.install(app)
    import Abi.ConfigKey as K
    import Abi.ConfigResult as R
    assertEquals(UiRuntime.setConfig(K.InstanceGen, 0L), R.InvalidValue)
    assertEquals(UiRuntime.setConfig(K.InstanceGen, 0x10000L), R.InvalidValue)
    assertEquals(UiRuntime.setConfig(K.InstanceGen, 7L), R.Ok)
    assertEquals(UiRuntime.setConfig(K.ScaleF32Bits, F32.pack(2f)), R.InvalidValue)
    assertEquals(UiRuntime.setConfig(12345, 0L), R.UnknownKey)
    assertEquals(UiRuntime.setConfig(K.FontBase + 2, Fnv.string("main")), R.Ok)
    assertEquals(UiRuntime.setConfig(K.Locale, 0x504a2d616aL), R.Ok)
    assertEquals(UiRuntime.init(), 0)
    assertEquals(UiRuntime.setConfig(K.Seed, 1L), R.AfterInit)
  }
