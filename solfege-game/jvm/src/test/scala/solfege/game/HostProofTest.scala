package solfege.game

import scala.util.control.NoStackTrace

import munit.Assertions.{assertEquals, fail}

import solfege.gfx.{Gfx, GlyphPages, ImageData, Scene}
import solfege.host.*
import solfege.ir.*
import solfege.layout.{AbsoluteLayout, LayoutEngine, LayoutError, Measure, Rects}
import solfege.proof.{Proof, ProofRandom}
import solfege.text.{FakeEngine, TextEngine}

/** Lean で証明した流れ (`proofs/Solfege/Host.lean`) と、`SolfegeHost` とそれを包む `Solfege` が、同じ出来事に同じ順で同じ反応をすること。
  *
  * 外の世界 (UI・レイアウト・ゲームの関数・時計) は、何番目に何を聞かれたかで決まる乱数で答える偽物。答え方は `proofs/Answers/Host.lean` と同じにしてある。
  * Lean の側で「してはならないこと」としたものは、ここでは偽物が見張る。
  */
class HostProofTest extends munit.FunSuite:
  test("UI の寿命とフレームの流れが、証明した関数と同じ順に進む") {
    val seen = new Array[Int](256)
    Proof.lines("host").foreach { line =>
      val r = HostProof(line.takeWhile(_ != ' ').toInt, seen)
      r.run(_ => ())
      assertEquals(r.answer, line)
    }
    // 空振りしていないこと: 外の世界に聞くことと知らせることの、どの種類も起きている
    val kinds = (10 to 18).toList ++ (20 to 26) ++ List(30, 31, 40, 41) ++ (49 to 53) ++ List(60, 99)
    val rare  = kinds.filter(seen(_) < 200)
    assertEquals(rare, Nil, kinds.map(k => s"$k: ${seen(k)}").mkString(", "))
  }

/** ゲームが呼ぶもの */
private enum Call derives CanEqual:
  case Init, Shutdown, Recycle, BeginFrame, Event, EndFrame, Draw, Resync
  case Resize(good: Boolean, other: Boolean)
  case Put(topic: Int)

private enum Sent derives CanEqual:
  case Asked, Heavy, Nothing, Snapshot, Delta, Broken

private object Call:
  def draw(rnd: ProofRandom): Call =
    val k = rnd.below(14)
    val t = rnd.below(32)
    val good = rnd.chance(80)
    val other = rnd.chance(50)
    k match
      case 0     => Init
      case 1     => Shutdown
      case 2     => Recycle
      case 3     => BeginFrame
      case 4 | 5 => Event
      case 6     => EndFrame
      case 7     => Draw
      case 8 | 9 => Resize(good, other)
      case 10    => Resync
      case _     => Put(t)

  /** 次に呼ぶもの。ふだんは正しい順に呼び、ときどき外れる。 */
  def choose(p: Phase, rnd: ProofRandom): Call =
    val odd = rnd.chance(12)
    val any = draw(rnd)
    val k = rnd.below(10)
    if odd then any
    else
      p match
        case Phase.Uninit  => Init
        case Phase.Idle    => BeginFrame
        case Phase.InFrame => if k < 5 then EndFrame else if k < 8 then Event else any
        case _             => any

/** 外の世界の答え 1 つ */
private final class Reply(seed: Int, what: Int, rnd: ProofRandom):
  private val rough = Array(1, 4, 12)(seed % 3)
  private val k = rnd.below(1000)
  val again = rnd.chance(85)
  private val v = rnd.below(1000)
  private val x = rnd.below(4)
  private val usual = rnd.chance(85)
  private val a, b = rnd.next()
  private val s = rnd.below(100)
  val lost = rnd.chance(3)
  private val many = rnd.chance(25)
  private val n = rnd.below(4)
  private val busy = rnd.chance(40)
  private val m = rnd.below(3)
  val acts: List[Call] = List.fill(if busy then m + 1 else 0)(Call.draw(rnd))
  val raises = rnd.chance(6)
  private val t = rnd.below(100)
  private val d = rnd.below(1000000).toLong

  private val risk = what match
    case 10 => 30
    case 11 => 1
    case 12 => 20
    case _  => 5
  val ok = rough * risk <= k
  val value: Int = what match
    case 11 => if v < rough then 2 + x % 2 else if v < 200 then 1 else 0
    case 12 => if v < 10 * rough then x + 1 else 0
    case _  => if v < 400 then x else 0
  val subs: Int = if usual then Array(0, 0x7, 0xffff, -1, 0x80000101)(seed % 5) else (a & b).toInt
  val sent: Sent =
    if s < 84 then Sent.Asked else if s < 88 then Sent.Heavy else if s < 92 then Sent.Nothing else if s < 95 then Sent.Snapshot else if s < 98 then Sent.Delta else Sent.Broken
  val count: Int = if many then n + 1 else 0
  val spent: Long = if t < 70 then 0L else if t < 90 then 20L * d else if t < 98 then 3000L * d else 60000L * d

