package m
import scala.scalajs.wasm.annotation.WasmExport
object E {
  @WasmExport("echo")
  def echo(x: Long): Long = x + 1
}
