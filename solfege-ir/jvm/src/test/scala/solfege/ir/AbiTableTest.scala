package solfege.ir

/** SPEC §17 の表とコードが一致していること (どちらかだけを変えると落ちる)。 */
class AbiTableTest extends munit.FunSuite:
  private val spec = AbiTables.read(AbiTables.specFile)

  AbiTables.rendered.foreach { (name, want) =>
    test(s"SPEC §17 の表 = コードから描いた表: $name") {
      val (a, b) = AbiTables.span(spec, name)
      assertNoDiff(spec.substring(a, b), want, "どちらが正しいか決めて直すこと。コードに合わせるなら runMain solfege.ir.updateSpecTables")
    }
  }

  test("Lean の証明が使う表 = コードから描いた表") {
    assertNoDiff(AbiTables.read(ProofTable.file), ProofTable.rendered, "runMain solfege.ir.updateProofTable で書き直し、証明が通ることを確かめる")
  }

  test("Abi.scala の定数がすべて表に載っている") {
    // `inline val` は実行時に残らないので、ソースから名前を集める
    val Obj = """  object (\w+):""".r
    val Const = """    inline val (\w+)\s*=.*""".r
    var cur = ""
    val found = AbiTables.read(AbiTables.specFile.resolveSibling("solfege-ir/shared/src/main/scala/solfege/ir/Abi.scala")).linesIterator.flatMap { line =>
      line match
        case Obj(n)   => cur = n; None
        case Const(n) => Some(cur -> n)
        case _        => None
    }.toList.groupMap(_._1)(_._2)
    assertEquals(found("ConfigKey"), AbiTables.config.map(_._1))
    assertEquals(found("EventKind").filterNot(Set("Last", "AppBase")).toSet, AbiTables.events.map(_._1).toSet)
    assertEquals(found("NoticeKind"), AbiTables.notices.map(_._1))
    val notOps = Set("ClassStruct", "ClassProp", "ClassString", "ClassHost", "ClassControl", "ClassIgnorable", "FlagUnset", "ChunkBytes")
    assertEquals(found("Op").filterNot(notOps), AbiTables.ops.map(_._1))
    val flags = List("ConfigResult", "FrameFlag", "EndFrameBit", "EventResultBit", "StateResult").flatMap(found)
    assertEquals(flags, AbiTables.flags.map(_._2))
  }

  test("値の重複がない") {
    def distinct(what: String, xs: List[Int]): Unit = assertEquals(xs.distinct.length, xs.length, what)
    distinct("config", AbiTables.config.map(_._2))
    distinct("op", AbiTables.ops.map(_._2))
    distinct("event", AbiTables.events.map(_._2))
    assertEquals(AbiTables.events.map(_._2).max, Abi.EventKind.Last)
    assert(AbiTables.events.forall(e => e._2 >= 1 && e._2 <= 30), "EventMask に載る範囲")
    assertEquals(Abi.Version, (Abi.Major << 16) | Abi.Minor)
  }

  test("列挙の code は 0 からの連番") {
    AbiTables.coded.foreach { (n, c) =>
      assertEquals(c.all.toList.map(_.code), c.all.indices.toList, n)
      c.all.foreach(v => assertEquals(c.fromCode(v.code), v, n))
    }
  }

  test("値の表はノードごとの 64bit マスクに収まる") {
    assert(PropTable.slotCount <= 64, PropTable.slotCount.toString)
    assert(4 * PropTable.paintCount <= 32, PropTable.paintCount.toString)
  }
