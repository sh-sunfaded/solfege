package solfege.host

import solfege.ir.{Abi, NumTopic, StateWriter, Topic}

/** ゲームから UI へ配る状態の置き場 (SPEC §15.3 Q3)。
  *
  * topic ごとに最新の値だけを覚えておく。UI が作り直されたら、ここから全部を配り直す。
  * 同じフレームに何度入れても、UI に届くのは最後の 1 回だけ。
  */
final class Topics(maxBytes: Int):
  private val words    = Array.fill(Abi.MaxTopics)(new Array[Long](4))
  private val bytes    = new Array[Int](Abi.MaxTopics)
  private val versions = new Array[Int](Abi.MaxTopics)
  private var stored   = 0 // 値がある topic
  private var pending  = 0 // 今のインスタンスにまだ渡していない topic
  private val writer   = StateWriter(maxBytes)

  /** 型付きの値を入れる。 */
  def put[A](t: Topic[A], v: A): Result[SolfegeError, Unit] =
    writer.reset()
    t.codec.write(writer, v)
    if writer.overflowed then Left(SolfegeError.LimitExceeded(s"topic ${t.id} の値が $maxBytes バイトを超えました"))
    else
      val n = writer.byteLength
      val k = (n + 7) >> 3
      val dst = room(t.id, k)
      var same = isStored(t.id) && bytes(t.id) == n
      var i = 0
      while i < k do
        val w = writer.word(i)
        if dst(i) != w then
          same = false
          dst(i) = w
        i += 1
      if !same then mark(t.id, n)
      Right(())

  /** 数値だけの値を入れる (割り当てなし)。`data` の先頭から `t.size` 語を使う。 */
  def put(t: NumTopic, data: Array[Long]): Result[SolfegeError, Unit] =
    if data.length < t.size then Left(SolfegeError.LimitExceeded(s"topic ${t.id} には ${t.size} 語が要ります"))
    else if t.size * 8 > maxBytes then Left(SolfegeError.LimitExceeded(s"topic ${t.id} の値が $maxBytes バイトを超えました"))
    else
      val dst = room(t.id, t.size)
      var same = isStored(t.id) && bytes(t.id) == t.size * 8
      var i = 0
      while i < t.size do
        if dst(i) != data(i) then
          same = false
          dst(i) = data(i)
        i += 1
      if !same then mark(t.id, t.size * 8)
      Right(())

  private def isStored(t: Int): Boolean = (stored & (1 << t)) != 0
  private def room(t: Int, k: Int): Array[Long] =
    // state_chunk は 4 語単位なので、余りの 0 を含めて確保しておく
    if words(t).length < k then words(t) = new Array[Long](((k + 3) >> 2) << 2)
    words(t)
  private def mark(t: Int, len: Int): Unit =
    // 前より短くなったときの残りかすを消す
    val a = words(t)
    var i = (len + 7) >> 3
    while i < a.length do
      a(i) = 0L
      i += 1
    bytes(t) = len
    versions(t) += 1
    stored |= 1 << t
    pending |= 1 << t

  /** すべての topic を配り直しにする (インスタンスを作り直したとき)。 */
  def repushAll(): Unit = pending = stored

  /** 購読されていて、まだ渡していない topic があるか。 */
  def hasPending(subscriptions: Int): Boolean = (pending & subscriptions) != 0

  /** 渡していない値を UI に渡す。false = 呼び出しが失敗した。 */
  def flush(ui: UiInstance): Boolean =
    var rest = pending & ui.subscriptions
    var ok = true
    while ok && rest != 0 do
      val t = java.lang.Integer.numberOfTrailingZeros(rest)
      rest &= rest - 1
      ok = send(ui, t)
      if ok then pending &= ~(1 << t)
    ok

  private def send(ui: UiInstance, t: Int): Boolean =
    val a = words(t)
    val n = bytes(t)
    if n == 24 then ui.pushState(t, versions(t), a(0), a(1), a(2))
    else
      var ok = ui.stateBegin(t, versions(t), n)
      if ok && (ui.value == Abi.StateResult.Ok || ui.value == Abi.StateResult.NotSubscribed) then
        var i = 0
        while ok && i * 8 < n do
          ok = ui.stateChunk(a(i), a(i + 1), a(i + 2), a(i + 3))
          i += 4
        ok && ui.stateCommit()
      else ok
