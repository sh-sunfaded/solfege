package solfege.ir

/** host 側の保持型ツリーの 1 ノード。値は必ず検証済み (SPEC §9 A10)。
  *
  * 親がいないノード (レイヤーのルート) は `parent eq this`。null は使わない。
  */
final class TreeNode private[ir] (val id: Id, val kind: Int):
  private[ir] var parentRef: TreeNode = this
  private[ir] var depthOf: Int = 0
  private[ir] var kids: Array[TreeNode] = TreeNode.noKids
  private[ir] var nKids: Int = 0
  private[ir] val values: Array[Long] = new Array[Long](PropTable.slotCount)
  private[ir] var explicitMask: Long = 0L
  private[ir] var over: Array[Long] = TreeNode.noLongs
  private[ir] var overMask: Int = 0
  private[ir] var trans: Array[Int] = TreeNode.noInts
  private[ir] var textOf: Utf8Text = Utf8Text.empty
  private[ir] var labelOf: Utf8Text = Utf8Text.empty
  private[ir] var layoutSub: Boolean = false
  private[ir] var dirtyBits: Int = 0
  PropTable.copyDefaults(values)

  /** スクロール位置 (host 所有、SPEC §16 F3)。 */
  var scrollX: Float = 0f
  var scrollY: Float = 0f

  def index: Int          = id.index
  def isLayerRoot: Boolean = parentRef eq this
  def parent: TreeNode    = parentRef
  def depth: Int          = depthOf
  def childCount: Int     = nKids
  def child(i: Int): TreeNode = kids(i)
  def text: Utf8Text      = textOf
  def label: Utf8Text     = labelOf
  def wantsLayout: Boolean = layoutSub

  /** 通常状態の値 (未設定なら既定値)。 */
  def raw(prop: Prop[?, ?]): Long = valueOf(prop.id)
  /** 番号で引く。文字列のプロパティには使えない。 */
  def valueOf(propId: Int): Long = values(PropTable.slotOf(propId))
  def get[V](prop: Prop[?, V])(using bits: Bits[V]): V = bits.from(raw(prop))
  def f32(prop: Prop[?, Float]): Float = F32.unpack(raw(prop))
  def isSet(prop: Prop[?, ?]): Boolean = (explicitMask & (1L << PropTable.slotOf(prop.id))) != 0L

  /** state (column) の上書きがあるか。 */
  def hasOverride(column: Int, paintIndex: Int): Boolean =
    (overMask & (1 << (column * PropTable.paintCount + paintIndex))) != 0
  /** state (column) の上書きが 1 つでもあるか。 */
  def hasOverridesIn(column: Int): Boolean =
    ((overMask >>> (column * PropTable.paintCount)) & ((1 << PropTable.paintCount) - 1)) != 0
  /** state を重ねた後の見た目の値 (優先順 normal < focus < hover < active < disabled)。 */
  def resolved(prop: PaintProp[?, ?], stateBits: Int): Long =
    var v = raw(prop)
    if overMask != 0 && stateBits != 0 then
      val p = PropTable.paintIndex(prop.id)
      var k = 0
      while k < 4 do
        val col = StyleState.byPriority(k)
        if (stateBits & (1 << col)) != 0 && hasOverride(col, p) then v = over(col * PropTable.paintCount + p)
        k += 1
    v
  /** `duration_ms<<8 | easing`。0 = transition なし。 */
  def transitionOf(prop: PaintProp[?, ?]): Int =
    if trans.length == 0 then 0 else trans(PropTable.paintIndex(prop.id))
  def hasTransitions: Boolean = trans.length != 0

  def indexInParent: Int =
    val p = parentRef
    var i = 0
    while i < p.nKids && (p.kids(i) ne this) do i += 1
    if i < p.nKids then i else -1

  private[ir] def insertKid(at: Int, n: TreeNode): Unit =
    if nKids == kids.length then
      val a = Array.fill(math.max(4, kids.length * 2))(this)
      System.arraycopy(kids, 0, a, 0, nKids)
      kids = a
    System.arraycopy(kids, at, kids, at + 1, nKids - at)
    kids(at) = n
    nKids += 1

  private[ir] def removeKid(at: Int): Unit =
    nKids -= 1
    var i = at
    while i < nKids do
      val n = math.min(TreeNode.ShiftStep, nKids - i)
      System.arraycopy(kids, i + 1, kids, i, n)
      i += n
    kids(nKids) = this // 参照を残さない (自分自身で埋める)
    // 縮めないと、子を次々に別の要素へ渡し歩かれたとき、子のいなくなった要素が、どれも大きな配列を抱えたまま残る。
    // 半分にするのは 4 分の 1 まで減ったとき。境目で行き来されても、伸び縮みの手間は 1 回あたり一定に収まる
    if kids.length > 4 && nKids <= kids.length / 4 then kids = java.util.Arrays.copyOf(kids, kids.length / 2)

