package solfege.ui

import solfege.ir.UiErrorSite

/** グラフのノードの 1 ステップ。true を返すと下流へ伝える。self はノード番号。
  *
  * クロージャが持ってよい参照は「上流の値の入れ物」と「自分の値の入れ物」だけ。
  * 上流が下流のオブジェクトを参照することはない (辺は番号の表) ので、参照の循環はできない (SPEC §15.3 A16)。
  */
trait Step:
  def apply(self: Int): Boolean

object Step:
  /** 計算を持たないノード (Var など)。 */
  object Nothing extends Step:
    def apply(self: Int): Boolean = false

/** リアクティブコアの本体: 依存グラフ・所有スコープ・更新キューを数値の表で持つ (SPEC §16)。
  *
  *  - '''グリッチなし''': ノードは rank (最長経路の深さ) の昇順に、1 回の更新で高々 1 度だけ計算する
  *  - '''更新の順''': シグナル → 構造エフェクト (外側のスコープから) → 末端エフェクト (束縛・購読)
  *  - '''寿命''': ノードは作られた時点の所有スコープに属し、スコープの破棄でまとめて消える (Q5)
  *  - '''例外''': 計算が投げたら前の値を保ち、報告して残りの更新を続ける (F9)
  *
  * wasm モジュールに UI は 1 つなので object で持つ (配列への到達を速くするため)。公開 API ではない。
  */
