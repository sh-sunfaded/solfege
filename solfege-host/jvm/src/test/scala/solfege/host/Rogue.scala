package solfege.host

import solfege.ir.*

/** 1 巡 (begin_frame から end_frame まで) の間に、手順を守らない UI ができること。 */
final class RogueTurn(val gen: Int, val frame: Long, val full: Boolean):
  val out = PatchBuffer()
  /** 上限を超えて届かなかったことにするパッチの数。 */
  var lost = 0
  var subscribe = 0
  var bits = 0
  /** Some なら end_frame で止まる。 */
  var fault = Option.empty[SolfegeError]
  val notices = PatchBuffer()
  val lines = scala.collection.mutable.ArrayBuffer.empty[String]

  /** イベントを 1 つ送る。 */
  def notify(kind: Int, a: Long = 0L): Unit = notices.emit(kind, 0L, a, 0L)

  /** 中身のない full snapshot か、差分の始まり。 */
  def begin(nodes: Int = 0): Unit =
    if full then out.emit(Abi.Op.SnapshotBegin, 0L, frame, nodes.toLong) else out.emit(Abi.Op.DeltaBegin, 0L, frame, 0L)
  def end(): Unit = if full then out.emit(Abi.Op.SnapshotEnd, 0L, frame, 0L)
  def send(ps: Patch*): Unit = PatchCodec.encodeAll(ps, out)

/** 悪意のある UI。`turn` が 1 巡ごとに、好きなパッチ・購読・故障・イベント・ログを選ぶ。
  * @param greeting 作られたときに残すログ
  */
final class Rogue(greeting: List[String] = Nil)(turn: RogueTurn => Unit) extends UiModule:
  var created = 0
  /** `arm` に渡った値。 */
  val arms = scala.collection.mutable.ArrayBuffer.empty[Boolean]
  var instantiateError = Option.empty[SolfegeError]

  def close(): Unit = ()
  def instantiate(cfg: HostConfig): Result[SolfegeError, UiInstance] =
    created += 1
    instantiateError.toLeft(One())

  private final class One extends UiInstance:
    private var gen = 0
    private var frames = 0L
    private var now = RogueTurn(0, 0L, true)
    private var subs = 0
    private val lines = scala.collection.mutable.ArrayBuffer.from(greeting)
    var value = 0
    private def ok(): Boolean =
      value = 0
      true
    def setConfig(key: Int, v: Long): Boolean =
      if key == Abi.ConfigKey.InstanceGen then gen = v.toInt
      ok()
    def init(): Boolean = ok()
    def shutdown(): Unit = ()
    def beginFrame(dtUs: Long, flags: Int): Boolean =
      frames += 1
      now = RogueTurn(gen, frames, (flags & Abi.FrameFlag.FullSnapshot) != 0)
      ok()
    def event(kind: Int, target: Long, a: Long, b: Long): Boolean = ok()
    def stateBegin(topic: Int, version: Int, len: Int): Boolean = ok()
    def stateChunk(a: Long, b: Long, c: Long, d: Long): Boolean = ok()
    def stateCommit(): Boolean = ok()
    def pushState(topic: Int, version: Int, a: Long, b: Long, c: Long): Boolean = ok()
    def endFrame(): Boolean =
      turn(now)
      lines ++= now.lines
      subs |= now.subscribe
      value = now.bits
      now.fault.isEmpty
    def fault: SolfegeError = now.fault.getOrElse(SolfegeError.InitFailed("失敗していません"))
    def arm(building: Boolean): Unit = arms += building
    def patches: PatchSource = now.out
    def overflowed: Int = now.lost
    def notices: PatchSource = now.notices
    def subscriptions: Int = subs
    def setClock(ms: Long): Unit = ()
    def drainLogs(f: String => Unit): Unit =
      while lines.nonEmpty do f(lines.remove(0))
    def fuelUsed: Long = 0L
    def close(): Unit = ()