object TreeNode:
  private[ir] val noKids: Array[TreeNode] = Array.empty
  private[ir] val noLongs: Array[Long]    = new Array[Long](0)
  private[ir] val noInts: Array[Int]      = new Array[Int](0)

  /** 手前へ 1 つずらすとき、1 度に写す数 (1 KiB)。
    *
    * C のライブラリは、長いコピー (glibc では 2 KiB くらいから) に `rep movsb` を使うことがある。ところが、写す先が元のすぐ手前にあると、
    * この命令は 10 倍以上遅い。CPU によっては避けてくれないので、使われない長さに分ける。
    */
  private inline val ShiftStep = 128

  // dirty の分類 (PropTable の group に構造を足したもの)
  inline val DirtyLayout      = 1
  inline val DirtyText        = 2
  inline val DirtyPaint       = 4
  inline val DirtyInteraction = 8
  inline val DirtyChildren    = 16
  inline val DirtyNew         = 32

/** 木の変化の通知先。レイアウトエンジンなどが増分で追随するために使う。必要なものだけ実装する。 */
trait TreeListener:
  /** n は親へ取り付け済み。子はまだない。 */
  def nodeAdded(n: TreeNode, index: Int): Unit = ()
  /** 親の index 番目にいる n と、その子孫が外される直前。 */
  def nodeRemoving(n: TreeNode, index: Int): Unit = ()
  /** from の fromIndex 番目にいた n が、いまの親の index 番目へ移った。 */
  def nodeMoved(n: TreeNode, from: TreeNode, fromIndex: Int, index: Int): Unit = ()
  /** 通常状態の値が変わった。 */
  def propChanged(n: TreeNode, propId: Int): Unit = ()
  def textChanged(n: TreeNode): Unit = ()
  /** full snapshot を適用し終えた。この間だけ `RetainedTree.remap` で旧 Id を引ける。 */
  def snapshotApplied(): Unit = ()

object TreeListener:
  object Ignore extends TreeListener
  private[ir] final class Both(a: TreeListener, b: TreeListener) extends TreeListener:
    override def nodeAdded(n: TreeNode, index: Int): Unit =
      a.nodeAdded(n, index)
      b.nodeAdded(n, index)
    override def nodeRemoving(n: TreeNode, index: Int): Unit =
      a.nodeRemoving(n, index)
      b.nodeRemoving(n, index)
    override def nodeMoved(n: TreeNode, from: TreeNode, fromIndex: Int, index: Int): Unit =
      a.nodeMoved(n, from, fromIndex, index)
      b.nodeMoved(n, from, fromIndex, index)
    override def propChanged(n: TreeNode, propId: Int): Unit =
      a.propChanged(n, propId)
      b.propChanged(n, propId)
    override def textChanged(n: TreeNode): Unit =
      a.textChanged(n)
      b.textChanged(n)
    override def snapshotApplied(): Unit =
      a.snapshotApplied()
      b.snapshotApplied()

/** wasm からの host 所有物への要求 (class 0x04 のうち即時に効くもの)。フレームの終わりに host がまとめて処理する。 */
enum HostRequest derives CanEqual:
  case Scroll(id: Id, x: Float, y: Float, animated: Boolean)
  case Focus(id: Id)
  case Capture(id: Id, on: Boolean)

