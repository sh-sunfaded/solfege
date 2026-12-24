package solfege.game

import munit.FunSuite

import solfege.host.*
import solfege.ir.*
import solfege.ui.*

class TextTest extends FunSuite:
  private val Red  = Color.rgb(0xff0000)
  private val Blue = Color.rgb(0x0000ff)
  private val cfg  = HostConfig(surfaceWidth = 320, surfaceHeight = 240, fonts = Vector("main", "sub"))
  private def at(x: Int, y: Int): Mod[NodeKind] = style(left := x.px, top := y.px)
  private def rig(v: => Element, config: HostConfig = cfg): Rig =
    val r = Rig(DirectModule.of(v), config)
    assertEquals(r.ui.setFont("main", "all".getBytes("UTF-8")), Right(()))
    r

  // 偽のフォント: ascent 0.8、descent 0.2、行間 0.25。20px なら行の高さ 25、ベースラインは上から 19 px
  test("文字は中身の大きさになり、枠の内側に、色と不透明度を付けて描く") {
    val r = rig(box(
      text("あい", at(10, 20), fontSize := 20f, textColor := Red, opacity := 0.5f, borderWidth := 3f, borderColor := Blue),
      box(at(100, 0), backgroundColor := Blue, style(width := 10.px, height := 10.px))
    ))
    assert(r.frame()().isRight)
    assertEquals(r.quads.head, Quad(10f, 20f, 46f, 31f, 0, Blue.value, 0f, 3f, 0.5f))
    assertEquals(r.letters, Vector((13f, 26f, 20f, 20f, Red.value, 0.5f), (33f, 26f, 20f, 20f, Red.value, 0.5f)))
  }

  test("幅を決めると折り返し、高さは行数で決まる") {
    val r = rig(box(text("あいうえお", at(0, 0), fontSize := 20f, borderWidth := 1f, borderColor := Red, width := 43.px)))
    r.frame()(): Unit
    assertEquals(r.letters.map(l => (l._1, l._2)), Vector((1f, 4f), (21f, 4f), (1f, 29f), (21f, 29f), (1f, 54f)))
    assertEquals(r.quads.map(q => (q.w, q.h)), Vector((43f, 77f)))
  }

  test("変わった文字だけを組み直す") {
    val n = NumTopic(0, 1)
    val r = rig(box(
      text(fmt"${n.int(0)}", at(0, 0), fontSize := 20f),
      text("変わらない", at(0, 30), fontSize := 20f)
    ))
    r.frame()(r.ui.topics.put(n, Array(12L)): Unit): Unit
    assertEquals(r.letters.length, 7)
    val shaped = r.text.shapedCount
    r.frame()(r.ui.topics.put(n, Array(345L)): Unit): Unit
    assertEquals(r.letters.length, 8)
    assertEquals(r.text.shapedCount, shaped + 1)
    // 前に出した文字列は覚えている
    r.frame()(r.ui.topics.put(n, Array(12L)): Unit): Unit
    assertEquals(r.text.shapedCount, shaped + 1)
    // 見た目だけの描き直しでは何も作らない
    assertEquals(r.gpu.calls.count(_ == "glyphs"), 2)
  }

  test("フォントを登録すると、寸法を測り直して描き直す") {
    val r = Rig(DirectModule.of(box(text("あ", at(0, 0), fontSize := 20f), text("A", at(0, 40), fontSize := 20f, font := Ui.font("sub").getOrElse(FontRef.of(0))))), cfg)
    r.frame()(): Unit
    val runs = r.layout.runs
    assertEquals(r.frame()().isRight && !r.ui.repainted, true)
    assertEquals(r.ui.setFont("main", "all".getBytes("UTF-8")), Right(()))
    r.frame()(): Unit
    assert(r.ui.repainted)
    assertEquals(r.layout.runs, runs + 1)
    assertEquals(r.fonts.runs.takeRight(2).map(_._1).toList, List(0, 0), "sub はまだないので main で代える")
    assertEquals(r.ui.setFont("sub", "ascii".getBytes("UTF-8")), Right(()))
    r.frame()(): Unit
    assertEquals(r.fonts.runs.takeRight(2).map(_._1).toList, List(0, 1))
    assertEquals(r.ui.setFont("sub", "bad".getBytes("UTF-8")), Left(SolfegeError.TextFailed("sub", "読めません")))
    assertEquals(r.ui.setFont("ない", "all".getBytes("UTF-8")), Left(SolfegeError.ConfigInvalid("fonts", "ない は登録されていません")))
    assertEquals(r.ui.shutdown(), Right(()))
    assertEquals(r.ui.setFont("main", "all".getBytes("UTF-8")), Left(SolfegeError.Shutdown))
    assert(r.fonts.closed)
  }

  test("大きい文字は、別のスレッドで作った絵が届いたフレームに差し替わる") {
    val r = rig(box(text("漢字", at(0, 0), fontSize := 96f)))
    r.frame()(): Unit
    assertEquals(r.ui.lettersPending, 2)
    assertEquals(r.letters.map(_._3), Vector(96f, 96f))
    r.frame()(): Unit
    assert(!r.ui.repainted, "できるまでは描き直さない")
    r.fonts.finish(1)
    r.frame()(): Unit
    assertEquals(r.letters.map(_._3), Vector(104f, 96f))
    r.fonts.finish()
    r.frame()(): Unit
    assertEquals((r.ui.lettersPending, r.letters.map(_._3)), (0, Vector(104f, 104f)))
    r.frame()(): Unit
    assert(!r.ui.repainted)
  }

  test("UI を諦めたら、内蔵フォントで番号を出す") {
    var broken = false
    val fault = SolfegeError.UiFault(FaultKind.WasmTrap(10), "試験")
    val r = Rig(
      Flaky(DirectModule.of(box(text("あ", at(0, 0)))), call => if broken && call == "end_frame" then Some(fault) else None),
      cfg.copy(restart = RestartPolicy(maxRestarts = 0))
    )
    assertEquals(r.ui.setFont("main", "all".getBytes("UTF-8")), Right(()))
    r.frame()(): Unit
    broken = true
    assertEquals(r.frame()(r.ui.host.resync()), Left(fault))
    assertEquals(r.ui.host.health, UiHealth.Stopped)
    val label = "UI unavailable (code 110)"
    assertEquals(r.fonts.runs.last, (solfege.text.FontEngine.Builtin, "Latn", label))
    assertEquals(r.letters.length, label.count(_ != ' '))
    assertEquals(r.quads.length, 1)
    r.frame()(): Unit
    assert(!r.ui.repainted, "同じ画面を出し続ける")
    assertEquals(r.letters.length, label.count(_ != ' '))
  }

  test("入りきらない字形があっても、残りは描いて知らせる") {
    // 32px 角の絵は 1 枚の板に 31 × 31 個、16 枚で 15,376 個。文字列 1 つは 4 KB まで、画面の幅は 16,384 px までなので 32 行に分ける
    val per = 485
    def line(i: Int) = (0 until per).map(k => Character.toString(0x4e00 + i * per + k)).mkString
    val r = rig(
      box((0 until 32).map(i => text(line(i), at(0, i * 32), fontSize := 31.5f, textWrap := TextWrap.NoWrap))*),
      cfg.copy(surfaceWidth = 16_384, surfaceHeight = 1100)
    )
    // 1 フレームに描く絵の量には上限があるので、何フレームかに分けて出る
    val first = r.frame()()
    assert(first.exists(_.needsNextFrame), first.toString)
    assert(r.ui.lettersPending > 0 && r.letters.length < 1100, r.letters.length.toString)
    val told = Iterator.continually(r.frame()()).takeWhile(_ => r.ui.lettersPending > 0).take(60).toList
    assertEquals(r.ui.lettersPending, 0)
    // 横に半端な位置の字は 1 px 広いので、ぴったりは詰まらない
    val drawn = r.letters.length
    assert(drawn > 31 * 31 * 15 && drawn <= 31 * 31 * 16, drawn.toString)
    val errors = told.flatMap(_.left.toOption).map(_.message).distinct
    assert(errors.nonEmpty && errors.forall(_.startsWith("上限を超えました: 1 画面に出せる字形の数 (")), told.toString)
  }
