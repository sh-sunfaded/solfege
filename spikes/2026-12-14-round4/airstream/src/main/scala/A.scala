import scala.scalajs.wasm.annotation.WasmExport
import com.raquo.airstream.state.Var
import com.raquo.airstream.ownership.ManualOwner
object A {
  val owner = new ManualOwner
  val v = Var(0)
  var seen = 0
  @WasmExport("bump") def bump(x: Int): Int = { v.set(x); seen }
  @WasmExport("init") def init(): Int = { v.signal.map(_ * 2).foreach(x => seen = x)(owner); 0 }
}
