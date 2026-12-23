package solfege.ir

/** ノード Id = `instance_gen(16) | slot_gen(16) | index(32)` (SPEC §4 A7)。
  *
  * 生の Long とは混ぜられない (opaque)。host は wasm から届いた値を `Id.fromRaw` で受け、
  * 世代と範囲を `RetainedTree` で検査してから使う。
  */
opaque type Id = Long

object Id:
  /** 「ノードなし」。instance_gen は 1 から振るので実在の Id とは衝突しない。 */
  val none: Id = 0L

  def make(instanceGen: Int, slotGen: Int, index: Int): Id =
    ((instanceGen.toLong & 0xffffL) << 48) | ((slotGen.toLong & 0xffffL) << 32) | (index.toLong & 0xffffffffL)

  /** 固定レイヤーのルート (index = レイヤー番号、slot_gen = 0)。ADD なしで両側に存在する。 */
  def layer(instanceGen: Int, layer: Layer): Id = make(instanceGen, 0, layer.code)

  inline def fromRaw(raw: Long): Id = raw

  extension (id: Id)
    inline def raw: Long        = id
    def instanceGen: Int = ((id >>> 48) & 0xffffL).toInt
    def slotGen: Int     = ((id >>> 32) & 0xffffL).toInt
    /** 負値は「32bit 目が立った不正な index」。範囲検査で落ちる。 */
    def index: Int       = id.toInt
    def isNone: Boolean  = id == 0L
    def show: String     = s"${id.instanceGen}:${id.slotGen}:${id.index}"

/** 64bit FNV-1a。安定キー、フォント名・アトラス名、パッチ列の照合に使う。 */
object Fnv:
  inline val Offset = 0xcbf29ce484222325L
  inline val Prime  = 0x100000001b3L

  inline def step(h: Long, byte: Int): Long = (h ^ (byte & 0xff).toLong) * Prime

  /** 文字列を UTF-8 とみなしたハッシュ。 */
  def string(s: String): Long =
    var h = Offset: Long
    Utf8.foreachByte(s)(b => h = step(h, b))
    h

  def bytes(xs: Array[Byte], len: Int): Long =
    var h = Offset: Long
    var i = 0
    while i < len do
      h = step(h, xs(i).toInt)
      i += 1
    h
