package solfege.ir

import java.nio.file.{Files, Path}

/** `proofs/Answers` (Lean) と同じ乱数。引き方を変えるときは、両方を直すこと。 */
final class ProofRandom(seed: Long):
  private var s = LongMap.mix(seed)
  def next(): Long =
    val r = LongMap.mix(s)
    s += 0x9e3779b97f4a7c15L
    r
  def below(n: Int): Int = ((next() >>> 1) % n).toInt
  def chance(percent: Int): Boolean = below(100) < percent
  def pick(xs: Array[Long]): Long = xs(below(xs.length))

object ProofRandom:
  /** 要約に 1 語を足す。 */
  def add(h: Long, x: Long): Long = LongMap.mix(h ^ x)

/** `proofs/Answers/Tree.lean` と同じ入力を、実物の `RetainedTree` に当てる。 */
final class ProofTree(seed: Int, say: Option[String => Unit]):
  import ProofRandom.add

  /** 兄弟の多い木を作る */
  private val wide = seed % 5 == 4
  private val limits = seed % 5 match
    case 0 => Limits(maxNodes = 24, maxDepth = 5, maxStringBytes = 64, maxTextBytes = 400, maxTreeWork = 2000000)
    case 1 => Limits(maxNodes = 24, maxDepth = 5, maxStringBytes = 64, maxTextBytes = 90, maxTreeWork = 30)
    case 2 => Limits(maxNodes = 60, maxDepth = 3, maxStringBytes = 300, maxTextBytes = 300, maxTreeWork = 2000000)
    case 3 => Limits(maxNodes = 700, maxDepth = 8, maxStringBytes = 40, maxTextBytes = 5000, maxTreeWork = 150)
    case _ => Limits(maxNodes = 700, maxDepth = 8, maxStringBytes = 40, maxTextBytes = 5000, maxTreeWork = 1200)
  private val rnd  = ProofRandom(seed.toLong)
  private val t    = RetainedTree(limits)
  private val buf  = new PatchBuffer
  private var gen  = 1
  private var asks = List.empty[Long]
  private var told = List.empty[Long]
  private var trouble = 0
  private var frame   = 0L

  var hash    = 0L
  var patches = 0
  val codes   = new Array[Int](24)
  var rebuilt = 0
  var carried = 0

  t.addListener(new TreeListener:
    override def snapshotApplied(): Unit = told = asks.map(id => t.remap(Id.fromRaw(id)).raw)
  )

  // ---- 入力を作る ----
  private def span: Int = math.min(limits.maxNodes + 3, t.capacity)
  private def alive(i: Int): Boolean = !t.isNil(t.nodeAt(i))

  private def search(span: Int, start: Int)(p: Int => Boolean): Int =
    var k = 0
    while k < span && !p((start + k) % span) do k += 1
    if k < span then (start + k) % span else start

  private def node(): Int =
    val start = rnd.below(span)
    val i = search(span, start)(i => i >= 3 && alive(i))
    if alive(i) then i else i % 3

  private def box(): Int =
    val start = rnd.below(span)
    search(span, start)(i => alive(i) && t.nodeAt(i).kind == 1)

  private def idAt(i: Int): Long = if alive(i) then t.nodeAt(i).id.raw else 0L
  private def oops(): Boolean = rnd.chance(trouble)

  private def vary(id: Long): Long =
    if oops() then
      rnd.below(5) match
        case 0 => id ^ 0x1000000000000L
        case 1 => id ^ 0x100000000L
        case 2 => id + 1
        case 3 => rnd.below(4).toLong
        case _ => rnd.next()
    else id

  private val smalls = Array(0L, 1L, 2L, 3L, 4L, 5L, 8L, 9L, 10L, 100L, 255L, 10000L, 10001L, 0x7fffffffL, 0x80000000L, -1L)
  private def wild(): Long = if rnd.chance(60) then rnd.pick(smalls) else rnd.next()

  private val floats = Array(
    0x00000000L, 0x80000000L, 0x00000001L, 0x3f000000L, 0x3f800000L, 0x3f800001L, 0xbf800000L, 0x40000000L, 0x40400000L, 0x41200000L, 0x42c80000L,
    0x42c80001L, 0x44000000L, 0x44000001L, 0x45800000L, 0x461c4000L, 0x46800000L, 0x49742400L, 0x49742401L, 0xc9742400L, 0xc9742401L, 0x7f7fffffL,
    0x7f800000L, 0xff800000L, 0x7fc00000L, 0xffc00001L
  )
  private val tame = Array(0x00000000L, 0x3f000000L, 0x3f800000L, 0x40000000L, 0x41200000L)

  private def float(good: Boolean): Long =
    if good then rnd.pick(tame)
    else if rnd.chance(85) then rnd.pick(floats)
    else rnd.next() & 0xffffffffL

  private def value(p: Int, good: Boolean): Long =
    val odd = rnd.chance(15)
    if !good && odd then wild()
    else
      PropTable.typeOf(p) match
        case 1 => float(good)
        case 2 =>
          val u = rnd.below(if good then 3 else 4)
          if u == 2 then 0x200000000L else (u.toLong << 32) | float(good)
        case 3     => rnd.next() & 0xffffffffL
        case 4 | 5 => if good then rnd.below(2).toLong else rnd.pick(smalls)
        case 6     => if good then rnd.below(6).toLong else rnd.next()
        case 7 =>
          val x = float(good)
          val y = float(good)
          x | (y << 32)
        case _ => rnd.next()

  private def applies(p: Int, kind: Int): Boolean = kind < 8 && (PropTable.kindMask(p) & (1 << kind)) != 0

  private def prop(kind: Int): Int =
    if oops() then rnd.below(260)
    else
      val start = rnd.below(PropTable.slotCount)
      PropTable.propOfSlot(search(PropTable.slotCount, start)(k => applies(PropTable.propOfSlot(k), kind)))

  private def paintProp(kind: Int): Int =
    if oops() then rnd.below(260)
    else
      val start = rnd.below(PropTable.slotCount)
      PropTable.propOfSlot(search(PropTable.slotCount, start) { k =>
        val p = PropTable.propOfSlot(k)
        applies(p, kind) && PropTable.paintIndex(p) >= 0
      })

  private def setOp(p: Int, state: Int): Int = 0x02000000 + state * 65536 + p

  private def setting(id: Long, kind: Int, undo: Boolean): Unit =
    val s0    = if rnd.chance(30) then rnd.pick(Array(1L, 2L, 4L, 8L)).toInt else 0
    val state = if oops() then rnd.below(10) else s0
    val p     = if state == 0 then prop(kind) else paintProp(kind)
    val good  = !oops()
    val a     = if undo then (if good then 0L else wild()) else value(p, good)
    val b     = if oops() then wild() else if undo then 1L else 0L
    buf.emit(setOp(p, state), id, a, b)

  private val pieces: Array[Array[Int]] = Array(
    Array(0x61), Array(0x7f), Array(0x00), Array(0xc2, 0x80), Array(0xc3, 0xa9), Array(0xdf, 0xbf), Array(0xe0, 0xa0, 0x80), Array(0xe3, 0x81, 0x82),
    Array(0xed, 0x9f, 0xbf), Array(0xee, 0x80, 0x80), Array(0xef, 0xbf, 0xbf), Array(0xf0, 0x90, 0x80, 0x80), Array(0xf0, 0x9f, 0x98, 0x80),
    Array(0xf4, 0x8f, 0xbf, 0xbf)
  )

  private def stringing(id: Long, p: Int): Unit =
    val empty = rnd.chance(20)
    val long  = rnd.chance(10)
    val most  = rnd.below(if long then 40 else 9)
    val n     = if empty then 0 else most
    val b = Array.fill(n)(pieces(rnd.below(pieces.length))).flatten
    if oops() && b.length > 0 then
      val i = rnd.below(b.length)
      b(i) = (rnd.next() & 0xffL).toInt
    val size = if oops() then wild() else b.length.toLong
    buf.emit(Abi.Op.StrBegin, id, p.toLong, size)
    val full   = (b.length + 23) / 24
    val chunks = if oops() then rnd.below(full + 2) else full
    def word(at: Int): Long =
      var w = 0L
      var k = 0
      while k < 8 do
        if at + k < b.length then w |= b(at + k).toLong << (k * 8)
        k += 1
      w
    var k = 0
    while k < chunks do
      buf.emit(Abi.Op.StrChunk, word(k * 24), word(k * 24 + 8), word(k * 24 + 16))
      k += 1

  private def textProp(kind: Int): Int =
    if oops() then rnd.below(260)
    else
      val content = rnd.chance(70)
      if kind == 2 && content then 200 else 201

  private def pickKind(): Int =
    if oops() then rnd.below(256)
    else
      val k = rnd.below(10)
      if k < 6 then 1 else if k < 8 then 2 else 3

  /** 親をさかのぼって i に着くか。 */
  private def inside(i: Int, p: Int): Boolean =
    var x = p
    while x != i && x >= 3 do x = t.nodeAt(x).parent.index
    x == i

  private def edit(): Unit =
    val k = rnd.below(100)
    if k < 22 then
      val start  = rnd.below(span)
      val i      = search(span, start)(i => i >= 3 && !alive(i))
      val serial = rnd.below(2)
      val id     = vary(Id.make(t.currentInstanceGen, serial, i).raw)
      val p      = box()
      val parent = vary(idAt(p))
      val room   = t.nodeAt(p).childCount
      val index  = if oops() then wild() else rnd.below(room + 1).toLong
      val kind   = pickKind()
      buf.emit(Abi.Op.Add, id, parent, (index << 8) | kind)
    else if k < 28 then buf.emit(Abi.Op.Remove, vary(idAt(node())), 0L, 0L)
    else if k < 42 then
      val i      = node()
      val q      = box()
      val force  = rnd.chance(10)
      val p      = if inside(i, q) && !force then q % 3 else q
      val id     = vary(idAt(i))
      val parent = vary(idAt(p))
      val kids   = if alive(p) then t.nodeAt(p).childCount else 0
      val room   = if i >= 3 && t.nodeAt(i).parent.index == p then kids - 1 else kids
      val index  = if oops() then wild() else rnd.below(room + 1).toLong
      buf.emit(Abi.Op.Move, id, parent, index)
    else
      val i    = node()
      val id   = vary(idAt(i))
      val kind = t.nodeAt(i).kind
      if k < 64 then setting(id, kind, undo = false)
      else if k < 72 then setting(id, kind, undo = true)
      else if k < 84 then stringing(id, textProp(kind))
      else if k < 87 then
        val x = float(!oops())
        val y = float(!oops())
        val b = if oops() then wild() else rnd.below(2).toLong
        buf.emit(Abi.Op.SetScroll, id, x | (y << 32), b)
      else if k < 90 then buf.emit(Abi.Op.SetFocus, if rnd.chance(30) then 0L else id, 0L, 0L)
      else if k < 92 then buf.emit(Abi.Op.Capture, id, if oops() then wild() else rnd.below(2).toLong, 0L)
      else if k < 96 then
        val p  = paintProp(kind)
        val ms = if oops() then wild() else rnd.pick(Array(0L, 1L, 250L, 60000L))
        val e  = if oops() then rnd.below(256) else rnd.below(4)
        buf.emit(Abi.Op.SetTransition, id, p.toLong, (ms << 8) | e)
      else if k < 98 then buf.emit(Abi.Op.SubscribeLayout, id, if oops() then wild() else rnd.below(2).toLong, 0L)
      else
        val op = rnd.next().toInt | 0x80000000
        val x  = rnd.next()
        val y  = rnd.next()
        val z  = rnd.next()
        buf.emit(op, x, y, z)

  private def delta(): Unit =
    buf.emit(Abi.Op.DeltaBegin, 0L, if oops() then wild() else frame, 0L)
    val n = rnd.below(12)
    (0 until n).foreach(_ => edit())

  private final class Made(val id: Long, val depth: Int, var kids: Int)

  private def snapshot(): Unit =
    val n      = rnd.below(math.min(if wide then 600 else 40, limits.maxNodes) + 1)
    val base   = rnd.below(limits.maxNodes)
    val stride = rnd.pick(Array(1L, 7L, 11L, 13L)).toInt
    val f0     = if oops() then wild() else frame
    val count  = if oops() then wild() else n.toLong
    buf.emit(Abi.Op.SnapshotBegin, 0L, f0, count)
    val boxes = scala.collection.mutable.ArrayBuffer.empty[Made]
    Layer.values.foreach(l => boxes += Made(Id.layer(gen, l).raw, 0, 0))
    (0 until n).foreach { k =>
      val serial = if rnd.chance(5) then 1 else 0
      val id0    = Id.make(gen, serial, 3 + (base + k * stride) % limits.maxNodes).raw
      val j0     = rnd.below(if wide then math.min(5, boxes.length) else boxes.length)
      val p      = boxes(if boxes(j0).depth + 1 > limits.maxDepth then 0 else j0)
      val id     = vary(id0)
      val parent = vary(p.id)
      val index  = if oops() then wild() else rnd.below(p.kids + 1).toLong
      val drawn  = pickKind()
      val kind   = if wide && k % 8 > 0 then 1 + k % 3 else drawn
      buf.emit(Abi.Op.Add, id, parent, (index << 8) | kind)
      p.kids += 1
      if kind == 1 then boxes += Made(id0, p.depth + 1, 0)
      if rnd.chance(60) then buf.emit(setOp(Props.Key.id, 0), id0, rnd.below(6).toLong, 0L)
      if rnd.chance(25) then stringing(id0, textProp(kind))
      if rnd.chance(25) then setting(id0, kind, undo = false)
    }
    buf.emit(Abi.Op.SnapshotEnd, 0L, if oops() then wild() else frame, 0L)

  private def poke(): Unit =
    val i = rnd.below(buf.length)
    val f = rnd.below(4)
    buf.poke(i, f, wild())

  // ---- 要約 ----
  private def bytes(h: Long, b: Utf8Text): Long =
    var r = add(h, b.length.toLong)
    var i = 0
    while i < b.length do
      r = add(r, b.byteAt(i).toLong & 0xffL)
      i += 1
    r

  private def digest(n: TreeNode, h0: Long): Long =
    var h = h0
    def put(x: Long): Unit = h = add(h, x)
    put(n.id.raw)
    put(n.kind.toLong)
    put(n.parent.index.toLong)
    put(n.depth.toLong)
    put(n.childCount.toLong)
    (0 until n.childCount).foreach(i => put(n.child(i).index.toLong))
    n.values.foreach(put)
    put(n.explicitMask)
    put(n.over.length.toLong)
    n.over.foreach(put)
    put(n.overMask.toLong & 0xffffffffL)
    put(n.trans.length.toLong)
    n.trans.foreach(v => put(v.toLong))
    put(if n.wantsLayout then 1L else 0L)
    put(java.lang.Float.floatToRawIntBits(n.scrollX).toLong & 0xffffffffL)
    put(java.lang.Float.floatToRawIntBits(n.scrollY).toLong & 0xffffffffL)
    bytes(bytes(h, n.text), n.label)

  private def summary(): Long =
    var h = t.capacity.toLong
    h = add(h, t.currentInstanceGen.toLong)
    h = add(h, t.nodeCount.toLong)
    h = add(h, t.textLength.toLong)
    (0 until t.capacity).foreach(i => if alive(i) then h = digest(t.nodeAt(i), add(h, i.toLong)))
    h

  // ---- 1 フレーム ----
  def run(frames: Int): Unit =
    var fresh = true
    (0 until frames).foreach { k =>
      frame = k + 1L
      trouble = if rnd.chance(55) then 0 else 4
      asks = Nil
      told = Nil
      val n = rnd.below(4)
      (0 until n).foreach { _ =>
        val i = node()
        asks = asks :+ vary(idAt(i))
      }
      buf.clear()
      if rnd.chance(if fresh then 92 else 12) then snapshot() else delta()
      if trouble > 0 then
        if rnd.chance(30) then poke()
        if rnd.chance(10) then buf.truncate(rnd.below(buf.length + 1))
      say.foreach { p =>
        (0 until buf.length).foreach { i =>
          p(s"  ${ProofAnswers.hex(buf.op(i).toLong & 0xffffffffL)} ${ProofAnswers.hex(buf.id(i))} ${ProofAnswers.hex(buf.a(i))} ${ProofAnswers.hex(buf.b(i))}")
        }
      }
      val e = t.apply(buf, frame)
      val headed = buf.length > 0 && (buf.op(0) == Abi.Op.DeltaBegin || buf.op(0) == Abi.Op.SnapshotBegin)
      hash = add(hash, e.toLong)
      if e != PatchError.Ok && e != PatchError.Truncated && headed then hash = add(hash, t.failedAt.toLong)
      hash = add(hash, t.lastWork)
      hash = add(hash, if t.lastWasSnapshot then 1L else 0L)
      hash = add(hash, t.takeRequests().length.toLong)
      told.foreach(id => hash = add(hash, id))
      hash = add(hash, summary())
      say.foreach(_(s"$k: ${buf.length} patches, error $e at ${t.failedAt}, work ${t.lastWork}, nodes ${t.nodeCount}, text ${t.textLength}, " +
        s"told ${told.map(ProofAnswers.hex)}, ${ProofAnswers.hex(hash)}"))
      val bad = t.checkInvariants()
      if bad.nonEmpty then throw new AssertionError(s"seed=$seed frame=$k: ${bad.mkString("; ")}")
      patches += buf.length
      codes(e) += 1
      if t.lastWasSnapshot && e == PatchError.Ok then rebuilt += 1
      carried += told.count(_ != 0L)
      t.clearDirty()
      fresh = e != PatchError.Ok
      if rnd.chance(40) then
        val i = node()
        val x = rnd.pick(ProofTree.scrolls).toInt
        val y = rnd.pick(ProofTree.scrolls).toInt
        t.nodeAt(i).scrollX = java.lang.Float.intBitsToFloat(x)
        t.nodeAt(i).scrollY = java.lang.Float.intBitsToFloat(y)
      if rnd.chance(5) then
        gen = 1 + rnd.below(3)
        t.expectInstance(gen)
        fresh = true
      if rnd.chance(1) then
        t.clear()
        fresh = true
    }

