package solfege.ui

import scala.collection.immutable.ArraySeq
import scala.collection.mutable
import scala.compiletime.summonFrom

import solfege.ir.*

/** 要素に付けるもの (プロパティ・束縛・ハンドラ・子)。`K` は付けられるノードの種類で、
  * Box 専用のものを Text に付けるとコンパイルエラーになる。
  */
trait Mod[-K <: NodeKind]:
  def applyTo(node: Int): Unit

/** Box の子になれるもの。`layer(...)` でレイヤーの直下にも置ける。 */
trait Child extends Mod[Props.BoxKind]

/** 組み立てた要素。置けるのは 1 か所だけ。 */
final class Element private[ui] (private[ui] val node: Int) extends Child:
  def applyTo(parent: Int): Unit = Tree.insert(parent, node, -1)

/** 順に付ける。可変長引数は `ArraySeq` なので番号で回り、反復子もクロージャも作らない。 */
private def applyAll[K <: NodeKind](node: Int, mods: Seq[Mod[K]]): Unit = mods match
  case xs: ArraySeq[Mod[K]] =>
    var i = 0
    while i < xs.length do
      xs(i).applyTo(node)
      i += 1
  case _ =>
    val it = mods.iterator
    while it.hasNext do it.next().applyTo(node)

private def finish[K <: NodeKind](node: Int, mods: Seq[Mod[K]]): Element =
  applyAll(node, mods)
  Element(node)

// ---- 要素 ----
def box(mods: Mod[Props.BoxKind]*): Element = finish(Tree.create(NodeKind.Box.code), mods)
/** 横並び。 */
def row(mods: Mod[Props.BoxKind]*): Element =
  val n = Tree.create(NodeKind.Box.code)
  Tree.initValue(Tree.propEntry(n, Props.FlexDirection.id, 0), FlexDirection.Row.code.toLong)
  finish(n, mods)
/** 縦並び (Box の既定と同じ)。 */
def column(mods: Mod[Props.BoxKind]*): Element = box(mods*)
def text(content: String, mods: Mod[Props.TextKind]*): Element =
  val n = Tree.create(NodeKind.Text.code)
  Tree.initText(n, Props.TextContent.id, content)
  finish(n, mods)
def text(content: TextFormat, mods: Mod[Props.TextKind]*): Element =
  val n = Tree.create(NodeKind.Text.code)
  bindText(n, Props.TextContent.id, content)
  finish(n, mods)
def text(content: Signal[String], mods: Mod[Props.TextKind]*): Element = text(TextFormat.of(content), mods*)
/** 画面に出すだけの文章 (`Topic[Utf8Text]`)。長さによらず、変わったときに作るオブジェクトは数個で済む。 */
@annotation.targetName("textUtf8")
def text(content: Signal[Utf8Text], mods: Mod[Props.TextKind]*): Element = text(TextFormat.of(content), mods*)
/** 登録済みアトラスの一部を描く。大きさを指定しなければ切り出しの大きさになる。 */
def image(atlas: AtlasRef, srcPos: Vec2, srcSize: Vec2, mods: Mod[Props.ImageKind]*): Element =
  val n = Tree.create(NodeKind.Image.code)
  (Props.ImageAtlas := atlas).applyTo(n)
  (Props.ImageSrcPos := srcPos).applyTo(n)
  (Props.ImageSrcSize := srcSize).applyTo(n)
  finish(n, mods)

/** いくつかの指定をまとめて使い回す (スタイルの共通化)。 */
def style[K <: NodeKind](mods: Mod[K]*): Mod[K] = node => applyAll(node, mods)

/** 子をこの位置ではなく固定レイヤーの直下に置く (ポップアップやツールチップ)。寿命は今のスコープに従う。 */
def layer(l: Layer)(children: Child*): Mod[NodeKind] = _ => children.foreach(_.applyTo(Tree.rootOf(l)))

// ---- 値の指定 ----
private final class BindGeneric[V](s: Signal[V], b: Bits[V]) extends Step:
  def apply(self: Int): Boolean =
    Tree.setValue(Rx.num(self).toInt, b.to(s.generic))
    false
