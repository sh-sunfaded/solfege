package solfege.ir

/** SPEC §17 の ABI 定数 (I1 で確定、ABI 1.0)。
  *
  * ここが数値の正本のコード側で、SPEC §17 の表と 1 対 1 に対応させる (食い違いは `AbiTableTest` が検出する)。
  * 版の規則: 値の追加は minor、意味の変更・削除・再利用は major を上げる。
  */
object Abi:
  inline val Major = 1
  inline val Minor = 0
  /** `major<<16 | minor`。 */
  inline val Version = 0x00010000

  /** wasm→host import のモジュール名。これ以外の import は持たない。 */
  inline val ImportModule = "solfege"

  /** host と wasm の版が噛み合うか。major は一致、host.minor ≥ wasm.minor (N4)。 */
  def compatible(host: Int, wasm: Int): Boolean =
    (host >>> 16) == (wasm >>> 16) && (host & 0xffff) >= (wasm & 0xffff)

  /** `solfege_set_config` の key。 */
  object ConfigKey:
    inline val InstanceGen      = 1
    inline val SurfaceW         = 2
    inline val SurfaceH         = 3
    inline val ScaleF32Bits     = 4
    inline val Seed             = 5
    inline val MemoryLimitMiB   = 6
    inline val FuelPerFrame     = 7
    inline val EpochIntervalMs  = 8
    inline val AtlasBudgetBytes = 9
    /** 言語タグ (ASCII、8 文字まで) をリトルエンディアンで詰めた i64。例 "ja-JP"。 */
    inline val Locale           = 10
    // §9 の上限
    inline val MaxNodes         = 16
    inline val MaxDepth         = 17
    inline val MaxPatches       = 18
    inline val MaxHostCalls     = 19
    inline val MaxEvents        = 20
    inline val MaxStringBytes   = 21
    inline val MaxStateBytes    = 22
    inline val InputQueueCap    = 23
    /** `FontBase + fontId` に、登録名の FNV-1a64 を渡す (fontId は 0〜255)。 */
    inline val FontBase         = 0x0100
    /** `AtlasBase + atlasId` に、登録名の FNV-1a64 を渡す (atlasId は 0〜255)。 */
    inline val AtlasBase        = 0x0200

  /** `solfege_set_config` の戻り値。 */
  object ConfigResult:
    inline val Ok           = 0
    inline val UnknownKey   = 1
    inline val InvalidValue = 2
    inline val AfterInit    = 3

  /** `solfege_begin_frame` の flags。 */
  object FrameFlag:
    inline val FullSnapshot = 1

  /** `solfege_end_frame` の戻り値のビット。 */
  object EndFrameBit:
    inline val WantsNextFrame   = 1
    inline val SnapshotComplete = 2

  /** `solfege_event` の戻り値のビット。 */
  object EventResultBit:
    inline val Consumed = 1

  /** `solfege_state_*` / `solfege_push_state` の戻り値。 */
  object StateResult:
    inline val Ok            = 0
    /** topic・長さ・手順のいずれかが不正。 */
    inline val Invalid       = 1
    /** 受理済みの版より古いので破棄した。 */
    inline val StaleVersion  = 2
    /** wasm 側に購読者がいない (破棄してよい)。 */
    inline val NotSubscribed = 3

  /** op = `class<<24 | code`。 */
  object Op:
    inline val ClassStruct  = 0x01
    inline val ClassProp    = 0x02
    inline val ClassString  = 0x03
    inline val ClassHost    = 0x04
    inline val ClassControl = 0x7f
    /** これ以上の class は「知らなければ無視してよい拡張」。 */
    inline val ClassIgnorable = 0x80

    /** (id, a=親 Id, b=`index<<8 | kind`) */
    inline val Add              = 0x01000001
    /** (id)。子孫ごと消す。 */
    inline val Remove           = 0x01000002
    /** (id, a=新しい親 Id, b=index)。index は取り外した後の兄弟列での位置。 */
    inline val Move             = 0x01000003
    /** `SetPropBase | state<<16 | propId` (id, a=値, b=フラグ)。 */
    inline val SetPropBase      = 0x02000000
    /** (id, a=propId, b=UTF-8 のバイト数) */
    inline val StrBegin         = 0x03000001
    /** 続き 24 バイト (id, a, b の順、リトルエンディアン、余りは 0)。 */
    inline val StrChunk         = 0x03000002
    /** (id, a=xy f32×2, b=bit0 animated) */
    inline val SetScroll        = 0x04000001
    /** (id。0 ならフォーカスを外す) */
    inline val SetFocus         = 0x04000002
    /** (id, a=0/1) */
    inline val Capture          = 0x04000003
    /** (id, a=propId, b=`duration_ms<<8 | easing`。duration 0 で解除) */
    inline val SetTransition    = 0x04000004
    /** (id, a=0/1) */
    inline val SubscribeLayout  = 0x04000005
    /** (0, a=フレーム番号, b=ノード数) */
    inline val SnapshotBegin    = 0x7f000001
    /** (0, a=フレーム番号, b=0) */
    inline val SnapshotEnd      = 0x7f000002
    /** 差分バッチの先頭 (0, a=フレーム番号, b=0)。空のバッチでは送らない。 */
    inline val DeltaBegin       = 0x7f000003

    /** SET_PROP の b: bit0=1 なら既定値へ戻す (state 付きなら上書きを外す)。 */
    inline val FlagUnset = 1L
    /** 文字列 1 チャンクのバイト数。 */
    inline val ChunkBytes = 24

    inline def setProp(propId: Int, state: Int): Int = SetPropBase | (state << 16) | propId
    inline def opClass(op: Int): Int = op >>> 24
    inline def propOf(op: Int): Int  = op & 0xffff
    inline def stateOf(op: Int): Int = (op >>> 16) & 0xff

  /** 入力イベント (host→wasm) の kind。値は 0〜30 に収め、`1<<kind` を EventMask に使う。 */
  object EventKind:
    inline val PointerDown   = 1
    inline val PointerUp     = 2
    inline val PointerMove   = 3
    inline val PointerEnter  = 4
    inline val PointerLeave  = 5
    inline val Wheel         = 6
    inline val KeyDown       = 7
    inline val KeyUp         = 8
    /** 予約 (A20)。v1 の host は送らない。 */
    inline val Char          = 9
    inline val Focus         = 10
    inline val Blur          = 11
    inline val Action        = 12
    inline val Scroll        = 13
    inline val Layout        = 14
    inline val Resize        = 15
    inline val AppFocus      = 16
    inline val QueueOverflow = 17
    inline val PointerCancel = 18
    inline val LayoutContent = 19
    inline val Last          = 19
    /** ここから上は将来のアプリ定義の入力用に空けてある (v1 の host は送らない)。 */
    inline val AppBase       = 0x1000

  /** 通知 (wasm→host、emit_event) の kind。0x0000–0x0FFF はフレームワーク予約。 */
  object NoticeKind:
    /** UI コードの例外など。(id=ノード Id か 0, a=`場所<<32 | 通し番号`, b=例外クラス名の FNV-1a64) */
    inline val UiError = 1
    inline val FrameworkLast = 0x0fff
    inline val AppBase = 0x1000

  /** topic は 0〜31。 */
  inline val MaxTopics = 32

/** 既定上限 (SPEC §9 A10)。Config で変更できる。 */
final case class Limits(
    maxNodes: Int = 10_000,
    maxDepth: Int = 64,
    maxPatches: Int = 20_000,
    maxHostCalls: Int = 50_000,
    maxEvents: Int = 256,
    maxStringBytes: Int = 4096,
    maxStateBytes: Int = 4096,
    inputQueueCap: Int = 1024,
    /** 木にある文字列 (`TextContent` と `Label`) のバイト数の合計。 */
    maxTextBytes: Int = 524_288,
    /** 1 フレームに、木の組み替えにかけてよい手間 (`RetainedTree` の spend を見よ)。 */
    maxTreeWork: Int = 2_000_000,
    /** 1 回のレイアウトの計算にかけてよい手間 (slf_layout.cpp の spend を見よ)。 */
    maxLayoutWork: Int = 400_000
)

object Limits:
  /** 浮動小数の絶対値の上限 (A10。NaN/Inf も拒否する)。 */
  inline val MaxAbsFloat = 1.0e6f
