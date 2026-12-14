package solfege.ir

/** SPEC v0.9 §17 の ABI 定数 (I0a 版)。
  *
  * export / import の名前とシグネチャは §17 の正本表どおり。set_config の key 値・op の code 値・
  * イベント kind 値は §17 に数値が無いため、I0a で暫定に割り当てた (I1 で op 表と一緒に確定する)。
  */
object Abi:
  val Major: Int = 0
  val Minor: Int = 1
  /** `major<<16 | minor` (§17)。 */
  val Version: Int = (Major << 16) | Minor

  /** wasm→host import のモジュール名 (§17)。これ以外の import は持たない。 */
  val ImportModule: String = "solfege"

  /** set_config の key (I0a 暫定値)。 */
  object ConfigKey:
    val InstanceGen: Int    = 1
    val SurfaceW: Int       = 2
    val SurfaceH: Int       = 3
    val ScaleF32Bits: Int   = 4
    val Seed: Int           = 5
    val MemoryLimitMiB: Int = 6
    val FuelPerFrame: Int   = 7
    val EpochIntervalMs: Int = 8

  /** begin_frame の flags。 */
  object FrameFlag:
    val FullSnapshot: Int = 1

  /** end_frame の戻り値ビット。 */
  object EndFrameBit:
    val WantsNextFrame: Int    = 1
    val SnapshotComplete: Int  = 2

  /** op = class<<24 | code (§17)。code は I0a 暫定。 */
  object Op:
    val ClassStruct: Int  = 0x01
    val ClassProp: Int    = 0x02
    val ClassString: Int  = 0x03
    val ClassHost: Int    = 0x04
    val ClassControl: Int = 0x7f

    val Add: Int           = (ClassStruct << 24) | 1
    val Remove: Int        = (ClassStruct << 24) | 2
    val Move: Int          = (ClassStruct << 24) | 3
    /** SET_PROP: 下位 16bit が propId、その上 8bit が state (A19)。 */
    def setProp(propId: Int, state: Int = 0): Int = (ClassProp << 24) | ((state & 0xff) << 16) | (propId & 0xffff)
    val SnapshotBegin: Int = (ClassControl << 24) | 1
    val SnapshotEnd: Int   = (ClassControl << 24) | 2

    inline def opClass(op: Int): Int = (op >>> 24) & 0xff

  /** I0a の Hello が使うプロパティ。 */
  object Prop:
    val Value: Int = 1

  /** 入力イベント kind。0x0000–0x0FFF はフレームワーク、0x1000〜 はアプリ定義 (§9)。 */
  object EventKind:
    val PointerDown: Int = 1
    val PointerUp: Int   = 2
    val PointerMove: Int = 3
    val AppBase: Int     = 0x1000

  /** Id = instance_gen(16) | slot_gen(16) | index(32) (§4, A7)。 */
  object Id:
    inline def make(instanceGen: Int, slotGen: Int, index: Int): Long =
      ((instanceGen.toLong & 0xffffL) << 48) | ((slotGen.toLong & 0xffffL) << 32) | (index.toLong & 0xffffffffL)
    inline def instanceGen(id: Long): Int = ((id >>> 48) & 0xffffL).toInt
    inline def index(id: Long): Int       = (id & 0xffffffffL).toInt

/** examples/i0a 専用のアプリ定義イベント (0x1000〜)。フレームワークの ABI ではない。 */
object I0aEvent:
  val SetPatchesPerFrame: Int = 0x1001
  val SetStringsPerFrame: Int = 0x1002
  val SetCyclesPerFrame: Int  = 0x1003
  val Throw: Int              = 0x1f01
  val OutOfBounds: Int        = 0x1f02
  val NullDeref: Int          = 0x1f03
  val InfiniteLoop: Int       = 0x1f04
  val UnboundedAlloc: Int     = 0x1f05
  val DeepRecursion: Int      = 0x1f06
  val EventFlood: Int         = 0x1f07
  val PatchFlood: Int         = 0x1f08
  /** wasm→host の通知 (emit_event) */
  val Clicked: Int            = 0x1100
