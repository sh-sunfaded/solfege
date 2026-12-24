package solfege.ir

import java.nio.file.{Files, Path}

/** Lean の証明 (`proofs/`) が使うプロパティの表を、コードの定数から描く。
  *
  * `proofs/Solfege/Table.lean` は、ここで描いたものと一字一句同じでなければならない (`AbiTableTest`)。
  * 書き直すときは `sbt "irJVM/Test/runMain solfege.ir.updateProofTable"`。
  */
object ProofTable:
  val file: Path = AbiTables.specFile.resolveSibling("proofs").resolve("Solfege").resolve("Table.lean")

  private def f32(v: Float): String = f"0x${java.lang.Float.floatToRawIntBits(v)}%08x"

  private def row(id: Int): String =
    import PropTable.*
    val dflt = if slotOf(id) >= 0 then default(id) else 0L
    val fields = List(
      typeOf(id).toString,
      f32(minOf(id)),
      f32(maxOf(id)),
      (0 to 2).filter(allowsUnit(id, _)).map(1 << _).sum.toString,
      kindMask(id).toString,
      groupOf(id).toString,
      s"(${slotOf(id)})",
      s"(${paintIndex(id)})",
      s"0x${java.lang.Long.toHexString(dflt)}"
    )
    s"  | $id => ⟨${fields.mkString(", ")}⟩ -- ${nameOf(id)}"

  def rendered: String =
    val ids = (0 until PropTable.MaxId).filter(PropTable.typeOf(_) != PropTable.TUnknown)
    s"""/-!
       |# プロパティの表 (`PropTable`)
       |
       |コードの定数から描いたもの。手で直さず、`sbt "irJVM/Test/runMain solfege.ir.updateProofTable"` で書き直す。
       |-/
       |namespace Solfege
       |
       |/-- 1 つのプロパティ。`lo` と `hi` は f32 のビット列。 -/
       |structure Row where
       |  vtype : Nat
       |  lo : UInt32
       |  hi : UInt32
       |  units : Nat
       |  kinds : Nat
       |  groups : Nat
       |  slot : Int
       |  paint : Int
       |  dflt : UInt64
       |
       |def maxId : Nat := ${PropTable.MaxId}
       |def slotCount : Nat := ${PropTable.slotCount}
       |def paintCount : Nat := ${PropTable.paintCount}
       |def textContent : Nat := ${Props.TextContent.id}
       |def keyProp : Nat := ${Props.Key.id}
       |/-- `propOfSlot` -/
       |def slotProps : List Nat :=
       |  [${(0 until PropTable.slotCount).map(PropTable.propOfSlot).mkString(", ")}]
       |
       |def row : Nat → Row
       |""".stripMargin + ids.map(row).mkString("\n") + """
  | _ => ⟨0, 0, 0, 0, 0, 0, (-1), (-1), 0⟩

end Solfege
"""

@main def updateProofTable(): Unit = Files.writeString(ProofTable.file, ProofTable.rendered): Unit
