package solfege.uiabi

import scala.scalajs.wasm
import scala.scalajs.wasm.annotation.{WasmExport, WasmImport}

// 境界モジュール solfege-ui-abi (Scala 2.13.18、SPEC v0.9 §3)。
// Scala 3.10.x のコンパイラが @WasmExport/@WasmImport を出力しないための暫定措置で、
// 宣言だけを置き、ロジックは Scala 3 側の Ui 実装へ数値で委譲する。Scala 3.11.0 で撤去する。
// シグネチャは SPEC §17 の正本表と一致させること。

/** Scala 3 側 (solfege-ui) が実装する。 */
trait Ui {
  def abiVersion(): Int
  def setConfig(key: Int, value: Long): Int
  def init(): Int
  def shutdown(): Unit
  def beginFrame(dtUs: Long, flags: Int): Int
  def event(kind: Int, target: Long, a: Long, b: Long): Int
  def stateBegin(topic: Int, version: Int, totalLen: Int): Int
  def stateChunk(a: Long, b: Long, c: Long, d: Long): Int
  def stateCommit(): Int
  def pushState(topic: Int, version: Int, a: Long, b: Long, c: Long): Int
  def endFrame(): Int
}

private[uiabi] object HostRaw {
  @WasmImport("solfege", "emit_patch")
  def emitPatch(op: Int, id: Long, a: Long, b: Long): Unit = wasm.native
  @WasmImport("solfege", "emit_event")
  def emitEvent(kind: Int, id: Long, a: Long, b: Long): Unit = wasm.native
  @WasmImport("solfege", "subscribe_state")
  def subscribeState(topic: Int): Int = wasm.native
  @WasmImport("solfege", "now_ms")
  def nowMs(): Long = wasm.native
  @WasmImport("solfege", "rng")
  def rng(): Long = wasm.native
}

/** Scala 3 から呼ぶ import の入口。@WasmImport の呼び出しは 2.13 側でだけ生成させる。 */
object Host {
  @inline def emitPatch(op: Int, id: Long, a: Long, b: Long): Unit = HostRaw.emitPatch(op, id, a, b)
  @inline def emitEvent(kind: Int, id: Long, a: Long, b: Long): Unit = HostRaw.emitEvent(kind, id, a, b)
  @inline def subscribeState(topic: Int): Int = HostRaw.subscribeState(topic)
  @inline def nowMs(): Long = HostRaw.nowMs()
  @inline def rng(): Long = HostRaw.rng()
}

/** export (host→wasm)。start 関数 (Scala.js の main) が ui を設定する。 */
object Exports {
  var ui: Ui = null

  @WasmExport("solfege_abi_version")
  def abiVersion(): Int = ui.abiVersion()
  @WasmExport("solfege_set_config")
  def setConfig(key: Int, value: Long): Int = ui.setConfig(key, value)
  @WasmExport("solfege_init")
  def init(): Int = ui.init()
  @WasmExport("solfege_shutdown")
  def shutdown(): Unit = ui.shutdown()
  @WasmExport("solfege_begin_frame")
  def beginFrame(dtUs: Long, flags: Int): Int = ui.beginFrame(dtUs, flags)
  @WasmExport("solfege_event")
  def event(kind: Int, target: Long, a: Long, b: Long): Int = ui.event(kind, target, a, b)
  @WasmExport("solfege_state_begin")
  def stateBegin(topic: Int, version: Int, totalLen: Int): Int = ui.stateBegin(topic, version, totalLen)
  @WasmExport("solfege_state_chunk")
  def stateChunk(a: Long, b: Long, c: Long, d: Long): Int = ui.stateChunk(a, b, c, d)
  @WasmExport("solfege_state_commit")
  def stateCommit(): Int = ui.stateCommit()
  @WasmExport("solfege_push_state")
  def pushState(topic: Int, version: Int, a: Long, b: Long, c: Long): Int = ui.pushState(topic, version, a, b, c)
  @WasmExport("solfege_end_frame")
  def endFrame(): Int = ui.endFrame()
}