/** ゲームの関数が投げる例外 */
private object Raised extends RuntimeException("ゲームの関数の例外") with NoStackTrace

/** 作ってから片付けるまで */
private final class Life(seed: Int, base: Long, seen: Array[Int]):
  private val cfg = HostConfig(surfaceWidth = HostProof.Side, surfaceHeight = HostProof.Side, restart = seed % 5 match
    case 0 => RestartPolicy(60_000L, 3, Vector(0L, 1_000L, 5_000L))
    case 1 => RestartPolicy(2_000L, 1, Vector(0L))
    case 2 => RestartPolicy(10_000L, 0, Vector(100L))
    case 3 => RestartPolicy(500L, 5, Vector(0L, 0L, 200L, 1_000L))
    case _ => RestartPolicy(30_000L, 40, Vector(20L, 0L))
  )
  var now = 0L
  var asked, made, arms = 0
  var trace = 0L
  /** 次に頼む画面は全体か (host の `needFull`) */
  private var full = true
  private var released = false
  private var live = Option.empty[One]
  private var puts = 0L

  private def note(what: Int): Unit =
    seen(what & 0xff) += 1
    trace = Proof.mix(trace ^ what)
  private def ask(what: Int): Reply =
    val r = Reply(seed, what, ProofRandom(base + asked * 0x9e3779b97f4a7c15L))
    asked += 1
    now += r.spent
    note(what)
    r
  /** ゲームの関数が呼ばれた。 */
  private def told(what: Int): Unit =
    val a = ask(what)
    a.acts.foreach(call)
    if a.raises then throw Raised

  private def reason(a: Reply): SolfegeError =
    if a.again then SolfegeError.UiFault(FaultKind.EngineError, "乱数") else SolfegeError.InitFailed("乱数")
  private def words(t: Int): Int = Array(3, 1, 4, 5, 3, 8, 9, 2)(t % 8)

  private final class One extends UiInstance:
    private var last = Option.empty[Reply] // 直前の呼び出しの答え
    private var armed = true
    private var frames = 0L
    private var gen = 0
    private def alive(): Unit = assert(live.contains(this), "閉じたインスタンスに触った")
    private def ask(what: Int): Boolean =
      alive()
      assert(last.forall(_.ok), "失敗したインスタンスを呼んだ")
      assert(armed, "制限時間を設定せずに呼んだ")
      val a = Life.this.ask(what)
      last = Some(a)
      a.ok
    private def answer: Reply =
      alive()
      last.getOrElse(fail("まだ何も呼んでいない"))

    def setConfig(key: Int, v: Long): Boolean =
      if key == Abi.ConfigKey.InstanceGen then gen = v.toInt
      ask(11)
    def init(): Boolean =
      val ok = ask(12)
      if ok && answer.value == 0 then
        armed = false
        full = true
      ok
    def shutdown(): Unit = ask(13): Unit
    def beginFrame(dtUs: Long, flags: Int): Boolean =
      full = (flags & Abi.FrameFlag.FullSnapshot) != 0
      frames += 1
      ask(if full then 15 else 14)
    def event(kind: Int, target: Long, a: Long, b: Long): Boolean = ask(if kind == HostProof.resizeKind then 18 else 16)
    def stateBegin(topic: Int, version: Int, len: Int): Boolean =
      assertEquals(len, words(topic) * 8)
      ask(23 + 256 * topic)
    def stateChunk(a: Long, b: Long, c: Long, d: Long): Boolean = ask(24)
    def stateCommit(): Boolean = ask(25)
    def pushState(topic: Int, version: Int, a: Long, b: Long, c: Long): Boolean = ask(26 + 256 * topic)
    def endFrame(): Boolean =
      val ok = ask(17)
      armed = false
      ok
    def value: Int = answer.value
    def fault: SolfegeError =
      assert(!answer.ok, "失敗していないのに理由を読んだ")
      reason(answer)
    def arm(building: Boolean): Unit =
      alive()
      assert(last.forall(_.ok), "失敗したインスタンスを続けようとした")
      note(if building then 21 else 20)
      arms += 1
      armed = true
    def patches: PatchSource =
      val out = PatchBuffer()
      /** 画面いっぱいの箱を重ねる。上限を超える数なら、描ききれない。 */
      def snapshot(layers: Int = 0): Unit =
        val base = Id.layer(gen, Layer.Base)
        out.emit(Abi.Op.SnapshotBegin, 0L, frames, layers.toLong)
        for i <- 0 until layers do
          val id = Id.make(gen, 0, Layer.Count + i)
          def set[V](prop: Prop[?, V], v: V)(using Bits[V]): Patch = Patch.set(id, prop, v)
          PatchCodec.encodeAll(
            List(Patch.Add(id, base, i, NodeKind.Box), set(Props.Width, Dim.px(HostProof.Side.toFloat)), set(Props.Height, Dim.px(HostProof.Side.toFloat)), set(Props.PositionType, Position.Absolute), set(Props.BackgroundColor, Color.rgb(0xff0000))),
            out
          )
        out.emit(Abi.Op.SnapshotEnd, 0L, frames, 0L)
      def delta(): Unit = out.emit(Abi.Op.DeltaBegin, 0L, frames, 0L)
      answer.sent match
        case Sent.Asked    => if full then snapshot() else delta()
        case Sent.Heavy    => if full then snapshot(Scene.MaxCover + 2) else delta()
        case Sent.Nothing  => ()
        case Sent.Snapshot => snapshot()
        case Sent.Delta    => delta()
        case Sent.Broken   => out.emit(Abi.Op.DeltaBegin, 0L, frames + 1, 0L)
      out
    def overflowed: Int = if answer.lost then 1 else 0
    def notices: PatchSource =
      val out = PatchBuffer()
      for i <- 0 until answer.count do
        i % 3 match
          case 0 => out.emit(HostProof.known.kind, 0L, 0L, 0L)
          case 1 => out.emit(HostProof.known.kind + 1, 0L, 0L, 0L)
          case _ => out.emit(Abi.NoticeKind.UiError, 0L, UiErrorSite.Handler.code.toLong << 32, 0L)
      out
    def subscriptions: Int =
      alive()
      last.fold(0)(_.subs)
    def setClock(ms: Long): Unit = alive()
    def drainLogs(f: String => Unit): Unit =
      alive()
      for _ <- 0 until Life.this.ask(49).count do
        alive()
        f("ログ")
    def fuelUsed: Long =
      alive()
      0L
    def close(): Unit =
      alive()
      note(22)
      live = None

  private val module = new UiModule:
    def instantiate(cfg: HostConfig): Result[SolfegeError, UiInstance] =
      assert(!released && live.isEmpty, "2 つ目のインスタンスを作ろうとした")
      val a = ask(10)
      made += 1
      if a.ok then
        val u = One()
        live = Some(u)
        Right(u)
      else Left(reason(a))
    def close(): Unit = ()

  private val layout = new LayoutEngine:
    private val inner = AbsoluteLayout(Measure.none)
    def run(tree: RetainedTree, width: Float, height: Float): Either[LayoutError, Boolean] =
      assert(!released, "解放したレイアウトを使った")
      inner.run(tree, width, height): Unit
      // いつも「動いた」と答えて、毎フレーム描き直させる
      if ask(30).ok then Right(true) else Left(LayoutError.TooMuchWork(0))
    def rects: Rects = inner.rects
    def invalidate(): Unit = inner.invalidate()
    def close(): Unit = inner.close()

  private val gpu = new Gfx:
    private def alive(): Unit = assert(!released, "解放した GPU の資源を使った")
    def loadAtlas(atlas: Int, image: ImageData): Either[String, Unit] = Right(())
    def unloadAtlas(atlas: Int): Unit = ()
    def uploadGlyphs(pages: GlyphPages): Either[String, Unit] =
      alive()
      Right(pages.clean())
    def upload(scene: Scene): Either[String, Unit] =
      alive()
      Right(note(31))
    def draw(scene: Scene, width: Int, height: Int): Either[String, Int] =
      alive()
      Right(scene.batchCount)
    def close(): Unit = alive()
  private val ui = Solfege(SolfegeHost(module, cfg, () => now), layout, TextEngine(FakeEngine()), gpu, () => now, { () =>
    note(60)
    released = true
  })
  ui.host.onUiFault = (e, left) =>
    e match
      case _: SolfegeError.UiGivenUp => told(40)
      case _                         => told(41 + 256 * left)
  ui.host.on(HostProof.known)(_ => told(51))
  ui.host.onReport =
    case UiReport.Log(_)             => told(50)
    case UiReport.UnknownEvent(_)    => told(52)
    case UiReport.CodeError(_, _, _, _) => told(53)

  def phase: Phase = ui.host.phase
  def status: Long = phase.ordinal + 8L * ui.host.health.ordinal + (if ui.host.attached then 32L else 0L) + 64L * ui.host.instanceGen

  private def result(r: Result[SolfegeError, Int]): Unit = r match
    case Right(n) => note(128 + n)
    case Left(e) =>
      note(64 + (e match
        case _: SolfegeError.InvalidState                                => 1
        case SolfegeError.Shutdown                                       => 2
        case _: (SolfegeError.InitFailed | SolfegeError.ConfigInvalid)   => 3
        case _: SolfegeError.UiFault                                     => 4
        case _: SolfegeError.InvalidPatch                                => 5
        case _: SolfegeError.BridgeOverflow                              => 6
        case _: SolfegeError.UiGivenUp                                   => 7
        case e                                                           => throw AssertionError(s"思わぬエラー: ${e.message}")
      ))

  private def call(c: Call): Unit = c match
    case Call.Init       => result(ui.init().map(_ => 0))
    case Call.Shutdown   => result(ui.shutdown().map(_ => 0))
    case Call.Recycle    => result(ui.recycleUi().map(_ => 0))
    case Call.BeginFrame => result(ui.beginFrame(16_000L).map(_ => 0))
    case Call.Event      => result(ui.host.event(HostProof.click).map(if _ then 1 else 0))
    case Call.EndFrame =>
      result(ui.endFrame().map { i =>
        (if i.needsNextFrame then 1 else 0) + (if i.uiRan then 2 else 0) + (if i.snapshot then 4 else 0) + (if i.discarded then 8 else 0) + 16 * i.events
      })
    case Call.Draw => result(ui.draw().map(_ => 0))
    case Call.Resize(good, other) =>
      val w = ui.host.surfaceWidth
      result(ui.resize(if !good then 0 else if other then 2 * HostProof.Side - 1 - w else w, HostProof.Side).map(_ => 0))
    case Call.Resync =>
      ui.host.resync()
      full = true
    case Call.Put(t) =>
      puts += 1
      result(ui.topics.put(NumTopic(t, words(t)), Array.fill(words(t))(puts)).map(_ => 0))

  /** ゲームの関数が投げた例外は、呼んだ所で受け止める。 */
  def step(c: Call): Unit =
    try call(c)
    catch case Raised => note(99)

