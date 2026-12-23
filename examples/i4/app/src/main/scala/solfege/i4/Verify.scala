package solfege.i4

import scala.util.Random

import solfege.game.*
import solfege.gfx.ImageData
import solfege.host.*
import solfege.ir.*
import solfege.kit.*
import solfege.stage.*

/** 本物の wasm と描画で、入力が画素になるまでを通して確かめる。規則の細かい所は `solfege-game` の単体テストが見る。 */
object Verify:
  import Check.{must, section}
  import Input.*

  // examples/i4/ui の色
  private val Face = 0x3c4a64
  private val Over = 0x5474b0
  private val Low  = 0x28324a

  def run(wasm: Array[Byte], fonts: Fonts, args: Args): Unit =
    val stage  = Main.openStage(args, validate = true)
    val golden = Golden.of(args, "i4", stage.backend)
    println(golden.rule)
    val p = Play(Screen(stage, Main.start(wasm, fonts)))
    p.s.show(1)
    p.rest(): Unit
    mouse(p, golden)
    keyboard(p, golden)
    wheel(p, golden)
    must(p.ui.shutdown(), "shutdown")
    stage.noProblems("店")
    stuck(stage, wasm, fonts)
    session(stage, wasm, fonts, args.int("frames", 1500))
    stage.noProblems("全体")
    stage.close()

  /** 動きが止まるまで待ってから、ゴールデン画像と比べる。 */
  private def shot(p: Play, golden: Golden, name: String): ImageData =
    p.rest(): Unit
    val im = p.s.stage.read()
    golden(name, im)
    im

  /** 範囲 (左, 上, 幅, 高さ) の中で違う画素の数。 */
  private def changed(a: ImageData, b: ImageData, x: Int, y: Int, w: Int, h: Int): Int =
    (for j <- y until y + h; i <- x until x + w if Pixel.at(a, i, j) != Pixel.at(b, i, j) yield 1).sum

  // ---- マウス ----
  private def mouse(p: Play, golden: Golden): Unit =
    section("マウス: 入力 → イベント → 差分 → 描画")
    def look() = p.s.stage.read()
    def face(im: ImageData) = Pixel.at(im, 560, 152) // 「＋」のボタンの地
    // 120 ms の easeOutCubic の、t ms での割合
    def ease(ms: Double) = 1 - math.pow(1 - ms / 120, 3)
    val start = shot(p, golden, "start")
    Check(face(start) == Face, "ボタンの地の色")

    val on = p(Move(560f, 152f))
    Check(on == List(true) && !p.last.uiRan && p.last.needsNextFrame, "載せただけでは wasm を呼ばない")
    val first = face(look())
    Check(Pixel.near(first, Pixel.mix(Over, Face, ease(16.667)), 1), f"載せたフレームから色が変わり始める ($first%06x)")
    p.frame()(43_333L): Unit
    val half = face(look())
    Check(Pixel.near(half, Pixel.mix(Over, Face, ease(60)), 1), f"途中の色は計算どおり (60 ms で $half%06x)")
    val frames = p.rest()
    Check(face(shot(p, golden, "hover")) == Over, s"あと $frames フレームで載せた色になって止まる")
    Check(!p.last.uiRan && !p.ui.repainted, "止まったら、UI も場面の組み立ても動かない")

    p(Down(560f, 152f)): Unit
    val pressed = shot(p, golden, "pressed")
    Check(face(pressed) == Low, "押している間の色")
    val up = p(Up(560f, 152f))
    val after = look()
    Check(up == List(true) && p.last.uiRan && p.last.patches > 0, s"離すとクリックが wasm に届き、差分が ${p.last.patches} 個戻る")
    Check(changed(pressed, after, 480, 150, 64, 36) > 0 && changed(pressed, after, 416, 212, 192, 24) > 0, "同じフレームで、個数と合計の字が描き変わる")
    Check(changed(pressed, after, 0, 0, 400, 480) == 0, "関係のない所は 1 画素も変わらない")
    for _ <- 1 to 3 do p.click(560, 152): Unit

    section("マウス: 確認の窓とゲームへの注文")
    p.click(512, 274): Unit
    val open = look()
    Check(Pixel.near(Pixel.at(open, 100, 440), Pixel.mix(0, Pixel.background, 0.6), 1), "「買う」を押したフレームのうちに窓が開き、後ろが暗くなる")
    Check(p(Move(300f, 440f), Wheel(300f, 440f, 0f, 1f), Down(560f, 152f), Up(560f, 152f)).forall(identity), "窓が開いている間は、どこを触ってもゲームには渡らない")
    Check(p.orders.isEmpty && changed(open, look(), 400, 68, 224, 70) == 0, "窓の後ろのボタンは動かない")
    p.click(250, 266): Unit
    Check(p.orders == Vector((0, 5)) && p.gold == 460, s"「はい」を押したフレームのうちに、注文がゲームに届く (${p.orders.mkString}、所持金 ${p.gold})")
    Check(Pixel.at(look(), 100, 440) == Pixel.background, "窓は同じフレームで閉じる")
    val told = p()
    Check(told.isEmpty && p.last.uiRan && changed(open, look(), 408, 20, 200, 28) > 0, "次のフレームで、減った所持金が画面に出る")
    shot(p, golden, "thanks"): Unit

    section("マウス: ゲームに渡る入力")
    Check(p(Move(200f, 440f), Down(200f, 440f), Up(200f, 440f), Wheel(200f, 440f, 0f, 1f)).forall(!_), "UI のない所の入力はすべてゲームのもの")
    Check(p(Move(200f, 20f), Down(200f, 20f), Up(200f, 20f)).forall(identity), "板の上は、ボタンがなくても渡さない")
    Check(p.click(512, 330).forall(identity) && !p.last.uiRan, "使えないボタンは反応せず、ゲームにも渡さない")
    Check(p(Down(200f, 440f), Move(560f, 152f)) == List(false, false), "ゲームが始めたドラッグは、ボタンの上を通ってもゲームのもの")
    p.rest(): Unit
    Check(face(look()) == Face, "その間、ボタンの色は変わらない")
    Check(p(Up(560f, 152f)) == List(false), "離すのもゲームが受け取る")
    p.s.stage.noProblems("マウス")

  // ---- キーボード ----
  private def keyboard(p: Play, golden: Golden): Unit =
    section("キーボード")
    def name(im: ImageData, other: ImageData) = changed(im, other, 416, 84, 192, 36)
    p(Move(630f, 470f)): Unit
    val calm = shot(p, golden, "bought")
    Check(p.press(KeyCode.Enter) == List(false, false), "マウスで押しただけのフォーカスは、Enter をゲームから奪わない")
    Check(p.press(KeyCode.Tab) == List(true, true) && !p.last.uiRan, "Tab では wasm を呼ばない")
    for _ <- 1 to 3 do p.press(KeyCode.Down): Unit
    val ring = shot(p, golden, "focus")
    Check(name(calm, ring) == 0, "枠を動かしただけでは選ばない")
    p.press(KeyCode.Enter): Unit
    Check(name(calm, p.s.stage.read()) > 0, "Enter で選ぶ")
    Check(p.press(KeyCode.Escape) == List(true, true) && p.press(KeyCode.Enter) == List(false, false), "Esc で枠を消すと、Enter はゲームのものに戻る")
    // 木の順で最後の、押せるボタン
    p.press(KeyCode.Tab, Mods.Shift): Unit
    p.rest(): Unit
    val ready = p.s.stage.read()
    p.press(KeyCode.Enter): Unit
    shot(p, golden, "dialog"): Unit
    Check(dialog(p), "Shift+Tab で「買う」へ移り、Enter で窓が開く")
    p.press(KeyCode.Right): Unit
    p.press(KeyCode.Enter): Unit
    p.rest(): Unit
    Check(p.orders.length == 1 && changed(ready, p.s.stage.read(), 0, 0, Main.Width, Main.Height) == 0, "方向キーで「いいえ」へ移って Enter を押すと、枠も含めて元の画面に戻る")
    p.press(KeyCode.Enter): Unit
    p.press(KeyCode.Escape): Unit
    Check(!dialog(p), "Esc でも閉じる")
    p.press(KeyCode.Enter): Unit
    p.press(KeyCode.Enter): Unit
    Check(p.orders.lift(1).contains((3, 1)) && p.gold == 445, s"キーボードだけで買える (${p.orders.mkString}、所持金 ${p.gold})")
    p.press(KeyCode.Escape): Unit
    p.rest(): Unit
    p.s.stage.noProblems("キーボード")

  private def dialog(p: Play): Boolean = Pixel.at(p.s.stage.read(), 100, 440) != Pixel.background

  // ---- ホイール ----
  private def wheel(p: Play, golden: Golden): Unit =
    section("ホイール")
    p(Move(200f, 200f)): Unit
    p.rest(): Unit
    val before = p.s.stage.read()
    Check(p(Wheel(200f, 200f, 0f, -3f)) == List(true) && !p.last.uiRan, "スクロールでは wasm を呼ばない")
    val moved = changed(before, p.s.stage.read(), 32, 80, 336, 276)
    val n = p.rest()
    val im = shot(p, golden, "scrolled")
    Check(moved > 0 && n > 5, s"回したフレームから動き始め、あと $n フレームかけて止まる")
    Check(Pixel.at(im, 180, 200) == Over, "ポインタを動かさなくても、下に来た行の色が変わる")
    p(Down(200f, 200f), Up(200f, 200f)): Unit
    Check(changed(im, p.s.stage.read(), 416, 84, 192, 36) > 0, "その行を押すと選べる")
    p(Wheel(200f, 200f, 0f, -100f)): Unit
    p.rest(): Unit
    val end = p.s.stage.read()
    Check(p(Wheel(200f, 200f, 0f, -1f)) == List(true), "端まで来ても、板の上のホイールはゲームに渡さない")
    p.rest(): Unit
    Check(changed(end, p.s.stage.read(), 0, 0, Main.Width, Main.Height) == 0, "端より先へは動かない")
    p.s.stage.noProblems("ホイール")

  // ---- 操作の途中で止まる ----
  private def stuck(stage: Stage, wasm: Array[Byte], fonts: Fonts): Unit =
    section("押したら無限ループに入るボタン")
    val p = Play(Screen(stage, Main.start(wasm, fonts, Main.config.copy(restart = RestartPolicy(backoffMs = Vector(100L))))))
    var faults = Vector.empty[SolfegeError]
    p.ui.host.onUiFault = (e, _) => faults = faults :+ e
    p.s.show(6)
    p.rest(): Unit
    p.click(280, 42): Unit
    p(Move(100f, 42f)): Unit
    p.rest(): Unit
    val before = stage.read()
    val t0 = Clock.nowNs()
    val used = p(Down(100f, 42f), Up(100f, 42f), Down(280f, 42f), Up(280f, 42f))
    val ms = (Clock.nowNs() - t0) / 1e6
    Check(faults.length == 1 && faults.forall { case SolfegeError.UiFault(FaultKind.WasmTrap(c), _) => FaultKind.codeName(c) == "INTERRUPT"; case _ => false }, s"制限時間で止まる (${faults.map(_.message.linesIterator.next()).mkString})")
    Check(used == List(true, true, false, false), "押したのと離したのは UI、その後の入力はゲームのもの")
    Check.perf(ms <= 60, f"ゲームのフレームは続く (このフレームは $ms%.1f ms、制限時間は 20 ms)")
    p(): Unit
    val held = stage.read()
    Check(changed(before, held, 200, 0, 440, 480) == 0, "止まっている間も、最後の画面が残る")
    Thread.sleep(120)
    p.rest(): Unit
    Check(p.ui.host.health == UiHealth.Running && p.ui.host.instanceGen == 2, "待ち時間の後、新しい UI になる")
    val fresh = stage.read()
    Check(p.click(280, 42) == List(true, true, true) && changed(fresh, stage.read(), 380, 30, 100, 24) > 0, "ボタンがまた効く")
    must(p.ui.shutdown(), "shutdown")

  // ---- でたらめな操作 ----
  private def session(stage: Stage, wasm: Array[Byte], fonts: Fonts, frames: Int): Unit =
    section(s"でたらめな操作 $frames フレームを 2 回")
    val keys = Vector(KeyCode.Tab, KeyCode.Tab, KeyCode.Enter, KeyCode.Space, KeyCode.Escape, KeyCode.Left, KeyCode.Right, KeyCode.Up, KeyCode.Down)
    // ＋、−、買う、はい、いいえ、一覧の行
    val spots = Vector((576, 168), (576, 168), (448, 168), (512, 274), (250, 266), (390, 266)) ++ (0 until 6).map(i => (200, 100 + i * 44))
    def act(rnd: Random): Seq[Input] =
      // 3 回に 2 回はボタンの上
      val (x, y) = rnd.nextInt(3) match
        case 0 => (rnd.nextInt(Main.Width).toFloat, rnd.nextInt(Main.Height).toFloat)
        case _ =>
          val (a, b) = spots(rnd.nextInt(spots.length))
          (a.toFloat, b.toFloat)
      rnd.nextInt(20) match
        case 0                 => List(Leave)
        case 1 | 2             => List(Wheel(x, y, 0f, rnd.nextInt(7).toFloat - 3f, WheelUnit.values(rnd.nextInt(3))))
        case 3 | 4 | 5         => List(KeyDown(keys(rnd.nextInt(keys.length)), mods = if rnd.nextInt(4) == 0 then Mods.Shift else Mods.none))
        case 6 | 7             => List(KeyUp(keys(rnd.nextInt(keys.length))))
        case 8 | 9             => List(Down(x, y))
        case 10 | 11           => List(Up(x, y))
        case 12 | 13 | 14 | 15 => List(Move(x, y), Down(x, y), Up(x, y))
        case _                 => List(Move(x, y))
    def once(): (Long, Vector[(Int, Int)], ImageData) =
      val rnd = Random(4)
      val p = Play(Screen(stage, Main.start(wasm, fonts)))
      var faults = 0
      p.ui.host.onUiFault = (_, _) => faults += 1
      p.ui.host.onReport = r => Check(false, s"UI からの報告: $r")
      p.gold = 1_000_000L
      p.s.show(1)
      p.rest(): Unit
      var sum = 0L
      for f <- 1 to frames do
        p.frame(Seq.fill(rnd.nextInt(5))(act(rnd)).flatten*)(rnd.nextInt(40_000).toLong): Unit
        sum = sum * 31 + picture(p.ui)
        if f % 100 == 0 then
          // 全量から組み直しても、同じ絵になる
          p.frame()(0L): Unit
          val a = picture(p.ui)
          p.ui.host.resync()
          p.frame()(0L): Unit
          Check.quiet(p.last.snapshot && picture(p.ui) == a, s"$f フレーム目: 差分を当て続けた画面が、全量を取り直した画面と違う")
      p.rest(): Unit
      Check(faults == 0, s"UI は一度も止まらない (注文 ${p.orders.length} 件)")
      val im = stage.read()
      must(p.ui.shutdown(), "shutdown")
      (sum, p.orders, im)
    val (a, bought, im) = once()
    val (b, again, im2) = once()
    Check(bought.length >= frames / 100, "でたらめでも買い物は成立する")
    Check(a == b && bought == again && Diff.of(im, im2, 0).pixels == 0, f"同じ操作なら、どのフレームも同じ場面になる ($a%016x)")

  /** 場面の中身をまとめた値。 */
  private def picture(ui: Solfege): Long =
    val sc = ui.scene
    var h  = 17L
    def add(v: Int): Unit = h = h * 0x100000001b3L ^ v
    var i = 0
    while i < sc.batchCount * solfege.gfx.Scene.BatchWords do
      add(sc.batches(i))
      i += 1
    i = 0
    while i < sc.count do
      val (x, y, w, z) = sc.rectAt(i)
      List(x, y, w, z).foreach(v => add(java.lang.Float.floatToRawIntBits(v)))
      add(sc.fillAt(i))
      add(sc.borderAt(i))
      (0 until 6).foreach(k => add(java.lang.Float.floatToRawIntBits(sc.paramAt(i, k))))
      i += 1
    h
