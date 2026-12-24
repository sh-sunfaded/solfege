package solfege.i5

import solfege.ir.*
import solfege.kit.Check
import solfege.layout.Measure

/** 計算できないとき。止まらずに理由を返し、矩形は前のまま残り、値を戻せば元どおりになること (SPEC §6)。 */
object Faults:
  import Watched.id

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
    Check(thrown.left.exists(_.toString.contains("測れない")) && text.all == was, s"測る側の例外は理由として返る (${thrown.fold(_.toString, _.toString)})")
    text.send(Patch.text(id(0), Props.TextContent, "30,20"))
    Check(text.run().isRight && text.all == was, "測れるようになれば元どおり")
    text.close()

  private def size(i: Int, percent: Float): Vector[Patch] =
    Vector(Patch.set(id(i), Props.Width, Dim.percent(percent)), Patch.set(id(i), Props.Height, Dim.percent(percent)),
      Patch.set(id(i), Props.MarginTop, Dim.percent(if percent > 100f then -percent else 1f)))
