package solfege.i6

import solfege.game.{Input, Solfege}
import solfege.ir.*
import solfege.kit.*
import solfege.stage.*

import Contract.*

/** ゲームを動かしながら測る、UI のフレーム時間 (SPEC §12 の 4 つの場面、C13)。 */
object Bench:
  import Check.must
  import FrameTimes.within
  import Input.*

  /** 1 つの場面で測ったもの。 */
  private final class Taken(frames: Int):
    /** すべてのフレーム。 */
    val all    = FrameTimes(frames)
    /** 値だけが変わった (または何も変わらない) フレーム。 */
    val values = FrameTimes(frames)
    /** 要素が増えたり減ったりしたフレーム。 */
    val rows   = FrameTimes(frames)
    val own    = Samples("  (ゲーム自身)", frames)
    var moved  = 0
    def add(g: Game, reshaped: Boolean): Unit =
      all.add(g.ui, g.beginNs, g.uiNs)
      (if reshaped then rows else values).add(g.ui, g.beginNs, g.uiNs)
      own.add(g.gameNs)
      if reshaped then moved += 1

  /** お知らせだけが、毎フレーム出たり消えたりする画面。毎フレーム同じものしか触らないので、wasm の GC を始めるきっかけを
    * UI の実行部が作らないと、捨てたものが何万個もたまってから 10 ms 前後止まる (SPEC §15.3)。
    */
  private def churn(ui: Solfege, frames: Int): Samples =
    val lines = Vector("影を払った。+10", "薬を使った。体力が 30 戻った", "かがり火に薪をくべた", "大きな影が現れた").map(Utf8Text.of)
    val wasm  = Samples("  wasm の計算", frames)
    var live  = Vector.empty[Message]
    for f <- 1 to frames do
      live = if f % 2 == 1 || live.size < 4 then live :+ Message(1_000_000 + f, lines(f % lines.size)) else live.tail
      must(ui.beginFrame(Hand.StepUs), "beginFrame"): Unit
      must(ui.topics.put(notices, live), "お知らせ")
      must(ui.endFrame(), "endFrame"): Unit
      wasm.add(ui.host.wasmNs)
    wasm

  def run(args: Args): Unit =
    val frames = args.int("frames", 5000)
    val warm   = math.min(1000, frames / 4)
    val stage  = Main.stage(args, 1280, 720, validate = false)
    val h      = Hand(stage, Main.open(args, 1280, 720, Main.Seed)().fold(Main.fail("起動", _), identity))
    val g      = h.game
    def step(es: Input*): Unit =
      es.foreach(g.input)
      must(g.frame(Hand.StepUs), "frame"): Unit
      stage.pass(Scenery.Night)(must(g.draw(stage.width, stage.height), "draw"))
      stage.commit()
      stage.finish() // 裏で続くラスタライズを次のフレームの計測に混ぜない

    /** act は毎フレーム、フレームの前に呼ぶ。 */
    def measure(title: String)(act: Int => Unit): Taken =
      val t    = Taken(frames)
      val tree = h.ui.host.tree
      var patches = 0L
      var f = 1
      while f <= warm + frames do
        act(f)
        val shape = tree.structureRevision
        step()
        if f == warm then patches = h.ui.host.totalPatches
        if f > warm then t.add(g, tree.structureRevision != shape)
        f += 1
      t.all.print(title, h.ui)
      println(t.own.line)
      println(f"  パッチ ${(h.ui.host.totalPatches - patches).toDouble / frames}%.1f / フレーム、要素の出入りがあったフレーム ${t.moved} / $frames")
      t

    h.settle()
    val idle = measure("変化なし (題名の画面。炎だけがゆらぐ)")(_ => ())

    h.begin()
    g.settings(Options.Crowd) = 3L
    val pilot = Pilot(g)
    pilot.wanders = false
    /** 影でいっぱいの夜を、終わらせずに続ける。 */
    def fight(f: Int): Unit =
      g.sim.hp = 50 + f % 50
      g.sim.fire = 100
      g.sim.left = 45 * 60 + f % 600
      pilot.next().foreach(g.input)
    for f <- 1 to 2500 do
      fight(f)
      h()
    val busy = measure(s"戦い (影でいっぱいの夜。名札・数字・体力が毎フレーム変わり、お知らせが出入りする)")(fight)
    // 要素の出入りがあるフレームは、wasm の GC が重なると長くなる (docs/increments の I6 の記録)
    busy.values.print("うち、値だけが変わったフレーム", h.ui)
    if busy.moved > 0 then busy.rows.print("うち、お知らせが出入りしたフレーム", h.ui)

    h(Up(0f, 0f))
    h.press(KeyCode.Escape)
    h.run(30)
    val (a, b) = (Move(640f, 271f), Move(640f, 322f)) // 「続ける」と「設定」
    h(a)
    h.run(30)
    val hover = measure("hover (休む画面のボタンの間を、毎フレーム行き来する)")(f => g.input(if f % 2 == 0 then a else b))
    val fade  = measure("transition 中 (行き来して、色がいつも変わり続けている)")(f => if f % 6 == 0 then g.input(if f % 12 == 0 then a else b))

    // 参考: 画面を開くフレーム。どれも画面の切り替わりの 1 フレームだけなので、予算とは別に見る
    def tap(k: KeyCode): Unit = step(KeyDown(k), KeyUp(k))
    def rest(): Unit = for _ <- 1 to 5 do step()
    val pause  = FrameTimes(60)
    val battle = FrameTimes(60)
    val again  = Samples("  UI の作り直しと題名の組み立て", 60)
    tap(KeyCode.Escape)
    rest()
    for _ <- 1 to 60 do
      tap(KeyCode.Escape)
      Check.quiet(g.mode == Mode.Paused, "Esc を押したフレームに休む画面が開かない")
      pause.add(h.ui, g.beginNs, g.uiNs)
      rest()
      Seq(KeyCode.Down, KeyCode.Down).foreach(tap)
      tap(KeyCode.Enter)
      step()
      Check.quiet(g.mode == Mode.Title, "「題名へ戻る」の次のフレームに題名が出ない")
      again.add(h.ui.host.lastRecoveryNs + g.uiNs)
      rest()
      tap(KeyCode.Enter)
      step()
      Check.quiet(g.mode == Mode.Playing, "「はじめる」の次のフレームに戦いの画面が出ない")
      battle.add(h.ui, g.beginNs, g.uiNs)
      rest()
    pause.print("参考: 休む画面を開くフレーム", h.ui)
    battle.print("参考: 戦いの画面を開くフレーム", h.ui)
    println(again.line)

    println(s"\n## お知らせだけが、毎フレーム出たり消えたりする (${2 * frames} フレーム)")
    val notes = churn(h.ui, 2 * frames)
    println(notes.line)

    if stage.cpuDriver then println("参考: 描画命令に頂点の計算が混ざるドライバなので、描画命令と合計のしきい値は判定しない")
    else
      within(idle.all.all, 0.05, "変化なし")
      within(hover.all.all, 0.2, "hover")
      within(fade.all.all, 0.3, "transition 中")
      within(busy.all.all, 0.8, "戦いの合計")
      within(busy.all.draw, 0.05, "戦いの描画命令")
    // SPEC §12 の内訳を、お知らせの出入りも含むすべてのフレームで判定する
    within(busy.all.wasm, 0.2, "戦いの wasm")
    within(busy.all.apply, 0.1, "戦いの検証と適用")
    within(busy.all.layout, 0.2, "戦いのレイアウト")
    within(busy.all.scene, 0.2, "戦いの Scene")
    within(busy.all.upload, 0.05, "戦いのアップロード")
    for (t, what) <- Seq(pause -> "休む画面", battle -> "戦いの画面") do
      Check.perf(t.all.max <= 10_000_000L, f"${what}を開くフレームは、制限時間の半分 (10 ms) 以内 (最大 ${t.all.max / 1e6}%.2f ms)")
    Check.perf(notes.pct(99.9) <= 1_000_000L, f"お知らせが出入りし続けても、wasm の GC で長く止まらない ≤1ms (p99.9 ${notes.pct(99.9) / 1e6}%.4f ms)")

    g.close()
    stage.close()