object Rx:
  // ---- ノードの種別と状態 (flags) ----
  private inline val Used   = 1
  private inline val Queued = 2
  private inline val Dead   = 4
  private inline val PhaseMask = 0x30
  inline val PhaseSignal = 0x00
  inline val PhaseStruct = 0x10
  inline val PhaseLeaf   = 0x20
  /** EventStream。値の変化ではなく発火を伝える。 */
  inline val PhaseStream = 0x30

  /** 1 回の flush で処理してよいステップ数。超えたら打ち切って報告する。 */
  inline val MaxSteps = 200_000

  private var cap = 0
  /** 数値ノードの値 (`Bits` の表現)。 */
  var num: Array[Long]           = new Array[Long](0)
  private var fn: Array[Step]    = new Array[Step](0)
  private var flags: Array[Int]  = new Array[Int](0)
  private var rank: Array[Int]   = new Array[Int](0)
  private var gens: Array[Int]   = new Array[Int](0)
  private var outHead: Array[Int] = new Array[Int](0)
  private var outTail: Array[Int] = new Array[Int](0)
  private var inHead: Array[Int]  = new Array[Int](0)
  private var ownNext: Array[Int] = new Array[Int](0) // 同じスコープのノードの連結 (空きノードでは空きリスト)
  private var qNext: Array[Int]   = new Array[Int](0)
  private var freeNode = -1
  private var topNode  = 0
  private var liveNodes = 0

  // ---- 辺 ----
  private var eCap = 0
  private var eSrc: Array[Int]  = new Array[Int](0)
  private var eDst: Array[Int]  = new Array[Int](0)
  private var eOutN: Array[Int] = new Array[Int](0)
  private var eOutP: Array[Int] = new Array[Int](0)
  private var eInN: Array[Int]  = new Array[Int](0)
  private var freeEdge = -1
  private var topEdge  = 0
  private var liveEdges = 0

  // ---- 所有スコープ ----
  private var oCap = 0
  private var oParent: Array[Int] = new Array[Int](0)
  private var oChild: Array[Int]  = new Array[Int](0)
  private var oNext: Array[Int]   = new Array[Int](0)
  private var oPrev: Array[Int]   = new Array[Int](0)
  private var oNode: Array[Int]   = new Array[Int](0)
  private var oDepth: Array[Int]  = new Array[Int](0)
  private var oElem: Array[Int]   = new Array[Int](0) // このスコープで作った UI ノード (`Tree` 側の連結リスト)
  private var oClean: Array[List[() => Unit]] = Array.empty
  private var freeOwner = -1
  private var topOwner  = 0
  private var liveOwners = 0
  /** いま要素を組み立てているスコープ。-1 = なし。 */
  private var current = -1

  // ---- キュー ----
  private var bucket: Array[Int]  = new Array[Int](0) // rank → 先頭のノード
  private var minRank  = 0
  private var nSignals = 0
  private var structBucket: Array[Int] = new Array[Int](0) // スコープの深さ → 先頭
  private var minDepth = 0
  private var nStructs = 0
  private var leaf: Array[Int] = new Array[Int](0)
  private var leafHead = 0
  private var leafTail = 0
  private var flushing = false
  private var inSignals = false
  private var running = -1
  private var steps = 0

  reset()

  /** すべてを捨てて作り直す (init とテスト用)。 */
  def reset(): Unit =
    cap = 256
    num = new Array[Long](cap)
    fn = Array.fill(cap)(Step.Nothing)
    flags = new Array[Int](cap)
    rank = new Array[Int](cap)
    gens = new Array[Int](cap)
    outHead = filled(cap)
    outTail = filled(cap)
    inHead = filled(cap)
    ownNext = filled(cap)
    qNext = filled(cap)
    freeNode = -1
    topNode = 0
    liveNodes = 0
    eCap = 512
    eSrc = new Array[Int](eCap)
    eDst = new Array[Int](eCap)
    eOutN = new Array[Int](eCap)
    eOutP = new Array[Int](eCap)
    eInN = new Array[Int](eCap)
    freeEdge = -1
    topEdge = 0
    liveEdges = 0
    oCap = 64
    oParent = filled(oCap)
    oChild = filled(oCap)
    oNext = filled(oCap)
    oPrev = filled(oCap)
    oNode = filled(oCap)
    oDepth = new Array[Int](oCap)
    oElem = filled(oCap)
    oClean = Array.fill(oCap)(Nil)
    freeOwner = -1
    topOwner = 0
    liveOwners = 0
    current = -1
    bucket = filled(16)
    minRank = 0
    nSignals = 0
    structBucket = filled(16)
    minDepth = 0
    nStructs = 0
    leaf = new Array[Int](256)
    leafHead = 0
    leafTail = 0
    flushing = false
    inSignals = false
    running = -1

  private def filled(n: Int): Array[Int] = Array.fill(n)(-1)
  private def grown(a: Array[Int], n: Int, fill: Int): Array[Int] =
    val b = java.util.Arrays.copyOf(a, n)
    if fill != 0 then java.util.Arrays.fill(b, a.length, n, fill)
    b

  // ---- 計測・テスト用 ----
  def nodeCount: Int  = liveNodes
  def edgeCount: Int  = liveEdges
  def ownerCount: Int = liveOwners

  // ---- 所有スコープ ----
  def currentOwner: Int = current

  def newOwner(parent: Int): Int =
    val o =
      if freeOwner >= 0 then
        val x = freeOwner
        freeOwner = oNext(x)
        x
      else
        if topOwner == oCap then
          oCap *= 2
          oParent = grown(oParent, oCap, -1)
          oChild = grown(oChild, oCap, -1)
          oNext = grown(oNext, oCap, -1)
          oPrev = grown(oPrev, oCap, -1)
          oNode = grown(oNode, oCap, -1)
          oDepth = grown(oDepth, oCap, 0)
          oElem = grown(oElem, oCap, -1)
          val c: Array[List[() => Unit]] = Array.fill(oCap)(Nil)
          System.arraycopy(oClean, 0, c, 0, oClean.length)
          oClean = c
        topOwner += 1
        topOwner - 1
    liveOwners += 1
    oParent(o) = parent
    oChild(o) = -1
    oNode(o) = -1
    oElem(o) = -1
    oPrev(o) = -1
    oNext(o) = -1
    if parent >= 0 then
      oDepth(o) = oDepth(parent) + 1
      val h = oChild(parent)
      oNext(o) = h
      if h >= 0 then oPrev(h) = o
      oChild(parent) = o
    else oDepth(o) = 0
    o

  /** owner の中で body を実行する。中で作ったシグナル・束縛は owner に属する。 */
  inline def within[A](owner: Int)(inline body: A): A =
    val prev = enter(owner)
    try body
    finally leave(prev)

  def enter(owner: Int): Int =
    val prev = current
    current = owner
    prev
  def leave(prev: Int): Unit = current = prev

  /** 現在のスコープの破棄時に 1 度だけ呼ぶ処理を登録する。 */
  def onCleanup(f: () => Unit): Unit =
    requireOwner()
    oClean(current) = f :: oClean(current)

  /** 現在のスコープに UI ノードを登録し、これまでの先頭を返す (`Tree` が連結に使う)。 */
  def ownElement(node: Int): Int =
    requireOwner()
    val h = oElem(current)
    oElem(current) = node
    h

  private def requireOwner(): Unit =
    if current < 0 then
      throw new IllegalStateException("所有スコープの外では Signal や束縛を作れません (view か split / when / switch の中で作ってください)")

  /** スコープと子孫を破棄する。属するノードは止まり、後片付けが (内側から) 走る。 */
  def dispose(owner: Int): Unit =
    var c = oChild(owner)
    while c >= 0 do
      val n = oNext(c)
      disposeTree(c)
      c = n
    oChild(owner) = -1
    disposeOne(owner)
    // 親の子リストから外す
    val p = oParent(owner)
    val nx = oNext(owner)
    val pv = oPrev(owner)
    if pv >= 0 then oNext(pv) = nx else if p >= 0 then oChild(p) = nx
    if nx >= 0 then oPrev(nx) = pv
    freeOwnerSlot(owner)

  private def disposeTree(owner: Int): Unit =
    var c = oChild(owner)
    while c >= 0 do
      val n = oNext(c)
      disposeTree(c)
      c = n
    disposeOne(owner)
    freeOwnerSlot(owner)

  private def freeOwnerSlot(o: Int): Unit =
    oParent(o) = -1
    oChild(o) = -1
    oPrev(o) = -1
    oNext(o) = freeOwner
    freeOwner = o
    liveOwners -= 1

  private def disposeOne(owner: Int): Unit =
    var cs = oClean(owner)
    oClean(owner) = Nil
    while cs.nonEmpty do
      val f = cs.head
      cs = cs.tail
      try f()
      catch case e: Throwable => UiErrors.report(UiErrorSite.Effect, -1, e)
    var i = oNode(owner)
    oNode(owner) = -1
    while i >= 0 do
      val n = ownNext(i)
      kill(i)
      i = n
    val el = oElem(owner)
    oElem(owner) = -1
    if el >= 0 then Tree.freeOwned(el)

  // ---- ノード ----
  /** ノードを 1 つ作る。上流は `link` でつなぐ。 */
  def alloc(phase: Int, step: Step): Int =
    requireOwner()
    val i =
      if freeNode >= 0 then
        val x = freeNode
        freeNode = ownNext(x)
        x
      else
        if topNode == cap then growNodes()
        topNode += 1
        topNode - 1
    liveNodes += 1
    flags(i) = Used | phase
    fn(i) = step
    num(i) = 0L
    rank(i) = if phase == PhaseStruct then oDepth(current) else 0
    outHead(i) = -1
    outTail(i) = -1
    inHead(i) = -1
    ownNext(i) = oNode(current)
    oNode(current) = i
    i

  private def growNodes(): Unit =
    cap *= 2
    num = java.util.Arrays.copyOf(num, cap)
    val f: Array[Step] = Array.fill(cap)(Step.Nothing)
    System.arraycopy(fn, 0, f, 0, fn.length)
    fn = f
    flags = grown(flags, cap, 0)
    rank = grown(rank, cap, 0)
    gens = grown(gens, cap, 0)
    outHead = grown(outHead, cap, -1)
    outTail = grown(outTail, cap, -1)
    inHead = grown(inHead, cap, -1)
    ownNext = grown(ownNext, cap, -1)
    qNext = grown(qNext, cap, -1)

  def genOf(i: Int): Int = gens(i)
  /** (番号, 世代) がまだ生きているか。 */
  def alive(i: Int, gen: Int): Boolean =
    i >= 0 && i < topNode && gens(i) == gen && (flags(i) & (Used | Dead)) == Used

  /** 上流 src → 下流 dst の辺を張る。 */
  def link(src: Int, srcGen: Int, dst: Int): Unit =
    if !alive(src, srcGen) then
      throw new IllegalStateException("破棄済みの Signal / EventStream につなごうとしました")
    val e =
      if freeEdge >= 0 then
        val x = freeEdge
        freeEdge = eOutN(x)
        x
      else
        if topEdge == eCap then
          eCap *= 2
          eSrc = grown(eSrc, eCap, 0)
          eDst = grown(eDst, eCap, 0)
          eOutN = grown(eOutN, eCap, 0)
          eOutP = grown(eOutP, eCap, 0)
          eInN = grown(eInN, eCap, 0)
        topEdge += 1
        topEdge - 1
    liveEdges += 1
    eSrc(e) = src
    eDst(e) = dst
    eInN(e) = inHead(dst)
    inHead(dst) = e
    // 下流リストの末尾に足す (購読した順に通知するため)
    val t = outTail(src)
    eOutN(e) = -1
    eOutP(e) = t
    if t >= 0 then eOutN(t) = e else outHead(src) = e
    outTail(src) = e
    if (flags(dst) & PhaseMask) == PhaseSignal && (flags(src) & PhaseMask) == PhaseSignal && rank(dst) <= rank(src) then
      // 依存は作成時に固定なので、下流がまだいない dst の rank を決めれば足りる
      rank(dst) = rank(src) + 1

  /** 直前に `fold` で作ったノードの世代。 */
  var lastGen = 0

  /** 末端エフェクト。 */
  def effect(up: Source[?], step: Step, runNow: Boolean): Unit =
    val i = alloc(PhaseLeaf, step)
    link(up.id, up.gen, i)
    if runNow then step(i): Unit
  /** 構造エフェクト (when / split など)。作った時点で 1 回動かす。 */
  def struct(up: Source[?], step: Step): Unit =
    val i = alloc(PhaseStruct, step)
    link(up.id, up.gen, i)
    step(i): Unit
  /** ストリームの購読。 */
  def subscribe(up: Source[?], step: Step): Unit =
    link(up.id, up.gen, alloc(PhaseStream, step))
  /** ストリームを畳み込むシグナルノード。 */
  def fold(up: Source[?], step: Step, init: Long): Int =
    val i = alloc(PhaseSignal, step)
    num(i) = init
    link(up.id, up.gen, i)
    lastGen = gens(i)
    i

  def checkAlive(s: Source[?]): Unit =
    if gens(s.id) != s.gen then throw new IllegalStateException("破棄済みの Signal / Var を使おうとしました")
  /** 現在値を読む前の確認。待ちがあればシグナルを確定させる。 */
  def checkRead(s: Source[?]): Unit =
    checkAlive(s)
    if nSignals > 0 then settle()

  /** dst の最初の上流 (束縛のステップが値を読むのに使う)。 */
  def firstSource(dst: Int): Int = eSrc(inHead(dst))
  def hasDownstream(i: Int): Boolean = outHead(i) >= 0

  private def kill(i: Int): Unit =
    fn(i) = Step.Nothing
    flags(i) |= Dead
    var e = inHead(i)
    inHead(i) = -1
    while e >= 0 do
      val nx = eInN(e)
      val s = eSrc(e)
      val on = eOutN(e)
      val op = eOutP(e)
      if op >= 0 then eOutN(op) = on else outHead(s) = on
      if on >= 0 then eOutP(on) = op else outTail(s) = op
      eOutN(e) = freeEdge
      freeEdge = e
      liveEdges -= 1
      if outHead(s) < 0 then releaseIfDead(s)
      e = nx
    releaseIfDead(i)

  /** 番号を空きに戻す。キューに残っているか、下流がまだ値を読むなら待つ。 */
  private def releaseIfDead(i: Int): Unit =
    if (flags(i) & (Dead | Queued)) == Dead && outHead(i) < 0 then
      flags(i) = 0
      gens(i) += 1
      num(i) = 0L
      ownNext(i) = freeNode
      freeNode = i
      liveNodes -= 1

  // ---- 値の更新 ----
  /** 数値ノードの値を入れる。変わったら true。 */
  def store(i: Int, v: Long): Boolean =
    val a = num
    if a(i) == v then false
    else
      a(i) = v
      true

  /** Var など、外から値を入れるとき。変わったら下流を更新待ちにする。 */
  def setNum(i: Int, v: Long): Unit =
    val a = num
    if a(i) != v then
      a(i) = v
      propagate(i)

  /** i の下流を更新待ちにする。 */
  def propagate(i: Int): Unit =
    var e = outHead(i)
    while e >= 0 do
      enqueue(eDst(e))
      e = eOutN(e)

  def enqueue(i: Int): Unit =
    val f = flags(i)
    if (f & Queued) == 0 then
      flags(i) = f | Queued
      f & PhaseMask match
        case PhaseSignal =>
          val r = rank(i)
          if r >= bucket.length then bucket = grown(bucket, math.max(r + 1, bucket.length * 2), -1)
          qNext(i) = bucket(r)
          bucket(r) = i
          if r < minRank || nSignals == 0 then minRank = r
          nSignals += 1
        case PhaseStruct =>
          val d = rank(i)
          if d >= structBucket.length then structBucket = grown(structBucket, math.max(d + 1, structBucket.length * 2), -1)
          qNext(i) = structBucket(d)
          structBucket(d) = i
          if d < minDepth || nStructs == 0 then minDepth = d
          nStructs += 1
        case PhaseLeaf =>
          if leafTail == leaf.length then
            if leafHead > leaf.length / 2 then
              System.arraycopy(leaf, leafHead, leaf, 0, leafTail - leafHead)
              leafTail -= leafHead
              leafHead = 0
            else leaf = java.util.Arrays.copyOf(leaf, leaf.length * 2)
          leaf(leafTail) = i
          leafTail += 1
        case _ => flags(i) = f // ストリームはキューに積まない (その場で発火する)

  def hasPending: Boolean = nSignals > 0 || nStructs > 0 || leafHead < leafTail

  /** 溜まった更新をすべて流す。 */
  def flush(): Unit =
    if !flushing then
      flushing = true
      steps = 0
      while hasPending do
        try drain()
        catch
          case e: Throwable =>
            inSignals = false
            val site = if running >= 0 && (flags(running) & PhaseMask) == PhaseSignal then UiErrorSite.Signal else UiErrorSite.Effect
            UiErrors.report(site, -1, e)
        if steps > MaxSteps then abandon()
      running = -1
      flushing = false

  /** シグナルだけを確定させる (ハンドラやエフェクトの中の `now()` が最新値を返すため)。 */
  def settle(): Unit =
    if nSignals > 0 && !inSignals then
      val was = running
      while nSignals > 0 do
        try drainSignals()
        catch
          case e: Throwable =>
            inSignals = false
            UiErrors.report(UiErrorSite.Signal, -1, e)
        if steps > MaxSteps then abandon()
      running = was
      if !flushing then steps = 0

  private def drain(): Unit =
    while hasPending && steps <= MaxSteps do
      if nSignals > 0 then drainSignals()
      else if nStructs > 0 then
        while structBucket(minDepth) < 0 do minDepth += 1
        val i = structBucket(minDepth)
        structBucket(minDepth) = qNext(i)
        nStructs -= 1
        step(i): Unit
      else
        // いま待っている分をひとまとめに動かす。途中で Var が書かれても、伝播は全部が済んでから 1 回で足りる
        // (1 件ごとに伝播へ戻ると、同じ Var へ書くエフェクトが n 個あるとき下流が n 回計算される)
        var k = leafTail - leafHead
        while k > 0 do
          val i = leaf(leafHead)
          leafHead += 1
          if leafHead == leafTail then
            leafHead = 0
            leafTail = 0
          k -= 1
          step(i): Unit

  private def drainSignals(): Unit =
    inSignals = true
    while nSignals > 0 && steps <= MaxSteps do
      while bucket(minRank) < 0 do minRank += 1
      val i = bucket(minRank)
      bucket(minRank) = qNext(i)
      nSignals -= 1
      if step(i) then propagate(i)
    inSignals = false

  private def step(i: Int): Boolean =
    steps += 1
    val f = flags(i) & ~Queued
    flags(i) = f
    if (f & Dead) != 0 then
      releaseIfDead(i)
      false
    else
      running = i
      fn(i)(i)

  /** 更新が収束しない。待ちをすべて捨てて報告する。 */
  private def abandon(): Unit =
    while nSignals > 0 do
      while bucket(minRank) < 0 do minRank += 1
      val i = bucket(minRank)
      bucket(minRank) = qNext(i)
      nSignals -= 1
      drop(i)
    while nStructs > 0 do
      while structBucket(minDepth) < 0 do minDepth += 1
      val i = structBucket(minDepth)
      structBucket(minDepth) = qNext(i)
      nStructs -= 1
      drop(i)
    while leafHead < leafTail do
      drop(leaf(leafHead))
      leafHead += 1
    leafHead = 0
    leafTail = 0
    steps = 0
    UiErrors.report(UiErrorSite.Runaway, -1, new IllegalStateException("1 フレームの更新が収束しません (エフェクトの中で Var を更新し続けていないか確認してください)"))

  private def drop(i: Int): Unit =
    flags(i) &= ~Queued
    releaseIfDead(i)

  // ---- ストリーム ----
  // 発火の途中で購読者が増減しても壊れないよう、相手を先に積んでから順に呼ぶ
  private var fireStack = new Array[Int](64)
  private var fireTop = 0

  /** ストリームノード i を発火する。値は呼び出し側が入れ物に置いてある。購読した順に届く。 */
  def fire(i: Int): Unit =
    val base = fireTop
    var e = outHead(i)
    while e >= 0 do
      if fireTop + 2 > fireStack.length then fireStack = java.util.Arrays.copyOf(fireStack, fireStack.length * 2)
      val d = eDst(e)
      fireStack(fireTop) = d
      fireStack(fireTop + 1) = gens(d)
      fireTop += 2
      e = eOutN(e)
    val end = fireTop
    var k = base
    while k < end do
      val d = fireStack(k)
      if alive(d, fireStack(k + 1)) then
        val changed =
          try fn(d)(d)
          catch
            case ex: Throwable =>
              UiErrors.report(UiErrorSite.Handler, -1, ex)
              false
        if changed then
          if (flags(d) & PhaseMask) == PhaseStream then fire(d) else propagate(d)
      k += 2
    fireTop = base
