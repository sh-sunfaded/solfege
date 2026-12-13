package repro

import scala.scalajs.wasm
import scala.scalajs.wasm.annotation.{WasmExport, WasmImport}

object Host {
  @WasmImport("env", "log_i32")
  def logI32(x: Int): Unit = wasm.native
}

object Exports {
  @WasmExport("add_one")
  def addOne(x: Int): Int = {
    Host.logI32(x)
    x + 1
  }
}
