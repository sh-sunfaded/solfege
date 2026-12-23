package solfege.i6

import solfege.game.*
import solfege.host.*
import solfege.ir.*
import solfege.kit.*
import solfege.stage.*

import Contract.*

/** 台本どおりに遊んで、画面と、入力の振り分けと、ゲームと UI のつながりを確かめる。 */
object Verify:
  import Check.section
  import Input.*

  private val W = KeyCode.char('W')
  private val D = KeyCode.char('D')
  private val E = KeyCode.char('E')

  def run(args: Args): Unit =
    val stage  = Main.stage(args, Main.Width, Main.Height, validate = true)
    val golden = Golden.of(args, "i6", stage.backend)
    println(golden.rule)
    val h = Hand(stage, Main.open(args, Main.Width, Main.Height, Main.Seed)().fold(Main.fail("起動", _), identity))
    Check(h.ui.host.loadedBy == LoadPath.Precompiled, "実行ファイルに入れた .cwasm が、照合を通って動く")
    title(h, golden)
    battle(h, golden)
    talk(h, golden)
    rest(h, golden)
    end(h, golden)
    Check(h.troubles.isEmpty, s"UI は一度も止まらず、例外も出していない ${h.troubles.headOption.getOrElse("")}")
    h.game.close()
    stage.noProblems("台本")
    stopped(stage, args)
    stage.noProblems("止まる UI")
    stage.close()

  /** 押して離したあと、ゲームと UI が 1 フレームのうちに切り替わること。 */
  private def together(h: Hand, x: Int, y: Int, to: Mode, what: String): Unit =
    val from = h.game.mode
    h(Move(x.toFloat, y.toFloat), Down(x.toFloat, y.toFloat))
    h(Up(x.toFloat, y.toFloat))
    val waiting = h.game.mode == from && Hand.screen(h.ui) == from
    h()
    Check(waiting && h.game.mode == to && Hand.screen(h.ui) == to, s"$what: 次のフレームで、ゲームと UI がそろって変わる")

  // ---- 題名 ----
  private def title(h: Hand, golden: Golden): Unit =
    section("題名")
    h.settle()
    h.run(Main.TitleFrames)
    golden("title", h.look())
    h()
    Check(h.last.exists(!_.uiRan) && !h.ui.repainted, "炎がゆらいでいる間、UI は何も計算しない")
    val before = h.look()
    h(Move(196f, 318f))
    val quiet = (1 to 15).forall { _ =>
      h()
      h.last.exists(!_.uiRan)
    }
    Check(quiet && Pixel.changed(before, h.look(), 90, 300, 40, 36) > 0, "マウスを乗せると色が変わる。wasm は呼ばない")
    together(h, 196, 318, Mode.Playing, "「はじめる」")

  // ---- 戦い ----
  private def battle(h: Hand, golden: Golden): Unit =
    section("戦い: 入力の振り分け")
    val sim = h.game.sim
    h(KeyDown(D))
    h.run(29)
    h(KeyUp(D))
    val x = sim.x
    Check(math.abs(x - 881f) < 0.01f, s"D を 30 フレーム押すと、30 歩だけ右へ歩く ($x)")
    h.run(10)
    Check(sim.x == x, "離すと止まる")

    /** 押している間に投げた玉の数。 */
    def thrown(px: Float, py: Float): Int =
      sim.balls.each(i => sim.balls.kind(i) = 0)
      h(Move(px, py), Down(px, py))
      h.run(20)
      val n = sim.balls.count
      h(Up(px, py))
      h.run(12)
      Check.quiet(sim.balls.count == n, "離した後も投げている")
      n
    Check(thrown(600f, 330f) == 2, "森を押している間、玉を投げ続ける")
    val yomogi = Story.people(0)
    Check(thrown(yomogi.x - h.game.viewX, yomogi.y - 42f - h.game.viewY) == 2, "名札の上を押しても、ゲームに届く")
    Check(thrown(100f, 60f) == 0, "体力の枠の上を押しても、玉は飛ばない")

    sim.hp = 40
    h(Move(745f, 487f), Down(745f, 487f))
    h(Up(745f, 487f))
    val waiting = sim.hp == 40 && h.shows("HP 40 / 100") && h.shows("× 3")
    h()
    Check(waiting && sim.hp == 75 && sim.potions == 2 && h.shows("HP 75 / 100") && h.shows("× 2"),
      s"「薬」のボタン: 次のフレームで薬を飲み、体力と残りの表示もそのフレームで変わる (HP ${sim.hp}、残り ${sim.potions})")
    Check(sim.balls.count == 0, "ボタンを押しても、玉は飛ばない")
    h.press(KeyCode.char('1'))
    Check(sim.hp == 100 && sim.potions == 1, "1 のキーでも飲める")
    h.press(KeyCode.char('1'))
    Check(sim.potions == 1, "元気なら減らない")
    h.press(KeyCode.Space)
    Check(sim.burst > 0 && sim.charge < 10, "Space で「はらい火」が広がる")
    h.run(Sim.BurstSteps)
    h.click(881, 487)
    Check(sim.burst == 0 && sim.balls.count == 0, "たまるまでは、ボタンを押しても何も起きず、ゲームにも届かない")

    section("戦い: 見た目")
    h.game.settings(Options.Crowd) = 3L
    val pilot = Pilot(h.game)
    pilot.wanders = false
    // 影と数字がたくさん出ている所まで進める
    var n = 0
    while n < 3000 && (n < 1500 || sim.foes.count < 8 || sim.hits.count < 3) do
      h(pilot.next()*)
      n += 1
    println(s"$n フレーム遊んだ: 影 ${sim.foes.count}、数字 ${sim.hits.count}、はらった影 ${sim.slain}、HP ${sim.hp}")
    golden("battle", h.look())
    Check(h.shows(s"${sim.score} 点") && h.shows(s"HP ${sim.hp} / 100") && h.shows(s"${sim.fire}%"), s"得点・体力・かがり火の表示がゲームと同じ (${sim.score} 点)")
    h.game.settings(Options.Crowd) = 1L

  // ---- 話 ----
  /** キーで歩いて、そばまで行く。 */
  private def walk(h: Hand, x: Float, y: Float): Unit =
    val sim = h.game.sim
    var left = 2000
    def go(k: KeyCode, more: => Boolean): Unit =
      if more then
        h(KeyDown(k))
        while more && left > 0 do
          sim.hp = Sim.MaxHp
          left -= 1
          h()
        h(KeyUp(k))
    go(KeyCode.Right, sim.x < x - 3f)
    go(KeyCode.Left, sim.x > x + 3f)
    go(KeyCode.Down, sim.y < y - 3f)
    go(KeyCode.Up, sim.y > y + 3f)

  private def talk(h: Hand, golden: Golden): Unit =
    section("話")
    val sim = h.game.sim
    val Seq(yomogi, leon) = Story.people.take(2): @unchecked
    h(Up(0f, 0f), KeyUp(W), KeyUp(KeyCode.char('A')), KeyUp(KeyCode.char('S')), KeyUp(D))
    walk(h, leon.x + 40f, leon.y)
    Check(h.shows("話す"), "そばに行くと「話す」が出る")
    h(KeyDown(E))
    Check(h.game.mode == Mode.Talking && h.shows(leon.pages(0).body), "E で話しかけたフレームに、話の枠が出る")
    val (steps, y) = (sim.steps, sim.y)
    h(KeyUp(E), KeyDown(W))
    h.run(30)
    Check(sim.steps == steps && sim.y == y, "話している間、夜は進まず、W でも歩かない")
    golden("talk", h.look())
    h(KeyUp(W))
    h.press(KeyCode.Tab)
    h.press(KeyCode.Right)
    h.press(KeyCode.Enter)
    Check(h.shows(leon.pages(2).body), "キーボードで 2 つめの答えを選ぶ")
    h.press(KeyCode.Tab)
    h.press(KeyCode.Enter)
    h.press(KeyCode.Tab)
    h.press(KeyCode.Left)
    h.press(KeyCode.Escape)
    Check(h.game.mode == Mode.Playing, "Esc で話をやめる")
    sim.potions = 1
    walk(h, yomogi.x - 40f, yomogi.y)
    h.press(E)
    h.press(KeyCode.Tab)
    h.press(KeyCode.Enter)
    h.press(KeyCode.Tab)
    h.press(KeyCode.Enter)
    Check(sim.potions == 3 && h.shows(yomogi.pages(2).body), s"薬をもらう (${sim.potions})")
    h.press(KeyCode.Escape)
    h.press(E)
    Check(sim.potions == 3 && h.shows("今夜の分は、もう渡したよ。気をつけてお行き。"), "2 度はもらえない")
    h.press(KeyCode.Escape)

  // ---- 休む・設定 ----
  private def rest(h: Hand, golden: Golden): Unit =
    section("休む・設定")
    val sim = h.game.sim
    h(KeyDown(W))
    h.run(5)
    h(KeyDown(KeyCode.Escape))
    Check(h.game.mode == Mode.Paused && h.shows("ひと休み"), "Esc を押したフレームに、休む画面が出る")
    val y = sim.y
    h(KeyUp(KeyCode.Escape), KeyUp(W))
    h.press(KeyCode.Enter)
    h.run(5)
    Check(h.game.mode == Mode.Playing && sim.y == y, "Enter で戻る。W を押したまま休んでも、戻ったときに歩き出さない")

    h.press(KeyCode.Escape)
    h.press(KeyCode.Down)
    h.press(KeyCode.Enter)
    val dim = brightness(h)
    h.press(KeyCode.Tab)
    h.press(KeyCode.Right)
    h.press(KeyCode.Right)
    Check(h.game.settings(Options.Light) == 120L && h.shows("120%"), s"キーボードで明るくする (${h.game.settings(Options.Light)})")
    Check(brightness(h) > dim * 1.1, "森が明るくなる")
    h.press(KeyCode.Down)
    h.press(KeyCode.Right)
    h.press(KeyCode.Right)
    Check(h.game.settings(Options.Crowd) == 3L && h.shows("多い"), "影を多くする")
    h.click(307, 321)
    Check(h.game.settings(Options.Numbers) == 0L, "マウスでも変えられる")
    h(Move(5f, 5f))
    h.run(20)
    golden("settings", Pixel.crop(h.look(), 260, 120, 440, 300))
    h.press(KeyCode.Escape)
    Check(h.shows("ひと休み"), "Esc で休む画面に戻る")
    h.press(KeyCode.Escape)
    Check(h.game.mode == Mode.Playing, "もう一度 Esc でゲームに戻る")

    h(Down(600f, 330f))
    h(AppFocus(false))
    Check(h.game.mode == Mode.Paused, "ウィンドウが後ろへ回ると、ひとりでに休む")
    h(AppFocus(true))
    h.run(5)
    Check(h.game.mode == Mode.Paused, "戻ってきても、選ぶまでは休んだまま")
    together(h, 480, 220, Mode.Playing, "「続ける」")
    sim.balls.each(i => sim.balls.kind(i) = 0)
    h.run(15)
    Check(sim.balls.count == 0, "後ろへ回る前に押していたボタンは、離したことになっている")

  /** 森だけが見えている所の明るさ。 */
  private def brightness(h: Hand): Double =
    val im = h.look()
    (for y <- 130 until 430 by 5; x <- 60 until 270 by 5 yield (Pixel.at(im, x, y) >> 8) & 0xff).sum.toDouble

  // ---- 終わり ----
  private def end(h: Hand, golden: Golden): Unit =
    section("終わり")
    val sim = h.game.sim
    h.game.settings(Options.Numbers) = 1L
    // 「もう一度」が出る所で押したまま、やられる
    h(Move(397f, 356f), Down(397f, 356f))
    h.run(5)
    sim.foes.add(Sim.Shade, sim.x + 60f, sim.y, 0f, 0f, 1000, 0)
    sim.hp = 1
    var n = 0
    while n < 600 && h.game.mode == Mode.Playing do
      h()
      n += 1
    Check(h.game.mode == Mode.Over && h.shows("灯が消えた"), "体力が尽きたフレームに、終わりの画面が出る")
    h(Up(397f, 356f))
    h.run(3)
    Check(h.game.mode == Mode.Over, "押したままの指を「もう一度」の上で離しても、押したことにならない")
    h(Move(5f, 5f))
    h.run(20)
    golden("over", Pixel.crop(h.look(), 260, 120, 440, 300))
    val old = h.game.sim
    together(h, 397, 356, Mode.Playing, "「もう一度」")
    Check((h.game.sim ne old) && h.game.sim.hp == Sim.MaxHp && h.shows("0 点"), "新しい夜が始まる")
    h.game.sim.left = 30
    h.run(31)
    Check(h.game.mode == Mode.Dawn && h.shows("夜が明けた"), "朝まで守ると、夜が明ける")
    h.press(KeyCode.Escape)
    Check(h.game.mode == Mode.Title, "Esc で題名へ戻る")
    h.click(196, 420)
    Check(h.game.quitting, "「終わる」がゲームに届く")

  // ---- UI が止まっても ----
  private def stopped(stage: Stage, args: Args): Unit =
    section("UI が止まっても、ゲームは続く")
    // 命令数で制限すると、どこで止まるかが毎回同じになる
    def open(limit: Long): Hand =
      Hand(stage, Main.open(args, Main.Width, Main.Height, Main.Seed)(_.copy(fuel = true, fuelPerFrame = limit, restart = RestartPolicy(backoffMs = Vector(0L, 100L)))).fold(Main.fail("起動", _), identity))
    def begin(h: Hand): Unit =
      h.settle()
      h.press(KeyCode.Tab)
      h(KeyDown(KeyCode.Enter), KeyUp(KeyCode.Enter))
      h()
    val free = open(100_000_000L)
    Check(free.ui.host.loadedBy.isInstanceOf[LoadPath.Fallback], s"設定が違って .cwasm を使えないときは、.wasm をその場でコンパイルする (${free.ui.host.loadedBy})")
    begin(free)
    val opening = free.ui.host.lastFuelUsed
    /** f の間でいちばん多かった 1 フレームの命令数。 */
    def most(what: String)(f: => Unit): Long =
      var n = 0L
      val frame = free.game.ui.host
      free.after = () => n = math.max(n, frame.lastFuelUsed)
      f
      free.after = () => ()
      println(s"  $what: $n")
      n
    println(s"1 フレームで使う命令数\n  戦いの画面を開く: $opening")
    val others = Seq(
      most("その後の 2 秒")(free.run(120)),
      most("休む画面を開く")(free.press(KeyCode.Escape)),
      most("題名へ戻る")(Seq(KeyCode.Down, KeyCode.Down, KeyCode.Enter).foreach(free.press))
    ).max
    free.game.close()
    // 新しい画面を開くフレームは 2 巡する (2 巡目で、初めて購読した値が届く)。制限は 1 巡ごとなので、半分より小さければ必ずかかる
    val limit = opening * 2 / 5
    Check(others < limit, s"戦いの画面を開くときだけ、制限 ($limit) にかかる")

    val h = open(limit)
    begin(h)
    Check(h.troubles.length == 1, s"戦いの画面を開くフレームで、UI が制限にかかって止まる (${h.troubles.mkString})")
    val sim = h.game.sim
    Check(h.game.mode == Mode.Playing && sim.steps == 1, "そのフレームにも、夜は 1 歩進んでいる")
    h()
    Check(sim.steps == 2 && h.last.isRight && Hand.screen(h.ui) == Mode.Playing && h.shows("守り手"), "次のフレームには、作り直した UI が戦いの画面を出している")
    val steady = (1 to 120).forall { _ =>
      h()
      h.last.isRight
    }
    Check(steady && h.troubles.length == 1, "その後は止まらない")
    // 題名へ戻って始め直すたびに、また止まる
    def host = h.ui.host
    var n = 0
    while host.health != UiHealth.Stopped && n < 10 do
      while host.health == UiHealth.Restarting do
        Thread.sleep(5)
        h()
      // キーボードで開いた画面では、最初のボタンにもうフォーカスがある
      Seq(KeyCode.Escape, KeyCode.Down, KeyCode.Down, KeyCode.Enter, KeyCode.Enter).foreach(h.press)
      n += 1
    Check(host.health == UiHealth.Stopped && h.troubles.length == 4, s"1 分に 4 回止まったら、UI を諦める (${h.troubles.length} 回)")
    val (at, x) = (h.game.sim.steps, h.game.sim.x)
    h(KeyDown(D))
    h.run(19)
    h(KeyUp(D))
    Check(h.game.mode == Mode.Playing && h.game.sim.steps == at + 21 && h.game.sim.x > x + 50f, "UI を諦めた後も、夜は進み、キーで歩ける")
    h(KeyDown(KeyCode.Escape))
    val paused = h.game.mode == Mode.Paused
    h(KeyDown(KeyCode.Escape))
    Check(paused && h.game.mode == Mode.Playing, "休むのと戻るのも、キーでできる")
    h.game.close()
