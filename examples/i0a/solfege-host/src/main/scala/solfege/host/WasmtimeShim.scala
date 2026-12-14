package solfege.host

import scala.scalanative.unsafe.*

/** solfege_wasmtime.c (wasmtime v51 C API の shim) への FFI。1 ライブラリ 1 ファイル (SPEC §19)。
  * ハンドルは C 側の構造体へのポインタで、Scala 側は中身を触らない。
  */
@extern
private[host] object WasmtimeShim:
  type Engine = Ptr[Byte]
  type Module = Ptr[Byte]
  type Inst   = Ptr[Byte]

  def slf_now_ns(): CLongLong = extern
  def slf_rss_kb(): CLong     = extern

  def slf_engine_new(fuel: CInt, epoch: CInt, epochIntervalUs: CInt, errbuf: CString, errcap: CInt): Engine = extern
  def slf_engine_free(e: Engine): Unit = extern
  def slf_feature_probe(bytes: Ptr[Byte], len: CSize): CInt = extern

  def slf_module_compile(e: Engine, bytes: Ptr[Byte], len: CSize, errbuf: CString, errcap: CInt): Module = extern
  def slf_module_serialize(m: Module, out: Ptr[Ptr[Byte]], outlen: Ptr[CSize], errbuf: CString, errcap: CInt): CInt = extern
  def slf_bytes_free(p: Ptr[Byte]): Unit = extern
  def slf_module_deserialize(e: Engine, bytes: Ptr[Byte], len: CSize, errbuf: CString, errcap: CInt): Module = extern
  def slf_module_free(m: Module): Unit = extern

  def slf_inst_new(
      e: Engine, m: Module, memLimit: CLongLong, initDeadlineTicks: CUnsignedLongLong, initFuel: CUnsignedLongLong,
      patchCap: CInt, eventCap: CInt, hostCallLimit: CLongLong, seed: CUnsignedLongLong,
      stage: Ptr[CInt], errbuf: CString, errcap: CInt
  ): Inst = extern
  def slf_inst_free(in: Inst): Unit = extern
  def slf_probe_abi_version(
      e: Engine, m: Module, memLimit: CLongLong, initDeadlineTicks: CUnsignedLongLong, initFuel: CUnsignedLongLong,
      version: Ptr[CInt], errbuf: CString, errcap: CInt
  ): CInt = extern

  def slf_call(in: Inst, idx: CInt, args: Ptr[CLongLong], ret: Ptr[CLongLong]): CInt = extern
  def slf_frame_reset(in: Inst): Unit = extern
  def slf_set_deadline(e: Engine, in: Inst, ticks: CUnsignedLongLong): Unit = extern
  def slf_set_fuel(e: Engine, in: Inst, fuel: CUnsignedLongLong): Unit = extern
  def slf_get_fuel(e: Engine, in: Inst): CUnsignedLongLong = extern
  def slf_patches(in: Inst): Ptr[CLongLong] = extern
  def slf_patch_len(in: Inst): CInt = extern
  def slf_patch_overflow(in: Inst): CInt = extern
  def slf_events(in: Inst): Ptr[CLongLong] = extern
  def slf_event_len(in: Inst): CInt = extern
  def slf_subscriptions(in: Inst): CUnsignedInt = extern
  def slf_set_clock(in: Inst, virtualClock: CInt, ms: CLongLong): Unit = extern
  def slf_trap_code(in: Inst): CInt = extern
  def slf_message(in: Inst): CString = extern
  def slf_patch_hash(in: Inst, h: CUnsignedLongLong): CUnsignedLongLong = extern