/** 数値表現の束縛は全ノードで共有する (クロージャを作らない)。書き先のエントリ番号を `Rx.num` に置く。 */
private object BindNum extends Step:
  def apply(self: Int): Boolean =
    val num = Rx.num
    Tree.setValue(num(self).toInt, num(Rx.firstSource(self)))
    false
private final class BindText(f: TextFormat, node: Int) extends Step:
  def apply(self: Int): Boolean =
    TextBuf.begin()
    f.write()
    TextBuf.end(node)
    Tree.setText(Rx.num(self).toInt)
    false

private def bind[V](propId: Int, state: Int, s: Signal[V], b: Bits[V]): Mod[NodeKind] = node =>
  val e = Tree.propEntry(node, propId, state)
  Tree.initValue(e, if s.isNum then Rx.num(s.id) else b.to(s.generic))
  val i = Rx.alloc(Rx.PhaseLeaf, if s.isNum then BindNum else BindGeneric(s, b))
  Rx.num(i) = e.toLong
  Rx.link(s.id, s.gen, i)
private def bindText(node: Int, propId: Int, f: TextFormat): Unit =
  val step = BindText(f, node)
  val i = Rx.alloc(Rx.PhaseLeaf, step)
  Rx.num(i) = Tree.propEntry(node, propId, 0).toLong
  f.linkTo(i): Unit
  step(i): Unit

/** 決まった値の指定。値は詰めた形で持つので、1 つの指定につきオブジェクトは 1 つで済む (`:=` の展開から使う)。 */
final class SetProp(propId: Int, state: Int, raw: Long) extends Mod[NodeKind]:
  def applyTo(node: Int): Unit = Tree.initValue(Tree.propEntry(node, propId, state), raw)

extension [K <: NodeKind, V](p: Prop[K, V])
  inline def :=(v: V): Mod[K] = summonFrom { case b: Bits[V] => SetProp(p.id, 0, b.to(v)) }
  infix def <--(s: Signal[V])(using b: Bits[V]): Mod[K] = bind(p.id, StyleState.Normal, s, b)

extension [K <: NodeKind](p: StrProp[K])
  @annotation.targetName("assignString")
  def :=(v: String): Mod[K] = node => Tree.initText(node, p.id, v)
  @annotation.targetName("bindString")
  infix def <--(s: Signal[String]): Mod[K] = node => bindText(node, p.id, TextFormat.of(s))
  @annotation.targetName("bindFormat")
  infix def <--(f: TextFormat): Mod[K] = node => bindText(node, p.id, f)

/** 状態 (hover など) のときの上書き。切り替えは host が行い、wasm は往復しない。 */
final class StateProp[K <: NodeKind, V] private[ui] (val prop: PaintProp[K, V], val state: StyleState):
  inline def :=(v: V): Mod[K] = summonFrom { case b: Bits[V] => SetProp(prop.id, state.code, b.to(v)) }
  infix def <--(s: Signal[V])(using b: Bits[V]): Mod[K] = bind(prop.id, state.code, s, b)

extension [K <: NodeKind, V](p: PaintProp[K, V])
  def hover: StateProp[K, V]    = StateProp(p, StyleState.Hover)
  def active: StateProp[K, V]   = StateProp(p, StyleState.Active)
  def focused: StateProp[K, V]  = StateProp(p, StyleState.Focus)
  def disabled: StateProp[K, V] = StateProp(p, StyleState.Disabled)
  /** 値が変わったときに host が補間する。 */
  def transition(durationMs: Int, easing: Easing = Easing.EaseOut): Mod[K] =
    node => Tree.setTransition(node, p.id, (math.max(0, math.min(PatchCodec.MaxTransitionMs, durationMs)).toLong << 8) | easing.code)

/** 複数のプロパティに同じ値を入れる省略形。 */
final class PropGroup[K <: NodeKind, V] private[ui] (props: Prop[K, V]*):
  private val ids = props.map(_.id).toArray
  inline def :=(v: V): Mod[K] = summonFrom { case b: Bits[V] => fixed(b.to(v)) }
  def fixed(raw: Long): Mod[K] = node =>
    var i = 0
    while i < ids.length do
      Tree.initValue(Tree.propEntry(node, ids(i), 0), raw)
      i += 1
  infix def <--(s: Signal[V])(using b: Bits[V]): Mod[K] = node => ids.foreach(id => bind(id, StyleState.Normal, s, b).applyTo(node))

