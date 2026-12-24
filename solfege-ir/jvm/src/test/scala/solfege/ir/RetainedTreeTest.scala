package solfege.ir

import org.scalacheck.Gen
import org.scalacheck.Prop.forAll

/** 保持型ツリーと差分のテストで使う小道具。 */
object TreeKit:
  /** 宣言的ツリーの full snapshot を op 列にする。 */
  def snapshot(gen: Int, frame: Long, base: Vector[Node], out: PatchBuffer): Unit =
    val body = TreeDiff.children(Id.layer(gen, Layer.Base), Vector.empty, base)
    PatchCodec.encode(Patch.SnapshotBegin(frame, count(base)), out)
    PatchCodec.encodeAll(body, out)
    PatchCodec.encode(Patch.SnapshotEnd(frame), out)
  def count(ns: Vector[Node]): Int = ns.map(n => 1 + count(n.children)).sum
  def delta(gen: Int, frame: Long, old: Vector[Node], next: Vector[Node], out: PatchBuffer): Unit =
    PatchCodec.encode(Patch.DeltaBegin(frame), out)
    PatchCodec.encodeAll(TreeDiff.children(Id.layer(gen, Layer.Base), old, next), out)
  def treeOf(gen: Int, base: Vector[Node]): RetainedTree =
    val t = RetainedTree()
    t.expectInstance(gen)
    val b = new PatchBuffer
    snapshot(gen, 1, base, b)
    val e = t.apply(b, 1)
    require(e == PatchError.Ok, PatchError.describe(e))
    t

