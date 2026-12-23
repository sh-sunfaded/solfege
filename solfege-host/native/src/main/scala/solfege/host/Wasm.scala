package solfege.host

import scala.scalanative.libc.stdlib
import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*

import solfege.ir.{Abi, PatchSource, UiLogDecoder}

import WasmtimeShim.*

/** 単調増加の時計と、計測用のメモリ使用量。 */
object Clock:
  def nowNs(): Long = slf_now_ns()
  /** このプロセスが使っているメモリ。Linux は常駐量、Windows は確保量。 */
  def memoryKiB(): Long = slf_memory_kb()

private inline val ErrCap = 512
private def withErr[A](f: CString => A): (A, String) =
  val buf = stackalloc[CChar](ErrCap)
  !buf = 0.toByte
  val a = f(buf)
  (a, fromCString(buf))

/** 配列の中身を C に渡す。空の配列でも有効なポインタになる。 */
private def withBytes[A](b: Array[Byte])(f: (Ptr[Byte], CSize) => A): A =
  if b.length == 0 then f(stackalloc[Byte](1), 0.toCSize) else f(b.at(0), b.length.toCSize)

/** C が確保したバイト列を写し取って解放する。 */
private def takeBytes(what: String)(f: (Ptr[Ptr[Byte]], Ptr[CSize], CString) => CInt): Result[SolfegeError, Array[Byte]] =
  val out = stackalloc[Ptr[Byte]]()
  val len = stackalloc[CSize]()
  val (rc, err) = withErr(buf => f(out, len, buf))
  if rc != 0 then Left(SolfegeError.InitFailed(s"$what: $err"))
  else
    val a = new Array[Byte]((!len).toInt)
    if a.length > 0 then
      val _ = scala.scalanative.libc.string.memcpy(a.at(0), !out, !len)
    slf_bytes_free(!out)
    Right(a)

/** wasmtime の Engine の設定。.cwasm は、これが同じ Engine でしか読めない (SPEC §9)。 */
final case class EngineConfig(fuel: Boolean, epoch: Boolean, epochIntervalMs: Int, target: String)

object EngineConfig:
  def of(cfg: HostConfig): EngineConfig = EngineConfig(cfg.fuel, true, cfg.epochIntervalMs, "")
  /** 配布用の .cwasm を作るときの設定。CPU 機能をその OS の下限に合わせる。 */
  def baseline(cfg: HostConfig): EngineConfig = of(cfg).copy(target = baselineTarget)
  private def baselineTarget: String =
    if scala.scalanative.meta.LinktimeInfo.isWindows then "x86_64-pc-windows-msvc" else "x86_64-unknown-linux-gnu"

/** wasmtime の Engine。使い終わったら `close` する (epoch のスレッドが止まる)。 */
final class WasmEngine private (private[host] val ptr: WasmtimeShim.Engine, val config: EngineConfig):
  private var closed = false
  def close(): Unit =
    if !closed then
      closed = true
      slf_engine_free(ptr)

object WasmEngine:
  def create(cfg: EngineConfig): Result[SolfegeError, WasmEngine] = Zone {
    val (p, err) = withErr(buf =>
      slf_engine_new(if cfg.fuel then 1 else 0, if cfg.epoch then 1 else 0, cfg.epochIntervalMs * 1000, toCString(cfg.target), buf, ErrCap)
    )
    if p == null then Left(SolfegeError.InitFailed(s"engine: $err")) else Right(WasmEngine(p, cfg))
  }

object Sha256:
  /** 16 進 64 文字 (小文字)。`portable` は CPU の SHA 命令を使わない経路の試験用。 */
  def hex(data: Array[Byte], portable: Boolean = false): String = withBytes(data)((p, n) => hex(p, n, portable))

  private[host] def hex(data: Ptr[Byte], len: CSize, portable: Boolean): String =
    val out = stackalloc[Byte](32)
    slf_sha256(data, len, out, if portable then 1 else 0): Unit
    val sb = new StringBuilder(64)
    var i = 0
    while i < 32 do
      sb += "0123456789abcdef".charAt((out(i) >> 4) & 15)
      sb += "0123456789abcdef".charAt(out(i) & 15)
      i += 1
    sb.toString

/** 必要な wasm の機能 (1 つずつ切った wasmtime で検証が通るかで調べる)。 */
final case class WasmFeatures(gc: Boolean, exceptions: Boolean, tailCall: Boolean, functionReferences: Boolean, valid: Boolean)
object WasmFeatures:
  def probe(wasm: Array[Byte]): WasmFeatures =
    val m = withBytes(wasm)((p, n) => slf_feature_probe(p, n))
    WasmFeatures((m & 1) != 0, (m & 2) != 0, (m & 4) != 0, (m & 8) != 0, m >= 0)

/** 事前コンパイル済みのコードと、その SHA-256。 */
final case class Precompiled(cwasm: Array[Byte], sha256: String)