/** host 側の保持型ツリー (SPEC §15.3 A6)。検証しながら 1 フレームぶんのパッチを適用する。
  *
  *  - 不変条件 (A10) を破るパッチは適用せずに止める。適用はパッチ単位で不可分なので、
  *    途中で止まっても木そのものは常に正しい形を保つ
  *  - full snapshot は木を作り直し、同じ Id か安定キーの一致するノードへ host 側の状態を引き継ぐ (N2/V7)
  *  - ノードの数・深さ・文字列の量と、1 フレームの手間には上限がある。UI が何を送ってきても、ここで使うメモリと時間は限られる
  */
final class RetainedTree(val limits: Limits = Limits()) extends PatchVisitor:
  private val decoder = PatchDecoder(limits)
  private var instanceGen = 1
  private var nextGen = 1          // 次の full snapshot から使う世代
  private var needSnapshot = true  // full snapshot を受けるまで差分を受け付けない
  private var headerSeen = false
  private var nodes: Array[TreeNode] = Array.empty // index → ノード。空きは nil
  private var count = 0 // ルートを含まない
  private var listenerOf: TreeListener = TreeListener.Ignore
  private var dirty: Array[TreeNode] = Array.empty
  private var nDirty = 0
  private var requests: List[HostRequest] = Nil
  private var structureRev = 0L
  private var textBytes = 0 // 文字列のバイト数の合計
  private var work = 0L     // この apply でかかった手間 (spend を見よ)

  // 部分木を数えた結果 (survey を見よ)
  private var family  = 0
  private var deepest = 0

  // snapshot の途中状態
  private var inSnapshot = false
  private var snapFrame = 0L
  private var snapCount = 0
  private var oldNodes: Array[TreeNode] = Array.empty
  private val newByKey = LongMap()
  private var snapshotDone = false

  private val nil = TreeNode(Id.none, 0)
  private var expectedFrame = -1L

  nodes = Array.fill(256)(nil)
  installRoots()

  // ---- 参照 ----
  def nodeCount: Int = count
  /** 文字列 (`TextContent` と `Label`) のバイト数の合計。 */
  def textLength: Int = textBytes
  /** 直近の `apply` でかかった手間。 */
  def lastWork: Long = work
  def currentInstanceGen: Int = instanceGen
  def root(l: Layer): TreeNode = nodes(l.code)
  /** 構造 (ADD/REMOVE/MOVE) が変わるたびに増える番号。 */
  def structureRevision: Long = structureRev
  def failedAt: Int  = decoder.failedAt
  def failedOp: Int  = decoder.failedOp
  def failedId: Long = decoder.failedId

  /** Id からノードを引く。世代違い・範囲外・不在は `TreeNode` の番兵 (`isNil`)。 */
  def find(id: Id): TreeNode =
    val i = id.index
    if i < 0 || i >= nodes.length then nil
    else
      val n = nodes(i)
      if n.id == id then n else nil
  def isNil(n: TreeNode): Boolean = n eq nil
  def contains(id: Id): Boolean = !isNil(find(id))
  def isLive(n: TreeNode): Boolean =
    val i = n.index
    !isNil(n) && i >= 0 && i < nodes.length && (nodes(i) eq n)
  def noNode: TreeNode = nil
  /** index の場所にいるノード。空いていれば番兵。 */
  def nodeAt(index: Int): TreeNode = if index >= 0 && index < nodes.length then nodes(index) else nil
  /** index の上限 (並列配列の確保に使う)。 */
  def capacity: Int = nodes.length

  /** 通知先を足す。外す手段はなく、木と同じだけ生きる。 */
  def addListener(l: TreeListener): Unit =
    listenerOf = if listenerOf eq TreeListener.Ignore then l else TreeListener.Both(listenerOf, l)

  /** 変更のあったノード。`clearDirty` まで溜まる。途中で外されたノードも混ざるので `isLive` で確かめること。
    * host への要求も、それまでに取り出さなければ一緒に消える。
    */
  def dirtyCount: Int = nDirty
  def dirtyNode(i: Int): TreeNode = dirty(i)
  def dirtyBitsOf(n: TreeNode): Int = n.dirtyBits
  def clearDirty(): Unit =
    var i = 0
    while i < nDirty do
      dirty(i).dirtyBits = 0
      dirty(i) = nil
      i += 1
    nDirty = 0
    requests = Nil

  /** 溜まった host への要求を取り出す (届いた順)。 */
  def takeRequests(): List[HostRequest] =
    if requests.isEmpty then Nil
    else
      val r = requests.reverse
      requests = Nil
      r

  // ---- 適用 ----
  /** 新しい wasm インスタンス (世代 gen) を受け入れる準備をする。
    *
    * 木は次の full snapshot が届くまで残す。安定キーによる状態の引き継ぎ (V7) に旧ノードが要るため。
    * それまでに届いた差分は `SnapshotOrder` で拒否する。
    */
  def expectInstance(gen: Int): Unit =
    nextGen = gen
    needSnapshot = true
    requests = Nil

  /** 木を空にする (UI を恒久的に止めるとき)。 */
  def clear(): Unit =
    Layer.values.foreach { l =>
      val r = nodes(l.code)
      while r.childCount > 0 do detach(r.child(r.childCount - 1), r.childCount - 1)
    }
    requests = Nil
    needSnapshot = true

  private def installRoots(): Unit =
    count = 0
    textBytes = 0
    Layer.values.foreach { l =>
      val r = TreeNode(Id.layer(instanceGen, l), NodeKind.Box.code)
      nodes(l.code) = r
      markDirty(r, TreeNode.DirtyChildren) // 中身が空の snapshot でも、変わったとわかるように
    }
    structureRev += 1

  /** 1 フレームぶんを適用する。frame は host 側のフレーム番号 (バッチの連続性検査、F5)。
    * 空でないバッチは DELTA_BEGIN か SNAPSHOT_BEGIN で始まること。
    */
  def apply(src: PatchSource, frame: Long): Int =
    work = 0L
    expectedFrame = frame
    snapshotDone = false
    headerSeen = false
    val e =
      if src.length == 0 then PatchError.Ok
      else if src.op(0) != Abi.Op.DeltaBegin && src.op(0) != Abi.Op.SnapshotBegin then PatchError.SnapshotOrder
      else decoder.run(src, this)
    val r = if e == PatchError.Ok && inSnapshot then PatchError.Truncated else e
    if r != PatchError.Ok then
      // 途中で止まった木は表示を続けられるが、差分の基準としては使えない
      needSnapshot = true
      inSnapshot = false
      requests = Nil
    oldNodes = Array.empty
    r

  /** 直近の `apply` が full snapshot を含んでいたか。 */
  def lastWasSnapshot: Boolean = snapshotDone

  private def markDirty(n: TreeNode, bits: Int): Unit =
    if n.dirtyBits == 0 then
      if nDirty == dirty.length then
        val a = Array.fill(math.max(64, dirty.length * 2))(nil)
        System.arraycopy(dirty, 0, a, 0, nDirty)
        dirty = a
      dirty(nDirty) = n
      nDirty += 1
    n.dirtyBits |= bits

  /** 手間を数える。1 は、要素を 1 つ見て回るくらいの量。
    *
    * 子の多い入れ物や大きな部分木を動かすパッチは、1 つでも要素の数だけの手間がかかる。繰り返されると 1 フレームの手間が
    * (パッチの数) × (要素の数) になるので、`limits.maxTreeWork` を超えたら、次の組み替えから受け付けない。
    */
  private def spend(n: Long): Unit = work += n
  private def exhausted: Boolean = work > limits.maxTreeWork
  /** 子の並びの中で n 個を探したりずらしたりする手間。 */
  private def shuffling(n: Int): Long = 1L + n / RetainedTree.SiblingsPerStep

  private def lookup(id: Id): TreeNode = find(id)

  private def missing(id: Id): Int =
    if id.instanceGen != instanceGen then PatchError.WrongInstance else PatchError.UnknownId

  // ---- PatchVisitor ----
  def add(id: Id, parent: Id, index: Int, kind: Int): Int =
    val i = id.index
    if id.instanceGen != instanceGen then PatchError.WrongInstance
    else if i >= 0 && i < Layer.Count then PatchError.FixedRoot
    else if i < 0 || i >= limits.maxNodes + Layer.Count then PatchError.TooManyNodes
    else if count >= limits.maxNodes then PatchError.TooManyNodes
    else if i < nodes.length && !isNil(nodes(i)) then PatchError.DuplicateId
    else
      val p = lookup(parent)
      if isNil(p) then PatchError.BadParent
      else if p.kind != NodeKind.Box.code then PatchError.BadParent // 子を持てるのは Box だけ
      else if index < 0 || index > p.nKids then PatchError.BadIndex
      else if p.depthOf + 1 > limits.maxDepth then PatchError.TooDeep
      else if exhausted then PatchError.TooMuchWork
      else
        spend(shuffling(p.nKids - index))
        ensure(i)
        val n = TreeNode(id, kind)
        n.parentRef = p
        n.depthOf = p.depthOf + 1
        nodes(i) = n
        count += 1
        p.insertKid(index, n)
        structureRev += 1
        markDirty(n, TreeNode.DirtyNew)
        markDirty(p, TreeNode.DirtyChildren)
        listenerOf.nodeAdded(n, index)
        PatchError.Ok

  private def ensure(i: Int): Unit =
    if i >= nodes.length then
      val a = Array.fill(math.min(limits.maxNodes + Layer.Count, math.max(i + 1, nodes.length * 2)))(nil)
      System.arraycopy(nodes, 0, a, 0, nodes.length)
      nodes = a

  def remove(id: Id): Int =
    val n = lookup(id)
    if isNil(n) then missing(id)
    else if n.isLayerRoot then PatchError.FixedRoot
    else if exhausted then PatchError.TooMuchWork
    else
      spend(shuffling(n.parentRef.nKids))
      detach(n, n.indexInParent)
      PatchError.Ok

  /** 親の at 番目の子 n を、子孫ごと外す。 */
  private def detach(n: TreeNode, at: Int): Unit =
    listenerOf.nodeRemoving(n, at)
    val p = n.parentRef
    p.removeKid(at)
    markDirty(p, TreeNode.DirtyChildren)
    structureRev += 1
    release(n)

  /** 部分木を表から外す (深さは maxDepth で抑えてあるので再帰でよい)。
    *
    * 親子のつながりも切る。消えた要素を誰かが 1 つ覚えたままでも、部分木ごと残ることがないようにするため。
    */
  private def release(n: TreeNode): Unit =
    var i = 0
    while i < n.nKids do
      release(n.kids(i))
      i += 1
    n.kids = TreeNode.noKids
    n.nKids = 0
    n.parentRef = n
    nodes(n.index) = nil
    count -= 1
    textBytes -= n.textOf.length + n.labelOf.length

  def move(id: Id, parent: Id, index: Int): Int =
    val n = lookup(id)
    val p = lookup(parent)
    if isNil(n) then missing(id)
    else if n.isLayerRoot then PatchError.FixedRoot
    else if isNil(p) || p.kind != NodeKind.Box.code then PatchError.BadParent
    else if isWithin(p, n) then PatchError.Cycle
    else
      val from = n.parentRef
      val room = if from eq p then p.nKids - 1 else p.nKids
      if index < 0 || index > room then PatchError.BadIndex
      else if exhausted then PatchError.TooMuchWork
      else
        survey(n)
        spend(family + shuffling(from.nKids + room - index))
        val d = p.depthOf + 1 - n.depthOf
        if deepest + d > limits.maxDepth then PatchError.TooDeep
        else
          val at = n.indexInParent
          from.removeKid(at)
          p.insertKid(index, n)
          n.parentRef = p
          if d != 0 then shiftDepth(n, d)
          structureRev += 1
          markDirty(from, TreeNode.DirtyChildren)
          markDirty(p, TreeNode.DirtyChildren)
          listenerOf.nodeMoved(n, from, at, index)
          PatchError.Ok

  /** a が b 自身か b の子孫か。 */
  private def isWithin(a: TreeNode, b: TreeNode): Boolean =
    var x = a
    while (x ne b) && !x.isLayerRoot do x = x.parentRef
    x eq b

  /** n とその子孫を数えて `family` に、いちばん深いところを `deepest` に入れる。 */
  private def survey(n: TreeNode): Unit =
    family = 0
    deepest = 0
    def walk(m: TreeNode): Unit =
      family += 1
      if m.depthOf > deepest then deepest = m.depthOf
      var i = 0
      while i < m.nKids do
        walk(m.kids(i))
        i += 1
    walk(n)

  private def shiftDepth(n: TreeNode, d: Int): Unit =
    n.depthOf += d
    var i = 0
    while i < n.nKids do
      shiftDepth(n.kids(i), d)
      i += 1

  private def applicable(n: TreeNode, propId: Int): Boolean =
    (PropTable.kindMask(propId) & (1 << n.kind)) != 0

  def set(id: Id, propId: Int, state: Int, raw: Long): Int =
    val n = lookup(id)
    if isNil(n) then missing(id)
    else if n.isLayerRoot then PatchError.FixedRoot
    else if !applicable(n, propId) then PatchError.WrongKind
    else if state == StyleState.Normal then
      val s = PropTable.slotOf(propId)
      n.explicitMask |= 1L << s
      if n.values(s) != raw then
        n.values(s) = raw
        markDirty(n, PropTable.groupOf(propId))
        listenerOf.propChanged(n, propId)
      PatchError.Ok
    else
      val p = PropTable.paintIndex(propId)
      val at = StyleState.column(state) * PropTable.paintCount + p
      if n.over.length == 0 then n.over = new Array[Long](4 * PropTable.paintCount)
      n.over(at) = raw
      n.overMask |= 1 << at
      markDirty(n, TreeNode.DirtyPaint)
      PatchError.Ok

  def unset(id: Id, propId: Int, state: Int): Int =
    val n = lookup(id)
    if isNil(n) then missing(id)
    else if n.isLayerRoot then PatchError.FixedRoot
    else if !applicable(n, propId) then PatchError.WrongKind
    else if state == StyleState.Normal then
      if PropTable.typeOf(propId) == PropTable.TStr then setText(n, propId, Utf8Text.empty)
      else
        val s = PropTable.slotOf(propId)
        n.explicitMask &= ~(1L << s)
        val d = PropTable.default(propId)
        if n.values(s) != d then
          n.values(s) = d
          markDirty(n, PropTable.groupOf(propId))
          listenerOf.propChanged(n, propId)
        PatchError.Ok
    else
      val at = StyleState.column(state) * PropTable.paintCount + PropTable.paintIndex(propId)
      if (n.overMask & (1 << at)) != 0 then
        n.overMask &= ~(1 << at)
        n.over(at) = 0L
        markDirty(n, TreeNode.DirtyPaint)
      PatchError.Ok

  def string(id: Id, propId: Int, bytes: Array[Byte], len: Int): Int =
    val n = lookup(id)
    if isNil(n) then missing(id)
    else if n.isLayerRoot then PatchError.FixedRoot
    else if !applicable(n, propId) then PatchError.WrongKind
    else setText(n, propId, Utf8Text.fromValid(bytes, len))

  private def setText(n: TreeNode, propId: Int, t: Utf8Text): Int =
    val content = propId == Props.TextContent.id
    val total   = textBytes - (if content then n.textOf else n.labelOf).length + t.length
    if total > limits.maxTextBytes then PatchError.TooMuchText
    else
      textBytes = total
      if !content then n.labelOf = t
      else if !n.textOf.sameBytes(t) then
        n.textOf = t
        markDirty(n, TreeNode.DirtyText | TreeNode.DirtyLayout)
        listenerOf.textChanged(n)
      PatchError.Ok

  private def request(id: Id, r: HostRequest): Int =
    if !contains(id) then missing(id)
    else
      requests = r :: requests
      PatchError.Ok

  def scroll(id: Id, x: Float, y: Float, animated: Boolean): Int =
    request(id, HostRequest.Scroll(id, x, y, animated))
  def focus(id: Id): Int =
    if id.isNone then
      requests = HostRequest.Focus(Id.none) :: requests
      PatchError.Ok
    else request(id, HostRequest.Focus(id))
  def capture(id: Id, on: Boolean): Int = request(id, HostRequest.Capture(id, on))

  def transition(id: Id, propId: Int, durationMs: Int, easing: Int): Int =
    val n = lookup(id)
    if isNil(n) then missing(id)
    else if n.isLayerRoot then PatchError.FixedRoot
    else if !applicable(n, propId) then PatchError.WrongKind
    else
      if n.trans.length == 0 && durationMs > 0 then n.trans = new Array[Int](PropTable.paintCount)
      if n.trans.length != 0 then
        n.trans(PropTable.paintIndex(propId)) = if durationMs == 0 then 0 else (durationMs << 8) | easing
      PatchError.Ok

  def subscribeLayout(id: Id, on: Boolean): Int =
    val n = lookup(id)
    if isNil(n) then missing(id)
    else
      n.layoutSub = on
      markDirty(n, TreeNode.DirtyInteraction)
      PatchError.Ok

  def deltaBegin(frame: Long): Int =
    if headerSeen || needSnapshot then PatchError.SnapshotOrder
    else if frame != expectedFrame then PatchError.FrameMismatch
    else
      headerSeen = true
      PatchError.Ok

  // ---- full snapshot ----
  def snapshotBegin(frame: Long, nodeCount: Int): Int =
    if headerSeen then PatchError.SnapshotOrder
    else if frame != expectedFrame then PatchError.FrameMismatch
    else
      headerSeen = true
      Layer.values.foreach { l =>
        val r = nodes(l.code)
        while r.childCount > 0 do detachForSnapshot(r)
      }
      oldNodes = nodes
      instanceGen = nextGen
      nodes = Array.fill(oldNodes.length)(nil)
      installRoots()
      requests = Nil
      inSnapshot = true
      snapFrame = frame
      snapCount = nodeCount
      PatchError.Ok

  /** 子を listener へ知らせてから外す。旧ノードの中身と親子関係は引き継ぎ (remap) のために残す。 */
  private def detachForSnapshot(r: TreeNode): Unit =
    val at = r.childCount - 1
    listenerOf.nodeRemoving(r.child(at), at)
    r.removeKid(at)

  def snapshotEnd(frame: Long): Int =
    if !inSnapshot || frame != snapFrame then PatchError.SnapshotOrder
    else if count != snapCount then PatchError.SnapshotOrder
    else if exhausted then PatchError.TooMuchWork
    else
      inSnapshot = false
      snapshotDone = true
      needSnapshot = false
      newByKey.reset(count + Layer.Count)
      Layer.values.foreach(l => indexKeys(nodes(l.code), LongMap.mix(l.code.toLong)))
      var i = Layer.Count
      while i < oldNodes.length && !exhausted do
        val o = oldNodes(i)
        if !isNil(o) && (o.scrollX != 0f || o.scrollY != 0f) then
          val n = find(remap(o.id))
          if !isNil(n) then
            n.scrollX = o.scrollX
            n.scrollY = o.scrollY
        i += 1
      listenerOf.snapshotApplied()
      if exhausted then PatchError.TooMuchWork else PatchError.Ok

  private def indexKeys(n: TreeNode, scope: Long): Unit =
    val s = chain(n, scope)
    if s != scope && !exhausted then
      val before = newByKey.skipped
      newByKey.add(s, n.index) // 同じキーが重なっていたら、先に出てきたほう
      spend(1L + newByKey.skipped - before)
    var i = 0
    while i < n.nKids do
      indexKeys(n.kids(i), s)
      i += 1

  /** キーは「キーを持つ直近の祖先」の中で一意ならよい。祖先のキーと混ぜて全体で一意にする。 */
  private def chain(n: TreeNode, scope: Long): Long =
    val k = n.raw(Props.Key)
    if k == 0L then scope else LongMap.mix(scope ^ LongMap.mix(k))

  private def chainOf(n: TreeNode): Long =
    if n.isLayerRoot then LongMap.mix(n.index.toLong) else chain(n, chainOf(n.parentRef))

  /** snapshot 適用中 (`TreeListener.snapshotApplied` の間) に、旧 Id が指していたノードの新しい Id を返す。
    * 同じ Id が残っていればそれ、なければ安定キーの一致するノード、どちらもなければ `Id.none`。
    */
  def remap(old: Id): Id =
    if old.isNone then Id.none
    else
      val i = old.index
      if i >= 0 && i < Layer.Count then Id.make(instanceGen, 0, i)
      else if contains(old) then old
      else if i < 0 || i >= oldNodes.length then Id.none
      else
        val o = oldNodes(i)
        if o.id != old || o.raw(Props.Key) == 0L || exhausted then Id.none
        else
          val before = newByKey.skipped
          val at = newByKey.get(chainOf(o))
          spend(1L + o.depthOf + newByKey.skipped - before)
          if at < 0 then Id.none else nodes(at).id

  // ---- 診断 ----
  /** 不変条件をすべて調べる (fuzz とテスト用)。問題がなければ空。 */
  def checkInvariants(): List[String] =
    val errs = List.newBuilder[String]
    var seen = 0
    var text = 0
    def walk(n: TreeNode, depth: Int): Unit =
      text += n.textOf.length + n.labelOf.length
      if n.depthOf != depth then errs += s"${n.id.show}: depth ${n.depthOf} != $depth"
      if depth > limits.maxDepth then errs += s"${n.id.show}: too deep"
      if n.id.instanceGen != instanceGen then errs += s"${n.id.show}: wrong instance"
      if nodes(n.index) ne n then errs += s"${n.id.show}: table does not point back"
      if n.nKids > 0 && n.kind != NodeKind.Box.code then errs += s"${n.id.show}: leaf with children"
      var s = 0
      while s < PropTable.slotCount do
        if PropTable.check(PropTable.propOfSlot(s), n.values(s)) != PatchError.Ok then
          errs += s"${n.id.show}: bad value for ${PropTable.nameOf(PropTable.propOfSlot(s))}"
        s += 1
      var i = 0
      while i < n.nKids do
        val c = n.kids(i)
        if c.parentRef ne n then errs += s"${c.id.show}: parent mismatch"
        seen += 1
        walk(c, depth + 1)
        i += 1
      if n.kids.length > 4 * n.nKids + 4 then errs += s"${n.id.show}: room for ${n.kids.length} children, has ${n.nKids}"
      while i < n.kids.length do
        if n.kids(i) ne n then errs += s"${n.id.show}: still holds ${n.kids(i).id.show}"
        i += 1
    Layer.values.foreach(l => walk(nodes(l.code), 0))
    if seen != count then errs += s"count $count != reachable $seen"
    if count > limits.maxNodes then errs += "too many nodes"
    if text != textBytes then errs += s"text bytes $textBytes != actual $text"
    if text > limits.maxTextBytes then errs += "too much text"
    var live = 0
    nodes.foreach(n => if !isNil(n) then live += 1)
    if live != count + Layer.Count then errs += s"table has $live nodes, expected ${count + Layer.Count}"
    errs.result()

  /** 木の内容を決まった書式の文字列にする (差分適用 = 全置換の比較に使う)。 */
  def dump(withIds: Boolean = true): String =
    val sb = new StringBuilder
    def put(s: String): Unit = sb ++= s
    def hex(v: Long): String = java.lang.Long.toHexString(v)
    def walk(n: TreeNode, ind: Int): Unit =
      put("  " * ind)
      put(NodeKind.fromCode(n.kind).fold("?")(_.toString))
      if withIds then put(s" ${n.id.show}")
      var s = 0
      while s < PropTable.slotCount do
        if (n.explicitMask & (1L << s)) != 0L then put(s" ${PropTable.nameOf(PropTable.propOfSlot(s))}=${hex(n.values(s))}")
        s += 1
      var k = 0
      while k < 4 * PropTable.paintCount do
        if (n.overMask & (1 << k)) != 0 then
          val name = PropTable.nameOf(PropTable.propOfPaint(k % PropTable.paintCount))
          put(s" $name@${k / PropTable.paintCount}=${hex(n.over(k))}")
        k += 1
      var t = 0
      while t < n.trans.length do
        if n.trans(t) != 0 then put(s" transition:${PropTable.nameOf(PropTable.propOfPaint(t))}=${n.trans(t)}")
        t += 1
      if n.layoutSub then put(" subscribeLayout")
      if !n.textOf.isEmpty then put(s" text=\"${n.textOf}\"")
      if !n.labelOf.isEmpty then put(s" label=\"${n.labelOf}\"")
      put("\n")
      var i = 0
      while i < n.nKids do
        walk(n.kids(i), ind + 1)
        i += 1
    Layer.values.foreach { l =>
      put(s"$l\n")
      val r = nodes(l.code)
      var i = 0
      while i < r.nKids do
        walk(r.kids(i), 1)
        i += 1
    }
    sb.toString

object RetainedTree:
  /** 子の並びを探したりずらしたりするとき、手間 1 で済む子の数。要素の中身は見ず、並んだ参照を読むだけなので速い。 */
  private inline val SiblingsPerStep = 128