final class HostProof(seed: Int, seen: Array[Int]):
  import Proof.add

  private var hash = 0L
  private var asked, made, arms = 0

  def run(say: String => Unit): Unit =
    val rnd = ProofRandom(7000L + seed)
    for k <- 0 until 12 do
      val life = Life(seed, rnd.next(), seen)
      for i <- 0 until 60 do
        val c = Call.choose(life.phase, rnd)
        life.step(c)
        hash = add(add(hash, life.trace), life.status)
        say(s"$k.$i ${HostProof.name(c)}: ${life.status}, 聞いた数 ${life.asked}, 作った数 ${life.made}, 区切り ${life.arms}, 時刻 ${life.now}, 要約 ${Proof.hex(life.trace)}")
      asked += life.asked
      made += life.made
      arms += life.arms

  def answer: String = s"$seed $asked $made $arms ${Proof.hex(hash)}"

object HostProof:
  /** ゲームが受け取ると登録した、UI からのイベント */
  val known = AppEvent[Unit](0x1001)
  val click = Event.Action(Id.layer(1, Layer.Base), ActionKind.Activate, InputSource.Pointer, Vec2.zero)
  /** 画面の 1 辺 (px)。これより小さい画面では、塗れる量は面積で決まらない (`Scene.MinSurface`)。 */
  val Side = 2000
  val resizeKind: Int = EventCodec.encode(Event.Resize(Vec2.zero, 1f)).kind

  private def name(c: Call): String = c match
    case Call.Resize(good, other) => s"resize $good $other"
    case Call.Put(t)              => s"put $t"
    case Call.BeginFrame          => "beginFrame"
    case Call.EndFrame            => "endFrame"
    case c                        => c.toString.toLowerCase

  /** 1 つの種について、呼び出しごとの様子を出す (`lake exe answers host <種>` と見比べる)。 */
  def main(args: Array[String]): Unit = HostProof(args(0).toInt, new Array[Int](256)).run(println)
