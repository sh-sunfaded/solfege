package solfege.game

import org.scalacheck.Gen
import org.scalacheck.Prop.forAll

import solfege.ir.*

class NodeSetTest extends munit.ScalaCheckSuite:
  private inline val Slots = 12
  /** 番号 0 〜 Slots - 1 について、同じ番号の別の要素を 3 つずつ。 */
  private val nodes: Vector[Vector[TreeNode]] =
    val tree = RetainedTree()
    tree.expectInstance(1)
    val root = Id.layer(1, Layer.Base)
    def id(i: Int, slot: Int) = Id.make(1, slot, Layer.Count + i * 40) // 置き場が伸びるように、番号を離す
    val generations = (0 until 3).toVector.map { g =>
      val b = PatchBuffer()
      if g == 0 then PatchCodec.encodeAll(List(Patch.SnapshotBegin(1, 0), Patch.SnapshotEnd(1)), b)
      else PatchCodec.encode(Patch.DeltaBegin(g + 1), b)
      if g > 0 then PatchCodec.encodeAll((0 until Slots).map(i => Patch.Remove(id(i, g - 1))).filter(_ => g > 1), b)
      if g > 0 then PatchCodec.encodeAll((0 until Slots).map(i => Patch.Add(id(i, g), root, 0, NodeKind.Box)), b)
      assertEquals(tree.apply(b, g + 1), PatchError.Ok)
      if g == 0 then Vector.fill(Slots)(tree.noNode) else (0 until Slots).toVector.map(i => tree.find(id(i, g)))
    }
    generations.tail

  property("足す・外す・絞る・空にするを繰り返しても、番号で引く Map と同じ中身になる") {
    val op = Gen.zip(Gen.frequency(6 -> 0, 4 -> 1, 1 -> 2, 1 -> 3), Gen.choose(0, Slots - 1), Gen.choose(0, 1))
    forAll(Gen.listOfN(60, op)) { ops =>
      val s    = NodeSet()
      var want = Map.empty[Int, TreeNode]
      ops.foreach { (what, i, g) =>
        val n = nodes(g)(i)
        what match
          case 0 =>
            s.add(n)
            want += n.index -> n
          case 1 =>
            s.remove(n)
            if want.get(n.index).exists(_ eq n) then want -= n.index
          case 2 =>
            val before = s.toVector
            s.retain(_.index % 3 != i % 3)
            want = want.filter((k, _) => k % 3 != i % 3)
            assertEquals(s.toVector.map(_.id.raw), before.filter(_.index % 3 != i % 3).map(_.id.raw), "並びは変えない")
          case _ =>
            s.clear()
            want = Map.empty
        assertEquals(s.length, want.size)
        assertEquals(s.nonEmpty, want.nonEmpty)
        assertEquals(s.toVector.map(_.id.raw).toSet, want.values.map(_.id.raw).toSet)
        for row <- nodes; m <- row do assertEquals(s.has(m), want.get(m.index).exists(_ eq m))
      }
    }
  }
