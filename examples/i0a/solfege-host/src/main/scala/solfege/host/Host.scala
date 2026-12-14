package solfege.host

import scala.scalanative.libc.stdlib
import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*

import solfege.ir.Abi
import solfege.ir.Abi.{ConfigKey, EndFrameBit, FrameFlag, Id, Op}

/** wasmtime Engine の設定 (SPEC §5.4)。本番は epoch のみ、fuel は決定性テストと上限用 (N9)。 */
final case class EngineConfig(fuel: Boolean, epoch: Boolean, epochIntervalUs: Int = 1000)

private inline val ErrCap = 512

private def withErr[A](f: CString => A): (A, String) = Zone {
  val buf = alloc[CChar](ErrCap)
  val a = f(buf)
  (a, fromCString(buf))
}

private def copyIn(bytes: Array[Byte]): Ptr[Byte] =
  val p = stdlib.malloc(math.max(bytes.length, 1).toUSize)
  var i = 0
  while i < bytes.length do
    p(i) = bytes(i)
    i += 1
  p

object Clock:
  /** CLOCK_MONOTONIC のナノ秒。 */
  def nowNs(): Long = WasmtimeShim.slf_now_ns()
  def rssKiB(): Long = WasmtimeShim.slf_rss_kb().toLong

trait Clock:
  def nowNs(): Long

final class Engine private (private[host] val ptr: WasmtimeShim.Engine, val config: EngineConfig):
  private var closed = false
  def close(): Unit =
    if !closed then
      closed = true
      WasmtimeShim.slf_engine_free(ptr)

object Engine:
  def create(cfg: EngineConfig): Result[SolfegeError, Engine] =
    val (p, err) = withErr(buf =>
      WasmtimeShim.slf_engine_new(if cfg.fuel then 1 else 0, if cfg.epoch then 1 else 0, cfg.epochIntervalUs, buf, ErrCap)
    )
    if p == null then Left(SolfegeError.InitFailed(s"engine: $err")) else Right(new Engine(p, cfg))

/** wasm-features の要否 (機能を 1 つずつ切った wasmtime で検証して判定)。 */
final case class WasmFeatures(gc: Boolean, exceptions: Boolean, tailCall: Boolean, functionReferences: Boolean, validWithAll: Boolean)

object WasmFeatures:
  def probe(bytes: Array[Byte]): WasmFeatures =
    val p = copyIn(bytes)
    val m = WasmtimeShim.slf_feature_probe(p, bytes.length.toUSize)
    stdlib.free(p)
    WasmFeatures((m & 1) != 0, (m & 2) != 0, (m & 4) != 0, (m & 8) != 0, (m & 0x80000000) == 0)

enum LoadPath:
  case Precompiled
  case JitCompiled
  case JitFallback(reason: String)

final class Module private (private[host] val ptr: WasmtimeShim.Module, val engine: Engine):
  private var closed = false
  def serialize(): Result[SolfegeError, Array[Byte]] = Zone {
    val out = alloc[Ptr[Byte]](1)
    val len = alloc[CSize](1)
    val (rc, err) = withErr(buf => WasmtimeShim.slf_module_serialize(ptr, out, len, buf, ErrCap))
    val res =
      if rc != 0 then Left(SolfegeError.InitFailed(s"serialize: $err"))
      else
        val n = (!len).toInt
        val arr = new Array[Byte](n)
        val src = !out
        var i = 0
        while i < n do
          arr(i) = src(i)
          i += 1
        WasmtimeShim.slf_bytes_free(src)
        Right(arr)
    res
  }
  def close(): Unit =
    if !closed then
      closed = true
      WasmtimeShim.slf_module_free(ptr)

object Module:
  def compile(engine: Engine, wasm: Array[Byte]): Result[SolfegeError, Module] =
    val p = copyIn(wasm)
    val (m, err) = withErr(buf => WasmtimeShim.slf_module_compile(engine.ptr, p, wasm.length.toUSize, buf, ErrCap))
    stdlib.free(p)
    if m == null then Left(SolfegeError.InitFailed(s"compile: $err")) else Right(new Module(m, engine))

  def deserialize(engine: Engine, cwasm: Array[Byte]): Result[SolfegeError, Module] =
    val p = copyIn(cwasm)
    val (m, err) = withErr(buf => WasmtimeShim.slf_module_deserialize(engine.ptr, p, cwasm.length.toUSize, buf, ErrCap))
    stdlib.free(p)
    if m == null then Left(SolfegeError.InitFailed(s"deserialize: $err")) else Right(new Module(m, engine))

  /** .cwasm を優先し、失敗したら JIT へフォールバックする (SPEC §9、N6)。 */
  def load(engine: Engine, cwasm: Option[Array[Byte]], wasm: Array[Byte]): Result[SolfegeError, (Module, LoadPath)] =
    cwasm match
      case Some(c) =>
        deserialize(engine, c) match
          case Right(m) => Right((m, LoadPath.Precompiled))
          case Left(e)  => compile(engine, wasm).map(m => (m, LoadPath.JitFallback(e.toString)))
      case None => compile(engine, wasm).map(m => (m, LoadPath.JitCompiled))

