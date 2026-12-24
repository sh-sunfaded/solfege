package solfege.i5

import solfege.ir.*
import solfege.layout.*

/** 1 本の木と、その計算。 */
private[i5] final class Watched(measure: Measure):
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
  def run(): Either[LayoutError, Boolean] =
    val r = layout.run(tree, 400f, 300f)
    tree.clearDirty()
    r
  /** 番号の順の、すべての要素の矩形。 */
  def all: Vector[Vector[Float]] =
    def walk(n: TreeNode): Vector[TreeNode] = n +: (0 until n.childCount).toVector.flatMap(i => walk(n.child(i)))
    walk(tree.root(Layer.Base)).sortBy(_.index).map(n => Vector(layout.rects.x(n.index), layout.rects.y(n.index), layout.rects.w(n.index), layout.rects.h(n.index)))
  /** Yoga に計算し直させた回数と、文字の大きさを測った回数。 */
  def counts: (Long, Long) = (layout.runs, layout.measured)
  def close(): Unit = layout.close()

private[i5] object Watched:
  /** i 番目に足す要素の Id。 */
  def id(i: Int): Id = Id.make(1, 1, i + Layer.Count)
