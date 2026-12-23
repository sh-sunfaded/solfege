package solfege.host

import scala.scalanative.unsafe.*

/** slf_wasmtime.c / slf_platform.c / slf_sha256.c への FFI。1 ライブラリ 1 ファイル (SPEC §19)。
  * ハンドルは C 側の構造体へのポインタで、Scala 側は中身を触らない。
  */
@extern
private[host] object WasmtimeShim:
  type Engine = Ptr[Byte]
  type Module = Ptr[Byte]
  type Inst   = Ptr[Byte]
  /** slf_limits: memory_bytes, init_deadline_ticks, init_fuel, host_calls, patches, events, seed, abi_major (すべて 64bit)。 */
  type Limits = Ptr[CLongLong]

  def slf_now_ns(): CLongLong = extern
  def slf_memory_kb(): CLongLong = extern
  def slf_sha256(data: Ptr[Byte], len: CSize, out: Ptr[Byte], portable: CInt): CInt = extern

  def slf_engine_new(fuel: CInt, epoch: CInt, intervalUs: CInt, target: CString, errbuf: CString, errcap: CInt): Engine = extern
  def slf_engine_free(e: Engine): Unit = extern
  def slf_feature_probe(bytes: Ptr[Byte], len: CSize): CInt = extern

  def slf_module_compile(e: Engine, bytes: Ptr[Byte], len: CSize, errbuf: CString, errcap: CInt): Module = extern
  def slf_module_serialize(m: Module, out: Ptr[Ptr[Byte]], outlen: Ptr[CSize], errbuf: CString, errcap: CInt): CInt = extern
  def slf_wat2wasm(wat: Ptr[Byte], len: CSize, out: Ptr[Ptr[Byte]], outlen: Ptr[CSize], errbuf: CString, errcap: CInt): CInt = extern
  def slf_bytes_free(p: Ptr[Byte]): Unit = extern
  def slf_module_deserialize(e: Engine, bytes: Ptr[Byte], len: CSize, errbuf: CString, errcap: CInt): Module = extern
  def slf_module_free(m: Module): Unit = extern

  def slf_inst_new(e: Engine, m: Module, lim: Limits, stage: Ptr[CInt], version: Ptr[CInt], errbuf: CString, errcap: CInt): Inst = extern
  def slf_inst_free(in: Inst): Unit = extern
  def slf_call(in: Inst, idx: CInt, args: Ptr[CLongLong], ret: Ptr[CInt]): CInt = extern
  def slf_frame_arm(e: Engine, in: Inst, deadlineTicks: CLongLong, fuel: CLongLong): Unit = extern
  def slf_fuel_left(e: Engine, in: Inst): CLongLong = extern
  def slf_patches(in: Inst): Ptr[CLongLong] = extern
  def slf_patch_len(in: Inst): CInt = extern
  def slf_patch_overflow(in: Inst): CInt = extern
  def slf_events(in: Inst): Ptr[CLongLong] = extern
  def slf_event_len(in: Inst): CInt = extern
  def slf_logs(in: Inst): Ptr[CLongLong] = extern
  def slf_take_logs(in: Inst): CInt = extern
  def slf_subscriptions(in: Inst): CInt = extern
  def slf_set_clock(in: Inst, virtualClock: CInt, ms: CLongLong): Unit = extern
  def slf_trap_code(in: Inst): CInt = extern
  def slf_message(in: Inst): CString = extern
