package solfege.ir

import scala.collection.immutable.SortedMap

/** (propId, state) の組。並びは state を上位にして、通常状態が先に来る。 */
opaque type PropKey = Int
object PropKey:
  def of(propId: Int, state: Int): PropKey = (state << 16) | propId
  given Ordering[PropKey] = Ordering.Int
  extension (k: PropKey)
    def propId: Int = k & 0xffff
    def state: Int  = k >>> 16

/** 宣言的な見た目の指定。型付きの `set` でだけ組み立てられる。 */
final case class Style private (raw: SortedMap[PropKey, Long], transitions: SortedMap[Int, Int]):
  def set[V](prop: Prop[?, V], v: V)(using b: Bits[V]): Style =
    copy(raw = raw.updated(PropKey.of(prop.id, StyleState.Normal), b.to(v)))
  def setIn[V](prop: PaintProp[?, V], state: StyleState, v: V)(using b: Bits[V]): Style =
    copy(raw = raw.updated(PropKey.of(prop.id, state.code), b.to(v)))
  def transition(prop: PaintProp[?, ?], durationMs: Int, easing: Easing = Easing.EaseOut): Style =
    copy(transitions = transitions.updated(prop.id, (durationMs << 8) | easing.code))

object Style:
  val empty: Style = Style(SortedMap.empty, SortedMap.empty)

/** 宣言的な UI ツリー (SPEC §4)。`TreeDiff` の入力と、テストの期待値の記述に使う。
  *
  * 実行時の本線は細粒度束縛 (§16) で、毎フレームこの木を作るわけではない。
  */
sealed trait Node derives CanEqual:
  def id: Id
  def style: Style
  def children: Vector[Node]
  def kind: NodeKind

object Node:
  final case class Box(id: Id, children: Vector[Node], style: Style = Style.empty) extends Node:
    def kind: NodeKind = NodeKind.Box
  final case class Text(id: Id, content: String, style: Style = Style.empty) extends Node:
    def children: Vector[Node] = Vector.empty
    def kind: NodeKind = NodeKind.Text
  final case class Image(id: Id, atlas: AtlasRef, pos: Vec2, size: Vec2, style: Style = Style.empty) extends Node:
    def children: Vector[Node] = Vector.empty
    def kind: NodeKind = NodeKind.Image

/** 宣言的なツリーどうしの差分 (SPEC §16 F6 / §19)。
  *
  * Id で対応付け、構造の変更 (Add / Remove / Move) と値の変更だけを出す。同じ Id で種類が違えば
  * 「破棄 + 生成」に倒す。生成順は「Remove → 親から子の順に Add / Move → 値」。
  */
object TreeDiff:
  /** `layerRoot` の直下の並びを old から next に変えるパッチ。 */
  def children(layerRoot: Id, old: Vector[Node], next: Vector[Node]): Vector[Patch] =
    val out = Vector.newBuilder[Patch]
    val oldParent = scala.collection.mutable.HashMap.empty[Id, Id]
    val oldNode = scala.collection.mutable.HashMap.empty[Id, Node]
    def indexOld(p: Id, ns: Vector[Node]): Unit = ns.foreach { n =>
      oldParent(n.id) = p
      oldNode(n.id) = n
      indexOld(n.id, n.children)
    }
    indexOld(layerRoot, old)
    val nextNode = scala.collection.mutable.HashMap.empty[Id, Node]
    def indexNew(ns: Vector[Node]): Unit = ns.foreach { n =>
      nextNode(n.id) = n
      indexNew(n.children)
    }
    indexNew(next)
    // 生き残るのは「両方にあり、種類が同じで、旧ツリーの祖先もすべて生き残る」ノード。
    // 祖先が消えるノードは REMOVE で一緒に消えるので、必要なら作り直す。
    val kept = scala.collection.mutable.HashSet.empty[Id]
    def markKept(ns: Vector[Node]): Unit = ns.foreach { n =>
      if nextNode.get(n.id).exists(_.kind == n.kind) then
        kept += n.id
        markKept(n.children)
      else out += Patch.Remove(n.id)
    }
    markKept(old)
    // 構造: 新しい並びを親から順に作る。現在の兄弟列を模しながら Add / Move の index を決める
    val current = scala.collection.mutable.HashMap.empty[Id, scala.collection.mutable.ArrayBuffer[Id]]
    def seed(p: Id, ns: Vector[Node]): Unit =
      current(p) = scala.collection.mutable.ArrayBuffer.from(ns.iterator.map(_.id).filter(kept))
      ns.foreach(n => if kept(n.id) then seed(n.id, n.children))
    seed(layerRoot, old)
    def build(p: Id, ns: Vector[Node]): Unit =
      val cur = current.getOrElseUpdate(p, scala.collection.mutable.ArrayBuffer.empty[Id])
      ns.zipWithIndex.foreach { (n, i) =>
        if kept(n.id) then
          if !(i < cur.length && cur(i) == n.id) then
            val from = current(currentParent(n.id))
            from -= n.id
            cur.insert(i, n.id)
            parentNow(n.id) = p
            out += Patch.Move(n.id, p, i)
        else
          out += Patch.Add(n.id, p, i, n.kind)
          cur.insert(i, n.id)
          parentNow(n.id) = p
      }
      ns.foreach(n => build(n.id, n.children))
    lazy val parentNow = scala.collection.mutable.HashMap.empty[Id, Id]
    def currentParent(id: Id): Id = parentNow.getOrElse(id, oldParent(id))
    build(layerRoot, next)
    // 値
    def values(ns: Vector[Node]): Unit = ns.foreach { n =>
      diffValues(if kept(n.id) then oldNode.get(n.id) else None, n, out += _)
      values(n.children)
    }
    values(next)
    out.result()

  private def diffValues(old: Option[Node], n: Node, emit: Patch => Unit): Unit =
    val before = old.fold(Style.empty)(effective)
    val after = effective(n)
    before.raw.keysIterator.foreach { k =>
      if !after.raw.contains(k) then emit(Patch.UnsetRaw(n.id, k.propId, k.state))
    }
    after.raw.foreach { (k, v) =>
      if !before.raw.get(k).contains(v) then emit(Patch.SetRaw(n.id, k.propId, k.state, v))
    }
    before.transitions.keysIterator.foreach { p =>
      if !after.transitions.contains(p) then emit(Patch.SetTransitionRaw(n.id, p, 0, Easing.EaseOut))
    }
    after.transitions.foreach { (p, t) =>
      if !before.transitions.get(p).contains(t) then
        emit(Patch.SetTransitionRaw(n.id, p, t >>> 8, Easing.fromCode(t & 0xff)))
    }
    n match
      case Node.Text(_, c, _) =>
        val was = old.fold("") {
          case Node.Text(_, o, _) => o
          case _                  => ""
        }
        if was != c then emit(Patch.SetString(n.id, Props.TextContent.id, Utf8Text.of(c)))
      case _: Node.Box | _: Node.Image => ()

  /** Image の切り出し指定はプロパティとして運ぶ。 */
  private def effective(n: Node): Style = n match
    case Node.Image(_, atlas, pos, size, st) =>
      st.set(Props.ImageAtlas, atlas).set(Props.ImageSrcPos, pos).set(Props.ImageSrcSize, size)
    case Node.Box(_, _, st)  => st
    case Node.Text(_, _, st) => st