object ProofTree:
  private val scrolls = Array(0L, 0x80000000L, 0x3f800000L, 0x41200000L)

object ProofAnswers:
  val Frames = 250

  def hex(x: Long): String = String.format("%016x", Long.box(x))

  /** 答えのファイル (見出しを除いた行)。 */
  def lines(name: String): Vector[String] =
    val file = Iterator.iterate(Path.of("").toAbsolutePath)(_.getParent).map(_.resolve(s"proofs/answers/$name.txt")).take(8).find(Files.exists(_))
    val path = file.getOrElse(throw new AssertionError(s"proofs/answers/$name.txt が見つからない"))
    Files.readString(path).linesIterator.filterNot(_.startsWith("#")).toVector

  /** 1 つの種について、フレームごとの詳しい様子を出す (`lake exe answers tree <種>` と見比べる)。 */
  def main(args: Array[String]): Unit = ProofTree(args(0).toInt, Some(println)).run(Frames)

/** Lean で証明した関数と、ここの実装が、同じ入力に同じ答えを出すこと。答えは `scripts/run-proofs.sh` が書き出す。 */
class ProofAnswersTest extends munit.FunSuite:
  import ProofRandom.add

  test("木とパッチの読み取りが、証明した関数と同じ答えを出す (30,000 フレーム)") {
    val want   = ProofAnswers.lines("tree")
    val codes  = new Array[Int](24)
    var frames, patches, rebuilt, carried = 0
    want.init.foreach { line =>
      val seed = line.takeWhile(_ != ' ').toInt
      val r = ProofTree(seed, None)
      r.run(ProofAnswers.Frames)
      assertEquals(s"$seed ${r.patches} ${ProofAnswers.hex(r.hash)}", line)
      frames += ProofAnswers.Frames
      patches += r.patches
      rebuilt += r.rebuilt
      carried += r.carried
      codes.indices.foreach(i => codes(i) += r.codes(i))
    }
    assertEquals(s"total $frames $patches $rebuilt $carried ${codes.mkString(" ")}", want.last)
    // 空振りしていないこと: どのエラーも、少なくとも 1 度は起きている
    codes.zipWithIndex.foreach((n, e) => assert(n > 0, s"${PatchError.describe(e)} が一度も出ていない"))
  }

  private val edges = Array(
    0x00000000, 0x00000001, 0x007fffff, 0x00800000, 0x3f800000, 0x40000000, 0x40400000, 0x40a00000, 0x41000000, 0x42c80000, 0x437f0000,
    0x43fa0000, 0x44000000, 0x447a0000, 0x45800000, 0x461c4000, 0x46800000, 0x49742400, 0x4b000000, 0x4effffff, 0x4f000000, 0x7f7fffff,
    0x7f800000, 0x7fc00000, 0x7fffffff
  )

  private def rawValue(r: ProofRandom): Long =
    def low(x: Int): Long = x.toLong & 0xffffffffL
    val v = r.below(4) match
      case 0 => r.next()
      case 1 =>
        val e = edges(r.below(edges.length))
        val d = r.below(3)
        low((e + d - 1) | (r.below(2) << 31))
      case 2 => r.below(300) - 20L
      case _ =>
        val hi = edges(r.below(edges.length))
        (low(hi) << 32) | low(edges(r.below(edges.length)))
    val unit = r.below(8)
    if unit < 4 then (v & 0xffffffffL) | (unit.toLong << 32) else v

  test("値の検査が、証明した関数と同じ答えを出す (プロパティごとに 2,000 個)") {
    ProofAnswers.lines("small").filter(_.startsWith("value ")).foreach { line =>
      val p = line.split(' ')(1).toInt
      val r = ProofRandom(1000L + p)
      var h = 0L
      var good = 0
      (0 until 2000).foreach { _ =>
        val e = PropTable.check(p, rawValue(r))
        if e == PatchError.Ok then good += 1
        h = add(h, e.toLong)
      }
      assertEquals(s"value $p $good ${ProofAnswers.hex(h)}", line)
    }
  }

  test("UTF-8 の検査が、証明した関数と同じ答えを出す (長さ 3 までのすべての列)") {
    val leads = Array(0x00, 0x41, 0x7f, 0x80, 0x8f, 0x90, 0x9f, 0xa0, 0xbf, 0xc0, 0xc1, 0xc2, 0xdf, 0xe0, 0xe1, 0xec, 0xed, 0xee, 0xef, 0xf0,
      0xf1, 0xf3, 0xf4, 0xf5, 0xff)
    val b = new Array[Byte](5)
    var h = 0L
    var n = 0
    val out = Vector.newBuilder[String]
    def valid(len: Int): Boolean =
      val ok = Utf8.isValid(b, len)
      if ok then n += 1
      ok
    def one(len: Int): Unit = h = add(h, if valid(len) then 1L else 0L)
    def done(len: Int): Unit =
      out += s"utf8 $len $n ${ProofAnswers.hex(h)}"
      h = 0L
      n = 0
    val all = 0 until 256
    all.foreach { x => b(0) = x.toByte; one(1) }
    done(1)
    for x <- all; y <- all do
      b(0) = x.toByte
      b(1) = y.toByte
      one(2)
    done(2)
    for x <- all; y <- all; c <- 0 until 4 do
      b(0) = x.toByte
      b(1) = y.toByte
      var w = 0L
      var d = 0
      while d < 64 do
        b(2) = (c * 64 + d).toByte
        if valid(3) then w |= 1L << d
        d += 1
      h = add(h, w)
    done(3)
    for x <- leads; y <- leads; z <- leads; w <- leads do
      b(0) = x.toByte
      b(1) = y.toByte
      b(2) = z.toByte
      b(3) = w.toByte
      one(4)
    done(4)
    b(0) = 0xe3.toByte
    for x <- leads; y <- leads; z <- leads; w <- leads do
      b(1) = x.toByte
      b(2) = y.toByte
      b(3) = z.toByte
      b(4) = w.toByte
      one(5)
    done(5)
    assertEquals(out.result(), ProofAnswers.lines("small").filter(_.startsWith("utf8 ")))
  }

  test("安定キーの表が、証明した関数と同じ答えを出す") {
    ProofAnswers.lines("small").filter(_.startsWith("map ")).foreach { line =>
      val seed = line.split(' ')(1).toInt
      val r = ProofRandom(2000L + seed)
      val m = LongMap()
      var h = 0L
      (0 until 60).foreach { _ =>
        val room = 1 + r.below(70)
        val wide = r.chance(30)
        m.reset(room)
        h = add(h, m.capacity.toLong)
        (0 until room).foreach { k =>
          val key   = if wide then r.next() else r.below(90).toLong
          val other = if wide then r.next() else r.below(90).toLong
          m.add(key, k)
          h = add(h, m.get(other).toLong)
          h = add(h, m.size.toLong)
          h = add(h, m.skipped)
        }
      }
      assertEquals(s"map $seed ${m.skipped} ${ProofAnswers.hex(h)}", line)
    }
  }