class RetainedTreeTest extends munit.ScalaCheckSuite:
  import TreeKit.*
  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(400)

  private def id(i: Int, slot: Int = 1, gen: Int = 1): Id = Id.make(gen, slot, i)
  private val base = Id.layer(1, Layer.Base)

  /** 空の木 (snapshot 済み) に差分を当てる。 */
  private def fresh(): RetainedTree = treeOf(1, Vector.empty)
  private def run(t: RetainedTree, frame: Long, ps: Patch*): Int =
    val b = new PatchBuffer
    PatchCodec.encode(Patch.DeltaBegin(frame), b)
    PatchCodec.encodeAll(ps, b)
    t.apply(b, frame)

  property("差分適用 = 全置換 (冪等性。宣言的ツリーの差分)") {
    val pair = for { a <- Gens.forest(1, 14); b <- Gens.forest(1, 14); c <- Gens.forest(1, 14) } yield (a, b, c)
    forAll(pair) { (a, b, c) =>
      val t = treeOf(1, a)
      val buf = new PatchBuffer
      delta(1, 2, a, b, buf)
      assertEquals(PatchError.describe(t.apply(buf, 2)), "ok")
      assertEquals(t.checkInvariants(), Nil)
      assertEquals(t.dump(), treeOf(1, b).dump())
      buf.clear()
      delta(1, 3, b, c, buf)
      assertEquals(PatchError.describe(t.apply(buf, 3)), "ok")
      assertEquals(t.dump(), treeOf(1, c).dump())
      // 同じ木どうしの差分は空
      assertEquals(TreeDiff.children(base, c, c), Vector.empty)
      // もう一度 full snapshot で置き換えても同じ
      buf.clear()
      snapshot(1, 4, c, buf)
      assertEquals(t.apply(buf, 4), PatchError.Ok)
      assertEquals(t.dump(), treeOf(1, c).dump())
      assertEquals(t.checkInvariants(), Nil)
    }
  }

  test("構造の検査: 重複・親なし・範囲外・循環・ルート・子を持てない種類") {
    val t = fresh()
    assertEquals(run(t, 2, Patch.Add(id(3), base, 0, NodeKind.Box), Patch.Add(id(4), id(3), 0, NodeKind.Box),
      Patch.Add(id(5), id(4), 0, NodeKind.Text)), PatchError.Ok)
    def expect(code: Int, ps: Patch*): Unit =
      val u = fresh()
      assertEquals(run(u, 2, Patch.Add(id(3), base, 0, NodeKind.Box), Patch.Add(id(4), id(3), 0, NodeKind.Box),
        Patch.Add(id(5), id(4), 0, NodeKind.Text)), PatchError.Ok)
      assertEquals(PatchError.describe(run(u, 3, ps*)), PatchError.describe(code))
      assertEquals(u.checkInvariants(), Nil)
    expect(PatchError.DuplicateId, Patch.Add(id(3), base, 0, NodeKind.Box))
    expect(PatchError.DuplicateId, Patch.Add(id(3, slot = 2), base, 0, NodeKind.Box)) // 番号の使い回しは REMOVE の後
    expect(PatchError.BadParent, Patch.Add(id(6), id(99), 0, NodeKind.Box))
    expect(PatchError.BadParent, Patch.Add(id(6), id(5), 0, NodeKind.Box)) // Text は子を持てない
    expect(PatchError.BadIndex, Patch.Add(id(6), id(3), 2, NodeKind.Box))
    expect(PatchError.WrongInstance, Patch.Add(id(6, gen = 2), id(3), 0, NodeKind.Box))
    expect(PatchError.WrongInstance, Patch.Remove(id(3, gen = 2)))
    expect(PatchError.UnknownId, Patch.Remove(id(3, slot = 9)))
    expect(PatchError.UnknownId, Patch.set(id(77), Props.Width, Dim.px(1f)))
    expect(PatchError.Cycle, Patch.Move(id(3), id(4), 0))
    expect(PatchError.Cycle, Patch.Move(id(3), id(3), 0))
    expect(PatchError.BadIndex, Patch.Move(id(4), id(3), 1)) // 取り外した後の兄弟数で数える
    expect(PatchError.FixedRoot, Patch.Remove(base))
    expect(PatchError.FixedRoot, Patch.set(base, Props.Width, Dim.px(1f)))
    expect(PatchError.FixedRoot, Patch.Add(id(1), base, 0, NodeKind.Box))
    expect(PatchError.WrongKind, Patch.set(id(3), Props.FontSize, 12f))
    expect(PatchError.WrongKind, Patch.text(id(3), Props.TextContent, "x"))
    expect(PatchError.UnknownId, Patch.SetFocus(id(77)))
  }

  test("REMOVE は子孫ごと消え、番号は次の世代で使い回せる") {
    val t = fresh()
    assertEquals(run(t, 2, Patch.Add(id(3), base, 0, NodeKind.Box), Patch.Add(id(4), id(3), 0, NodeKind.Box)), 0)
    assertEquals(run(t, 3, Patch.Remove(id(3)), Patch.Add(id(4, slot = 2), base, 0, NodeKind.Box)), 0)
    assertEquals(t.nodeCount, 1)
    assert(!t.contains(id(4)))
    assert(t.contains(id(4, slot = 2)))
    assertEquals(run(t, 4, Patch.set(id(4), Props.Width, Dim.px(1f))), PatchError.UnknownId)
    assertEquals(t.checkInvariants(), Nil)
  }

  test("消えた要素を誰かが 1 つ覚えたままでも、部分木ごとは残らない") {
    val t = fresh()
    def add(i: Int, parent: Id) = Patch.Add(id(i), parent, 0, NodeKind.Box)
    assertEquals(run(t, 2, add(10, base), add(11, id(10)), add(12, id(11))), PatchError.Ok)
    val ns = (10 to 12).map(i => t.find(id(i)))
    assertEquals(run(t, 3, Patch.Remove(id(10))), PatchError.Ok)
    ns.foreach { n =>
      assert(!t.isLive(n))
      assertEquals(n.childCount, 0)
      assert(n.parent eq n)
    }
  }

  test("上限: ノード数と深さ") {
    val t = RetainedTree(Limits(maxNodes = 5, maxDepth = 3))
    t.expectInstance(1)
    val b = new PatchBuffer
    snapshot(1, 1, Vector.empty, b)
    assertEquals(t.apply(b, 1), 0)
    assertEquals(run(t, 2, Patch.Add(id(3), base, 0, NodeKind.Box), Patch.Add(id(4), id(3), 0, NodeKind.Box),
      Patch.Add(id(5), id(4), 0, NodeKind.Box)), 0)
    assertEquals(t.find(id(5)).depth, 3)
    val u = t.dump()
    assertEquals(run(t, 3, Patch.Add(id(6), id(5), 0, NodeKind.Box)), PatchError.TooDeep)
    assertEquals(t.dump(), u)
    val v = RetainedTree(Limits(maxNodes = 2))
    v.expectInstance(1)
    b.clear()
    snapshot(1, 1, Vector.empty, b)
    assertEquals(v.apply(b, 1), 0)
    assertEquals(run(v, 2, Patch.Add(id(3), base, 0, NodeKind.Box), Patch.Add(id(4), base, 0, NodeKind.Box),
      Patch.Add(id(2 + 3), base, 0, NodeKind.Box)), PatchError.TooManyNodes)
  }

  /** 上限 limits の、中身のない木 (世代 1)。 */
  private def limited(limits: Limits): RetainedTree =
    val t = RetainedTree(limits)
    t.expectInstance(1)
    val b = new PatchBuffer
    snapshot(1, 1, Vector.empty, b)
    assertEquals(t.apply(b, 1), 0)
    t

  test("上限: 文字の総量。置き換えや削除で減ったぶんは、また使える") {
    val t = limited(Limits(maxTextBytes = 100))
    def text(i: Int, n: Int): Patch  = Patch.text(id(i), Props.TextContent, "x" * n)
    def label(i: Int, n: Int): Patch = Patch.text(id(i), Props.Label, "x" * n)
    val many = "上限を超える"
    assertEquals(run(t, 2, Patch.Add(id(3), base, 0, NodeKind.Text), Patch.Add(id(4), base, 0, NodeKind.Text), text(3, 60), label(4, 40)), 0)
    assertEquals(t.textLength, 100)
    // 同じ長さや短いものへの置き換えはいつでもできる。解除と削除で空きが戻る
    assertEquals(run(t, 3, text(3, 60), text(3, 10), label(3, 50), Patch.UnsetRaw(id(4), Props.Label.id, StyleState.Normal)), 0)
    assertEquals(t.textLength, 60)
    assertEquals(run(t, 4, Patch.Remove(id(3)), text(4, 100)), 0)
    assertEquals(t.textLength, 100)
    assertEquals(t.checkInvariants(), Nil)
    val before = t.dump()
    assertEquals(run(t, 5, label(4, 1)), PatchError.TooMuchText, many)
    assertEquals(t.dump(), before)
    assertEquals(t.checkInvariants(), Nil)
    // full snapshot では 0 から数え直す
    val b = new PatchBuffer
    snapshot(1, 6, Vector.empty, b)
    assertEquals(t.apply(b, 6), 0)
    assertEquals(t.textLength, 0)
  }

  /** 子が n 個ずつの入れ物 3 と 4 を持つ木を作る。 */
  private def wide(n: Int, limits: Limits): RetainedTree =
    val t = limited(limits)
    val rows = Vector.tabulate(n)(i => Patch.Add(id(5 + i), id(3), i, NodeKind.Box))
    assertEquals(run(t, 2, Vector(Patch.Add(id(3), base, 0, NodeKind.Box), Patch.Add(id(4), base, 1, NodeKind.Box)) ++ rows*), 0)
    t

  test("上限: 木の組み替えの手間。超えたら、次の組み替えから受け付けない") {
    val n    = 3000
    val most = 20_000
    val limits = Limits(maxTreeWork = most)
    // 1 つの組み替えで増える手間の、いちばん多いもの
    val step = n + 2 + 2 * n
    def attack(what: String)(p: Int => Patch): Unit =
      val t = wide(n, limits)
      assert(t.lastWork <= most)
      assertEquals(run(t, 3, Vector.tabulate(19_999)(p)*), PatchError.TooMuchWork, what)
      assert(t.lastWork > most && t.lastWork <= most + step, s"$what: ${t.lastWork}")
      assertEquals(t.checkInvariants(), Nil)
    attack("大きな部分木を行き来させる")(i => Patch.Move(id(3), if i % 2 == 0 then id(4) else base, 0))
    attack("並びの端から端へ")(i => Patch.Move(id(5 + i % n), id(3), if i % 2 == 0 then 0 else n - 1))
    attack("先頭に足しては消す")(i => if i % 2 == 0 then Patch.Add(id(9000, slot = 1 + i / 2), id(3), 0, NodeKind.Box) else Patch.Remove(id(9000, slot = 1 + i / 2)))
    // 手間は 1 回の適用ごとに数え直す
    val t = wide(n, limits)
    for f <- 3 until 20 do assertEquals(run(t, f, Patch.Move(id(3), id(4), 0), Patch.Move(id(3), base, 0)), 0)
  }

  test("上限: いちばん大きな画面でも、1 回の全並べ替えと作り直しは通る") {
    val n = Limits().maxNodes - 2
    val t = wide(n, Limits())
    val ids = scala.util.Random(1).shuffle((0 until n).toVector)
    assertEquals(run(t, 3, ids.indices.map(i => Patch.Move(id(5 + ids(i)), id(3), i))*), 0)
    assertEquals((0 until n).map(i => t.find(id(3)).child(i).index - 5).toVector, ids)
    assertEquals(run(t, 4, ids.map(i => Patch.Move(id(5 + i), id(3), 0))*), 0)
    assertEquals((0 until n).map(i => t.find(id(3)).child(i).index - 5).toVector, ids.reverse)
    assertEquals(run(t, 5, ids.flatMap(i => Vector(Patch.Remove(id(5 + i)), Patch.Add(id(5 + i, slot = 1), id(3), 0, NodeKind.Box)))*), 0)
    assertEquals(t.checkInvariants(), Nil)
  }

  test("抜けた子の後ろは、長い並びでも 1 つずつ詰まる (分けて写す境目の前後)") {
    for
      n  <- Vector(1, 2, 127, 128, 129, 130, 256, 257, 258, 1000)
      at <- Vector(0, 1, 127, 128, 129, n - 129, n - 128, n - 2, n - 1).distinct if at >= 0 && at < n
    do
      val t = wide(n, Limits())
      def kids = (0 until t.find(id(3)).childCount).map(i => t.find(id(3)).child(i).index - 5).toVector
      assertEquals(run(t, 3, Patch.Remove(id(5 + at))), 0)
      assertEquals(kids, (0 until n).toVector.patch(at, Nil, 1), s"$n 個から $at 番目を抜く")
      assertEquals(t.checkInvariants(), Nil)
  }

  test("子を次々に渡し歩いても、子の抜けた要素に大きな配列は残らない") {
    val boxes = 40
    val n     = 257
    val t     = fresh()
    val build = Vector.tabulate(boxes)(i => Patch.Add(id(3 + i), base, i, NodeKind.Box)) ++ Vector.tabulate(n)(i => Patch.Add(id(100 + i), id(3), i, NodeKind.Box))
    assertEquals(run(t, 2, build*), 0)
    def room = (0 until boxes).map(i => t.find(id(3 + i)).kids.length).sum
    for b <- 1 until boxes do
      // 抜く順も、入れる順も変える
      val order = scala.util.Random(b).shuffle((0 until n).toVector)
      assertEquals(run(t, 2 + b, order.zipWithIndex.map((k, i) => Patch.Move(id(100 + k), id(3 + b), if b % 2 == 0 then 0 else i))*), 0)
      assertEquals(t.checkInvariants(), Nil)
      assert(room <= 4 * n + 4 * boxes, s"$b 番目まで渡したところで $room")
    // 境目で出し入れを繰り返しても、作り直してばかりにはならない
    val box = t.find(id(3 + boxes - 1))
    val (full, last) = (box.kids, id(100 + n - 1))
    for f <- 0 until 20 do
      assertEquals(run(t, 100 + f, Patch.Move(last, id(3), 0), Patch.Move(last, box.id, 0)), 0)
      assert(box.kids eq full)
  }

  test("上限: 1 か所に集まる安定キー") {
    val n = 1000
    // 表に入れるのは mix(mix(層) ^ mix(キー)) で、その置き場所も mix で決まる。mix は全単射なので、下の桁がそろうキーを逆算できる
    val scope = LongMap.mix(Layer.Base.code.toLong)
    def key(i: Int): Long = Unmix(Unmix(Unmix((i.toLong << 20) | 5L)) ^ scope)
    def rows(slot: Int) = Vector.tabulate(n)(i => Node.Box(id(3 + i, slot), Vector.empty, Style.empty.set(Props.Key, NodeKey.of(key(i)))))
    def big(limits: Limits): (RetainedTree, Int) =
      val t = limited(limits)
      val b = new PatchBuffer
      snapshot(1, 2, rows(1), b)
      (t, t.apply(b, 2))
    // キーを表に入れるだけで、要素の数の 2 乗の半分
    val (free, ok) = big(Limits())
    assertEquals(ok, 0)
    assert(free.lastWork > n.toLong * (n - 1) / 2, free.lastWork.toString)
    val most = 100_000
    val (t, stopped) = big(Limits(maxTreeWork = most))
    assertEquals(stopped, PatchError.TooMuchWork)
    assert(t.lastWork <= most + n + 1, t.lastWork.toString)
    assertEquals(t.checkInvariants(), Nil)
  }

  test("full snapshot は、中身が空でも「変わった」と印が付く (読む側が前の画面を残さないように)") {
    val t = treeOf(1, Vector(Node.Box(id(3), Vector.empty)))
    t.clearDirty()
    val b = new PatchBuffer
    snapshot(1, 2, Vector.empty, b)
    assertEquals(t.apply(b, 2), PatchError.Ok)
    assertEquals(t.nodeCount, 0)
    val roots = Layer.values.map(l => t.dirtyBitsOf(t.root(l))).toVector
    assertEquals(roots, Vector.fill(Layer.Count)(TreeNode.DirtyChildren))
    assertEquals(t.dirtyCount, Layer.Count)
  }

  test("バッチの決まり: 先頭の制御 op・フレーム番号・snapshot の過不足") {
    val t = RetainedTree()
    t.expectInstance(1)
    val b = new PatchBuffer
    PatchCodec.encode(Patch.DeltaBegin(1), b)
    assertEquals(t.apply(b, 1), PatchError.SnapshotOrder) // 最初は full snapshot が必要
    b.clear()
    snapshot(1, 1, Vector(Node.Box(id(3), Vector.empty)), b)
    assertEquals(t.apply(b, 2), PatchError.FrameMismatch)
    assertEquals(t.apply(b, 1), PatchError.Ok)
    assertEquals(t.nodeCount, 1)
    b.clear()
    PatchCodec.encode(Patch.Remove(id(3)), b)
    assertEquals(t.apply(b, 3), PatchError.SnapshotOrder) // 制御 op なしのバッチ
    // 一度エラーになったら full snapshot まで差分を受け付けない
    assertEquals(run(t, 4), PatchError.SnapshotOrder)
    b.clear()
    PatchCodec.encode(Patch.SnapshotBegin(5, 2), b)
    PatchCodec.encode(Patch.Add(id(3), base, 0, NodeKind.Box), b)
    PatchCodec.encode(Patch.SnapshotEnd(5), b)
    assertEquals(t.apply(b, 5), PatchError.SnapshotOrder) // ノード数が宣言と違う
    b.clear()
    PatchCodec.encode(Patch.SnapshotBegin(6, 1), b)
    PatchCodec.encode(Patch.Add(id(3), base, 0, NodeKind.Box), b)
    assertEquals(t.apply(b, 6), PatchError.Truncated)
    b.clear()
    assertEquals(t.apply(b, 7), PatchError.Ok) // 空のバッチは何もしない
  }

  test("状態の上書きと解除、優先順 (normal < focus < hover < active < disabled)") {
    val t = fresh()
    val n = id(3)
    def c(v: Int): Color = Color.rgba(v)
    assertEquals(run(t, 2, Patch.Add(n, base, 0, NodeKind.Box), Patch.set(n, Props.BackgroundColor, c(1)),
      Patch.setIn(n, Props.BackgroundColor, StyleState.Hover, c(2)),
      Patch.setIn(n, Props.BackgroundColor, StyleState.Focus, c(3)),
      Patch.setIn(n, Props.BackgroundColor, StyleState.Active, c(4))), 0)
    val node = t.find(n)
    val hover = 1 << StyleState.column(StyleState.Hover.code)
    val focus = 1 << StyleState.column(StyleState.Focus.code)
    val active = 1 << StyleState.column(StyleState.Active.code)
    val disabled = 1 << StyleState.column(StyleState.Disabled.code)
    assertEquals(node.resolved(Props.BackgroundColor, 0), 1L)
    assertEquals(node.resolved(Props.BackgroundColor, focus), 3L)
    assertEquals(node.resolved(Props.BackgroundColor, focus | hover), 2L)
    assertEquals(node.resolved(Props.BackgroundColor, focus | hover | active), 4L)
    assertEquals(node.resolved(Props.BackgroundColor, disabled), 1L)
    assertEquals(run(t, 3, Patch.unsetIn(n, Props.BackgroundColor, StyleState.Hover)), 0)
    assertEquals(node.resolved(Props.BackgroundColor, hover), 1L)
    assertEquals(run(t, 4, Patch.unset(n, Props.BackgroundColor)), 0)
    assertEquals(node.get(Props.BackgroundColor), Color.Transparent)
    assert(!node.isSet(Props.BackgroundColor))
  }

  test("snapshot の引き継ぎ: 同じ Id か安定キーの一致するノードだけが状態を保つ (V7)") {
    def tree(gen: Int, slot: Int): Vector[Node] =
      val keyed = Style.empty.set(Props.Key, NodeKey.of("list"))
      val row = Style.empty.set(Props.Key, NodeKey.of(1L))
      Vector(
        Node.Box(id(3, slot, gen), Vector(Node.Box(id(4, slot, gen), Vector.empty, row)), keyed),
        Node.Box(id(5, slot, gen), Vector(Node.Box(id(6, slot, gen), Vector.empty, row))),
        Node.Box(id(7, slot, gen), Vector.empty)
      )
    val t = treeOf(1, tree(1, 1))
    Seq(3 -> 10f, 4 -> 20f, 6 -> 30f, 7 -> 40f).foreach((i, y) => t.find(id(i)).scrollY = y)
    var seen = Map.empty[Int, Id]
    var told = 0
    t.addListener(new TreeListener:
      override def snapshotApplied(): Unit = seen = Seq(3, 4, 6, 7).map(i => i -> t.remap(id(i))).toMap)
    t.addListener(new TreeListener:
      override def snapshotApplied(): Unit = told += 1)
    // 別インスタンス (世代 2) の snapshot: キーのあるノードだけ対応が付く
    t.expectInstance(2)
    val b = new PatchBuffer
    snapshot(2, 9, tree(2, 8), b)
    assertEquals(t.apply(b, 9), 0)
    assertEquals(seen, Map(3 -> id(3, 8, 2), 4 -> id(4, 8, 2), 6 -> id(6, 8, 2), 7 -> Id.none))
    assertEquals(t.find(id(3, 8, 2)).scrollY, 10f)
    assertEquals(t.find(id(4, 8, 2)).scrollY, 20f)
    assertEquals(t.find(id(6, 8, 2)).scrollY, 30f)
    assertEquals(t.find(id(7, 8, 2)).scrollY, 0f)
    // 同じインスタンスの再同期: Id が同じなのでキーなしでも残る
    t.find(id(7, 8, 2)).scrollY = 5f
    b.clear()
    snapshot(2, 10, tree(2, 8), b)
    assertEquals(t.apply(b, 10), 0)
    assertEquals(t.find(id(7, 8, 2)).scrollY, 5f)
    assertEquals(told, 2) // 通知先はいくつでも足せる
  }

  test("host への要求は順番どおり取り出せ、失敗したバッチの分は残らない") {
    val t = fresh()
    assertEquals(run(t, 2, Patch.Add(id(3), base, 0, NodeKind.Box), Patch.SetScroll(id(3), 1f, 2f, true),
      Patch.SetFocus(id(3)), Patch.Capture(id(3), true), Patch.SetFocus(Id.none)), 0)
    assertEquals(t.takeRequests(), List(HostRequest.Scroll(id(3), 1f, 2f, true), HostRequest.Focus(id(3)),
      HostRequest.Capture(id(3), true), HostRequest.Focus(Id.none)))
    assertEquals(t.takeRequests(), Nil)
    assertEquals(run(t, 3, Patch.SetFocus(id(3)), Patch.Remove(id(99))), PatchError.UnknownId)
    assertEquals(t.takeRequests(), Nil)
  }

  test("取り出す人がいなくても、host への要求は溜まり続けない") {
    val t = fresh()
    assertEquals(run(t, 2, Patch.Add(id(3), base, 0, NodeKind.Box), Patch.SetFocus(id(3))), 0)
    t.clearDirty() // host がフレームの始めに呼ぶ
    assertEquals(t.takeRequests(), Nil)
  }

