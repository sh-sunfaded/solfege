package solfege.ui

import solfege.ir.{Abi, Id, Layer, NodeKind, PatchError, PropTable, Props, UiErrorSite}

/** wasm 側の保持型ツリー (SPEC §15.3 A6) と差分の送出。
  *
  * 束縛はこの表を更新し、表がパッチを作る。full snapshot は表の走査だけで作れる。
  *
  *  - 構造 (ADD / REMOVE / MOVE) はその場で送る (index は送った順に意味を持つため)
  *  - 値 (SET_PROP / 文字列 / transition) は変わったものを覚えておき、フレームの終わりに 1 度だけ送る。
  *    同じフレームの (id, prop) は自然に後勝ちになり、必ず親 ADD → 子 ADD → SET の順になる (SPEC §16)
  *  - スクロールやフォーカスの要求は最後に送る
  *
  * ノードはすべて番号で指す。オブジェクトの親子参照は持たない。
  */
object Tree:
  /** split / when の位置を示す見えないノード。host には送らない。 */
  inline val KindAnchor = 0
  private inline val KindFree = -1

  // エントリの鍵: `state<<16 | propId`。値の種類が違うものは state の上位に印を付ける
  private inline val KeyTransition = 0x01000000
  private inline val KeySubscribe  = 0x02000000

  // ---- ノード ----
  private var cap = 0
  private var kind: Array[Int]     = new Array[Int](0)
  private var slotGen: Array[Int]  = new Array[Int](0)
  private var parent: Array[Int]   = new Array[Int](0)
  private var firstC: Array[Int]   = new Array[Int](0)
  private var lastC: Array[Int]    = new Array[Int](0)
  private var nextS: Array[Int]    = new Array[Int](0)
  private var prevS: Array[Int]    = new Array[Int](0)
  private var live: Array[Boolean] = new Array[Boolean](0) // レイヤールートにつながっている (host にもある)
  private var props: Array[Int]    = new Array[Int](0)     // エントリの連結リスト
  private var hands: Array[Int]    = new Array[Int](0)     // ハンドラの連結リスト
  private var ownN: Array[Int]     = new Array[Int](0)     // 同じスコープのノード (空きノードでは空きリスト)
  private var freeN = -1
  private var topN  = 0
  private var nLive = 0

  // ---- エントリ (ノードの値) ----
  private var eCap = 0
  private var eKey: Array[Int]     = new Array[Int](0)
  private var eNode: Array[Int]    = new Array[Int](0) // -1 = 空き
  private var eNext: Array[Int]    = new Array[Int](0)
  private var eVal: Array[Long]    = new Array[Long](0)
  private var eDirty: Array[Boolean] = new Array[Boolean](0)
  // 文字列エントリの中身 (UTF-8 を詰めた i64 の列) は 1 本の配列に詰め、位置と確保した語数だけを覚える
  // (文字列ごとに配列を作らないため)。`eVal` はバイト数
  private var eAt: Array[Int]      = new Array[Int](0)
  private var eRoom: Array[Int]    = new Array[Int](0)
  private var texts: Array[Long]   = new Array[Long](0)
  private var textTop  = 0 // ここから後ろは空き
  private var textDead = 0 // 使われなくなった語の数
  private var freeE = -1
  private var topE  = 0
  private var dirty: Array[Int] = new Array[Int](0)
  private var nDirty = 0

  // ---- ハンドラ ----
  private var hKind: Array[Int]     = new Array[Int](0) // `phase<<8 | 入力 kind`
  private var hNext: Array[Int]     = new Array[Int](0)
  private var hFn: Array[Handler]   = Array.empty
  private var freeH = -1
  private var topH  = 0

  // ---- 1 度きりの要求 (op, ノード, 世代, a, b) ----
  private var reqs: Array[Long] = new Array[Long](0)
  private var nReqs = 0

  // ---- フレーム ----
  private var instanceGen = 0
  private var frame = 0L
  /** 差分を送ってよいか。full snapshot を返すフレームと init 中は false。 */
  private var emitting = false
  private var opened = false

  reset(0)

  def reset(gen: Int): Unit =
    instanceGen = gen
    cap = 256
    kind = Array.fill(cap)(KindFree)
    slotGen = new Array[Int](cap)
    parent = filled(cap)
    firstC = filled(cap)
    lastC = filled(cap)
    nextS = filled(cap)
    prevS = filled(cap)
    live = new Array[Boolean](cap)
    props = filled(cap)
    hands = filled(cap)
    ownN = filled(cap)
    freeN = -1
    topN = Layer.Count
    nLive = 0
    var i = 0
    while i < Layer.Count do
      kind(i) = NodeKind.Box.code
      live(i) = true
      i += 1
    eCap = 1024
    eKey = new Array[Int](eCap)
    eNode = filled(eCap)
    eNext = filled(eCap)
    eVal = new Array[Long](eCap)
    eDirty = new Array[Boolean](eCap)
    eAt = new Array[Int](eCap)
    eRoom = new Array[Int](eCap)
    texts = new Array[Long](1024)
    textTop = 0
    textDead = 0
    freeE = -1
    topE = 0
    dirty = new Array[Int](256)
    nDirty = 0
    hKind = new Array[Int](32)
    hNext = filled(32)
    hFn = Array.fill(32)(Handler.Nothing)
    freeH = -1
    topH = 0
    reqs = new Array[Long](40)
    nReqs = 0
    frame = 0L
    emitting = false
    opened = false

  private def filled(n: Int): Array[Int] = Array.fill(n)(-1)
  private def grown(a: Array[Int], n: Int, fill: Int): Array[Int] =
    val b = java.util.Arrays.copyOf(a, n)
    if fill != 0 then java.util.Arrays.fill(b, a.length, n, fill)
    b

  // ---- 参照 ----
  def rootOf(l: Layer): Int = l.code
  /** host から見える (つながっている) ノードの数。レイヤールートを除く。 */
  def nodeCount: Int = nLive
  def idOf(n: Int): Long = Id.make(instanceGen, slotGen(n), n).raw
  def genOf(n: Int): Int = slotGen(n)
  def kindOf(n: Int): Int = kind(n)
  def parentOf(n: Int): Int = parent(n)
  def handlersOf(n: Int): Int = hands(n)
  def handlerKind(h: Int): Int = hKind(h)
  def handlerFn(h: Int): Handler = hFn(h)
  def handlerNext(h: Int): Int = hNext(h)

  /** host が送ってきた Id を番号に直す。消えたノードや別インスタンスの Id なら -1。 */
  def resolve(raw: Long): Int =
    val id = Id.fromRaw(raw)
    val i = id.index
    if id.instanceGen == instanceGen && i >= 0 && i < topN && kind(i) > 0 && slotGen(i) == id.slotGen && live(i) then i else -1

  // ---- ノードの生成と破棄 ----
  /** つながっていないノードを作る。現在の所有スコープに属し、スコープの破棄で消える。 */
  def create(k: Int): Int =
    val n =
      if freeN >= 0 then
        val x = freeN
        freeN = ownN(x)
        x
      else
        if topN == cap then growNodes()
        topN += 1
        topN - 1
    kind(n) = k
    slotGen(n) += 1
    parent(n) = -1
    firstC(n) = -1
    lastC(n) = -1
    nextS(n) = -1
    prevS(n) = -1
    live(n) = false
    props(n) = -1
    hands(n) = -1
    ownN(n) = Rx.ownElement(n)
    n

  private def growNodes(): Unit =
    val old = cap
    cap *= 2
    kind = grown(kind, cap, KindFree)
    slotGen = grown(slotGen, cap, 0)
    parent = grown(parent, cap, -1)
    firstC = grown(firstC, cap, -1)
    lastC = grown(lastC, cap, -1)
    nextS = grown(nextS, cap, -1)
    prevS = grown(prevS, cap, -1)
    val l = new Array[Boolean](cap)
    System.arraycopy(live, 0, l, 0, old)
    live = l
    props = grown(props, cap, -1)
    hands = grown(hands, cap, -1)
    ownN = grown(ownN, cap, -1)

  /** スコープの破棄。連結リスト head のノードをすべて消す (まだつながっていれば REMOVE も送る)。 */
  private[ui] def freeOwned(head: Int): Unit =
    var n = head
    while n >= 0 do
      val nx = ownN(n)
      detach(n)
      n = nx
    n = head
    while n >= 0 do
      val nx = ownN(n)
      release(n)
      n = nx

  private def release(n: Int): Unit =
    // 子は別のスコープに属して残っていることがある。親なしにしておく
    var c = firstC(n)
    while c >= 0 do
      val x = nextS(c)
      parent(c) = -1
      nextS(c) = -1
      prevS(c) = -1
      c = x
    var e = props(n)
    while e >= 0 do
      val x = eNext(e)
      eNode(e) = -1
      textDead += eRoom(e)
      eRoom(e) = 0
      if !eDirty(e) then
        eNext(e) = freeE
        freeE = e
      e = x
    var h = hands(n)
    while h >= 0 do
      val x = hNext(h)
      hFn(h) = Handler.Nothing
      hNext(h) = freeH
      freeH = h
      h = x
    kind(n) = KindFree
    if slotGen(n) < 0xffff then
      ownN(n) = freeN
      freeN = n
    // 世代を使い切った番号は二度と使わない (古い Id と区別できなくなるため)

  // ---- 構造 ----
  /** parent の子の並びで before の直前 (-1 なら末尾) に n をつなぐ。 */
  def insert(p: Int, n: Int, before: Int): Unit =
    if parent(n) >= 0 then throw new IllegalStateException("同じ要素を 2 か所に置こうとしました")
    if kind(p) != NodeKind.Box.code then throw new IllegalStateException("子を持てるのは Box だけです")
    link(p, n, before)
    if live(p) then
      val at = if emitting then indexOf(n) else 0
      attach(n, at)

  private def link(p: Int, n: Int, before: Int): Unit =
    parent(n) = p
    val pv = if before >= 0 then prevS(before) else lastC(p)
    nextS(n) = before
    prevS(n) = pv
    if pv >= 0 then nextS(pv) = n else firstC(p) = n
    if before >= 0 then prevS(before) = n else lastC(p) = n

  private def unlink(n: Int): Unit =
    val p = parent(n)
    if p >= 0 then
      val pv = prevS(n)
      val nx = nextS(n)
      if pv >= 0 then nextS(pv) = nx else firstC(p) = nx
      if nx >= 0 then prevS(nx) = pv else lastC(p) = pv
      parent(n) = -1
      prevS(n) = -1
      nextS(n) = -1

  /** host から見た兄弟の中の位置 (アンカーは数えない)。 */
  def indexOf(n: Int): Int =
    var c = prevS(n)
    var k = 0
    while c >= 0 do
      if kind(c) > 0 then k += 1
      c = prevS(c)
    k

  /** つながった部分木を親から順に ADD し、値をすべて送信待ちにする。 */
  private def attach(n: Int, at: Int): Unit =
    live(n) = true
    if kind(n) > 0 then
      nLive += 1
      if emitting then
        open()
        Port.emitPatch(Abi.Op.Add, idOf(n), idOf(parent(n)), (at.toLong << 8) | kind(n))
      var e = props(n)
      while e >= 0 do
        touch(e)
        e = eNext(e)
      var c = firstC(n)
      var k = 0
      while c >= 0 do
        attach(c, k)
        if kind(c) > 0 then k += 1
        c = nextS(c)

  /** 切り離す。つながっていれば REMOVE を送る (子孫ごと消える)。 */
  def detach(n: Int): Unit =
    if live(n) then
      if kind(n) > 0 && emitting then
        open()
        Port.emitPatch(Abi.Op.Remove, idOf(n), 0L, 0L)
      darken(n)
    unlink(n)

  private def darken(n: Int): Unit =
    live(n) = false
    if kind(n) > 0 then nLive -= 1
    var c = firstC(n)
    while c >= 0 do
      darken(c)
      c = nextS(c)

  /** 同じ親の中で before の直前 (-1 なら末尾) へ動かす。 */
  def moveBefore(n: Int, before: Int): Unit =
    if nextS(n) != before && n != before then
      val p = parent(n)
      unlink(n)
      link(p, n, before)
      if live(n) && kind(n) > 0 && emitting then
        open()
        Port.emitPatch(Abi.Op.Move, idOf(n), idOf(p), indexOf(n).toLong)

  // ---- 値 ----
  private def newEntry(n: Int, key: Int): Int =
    val e =
      if freeE >= 0 then
        val x = freeE
        freeE = eNext(x)
        x
      else
        if topE == eCap then
          val old = eCap
          eCap *= 2
          eKey = grown(eKey, eCap, 0)
          eNode = grown(eNode, eCap, -1)
          eNext = grown(eNext, eCap, -1)
          eVal = java.util.Arrays.copyOf(eVal, eCap)
          val d = new Array[Boolean](eCap)
          System.arraycopy(eDirty, 0, d, 0, old)
          eDirty = d
          eAt = grown(eAt, eCap, 0)
          eRoom = grown(eRoom, eCap, 0)
        topE += 1
        topE - 1
    eKey(e) = key
    eNode(e) = n
    eVal(e) = 0L
    eNext(e) = props(n)
    props(n) = e
    e

  /** (n, key) のエントリ。なければ作る。束縛は番号を覚えて使い回す。 */
  private def entry(n: Int, key: Int): Int =
    var e = props(n)
    while e >= 0 && eKey(e) != key do e = eNext(e)
    if e >= 0 then e else newEntry(n, key)

  def propEntry(n: Int, propId: Int, state: Int): Int =
    if n < Layer.Count then throw new IllegalStateException("レイヤールートにプロパティは付けられません")
    entry(n, (state << 16) | propId)

  private def touch(e: Int): Unit =
    if !eDirty(e) then
      eDirty(e) = true
      if nDirty == dirty.length then dirty = java.util.Arrays.copyOf(dirty, nDirty * 2)
      dirty(nDirty) = e
      nDirty += 1

  /** 作った直後のエントリに最初の値を入れる。 */
  def initValue(e: Int, v: Long): Unit =
    eVal(e) = v
    val bad = PropTable.check(eKey(e) & 0xffff, v)
    if bad != PatchError.Ok then
      eVal(e) = PropTable.default(eKey(e) & 0xffff)
      invalid(e, bad)
    if live(eNode(e)) then touch(e)

  /** 値を更新する。変わらなければ何もしない。型や範囲に合わない値は前の値を保って報告する (host に送ると UI ごと拒否されるため)。 */
  def setValue(e: Int, v: Long): Unit =
    if eVal(e) != v then
      val bad = PropTable.check(eKey(e) & 0xffff, v)
      if bad == PatchError.Ok then
        eVal(e) = v
        if live(eNode(e)) then touch(e)
      else invalid(e, bad)

  private def invalid(e: Int, code: Int): Unit =
    UiErrors.report(UiErrorSite.Effect, eNode(e),
      new IllegalArgumentException(s"${PropTable.nameOf(eKey(e) & 0xffff)} の値が不正です (${PatchError.describe(code)})"))

  def valueOf(e: Int): Long = eVal(e)

  /** 組み立て済みの `TextBuf` の内容を文字列エントリに入れる。同じ内容なら送らない。 */
  def setText(e: Int): Unit =
    val n = TextBuf.length
    val words = (n + 7) >> 3
    val src = TextBuf.words
    var same = eVal(e) == n.toLong
    if same then
      val t = texts
      val at = eAt(e)
      var i = 0
      while i < words && t(at + i) == src(i) do i += 1
      same = i == words
    if !same then
      if eRoom(e) < words then reserve(e, words)
      System.arraycopy(src, 0, texts, eAt(e), words)
      eVal(e) = n.toLong
      if live(eNode(e)) then touch(e)

  /** 変わらない文字列を入れる。 */
  def initText(n: Int, propId: Int, s: String): Unit =
    TextBuf.begin()
    TextBuf.str(s)
    TextBuf.end(n)
    setText(propEntry(n, propId, 0))

  /** 文字列の置き場所を取り直す。桁が増えるたびに移らなくて済むよう少し余裕を持たせる。 */
  private def reserve(e: Int, words: Int): Unit =
    textDead += eRoom(e)
    eRoom(e) = 0
    val want = words + 1 + (words >> 2)
    if textTop + want > texts.length then repack(want)
    eAt(e) = textTop
    eRoom(e) = want
    textTop += want

  /** 使われている文字列だけを新しい配列に詰め直す。 */
  private def repack(want: Int): Unit =
    val next = new Array[Long](math.max(1024, (textTop - textDead + want) * 2))
    var at = 0
    var e = 0
    while e < topE do
      val room = eRoom(e)
      if room > 0 then
        System.arraycopy(texts, eAt(e), next, at, room)
        eAt(e) = at
        at += room
      e += 1
    texts = next
    textTop = at
    textDead = 0

  /** host 側の transition を指定する。 */
  def setTransition(n: Int, propId: Int, packed: Long): Unit =
    val e = entry(n, KeyTransition | propId)
    eVal(e) = packed
    if live(n) then touch(e)

  def subscribeLayout(n: Int): Unit =
    val e = entry(n, KeySubscribe)
    eVal(e) = 1L
    if live(n) then touch(e)

  // ---- ハンドラ ----
  /** ハンドラを足し、host に知らせる購読マスクを更新する。登録した順に呼ばれる。 */
  def addHandler(n: Int, inputKind: Int, phase: Int, f: Handler): Unit =
    val h =
      if freeH >= 0 then
        val x = freeH
        freeH = hNext(x)
        x
      else
        if topH == hKind.length then
          val old = hKind.length
          hKind = grown(hKind, old * 2, 0)
          hNext = grown(hNext, old * 2, -1)
          val fs: Array[Handler] = Array.fill(old * 2)(Handler.Nothing)
          System.arraycopy(hFn, 0, fs, 0, old)
          hFn = fs
        topH += 1
        topH - 1
    hKind(h) = (phase << 8) | inputKind
    hFn(h) = f
    hNext(h) = -1
    if hands(n) < 0 then hands(n) = h
    else
      var t = hands(n)
      while hNext(t) >= 0 do t = hNext(t)
      hNext(t) = h
    val m = propEntry(n, Props.EventMask.id, 0)
    setValue(m, eVal(m) | (1L << inputKind))

  // ---- 要求 ----
  def request(op: Int, n: Int, gen: Int, a: Long, b: Long): Unit =
    if nReqs + 5 > reqs.length then reqs = java.util.Arrays.copyOf(reqs, reqs.length * 2)
    reqs(nReqs) = op.toLong
    reqs(nReqs + 1) = n.toLong
    reqs(nReqs + 2) = gen.toLong
    reqs(nReqs + 3) = a
    reqs(nReqs + 4) = b
    nReqs += 5

  // ---- フレーム ----
  /** snapshot なら増分は送らず、最後に全量を送る。 */
  def beginFrame(snapshot: Boolean): Unit =
    frame += 1
    emitting = !snapshot
    opened = false

  private def open(): Unit =
    if !opened then
      opened = true
      Port.emitPatch(Abi.Op.DeltaBegin, 0L, frame, 0L)

  /** フレームの終わり。溜まった値と要求を送る。 */
  def endFrame(): Unit =
    if emitting then
      var i = 0
      while i < nDirty do
        val e = dirty(i)
        eDirty(e) = false
        val n = eNode(e)
        if n < 0 then
          eNext(e) = freeE
          freeE = e
        else if live(n) then
          open()
          send(e, n)
        i += 1
      nDirty = 0
    else
      settleDirty()
      snapshot()
    sendRequests()
    emitting = false

  private def settleDirty(): Unit =
    var i = 0
    while i < nDirty do
      val e = dirty(i)
      eDirty(e) = false
      if eNode(e) < 0 then
        eNext(e) = freeE
        freeE = e
      i += 1
    nDirty = 0

  private def send(e: Int, n: Int): Unit =
    val key = eKey(e)
    val p = key & 0xffff
    val id = idOf(n)
    if (key & KeyTransition) != 0 then Port.emitPatch(Abi.Op.SetTransition, id, p.toLong, eVal(e))
    else if (key & KeySubscribe) != 0 then Port.emitPatch(Abi.Op.SubscribeLayout, id, eVal(e), 0L)
    else if PropTable.typeOf(p) == PropTable.TStr then
      val len = eVal(e).toInt
      Port.emitPatch(Abi.Op.StrBegin, id, p.toLong, len.toLong)
      val w = texts
      var i = eAt(e)
      var left = len
      while left > 0 do
        val b = if left > 8 then w(i + 1) else 0L
        val c = if left > 16 then w(i + 2) else 0L
        Port.emitPatch(Abi.Op.StrChunk, w(i), b, c)
        i += 3
        left -= Abi.Op.ChunkBytes
    else Port.emitPatch(Abi.Op.SetPropBase | key, id, eVal(e), 0L)

  private def snapshot(): Unit =
    Port.emitPatch(Abi.Op.SnapshotBegin, 0L, frame, nLive.toLong)
    var l = 0
    while l < Layer.Count do
      snapNodes(l)
      l += 1
    l = 0
    while l < Layer.Count do
      snapValues(l)
      l += 1
    Port.emitPatch(Abi.Op.SnapshotEnd, 0L, frame, 0L)

  private def snapNodes(p: Int): Unit =
    var c = firstC(p)
    var k = 0
    while c >= 0 do
      if kind(c) > 0 then
        Port.emitPatch(Abi.Op.Add, idOf(c), idOf(p), (k.toLong << 8) | kind(c))
        k += 1
        snapNodes(c)
      c = nextS(c)

  private def snapValues(p: Int): Unit =
    var c = firstC(p)
    while c >= 0 do
      var e = props(c)
      while e >= 0 do
        send(e, c)
        e = eNext(e)
      snapValues(c)
      c = nextS(c)

  private def sendRequests(): Unit =
    var i = 0
    while i < nReqs do
      val op = reqs(i).toInt
      val n = reqs(i + 1).toInt
      if n < 0 then
        open1()
        Port.emitPatch(op, 0L, reqs(i + 3), reqs(i + 4))
      else if slotGen(n) == reqs(i + 2).toInt && live(n) then
        open1()
        Port.emitPatch(op, idOf(n), reqs(i + 3), reqs(i + 4))
      i += 5
    nReqs = 0
  /** snapshot のフレームでは SNAPSHOT_END の後ろに要求が続く (DELTA_BEGIN は要らない)。 */
  private def open1(): Unit = if emitting then open()
