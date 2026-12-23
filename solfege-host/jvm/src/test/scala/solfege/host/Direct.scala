package solfege.host

import scala.collection.mutable

import solfege.ir.*
import solfege.ui.{Element, Port, SolfegeApp, UiRuntime}

/** wasm を通さずに UI 層を直接つなぐ。UI 層は 1 つきりの object なので、同時に動かせるのは 1 つだけ。 */
final class DirectModule(app: () => SolfegeApp) extends UiModule:
  var created = 0
  def instantiate(cfg: HostConfig): Result[SolfegeError, UiInstance] =
    created += 1
    Port.reset()
    UiRuntime.shutdown()
    UiRuntime.install(app())
    Right(DirectInstance(cfg))
  def close(): Unit = ()

object DirectModule:
  def of(v: => Element): DirectModule = DirectModule(() =>
    new SolfegeApp:
      def view(): Element = v
  )

final class DirectInstance(cfg: HostConfig) extends UiInstance:
  private var ret = 0
  private var err: SolfegeError = SolfegeError.InitFailed("失敗していません")
  private val decoder = UiLogDecoder()

  @annotation.nowarn("id=E235") // wasm の境界と同じく、種類を問わず host 側のエラーに変える
  private def call(f: => Int): Boolean =
    try
      ret = f
      true
    catch
      case e: StackOverflowError =>
        err = SolfegeError.UiFault(FaultKind.WasmTrap(0), e.toString)
        false
      case e: Throwable =>
        err = SolfegeError.UiFault(FaultKind.ScalaException, e.toString)
        false

  def setConfig(key: Int, v: Long): Boolean = call(UiRuntime.setConfig(key, v))
  def init(): Boolean = call(UiRuntime.init())
  def shutdown(): Unit = UiRuntime.shutdown()
  def beginFrame(dtUs: Long, flags: Int): Boolean = call(UiRuntime.beginFrame(dtUs, flags))
  def event(kind: Int, target: Long, a: Long, b: Long): Boolean = call(UiRuntime.event(kind, target, a, b))
  def stateBegin(topic: Int, version: Int, len: Int): Boolean = call(UiRuntime.stateBegin(topic, version, len))
  def stateChunk(a: Long, b: Long, c: Long, d: Long): Boolean = call(UiRuntime.stateChunk(a, b, c, d))
  def stateCommit(): Boolean = call(UiRuntime.stateCommit())
  def pushState(topic: Int, version: Int, a: Long, b: Long, c: Long): Boolean = call(UiRuntime.pushState(topic, version, a, b, c))
  def endFrame(): Boolean = call(UiRuntime.endFrame())
  def value: Int = ret
  def fault: SolfegeError = err

  def arm(building: Boolean): Unit =
    Port.patches.clear()
    Port.notices.clear()
  // 上限を超えたぶんは host に届かない (C の shim と同じ)
  def overflowed: Int = math.max(0, Port.patches.length - cfg.limits.maxPatches)
  def patches: PatchSource =
    val src = Port.patches
    new PatchSource:
      def length: Int      = math.min(src.length, cfg.limits.maxPatches)
      def op(i: Int): Int  = src.op(i)
      def id(i: Int): Long = src.id(i)
      def a(i: Int): Long  = src.a(i)
      def b(i: Int): Long  = src.b(i)
  def notices: PatchSource =
    val src = Port.notices
    new PatchSource:
      def length: Int      = src.length
      def op(i: Int): Int  = src(i).kind
      def id(i: Int): Long = src(i).target
      def a(i: Int): Long  = src(i).a
      def b(i: Int): Long  = src(i).b
  def subscriptions: Int = Port.subscriptions
  def setClock(ms: Long): Unit = Port.clockMs = ms
  def drainLogs(f: String => Unit): Unit =
    Port.log.foreach(w => decoder.push(w).foreach(f))
    Port.log.clear()
  def fuelUsed: Long = 0L
  def close(): Unit = ()

/** 呼び出しの記録と、好きな所での故障。`plan` が Some を返した呼び出しは実行されずに失敗する。 */
final class Flaky(inner: UiModule, plan: String => Option[SolfegeError]) extends UiModule:
  val calls = mutable.ArrayBuffer.empty[String]
  /** 止まったインスタンスや閉じたインスタンスに触った呼び出し (あってはならない)。 */
  val misuse = mutable.ArrayBuffer.empty[String]
  /** `arm` に渡った値。 */
  val arms = mutable.ArrayBuffer.empty[Boolean]
  var instantiateError: () => Option[SolfegeError] = () => None
  var live = 0

  def count(name: String): Int = calls.count(_ == name)

  def instantiate(cfg: HostConfig): Result[SolfegeError, UiInstance] =
    calls += "instantiate"
    instantiateError() match
      case Some(e) => Left(e)
      case None =>
        inner.instantiate(cfg).map { i =>
          live += 1
          One(i)
        }
  def close(): Unit = inner.close()

  private final class One(i: UiInstance) extends UiInstance:
    private var dead: Option[SolfegeError] = None
    private var closed = false
    private def use(name: String): Unit = if closed || dead.nonEmpty then misuse += name
    private def call(name: String)(f: => Boolean): Boolean =
      use(name)
      calls += name
      plan(name) match
        case Some(e) =>
          dead = Some(e)
          false
        case None =>
          val ok = f
          if !ok then dead = Some(i.fault)
          ok
    def setConfig(key: Int, v: Long): Boolean = call("set_config")(i.setConfig(key, v))
    def init(): Boolean = call("init")(i.init())
    def shutdown(): Unit =
      use("shutdown")
      calls += "shutdown"
      i.shutdown()
    def beginFrame(dtUs: Long, flags: Int): Boolean = call("begin_frame")(i.beginFrame(dtUs, flags))
    def event(kind: Int, target: Long, a: Long, b: Long): Boolean = call("event")(i.event(kind, target, a, b))
    def stateBegin(topic: Int, version: Int, len: Int): Boolean = call("state_begin")(i.stateBegin(topic, version, len))
    def stateChunk(a: Long, b: Long, c: Long, d: Long): Boolean = call("state_chunk")(i.stateChunk(a, b, c, d))
    def stateCommit(): Boolean = call("state_commit")(i.stateCommit())
    def pushState(topic: Int, version: Int, a: Long, b: Long, c: Long): Boolean = call("push_state")(i.pushState(topic, version, a, b, c))
    def endFrame(): Boolean = call("end_frame")(i.endFrame())
    def value: Int = i.value
    def fault: SolfegeError = dead.getOrElse(i.fault)
    def arm(building: Boolean): Unit =
      use("arm")
      arms += building
      i.arm(building)
    def patches: PatchSource =
      use("patches")
      i.patches
    def overflowed: Int = i.overflowed
    def notices: PatchSource =
      use("notices")
      i.notices
    def subscriptions: Int = i.subscriptions
    def setClock(ms: Long): Unit = i.setClock(ms)
    def drainLogs(f: String => Unit): Unit =
      if closed then misuse += "drainLogs"
      i.drainLogs(f)
    def fuelUsed: Long = i.fuelUsed
    def close(): Unit =
      if closed then misuse += "close"
      closed = true
      live -= 1
      i.close()

object Flaky:
  def trap(code: Int = 9): SolfegeError = SolfegeError.UiFault(FaultKind.WasmTrap(code), "わざと止めた")
