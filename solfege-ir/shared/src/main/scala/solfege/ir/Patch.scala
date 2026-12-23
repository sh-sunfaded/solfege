package solfege.ir

/** パッチ列の読み取り口。host は C のフレームバッファ、テストは配列で実装する。 */
trait PatchSource:
  def length: Int
  def op(i: Int): Int
  def id(i: Int): Long
  def a(i: Int): Long
  def b(i: Int): Long

/** パッチ列の書き込み口 (route (a) の `emit_patch` と同じ形)。 */
trait PatchSink:
  def emit(op: Int, id: Long, a: Long, b: Long): Unit

/** 1 フレームぶんのパッチ列を持つ配列 (テスト・記録用)。 */
final class PatchBuffer extends PatchSink, PatchSource:
  private var data = new Array[Long](256 * 4)
  private var n = 0
  def length: Int = n
  def emit(op: Int, id: Long, a: Long, b: Long): Unit =
    if (n + 1) * 4 > data.length then data = java.util.Arrays.copyOf(data, data.length * 2)
    val o = n * 4
    data(o) = op.toLong
    data(o + 1) = id
    data(o + 2) = a
    data(o + 3) = b
    n += 1
  def op(i: Int): Int  = data(i * 4).toInt
  def id(i: Int): Long = data(i * 4 + 1)
  def a(i: Int): Long  = data(i * 4 + 2)
  def b(i: Int): Long  = data(i * 4 + 3)
  def clear(): Unit    = n = 0
  /** fuzz 用: 1 ワードを書き換える (field 0〜3 = op, id, a, b)。 */
  def poke(i: Int, field: Int, v: Long): Unit = data(i * 4 + field) = v
  def truncate(len: Int): Unit = if len >= 0 && len < n then n = len

/** wasm→host の差分 (SPEC §4)。sealed なので扱い漏れはコンパイル時に分かる (E029 をエラーにしている)。
  *
  * プロパティの値は生の i64 で持つが、作る入口は `Patch.set` などの型付き関数だけにして、
  * 「Width に Color を入れる」類の誤りをコンパイル時に落とす。
  */
enum Patch derives CanEqual:
  case Add(id: Id, parent: Id, index: Int, kind: NodeKind)
  case Remove(id: Id)
  case Move(id: Id, parent: Id, index: Int)
  case SetRaw private[ir] (id: Id, propId: Int, state: Int, raw: Long)
  case UnsetRaw private[ir] (id: Id, propId: Int, state: Int)
  case SetString private[ir] (id: Id, propId: Int, text: Utf8Text)
  case SetScroll(id: Id, x: Float, y: Float, animated: Boolean)
  case SetFocus(id: Id)
  case Capture(id: Id, on: Boolean)
  case SetTransitionRaw private[ir] (id: Id, propId: Int, durationMs: Int, easing: Easing)
  case SubscribeLayout(id: Id, on: Boolean)
  case SnapshotBegin(frame: Long, nodeCount: Int)
  case SnapshotEnd(frame: Long)
  case DeltaBegin(frame: Long)

object Patch:
  def set[V](id: Id, prop: Prop[?, V], value: V)(using bits: Bits[V]): Patch =
    SetRaw(id, prop.id, StyleState.Normal, bits.to(value))
  def setIn[V](id: Id, prop: PaintProp[?, V], state: StyleState, value: V)(using bits: Bits[V]): Patch =
    SetRaw(id, prop.id, state.code, bits.to(value))
  def unset(id: Id, prop: Prop[?, ?]): Patch = UnsetRaw(id, prop.id, StyleState.Normal)
  def unsetIn(id: Id, prop: PaintProp[?, ?], state: StyleState): Patch = UnsetRaw(id, prop.id, state.code)
  def text(id: Id, prop: StrProp[?], value: String): Patch = SetString(id, prop.id, Utf8Text.of(value))
  def transition(id: Id, prop: PaintProp[?, ?], durationMs: Int, easing: Easing): Patch =
    SetTransitionRaw(id, prop.id, durationMs, easing)

/** デコード結果の受け手。`RetainedTree` は値をそのまま適用し、`PatchCodec.decode` は ADT に組み立てる。
  *
  * 戻り値は `PatchError` のコード (0 = 続行)。
  */