/** wasmtime で動く UI モジュール。 */
final class WasmModule private (ptr: WasmtimeShim.Module, engine: WasmEngine, override val loadedBy: LoadPath) extends UiModule:
  private var closed = false
  def close(): Unit =
    if !closed then
      closed = true
      slf_module_free(ptr)

  /** .cwasm の中身。 */
  def serialize(): Result[SolfegeError, Array[Byte]] =
    takeBytes("serialize")((out, len, buf) => slf_module_serialize(ptr, out, len, buf, ErrCap))

  def instantiate(cfg: HostConfig): Result[SolfegeError, UiInstance] =
    val lim = stackalloc[CLongLong](8)
    lim(0) = cfg.memoryLimitMiB.toLong << 20
    lim(1) = (cfg.initDeadlineMs / engine.config.epochIntervalMs).toLong
    lim(2) = cfg.initFuel
    lim(3) = cfg.limits.maxHostCalls.toLong
    lim(4) = cfg.limits.maxPatches.toLong
    lim(5) = cfg.limits.maxEvents.toLong
    lim(6) = cfg.seed
    lim(7) = Abi.Major.toLong
    val stage = stackalloc[CInt]()
    val version = stackalloc[CInt]()
    val (p, err) = withErr(buf => slf_inst_new(engine.ptr, ptr, lim, stage, version, buf, ErrCap))
    if p != null then
      val v = !version
      if (v & 0xffff) > Abi.Minor then
        slf_inst_free(p)
        Left(SolfegeError.AbiMismatch(Abi.Version, v))
      else Right(WasmInstance(engine.ptr, p, cfg, engine.config))
    else
      (!stage) match
        case 2 => Left(SolfegeError.AbiMismatch(Abi.Version, !version))
        case 4 => Left(SolfegeError.UiFault(FaultKind.WasmTrap(!version), err))
        case 5 => Left(SolfegeError.UiFault(FaultKind.ScalaException, err))
        case _ => Left(SolfegeError.InitFailed(err))

object WasmModule:
  /** テキスト形式 (.wat) を .wasm に直す。試験と道具用。 */
  def fromWat(wat: Array[Byte]): Result[SolfegeError, Array[Byte]] =
    takeBytes("wat")((out, len, buf) => withBytes(wat)((p, n) => slf_wat2wasm(p, n, out, len, buf, ErrCap)))

  def compile(engine: WasmEngine, wasm: Array[Byte]): Result[SolfegeError, WasmModule] =
    withBytes(wasm)((p, n) => compile(engine, p, n, LoadPath.Compiled))

  private def compile(engine: WasmEngine, wasm: Ptr[Byte], len: CSize, by: LoadPath): Result[SolfegeError, WasmModule] =
    val (m, err) = withErr(buf => slf_module_compile(engine.ptr, wasm, len, buf, ErrCap))
    if m == null then Left(SolfegeError.InitFailed(s"compile: $err")) else Right(WasmModule(m, engine, by))

  /** wasmtime は .cwasm の中身を信用して実行する。出どころの確かなものだけを渡すこと。 */
  def deserialize(engine: WasmEngine, cwasm: Array[Byte]): Result[SolfegeError, WasmModule] =
    withBytes(cwasm)((p, n) => deserialize(engine, p, n))

  private def deserialize(engine: WasmEngine, cwasm: Ptr[Byte], len: CSize): Result[SolfegeError, WasmModule] =
    val (m, err) = withErr(buf => slf_module_deserialize(engine.ptr, cwasm, len, buf, ErrCap))
    if m == null then Left(SolfegeError.InitFailed(s"deserialize: $err")) else Right(WasmModule(m, engine, LoadPath.Precompiled))

  /** .cwasm を SHA-256 で確かめてから読む。合わない・読めないときは .wasm をその場でコンパイルする (SPEC §9 N6)。 */
  def load(engine: WasmEngine, pre: Option[Precompiled], wasm: Array[Byte]): Result[SolfegeError, WasmModule] = pre match
    case None => compile(engine, wasm)
    case Some(c) => withBytes(c.cwasm)((p, n) => withBytes(wasm)((q, m) => verified(engine, p, n, c.sha256, q, m)))

  /** 実行ファイルに入れたもの (`solfege-precompile` の出力) を、`load` と同じ手順で読む。
    *
    * 入れずに呼ぶと、`slf_embedded_…` が見つからないというリンクのエラーになる。
    */
  def embedded(engine: WasmEngine): Result[SolfegeError, WasmModule] =
    val n, m = stackalloc[CSize]()
    val cwasm = EmbeddedShim.slf_embedded_cwasm(n)
    val wasm  = EmbeddedShim.slf_embedded_wasm(m)
    verified(engine, cwasm, !n, fromCString(EmbeddedShim.slf_embedded_sha256()), wasm, !m)

  private def verified(engine: WasmEngine, cwasm: Ptr[Byte], len: CSize, sha256: String, wasm: Ptr[Byte], wasmLen: CSize): Result[SolfegeError, WasmModule] =
    if Sha256.hex(cwasm, len, portable = false) != sha256.toLowerCase then compile(engine, wasm, wasmLen, LoadPath.Fallback("SHA-256 が一致しません"))
    else
      deserialize(engine, cwasm, len) match
        case Left(e) => compile(engine, wasm, wasmLen, LoadPath.Fallback(e.message))
        case ok      => ok

