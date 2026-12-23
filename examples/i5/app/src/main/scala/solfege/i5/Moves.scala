package solfege.i5

import solfege.ir.*
import solfege.kit.Check

/** 位置がずれただけのとき。Yoga に計算し直させずに置き直し、結果は、はじめから計算した場合と同じになること (SPEC §6.1)。
  *
  * ゲームでは、敵の名札や当たった数字が毎フレーム動く。
  */
object Moves:
  import Watched.id

  private val Tag   = 0 // 名札。中に文字がある
  private val Name  = 1
  private val Badge = 2 // 右下から決まるもの
  private val Row   = 3 // 流れの中のもの
  private val Next  = 4 // その次のもの

  def run(): Unit =
    Check.section("位置がずれただけのとき")
    val base = Vector(
      Patch.Add(id(Tag), Id.layer(1, Layer.Base), 0, NodeKind.Box), Patch.set(id(Tag), Props.PositionType, Position.Absolute),
      Patch.set(id(Tag), Props.PaddingLeft, Dim.px(4f)), Patch.set(id(Tag), Props.Left, Dim.px(40f)), Patch.set(id(Tag), Props.Top, Dim.px(50f)),
      Patch.Add(id(Name), id(Tag), 0, NodeKind.Text), Patch.text(id(Name), Props.TextContent, "30,20"),
      Patch.Add(id(Badge), Id.layer(1, Layer.Base), 1, NodeKind.Box), Patch.set(id(Badge), Props.PositionType, Position.Absolute),
      Patch.set(id(Badge), Props.Width, Dim.px(20f)), Patch.set(id(Badge), Props.Height, Dim.px(10f)),
      Patch.set(id(Badge), Props.Right, Dim.px(8f)), Patch.set(id(Badge), Props.Bottom, Dim.px(6f)),
      Patch.Add(id(Row), Id.layer(1, Layer.Base), 2, NodeKind.Box), Patch.set(id(Row), Props.Height, Dim.px(12f)),
      Patch.Add(id(Next), Id.layer(1, Layer.Base), 3, NodeKind.Box), Patch.set(id(Next), Props.Height, Dim.px(14f))
    )
    val w = Watched(Words)
    w.send(base*)
    Check(w.run() == Right(true) && w.counts._1 == 1, "はじめは Yoga が計算する")
    val was    = w.all
    val counts = w.counts

    /** 1 か所を動かして、その要素だけがその分だけずれ、計算の回数は変わらないことを確かめる。矩形は親からの位置なので、
      * 中身の値も変わらない。
      */
    def shift(what: String, p: Patch, moved: Int, dx: Float, dy: Float, back: Patch): Unit =
      w.send(p)
      val changed = w.run()
      // 0 番は層の根
      val want    = was.zipWithIndex.map((r, i) => if i == moved + 1 then Vector(r(0) + dx, r(1) + dy, r(2), r(3)) else r)
      val ok      = changed == Right(true) && w.all == want && w.counts == counts
      Check(ok, s"$what: その要素だけがずれ、Yoga も文字の計測も呼ばない")
      w.send(back)
      Check.quiet(w.run() == Right(true) && w.all == was && w.counts == counts, s"$what: 元に戻る")
    shift("名札の left", Patch.set(id(Tag), Props.Left, Dim.px(47f)), Tag, 7f, 0f, Patch.set(id(Tag), Props.Left, Dim.px(40f)))
    shift("名札の top", Patch.set(id(Tag), Props.Top, Dim.px(-3f)), Tag, 0f, -53f, Patch.set(id(Tag), Props.Top, Dim.px(50f)))
    shift("右から決まるものの right", Patch.set(id(Badge), Props.Right, Dim.px(18f)), Badge, -10f, 0f, Patch.set(id(Badge), Props.Right, Dim.px(8f)))
    shift("流れの中のものの left", Patch.set(id(Row), Props.Left, Dim.px(5f)), Row, 5f, 0f, Patch.set(id(Row), Props.Left, Dim.auto))

    // 大きさも決まりうる指定に変われば、Yoga に任せる
    w.send(Patch.set(id(Tag), Props.Right, Dim.px(100f)))
    Check(w.run() == Right(true) && w.counts._1 == counts._1 + 1, "左右の両方を決めると、幅が変わるので Yoga が計算する")
    val fresh = Watched(Words)
    fresh.send(base :+ Patch.set(id(Tag), Props.Right, Dim.px(100f))*)
    Check(fresh.run() == Right(true) && fresh.all == w.all, "はじめから計算した結果と同じ")
    fresh.close()
    w.close()
