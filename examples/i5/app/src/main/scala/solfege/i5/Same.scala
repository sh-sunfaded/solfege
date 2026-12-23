package solfege.i5

import scala.util.Random

import solfege.ir.*
import solfege.kit.Check
import solfege.layout.*

/** 変わった所だけを計算し直した結果が、はじめから計算した結果と同じになること (差分適用 = 全置換、SPEC §11 I5 行)。 */
object Same:
  import PropTable.*

  /** 種 from から worlds 本ぶん調べる。 */
  def run(from: Int, worlds: Int): Unit =
    Check.section("でたらめに変えた木で、差分の計算 = 全体の計算")
    compare("木", from, worlds, seed => World(Random(seed), 4 + seed % 40))

    // 測った結果の使い回しを間違えやすいのは、折り返す文字の使える幅が少しだけ変わったとき
    Check.section("文字の多い木で、幅を少しずつ変える")
    compare("文字の多い木", from, worlds, seed => World(Random(seed), 4 + seed % 16, wordy = true))

    // 位置がずれただけの要素は、Yoga を呼ばずに置き直す。指定の仕方 (px・割合・なし、片側・両側) が変わるときも確かめる
    Check.section("浮いた要素の多い木で、位置を変える")
    compare("浮いた要素の多い木", from, worlds, seed => World(Random(seed), 4 + seed % 24, floating = true))

    Check.section("とても大きな値")
    val t = Tally()
    var seed = from
    while seed < from + worlds / 4 && t.bad.isEmpty do
      val w = World(Random(seed), 4 + seed % 40, wild = true)
      var step = 0
      while step < 40 && t.bad.isEmpty do
        w.frame(t).foreach(e => t.bad = Some(s"種 $seed、$step 歩目: $e"))
        step += 1
      w.wild = false
      w.tame()
      w.frame(t).foreach(e => t.bad = Some(s"種 $seed、値を戻した後: $e"))
      if w.failed then t.bad = Some(s"種 $seed、値を戻しても計算できない")
      w.close()
      seed += 1
    t.bad.foreach(println)
    Check(t.bad.isEmpty, s"${seed - from} 本の木で、値を戻せば元どおりに計算できる (計算できなかった回数は ${t.failures})")

  /** 1 本ずつ 40 回変えて、毎回比べる。 */
  private def compare(name: String, from: Int, worlds: Int, world: Int => World): Unit =
    val s = Tally()
    var seed = from
    while seed < from + worlds && s.bad.isEmpty do
      val w = world(seed)
      var step = 0
      while step < 40 && s.bad.isEmpty do
        w.frame(s).foreach { e =>
          // 同じ種でやり直して、変える前の木も見せる
          val again = world(seed)
          for _ <- 0 until step do again.frame(Tally()): Unit
          s.bad = Some(s"種 $seed、$step 歩目\n変える前: ${again.now()}変えた後: $e")
          again.close()
        }
        step += 1
      w.close()
      seed += 1
    s.bad.foreach(println)
    Check(s.bad.isEmpty, s"${seed - from} 本の${name}を 40 回ずつ変えて、${s.nodes} ノードの位置・大きさ・中身の広がりがどれも同じ (文字を測った回数は 差分 ${s.partly} / 全体 ${s.fully})")

  /** 数えたもの。 */
  private final class Tally:
    var nodes = 0L
    var partly = 0L
    var fully = 0L
    var failures = 0
    var bad: Option[String] = None

  /** 1 本の木と、それを差分で追いかける計算 (a)、毎回はじめからやり直す計算 (b)。wild はとても大きな値も使う。
    * wordy は、折り返す文字と、幅に関わる値を中心にする。floating は、流れから外れた要素とその位置を中心にする。
    */
  private final class World(rnd: Random, most: Int, var wild: Boolean = false, wordy: Boolean = false, floating: Boolean = false):
    private val tree = RetainedTree()
    private val a = YogaLayout.create(Words).fold(e => throw IllegalStateException(e), identity)
    private val b = YogaLayout.create(Words).fold(e => throw IllegalStateException(e), identity)
    private var width  = 200f
    private var height = 150f
    private var gen    = 1
    private var frames = 0L
    /** 番号ごとの、次に使う世代。 */
    private val slots = Array.fill(256)(1)
    /** 直近の計算が失敗したか。 */
    var failed = false
    private val buf = PatchBuffer()

    snapshot(restart = true)
    a.run(tree, width, height): Unit

    def close(): Unit =
      a.close()
      b.close()

    private def live: Vector[TreeNode] =
      def walk(n: TreeNode): Vector[TreeNode] = n +: (0 until n.childCount).toVector.flatMap(i => walk(n.child(i)))
      Layer.values.toVector.flatMap(l => walk(tree.root(l)))
    private def pick[A](xs: Vector[A]): A = xs(rnd.nextInt(xs.length))

    private def send(ps: Patch*): Unit =
      buf.clear()
      put(Patch.DeltaBegin(frames) +: ps*)
      applied()
    private def put(ps: Patch*): Unit = PatchCodec.encodeAll(ps, buf)
    private def applied(): Unit =
      val e = tree.apply(buf, frames)
      if e != PatchError.Ok then throw IllegalStateException(s"${PatchError.describe(e)} (${tree.failedAt})")
    private def raw(n: TreeNode, propId: Int, v: Long, flag: Long = 0L): Unit =
      buf.clear()
      put(Patch.DeltaBegin(frames))
      buf.emit(Abi.Op.setProp(propId, StyleState.Normal), n.id.raw, v, flag)
      applied()

    // ---- 変え方 ----
    private def add(): Unit =
      val parent = pick(live.filter(_.kind == NodeKind.Box.code))
      val used   = live.map(_.index).toSet
      val index  = (Layer.Count until slots.length).find(!used(_)).getOrElse(Layer.Count)
      val id     = Id.make(gen, slots(index), index)
      slots(index) += 1
      val kind = rnd.nextInt(10) match
        case 0 | 1 | 2      => NodeKind.Text
        case 3              => if wordy then NodeKind.Text else NodeKind.Image
        case 4 | 5 if wordy => NodeKind.Text
        case _              => NodeKind.Box
      send(Patch.Add(id, parent.id, rnd.nextInt(parent.childCount + 1), kind))
      val n = tree.find(id)
      if kind == NodeKind.Text then
        words(n)
        if wordy then raw(n, pick(Vector(Props.MarginLeft.id, Props.MarginRight.id)), summon[Bits[Dim]].to(Dim.px(rnd.nextInt(16).toFloat)))
      if floating && rnd.nextInt(4) > 0 then
        raw(n, Props.PositionType.id, Position.Absolute.ordinal.toLong)
        for p <- insets if rnd.nextInt(3) == 0 do raw(n, p, value(p))
      for _ <- 0 until rnd.nextInt(5) do set(n)

    private def words(n: TreeNode): Unit =
      send(Patch.text(n.id, Props.TextContent, Vector.fill(rnd.nextInt(5) + (if wordy then 3 else 0))(s"${8 + rnd.nextInt(40)}${if rnd.nextInt(4) == 0 then "x16" else ""}").mkString(",")))

    private def set(n: TreeNode): Unit =
      val p = pick((if wordy && rnd.nextInt(4) > 0 then across else props).filter(p => (kindMask(p) & (1 << n.kind)) != 0))
      raw(n, p, value(p))

    private def value(p: Int): Long =
      def f32(v: Float) = F32.pack(v)
      def bits(d: Dim)  = summon[Bits[Dim]].to(d)
      typeOf(p) match
        case TDim if allowsUnit(p, Dim.UnitAuto) && rnd.nextInt(4) == 0    => bits(Dim.auto)
        case TDim if allowsUnit(p, Dim.UnitPercent) && rnd.nextInt(3) == 0 => bits(Dim.percent(if wild && rnd.nextInt(3) == 0 then maxOf(p) else rnd.nextInt(101).toFloat))
        case TDim if wild && rnd.nextInt(4) == 0 => bits(Dim.px(if rnd.nextBoolean() then maxOf(p) else minOf(p)))
        case TDim =>
          val small = p >= Props.RowGap.id && p <= Props.Bottom.id
          val v = rnd.nextInt(if small then 12 else 120).toFloat + (if rnd.nextInt(4) == 0 then rnd.nextFloat() else 0f)
          bits(Dim.px(if minOf(p) < 0f && rnd.nextInt(4) == 0 then -v else v))
        case TF32 if wild && rnd.nextInt(4) == 0 => f32(if rnd.nextBoolean() then maxOf(p) else minOf(p))
        case TF32 => f32(math.max(minOf(p), rnd.nextInt(7) / 2f))
        case TVec2 => F32.pack2(rnd.nextInt(4) * 10f, rnd.nextInt(4) * 10f)
        case _ => rnd.nextInt(maxOf(p).toInt + 1).toLong

    /** 長さを 1 つ、少しだけ変える。測った結果の使い回しは、条件が少し違うときがいちばん間違えやすい。 */
    private def nudge(n: TreeNode): Unit =
      val px = props.filter(p => typeOf(p) == TDim && n.valueOf(p) != default(p) && (n.valueOf(p) >>> 32) == Dim.UnitPx)
      if px.isEmpty then set(n)
      else
        val p = pick(px)
        val v = F32.unpack(n.valueOf(p)) + rnd.nextInt(25) - 12f
        raw(n, p, summon[Bits[Dim]].to(Dim.px(math.min(maxOf(p), math.max(minOf(p), v)))))

    /** 位置を変える。ほとんどは、いま指定されている側の px だけ。 */
    private def shove(n: TreeNode): Unit =
      val px = insets.filter(p => (n.valueOf(p) >>> 32) == Dim.UnitPx)
      if px.isEmpty || rnd.nextInt(6) == 0 then raw(n, pick(insets), value(pick(insets)))
      else raw(n, pick(px), summon[Bits[Dim]].to(Dim.px((rnd.nextInt(3200) - 800) / 16f)))

    /** 1 か所を変える。 */
    private def change(): Unit =
      val ns = live.filterNot(_.isLayerRoot)
      if ns.isEmpty then add()
      else
        val n = pick(ns)
        if floating && rnd.nextInt(3) > 0 then shove(n)
        else rnd.nextInt(26) match
          case 0 | 1 | 2 | 3 => if ns.length < most then add() else send(Patch.Remove(n.id))
          case 4             => send(Patch.Remove(n.id))
          case 5 | 6         =>
            // 自分の子孫の下へは移せない
            def within(x: TreeNode): Boolean = (x eq n) || (!x.isLayerRoot && within(x.parent))
            val to = pick(live.filter(x => x.kind == NodeKind.Box.code && !within(x)))
            send(Patch.Move(n.id, to.id, rnd.nextInt(if to eq n.parent then to.childCount else to.childCount + 1)))
          case 7 | 8         => if n.kind == NodeKind.Text.code then words(n) else set(n)
          case 9 | 10        => raw(n, pick(props.filter(p => (kindMask(p) & (1 << n.kind)) != 0)), 0L, Abi.Op.FlagUnset)
          case 11            => if rnd.nextInt(3) == 0 then snapshot(rnd.nextBoolean())
          case 12            =>
            width = rnd.nextInt(400).toFloat
            height = rnd.nextInt(300).toFloat
          case 13 | 14 | 15 | 16 | 17 | 18 => nudge(n)
          case _             => set(n)

    /** 同じ中身の木を全部送り直す。restart なら UI が作り直されたときのように、番号もすべて変わる。 */
    private def snapshot(restart: Boolean): Unit =
      val old = live.filterNot(_.isLayerRoot)
      if restart then
        gen += 1
        tree.expectInstance(gen)
      val order = if restart then rnd.shuffle(old.indices.toVector) else Vector.empty
      val ids   = old.indices.map(i => old(i).id -> (if restart then Id.make(gen, 1, order(i) + Layer.Count) else old(i).id)).toMap
      buf.clear()
      put(Patch.SnapshotBegin(frames, old.length))
      old.foreach { n =>
        val id = ids(n.id)
        val parent = if n.parent.isLayerRoot then Id.make(gen, 0, n.parent.index) else ids(n.parent.id)
        put(Patch.Add(id, parent, n.indexInParent, NodeKind.fromCode(n.kind).getOrElse(NodeKind.Box)))
        props.foreach(p => if n.valueOf(p) != default(p) then buf.emit(Abi.Op.setProp(p, StyleState.Normal), id.raw, n.valueOf(p), 0L))
        if n.kind == NodeKind.Text.code then put(Patch.text(id, Props.TextContent, n.text.toString))
      }
      put(Patch.SnapshotEnd(frames))
      applied()

    /** とても大きな値を取り除く。 */
    def tame(): Unit = live.filterNot(_.isLayerRoot).foreach { n =>
      props.foreach(p => if n.valueOf(p) != default(p) then raw(n, p, value(p)))
    }

    // ---- 比べる ----
    /** 何か所か変えて計算し、違いがあれば説明を返す。 */
    def frame(t: Tally): Option[String] =
      frames += 1
      for _ <- 0 until rnd.nextInt(5) do change()
      val before = live.map(n => n.id -> rect(a.rects, n)).toMap
      val (m, n) = (a.measured, b.measured)
      val ra = a.run(tree, width, height)
      b.invalidate()
      val rb = b.run(tree, width, height)
      t.partly += a.measured - m
      t.fully += b.measured - n
      tree.clearDirty()
      failed = ra.isLeft || rb.isLeft
      if failed then
        t.failures += 1
        if wild then None else Some(s"計算できない: 差分 $ra / 全体 $rb\n${now()}")
      else
        val ns = live
        t.nodes += ns.length
        val off = ns.filter(n => all(a.rects, n) != all(b.rects, n))
        Option.when(off.nonEmpty) {
          val lines = off.map(n => s"${n.id.show}: 差分 ${all(a.rects, n)} / 全体 ${all(b.rects, n)}")
          s"${lines.mkString("\n")}\n${now()}"
        }.orElse {
          // 前のフレームから 1 つでも動いたら、そう報告する。動いていなければ、しない
          val moved = ns.exists(n => before.get(n.id).exists(_ != rect(a.rects, n)))
          Option.when(moved && !ra.contains(true))(s"動いたのに、変化なしと報告した\n${now()}")
        }
    def now(): String = s"画面 $width × $height\n${tree.dump()}"

    private def rect(r: Rects, n: TreeNode): Vector[Float] =
      val i = n.index
      Vector(r.x(i), r.y(i), r.w(i), r.h(i))
    private def all(r: Rects, n: TreeNode): Vector[Float] =
      val i = n.index
      rect(r, n) ++ Vector(r.contentW(i), r.contentH(i)) ++
        (if n.kind == NodeKind.Text.code then Vector(r.textX(i), r.textY(i), r.textW(i), r.wrapW(i)) else Vector.empty)

  /** 横の大きさと並べ方に関わるもの。 */
  private val across: Vector[Int] = Vector(
    Props.Width, Props.MinWidth, Props.MaxWidth, Props.FlexBasis, Props.PaddingLeft, Props.PaddingRight, Props.MarginLeft, Props.MarginRight,
    Props.ColumnGap, Props.FlexDirection, Props.FlexGrow, Props.FlexShrink, Props.AlignItems, Props.AlignSelf, Props.FlexWrap
  ).map(_.id)

  private val insets: Vector[Int] = Vector(Props.Left, Props.Top, Props.Right, Props.Bottom).map(_.id)

  /** 大きさや位置に関わるプロパティ。 */
  private val props: Vector[Int] =
    (0 until MaxId).toVector.filter(p => typeOf(p) != TUnknown && typeOf(p) != TStr && ((groupOf(p) & GLayout) != 0 || p == Props.ScrollAxis.id))