/** `LongMap.mix` の逆。衝突するキーを作るため。 */
object Unmix:
  private def inverse(m: Long): Long = (1 to 6).foldLeft(m)((x, _) => x * (2L - m * x))
  private def unshift(z: Long, s: Int): Long = Iterator.iterate(z)(x => z ^ (x >>> s)).drop(64 / s + 1).next()
  def apply(v: Long): Long =
    val a = unshift(v, 31) * inverse(0x94d049bb133111ebL)
    val b = unshift(a, 27) * inverse(0xbf58476d1ce4e5b9L)
    unshift(b, 30) - 0x9e3779b97f4a7c15L

class LongMapTest extends munit.ScalaCheckSuite:
  property("標準の Map と同じ振る舞い。先に入れたものが残る") {
    val op = Gen.zip(Gen.choose(-20L, 20L), Gen.choose(0, 1000))
    forAll(Gen.listOf(op), Gen.listOf(op)) { (first, second) =>
      val m = LongMap()
      for ops <- List(first, second) do
        m.reset(ops.length)
        var want = Map.empty[Long, Int]
        ops.foreach { (k, v) =>
          m.add(k, v)
          if !want.contains(k) then want += k -> v
          assertEquals(m.size, want.size)
          (-20L to 20L).foreach(x => assertEquals(m.get(x), want.getOrElse(x, -1)))
        }
    }
  }

  test("同じ場所に集まるキーばかりでも正しく引け、読み飛ばした数を数える") {
    val n = 1000
    val keys = Vector.tabulate(n)(i => Unmix((i.toLong << 16) | 7L))
    assert(keys.forall(k => (LongMap.mix(k) & 0xffffL) == 7L))
    val m = LongMap()
    m.reset(n)
    keys.indices.foreach(i => m.add(keys(i), i))
    assertEquals(m.skipped, n.toLong * (n - 1) / 2)
    assert(keys.indices.forall(i => m.get(keys(i)) == i))
    assertEquals(m.get(Unmix((n.toLong << 16) | 7L)), -1)
  }
