package solfege.i6

import scala.collection.mutable

import solfege.host.Clock
import solfege.kit.*

import Contract.*

/** 自動操作で長く遊び続け、UI が止まらないこと、ゲームと食い違わないこと、メモリが増えないことを確かめる。 */
object Soak:
  /** 何フレームに 1 度だけ描くか。CPU で描く環境でも、短い時間で長く遊べるようにする。 */
  private inline val DrawEvery = 30

  /** 使い終わったものを片付けてから測る。ゲーム側の GC (Boehm) は、空いた所を GC の 7 回ほど後まで抱えているので、そこまで
    * 進めないと、起動のときに使い終わった数 MB が、途中で「減った」ように見える。
    */
  private def memoryKiB(): Long =
    for _ <- 1 to 10 do System.gc()
    Clock.memoryKiB()

  def run(args: Args): Unit =
    val frames = args.int("frames", 60_000)
    val stage  = Main.stage(args, Main.Width, Main.Height, validate = false)
    val h      = Hand(stage, Main.open(args, Main.Width, Main.Height, Main.Seed)().fold(Main.fail("起動", _), identity))
    Check.section(s"soak: 自動操作で $frames フレーム (60 fps で ${frames / 3600} 分)")
    val pilot = Pilot(h.game)
    val seen  = mutable.Map.empty[Mode, Int].withDefaultValue(0)
    val time  = Samples("UI の 1 フレーム", frames)
    var slow  = Vector.empty[(Long, String)] // 遅かったフレームと、その内訳
    h.settle()
    h.drawEvery = DrawEvery
    // 本物のウィンドウでは、画面に出すたびに GPU を待つ。待たずに描き続けると、CPU で描くドライバの仕事が裏に溜まっていく
    h.after = () => if h.drew then stage.finish()
    var settled = 0L
    var f = 1
    val t0 = Clock.nowNs()
    while f <= frames && h.troubles.isEmpty do
      val from = h.game.mode
      h(pilot.next()*)
      time.add(h.game.uiNs)
      if slow.length < 8 || h.game.uiNs > slow.last._1 then
        def ms(ns: Long): String = f"${ns / 1e6}%.2f"
        val ui = h.ui
        val what = s"$f フレーム目 $from→${h.game.mode}: 合計 ${ms(h.game.uiNs)}、入力 ${ms(h.game.beginNs)}、wasm ${ms(ui.host.wasmNs)}、適用 ${ms(ui.host.applyNs)}、" +
          s"レイアウト ${ms(ui.layoutNs)}、Scene ${ms(ui.sceneNs)}、アップロード ${ms(ui.uploadNs)} ms"
        slow = (slow :+ (h.game.uiNs, what)).sortBy(-_._1).take(8)
      if h.game.mode != from then seen(h.game.mode) += 1
      h.game.quitting = false // 自動操作が「終わる」を選んでも続ける
      if f == frames / 10 then settled = memoryKiB()
      if f % math.max(1, frames / 5) == 0 then println(s"  $f フレーム: メモリ ${memoryKiB()} KiB")
      f += 1
    val growth = (memoryKiB() - settled) * 100.0 / math.max(1L, settled)
    println(time.line)
    slow.foreach(x => println("  " + x._2))
    println(f"  ${(Clock.nowNs() - t0) / 1e9}%.1f 秒。入った場面: ${Mode.values.map(m => s"$m ${seen(m)}").mkString("、")}")
    Check(h.troubles.isEmpty, s"UI は一度も止まらず、例外も出していない ${h.troubles.headOption.getOrElse("")}")
    Check(Mode.values.filter(_ != Mode.Dawn).forall(seen(_) > 0), "戦い・話・休む・終わり・題名を、どれも通っている")
    Check(math.abs(growth) <= 5.0, f"メモリの増分 ±5%% 以内 (10%% の時点 → 終了 $growth%+.2f%%)")
    Check(h.ui.host.tree.checkInvariants().isEmpty, "最後の木に矛盾がない")
    h.game.close()
    stage.noProblems("soak")
    stage.close()