// ---- プロパティの名前 ----
export Props.{
  Display as display, PositionType as position, FlexDirection as flexDirection, JustifyContent as justifyContent,
  AlignItems as alignItems, AlignSelf as alignSelf, AlignContent as alignContent, FlexWrap as flexWrap,
  FlexGrow as flexGrow, FlexShrink as flexShrink, FlexBasis as flexBasis, Width as width, Height as height,
  MinWidth as minWidth, MinHeight as minHeight, MaxWidth as maxWidth, MaxHeight as maxHeight, AspectRatio as aspectRatio,
  RowGap as rowGap, ColumnGap as columnGap, PaddingLeft as paddingLeft, PaddingTop as paddingTop,
  PaddingRight as paddingRight, PaddingBottom as paddingBottom, MarginLeft as marginLeft, MarginTop as marginTop,
  MarginRight as marginRight, MarginBottom as marginBottom, Left as left, Top as top, Right as right, Bottom as bottom,
  BorderWidth as borderWidth, Overflow as overflow, FontSize as fontSize, FontId as font, LineHeight as lineHeight,
  TextAlign as textAlign, TextWrap as textWrap, MaxLines as maxLines, TextOverflow as textOverflow,
  LetterSpacing as letterSpacing, BackgroundColor as backgroundColor, BorderColor as borderColor,
  CornerRadius as cornerRadius, Opacity as opacity, TextColor as textColor, ImageTint as imageTint,
  ImageAtlas as imageAtlas, ImageSrcPos as imageSrcPos, ImageSrcSize as imageSrcSize,
  Focusable as focusable, Disabled as disabled, PointerEvents as pointerEvents, Modal as modal, Key as key, Role as role,
  ScrollAxis as scrollAxis, Label as label
}
export EventProp.{
  onClick, onCancel, onPointerDown, onPointerUp, onPointerMove, onPointerCancel, onPointerEnter, onPointerLeave,
  onWheel, onKeyDown, onKeyUp, onFocus, onBlur, onScroll, onLayout, onLayoutContent
}

val gap      = PropGroup(Props.RowGap, Props.ColumnGap)
val padding  = PropGroup(Props.PaddingLeft, Props.PaddingTop, Props.PaddingRight, Props.PaddingBottom)
val paddingX = PropGroup(Props.PaddingLeft, Props.PaddingRight)
val paddingY = PropGroup(Props.PaddingTop, Props.PaddingBottom)
val margin   = PropGroup(Props.MarginLeft, Props.MarginTop, Props.MarginRight, Props.MarginBottom)
val marginX  = PropGroup(Props.MarginLeft, Props.MarginRight)
val marginY  = PropGroup(Props.MarginTop, Props.MarginBottom)
/** 四辺からの距離 (`position := Position.Absolute` と使う)。 */
val inset    = PropGroup(Props.Left, Props.Top, Props.Right, Props.Bottom)

/** 残りの場所を、この比で分け合う (CSS の `flex: 1` と同じで、grow = 比、shrink = 1、basis = 0)。
  *
  * 中身の大きさを数えないので、入れ物の大きさが決まっている所で使う。中身から大きさが決まる入れ物の中では `flexGrow` だけを使うこと。
  */
object flex:
  def :=(share: Float): Mod[NodeKind] = style(Props.FlexGrow := share, Props.FlexShrink := 1f, Props.FlexBasis := Dim.px(0f))

/** 要素への参照を受け取る。 */
object ref:
  def :=(r: NodeRef): Mod[NodeKind] = node => r.bind(node)

/** 要素が消えるときに 1 度だけ呼ぶ。 */
def onRemoved(f: => Unit): Mod[NodeKind] = _ => Rx.onCleanup(() => f)

extension (v: Int)
  def px: Dim  = Dim.px(v.toFloat)
  def pct: Dim = Dim.percent(v.toFloat)