/** C のバッファ (op, id, a, b の 4 語ずつ) をその場で読む。 */
private final class RawRecords extends PatchSource:
  var at: Ptr[CLongLong] = null // 長さ 0 の間は読まれない
  var length = 0
  def op(i: Int): Int  = at(i * 4).toInt
  def id(i: Int): Long = at(i * 4 + 1)
  def a(i: Int): Long  = at(i * 4 + 2)
  def b(i: Int): Long  = at(i * 4 + 3)

private final class WasmInstance(engine: WasmtimeShim.Engine, inst: WasmtimeShim.Inst, cfg: HostConfig, ec: EngineConfig) extends UiInstance:
  private val args = stdlib.malloc(8.toCSize * sizeof[CLongLong]).asInstanceOf[Ptr[CLongLong]]
  private val ret  = stdlib.malloc(sizeof[CInt]).asInstanceOf[Ptr[CInt]]
  private val patchView = RawRecords()
  private val eventView = RawRecords()
  private val logDecoder = UiLogDecoder()
  private var rc = 0
  private var closed = false
  private var fuelGiven = 0L

  // §17 の表と同じ並び (slf_wasmtime.c の enum)
  private inline def call(inline idx: Int): Boolean =
    rc = slf_call(inst, idx, args, ret)
    rc == 0

  def setConfig(key: Int, v: Long): Boolean =
    args(0) = key.toLong
    args(1) = v
    call(1)
  def init(): Boolean = call(2)
  def shutdown(): Unit = call(3): Unit
  def beginFrame(dtUs: Long, flags: Int): Boolean =
    args(0) = dtUs
    args(1) = flags.toLong
    call(4)
  def event(kind: Int, target: Long, a: Long, b: Long): Boolean =
    args(0) = kind.toLong
    args(1) = target
    args(2) = a
    args(3) = b
    call(5)
  def stateBegin(topic: Int, version: Int, len: Int): Boolean =
    args(0) = topic.toLong
    args(1) = version.toLong
    args(2) = len.toLong
    call(6)
  def stateChunk(a: Long, b: Long, c: Long, d: Long): Boolean =
    args(0) = a
    args(1) = b
    args(2) = c
    args(3) = d
    call(7)
  def stateCommit(): Boolean = call(8)
  def pushState(topic: Int, version: Int, a: Long, b: Long, c: Long): Boolean =
    args(0) = topic.toLong
    args(1) = version.toLong
    args(2) = a
    args(3) = b
    args(4) = c
    call(9)
  def endFrame(): Boolean = call(10)

  def value: Int = !ret
  def fault: SolfegeError =
    val kind = rc match
      case 1 => FaultKind.WasmTrap(slf_trap_code(inst))
      case 2 => FaultKind.ScalaException
      case 4 => FaultKind.HostLimit
      case _ => FaultKind.EngineError
    SolfegeError.UiFault(kind, fromCString(slf_message(inst)))

  def arm(building: Boolean): Unit =
    val ms = if building then math.max(cfg.initDeadlineMs, cfg.frameDeadlineMs) else cfg.frameDeadlineMs
    fuelGiven = if building then math.max(cfg.initFuel, cfg.fuelPerFrame) else cfg.fuelPerFrame
    slf_frame_arm(engine, inst, (ms / ec.epochIntervalMs).toLong, fuelGiven)
  def patches: PatchSource =
    patchView.at = slf_patches(inst)
    patchView.length = slf_patch_len(inst)
    patchView
  def overflowed: Int = slf_patch_overflow(inst)
  def notices: PatchSource =
    eventView.at = slf_events(inst)
    eventView.length = slf_event_len(inst)
    eventView
  def subscriptions: Int = slf_subscriptions(inst)
  def setClock(ms: Long): Unit = slf_set_clock(inst, if cfg.virtualClock then 1 else 0, ms)
  def drainLogs(f: String => Unit): Unit =
    val n = slf_take_logs(inst)
    if n > 0 then
      val p = slf_logs(inst)
      var i = 0
      while i < n do
        logDecoder.push(p(i)).foreach(f)
        i += 1
  def fuelUsed: Long = if ec.fuel then fuelGiven - slf_fuel_left(engine, inst) else 0L
  def close(): Unit =
    if !closed then
      closed = true
      slf_inst_free(inst)
      stdlib.free(args)
      stdlib.free(ret)
