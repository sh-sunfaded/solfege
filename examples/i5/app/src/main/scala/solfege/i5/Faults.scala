package solfege.i5

import solfege.ir.*
import solfege.kit.Check
import solfege.layout.*

/** 計算できないとき。止まらずに理由を返し、矩形は前のまま残り、値を戻せば元どおりになること (SPEC §6)。 */
object Faults:
  private val Deep = 12

  def run(): Unit =
    Check.section("計算できないとき")

    // 割合の入れ子で大きさが f32 をあふれ、∞ - ∞ が非数になると、Yoga の検査が例外を投げる
    val huge = Watched(Words)
    huge.send((0 until Deep).flatMap(i => Vector(Patch.Add(id(i), if i == 0 then Id.layer(1, Layer.Base) else id(i - 1), 0, NodeKind.Box)) ++ size(i, 100f))*)
    huge.send(Patch.Add(id(Deep), id(3), 1, NodeKind.Box), Patch.set(id(Deep), Props.Height, Dim.px(20f)))
    Check(huge.run() == Right(true), s"$Deep 段の入れ子を計算できる")
    val before = huge.all
    huge.send((0 until Deep).flatMap(size(_, 1.0e6f))*)
    val failed = huge.run()
    Check(failed.isLeft, s"大きさがあふれると理由を返す (${failed.fold(identity, _.toString)})")
    Check(huge.all == before, "矩形は前のまま")
    Check(huge.run() == Right(false), "変化がなければ、計算し直そうともしない")
    huge.send(Patch.Add(id(Deep + 1), id(0), 0, NodeKind.Box), Patch.set(id(Deep + 1), Props.Height, Dim.px(8f)))
    Check(huge.run().isLeft && huge.all.take(before.length) == before && huge.all.last == Vector(0f, 0f, 0f, 0f), "直らないまま足した要素は、大きさ 0 のまま")
    huge.send(Patch.Remove(id(Deep + 1)))
    huge.send((0 until Deep).flatMap(size(_, 100f))*)
    Check(huge.run().isRight && huge.all == before, "値を戻せば元どおり")
    huge.close()

    // 文字を測る側の例外は、C++ のフレームを越えられない
    val text = Watched(new Measure:
      def apply(n: TreeNode, maxWidth: Float): Vec2 = if n.text.toString == "!" then throw IllegalStateException("測れない") else Words(n, maxWidth))
    text.send(Patch.Add(id(0), Id.layer(1, Layer.Base), 0, NodeKind.Text), Patch.text(id(0), Props.TextContent, "30,20"))
    Check(text.run() == Right(true), "文字を測れる")
    val was = text.all
    text.send(Patch.text(id(0), Props.TextContent, "!"))
    val thrown = text.run()
    Check(thrown.left.exists(_.contains("測れない")) && text.all == was, s"測る側の例外は理由として返る (${thrown.fold(identity, _.toString)})")
    text.send(Patch.text(id(0), Props.TextContent, "30,20"))
    Check(text.run().isRight && text.all == was, "測れるようになれば元どおり")
    text.close()

  private def id(i: Int): Id = Id.make(1, 1, i + Layer.Count)
  private def size(i: Int, percent: Float): Vector[Patch] =
    Vector(Patch.set(id(i), Props.Width, Dim.percent(percent)), Patch.set(id(i), Props.Height, Dim.percent(percent)),
      Patch.set(id(i), Props.MarginTop, Dim.percent(if percent > 100f then -percent else 1f)))

  /** 1 本の木と、その計算。 */
  private final class Watched(measure: Measure):
    private val tree   = RetainedTree()
    private val layout = YogaLayout.create(measure).fold(e => throw IllegalStateException(e), identity)
    private var frames = 0L
    tree.expectInstance(1)

    def send(ps: Patch*): Unit =
      frames += 1
      val b = PatchBuffer()
      PatchCodec.encodeAll(if frames == 1 then (Patch.SnapshotBegin(1, ps.count { case _: Patch.Add => true; case _ => false }) +: ps) :+ Patch.SnapshotEnd(1) else Patch.DeltaBegin(frames) +: ps, b)
      val e = tree.apply(b, frames)
      if e != PatchError.Ok then throw IllegalStateException(PatchError.describe(e))
    def run(): Either[String, Boolean] =
      val r = layout.run(tree, 400f, 300f)
      tree.clearDirty()
      r
    /** 番号の順の、すべての要素の矩形。 */
    def all: Vector[Vector[Float]] =
      def walk(n: TreeNode): Vector[TreeNode] = n +: (0 until n.childCount).toVector.flatMap(i => walk(n.child(i)))
      walk(tree.root(Layer.Base)).sortBy(_.index).map(n => Vector(layout.rects.x(n.index), layout.rects.y(n.index), layout.rects.w(n.index), layout.rects.h(n.index)))
    def close(): Unit = layout.close()
