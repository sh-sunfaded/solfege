package solfege.glue

import scala.scalajs.wasm
import scala.scalajs.wasm.annotation.{WasmExport, WasmImport}

/** Scala 3 側が実装する。グルーは Scala 3 のコードを知らない。 */
trait Ui {
  def init(): Int
  def echo(x: Long): Long
  def event(kind: Int, target: Long, a: Long, b: Long): Int
  def endFrame(n: Int): Int
}

private[glue] object HostRaw {
  @WasmImport("solfege", "emit_patch")
  def emitPatch(op: Int, id: Long, a: Long, b: Long): Unit = wasm.native
  @WasmImport("solfege", "now_ms")
  def nowMs(): Long = wasm.native
}

/** Scala 3 から呼ぶ入口。@WasmImport の呼び出しは 2.13 側でだけ生成させる。 */
object Host {
  @inline def emitPatch(op: Int, id: Long, a: Long, b: Long): Unit = HostRaw.emitPatch(op, id, a, b)
  @inline def nowMs(): Long = HostRaw.nowMs()
}

object Glue {
  var ui: Ui = null

  @WasmExport("solfege_abi_version")
  def abiVersion(): Int = 1
  @WasmExport("solfege_init")
  def init(): Int = ui.init()
  @WasmExport("echo")
  def echo(x: Long): Long = ui.echo(x)
  @WasmExport("solfege_event")
  def event(kind: Int, target: Long, a: Long, b: Long): Int = ui.event(kind, target, a, b)
  @WasmExport("solfege_end_frame_n")
  def endFrameN(n: Int): Int = ui.endFrame(n)
}