/** host 設定。既定値は SPEC §5.4 / §9 / §15.3。 */
final case class HostConfig(
    memoryLimitMiB: Int = 32,
    initDeadlineTicks: Long = 1000,
    frameDeadlineTicks: Long = 20, // 暴走検出用 (SPEC v0.10 §5.4。旧既定 4)
    initFuel: Long = 1_000_000_000L,
    fuelPerFrame: Long = 100_000_000L,
    maxPatchesPerFrame: Int = 20_000,
    maxHostCallsPerFrame: Long = 50_000L,
    maxEventsPerFrame: Int = 256,
    inputQueueCap: Int = 1024,
    seed: Long = 0x5eedL,
    virtualClock: Boolean = false,
    restartWindowNs: Long = 60_000_000_000L,
    maxRestarts: Int = 3,
    backoffNs: Vector[Long] = Vector(0L, 1_000_000_000L, 5_000_000_000L)
)

enum HostState:
  case Uninit, Idle, InFrame, Delivering, Faulted, Shutdown

final case class FrameInfo(
    needsNextFrame: Boolean,
    snapshot: Boolean,
    patches: Int,
    events: Int,
    discarded: Boolean
)

/** solfege-host の I0a 版: wasm インスタンスの生成・フレーム調停・状態機械・trap 復旧 (SPEC §5.3 / §15.3)。 */
final class SolfegeHost(val module: Module, val cfg: HostConfig, clock: Clock):
  import WasmtimeShim.*

  private val engine = module.engine
  private var inst: Inst = null
  private var st: HostState = HostState.Uninit
  private var instanceGen = 0
  private var fullPending = true
  private var restartTimes: List[Long] = Nil
  private var retryAtNs = 0L
  private var permanent = false
  private var virtualMs = 0L
  // 呼び出し用の引数領域は host の寿命と同じ Zone に置く
  private val zone = Zone.open()
  private val args: Ptr[CLongLong] = alloc[CLongLong](8)(using zone)
  private val ret: Ptr[CLongLong]  = alloc[CLongLong](1)(using zone)
  private val scratchInt: Ptr[CInt] = alloc[CInt](1)(using zone)
  // InFrame 外の入力キュー (SPEC §5.3。I0a は coalesce なし)
  private val queue = new Array[Long](cfg.inputQueueCap * 4)
  private var queueLen = 0

  /** Delivering 相でゲームへ配るコールバック。 */
  var onEvent: (Int, Long, Long, Long) => Unit = (_, _, _, _) => ()
  /** trap を検出したときの通知 (SPEC §15.3 onUiFault)。 */
  var onUiFault: (SolfegeError, Int) => Unit = (_, _) => ()

  // 計測値
  var patchHash: Long = 0L
  var committedPatches: Long = 0L
  var lastRecoveryNs: Long = 0L
  var lastInitNs: Long = 0L
  var lastFuelUsed: Long = 0L
  var lastFault: Option[SolfegeError] = None

  def state: HostState = st
  def currentInstanceGen: Int = instanceGen
  def isPermanentlyFaulted: Boolean = permanent
  def subscriptions: Int = if inst == null then 0 else slf_subscriptions(inst).toInt

  // ---- 低レベル呼び出し ----
  private inline def call(idx: Int): Int = slf_call(inst, idx, args, ret)
  private def kindOf(rc: Int): TrapKind = rc match
    case 1 => TrapKind.WasmTrap(slf_trap_code(inst))
    case 2 => TrapKind.ScalaException
    case 4 => TrapKind.HostLimit
    case _ => TrapKind.EngineError

  private object Ex:
    val AbiVersion = 0; val SetConfig = 1; val Init = 2; val Shutdown = 3; val BeginFrame = 4; val Event = 5
    val StateBegin = 6; val StateChunk = 7; val StateCommit = 8; val PushState = 9; val EndFrame = 10

  // ---- 生成と初期化 ----
  /** Uninit → Idle。instantiate (start 関数) → ABI 照合 → set_config → solfege_init。 */
  def init(): Result[SolfegeError, Unit] =
    if st != HostState.Uninit then Left(SolfegeError.InvalidState("Uninit", st.toString))
    else
      val t0 = clock.nowNs()
      createInstance() match
        case Right(()) =>
          lastInitNs = clock.nowNs() - t0
          Right(())
        case Left(e @ SolfegeError.Trapped(k, msg, _)) =>
          // init 時の trap も再起動回数に数える (§15.3)
          fault(k, msg)
        case Left(e) =>
          st = HostState.Faulted
          permanent = true
          lastFault = Some(e)
          Left(e)

  private def createInstance(): Result[SolfegeError, Unit] =
    instanceGen += 1
    val memLimit = cfg.memoryLimitMiB.toLong << 20
    val stage = scratchInt
    val (p, err) = withErr(buf =>
      slf_inst_new(
        engine.ptr, module.ptr, memLimit, cfg.initDeadlineTicks.toULong, cfg.initFuel.toULong,
        cfg.maxPatchesPerFrame, cfg.maxEventsPerFrame, cfg.maxHostCallsPerFrame, cfg.seed.toULong, stage, buf, ErrCap
      )
    )
    val stg = !stage
    if p == null then
      if stg == 2 then Left(abiProbe(err))
      else Left(SolfegeError.InitFailed(s"instantiate: $err"))
    else
      inst = p
      slf_set_clock(inst, if cfg.virtualClock then 1 else 0, virtualMs)
      setInitBudget()
      val rc = call(Ex.AbiVersion)
      if rc != 0 then initTrap(rc)
      else
        val v = (!ret).toInt
        if (v >>> 16) != Abi.Major || (v & 0xffff) > Abi.Minor then
          slf_inst_free(inst); inst = null
          Left(SolfegeError.AbiMismatch(Abi.Version, v))
        else
          val confs = Seq(
            ConfigKey.InstanceGen    -> instanceGen.toLong,
            ConfigKey.Seed           -> cfg.seed,
            ConfigKey.MemoryLimitMiB -> cfg.memoryLimitMiB.toLong,
            ConfigKey.FuelPerFrame   -> cfg.fuelPerFrame
          )
          val failed = confs.iterator.map { (k, v) =>
            args(0) = k.toLong; args(1) = v
            call(Ex.SetConfig)
          }.find(_ != 0)
          failed match
            case Some(rc) if rc != 0 => initTrap(rc)
            case _ =>
              val rc2 = call(Ex.Init)
              if rc2 != 0 then initTrap(rc2)
              else if (!ret) != 0 then
                slf_inst_free(inst); inst = null
                Left(SolfegeError.InitFailed(s"solfege_init returned ${!ret}"))
              else
                fullPending = true
                st = HostState.Idle
                Right(())

  private def initTrap(rc: Int): Result[SolfegeError, Unit] =
    val k = kindOf(rc)
    val msg = fromCString(slf_message(inst))
    slf_inst_free(inst); inst = null
    Left(SolfegeError.Trapped(k, msg, restartsLeft))

  private def abiProbe(createErr: String): SolfegeError =
    val v = scratchInt
    val (rc, err) = withErr(buf =>
      slf_probe_abi_version(engine.ptr, module.ptr, cfg.memoryLimitMiB.toLong << 20, cfg.initDeadlineTicks.toULong,
        cfg.initFuel.toULong, v, buf, ErrCap)
    )
    val ver = !v
    if rc == 0 && ((ver >>> 16) != Abi.Major || (ver & 0xffff) > Abi.Minor) then SolfegeError.AbiMismatch(Abi.Version, ver)
    else SolfegeError.InitFailed(s"abi: $createErr")

  private def setInitBudget(): Unit =
    slf_set_deadline(engine.ptr, inst, cfg.initDeadlineTicks.toULong)
    slf_set_fuel(engine.ptr, inst, cfg.initFuel.toULong)

  private def restartsLeft: Int = math.max(0, cfg.maxRestarts - restartTimes.size)

  // ---- trap 復旧 (§15.3) ----
  private def fault(kind: TrapKind, msg: String): Result[SolfegeError, Nothing] =
    val t0 = clock.nowNs()
    if inst != null then
      slf_frame_reset(inst) // 未配信の出力バッファを破棄
      slf_inst_free(inst)   // Store/Instance は作り直す (Module は再利用)
      inst = null
    queueLen = 0 // 入力キューを破棄
    restartTimes = (t0 :: restartTimes).filter(t => t0 - t < cfg.restartWindowNs)
    val left = cfg.maxRestarts - restartTimes.size
    val err = SolfegeError.Trapped(kind, msg, math.max(left, 0))
    lastFault = Some(err)
    st = HostState.Faulted
    if left < 0 then
      permanent = true // 恒久フォールバック (host 内蔵の静的表示へ)
      onUiFault(err, 0)
    else
      val waitNs = cfg.backoffNs(math.min(restartTimes.size - 1, cfg.backoffNs.size - 1))
      retryAtNs = t0 + waitNs
      onUiFault(err, left)
      if waitNs == 0L then restart(t0)
    Left(err)

  private def restart(t0: Long): Unit =
    createInstance() match
      case Right(()) => lastRecoveryNs = clock.nowNs() - t0
      case Left(SolfegeError.Trapped(k, m, _)) =>
        val _ = fault(k, m)
      case Left(e) =>
        lastFault = Some(e)
        permanent = true
        st = HostState.Faulted

  // ---- フレーム ----
  def beginFrame(dtUs: Long): Result[SolfegeError, Unit] =
    st match
      case HostState.Idle => doBeginFrame(dtUs)
      case HostState.Faulted =>
        if permanent then Left(SolfegeError.Unavailable(true))
        else if clock.nowNs() < retryAtNs then Left(SolfegeError.Unavailable(false))
        else
          restart(clock.nowNs())
          if st == HostState.Idle then doBeginFrame(dtUs) else Left(SolfegeError.Unavailable(permanent))
      case HostState.Shutdown => Left(SolfegeError.Shutdown)
      case other              => Left(SolfegeError.InvalidState("Idle", other.toString))

  private def doBeginFrame(dtUs: Long): Result[SolfegeError, Unit] =
    slf_frame_reset(inst)
    slf_set_deadline(engine.ptr, inst, cfg.frameDeadlineTicks.toULong) // deadline は begin_frame の前 (A13)
    slf_set_fuel(engine.ptr, inst, cfg.fuelPerFrame.toULong)
    if cfg.virtualClock then
      virtualMs += dtUs / 1000
      slf_set_clock(inst, 1, virtualMs)
    args(0) = dtUs
    args(1) = if fullPending then FrameFlag.FullSnapshot.toLong else 0L
    val rc = call(Ex.BeginFrame)
    if rc != 0 then fault(kindOf(rc), fromCString(slf_message(inst)))
    else
      st = HostState.InFrame
      // InFrame 外に届いた入力を順に処理する (consumed は不明扱い)
      var i = 0
      var res: Result[SolfegeError, Unit] = Right(())
      while i < queueLen && res.isRight do
        res = handleInput(queue(i * 4).toInt, queue(i * 4 + 1), queue(i * 4 + 2), queue(i * 4 + 3)).map(_ => ())
        i += 1
      queueLen = 0
      res

  /** InFrame 中の入力は同期処理し consumed を返す (SPEC §5.3 A3)。UI 不在中は素通し (false)。 */
  def handleInput(kind: Int, target: Long, a: Long, b: Long): Result[SolfegeError, Boolean] =
    st match
      case HostState.InFrame =>
        args(0) = kind.toLong; args(1) = target; args(2) = a; args(3) = b
        val rc = call(Ex.Event)
        if rc != 0 then fault(kindOf(rc), fromCString(slf_message(inst)))
        else Right(((!ret) & 1L) != 0L)
      case HostState.Faulted => Right(false)
      case HostState.Shutdown => Left(SolfegeError.Shutdown)
      case _ =>
        // InFrame 外: キューに積む。溢れたらゲームへ素通し (W4)
        if queueLen < cfg.inputQueueCap then
          queue(queueLen * 4) = kind.toLong; queue(queueLen * 4 + 1) = target
          queue(queueLen * 4 + 2) = a; queue(queueLen * 4 + 3) = b
          queueLen += 1
        Right(false)

  /** ≤24B の状態 push (§17 solfege_push_state)。 */
  def pushState(topic: Int, version: Int, a: Long, b: Long, c: Long): Result[SolfegeError, Int] =
    if st != HostState.InFrame then Left(SolfegeError.InvalidState("InFrame", st.toString))
    else
      args(0) = topic.toLong; args(1) = version.toLong; args(2) = a; args(3) = b; args(4) = c
      val rc = call(Ex.PushState)
      if rc != 0 then fault(kindOf(rc), fromCString(slf_message(inst))) else Right((!ret).toInt)

  /** 可変長の状態 push (state_begin / chunk / commit、32B/呼び出し)。 */
  def pushStateLongs(topic: Int, version: Int, payload: Array[Long]): Result[SolfegeError, Int] =
    if st != HostState.InFrame then Left(SolfegeError.InvalidState("InFrame", st.toString))
    else
      args(0) = topic.toLong; args(1) = version.toLong; args(2) = payload.length.toLong * 8
      var rc = call(Ex.StateBegin)
      var i = 0
      while rc == 0 && i < payload.length do
        var k = 0
        while k < 4 do
          args(k) = if i + k < payload.length then payload(i + k) else 0L
          k += 1
        rc = call(Ex.StateChunk)
        i += 4
      if rc == 0 then rc = call(Ex.StateCommit)
      if rc != 0 then fault(kindOf(rc), fromCString(slf_message(inst))) else Right((!ret).toInt)

  /** end_frame → バッファ検証 → commit → Delivering → Idle。 */
  def endFrame(): Result[SolfegeError, FrameInfo] =
    if st != HostState.InFrame then Left(SolfegeError.InvalidState("InFrame", st.toString))
    else
      val rc = call(Ex.EndFrame)
      if rc != 0 then fault(kindOf(rc), fromCString(slf_message(inst)))
      else
        val bits = (!ret).toInt
        val n = slf_patch_len(inst)
        val wasFull = fullPending
        if slf_patch_overflow(inst) > 0 then
          val dropped = n + slf_patch_overflow(inst)
          if wasFull then
            // snapshot 自体が上限超過: 致命 (A6)
            val e = SolfegeError.BridgeOverflow(dropped)
            fault(TrapKind.HostLimit, e.toString)
          else
            // そのフレームを破棄し、次 begin_frame に full を要求する
            slf_frame_reset(inst)
            fullPending = true
            st = HostState.Idle
            Right(FrameInfo((bits & EndFrameBit.WantsNextFrame) != 0, false, 0, 0, discarded = true))
        else
          validate(n) match
            case Some(e) => fault(TrapKind.HostLimit, e.toString)
            case None =>
              // commit
              patchHash = slf_patch_hash(inst, patchHash.toULong).toLong
              committedPatches += n
              if (bits & EndFrameBit.SnapshotComplete) != 0 then fullPending = false
              lastFuelUsed = if engine.config.fuel then cfg.fuelPerFrame - slf_get_fuel(engine.ptr, inst).toLong else 0L
              // Delivering: wasm が出したイベントをゲームへ配る (コールバック中の Solfege.* は次フレーム)
              st = HostState.Delivering
              val ne = slf_event_len(inst)
              val ev = slf_events(inst)
              var i = 0
              while i < ne do
                onEvent(ev(i * 4).toInt, ev(i * 4 + 1), ev(i * 4 + 2), ev(i * 4 + 3))
                i += 1
              st = HostState.Idle
              Right(FrameInfo((bits & EndFrameBit.WantsNextFrame) != 0, wasFull, n, ne, discarded = false))

  /** パッチの最小検証 (I0a): op class が既知、Id の instance_gen が現在の世代と一致 (N2)。 */
  private def validate(n: Int): Option[SolfegeError] =
    val p = slf_patches(inst)
    var i = 0
    var bad: Option[SolfegeError] = None
    while i < n && bad.isEmpty do
      val op = p(i * 4).toInt
      val id = p(i * 4 + 1)
      val cls = Op.opClass(op)
      if cls == Op.ClassControl then ()
      else if cls == Op.ClassStruct || cls == Op.ClassProp || cls == Op.ClassString || cls == Op.ClassHost then
        if Id.instanceGen(id) != instanceGen then bad = Some(SolfegeError.InvalidPatch(op, id, "instance_gen mismatch"))
      else if cls < 0x80 then bad = Some(SolfegeError.InvalidPatch(op, id, "unknown op class"))
      i += 1
    bad

  /** 直近フレームのパッチ (op, id, a, b) を読む (計測・テスト用)。 */
  def patchAt(i: Int): (Int, Long, Long, Long) =
    val p = slf_patches(inst)
    (p(i * 4).toInt, p(i * 4 + 1), p(i * 4 + 2), p(i * 4 + 3))

  def shutdown(): Result[SolfegeError, Unit] =
    st match
      case HostState.Shutdown => Left(SolfegeError.Shutdown)
      case HostState.Idle | HostState.Faulted | HostState.Uninit =>
        if inst != null then
          val _ = call(Ex.Shutdown)
          slf_inst_free(inst)
          inst = null
        st = HostState.Shutdown
        zone.close()
        Right(())
      case other => Left(SolfegeError.InvalidState("Idle", other.toString))
