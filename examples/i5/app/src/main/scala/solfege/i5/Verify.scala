package solfege.i5

import scala.util.Random

import solfege.game.*
import solfege.gfx.ImageData
import solfege.host.{SolfegeError, UiHealth}
import solfege.ir.*
import solfege.kit.*
import solfege.stage.*

/** フレックスボックスで並べた画面と基本ウィジェットを、本物の wasm と描画を通して確かめる。計算の細かい所は答案 (`Cases`) と `Same` が見る。 */
object Verify:
  import Check.{must, section}
  import Input.*
  import Pixel.changed

  def run(wasm: Array[Byte], fonts: Fonts, args: Args): Unit =
    val stage  = Main.openStage(args, validate = true)
    val golden = Golden.of(args, "i5", stage.backend)
    println(golden.rule)
    val p = Game(Screen(stage, Main.start(wasm, fonts, args)))
    pages(p, golden)
    mouse(p, golden)
    keyboard(p, golden)
    resize(p, golden)
    broken(p)
    must(p.ui.shutdown(), "shutdown")
    stage.noProblems("画面と操作")
    val (seed, steps) = (args.int("seed", 5), args.int("frames", 600))
    def start() = Game(Screen(stage, Main.start(wasm, fonts, args)))
    same(start(), start(), "でたらめな木", seed, steps)(world)
    same(start(), start(), "設定の画面をでたらめに操作する", seed, steps)(options)
    stage.noProblems("差分と全量")
    stage.close()

  // ---- 見た目 ----
  private def pages(p: Game, golden: Golden): Unit =
    section("フレックスボックスで並べた画面")
    // HP はばらばらに、名前の色は同じに
    must(p.ui.topics.put(Main.units, Array.tabulate(60)(k => List((k * 53 % 100).toLong, 100L, 0xf0c850ffL)(k % 3))), "put")
    for (name, scene) <- Seq("flex" -> 2, "hud" -> 4, "talk" -> 3) do
      p.s.show(scene)
      p.shot(golden, name): Unit
    p(Move(200f, 200f), Wheel(200f, 200f, 0f, -100f)): Unit
    p.shot(golden, "talk-end"): Unit
    p(): Unit
    Check(!p.last.uiRan && !p.ui.repainted, "止まったら、UI も場面の組み立ても動かない")

  // ---- ウィジェット ----
  // 設定の画面の、全体の音量のつまみ。溝は x = 153〜535 で、つまみの中心は、その両端から 8 px ずつ内側を動く
  private def knob(v: Double): Int = (161 + 366 * v).round.toInt
  private val VolumeY = 166
  private val White   = 0xffffff
  private val Accent  = 0x3c9c70
  private val Line    = 0x50607c

  private def mouse(p: Game, golden: Golden): Unit =
    section("ウィジェット: マウス")
    p(Move(630f, 470f)): Unit
    p.s.show(1)
    val start = p.shot(golden, "settings")
    def track(im: ImageData, v: Double) =
      Pixel.at(im, knob(v), VolumeY) == White && Pixel.at(im, knob(v) - 12, VolumeY) == Accent && Pixel.at(im, knob(v) + 12, VolumeY) == Line
    Check(track(start, 0.6), "つまみは、ゲームが持つ音量 60 の所にある")

    val y = VolumeY.toFloat
    Check(p(Down(knob(0.6).toFloat, y), Move(knob(0.38).toFloat, y)) == List(true, true) && p.volume == 40, s"引くと、刻みに乗った値がゲームに届く (${p.volume})")
    p(): Unit
    Check(track(p.look(), 0.4), "次のフレームで、つまみがゲームの値の所へ動く")
    p(Move(630f, 5f)): Unit
    Check(p.volume == 100, "溝の外へ出ても、離すまで追いかける")
    p(Up(630f, 5f)): Unit
    p(Move(knob(0.2).toFloat, y)): Unit
    Check(p.volume == 100, "離した後は動かない")
    p.volume = 40
    p.rest(): Unit
    Check(track(p.look(), 0.4), "ゲームが値を変えると、つまみも動く")
    p.willing = false
    p.click(knob(0.2), VolumeY): Unit
    p.rest(): Unit
    Check(track(p.look(), 0.4), "ゲームが認めなければ、つまみは動かない")
    p.willing = true

    val before = p.look()
    p.click(430, 277): Unit // 「モノラルで鳴らす」の文字の上
    p.rest(): Unit
    Check(Pixel.at(p.look(), 319, 277) == Accent, "チェックボックスは、文字を押しても入る")
    Check(changed(before, p.look(), 386, 415, 98, 41) > 0, "既定と違うと「元に戻す」が押せるようになる")
    p.click(430, 435): Unit
    p.rest(): Unit
    Check(changed(before, p.look(), 24, 220, 592, 260) == 0, "「元に戻す」で、入る前の画面に戻る")

    p.click(108, 102): Unit
    p.shot(golden, "settings-video"): Unit
    p.click(100, 164): Unit
    Check(p.full, "全画面にしたいことがゲームに届く")
    p.click(174, 102): Unit
    p.shot(golden, "settings-keys"): Unit
    p.click(48, 102): Unit
    p.click(556, 435): Unit
    p.shot(golden, "dialog"): Unit
    p.click(200, 435): Unit
    Check(p.saves == 0 && dialog(p), "窓の外を押しても閉じない")
    p.click(240, 280): Unit
    Check(p.saves == 1 && !dialog(p), "「はい」で、決めたことがゲームに届いて閉じる")
    p.s.stage.noProblems("マウス")

  /** 窓が出ていると、後ろが暗くなる。 */
  private def dialog(p: Game): Boolean = Pixel.at(p.look(), 5, 5) != Pixel.background

  private def keyboard(p: Game, golden: Golden): Unit =
    section("ウィジェット: キーボード")
    p(Move(630f, 470f)): Unit
    p.volume = 50
    p.rest(): Unit
    // 閉じる → 音 → 画面 → 操作 → 全体の音量
    for _ <- 1 to 5 do p.press(KeyCode.Tab): Unit
    p.press(KeyCode.Right): Unit
    p(): Unit // ゲームが持つ値は、変わったことが届いてから次を数える
    p.press(KeyCode.Right): Unit
    Check(p.volume == 60, s"つまみに移って右を 2 回で、2 刻み増える (${p.volume})")
    p.shot(golden, "slider-focus"): Unit
    p.press(KeyCode.End): Unit
    Check(p.volume == 100, "End で最大になる")
    p(): Unit
    p.press(KeyCode.Down): Unit
    p.press(KeyCode.Left): Unit
    Check(p.volume == 100, "下で次のつまみへ移り、左右はそちらに効く")
    p.press(KeyCode.Up): Unit
    p.press(KeyCode.Home): Unit
    Check(p.volume == 0, "上で戻って、Home で最小になる")
    p.press(KeyCode.Up): Unit
    val before = p.look()
    p.press(KeyCode.Enter): Unit
    p.rest(): Unit
    Check(changed(before, p.look(), 41, 150, 550, 40) > 0, "上でいちばん近い見出し「操作」へ移り、Enter で中身が切り替わる")
    p.press(KeyCode.Left): Unit
    p.press(KeyCode.Left): Unit
    p.press(KeyCode.Enter): Unit
    // 音 → 閉じる → 決定
    p.press(KeyCode.Tab, Mods.Shift): Unit
    p.press(KeyCode.Tab, Mods.Shift): Unit
    p.press(KeyCode.Enter): Unit
    Check(dialog(p), "左 2 回で「音」へ戻し、Shift+Tab で「決定」へ回って Enter を押すと、窓が開く")
    p.press(KeyCode.Escape): Unit
    Check(!dialog(p) && p.saves == 1, "Esc で、何も決めずに閉じる")
    p.press(KeyCode.Enter): Unit
    p.press(KeyCode.Enter): Unit
    Check(!dialog(p) && p.saves == 2, "閉じると「決定」に戻るので、Enter 2 回で決められる")
    p.press(KeyCode.Escape): Unit
    p.volume = 60
    p.rest(): Unit
    p.s.stage.noProblems("キーボード")

  // ---- 面の大きさ ----
  private def resize(p: Game, golden: Golden): Unit =
    section("UI の面の大きさを変える")
    p(Move(630f, 470f)): Unit
    p.rest(): Unit
    val before = p.picture
    must(p.ui.resize(400, 440), "resize")
    // 描く先の大きさは変わらないので、絵は引き伸ばされる
    p.shot(golden, "settings-narrow"): Unit
    Check(p.picture != before, "幅に合わせて並び直す")
    p(Wheel(200f, 300f, 0f, -3f)): Unit
    p.shot(golden, "settings-narrow-end"): Unit
    must(p.ui.resize(Main.Width, Main.Height), "resize")
    p.rest(): Unit
    Check(p.picture == before, "戻すと、元と同じ画面になる")

  // ---- 計算できない画面 ----
  private def broken(p: Game): Unit =
    section("位置を計算できない画面")
    p.s.show(3)
    p.rest(): Unit
    val good = p.picture
    p.s.show(7)
    p.s.frame()() match
      case Left(e @ SolfegeError.LayoutFailed(_)) => Check(true, s"そのフレームで理由が返る (${e.message})")
      case r                                      => Check(false, s"そのフレームで理由が返る ($r)")
    Check((1 to 3).forall(_ => p.s.frame()().isRight) && p.ui.host.health == UiHealth.Running, "UI もゲームのフレームも続く (変化がなければ、計算し直しも知らせもしない)")
    p.s.show(3)
    p.rest(): Unit
    Check(p.picture == good, "計算できる画面に替えると、元と同じに戻る")

  // ---- 差分 = 全量 ----
  /** 同じことをする 2 つの UI。片方は差分だけで追いかけ、もう片方は毎フレーム全量を取り直す。どのフレームでも同じ画面になること。 */
  private def same(a: Game, b: Game, title: String, seed: Int, frames: Int)(act: (Random, Game) => Seq[Input]): Unit =
    section(s"$title: 差分を当て続けた画面 = 毎フレーム全量から作り直した画面")
    for g <- Seq(a, b) do
      g.ui.host.onUiFault = (e, _) => Check(false, s"UI が止まった: ${e.message}")
      g.ui.host.onReport = r => Check(false, s"UI からの報告: $r")
    val (ra, rb) = (Random(seed), Random(seed))
    var bad   = Option.empty[String]
    var nodes = 0L
    var edits = 0L
    var kinds = Set.empty[Long]
    var f = 0
    while f < frames && bad.isEmpty do
      val dt = ra.nextInt(40_000).toLong
      rb.nextInt(40_000): Unit
      a.frame(act(ra, a)*)(dt): Unit
      b.ui.host.resync()
      b.frame(act(rb, b)*)(dt): Unit
      nodes += a.ui.host.tree.nodeCount
      edits += a.last.patches
      kinds += a.picture
      if a.last.snapshot && f > 0 then bad = Some("差分の側が全量を取り直した")
      if !b.last.snapshot then bad = Some("全量の側が全量を取り直していない")
      if a.ui.host.tree.dump() != b.ui.host.tree.dump() then bad = Some("木が違う")
      else if a.picture != b.picture then bad = Some("木は同じで、場面が違う")
      bad = bad.map(w => s"$f フレーム目: $w")
      f += 1
    bad.foreach { w =>
      println(w)
      for (g, name) <- Seq(a -> "delta", b -> "full") do
        Io.write(s"out/i5/same-$seed-$name.txt", (g.ui.host.tree.dump() +: g.shapes).mkString("\n").getBytes("UTF-8"))
    }
    Check(bad.isEmpty, s"種 $seed: $f フレームとも、木も場面も同じ (場面は ${kinds.size} 通り、延べ $nodes ノード、差分は合わせて $edits 個)")
    Check(kinds.size > frames / 3, "場面はよく変わっている")
    for g <- Seq(a, b) do must(g.ui.shutdown(), "shutdown")

  /** 種を 1〜3 個変え、ときどきポインタを動かす。 */
  private def world(rnd: Random, g: Game): Seq[Input] =
    g.s.show(5)
    for _ <- 0 to rnd.nextInt(3) do g.seeds(rnd.nextInt(8)) = rnd.nextLong()
    val (x, y) = (rnd.nextInt(Main.Width).toFloat, rnd.nextInt(Main.Height).toFloat)
    rnd.nextInt(6) match
      case 0 => Seq(Move(x, y))
      case 1 => Seq(Wheel(x, y, 0f, rnd.nextInt(5) - 2f))
      case 2 => Seq(Move(x, y), Down(x, y), Up(x, y))
      case 3 => Seq(KeyDown(KeyCode.Tab), KeyUp(KeyCode.Tab))
      case _ => Seq()

  /** 押せそうな所を多めに、でたらめに触る。 */
  private def options(rnd: Random, g: Game): Seq[Input] =
    g.s.show(1)
    if rnd.nextInt(40) == 0 then must(g.ui.resize(400 + rnd.nextInt(3) * 120, 360 + rnd.nextInt(3) * 60), "resize")
    val keys  = Vector(KeyCode.Tab, KeyCode.Tab, KeyCode.Enter, KeyCode.Space, KeyCode.Escape, KeyCode.Left, KeyCode.Right, KeyCode.Up, KeyCode.Down, KeyCode.Home, KeyCode.End)
    val spots = Vector((48, 102), (108, 102), (174, 102), (556, 435), (430, 435), (240, 280), (400, 280), (51, 277), (319, 277), (100, 164))
    val (x, y) = rnd.nextInt(4) match
      case 0 => (rnd.nextInt(Main.Width), rnd.nextInt(Main.Height))
      case 1 => (153 + rnd.nextInt(382), VolumeY + 37 * rnd.nextInt(3))
      case _ => spots(rnd.nextInt(spots.length))
    val (px, py) = (x.toFloat, y.toFloat)
    rnd.nextInt(10) match
      case 0 | 1 => Seq(KeyDown(keys(rnd.nextInt(keys.length)), mods = if rnd.nextInt(4) == 0 then Mods.Shift else Mods.none))
      case 2     => Seq(Down(px, py))
      case 3     => Seq(Up(px, py))
      case 4 | 5 => Seq(Move(px, py))
      case 6     => Seq(Leave)
      case _     => Seq(Move(px, py), Down(px, py), Up(px, py))
