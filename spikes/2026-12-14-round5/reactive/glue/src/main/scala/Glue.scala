package solfege.glue

import scala.scalajs.wasm
import scala.scalajs.wasm.annotation.{WasmExport, WasmImport}

/** Scala 3 側が実装する。 */
trait Ui {
  def init(): Int
  def benchFrame(scenario: Int, frame: Int): Int
  def stat(k: Int): Long
}

private[glue] object HostRaw {
  @WasmImport("solfege", "emit_patch")
  def emitPatch(op: Int, id: Long, a: Long, b: Long): Unit = wasm.native
}

object Host {
  @inline def emitPatch(op: Int, id: Long, a: Long, b: Long): Unit = HostRaw.emitPatch(op, id, a, b)
}

object Glue {
  var ui: Ui = null
  @WasmExport("solfege_abi_version")
  def abiVersion(): Int = 1
  @WasmExport("solfege_init")
  def init(): Int = ui.init()
  @WasmExport("bench_frame")
  def benchFrame(scenario: Int, frame: Int): Int = ui.benchFrame(scenario, frame)
  @WasmExport("stat")
  def stat(k: Int): Long = ui.stat(k)
}
