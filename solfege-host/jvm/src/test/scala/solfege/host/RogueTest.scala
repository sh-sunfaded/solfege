package solfege.host

import scala.collection.mutable

import munit.FunSuite

import solfege.ir.*

/** 手順や上限を守らない UI に、host がどれだけの仕事をさせられるか。 */
class RogueTest extends FunSuite:
  private final class Rig(cfg: HostConfig = HostConfig(), plan: String => Option[SolfegeError] = _ => None, greeting: List[String] = Nil)(turn: RogueTurn => Unit):
    var now = 1_000_000_000L
    /** 時計を読むたびに進む時間 */
    var tick = 0L
    val ui = Rogue(greeting)(turn)
    val flaky = Flaky(ui, plan)
    val host = SolfegeHost(flaky, cfg, { () =>
      now += tick
      now
    })
    val faults = mutable.ArrayBuffer.empty[(SolfegeError, Int)]
    host.onUiFault = (e, left) => faults += ((e, left))
    def frame(dtMs: Long = 16): Result[SolfegeError, FrameInfo] =
      now += dtMs * 1_000_000L
      assertEquals(host.beginFrame(dtMs * 1000L), Right(()))
      val r = host.endFrame()
      assertEquals(host.tree.checkInvariants(), Nil)
      check()
      r
    /** 閉じたものや止まったものには触っておらず、生きているインスタンスは 1 つまで。 */
    def check(): Unit =
      assertEquals(flaky.misuse.toList, Nil)
      assert(flaky.live <= 1, s"生きているインスタンスが ${flaky.live} 個")

  test("組み立て用の長い制限時間は、作ったインスタンスの最初のフレームにしか使えない") {
    // 購読を 1 つずつ増やして 2 巡目を起こし、その 2 巡目で差分をあふれさせる
    var topic = 0
    val r = Rig() { t =>
      t.begin()
      t.end()
      if t.full then
        t.subscribe = 1 << topic
        topic = (topic + 1) % Abi.MaxTopics
      else t.lost = 1
    }
    assertEquals(r.host.init(), Right(()))
    for t <- 0 until Abi.MaxTopics do assertEquals(r.host.topics.put(NumTopic(t, 1), Array(t + 1L)), Right(()))
    for _ <- 0 until 40 do assert(r.frame().isRight)
    assertEquals(r.ui.created, 1)
    assertEquals(r.faults.toList, Nil)
    assertEquals(r.ui.arms.take(2).toList, List(true, true))
    assertEquals(r.ui.arms.drop(2).count(identity), 0)
  }

  test("host に断られた画面は、UI の停止として扱う。画面が動いている UI のものでなければ、何もしない") {
    val r = Rig() { t =>
      t.begin()
      t.end()
    }
    assertEquals(r.host.init(), Right(()))
    r.host.reject("まだ画面はない"): Unit
    assertEquals(r.faults.toList, Nil)
    assert(r.frame().isRight)
    val e = r.host.reject("描くものが多すぎます")
    assertEquals(e, SolfegeError.UiFault(FaultKind.HostLimit, "描くものが多すぎます"))
    assertEquals(r.faults.toList, List((e, 2)))
    assertEquals(r.ui.created, 2) // 1 回目はすぐに作り直す
    // 作り直した UI の画面が届くまでに見えているのは、前の UI の画面
    r.host.reject("もう一度"): Unit
    assertEquals(r.faults.length, 1)
    for n <- 1 to 3 do
      while !r.host.attached && r.host.health != UiHealth.Stopped do r.frame(100): Unit
      r.host.reject("描くものが多すぎます"): Unit
      assertEquals(r.faults.length, 1 + n)
    assertEquals(r.host.health, UiHealth.Stopped)
    assertEquals(r.host.gaveUp, Some(e))
  }

  /** ゲームが受け取るもの全部を、毎回送ってくる UI。 */
  private val known = AppEvent[Unit](0x1001)
  private def chatty(t: RogueTurn): Unit =
    t.begin()
    t.end()
    t.lines += "1 巡した"
    t.notify(known.kind)
    t.notify(known.kind + 1) // 登録していない種類
    t.notify(Abi.NoticeKind.UiError, UiErrorSite.Handler.code.toLong << 32)
    t.bits = Abi.EndFrameBit.WantsNextFrame
  private def listen(host: SolfegeHost)(f: String => Unit): Unit =
    host.onUiFault = (_, _) => f("停止")
    host.on(known)(_ => f("イベント"))
    host.onReport =
      case UiReport.Log(_)             => f("ログ")
      case UiReport.UnknownEvent(_)    => f("知らないイベント")
      case UiReport.CodeError(_, _, _, _) => f("UI の例外")
  private val click = Event.Action(Id.layer(1, Layer.Base), ActionKind.Activate, InputSource.Pointer, Vec2.zero)

  test("どの知らせの中から何を呼んでも、断られるか次に回り、途中の処理には割り込まない") {
    var stopAt = ""
    val cfg = HostConfig(restart = RestartPolicy(maxRestarts = 100, backoffMs = Vector(0L)))
    val plan = (name: String) =>
      Option.when(name == stopAt) {
        stopAt = ""
        Flaky.trap()
      }
    val r = Rig(cfg, plan, List("作られた"))(chatty)
    val h = r.host
    var api = ""
    var heard = Set.empty[String]
    var again = true // 知らせの中から、作り直しも頼む
    listen(h) { what =>
      heard += s"$api: $what"
      assertEquals(h.phase, Phase.Delivering)
      List(h.init(), h.beginFrame(0L), h.event(click), h.endFrame(), h.shutdown()).foreach {
        case Left(_: SolfegeError.InvalidState) => ()
        case x                                  => fail(s"$api の途中の「$what」の中で通った: $x")
      }
      h.reject("描くものが多すぎます"): Unit
      h.resync()
      if again then assertEquals(h.recycleUi(), Right(()))
      assertEquals(h.resize(100, 100), Right(()))
      assertEquals(h.topics.put(NumTopic(0, 1), Array(r.now)), Right(()))
      assertEquals(h.phase, Phase.Delivering)
    }
    def call(name: String, stop: String, after: Phase)(f: => Result[SolfegeError, Any]): Unit =
      api = name
      stopAt = stop
      f: Unit
      assertEquals(stopAt, "", s"$name では $stop を呼ばなかった")
      assertEquals(h.phase, after)
      r.check()
      r.now += 1_000_000L
    call("init", "init", Phase.Idle)(h.init())
    for stop <- List("", "init", "set_config") do
      // 前の知らせの中で頼んだ作り直しは、ここで行われる
      val before = r.ui.created
      call("beginFrame", stop, Phase.InFrame)(h.beginFrame(1000L))
      assert(r.ui.created > before, "作り直しを頼んだのに、次のフレームで行われなかった")
      call("event", "", Phase.InFrame)(h.event(click))
      call("endFrame", "", Phase.Idle)(h.endFrame())
    for stop <- List("begin_frame", "event") do
      call("beginFrame", "", Phase.InFrame)(h.beginFrame(1000L))
      call("event", stop, Phase.InFrame)(h.event(click))
      call("endFrame", "", Phase.Idle)(h.endFrame())
    for stop <- List("begin_frame", "end_frame") do
      call("beginFrame", "", Phase.InFrame)(h.beginFrame(1000L))
      call("endFrame", stop, Phase.Idle)(h.endFrame())
    // 同じインスタンスが動き続けているときも同じ (前に頼んだぶんのほかは、作り直さない)
    again = false
    call("beginFrame", "", Phase.InFrame)(h.beginFrame(1000L))
    val made = r.ui.created
    call("endFrame", "", Phase.Idle)(h.endFrame())
    for _ <- 0 until 3 do
      call("beginFrame", "", Phase.InFrame)(h.beginFrame(1000L))
      call("event", "", Phase.InFrame)(h.event(click))
      call("endFrame", "", Phase.Idle)(h.endFrame())
    assertEquals(r.ui.created, made)
    assert(h.attached)
    call("reject", "", Phase.Idle)(Left(h.reject("描くものが多すぎます")))
    for stop <- List("", "init") do call("recycleUi", stop, Phase.Idle)(h.recycleUi())
    val everywhere = List("init", "beginFrame", "event", "endFrame", "reject", "recycleUi").flatMap(a => List(s"$a: 停止", s"$a: ログ"))
    assertEquals((everywhere ++ List("イベント", "知らないイベント", "UI の例外").map(k => s"endFrame: $k")).filterNot(heard), Nil)
    // 知らせの外でなら片付けられる
    assertEquals(h.shutdown(), Right(()))
    r.check()
    assertEquals(r.flaky.live, 0)
  }

  test("知らせを受けたゲームの関数が例外を投げても、インスタンスは残らず、停止は数えられ、次のフレームから続く") {
    final class Oops extends RuntimeException
    // どの呼び出しで止まるかと、どの知らせで投げるかを、ずらしながら組み合わせる
    val stops = List("set_config", "init", "begin_frame", "event", "end_frame", "")
    val kinds = List("停止", "ログ", "イベント", "知らないイベント", "UI の例外")
    var thrown = 0
    for stop <- stops; kind <- kinds do
      var on = false // 今のフレームで、止まるか
      val r = Rig(HostConfig(restart = RestartPolicy(maxRestarts = 3, backoffMs = Vector(0L))), name => Option.when(on && name == stop)(Flaky.trap()), List("作られた"))(chatty)
      val h = r.host
      var faults = 0
      listen(h) { what =>
        if what == "停止" then faults += 1
        if what == kind then
          thrown += 1
          throw Oops()
      }
      def call(f: => Result[SolfegeError, Any]): Unit =
        try f: Unit
        catch case _: Oops => ()
        r.check()
        r.now += 1_000_000L
      call(h.init())
      for n <- 0 until 12 do
        on = n >= 6
        if on && (stop == "set_config" || stop == "init") then call(h.recycleUi())
        call(h.beginFrame(1000L))
        if h.phase == Phase.InFrame then
          call(h.event(click))
          assertEquals(h.phase, Phase.InFrame)
          call(h.endFrame())
        assertEquals(h.phase, Phase.Idle, s"$stop / $kind")
      // 毎フレーム止まるなら、投げられても数えていて、必ず諦める
      assertEquals(h.health, if stop.isEmpty then UiHealth.Running else UiHealth.Stopped, s"$stop / $kind")
      // (止まったインスタンスのログを受け取った関数が投げると、その停止の知らせは届かない)
      if kind != "ログ" then assertEquals(faults, if stop.isEmpty then 0 else 4, s"$stop / $kind")
      // 長い制限時間は、作ったインスタンス 1 つにつき 2 巡まで
      val long = r.flaky.arms.count(identity)
      assert(long > 0 && long <= 2 * r.ui.created, s"$stop / $kind: 作ったのは ${r.ui.created}、長くしたのは $long 回")
      call(h.shutdown())
      assertEquals(h.phase, Phase.Shutdown)
      assertEquals(r.flaky.live, 0, s"$stop / $kind")
    assert(thrown > 50, s"$thrown 回しか投げていない")
  }

  test("待ち時間 0・数える期間 1 ms の設定で、作り直しても必ず止まる UI でも、1 回の呼び出しは必ず戻る") {
    val cfg = HostConfig(restart = RestartPolicy(windowMs = 1L, maxRestarts = 3, backoffMs = Vector(0L)))
    val r = Rig(cfg)(t => t.fault = Some(SolfegeError.UiFault(FaultKind.WasmTrap(10), "わざと止めた")))
    assertEquals(r.host.init(), Right(()))
    for _ <- 0 until 50 do
      val before = r.ui.created
      r.frame(2): Unit
      assert(r.ui.created - before <= 3, s"${r.ui.created - before} 回作った")
    // 作ることすらできない。時計は、読むたびに数える期間より長く進む (前の停止を、いつも忘れている)
    r.tick = 2_000_000L
    r.ui.instantiateError = Some(SolfegeError.UiFault(FaultKind.WasmTrap(10), "作れない"))
    for _ <- 0 until 50 do
      val before = r.ui.created
      r.host.recycleUi(): Unit
      r.frame(2): Unit
      assert(r.ui.created - before <= 4, s"${r.ui.created - before} 回作った")
  }

  test("木の組み替えや文字の量が上限を超えると、不正なパッチとして UI を止める") {
    def id(t: RogueTurn, i: Int) = Id.make(t.gen, 0, Layer.Count + i)
    val text = Rig() { t =>
      t.begin(200)
      for i <- 0 until 200 do
        t.send(Patch.Add(id(t, i), Id.layer(t.gen, Layer.Base), 0, NodeKind.Text), Patch.text(id(t, i), Props.TextContent, "x" * 4096))
      t.end()
    }
    assertEquals(text.host.init(), Right(()))
    text.frame() match
      case Left(SolfegeError.InvalidPatch(PatchError.TooMuchText, Abi.Op.StrChunk, _)) => ()
      case x                                                                         => fail(x.toString)
    assert(text.host.tree.textLength <= Limits().maxTextBytes)

    val n = 9_000
    val moves = Rig() { t =>
      if t.full then
        t.begin(n)
        for i <- 0 until n do t.send(Patch.Add(id(t, i), Id.layer(t.gen, Layer.Base), 0, NodeKind.Box))
        t.end()
        t.bits = Abi.EndFrameBit.WantsNextFrame
      else
        t.begin()
        for i <- 0 until 19_000 do t.send(Patch.Move(id(t, i % n), Id.layer(t.gen, Layer.Base), if i % 2 == 0 then 0 else n - 1))
    }
    assertEquals(moves.host.init(), Right(()))
    assert(moves.frame().isRight)
    moves.frame() match
      case Left(SolfegeError.InvalidPatch(PatchError.TooMuchWork, Abi.Op.Move, _)) => ()
      case x                                                                     => fail(x.toString)
  }

  test("数えない範囲の設定は断る") {
    def field(c: HostConfig) = c.problem.map {
      case SolfegeError.ConfigInvalid(f, _) => f
      case e                                => fail(e.message)
    }
    assertEquals(field(HostConfig()), None)
    val l = Limits()
    val bad = List(
      HostConfig(restart = RestartPolicy(windowMs = 0L)),
      HostConfig(restart = RestartPolicy(windowMs = Long.MaxValue)),
      HostConfig(restart = RestartPolicy(maxRestarts = -1)),
      HostConfig(restart = RestartPolicy(backoffMs = Vector.empty)),
      HostConfig(restart = RestartPolicy(backoffMs = Vector(0L, -1L))),
      HostConfig(restart = RestartPolicy(backoffMs = Vector(Long.MaxValue)))
    )
    bad.foreach(c => assertEquals(field(c), Some("restart"), c.toString))
    val limits = List(l.copy(maxTextBytes = -1), l.copy(maxTextBytes = Int.MaxValue), l.copy(maxTreeWork = 0), l.copy(maxLayoutWork = 0))
    limits.foreach(x => assertEquals(field(HostConfig(limits = x)), Some("limits"), x.toString))
  }
