package solfege.game

import scala.util.control.NoStackTrace

import munit.FunSuite

import solfege.gfx.{ImageData, Scene}
import solfege.host.*
import solfege.ir.*
import solfege.ui.*

class SolfegeTest extends FunSuite:
  private val Red  = Color.rgb(0xff0000)
  private val Blue = Color.rgb(0x0000ff)
  private def at(x: Int, y: Int, w: Int, h: Int): Mod[NodeKind] =
    style(left := x.px, top := y.px, width := w.px, height := h.px)

  test("木の順に、不透明度を掛け合わせて描く") {
    val r = Rig.of(box(
      at(10, 20, 100, 80), backgroundColor := Red, opacity := 0.5f,
      box(at(5, 5, 20, 20), backgroundColor := Blue, opacity := 0.5f, cornerRadius := 4f),
      box(at(30, 5, 20, 20), borderWidth := 2f, borderColor := Blue),
      box(at(60, 5, 20, 20)),                                                      // 何も見えない
      box(at(60, 30, 20, 20), backgroundColor := Red, display := Display.None),    // 出さない
      box(at(60, 30, 20, 20), opacity := 0f, box(at(0, 0, 5, 5), backgroundColor := Red)) // 部分木ごと見えない
    ))
    assert(r.frame()().isRight)
    assertEquals(r.quads, Vector(
      Quad(10f, 20f, 100f, 80f, Red.value, 0, 0f, 0f, 0.5f),
      Quad(15f, 25f, 20f, 20f, Blue.value, 0, 4f, 0f, 0.25f),
      Quad(40f, 25f, 20f, 20f, 0, Blue.value, 0f, 2f, 0.5f)
    ))
  }

  test("停止の知らせの中から片付けようとしても断られ、画面は最後まで作られる。フレームの後なら片付けられる") {
    val r = Rig.of(text("こんにちは"))
    assert(r.frame()().isRight)
    var tries = Vector.empty[Result[SolfegeError, Unit]]
    var codes = Vector.empty[Int]
    r.ui.host.onUiFault = (e, _) =>
      tries :+= r.ui.shutdown()
      if r.ui.host.gaveUp.nonEmpty then codes :+= e.displayCode
    // 画面を作っている途中 (レイアウト) で、host が UI を止める
    r.layout.tired = true
    for _ <- 0 until 8 do
      r.frame(10_000)(): Unit // 文字を描いて GPU へ送るところまで進む
      assert(!r.gpu.calls.contains("close"))
      r.layout.tired = r.ui.host.gaveUp.isEmpty
    assertEquals(tries.length, 4)
    assert(tries.forall { case Left(_: SolfegeError.InvalidState) => true; case _ => false }, tries)
    assertEquals(codes.length, 1)
    assert(r.letters.nonEmpty) // 「UI unavailable」
    assertEquals(r.ui.shutdown(), Right(()))
    assertEquals(r.gpu.calls.count(_ == "close"), 1)
    assertEquals(r.ui.draw(), Left(SolfegeError.Shutdown))
    assertEquals(r.ui.endFrame(), Left(SolfegeError.Shutdown))
  }

  test("Popup と Tooltip は、宣言した場所によらず上に描く") {
    val r = Rig.of(box(
      layer(Layer.Tooltip)(box(at(0, 0, 10, 10), backgroundColor := Color.rgb(0x000003))),
      layer(Layer.Popup)(box(at(0, 0, 10, 10), backgroundColor := Color.rgb(0x000002))),
      box(at(0, 0, 10, 10), backgroundColor := Color.rgb(0x000001))
    ))
    r.frame()(): Unit
    assertEquals(r.quads.map(_.fill), Vector(0x000001ff, 0x000002ff, 0x000003ff))
  }

  test("overflow=hidden は枠の内側で切り取り、外の子は描かない") {
    val r = Rig.of(box(
      at(10, 10, 100, 100), borderWidth := 5f, borderColor := Red, overflow := Overflow.Hidden,
      box(at(80, 0, 50, 10), backgroundColor := Blue),
      box(at(0, 95, 10, 10), backgroundColor := Blue) // 枠の下に隠れる
    ))
    r.frame()(): Unit
    assertEquals(r.ui.scene.count, 2)
    assertEquals(r.ui.scene.batchCount, 2)
    assertEquals(r.ui.scene.batches.slice(Scene.BatchWords + 4, Scene.BatchWords + 8).toVector, Vector(15, 15, 90, 90))
  }

  test("disabled の見た目は、操作を受ける子孫も含めて部分木に及ぶ") {
    val r = Rig.of(box(
      at(0, 0, 100, 100), solfege.ui.disabled := true, backgroundColor := Red, backgroundColor.disabled := Blue,
      box(at(0, 0, 10, 10), backgroundColor := Red, backgroundColor.disabled := Blue),
      box(at(20, 0, 10, 10), focusable := true, backgroundColor := Red, backgroundColor.disabled := Blue)
    ))
    r.frame()(): Unit
    assertEquals(r.quads.map(_.fill), Vector(Blue.value, Blue.value, Blue.value))
  }

  test("画像は必要になったときに送り、切り出しを画素で渡す") {
    val cfg = HostConfig(surfaceWidth = 320, surfaceHeight = 240, atlases = Vector("icons", "map"))
    val r = Rig(DirectModule.of(box(image(AtlasRef.of(1), Vec2.of(8f, 16f), Vec2.of(32f, 24f), at(5, 6, 64, 48), imageTint := Red))), cfg)
    assertEquals(r.ui.setAtlas("map", ImageData(64, 64, new Array[Byte](64 * 64 * 4))), Right(()))
    assert(r.ui.setAtlas("nope", ImageData(1, 1, new Array[Byte](4))).isLeft)
    r.frame()(): Unit
    assertEquals(r.gpu.calls.toVector, Vector("load 1", "upload", "draw"))
    assertEquals(r.ui.scene.data.slice(4, 8).map(java.lang.Float.intBitsToFloat).toVector, Vector(8f, 16f, 40f, 40f))
    assertEquals(r.ui.scene.paramAt(0, 3), 1f)
    r.gpu.calls.clear()
    r.frame()(): Unit
    assertEquals(r.gpu.calls.toVector, Vector("upload", "draw"))
  }

  test("変化がないフレームは場面を作り直さない。見た目だけの変化も描き直す") {
    val color = NumTopic(0, 1)
    val r = Rig.of(box(at(0, 0, 10, 10), backgroundColor <-- color.long(0).map(c => Color.rgba(c.toInt))))
    r.frame()(r.ui.topics.put(color, Array(Red.value.toLong)): Unit): Unit
    assert(r.ui.repainted)
    assertEquals(r.quads.map(_.fill), Vector(Red.value))
    assertEquals(r.frame()().map(_.uiRan), Right(false))
    assert(!r.ui.repainted)
    r.frame()(r.ui.topics.put(color, Array(Blue.value.toLong)): Unit): Unit
    assert(r.ui.repainted)
    assertEquals(r.quads.map(_.fill), Vector(Blue.value))
  }

  test("全体を作った後の変化がないフレームでは、レイアウトを計算し直さない") {
    var shown = true
    val r = Rig.of(if shown then box(at(0, 0, 10, 10), backgroundColor := Red) else box())
    r.frame()(): Unit
    assertEquals(r.quads.length, 1)
    assertEquals(r.layout.runs, 1L)
    r.frame()(): Unit
    assertEquals(r.layout.runs, 1L, "全体を作った次のフレームで、もう一度計算しない")
    shown = false
    assertEquals(r.ui.recycleUi(), Right(()))
    r.frame()(): Unit
    assertEquals(r.layout.runs, 2L)
    assertEquals(r.quads.length, 0)
  }

  test("UI が止まっても、最後の画面を出し続ける") {
    var broken = false
    val fault = SolfegeError.UiFault(FaultKind.WasmTrap(10), "試験")
    val r = Rig(Flaky(
      DirectModule.of(box(at(0, 0, 10, 10), backgroundColor := Red)),
      call => if broken && call == "end_frame" then Some(fault) else None
    ))
    r.frame()(): Unit
    assertEquals(r.quads.length, 1)
    broken = true
    assertEquals(r.frame()(r.ui.host.resync()), Left(fault))
    assertEquals(r.quads.length, 1, "前の画面のまま")
    broken = false
    assert(r.frame()().isRight, "作り直して描き直す")
    assertEquals(r.quads.length, 1)
  }

  test("レイアウトの手間が上限を超えたら、UI の停止として扱い、前の画面を出し続ける") {
    val wide = NumTopic(0, 1)
    val r = Rig.of(box(at(0, 0, 10, 10), width <-- wide.int(0).map(_.px), backgroundColor := Red))
    var faults = List.empty[(SolfegeError, Int)]
    r.ui.host.onUiFault = (e, left) => faults ::= ((e, left))
    def put(v: Long): Unit = r.ui.topics.put(wide, Array(v)): Unit
    r.frame()(put(10)): Unit
    r.layout.tired = true
    val e = SolfegeError.UiFault(FaultKind.HostLimit, s"レイアウトの手間が上限 (${Limits().maxLayoutWork}) を超えました")
    assertEquals(r.frame()(put(20)), Left(e))
    assertEquals(faults, List((e, 2)), "再起動の回数に数える")
    assertEquals(r.quads.map(_.w), Vector(10f), "前のフレームの位置のまま")
    r.layout.tired = false
    assert(r.frame()().isRight)
    assertEquals(r.quads.map(_.w), Vector(20f))
    assertEquals(faults.length, 1)
  }

  test("1 画面に描く量が上限を超えたら、UI の停止として扱う") {
    val heavy = NumTopic(0, 1)
    val (w, h) = (2000, 1000)
    val layers = Scene.MaxCover + 2
    val r = Rig(
      DirectModule.of(box(when(heavy.bool(0))(box((0 until layers).map(_ => box(at(0, 0, w, h), backgroundColor := Red))*)))),
      HostConfig(surfaceWidth = w, surfaceHeight = h)
    )
    var faults = List.empty[SolfegeError]
    r.ui.host.onUiFault = (e, _) => faults ::= e
    assert(r.frame()().isRight)
    val e = SolfegeError.UiFault(FaultKind.HostLimit, "1 画面に描ける量を超えました")
    assertEquals(r.frame()(r.ui.topics.put(heavy, Array(1L)): Unit), Left(e))
    assertEquals(r.ui.scene.cover, (Scene.MaxCover + 1).toDouble * w * h, "超えた 1 つまで")
    assertEquals(faults, List(e))
    assert(r.frame()(r.ui.topics.put(heavy, Array(0L)): Unit).isRight, "軽い画面に戻れば続けられる")
    assertEquals(r.ui.host.health, UiHealth.Running)
  }

  test("ゲームの関数が例外を投げて抜けたフレームの変化も、画面に出る") {
    object Raised extends RuntimeException("試験") with NoStackTrace
    val level = NumTopic(0, 1)
    val said  = AppEvent[Unit](0x1001)
    val seen  = AppEvent[Unit](0x1002)
    val r = Rig.of {
      val n = level.int(0).map { v =>
        said.emit(())
        v
      }
      box(
        text(n.map("字" * _), at(0, 0, 320, 20)),
        box(at(0, 30, 10, 10), backgroundColor <-- n.map(v => Color.rgb(v))),
        children <-- n.map(k => (0 until k).toVector).split(identity)((i, _) => box(at(i, 40, 1, 1), backgroundColor := Blue, onLayout --> (_ => seen.emit(()))))
      )
    }
    var angry = false
    var placed = 0
    r.ui.host.on(said)(_ => if angry then throw Raised)
    r.ui.host.on(seen)(_ => placed += 1)
    assert(r.frame()().isRight)
    var before = 0
    for v <- List(1, 3, 300, 2, 4) do
      def check(when: String): Unit =
        assertEquals(r.letters.length, v, s"$when: $v")
        assertEquals(r.quads.map(_.fill), Color.rgb(v).value +: Vector.fill(v)(Blue.value), s"$when: $v")
      angry = true
      intercept[Raised.type](r.frame()(r.ui.topics.put(level, Array(v.toLong)): Unit))
      check("例外が抜けたフレーム")
      angry = false
      placed = 0
      assert(r.frame()().isRight)
      assert(r.frame()().isRight)
      check("その後")
      assertEquals(placed, math.max(0, v - before), "増えた要素の位置を知らせた数")
      before = v
  }

  test("UI を諦めたら、いつどう諦めたのでも、次のフレームまでにはお知らせを出す") {
    val heavy = NumTopic(0, 1)
    val once  = HostConfig(surfaceWidth = 2000, surfaceHeight = 1000, restart = RestartPolicy(maxRestarts = 0))
    def screen = box(at(0, 0, 10, 10), backgroundColor := Red, when(heavy.bool(0))(box((0 until Scene.MaxCover + 2).map(_ => box(at(0, 0, 2000, 1000), backgroundColor := Red))*)))
    var stop = ""
    def rig = Rig(Flaky(DirectModule.of(screen), call => Option.when(call == stop)(Flaky.trap())), once)
    def check(what: String)(quit: Rig => Unit): Unit =
      stop = ""
      val r = rig
      assert(r.frame()().isRight)
      assertEquals(r.quads.map(_.fill), Vector(Red.value))
      quit(r)
      stop = ""
      assertEquals(r.ui.host.health, UiHealth.Stopped, what)
      assert(r.frame()().isRight, what)
      assertEquals(r.quads.map(_.fill), Vector(0x000000cc), what)
      assert(r.letters.nonEmpty, what)
      assert(r.frame()().isRight, what)
      assert(!r.ui.repainted, s"$what: 一度出したら、そのまま")
    check("描く量が多すぎる")(r => assert(r.frame()(r.ui.topics.put(heavy, Array(1L)): Unit).isLeft))
    check("レイアウトの手間が多すぎる") { r =>
      r.layout.tired = true
      assert(r.frame()().isLeft)
      r.layout.tired = false
    }
    check("作り直しに失敗した") { r =>
      stop = "init"
      assert(r.ui.recycleUi().isLeft)
    }
    check("フレームの始めの作り直しに失敗した") { r =>
      assert(r.frame()(assertEquals(r.ui.recycleUi(), Right(()))).isRight)
      stop = "init"
      assertEquals(r.ui.beginFrame(16_000L), Right(()))
      assert(r.ui.endFrame().isRight)
    }
    check("入力の途中で止まった") { r =>
      stop = "end_frame"
      assert(r.frame()(r.ui.host.resync()).isLeft)
    }
  }

  test("描画の失敗と、呼ぶ順序の誤り") {
    val r = Rig.of(box(at(0, 0, 10, 10), backgroundColor := Red))
    r.frame()(): Unit
    assertEquals(r.ui.endFrame(), Left(SolfegeError.InvalidState("InFrame", "Idle")))
    r.gpu.refuse = Some("GPU がありません")
    assertEquals(r.ui.beginFrame(16_000L), Right(()))
    assertEquals(r.ui.endFrame(), Left(SolfegeError.GfxFailed("GPU がありません")))
    assertEquals(r.ui.draw(), Left(SolfegeError.GfxFailed("GPU がありません")))
    r.gpu.refuse = None
    assertEquals(r.ui.shutdown(), Right(()))
    assertEquals(r.gpu.calls.last, "close")
    assertEquals(r.ui.draw(), Left(SolfegeError.Shutdown))
    assertEquals(r.ui.shutdown(), Left(SolfegeError.Shutdown))
  }
