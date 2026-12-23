package solfege.host

import scala.collection.mutable
import scala.util.Random

import munit.FunSuite

import solfege.ir.*
import solfege.ui.*

final case class Hero(name: String, hp: Int, items: Vector[String]) derives StateCodec, CanEqual

/** テスト用の UI とゲームの約束。 */
object Wire:
  val hero  = Topic[Hero](0, Hero("?", 0, Vector.empty))
  val point = NumTopic(1, 3)  // ちょうど 24 バイト: push_state の 1 回で届く
  val many  = NumTopic(2, 10) // 分割して届く
  val late  = NumTopic(3, 1)  // 途中から購読する
  val use   = AppEvent[(Int, Int)](0x1001)
  val rogue = AppEvent[Unit](0x1002) // ゲーム側が登録しない
  val big   = NumTopic(4, 1)  // 行数

  def view(): Element =
    val h = hero.signal
    val p = point
    val showLate = point.int(2).map(_ == 7)
    column(
      key := NodeKey.of("root"),
      text(h.map(x => s"${x.name} HP${x.hp}")),
      row(
        key := NodeKey.of("bag"),
        overflow := Overflow.Hidden,
        children <-- h.map(_.items.zipWithIndex).split(_._2) { (i, it) =>
          text(it.map(_._1), onClick --> (_ => use.emit((i, it.now()._1.length))))
        }
      ),
      text(fmt"${p.int(0)},${p.int(1)}"),
      text(fmt"${many.long(0)}/${many.long(9)}"),
      when(showLate)(text(fmt"late ${late.int(0)}")).otherwise(text("early")),
      column(children <-- big.int(0).map(n => 0 until n).split(identity)((i, _) => text(s"行$i"))),
      box(key := NodeKey.of("rogue"), onClick --> (_ => rogue.emit(())))
    )

