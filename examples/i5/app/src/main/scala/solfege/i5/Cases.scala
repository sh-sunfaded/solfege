package solfege.i5

import solfege.ir.*
import solfege.kit.{Check, Io}
import solfege.layout.*

/** レイアウトの既知答案 (examples/i5/answers) との照合。
  *
  * 答えは、`flex.txt` と `random.txt` は Chromium のもの、`differs.txt` は、それと違うと分かっている例での Yoga のもの、
  * `images.txt` は手で書いたもの。
  * 書き方は `scripts/flex_answers.js` の先頭にある。
  */
object Cases:
  final case class Item(depth: Int, kind: String, words: String, props: Vector[(String, String)], answer: String)
  final case class Case(name: String, width: Int, height: Int, items: Vector[Item])

  def read(path: String): Vector[Case] =
    val lines = String(Io.read(path), "UTF-8").split("\n").toVector.map(_.stripSuffix("\r"))
    lines.foldLeft(Vector.empty[Case]) { (cs, l) =>
      if l.isBlank || l.startsWith("#") then cs
      else if l.startsWith("=") then cs :+ Case(l.drop(1).trim, 400, 300, Vector.empty)
      else
        val c = cs.last
        if l.startsWith("@") then
          val Array(w, h) = l.drop(1).trim.split(" "): @unchecked
          cs.init :+ c.copy(width = w.toInt, height = h.toInt)
        else
          val (spec, answer) = l.span(_ != '|')
          val kind +: rest = spec.trim.split(" ").toVector: @unchecked
          val (words, props) = if kind == "text" || kind == "image" then (rest.head, rest.tail) else ("", rest)
          val item = Item(spec.takeWhile(_ == ' ').length / 2, kind, words, props.map { p => val Array(k, v) = p.split("="): @unchecked; (k, v) }, answer.drop(1).trim)
          cs.init :+ c.copy(items = c.items :+ item)
    }

  // ---- 指定の名前 → 差分 ----
  private type Setter = (Id, String) => Patch
  private def dim(p: Prop[?, Dim]): Setter = (id, v) =>
    Patch.set(id, p, if v == "auto" then Dim.auto else if v.endsWith("%") then Dim.percent(v.dropRight(1).toFloat) else Dim.px(v.toFloat))
  private def num(p: Prop[?, Float]): Setter = (id, v) => Patch.set(id, p, v.toFloat)
  private def pick[E](p: Prop[?, E], all: Array[E])(using Bits[E]): Setter = (id, v) =>
    Patch.set(id, p, all.find(_.toString.equalsIgnoreCase(v)).getOrElse(throw IllegalArgumentException(s"${p.name}=$v")))

  private val setters: Map[String, Vector[Setter]] =
    val edges  = Vector("Left", "Top", "Right", "Bottom")
    val pad    = Vector(Props.PaddingLeft, Props.PaddingTop, Props.PaddingRight, Props.PaddingBottom).map(dim)
    val mar    = Vector(Props.MarginLeft, Props.MarginTop, Props.MarginRight, Props.MarginBottom).map(dim)
    def sides(name: String, s: Vector[Setter]) =
      edges.zip(s).map((e, f) => (name + e) -> Vector(f)) ++ Vector(name -> s, s"${name}X" -> Vector(s(0), s(2)), s"${name}Y" -> Vector(s(1), s(3)))
    Map(
      "display" -> Vector(pick(Props.Display, Display.all)),
      "position" -> Vector(pick(Props.PositionType, Position.all)),
      "flexDirection" -> Vector(pick(Props.FlexDirection, FlexDirection.all)),
      "justifyContent" -> Vector(pick(Props.JustifyContent, Justify.all)),
      "alignItems" -> Vector(pick(Props.AlignItems, Align.all)),
      "alignSelf" -> Vector(pick(Props.AlignSelf, Align.all)),
      "alignContent" -> Vector(pick(Props.AlignContent, Align.all)),
      "flexWrap" -> Vector(pick(Props.FlexWrap, Wrap.all)),
      "overflow" -> Vector(pick(Props.Overflow, Overflow.all)),
      "scrollAxis" -> Vector(pick(Props.ScrollAxis, ScrollAxis.all)),
      "flexGrow" -> Vector(num(Props.FlexGrow)), "flexShrink" -> Vector(num(Props.FlexShrink)), "flexBasis" -> Vector(dim(Props.FlexBasis)),
      "width" -> Vector(dim(Props.Width)), "height" -> Vector(dim(Props.Height)),
      "minWidth" -> Vector(dim(Props.MinWidth)), "minHeight" -> Vector(dim(Props.MinHeight)),
      "maxWidth" -> Vector(dim(Props.MaxWidth)), "maxHeight" -> Vector(dim(Props.MaxHeight)),
      "aspectRatio" -> Vector(num(Props.AspectRatio)), "borderWidth" -> Vector(num(Props.BorderWidth)),
      "rowGap" -> Vector(dim(Props.RowGap)), "columnGap" -> Vector(dim(Props.ColumnGap)), "gap" -> Vector(dim(Props.RowGap), dim(Props.ColumnGap)),
      "left" -> Vector(dim(Props.Left)), "top" -> Vector(dim(Props.Top)), "right" -> Vector(dim(Props.Right)), "bottom" -> Vector(dim(Props.Bottom))
    ) ++ sides("padding", pad) ++ sides("margin", mar)

  /** 例を木にする差分。i 番目の要素の Id は `idOf(i)`。 */
  def patches(c: Case): Vector[Patch] =
    val parents = c.items.indices.map(i => c.items.lastIndexWhere(_.depth < c.items(i).depth, i))
    c.items.indices.toVector.flatMap { i =>
      val it = c.items(i)
      val at = parents.take(i).count(_ == parents(i))
      val (kind, own) = it.kind match
        case "text" => (NodeKind.Text, Vector(Patch.text(idOf(i), Props.TextContent, it.words)))
        case "row"  => (NodeKind.Box, Vector(Patch.set(idOf(i), Props.FlexDirection, FlexDirection.Row)))
        case "image" =>
          val Array(w, h) = it.words.split("x").map(_.toFloat): @unchecked
          (NodeKind.Image, Vector(Patch.set(idOf(i), Props.ImageSrcSize, Vec2.of(w, h))))
        case _ => (NodeKind.Box, Vector.empty)
      (Patch.Add(idOf(i), if parents(i) < 0 then Id.layer(1, Layer.Base) else idOf(parents(i)), at, kind) +: own) ++
        it.props.flatMap((k, v) => setters.getOrElse(k, throw IllegalArgumentException(k)).map(_(idOf(i), v)))
    }
  def idOf(i: Int): Id = Id.make(1, 1, i + Layer.Count)

  /** 答えと同じ書き方で、計算した結果を並べる。 */
  private def results(c: Case, tree: RetainedTree, r: Rects): Vector[String] = c.items.indices.toVector.map { i =>
    val n = tree.nodeAt(idOf(i).index)
    val path = Iterator.iterate(n)(_.parent).takeWhile(!_.isLayerRoot).toVector
    def sum(f: Int => Float): Int = path.map(m => f(m.index)).sum.toInt
    val k   = n.index
    val own = s"${sum(r.x)} ${sum(r.y)} ${r.w(k).toInt} ${r.h(k).toInt}"
    if path.exists(_.get(Props.Display) == Display.None) then "-"
    else if !LayoutEngine.clips(n) then own
    else
      // ブラウザーの scrollWidth は枠の内側の大きさより小さくならない
      val b = n.f32(Props.BorderWidth) * 2f
      s"$own / ${math.max(r.contentW(k), r.w(k) - b).toInt} ${math.max(r.contentH(k), r.h(k) - b).toInt}"
  }

  /** 計算した結果。失敗したら、すべての要素がその理由になる。 */
  private def solve(c: Case): Vector[String] =
    val tree = RetainedTree()
    tree.expectInstance(1)
    val b = PatchBuffer()
    PatchCodec.encodeAll((Patch.SnapshotBegin(1, c.items.length) +: patches(c)) :+ Patch.SnapshotEnd(1), b)
    val code = tree.apply(b, 1)
    if code != PatchError.Ok then c.items.map(_ => PatchError.describe(code))
    else
      val layout = YogaLayout.create(Words).fold(e => throw IllegalStateException(e), identity)
      val out = layout.run(tree, c.width.toFloat, c.height.toFloat).fold(e => c.items.map(_ => e.toString), _ => results(c, tree, layout.rects))
      layout.close()
      out

  def run(path: String): Unit =
    val cs  = read(path)
    val bad = cs.map(c => (c, solve(c))).filter((c, got) => got != c.items.map(_.answer))
    bad.foreach { (c, got) =>
      println(c.name)
      c.items.zip(got).foreach { (it, g) =>
        val spec = "  " * it.depth + (Vector(it.kind) ++ Option(it.words).filter(_.nonEmpty) ++ it.props.map((k, v) => s"$k=$v")).mkString(" ")
        println(f"    ${if it.answer == g then " " else "x"} $spec%-60s 答え ${it.answer}%-24s 実際 $g")
      }
    }
    Check(bad.isEmpty, s"${path.split('/').last}: ${cs.length} 件の、すべての要素の位置と大きさ (違うもの ${bad.length} 件)")

  /** 答えを、いまの計算の結果で書き直す (`differs.txt`)。 */
  def record(path: String): Unit =
    val got = read(path).flatMap(solve).iterator
    rewrite(path)(_.map(l => if !isItem(l) then l else f"${l.takeWhile(_ != '|').stripTrailing}%-60s | ${got.next()}"))

  /** 合わない例を捨てる (でたらめに作った例を回帰テストにするとき)。 */
  def prune(path: String): Unit =
    val bad = read(path).filter(c => solve(c) != c.items.map(_.answer)).map(_.name).toSet
    rewrite(path) { lines =>
      val (_, kept) = lines.foldLeft((false, Vector.empty[String])) { case ((dropping, out), l) =>
        val now = if l.startsWith("=") then bad(l.drop(1).trim) else dropping
        (now, if now then out else out :+ l)
      }
      kept
    }

  private def isItem(l: String): Boolean = !l.isBlank && !"#=@".contains(l.charAt(0))
  private def rewrite(path: String)(f: Vector[String] => Vector[String]): Unit =
    val lines = String(Io.read(path), "UTF-8").split("\n").toVector
    Io.write(path, f(lines).mkString("", "\n", "\n").getBytes("UTF-8"))
