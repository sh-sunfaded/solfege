package solfege.i5.ui

import solfege.ir.*
import solfege.ui.*

/** でたらめな画面。木の形も値も、ゲームが送る種から決まる。種が 1 つ変わると、その種を見ている所だけが変わる。
  *
  * 差分を当て続けた画面と、毎フレーム全量を取り直した画面が同じになることを、本物の wasm で確かめるのに使う。
  */
object World:
  inline val Seeds = 8

  private val Words = Vector("", "剣", "HP 12", "長い文章は、入れ物の幅に合わせて折り返す。", "one two three four", "改行の\nある文", "0123456789")
  private val Sizes = Vector(12f, 14f, 16f, 20f)

  def view(topic: NumTopic): Element =
    val seeds = Vector.tabulate(Seeds)(i => topic.long(i))
    /** 場所 at の k 番目の決め事。0〜n-1 のどれか。 */
    def pick(at: Int, k: Int, n: Int): Signal[Int] = seeds((at * 5 + k) & (Seeds - 1)).map(s => below(s, at * 64 + k, n))
    def one[A](at: Int, k: Int, xs: Vector[A]): Signal[A] = pick(at, k, xs.length).map(i => xs(i))
    /** 半分は 0、残りは max まで。 */
    def few(at: Int, k: Int, max: Int): Signal[Int] = pick(at, k, max * 2).map(v => math.max(0, v - max))
    def size(at: Int, k: Int, max: Int): Signal[Dim] =
      pick(at, k, 300).map(v => if v < 150 then Dim.auto else if v < 200 then ((v - 150) * 2).pct else ((v - 200) * max / 100).px)

    def place(at: Int): Mod[NodeKind] = style(
      width <-- size(at, 0, 240), height <-- size(at, 1, 120), flexGrow <-- few(at, 2, 3).map(_.toFloat), flexShrink <-- pick(at, 3, 3).map(_.toFloat),
      alignSelf <-- pick(at, 4, 12).map(v => if v < 6 then Align.fromOrdinal(v) else Align.Auto),
      position <-- pick(at, 5, 8).map(v => if v == 0 then Position.Absolute else Position.Relative),
      left <-- few(at, 6, 20).map(_.px), top <-- few(at, 7, 20).map(_.px), marginLeft <-- few(at, 8, 12).map(_.px), marginTop <-- few(at, 9, 12).map(_.px),
      solfege.ui.display <-- pick(at, 10, 10).map(v => if v == 0 then Display.None else Display.Flex),
      borderWidth <-- pick(at, 11, 3).map(_.toFloat), borderColor := Color.rgb(0x8090b0),
      paddingLeft <-- few(at, 12, 10).map(_.px), paddingBottom <-- few(at, 13, 10).map(_.px), minWidth <-- few(at, 14, 60).map(_.px)
    )
    def word(at: Int): Element = text(
      one(at, 20, Words), place(at), fontSize <-- one(at, 21, Sizes), textAlign <-- pick(at, 22, 3).map(TextAlign.fromOrdinal),
      maxLines <-- few(at, 23, 3), textWrap <-- pick(at, 24, 4).map(v => if v == 0 then TextWrap.NoWrap else TextWrap.Wrap), textColor <-- pick(at, 25, 0xffffff).map(Color.rgb)
    )
    def tile(at: Int, depth: Int): Element = box(
      place(at),
      flexDirection <-- pick(at, 30, 4).map(FlexDirection.fromOrdinal), justifyContent <-- pick(at, 31, 6).map(Justify.fromOrdinal),
      alignItems <-- pick(at, 32, 5).map(v => Align.fromOrdinal(v + 1)), flexWrap <-- pick(at, 33, 3).map(Wrap.fromOrdinal), gap <-- few(at, 34, 10).map(_.px),
      overflow <-- pick(at, 35, 4).map(v => if v == 0 then Overflow.Hidden else Overflow.Visible),
      scrollAxis <-- pick(at, 36, 8).map(v => if v == 0 then ScrollAxis.Vertical else ScrollAxis.None),
      focusable <-- pick(at, 37, 3).map(_ == 0), cornerRadius <-- few(at, 38, 8).map(_.toFloat),
      backgroundColor <-- pick(at, 39, 0xffffff).map(c => Color.rgb(c).withAlpha(120)), backgroundColor.hover := Color.rgb(0x5474b0), backgroundColor.transition(100),
      if depth == 0 then word(at * 8 + 1) else inside(at, depth)
    )
    /** 並べ替わる子、出たり消えたりする子、種類の変わる子。 */
    def inside(at: Int, depth: Int): Mod[Props.BoxKind] =
      val list: Signal[Seq[Int]] = seeds((at * 5 + 40) & (Seeds - 1)).map { s =>
        (0 until 4).filter(i => below(s, at * 64 + 41 + i, 3) > 0).sortBy(i => below(s, at * 64 + 46 + i, 1000))
      }
      style(
        when(pick(at, 50, 3).map(_ > 0))(word(at * 8 + 1)),
        children <-- list.split(identity)((i, _) => tile(at * 8 + 2 + i, depth - 1)),
        switch(pick(at, 51, 3)) {
          case 0 => word(at * 8 + 6)
          case 1 => tile(at * 8 + 7, 0)
          case _ => box()
        }
      )
    box(
      width := 100.pct, height := 100.pct, tile(1, 2),
      layer(Layer.Popup)(when(pick(1, 52, 3).map(_ == 0))(tile(2, 1)))
    )

  /** 種と番号から決まる 0〜n-1 の値。 */
  private def below(seed: Long, k: Int, n: Int): Int =
    var z = seed + k * 0x9e3779b97f4a7c15L
    z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L
    z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL
    ((z ^ (z >>> 31)) >>> 33).toInt % n