extension (v: Float)
  @annotation.targetName("pxFloat")
  def px: Dim  = Dim.px(v)
  @annotation.targetName("pctFloat")
  def pct: Dim = Dim.percent(v)
extension (v: Double)
  @annotation.targetName("pxDouble")
  def px: Dim  = Dim.px(v.toFloat)
  @annotation.targetName("pctDouble")
  def pct: Dim = Dim.percent(v.toFloat)

// ---- 動く子 ----
/** 高々 1 つの要素を入れ替える場所。位置は見えないアンカーが覚えている。 */
private final class Region(parentOwner: Int, anchor: Int):
  private var owner = -1
  private var node = -1

  def clear(): Unit =
    if owner >= 0 then
      val o = owner
      owner = -1
      Tree.detach(node)
      Rx.dispose(o)

  /** 要素を作って置く。組み立て中の例外は報告し、場所を空のままにする。 */
  def show(make: () => Option[Element]): Unit =
    val o = Rx.newOwner(parentOwner)
    try
      Rx.within(o)(make()) match
        case Some(el) =>
          Tree.insert(Tree.parentOf(anchor), el.node, anchor)
          node = el.node
          owner = o
        case None => Rx.dispose(o)
    catch
      case e: Throwable =>
        Rx.dispose(o)
        UiErrors.report(UiErrorSite.View, Tree.parentOf(anchor), e)

private def region[A](s: Signal[A], make: A => Option[Element]): Child = parent =>
  val anchor = Tree.create(Tree.KindAnchor)
  Tree.insert(parent, anchor, -1)
  val r = Region(Rx.currentOwner, anchor)
  Rx.struct(s, { _ =>
    r.clear()
    r.show(() => make(s.generic))
    false
  })

/** 値が変わるたびに要素を作り直す。画面の切り替えなど、中身がまるごと変わる場所に使う。 */
def switch[A](s: Signal[A])(make: A => Element): Child = region(s, a => Some(make(a)))

/** 条件が真の間だけ置く。 */
def when(cond: Signal[Boolean])(el: => Element): When = When(cond, () => el)
final class When private[ui] (cond: Signal[Boolean], el: () => Element) extends Child:
  private val self = region(cond, b => if b then Some(el()) else None)
  def applyTo(parent: Int): Unit = self.applyTo(parent)
  /** 条件が偽の間は代わりの要素を置く。 */
  def otherwise(other: => Element): Child = region(cond, b => Some(if b then el() else other))

/** `children <-- items.split(_.id)((id, item) => ...)` の左辺。 */
object children:
  infix def <--(c: Child): Child = c

extension [A](s: Signal[Seq[A]])
  /** キーごとに要素を対応させるリスト。キーが残っている間は要素も Signal も作り直さず、値だけを流す。
    * キーは一意であること (重複した分は報告して無視する)。
    */
  def split[K](key: A => K)(render: (K, Signal[A]) => Element): Child = parent =>
    val anchor = Tree.create(Tree.KindAnchor)
    Tree.insert(parent, anchor, -1)
    Rx.struct(s, SplitStep(s, key, render, Rx.currentOwner, anchor))

private final class SplitItem[K, A](val key: K, val owner: Int, val node: Int, val id: Int, val cell: Cell[A]):
  /** 直前の並びでの位置。新しく作ったものは -1。 */
  var at = -1
  /** 新しい並びに残っていることを確かめた回と、並べ終えた回。 */
  var kept = 0
  var placed = 0