class HostTest extends FunSuite:
  final class Rig(plan: String => Option[SolfegeError] = _ => None, val cfg: HostConfig = HostConfig(), v: => Element = Wire.view()):
    var now = 1_000_000_000L
    val flaky = Flaky(DirectModule.of(v), plan)
    val host = SolfegeHost(flaky, cfg, () => now)
    val faults = mutable.ArrayBuffer.empty[(SolfegeError, Int)]
    val reports = mutable.ArrayBuffer.empty[UiReport]
    val used = mutable.ArrayBuffer.empty[(Int, Int)]
    host.onUiFault = (e, left) => faults += ((e, left))
    host.onReport = r => reports += r
    host.on(Wire.use)(x => used += x)

    def frame(dtMs: Long = 16)(body: => Unit = ()): Result[SolfegeError, FrameInfo] =
      now += dtMs * 1_000_000L
      ok(host.beginFrame(dtMs * 1000L))
      body
      val r = host.endFrame()
      assertEquals(host.tree.checkInvariants(), Nil)
      assertEquals(host.phase, Phase.Idle)
      assertEquals(flaky.misuse.toList, Nil)
      assert(flaky.live <= 1, s"生きているインスタンスが ${flaky.live} 個")
      r
    def ok[A](r: Result[SolfegeError, A]): A = r.fold(e => fail(e.message), identity)
    def texts: Vector[String] =
      def go(n: TreeNode): Vector[String] =
        (if n.kind == NodeKind.Text.code then Vector(n.text.toString) else Vector.empty) ++ (0 until n.childCount).flatMap(i => go(n.child(i)))
      go(host.tree.root(Layer.Base))
    def find(t: String): TreeNode =
      def go(n: TreeNode): Option[TreeNode] =
        if n.kind == NodeKind.Text.code && n.text.toString == t then Some(n) else (0 until n.childCount).iterator.flatMap(i => go(n.child(i))).nextOption()
      go(host.tree.root(Layer.Base)).getOrElse(fail(s"「$t」がない: $texts"))
    def click(id: Id): Result[SolfegeError, Boolean] = host.event(Event.Action(id, ActionKind.Activate, InputSource.Pointer, Vec2.zero))
    def putHero(name: String, hp: Int, items: String*): Unit = ok(host.topics.put(Wire.hero, Hero(name, hp, items.toVector)))

  test("最初のフレームは full snapshot で、状態が入った画面が出る") {
    val r = Rig()
    r.putHero("勇者", 10, "剣", "薬草")
    r.ok(r.host.topics.put(Wire.point, Array(3L, 4L, 0L)))
    r.ok(r.host.topics.put(Wire.many, Array.tabulate(10)(i => i * 11L)))
    r.ok(r.host.init())
    val f = r.ok(r.frame()())
    assert(f.uiRan && f.snapshot && f.patches > 0)
    assertEquals(r.texts, Vector("勇者 HP10", "剣", "薬草", "3,4", "0/99", "early"))
    assertEquals(r.flaky.count("push_state"), 1)
    assertEquals(r.flaky.count("state_commit"), 2)
  }

  test("入力も変化もないフレームは wasm を 1 度も呼ばない。止まっていた間の時間は次にまとめて渡る") {
    val r = Rig()
    r.ok(r.host.init())
    r.frame()(): Unit
    r.flaky.calls.clear()
    for _ <- 0 until 10 do
      val f = r.ok(r.frame()())
      assertEquals(f, FrameInfo(false, false, 0, false, 0, false))
    assertEquals(r.flaky.calls.toList, Nil)
    // 同じ値を入れ直しても動かない
    r.ok(r.host.topics.put(Wire.point, Array(1L, 2L, 3L)))
    assert(r.ok(r.frame()()).uiRan)
    r.ok(r.host.topics.put(Wire.point, Array(1L, 2L, 3L)))
    assert(!r.ok(r.frame()()).uiRan)
    // 1 フレームに何度入れても届くのは最後の 1 回
    r.flaky.calls.clear()
    for i <- 0 until 5 do r.ok(r.host.topics.put(Wire.point, Array(i.toLong, 0L, 0L)))
    r.frame()(): Unit
    assertEquals(r.flaky.calls.toList, List("begin_frame", "push_state", "end_frame"))
    assertEquals(r.texts(1), "4,0")
  }

  test("ticker の経過時間は idle を挟んでも合う") {
    val r = Rig(v =
      val go = Wire.point.int(0).map(_ == 1)
      column(
        when(go)(text(fmt"${Ticker.elapsed.map(_ * 1000.0).fixed(0)}")).otherwise(text("止"))
      )
    )
    r.ok(r.host.init())
    r.frame()(): Unit
    for _ <- 0 until 5 do r.frame(100)(): Unit // idle
    r.ok(r.host.topics.put(Wire.point, Array(1L, 0L, 0L)))
    val f = r.ok(r.frame(100)())
    assert(f.needsNextFrame)
    // elapsed は UI が始まってからの合計 (16 + 500 + 100)
    r.frame(100)(): Unit
    assertEquals(r.texts, Vector("716"))
  }

  test("イベントはゲームに届き、登録のない種類は報告だけされる") {
    val r = Rig()
    r.putHero("a", 1, "剣", "たて")
    r.ok(r.host.init())
    r.frame()(): Unit
    val f = r.ok(r.frame()(assertEquals(r.ok(r.click(r.find("たて").id)), true)))
    assertEquals(f.events, 1)
    assertEquals(r.used.toList, List((1, 2)))
    val rogue = r.host.tree.root(Layer.Base).child(0).child(6)
    r.frame()(r.click(rogue.id): Unit): Unit
    assertEquals(r.reports.toList, List(UiReport.UnknownEvent(0x1002)))
    // 知らない Id への入力は消費されない
    r.frame()(assertEquals(r.ok(r.click(Id.fromRaw(0x7000L))), false)): Unit
  }

  test("途中で購読した topic は同じフレームのうちに届き、初期値が画面に出ない") {
    val r = Rig()
    r.ok(r.host.topics.put(Wire.late, Array(42L)))
    r.ok(r.host.init())
    r.frame()(): Unit
    assert(!r.ok(r.frame()()).uiRan)
    r.ok(r.host.topics.put(Wire.point, Array(0L, 0L, 7L)))
    r.flaky.calls.clear()
    assert(!r.ok(r.frame()()).needsNextFrame)
    assert(r.texts.contains("late 42"), r.texts.toString)
    assertEquals(r.flaky.count("end_frame"), 2)
    assert(!r.ok(r.frame()()).uiRan)
  }

  test("コールバックの中からの操作は次のフレームに回る") {
    val r = Rig()
    r.putHero("a", 1, "剣")
    r.ok(r.host.init())
    r.frame()(): Unit
    var inside = List.empty[Result[SolfegeError, Any]]
    r.host.on(Wire.use) { _ =>
      inside = List(r.host.beginFrame(0L), r.host.endFrame(), r.click(r.find("剣").id), r.host.shutdown())
      r.putHero("b", 2, "剣")
      r.ok(r.host.recycleUi())
    }
    r.frame()(r.click(r.find("剣").id): Unit): Unit
    assertEquals(inside.size, 4)
    assert(inside.forall { case Left(_: SolfegeError.InvalidState) => true; case _ => false }, inside.toString)
    assertEquals(r.host.instanceGen, 1)
    assertEquals(r.texts.head, "a HP1")
    r.frame()(): Unit
    assertEquals(r.host.instanceGen, 2)
    assertEquals(r.texts.head, "b HP2")
    // ゲームのコールバックが例外を投げても、次のフレームは始められる
    r.host.on(Wire.use)(_ => throw new RuntimeException("ゲーム側の不具合"))
    intercept[RuntimeException](r.frame()(r.click(r.find("剣").id): Unit))
    assert(r.frame()().isRight)
  }

  test("変更のあったノードの一覧は、誰も読まなくても溜まらない") {
    val r = Rig()
    r.putHero("a", 1, "剣")
    r.ok(r.host.init())
    r.frame()(): Unit
    val n = r.host.tree.dirtyCount
    for i <- 0 until 50 do
      r.ok(r.host.recycleUi())
      r.frame()(): Unit
      assertEquals(r.host.tree.dirtyCount, n)
    r.frame()(): Unit
    assertEquals(r.host.tree.dirtyCount, 0)
  }

  test("呼ぶ順序の誤りはエラーで返す") {
    val r = Rig()
    assertEquals(r.host.beginFrame(0L), Left(SolfegeError.InvalidState("Idle", "Uninit")))
    assertEquals(r.host.recycleUi(), Left(SolfegeError.InvalidState("Idle", "Uninit")))
    r.ok(r.host.init())
    assertEquals(r.host.init(), Left(SolfegeError.InvalidState("Uninit", "Idle")))
    assertEquals(r.host.endFrame(), Left(SolfegeError.InvalidState("InFrame", "Idle")))
    assert(r.click(Id.fromRaw(1L)).isLeft)
    r.ok(r.host.beginFrame(0L))
    assertEquals(r.host.beginFrame(0L), Left(SolfegeError.InvalidState("Idle", "InFrame")))
    assert(r.host.shutdown().isLeft)
    r.ok(r.host.endFrame()): Unit
    r.ok(r.host.shutdown())
    assertEquals(r.flaky.live, 0)
    assertEquals(r.host.beginFrame(0L), Left(SolfegeError.Shutdown))
    assertEquals(r.host.shutdown(), Left(SolfegeError.Shutdown))
  }

  test("差分が上限を超えたら捨てて、次のフレームで全量を取り直す") {
    // 1 行 = ADD + 文字列 (BEGIN + CHUNK) の 3 パッチ。snapshot は行ごとに 3、差分は ADD ぶんだけ増えない
    val r = Rig(cfg = HostConfig(limits = Limits(maxPatches = 400)))
    r.putHero("a", 1, "剣")
    r.ok(r.host.init())
    r.frame()(): Unit
    val before = r.host.tree.dump()
    // 値の変化だけで溢れさせる: 60 個の品名を毎回すべて入れ替える
    def bag(tag: String, n: Int) = r.putHero("a", 1, (0 until n).map(i => s"$tag$i" * 9)*)
    bag("ア", 40) // 9 文字 × 3 バイト + 数字 = 2 チャンク以上
    val f1 = r.ok(r.frame()(r.click(r.find("剣").id): Unit))
    if f1.discarded then
      assertEquals(r.host.tree.dump(), before) // 途中まで当てない
      assertEquals(f1.events, 1)               // イベントは有効
      val f2 = r.frame()()
      f2 match
        case Right(f) => assert(f.snapshot && !f.discarded)
        case Left(e)  => fail(e.message)
    assertEquals(r.texts.count(_.startsWith("ア")), 40)
  }

  test("full snapshot 自体が上限を超えたら諦め、ゲームは続く") {
    val r = Rig(cfg = HostConfig(limits = Limits(maxPatches = 60)))
    r.ok(r.host.init())
    r.frame()(): Unit
    r.ok(r.host.topics.put(Wire.big, Array(500L)))
    val f = r.ok(r.frame()())
    assert(f.discarded && f.needsNextFrame)
    r.frame()() match
      case Left(SolfegeError.BridgeOverflow(n)) => assert(n > 1000, s"$n")
      case x                                    => fail(x.toString)
    assertEquals(r.host.health, UiHealth.Stopped)
    assertEquals(r.faults.map(_._2).toList, List(0))
    assert(r.faults.head._1 match { case SolfegeError.UiGivenUp(_: SolfegeError.BridgeOverflow) => true; case _ => false })
    for _ <- 0 until 3 do
      val f = r.ok(r.frame()(assertEquals(r.ok(r.click(Id.fromRaw(1L))), false)))
      assert(!f.uiRan && !f.needsNextFrame)
    assertEquals(r.host.tree.nodeCount, 0)
  }

  test("停止したフレームのうちに作り直し、最新の状態から描き直す") {
    var broken = Option.empty[String]
    val r = Rig(plan = n => if broken.contains(n) then { broken = None; Some(Flaky.trap()) } else None)
    r.putHero("a", 5, "剣", "盾")
    r.ok(r.host.init())
    r.frame()(): Unit
    // 入力の途中で止まる → 同じフレームの endFrame までに新しい UI が描く
    broken = Some("event")
    r.putHero("b", 6, "剣", "盾", "弓")
    val f = r.ok(r.frame() {
      assertEquals(r.click(r.find("剣").id), Left(Flaky.trap()))
      assertEquals(r.ok(r.click(r.find("盾").id)), false) // 以後の入力は消費されない
    })
    assert(f.uiRan && f.snapshot)
    assertEquals(r.host.instanceGen, 2)
    assertEquals(r.faults.toList, List((Flaky.trap(), 2)))
    assertEquals(r.texts.take(4), Vector("b HP6", "剣", "盾", "弓"))
    assertEquals(r.used.toList, Nil)
    // 新しい UI も普通に動く
    r.frame()(r.click(r.find("弓").id): Unit): Unit
    assertEquals(r.used.toList, List((2, 1)))
  }

  test("作ったばかりのインスタンスが画面を組み立てるフレームだけ、init と同じ制限になる") {
    var trap = false
    val r = Rig(n => if n == "end_frame" && trap then Some(Flaky.trap()) else None)
    r.ok(r.host.init())
    r.ok(r.host.topics.put(Wire.point, Array(1L, 2L, 7L)))
    r.ok(r.host.topics.put(Wire.late, Array(5L)))
    r.ok(r.frame()()): Unit
    assertEquals(r.flaky.arms.toList, List(true, true)) // 途中で購読した topic の 2 巡目も組み立てのうち
    r.flaky.arms.clear()
    r.ok(r.host.topics.put(Wire.point, Array(1L, 3L, 7L)))
    r.ok(r.frame()()): Unit
    assertEquals(r.flaky.arms.toList, List(false))
    // 止まったら作り直したインスタンスで組み立て直す。それもやり遂げられなければ、次のインスタンスでも同じ
    r.flaky.arms.clear()
    trap = true
    r.ok(r.host.topics.put(Wire.point, Array(1L, 4L, 7L)))
    assert(r.frame()().isLeft)
    assert(r.frame()().isLeft)
    assertEquals(r.flaky.arms.toList, List(false, true))
    trap = false
    r.ok(r.frame(1_100)()): Unit
    r.ok(r.host.topics.put(Wire.point, Array(1L, 5L, 7L)))
    r.ok(r.frame()()): Unit
    assertEquals(r.flaky.arms.toList, List(false, true, true, true, false)) // 作り直した後も 2 巡目まで
    assertEquals(r.texts(1), "1,5")
  }

  test("再起動は 0 / 1 / 5 秒の間隔で 3 回まで。60 秒以内に 4 回目が来たら諦める") {
    var failNext = false
    val r = Rig(plan = n => if failNext && n == "end_frame" then { failNext = false; Some(Flaky.trap(10)) } else None)
    r.putHero("a", 1)
    r.ok(r.host.init())
    r.frame()(): Unit
    def crash(): Unit =
      failNext = true
      r.putHero("a", r.host.instanceGen * 100 + r.faults.size)
      assertEquals(r.frame()(), Left(Flaky.trap(10)))
    def framesUntilBack(): Int =
      var n = 0
      while r.host.health == UiHealth.Restarting && n < 10_000 do
        r.ok(r.frame(10)()): Unit
        n += 1
      n
    crash() // 1 回目はすぐ戻る
    assertEquals(r.host.health, UiHealth.Running)
    r.frame()(): Unit
    crash()
    assertEquals(r.host.health, UiHealth.Restarting)
    assert(r.texts.nonEmpty) // 待っている間は最後の画面のまま
    assertEquals(framesUntilBack(), 100)
    crash()
    assertEquals(framesUntilBack(), 500)
    assertEquals(r.faults.map(_._2).toList, List(2, 1, 0))
    crash()
    assertEquals(r.host.health, UiHealth.Stopped)
    assertEquals(r.faults.last, (SolfegeError.UiGivenUp(Flaky.trap(10)), 0))
    assertEquals(r.flaky.live, 0)
    val n = r.flaky.count("instantiate")
    for _ <- 0 until 100 do r.ok(r.frame(1000)()): Unit
    assertEquals(r.flaky.count("instantiate"), n)
  }

  test("60 秒より前の停止は数えない") {
    var failNext = false
    val r = Rig(plan = n => if failNext && n == "end_frame" then { failNext = false; Some(Flaky.trap()) } else None)
    r.ok(r.host.init())
    r.frame()(): Unit
    for i <- 0 until 10 do
      failNext = true
      r.putHero("a", i + 1)
      assert(r.frame(61_000)().isLeft)
      assertEquals(r.host.health, UiHealth.Running)
      r.ok(r.frame()()): Unit
      assertEquals(r.texts.head, s"a HP${i + 1}")
    assert(r.faults.forall(_._2 == 2))
  }

  test("init で止まる UI も回数を数えて諦める。設定や版の誤りは初期化の失敗として返す") {
    val r = Rig(plan = n => if n == "init" then Some(Flaky.trap()) else None)
    r.ok(r.host.init()) // 最初の再起動も失敗し、次は 1 秒後
    assertEquals(r.host.health, UiHealth.Restarting)
    while r.host.health == UiHealth.Restarting do r.ok(r.frame(100)()): Unit
    assertEquals(r.host.health, UiHealth.Stopped)
    assertEquals(r.faults.map(_._2).toList, List(2, 1, 0, 0))
    assertEquals(r.flaky.count("instantiate"), 4)

    val abi = Rig()
    abi.flaky.instantiateError = () => Some(SolfegeError.AbiMismatch(0x10000, 0x20000))
    assertEquals(abi.host.init(), Left(SolfegeError.AbiMismatch(0x10000, 0x20000)))
    assertEquals(abi.host.phase, Phase.Uninit)

    val bad = Rig(cfg = HostConfig(locale = "にほんご"))
    assertEquals(bad.host.init(), Left(SolfegeError.ConfigInvalid("locale", "ASCII 8 文字まで")))
    assertEquals(bad.flaky.calls.toList, Nil)
  }

  test("不正なパッチは全体を拒否し、UI を作り直す") {
    val evil = new UiModule:
      private val inner = DirectModule.of(Wire.view())
      private var n = 0
      def close(): Unit = ()
      def instantiate(cfg: HostConfig): Result[SolfegeError, UiInstance] = inner.instantiate(cfg).map { i =>
        n += 1
        val mine = n
        new UiInstance:
          export i.{patches as _, *}
          private var frames = 0
          def patches: PatchSource =
            frames += 1
            val src = i.patches
            if mine > 1 || frames != 4 then src // run は 1 フレームに 2 回読む
            else
              val b = PatchBuffer()
              b.emit(Abi.Op.DeltaBegin, 0L, 2L, 0L)
              b.emit(Abi.Op.Remove, 0x1234L, 0L, 0L)
              b
      }
    var now = 0L
    val host = SolfegeHost(evil, HostConfig(), () => now)
    var seen = List.empty[(SolfegeError, Int)]
    host.onUiFault = (e, n) => seen ::= (e, n)
    assertEquals(host.init(), Right(()))
    host.beginFrame(0L): Unit
    assert(host.endFrame().isRight)
    val before = host.tree.dump()
    host.topics.put(Wire.point, Array(1L, 1L, 1L)): Unit
    host.beginFrame(0L): Unit
    host.endFrame() match
      case Left(SolfegeError.InvalidPatch(_, Abi.Op.Remove, 0x1234L)) => ()
      case x                                                         => fail(x.toString)
    assertEquals(host.tree.dump(), before)
    assertEquals(seen.map(_._2), List(2))
    now += 1
    host.beginFrame(0L): Unit
    assert(host.endFrame().exists(_.snapshot))
  }

  test("recycleUi: 画面はそのまま、安定キーのノードの状態は引き継ぐ。再起動の回数には数えない") {
    val r = Rig()
    r.putHero("a", 1, "剣")
    r.ok(r.host.init())
    r.frame()(): Unit
    // host が持つ状態 (スクロール位置など) は、snapshot を当て終えた瞬間に新しい Id へ移す
    var watched = Id.none
    r.host.tree.setListener(new TreeListener:
      export TreeListener.Ignore.{snapshotApplied as _, *}
      def snapshotApplied(): Unit = watched = r.host.tree.remap(watched)
    )
    for i <- 0 until 20 do
      val old = r.host.tree.dump(withIds = false)
      val bag = r.host.tree.root(Layer.Base).child(0).child(1).id
      watched = bag
      r.ok(r.host.recycleUi())
      assertEquals(r.host.instanceGen, i + 2)
      val f = r.ok(r.frame()())
      assert(f.snapshot)
      assertEquals(r.host.tree.dump(withIds = false), old)
      val now = r.host.tree.root(Layer.Base).child(0).child(1).id
      assertNotEquals(now.raw, bag.raw)
      assertEquals(watched.raw, now.raw)
    assertEquals(r.faults.toList, Nil)
  }

  test("UI の例外は報告されて動き続け、ログは行に戻る") {
    val r = Rig(v = column(
      text("ok"),
      box(onClick --> { _ =>
        Ui.debug("押された ✓")
        throw new IllegalStateException("だめ")
      })
    ))
    r.ok(r.host.init())
    r.frame()(): Unit
    val b = r.host.tree.root(Layer.Base).child(0).child(1).id
    r.frame()(r.click(b): Unit): Unit
    assert(r.reports.contains(UiReport.Log("押された ✓")), r.reports.toString)
    val err = r.reports.collect { case e: UiReport.CodeError => e }
    assertEquals(err.map(e => (e.node.raw, e.site)).toList, List((b.raw, UiErrorSite.Handler)))
    assertEquals(err.head.classHash, Fnv.string("java.lang.IllegalStateException"))
    assertEquals(r.faults.toList, Nil)
  }

  test("いつどこで止まっても、戻った後の画面は最新の状態から作ったものと同じ (乱数 150 本)") {
    var total = 0
    for seed <- 1 to 150 do
      val rnd = Random(seed)
      var odds = 0.0
      val r = Rig(
        plan = _ => if rnd.nextDouble() < odds then Some(Flaky.trap(rnd.nextInt(17))) else None,
        cfg = HostConfig(restart = RestartPolicy(maxRestarts = Int.MaxValue / 2, backoffMs = Vector(0L, 20L, 50L)))
      )
      r.ok(r.host.init())
      def mutate(): Unit = rnd.nextInt(6) match
        case 0 => r.putHero("abcい".take(rnd.nextInt(5)), rnd.nextInt(100), (0 until rnd.nextInt(5)).map(i => s"品$i" * rnd.nextInt(4))*)
        case 1 => r.ok(r.host.topics.put(Wire.point, Array(rnd.nextInt(9).toLong, 0L, if rnd.nextBoolean() then 7L else 0L)))
        case 2 => r.ok(r.host.topics.put(Wire.many, Array.fill(10)(rnd.nextLong(1000L))))
        case 3 => r.ok(r.host.topics.put(Wire.big, Array(rnd.nextLong(12L))))
        case 4 => r.host.recycleUi(): Unit // 作り直しの途中で止まることもある
        case _ => ()
      odds = 0.02
      for _ <- 0 until 60 do
        mutate()
        r.frame(rnd.nextInt(40).toLong) {
          if rnd.nextInt(3) == 0 then
            val ts = r.texts
            if ts.nonEmpty then r.click(r.find(ts(rnd.nextInt(ts.size))).id): Unit
          if rnd.nextInt(4) == 0 then mutate()
        }: Unit
      odds = 0.0
      var n = 0
      while n < 20 || r.host.health != UiHealth.Running do
        r.frame(100)(): Unit
        n += 1
        assert(n < 200, "戻ってこない")
      val got = r.host.tree.dump(withIds = false)
      val faults = r.faults.size
      total += faults
      // 同じ topic を持つ新しい UI と比べる
      r.ok(r.host.recycleUi())
      r.frame()(): Unit
      assertEquals(got, r.host.tree.dump(withIds = false), s"seed $seed (停止 $faults 回)")
    assert(total > 500, s"停止の回数が少なすぎる: $total")
  }