trait PatchVisitor:
  def add(id: Id, parent: Id, index: Int, kind: Int): Int
  def remove(id: Id): Int
  def move(id: Id, parent: Id, index: Int): Int
  def set(id: Id, propId: Int, state: Int, raw: Long): Int
  def unset(id: Id, propId: Int, state: Int): Int
  /** bytes は使い回しのバッファ。保持するなら写しを取ること。検証済みの UTF-8。 */
  def string(id: Id, propId: Int, bytes: Array[Byte], len: Int): Int
  def scroll(id: Id, x: Float, y: Float, animated: Boolean): Int
  def focus(id: Id): Int
  def capture(id: Id, on: Boolean): Int
  def transition(id: Id, propId: Int, durationMs: Int, easing: Int): Int
  def subscribeLayout(id: Id, on: Boolean): Int
  def snapshotBegin(frame: Long, nodeCount: Int): Int
  def snapshotEnd(frame: Long): Int
  def deltaBegin(frame: Long): Int

/** §17 の op 表に従うデコーダ。形・範囲・文字列の継ぎ合わせだけを検査し、木に依存する検査は visitor が行う。
  *
  * 1 つのインスタンスを使い回す (フレームごとの割り当てなし)。入力がどんな値でも例外を投げない (fuzz で確認)。
  */
final class PatchDecoder(val limits: Limits = Limits()):
  private var strBuf   = new Array[Byte](256)
  private var strId    = 0L
  private var strProp  = 0
  private var strTotal = -1 // -1 = 文字列の途中ではない
  private var strLen   = 0
  /** 最後に失敗したパッチの位置と内容 (診断用)。 */
  private var badIndex = -1
  private var badOp    = 0
  private var badId    = 0L

  def failedAt: Int  = badIndex
  def failedOp: Int  = badOp
  def failedId: Long = badId

  /** 全パッチを visitor へ渡す。0 = 成功、それ以外は `PatchError`。 */
  def run(src: PatchSource, v: PatchVisitor): Int =
    val n = src.length
    strTotal = -1
    var i = 0
    var err = PatchError.Ok: Int
    while err == PatchError.Ok && i < n do
      err = step(src, i, v)
      if err == PatchError.Ok then i += 1
    if err == PatchError.Ok && strTotal >= 0 then
      err = PatchError.Truncated
      i = n - 1
    if err != PatchError.Ok then
      badIndex = i
      badOp = if i >= 0 && i < n then src.op(i) else 0
      badId = if i >= 0 && i < n then src.id(i) else 0L
    err

  private def step(src: PatchSource, i: Int, v: PatchVisitor): Int =
    val op = src.op(i)
    val rawId = src.id(i)
    val a = src.a(i)
    val b = src.b(i)
    if strTotal >= 0 && op != Abi.Op.StrChunk then PatchError.StringProtocol
    else
      val id = Id.fromRaw(rawId)
      val cls = Abi.Op.opClass(op)
      if cls == Abi.Op.ClassProp then prop(id, op, a, b, v)
      else
        op match
          case Abi.Op.StrChunk =>
            if strTotal < 0 then PatchError.StringProtocol
            else
              putWord(rawId)
              putWord(a)
              putWord(b)
              if strLen >= strTotal then finishString(v) else PatchError.Ok
          case Abi.Op.StrBegin =>
            if a < 0L || a >= PropTable.MaxId || PropTable.typeOf(a.toInt) != PropTable.TStr then PatchError.UnknownProp
            else if b < 0L then PatchError.StringProtocol
            else if b > limits.maxStringBytes then PatchError.StringTooLong
            else
              strId = rawId
              strProp = a.toInt
              strTotal = b.toInt
              strLen = 0
              if strBuf.length < strTotal then strBuf = new Array[Byte](limits.maxStringBytes)
              if strTotal == 0 then finishString(v) else PatchError.Ok
          case Abi.Op.Add =>
            val kind = (b & 0xffL).toInt
            val index = b >>> 8
            if !NodeKind.isValid(kind) then PatchError.BadKind
            else if index > Int.MaxValue then PatchError.BadIndex
            else v.add(id, Id.fromRaw(a), index.toInt, kind)
          case Abi.Op.Remove => v.remove(id)
          case Abi.Op.Move =>
            if b < 0L || b > Int.MaxValue then PatchError.BadIndex else v.move(id, Id.fromRaw(a), b.toInt)
          case Abi.Op.SetScroll =>
            val x = F32.x(a)
            val y = F32.y(a)
            if !F32.ok(x) || !F32.ok(y) || (b & ~1L) != 0L then PatchError.BadValue
            else v.scroll(id, x, y, (b & 1L) != 0L)
          case Abi.Op.SetFocus => v.focus(id)
          case Abi.Op.Capture =>
            if (a & ~1L) != 0L then PatchError.BadValue else v.capture(id, a == 1L)
          case Abi.Op.SetTransition =>
            val easing = (b & 0xffL).toInt
            val ms = b >>> 8
            if a < 0L || a >= PropTable.MaxId || PropTable.paintIndex(a.toInt) < 0 then PatchError.UnknownProp
            else if ms > PatchCodec.MaxTransitionMs || !Easing.isValid(easing.toLong) then PatchError.BadValue
            else v.transition(id, a.toInt, ms.toInt, easing)
          case Abi.Op.SubscribeLayout =>
            if (a & ~1L) != 0L then PatchError.BadValue else v.subscribeLayout(id, a == 1L)
          case Abi.Op.SnapshotBegin =>
            if b < 0L || b > limits.maxNodes then PatchError.TooManyNodes else v.snapshotBegin(a, b.toInt)
          case Abi.Op.SnapshotEnd => v.snapshotEnd(a)
          case Abi.Op.DeltaBegin  => v.deltaBegin(a)
          case _ =>
            // class 0x80 以上は「知らなければ無視してよい拡張」(§17)
            if cls >= Abi.Op.ClassIgnorable then PatchError.Ok else PatchError.UnknownOp

  private def prop(id: Id, op: Int, a: Long, b: Long, v: PatchVisitor): Int =
    val propId = Abi.Op.propOf(op)
    val state = Abi.Op.stateOf(op)
    if PropTable.typeOf(propId) == PropTable.TUnknown then PatchError.UnknownProp
    else if state != StyleState.Normal && (StyleState.column(state) < 0 || PropTable.paintIndex(propId) < 0) then
      PatchError.BadState
    else if b == Abi.Op.FlagUnset then
      if a != 0L then PatchError.BadValue
      else v.unset(id, propId, state)
    else if b != 0L then PatchError.BadValue
    else
      val e = PropTable.check(propId, a)
      if e != PatchError.Ok then e else v.set(id, propId, state, a)

  private def putWord(w: Long): Unit =
    var k = 0
    while k < 8 && strLen < strTotal do
      strBuf(strLen) = (w >>> (k * 8)).toByte
      strLen += 1
      k += 1

  private def finishString(v: PatchVisitor): Int =
    val len = strTotal
    strTotal = -1
    if !Utf8.isValid(strBuf, len) then PatchError.InvalidUtf8
    else v.string(Id.fromRaw(strId), strProp, strBuf, len)