private final class SplitStep[K, A](s: Signal[Seq[A]], key: A => K, render: (K, Signal[A]) => Element, parentOwner: Int, anchor: Int) extends Step:
  private val byKey = mutable.HashMap.empty[K, SplitItem[K, A]]
  private var order = new mutable.ArrayBuffer[SplitItem[K, A]]
  private var spare = new mutable.ArrayBuffer[SplitItem[K, A]]
  private var pass = 0

  def apply(self: Int): Boolean =
    val xs = s.generic
    if !sameKeys(xs) then rebuild(xs)
    false

  private def update(it: SplitItem[K, A], v: A): Unit =
    if v != it.cell.value then
      it.cell.value = v
      Rx.propagate(it.id)

  /** 並びが変わっていなければ値だけを流して終わる (毎フレーム更新される表のための近道)。 */
  private def sameKeys(xs: Seq[A]): Boolean =
    if xs.length != order.length then false
    else
      val a = xs.iterator
      var i = 0
      while i < order.length && key(a.next()) == order(i).key do i += 1
      val same = i == order.length
      if same then
        val b = xs.iterator
        i = 0
        while i < order.length do
          update(order(i), b.next())
          i += 1
      same

  private def rebuild(xs: Seq[A]): Unit =
    pass += 1
    // 1. 残るものに印を付け、消えたものを片付ける
    val a = xs.iterator
    while a.hasNext do
      val k = key(a.next())
      if byKey.contains(k) then byKey(k).kept = pass
    var i = 0
    while i < order.length do
      val it = order(i)
      it.at = i
      if it.kept != pass then
        byKey -= it.key
        Tree.detach(it.node)
        Rx.dispose(it.owner)
      i += 1
    // 2. 残るものの値を流し、新しいものを作る
    val next = spare
    val b = xs.iterator
    while b.hasNext do
      val v = b.next()
      val k = key(v)
      if !byKey.contains(k) then create(k, v, next)
      else
        val it = byKey(k)
        if it.placed == pass then
          UiErrors.report(UiErrorSite.DuplicateKey, Tree.parentOf(anchor), new IllegalArgumentException(s"split のキーが重複しています: $k"))
        else
          it.placed = pass
          update(it, v)
          next += it
    // 3. 動かす必要のないものを最長増加部分列で選び、後ろから順に置く
    val stay = SplitStep.longestIncreasing(next)
    var before = anchor
    i = next.length - 1
    while i >= 0 do
      val it = next(i)
      if it.at < 0 then Tree.insert(Tree.parentOf(anchor), it.node, before)
      else if !stay(i) then Tree.moveBefore(it.node, before)
      before = it.node
      i -= 1
    spare = order
    spare.clear()
    order = next

  private def create(k: K, v: A, into: mutable.ArrayBuffer[SplitItem[K, A]]): Unit =
    val o = Rx.newOwner(parentOwner)
    try
      Rx.within(o) {
        val cell = Cell(v)
        val id = Rx.alloc(Rx.PhaseSignal, Step.Nothing)
        val el = render(k, Signal.Ref(id, Rx.genOf(id), cell))
        val it = SplitItem(k, o, el.node, id, cell)
        it.placed = pass
        byKey(k) = it
        into.addOne(it): Unit
      }
    catch
      case e: Throwable =>
        Rx.dispose(o)
        UiErrors.report(UiErrorSite.View, Tree.parentOf(anchor), e)

private object SplitStep:
  /** 直前の位置 (`at`) が増加する最長の部分列に入るものに印を付ける (-1 は対象外)。 */
  def longestIncreasing(items: mutable.ArrayBuffer[? <: SplitItem[?, ?]]): Array[Boolean] =
    val n = items.length
    val a = new Array[Int](n)
    var i = 0
    while i < n do
      a(i) = items(i).at
      i += 1
    longestIncreasing(a)

  /** 値が増加する最長の部分列に入る位置に印を付ける (-1 は対象外)。 */
  def longestIncreasing(a: Array[Int]): Array[Boolean] =
    val n = a.length
    val mark = new Array[Boolean](n)
    val tail = new Array[Int](n) // 長さ k+1 の列の末尾の位置
    val prev = new Array[Int](n)
    var len = 0
    var i = 0
    while i < n do
      if a(i) >= 0 then
        var lo = 0
        var hi = len
        while lo < hi do
          val mid = (lo + hi) >>> 1
          if a(tail(mid)) < a(i) then lo = mid + 1 else hi = mid
        prev(i) = if lo > 0 then tail(lo - 1) else -1
        tail(lo) = i
        if lo == len then len += 1
      i += 1
    var k = if len > 0 then tail(len - 1) else -1
    while k >= 0 do
      mark(k) = true
      k = prev(k)
    mark
