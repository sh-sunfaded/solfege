package solfege.ui

import solfege.ir.*

/** host から届く状態 (topic) の受け口。
  *
  * 最新の payload は topic ごとに 1 つだけ覚えておき、後から購読した側にはそれを渡す。
  * wasm 側の状態は trap で消えるので、消えて困るものはゲーム側に置いて topic で配る (SPEC §15.3)。
  */
object Topics:
  /** 型付きの購読。 */
  private trait Sink:
    def accept(r: StateReader): Unit

  private val reader = StateReader()
  private var last: Array[Array[Long]] = Array.empty
  private var lastLen: Array[Int] = new Array[Int](0)
  private var version: Array[Int] = new Array[Int](0)
  private var has: Array[Boolean] = new Array[Boolean](0)
  private var sinks: Array[List[Sink]] = Array.empty
  // 数値だけの購読 (topic ごとに (ノード, 世代, 語の位置) の並び)
  private var numSubs: Array[Array[Int]] = Array.empty
  private var numCount: Array[Int] = new Array[Int](0)
  private var subscribed = 0
  // 受信途中の payload
  private var staging = new Array[Long](0)
  private var stTopic = -1
  private var stVersion = 0
  private var stLen = 0
  private var stAt = 0
  private var maxBytes = Limits().maxStateBytes

  reset()

  def reset(): Unit =
    last = Array.fill(Abi.MaxTopics)(new Array[Long](4))
    lastLen = new Array[Int](Abi.MaxTopics)
    version = new Array[Int](Abi.MaxTopics)
    has = new Array[Boolean](Abi.MaxTopics)
    sinks = Array.fill(Abi.MaxTopics)(Nil)
    numSubs = Array.fill(Abi.MaxTopics)(new Array[Int](0))
    numCount = new Array[Int](Abi.MaxTopics)
    subscribed = 0
    stTopic = -1
    setMax(Limits().maxStateBytes)

  def setMax(bytes: Int): Unit =
    maxBytes = bytes
    staging = new Array[Long](bytes / 8 + 4)

  private def subscribe(topic: Int): Unit =
    if (subscribed & (1 << topic)) == 0 then
      subscribed |= 1 << topic
      Port.subscribeState(topic): Unit

  /** 今のスコープで topic を購読する。まだ届いていなければ `initial`。 */
  def signal[A](t: Topic[A]): Signal[A] =
    val v = Var.ref(t.initial)
    val sink = new Sink:
      def accept(r: StateReader): Unit =
        val a = t.codec.read(r)
        if r.failed then
          UiErrors.report(UiErrorSite.StateDecode, -1, new IllegalArgumentException(s"topic ${t.id} の payload を読めません"))
        else v.setGeneric(a)
    sinks(t.id) = sink :: sinks(t.id)
    Rx.onCleanup(() => sinks(t.id) = sinks(t.id).filterNot(_ eq sink))
    subscribe(t.id)
    if has(t.id) then
      reader.reset(last(t.id), lastLen(t.id))
      sink.accept(reader)
    v

  /** `NumTopic` の i 番目の語を数値の Signal として読む。届くたびの割り当てはない。 */
  def word[A](t: NumTopic, i: Int, b: Bits[A], init: Long): Signal[A] =
    require(i >= 0 && i < t.size, s"NumTopic ${t.id} の範囲外です: $i")
    val v = Var.num[A](if has(t.id) then at(last(t.id), lastLen(t.id), i, init) else init, b)
    val n = numCount(t.id)
    if n * 3 == numSubs(t.id).length then numSubs(t.id) = java.util.Arrays.copyOf(numSubs(t.id), math.max(24, n * 6))
    val a = numSubs(t.id)
    a(n * 3) = v.id
    a(n * 3 + 1) = v.gen
    a(n * 3 + 2) = i
    numCount(t.id) = n + 1
    subscribe(t.id)
    v

  private def at(ws: Array[Long], len: Int, i: Int, otherwise: Long): Long = if (i + 1) * 8 <= len then ws(i) else otherwise

  // ---- ABI (SPEC §17) ----
  def begin(topic: Int, ver: Int, len: Int): Int =
    stTopic = -1
    if topic < 0 || topic >= Abi.MaxTopics || len < 0 || len > maxBytes then Abi.StateResult.Invalid
    else if stale(topic, ver) then Abi.StateResult.StaleVersion
    else
      stTopic = topic
      stVersion = ver
      stLen = len
      stAt = 0
      if (subscribed & (1 << topic)) == 0 then Abi.StateResult.NotSubscribed else Abi.StateResult.Ok

  def chunk(a: Long, b: Long, c: Long, d: Long): Int =
    if stTopic < 0 || stAt * 8 >= stLen then
      stTopic = -1
      Abi.StateResult.Invalid
    else
      val w = staging
      w(stAt) = a
      w(stAt + 1) = b
      w(stAt + 2) = c
      w(stAt + 3) = d
      stAt += 4
      Abi.StateResult.Ok

  def commit(): Int =
    val t = stTopic
    stTopic = -1
    if t < 0 || stAt * 8 < stLen then Abi.StateResult.Invalid
    else
      version(t) = stVersion
      has(t) = true
      val words = (stLen + 7) >> 3
      if last(t).length < words then last(t) = new Array[Long](words)
      System.arraycopy(staging, 0, last(t), 0, words)
      lastLen(t) = stLen
      deliver(t)
      Abi.StateResult.Ok

  /** 24 バイト以下の近道 (begin + chunk + commit と同じ)。 */
  def push(topic: Int, ver: Int, a: Long, b: Long, c: Long): Int =
    val r = begin(topic, ver, 24)
    if r == Abi.StateResult.Invalid || r == Abi.StateResult.StaleVersion then r
    else
      chunk(a, b, c, 0L): Unit
      commit(): Unit
      r

  /** end_frame までに commit されなかった payload は捨てる。 */
  def abandon(): Unit = stTopic = -1

  /** 版は一周しても比べられるよう差の符号で見る。 */
  private def stale(topic: Int, ver: Int): Boolean = has(topic) && ver - version(topic) <= 0

  private def deliver(t: Int): Unit =
    val ws = last(t)
    val len = lastLen(t)
    val a = numSubs(t)
    var n = numCount(t)
    var i = 0
    while i < n do
      val node = a(i * 3)
      if Rx.alive(node, a(i * 3 + 1)) then
        val k = a(i * 3 + 2)
        if (k + 1) * 8 <= len then Rx.setNum(node, ws(k))
        i += 1
      else
        // 購読していたスコープが消えた。末尾で埋める
        n -= 1
        a(i * 3) = a(n * 3)
        a(i * 3 + 1) = a(n * 3 + 1)
        a(i * 3 + 2) = a(n * 3 + 2)
    numCount(t) = n
    sinks(t).foreach { s =>
      reader.reset(ws, len)
      s.accept(reader)
    }

extension [A](t: Topic[A])
  /** 今のスコープで購読した Signal。何度も使うなら 1 度だけ呼んで使い回す。 */
  def signal: Signal[A] = Topics.signal(t)

extension (t: NumTopic)
  def long(i: Int): Signal[Long]     = Topics.word(t, i, Bits.long, 0L)
  def int(i: Int): Signal[Int]       = Topics.word(t, i, Bits.int, 0L)
  def double(i: Int): Signal[Double] = Topics.word(t, i, Bits.double, 0L)
  def bool(i: Int): Signal[Boolean]  = Topics.word(t, i, Bits.bool, 0L)

extension [A](e: AppEvent[A])
  /** ゲームへ通知する。1 フレームの上限は 256 件 (SPEC §9)。 */
  def emit(a: A): Unit = Port.emitEvent(e.kind, e.payload.id(a), e.payload.a(a), e.payload.b(a))
  /** `onClick --> started.on(_ => ())` のように届け先として使う。 */
  def on[E](f: E => A): Observer[E] = x => e.emit(f(x))