/** ADT ⇔ op 列の変換。 */
object PatchCodec:
  inline val MaxTransitionMs = 60_000

  def encode(p: Patch, out: PatchSink): Unit = p match
    case Patch.Add(id, parent, index, kind) =>
      out.emit(Abi.Op.Add, id.raw, parent.raw, (index.toLong << 8) | kind.code)
    case Patch.Remove(id) => out.emit(Abi.Op.Remove, id.raw, 0L, 0L)
    case Patch.Move(id, parent, index) => out.emit(Abi.Op.Move, id.raw, parent.raw, index.toLong)
    case Patch.SetRaw(id, propId, state, raw) => out.emit(Abi.Op.setProp(propId, state), id.raw, raw, 0L)
    case Patch.UnsetRaw(id, propId, state) =>
      out.emit(Abi.Op.setProp(propId, state), id.raw, 0L, Abi.Op.FlagUnset)
    case Patch.SetString(id, propId, text) =>
      out.emit(Abi.Op.StrBegin, id.raw, propId.toLong, text.length.toLong)
      var i = 0
      while i < text.length do
        val w0 = word(text, i)
        val w1 = word(text, i + 8)
        val w2 = word(text, i + 16)
        out.emit(Abi.Op.StrChunk, w0, w1, w2)
        i += Abi.Op.ChunkBytes
    case Patch.SetScroll(id, x, y, animated) =>
      out.emit(Abi.Op.SetScroll, id.raw, F32.pack2(x, y), if animated then 1L else 0L)
    case Patch.SetFocus(id)    => out.emit(Abi.Op.SetFocus, id.raw, 0L, 0L)
    case Patch.Capture(id, on) => out.emit(Abi.Op.Capture, id.raw, if on then 1L else 0L, 0L)
    case Patch.SetTransitionRaw(id, propId, ms, easing) =>
      out.emit(Abi.Op.SetTransition, id.raw, propId.toLong, (ms.toLong << 8) | easing.code)
    case Patch.SubscribeLayout(id, on)  => out.emit(Abi.Op.SubscribeLayout, id.raw, if on then 1L else 0L, 0L)
    case Patch.SnapshotBegin(frame, n)  => out.emit(Abi.Op.SnapshotBegin, 0L, frame, n.toLong)
    case Patch.SnapshotEnd(frame)       => out.emit(Abi.Op.SnapshotEnd, 0L, frame, 0L)
    case Patch.DeltaBegin(frame)        => out.emit(Abi.Op.DeltaBegin, 0L, frame, 0L)

  def encodeAll(ps: Iterable[Patch], out: PatchSink): Unit = ps.foreach(encode(_, out))

  private def word(t: Utf8Text, at: Int): Long =
    var w = 0L
    var k = 0
    while k < 8 && at + k < t.length do
      w |= t.byteAt(at + k).toLong << (k * 8)
      k += 1
    w

  /** デコードの失敗。index は何番目のパッチか。 */
  final case class DecodeError(code: Int, index: Int, op: Int, id: Long):
    def message: String = s"patch #$index (op 0x${Integer.toHexString(op)}): ${PatchError.describe(code)}"

  /** op 列を ADT に戻す。木に依存する検査 (親の存在など) はしない。 */
  def decode(src: PatchSource, limits: Limits = Limits()): Either[DecodeError, Vector[Patch]] =
    val dec = PatchDecoder(limits)
    val b = new AdtBuilder
    val err = dec.run(src, b)
    if err == PatchError.Ok then Right(b.result())
    else Left(DecodeError(err, dec.failedAt, dec.failedOp, dec.failedId))

  private final class AdtBuilder extends PatchVisitor:
    private val out = Vector.newBuilder[Patch]
    def result(): Vector[Patch] = out.result()
    private def put(p: Patch): Int =
      out += p
      PatchError.Ok
    def add(id: Id, parent: Id, index: Int, kind: Int): Int =
      NodeKind.fromCode(kind) match
        case Some(k) => put(Patch.Add(id, parent, index, k))
        case None    => PatchError.BadKind
    def remove(id: Id): Int                        = put(Patch.Remove(id))
    def move(id: Id, parent: Id, index: Int): Int  = put(Patch.Move(id, parent, index))
    def set(id: Id, propId: Int, state: Int, raw: Long): Int = put(Patch.SetRaw(id, propId, state, raw))
    def unset(id: Id, propId: Int, state: Int): Int = put(Patch.UnsetRaw(id, propId, state))
    def string(id: Id, propId: Int, bytes: Array[Byte], len: Int): Int =
      put(Patch.SetString(id, propId, Utf8Text.fromValid(bytes, len)))
    def scroll(id: Id, x: Float, y: Float, animated: Boolean): Int = put(Patch.SetScroll(id, x, y, animated))
    def focus(id: Id): Int                    = put(Patch.SetFocus(id))
    def capture(id: Id, on: Boolean): Int     = put(Patch.Capture(id, on))
    def transition(id: Id, propId: Int, durationMs: Int, easing: Int): Int =
      put(Patch.SetTransitionRaw(id, propId, durationMs, Easing.fromCode(easing)))
    def subscribeLayout(id: Id, on: Boolean): Int = put(Patch.SubscribeLayout(id, on))
    def snapshotBegin(frame: Long, nodeCount: Int): Int = put(Patch.SnapshotBegin(frame, nodeCount))
    def snapshotEnd(frame: Long): Int = put(Patch.SnapshotEnd(frame))
    def deltaBegin(frame: Long): Int  = put(Patch.DeltaBegin(frame))
