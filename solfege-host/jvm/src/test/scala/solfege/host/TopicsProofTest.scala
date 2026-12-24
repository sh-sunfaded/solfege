package solfege.host

import solfege.ir.*
import solfege.proof.{Proof, ProofRandom}

/** Lean で証明した状態の受け渡し (`proofs/Solfege/Topics.lean`) と、`StateWriter`・`Topics` が同じ動きをすること。
  *
  * 入力の作り方は `proofs/Answers/Parts.lean` と同じにしてある。
  */
class TopicsProofTest extends munit.FunSuite:
  import Proof.add

  private enum Value derives CanEqual:
    case Bytes(v: Vector[Int])
    case Nums(size: Int, data: Array[Long])

  /** 1 バイトずつ書くだけの値。書くのは下の 8 ビットだけなので、上の桁に何が入っていてもよい。 */
  private given bytes: StateCodec[Vector[Int]] with
    def write(w: StateWriter, a: Vector[Int]): Unit = a.foreach(x => w.u8(x - 256))
    def read(r: StateReader): Vector[Int]           = Vector.empty

  /** 渡されたものを要約するだけの UI */
  private final class Listener extends UiInstance:
    var h    = 0L
    var sent = 0
    var subscriptions = 0
    def stateBegin(topic: Int, version: Int, len: Int): Boolean =
      sent += 1
      h = Vector(2L, topic.toLong, version & 0xffffffffL, len.toLong).foldLeft(h)(add)
      true
    def stateChunk(a: Long, b: Long, c: Long, d: Long): Boolean =
      h = add(add(add(h, a), b), add(c, d))
      true
    def stateCommit(): Boolean =
      h = add(h, 4L)
      true
    def pushState(topic: Int, version: Int, a: Long, b: Long, c: Long): Boolean =
      sent += 1
      h = add(Vector(1L, topic.toLong, version & 0xffffffffL, a).foldLeft(h)(add), add(b, c))
      true
    def value: Int = Abi.StateResult.Ok
    // 状態を渡すあいだは、ほかの関数は呼ばれない
    private def never(): Nothing = fail("状態の受け渡しでは呼ばないはずの関数")
    def setConfig(key: Int, v: Long): Boolean = never()
    def init(): Boolean = never()
    def shutdown(): Unit = never()
    def beginFrame(dtUs: Long, flags: Int): Boolean = never()
    def event(kind: Int, target: Long, a: Long, b: Long): Boolean = never()
    def endFrame(): Boolean = never()
    def fault: SolfegeError = never()
    def arm(building: Boolean): Unit = never()
    def patches: PatchSource = never()
    def overflowed: Int = never()
    def notices: PatchSource = never()
    def setClock(ms: Long): Unit = never()
    def drainLogs(f: String => Unit): Unit = never()
    def fuelUsed: Long = never()
    def close(): Unit = never()

  /** 値。ちょうど 24 バイトのもの、上限の前後のものを混ぜる。 */
  private def value(r: ProofRandom, max: Int): Value =
    val k = r.below(100)
    if k < 65 then
      val near = r.below(5)
      val any  = r.below(70)
      val n    = if k < 15 then 24 else if k < 25 then max - 2 + near else any
      Value.Bytes(Vector.fill(n) {
        val x = r.below(260)
        if x < 256 then x else 0
      }.reverse)
    else
      val near  = r.below(2)
      val any   = r.below(9)
      val size  = math.min(512, if k < 75 then 3 else if k < 80 then max / 8 + near else 1 + any)
      val short = r.chance(5)
      Value.Nums(size, Array.fill(if short then size - 1 else size + size % 3)(r.next()))

  /** 終わりだけを短くしたもの。残りの所は前と同じなので、長さを見ないと変わったことに気づかない。 */
  private def shorter(v: Value): Value = v match
    case Value.Bytes(b)         => Value.Bytes(b.dropRight(1))
    case Value.Nums(size, data) => Value.Nums(math.max(1, size - 1), data)

  test("入れた値と渡した値が、証明した関数と同じになる") {
    val want = Proof.lines("parts").filter(_.startsWith("topics "))
    assertEquals(want.length, 40)
    val got = want.indices.toVector.map { seed =>
      val r   = ProofRandom(16000L + seed)
      val max = Array(32, 100, 512, 4096)(seed % 4)
      val topics = Topics(max)
      val ui     = Listener()
      val last   = Array.fill[Value](Abi.MaxTopics)(Value.Bytes(Vector.empty))
      var refused = 0
      for _ <- 0 until 400 do
        val k = r.below(100)
        val t = Array(0, 1, 2, 3, 15, 16, 30, 31)(r.below(8))
        val v = value(r, max)
        ui.subscriptions = r.next().toInt
        if k < 75 then
          val x = if k < 10 then last(t) else if k < 20 then shorter(last(t)) else v
          last(t) = x
          val done = x match
            case Value.Bytes(b)         => topics.put(Topic(t, Vector.empty[Int]), b)
            case Value.Nums(size, data) => topics.put(NumTopic(t, size), data)
          if done.isLeft then refused += 1
          ui.h = add(ui.h, if done.isRight then 1L else 0L)
        else if k < 95 then assert(topics.flush(ui))
        else topics.repushAll()
        ui.h = add(ui.h, (0 until Abi.MaxTopics).foldLeft(0L)((n, t) => n * 2 + (if topics.hasPending(1 << t) then 1 else 0)))
      s"topics $seed ${ui.sent} $refused ${Proof.hex(ui.h)}"
    }
    assertEquals(got, want)
  }
