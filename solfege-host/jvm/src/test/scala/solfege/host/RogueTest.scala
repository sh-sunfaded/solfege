package solfege.host

import scala.collection.mutable

import munit.FunSuite

import solfege.ir.*

/** 手順や上限を守らない UI に、host がどれだけの仕事をさせられるか。 */
class RogueTest extends FunSuite:
  private final class Rig(cfg: HostConfig = HostConfig())(turn: RogueTurn => Unit):
    var now = 1_000_000_000L
    val ui = Rogue(turn)
    val host = SolfegeHost(ui, cfg, () => now)
    val faults = mutable.ArrayBuffer.empty[(SolfegeError, Int)]
    host.onUiFault = (e, left) => faults += ((e, left))
    def frame(dtMs: Long = 16): Result[SolfegeError, FrameInfo] =
      now += dtMs * 1_000_000L
      assertEquals(host.beginFrame(dtMs * 1000L), Right(()))
      val r = host.endFrame()
      assertEquals(host.tree.checkInvariants(), Nil)
      r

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

  test("待ち時間 0・数える期間 1 ms の設定で、作り直しても必ず止まる UI でも、1 回の呼び出しは必ず戻る") {
    val cfg = HostConfig(restart = RestartPolicy(windowMs = 1L, maxRestarts = 3, backoffMs = Vector(0L)))
    val r = Rig(cfg)(t => t.fault = Some(SolfegeError.UiFault(FaultKind.WasmTrap(10), "わざと止めた")))
    assertEquals(r.host.init(), Right(()))
    for _ <- 0 until 50 do
      val before = r.ui.created
      r.frame(2): Unit
      assert(r.ui.created - before <= 3, s"${r.ui.created - before} 回作った")
    // 作ることすらできない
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
