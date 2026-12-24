package solfege.game

import scala.collection.mutable.ArrayBuffer

import solfege.ir.*
import solfege.proof.{Proof, ProofRandom}

/** Lean で証明した要素の集まり (`proofs/Solfege/NodeSet.lean`) と入力の置き場 (`proofs/Solfege/Input.lean`) が、実装と同じ動きをすること。
  *
  * 入力の作り方は `proofs/Answers/Parts.lean` と同じにしてある。
  */
class PartsProofTest extends munit.FunSuite:
  import Proof.add

  private inline val Slots = 40
  /** 番号 3 + i * 40 について、同じ番号の別の要素を 2 つずつ。 */
  private lazy val nodes: Vector[Vector[TreeNode]] =
    val tree = RetainedTree()
    tree.expectInstance(1)
    val root = Id.layer(1, Layer.Base)
    def id(i: Int, slot: Int) = Id.make(1, slot, Layer.Count + i * 40)
    def apply(gen: Int)(ps: Seq[Patch]): Unit =
      val b = PatchBuffer()
      PatchCodec.encodeAll(ps, b)
      assertEquals(tree.apply(b, gen), PatchError.Ok)
    apply(1)(List(Patch.SnapshotBegin(1, 0), Patch.SnapshotEnd(1)))
    (1 to 2).toVector.map { g =>
      val old = if g == 1 then Nil else (0 until Slots).toList.map(i => Patch.Remove(id(i, g - 1)))
      apply(g + 1)(Patch.DeltaBegin(g + 1) :: old ::: (0 until Slots).toList.map(i => Patch.Add(id(i, g), root, 0, NodeKind.Box)))
      (0 until Slots).toVector.map(i => tree.find(id(i, g)))
    }

  test("要素の集まりが、証明した関数と同じ中身・同じ並びになる") {
    val want = Proof.lines("parts").filter(_.startsWith("nodes "))
    assertEquals(want.length, 40)
    val got = want.indices.toVector.map { seed =>
      val r = ProofRandom(14000L + seed)
      val s = NodeSet()
      var h    = 0L
      var most = 0
      for _ <- 0 until 600 do
        val k = r.below(100)
        val i = r.below(1 + seed % 40)
        val n = nodes(r.below(2))(i)
        if k < 60 then s.add(n)
        else if k < 92 then s.remove(n)
        else if k < 98 then s.retain(_.index % 3 != i % 3)
        else s.clear()
        most = math.max(most, s.length)
        h = add(h, s.length * 2L + (if s.has(n) then 1 else 0))
        s.foreach(x => h = add(h, x.index * 2L + x.id.slotGen - 1))
      s"nodes $seed $most ${Proof.hex(h)}"
    }
    assertEquals(got, want)
  }

  // ---- 入力の置き場 ----
  private val spots =
    Array[Long](0, 0x3f800000, 0x40200000, 0xc0400000, 0x49742400, 0xc9742400, 0x49742410, 0x7fc00000, 0x7f800000, 0x40a00000, 0x40c00000, 0x40e00000)
  private val amounts = Array[Long](0, 0x3f800000, 0xbf800000, 0x3dcccccd, 0x3e4ccccd, 0xbe99999a, 0x7f7fffff, 0x7fc00000, 0x80000000)
  /** 移動とホイールのほかのもの。まとめられることも、捨てられることもない。 */
  private val others = Vector(
    Input.Down(1f, 2f), Input.Up(1f, 2f), Input.Leave, Input.KeyDown(KeyCode.Enter), Input.KeyUp(KeyCode.Enter), Input.AppFocus(true), Input.AppFocus(false)
  )

  private def bits(x: Float): Long = java.lang.Float.floatToIntBits(x) & 0xffffffffL
  private def float(x: Long): Float = java.lang.Float.intBitsToFloat(x.toInt)

  private def item(r: ProofRandom): Input =
    val k = r.below(100)
    val x = float(r.pick(spots))
    val y = float(r.pick(spots))
    val dx = float(r.pick(amounts))
    val dy = float(r.pick(amounts))
    val unit = WheelUnit.fromOrdinal(r.below(3))
    val mods = Mods.of(r.below(2))
    if k < 45 then Input.Move(x, y, mods) else if k < 75 then Input.Wheel(x, y, dx, dy, unit, mods) else others(k % 7)

  private def sum(e: Input): Long = e match
    case Input.Move(x, y, m) => Vector(bits(x), bits(y), m.value.toLong).foldLeft(1L)(add)
    case Input.Wheel(x, y, dx, dy, unit, m) =>
      Vector(bits(x), bits(y), bits(dx), bits(dy), unit.ordinal.toLong, m.value.toLong).foldLeft(2L)(add)
    case e => add(3L, others.indexOf(e).toLong)

  test("溜めた入力のまとめ方と処理の仕方が、証明した関数と同じになる") {
    val want = Proof.lines("parts").filter(_.startsWith("queue "))
    assertEquals(want.length, 60)
    val got = want.indices.toVector.map { seed =>
      val r   = ProofRandom(15000L + seed)
      val cap = Array(1, 2, 5, 16, 64)(seed % 5)
      val q   = InputQueue(cap)
      var h      = 0L
      var merged = 0
      var routed = 0
      for _ <- 0 until 1500 do
        val k = r.below(100)
        val e = item(r)
        if k < 85 then h = add(h, if q.push(e) then 1L else 0L)
        else if k < 92 then h = add(h, q.pop().fold(0L)(sum))
        else if k < 96 then
          val n = q.takeMerged()
          h = add(h, n.toLong)
          merged += n
        else
          // 使ったかどうかは、それまでに見た入力で決まる
          val out = ArrayBuffer.empty[Handled]
          var asked = 0
          q.drain(out) { x =>
            asked += 1
            h = add(h, sum(x))
            java.lang.Long.remainderUnsigned(h, 3L) == 0L
          }
          routed += asked
          h = add(h, asked.toLong)
          out.foreach(x => h = add(h, sum(x.input) + (if x.consumed then 1L else 0L)))
        assert(q.length <= cap)
        h = add(h, q.length.toLong)
      s"queue $seed $merged $routed ${Proof.hex(h)}"
    }
    assertEquals(got, want)
  }
