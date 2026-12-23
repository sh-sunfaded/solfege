package solfege.ir

import scala.util.Random

/** デコーダと保持型ツリーの fuzz (SPEC §9 / §11 I1)。
  *
  * どんな op 列でも (1) 例外を投げない、(2) 木の不変条件が崩れない、(3) 受理したら値はすべて検査済み、
  * の 3 つを確かめる。シードを固定するので失敗は再現できる。
  *
  * 入力は 3 種類を混ぜる: 完全な乱数、正しい op に乱数の引数、正しいバッチの一部書き換え・切り詰め。
  */
object Fuzz:
  final case class Report(batches: Long, patches: Long, accepted: Long, errors: Map[Int, Long])

  private val ops = Array(
    Abi.Op.Add, Abi.Op.Remove, Abi.Op.Move, Abi.Op.StrBegin, Abi.Op.StrChunk, Abi.Op.SetScroll, Abi.Op.SetFocus,
    Abi.Op.Capture, Abi.Op.SetTransition, Abi.Op.SubscribeLayout, Abi.Op.SnapshotBegin, Abi.Op.SnapshotEnd,
    Abi.Op.DeltaBegin
  )

  def run(seed: Long, batches: Int): Report =
    val rnd = Random(seed)
    val limits = Limits(maxNodes = 200, maxDepth = 8, maxStringBytes = 64)
    var tree = RetainedTree(limits)
    val buf = new PatchBuffer
    val errors = scala.collection.mutable.Map.empty[Int, Long].withDefaultValue(0L)
    var patches = 0L
    var accepted = 0L
    var frame = 0L
    var model = Vector.empty[Node]
    tree.expectInstance(1)

    def word(): Long = rnd.nextInt(8) match
      case 0 => 0L
      case 1 => rnd.nextLong()
      case 2 => rnd.nextInt(256).toLong
      case 3 => F32.pack(rnd.nextFloat() * 100f)
      case 4 => F32.pack2(Float.NaN, rnd.nextFloat())
      case 5 => Id.make(1, rnd.nextInt(3), rnd.nextInt(32)).raw
      case 6 => -1L
      case _ => (rnd.nextInt(8).toLong << 8) | rnd.nextInt(5)
    def op(): Int = rnd.nextInt(10) match
      case 0 => rnd.nextInt()
      case n if n < 6 => ops(rnd.nextInt(ops.length))
      case _ => Abi.Op.setProp(rnd.nextInt(210), if rnd.nextInt(4) == 0 then rnd.nextInt(10) else 0)

    def genNodes(next: () => Int, depth: Int): Vector[Node] =
      Vector.fill(rnd.nextInt(4)) {
        val id = Id.make(1, 1, next())
        rnd.nextInt(3) match
          case 0 if depth < 6 => Node.Box(id, genNodes(next, depth + 1), Style.empty.set(Props.Width, Dim.px(rnd.nextInt(100).toFloat)))
          case 1 => Node.Text(id, "日本語" * rnd.nextInt(5), Style.empty.set(Props.FontSize, 1f + rnd.nextInt(40)))
          case _ => Node.Image(id, AtlasRef.of(rnd.nextInt(3)), Vec2.zero, Vec2.of(1f, 1f))
      }

    var k = 0
    while k < batches do
      frame += 1
      buf.clear()
      val mode = rnd.nextInt(10)
      if mode < 2 then
        // 乱数の op 列 (先頭だけ正しい制御 op を付けることが多い)
        if rnd.nextInt(4) != 0 then buf.emit(Abi.Op.DeltaBegin, 0L, frame, 0L)
        val n = rnd.nextInt(40)
        var i = 0
        while i < n do
          buf.emit(op(), word(), word(), word())
          i += 1
      else
        // 正しいバッチを作り、たまに壊す
        var c = 2
        val order = rnd.shuffle((3 until 190).toVector).iterator
        val next = genNodes(() => { c += 1; order.next() }, 0)
        if mode < 5 || model.isEmpty then TreeKit.snapshot(1, frame, next, buf)
        else TreeKit.delta(1, frame, model, next, buf)
        model = next
        if rnd.nextInt(2) == 0 && buf.length > 0 then
          var m = 1 + rnd.nextInt(3)
          while m > 0 do
            val at = rnd.nextInt(buf.length)
            rnd.nextInt(6) match
              case 0 => buf.truncate(math.max(1, at))
              case 1 => buf.poke(math.min(at, buf.length - 1), 0, op().toLong)
              case f => buf.poke(math.min(at, buf.length - 1), 1 + f % 3, word())
            m -= 1
      patches += buf.length
      val e = tree.apply(buf, frame)
      errors(e) += 1
      if e == PatchError.Ok then accepted += 1 else model = Vector.empty
      val bad = tree.checkInvariants()
      if bad.nonEmpty then
        throw new AssertionError(s"seed=$seed batch=$k err=${PatchError.describe(e)}: ${bad.mkString("; ")}")
      tree.takeRequests(): Unit
      tree.clearDirty()
      if rnd.nextInt(2000) == 0 then
        tree = RetainedTree(limits)
        tree.expectInstance(1)
        model = Vector.empty
      k += 1
    Report(batches.toLong, patches, accepted, errors.toMap)

  /** `sbt "irJVM/Test/runMain solfege.ir.Fuzz [秒数] [シード]"` */
  def main(args: Array[String]): Unit =
    val seconds = args.headOption.fold(30)(_.toInt)
    var seed = args.lift(1).fold(20261223L)(_.toLong)
    val end = System.nanoTime() + seconds * 1_000_000_000L
    var total = Report(0, 0, 0, Map.empty)
    while System.nanoTime() < end do
      val r = run(seed, 5_000)
      total = Report(total.batches + r.batches, total.patches + r.patches, total.accepted + r.accepted,
        (total.errors.keySet ++ r.errors.keySet).map(k => k -> (total.errors.getOrElse(k, 0L) + r.errors.getOrElse(k, 0L))).toMap)
      seed += 1
    println(s"fuzz OK: ${total.batches} バッチ / ${total.patches} パッチ (受理 ${total.accepted} バッチ)、最後のシード ${seed - 1}")
    total.errors.toSeq.sortBy(-_._2).foreach((c, n) => println(f"  $n%9d  ${PatchError.describe(c)}"))

class FuzzTest extends munit.FunSuite:
  test("乱数と変異のパッチ列で例外なし・不変条件維持 (20,000 バッチ)") {
    val r = Fuzz.run(seed = 1L, batches = 20_000)
    // 拒否の経路が実際に通っていること (fuzz が空振りしていないことの確認)
    val hit = r.errors.keySet
    assert(r.accepted > 1000, s"受理 ${r.accepted}")
    Seq(PatchError.UnknownOp, PatchError.UnknownProp, PatchError.BadValue, PatchError.UnknownId, PatchError.BadParent,
      PatchError.StringProtocol, PatchError.SnapshotOrder, PatchError.FrameMismatch, PatchError.Truncated)
      .foreach(c => assert(hit(c), s"${PatchError.describe(c)} が一度も出ていない: ${r.errors}"))
  }
