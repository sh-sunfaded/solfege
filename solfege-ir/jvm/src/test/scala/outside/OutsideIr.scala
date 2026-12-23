package outside

import scala.compiletime.testing.{typeCheckErrors, Error}

/** `solfege.ir` の外から見たときに書けないこと。 */
object OutsideIr:
  val rawPatch: List[Error] = typeCheckErrors("solfege.ir.Patch.SetRaw(solfege.ir.Id.none, 12, 0, 123L)")
  val newProp: List[Error]  = typeCheckErrors("""new solfege.ir.Prop[solfege.ir.NodeKind, Int](12, "Width")""")
