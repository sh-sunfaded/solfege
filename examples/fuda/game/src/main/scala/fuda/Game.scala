package fuda

import scala.collection.mutable.ArrayBuffer

import solfege.game.{Handled, Input, Solfege}
import solfege.ir.*

import Contract.*

/** 旅を進める。
  *
  * 絵も数字も UI が出すので、ここにあるのは、規則を呼ぶことと、間の取り方と、UI に渡す値だけ。
  * 1 フレームは `frame` (レンダーパスの外) → `ui.draw` (パスの中)。
  * @param seed 旅ごとの乱数の種
  * @param auto 自動で遊ぶ
  * @param once 自動で遊ぶとき、旅が 1 つ終わったら閉じる
  */
final class Game(val ui: Solfege, seed: () => Long, auto: Boolean, once: Boolean):
  import Game.*

  private var scene   = Scene.Title
  private var phase   = Phase.Meet
  private var trip    = Journey(0) // 旅に出るまでの、置いておくだけの旅
  private var turns   = 0
  private var paused  = false
  /** 「終わる」が押された。ループの側で終わらせる。 */
  var quitting = false

  // ---- 見せるためのもの ----
  /** 手を離れて、飛んでいる途中の札と、残りの時間 (ms)。 */
  private var flying = Vector.empty[(Slip, Double)]
  private var popped = Vector.empty[(Pop, Double)]
  private var popId  = 0
  private var foeJolt  = 0.0
  private var myJolt   = 0.0
  private var foeShown = 0.0

  // ---- 時間 ----
  /** 後ですること。残りの時間 (ms) と中身。 */
  private val plans = ArrayBuffer.empty[(Double, () => Unit)]
  private def after(ms: Int)(act: => Unit): Unit = plans += ((ms.toDouble, () => act))
  private def pass(ms: Double): Unit =
    flying = flying.collect { case (s, t) if t > ms => (s, t - ms) }
    popped = popped.collect { case (p, t) if t > ms => (p, t - ms) }
    foeJolt = math.max(0.0, foeJolt - ms * 0.3)
    myJolt = math.max(0.0, myJolt - ms * 0.25)
    foeShown = if phase == Phase.Won then math.max(0.0, foeShown - ms * 0.16) else math.min(100.0, foeShown + ms * 0.2)
    val due = plans.filter(_._1 <= ms)
    plans.mapInPlace((t, act) => (t - ms, act))
    plans.filterInPlace(_._1 > 0)
    due.foreach(_._2())

  // ---- UI から届くもの。その場では溜めておき、次のフレームの始めに行う ----
  private val asks = ArrayBuffer.empty[() => Unit]
  private def on[A](e: AppEvent[A])(f: A => Unit): Unit = ui.host.on(e)(a => asks += (() => f(a)))
  on(start)(_ => begin())
  on(toTitle)(_ => leave())
  on(quit)(_ => quitting = true)
  on(Contract.play)(uid => trip.battle.hand.find(_.uid == uid).foreach(use))
  on(endTurn)(_ => finish())
  on(Contract.choose)(choose)
  on(pause)(on => paused = on && scene != Scene.Title)
  ui.host.onUiFault = (why, left) => System.err.println(s"UI が止まりました (残り $left 回): ${why.message}")
  ui.host.onReport = r => System.err.println(s"UI からの報告: $r")

  /** 自動で遊ぶときの、旅と旅のつなぎ。 */
  private def linger(): Unit = if plans.isEmpty && !quitting then scene match
    case Scene.Title                 => after(2500)(begin())
    case Scene.Dawn | Scene.Fallen =>
      println(s"${if scene == Scene.Dawn then "夜が明けた" else "力尽きた"}。はらった妖 ${trip.stage + (if scene == Scene.Dawn then 1 else 0)}、番の数 $turns")
      after(4000)(if once then quitting = true else leave())
    case Scene.Battle | Scene.Reward => ()

  // ---- 旅の流れ ----
  private def begin(): Unit =
    trip = Journey(seed())
    turns = 0
    meet()

  private def leave(): Unit =
    clear()
    paused = false
    scene = Scene.Title
    // 旅が 1 つ終わるたびに UI を作り直し、UI の側に溜まったものを捨てる
    ui.recycleUi(): Unit

  private def clear(): Unit =
    plans.clear()
    flying = Vector.empty
    popped = Vector.empty

  /** 次の妖と向き合う。 */
  private def meet(): Unit =
    clear()
    scene = Scene.Battle
    phase = Phase.Meet
    foeShown = 0
    after(900)(deal())

  private def deal(): Unit =
    trip.battle.begin()
    turns += 1
    phase = Phase.Mine
    if auto then after(1300)(autoplay())

  private def use(h: Held): Unit = if phase == Phase.Mine then
    val b = trip.battle
    if b.playable(h) then
      val facts = b.play(h)
      fly(h, if Cards.all(h.card).suit == Suit.Attack then Away.ToFoe else Away.ToMe)
      tell(facts)
      if b.won then conquer()

  private def finish(): Unit = if phase == Phase.Mine then
    phase = Phase.Theirs
    discard()
    trip.battle.finish()
    after(1000) {
      tell(trip.battle.answer())
      if trip.battle.won then conquer()
      else if trip.battle.lost then
        phase = Phase.Lost
        after(1900) { scene = Scene.Fallen }
      else after(1100)(deal())
    }

  private def conquer(): Unit =
    phase = Phase.Won
    discard()
    trip.win()
    after(1700) { scene = if trip.last then Scene.Dawn else Scene.Reward }
    if auto && !trip.last then after(3600)(choose(Bot.choose(trip)))

  private def choose(i: Int): Unit = if scene == Scene.Reward then
    trip.choose(i)
    meet()

  /** 手札を捨て札へ飛ばす。 */
  private def discard(): Unit = trip.battle.hand.foreach(fly(_, Away.ToUsed))
  private def fly(h: Held, to: Int): Unit = flying = flying.filterNot(_._1.uid == h.uid) :+ (Slip(h.uid, h.card, to), FlyMs)

  private def autoplay(): Unit = if phase == Phase.Mine then
    Bot.pick(trip.battle) match
      case Some(h) =>
        use(h)
        after(850)(autoplay())
      case None => finish()

  private def blocked(f: Fact): Boolean = f match
    case Fact.Hurt(_, lost, stopped) => lost == 0 && stopped > 0
    case _                           => false

  /** 起きたことを、数字と揺れにする。 */
  private def tell(facts: Vector[Fact]): Unit =
    // 続けて防いだ分は、1 つにまとめる
    val news = facts.zip(None +: facts.map(Some(_))).collect { case (f, before) if !before.exists(b => blocked(b) && blocked(f)) => f }
    // 同じ側に続けて出るものは、少しずつ遅らせる
    var nth = Map(true -> 0, false -> 0)
    news.foreach { f =>
      val (kind, n) = f match
        case Fact.Hurt(mine, lost, stopped) =>
          if lost > 0 then if mine then myJolt = 100 else foeJolt = 100
          if lost > 0 || stopped == 0 then (Pop.Hurt, lost) else (Pop.Blocked, stopped)
        case Fact.Guarded(_, n)      => (Pop.Guard, n)
        case Fact.Healed(n)          => (Pop.Heal, n)
        case Fact.Marked(_, mark, n) => (Pop.Marks + mark.ordinal, n)
      popId += 1
      popped = popped :+ (Pop(popId, f.mine, nth(f.mine), kind, n), PopMs)
      nth = nth.updated(f.mine, nth(f.mine) + 1)
    }

  // ---- 入力 ----
  /** OS から届いた入力。UI が使わなかったものだけを、次のフレームでゲームが使う。 */
  def input(e: Input): Unit = ui.injectEvent(e): Unit

  private def react(h: Handled): Unit = h.input match
    case Input.KeyDown(k, false, mods) if !h.consumed && mods == Mods.none && scene == Scene.Battle && !paused =>
      if k == KeyCode.Escape then paused = true
      else if k == KeyCode.char('E') then finish()
      else trip.battle.hand.lift(k.code - KeyCode.char('1').code).foreach(use)
    case Input.AppFocus(false) if scene == Scene.Battle && !auto => paused = true
    case _ => ()

  // ---- 1 フレーム ----
  def frame(dtUs: Long): Unit =
    asks.foreach(_())
    asks.clear()
    // UI が止まっても、ゲームは続ける (理由は onUiFault に届き、UI は作り直される)
    ui.beginFrame(dtUs): Unit
    ui.takeConsumed().foreach(react)
    // 長く止まっていた後は、その分を一気に取り戻さない
    if !paused then pass(math.min(dtUs, 100_000L) / 1000.0)
    if auto then linger()
    publish()
    ui.endFrame(): Unit

  private val out = new Array[Long](Table.Size)
  private def publish(): Unit =
    val b = trip.battle
    def set(i: Int, v: Int): Unit = out(i) = v.toLong
    set(Table.Scene, scene.ordinal)
    set(Table.Stage, trip.stage)
    set(Table.Phase, phase.ordinal)
    set(Table.Breath, b.breath)
    set(Table.MyHp, if scene == Scene.Reward then trip.hp else b.me.hp)
    set(Table.MyGuard, b.me.guard)
    set(Table.MyPower, b.me.power)
    set(Table.MyWeak, b.me.weak)
    set(Table.FoeHp, b.foe.hp)
    set(Table.FoeGuard, b.foe.guard)
    set(Table.FoePower, b.foe.power)
    set(Table.FoeWeak, b.foe.weak)
    set(Table.FoeOpen, b.foe.open)
    set(Table.FoeCurse, b.foe.curse)
    set(Table.Next, b.kind.moves.indexOf(b.next))
    set(Table.Threat, b.next match
      case Move.Strike(n, _) => b.threat(n)
      case _                 => 0)
    set(Table.FoeJolt, foeJolt.toInt)
    set(Table.MyJolt, myJolt.toInt)
    set(Table.FoeShown, foeShown.toInt)
    set(Table.Turns, turns)
    set(Table.Paused, if paused then 1 else 0)
    ui.topics.put(table, out): Unit
    // 前と同じ値なら、UI へは送られない
    val held = if phase == Phase.Mine then b.hand.zipWithIndex.map((h, i) => Slip(h.uid, h.card, i)) else Vector.empty
    // 山札を混ぜ直すと、飛んでいる途中の札が手札に戻ってくることがある。同じ札を 2 枚にはしない
    ui.topics.put(hand, held ++ flying.map(_._1).filterNot(f => held.exists(_.uid == f.uid))): Unit
    ui.topics.put(pops, popped.map(_._1)): Unit
    ui.topics.put(piles, Piles(b.pile.map(_.card).sorted, b.used.map(_.card).sorted, trip.deck.map(_.card).sorted)): Unit
    ui.topics.put(offer, trip.offer): Unit

object Game:
  /** 手を離れた札が消えるまで。 */
  private inline val FlyMs = 600.0
  private inline val PopMs = 1700.0
