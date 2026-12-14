package solfege.host

/** 公開 API の戻り値 (SPEC §15.2)。 */
type Result[+E, +A] = Either[E, A]

/** trap の分類 (SPEC §15.3、round4 C4)。 */
enum TrapKind:
  /** trap code あり = wasm trap (epoch / fuel / OOM / 境界外 / スタック溢れなど)。code は wasmtime_trap_code_t。 */
  case WasmTrap(code: Int)
  /** trap code なし = Scala 例外が wasm 例外として host に届いたもの。 */
  case ScalaException
  /** trap 以外の wasmtime エラー。 */
  case EngineError
  /** host 側の上限 (コールバック数 / emit_event 数) で止めたもの。 */
  case HostLimit

object TrapKind:
  /** wasmtime_trap_code_t の名前 (wasmtime v51 trap.h)。 */
  def codeName(code: Int): String = code match
    case 0  => "STACK_OVERFLOW"
    case 1  => "MEMORY_OUT_OF_BOUNDS"
    case 2  => "HEAP_MISALIGNED"
    case 3  => "TABLE_OUT_OF_BOUNDS"
    case 4  => "INDIRECT_CALL_TO_NULL"
    case 5  => "BAD_SIGNATURE"
    case 6  => "INTEGER_OVERFLOW"
    case 7  => "INTEGER_DIVISION_BY_ZERO"
    case 8  => "BAD_CONVERSION_TO_INTEGER"
    case 9  => "UNREACHABLE_CODE_REACHED"
    case 10 => "INTERRUPT"
    case 11 => "OUT_OF_FUEL"
    case 12 => "ATOMIC_WAIT_NON_SHARED_MEMORY"
    case 13 => "NULL_REFERENCE"
    case 14 => "ARRAY_OUT_OF_BOUNDS"
    case 15 => "ALLOCATION_TOO_LARGE"
    case 16 => "CAST_FAILURE"
    case 17 => "CANNOT_ENTER_COMPONENT"
    case 18 => "NO_ASYNC_RESULT"
    case 19 => "UNHANDLED_TAG"
    case 20 => "CONTINUATION_ALREADY_CONSUMED"
    case 21 => "DISABLED_OPCODE"
    case n  => s"CODE_$n"

/** SolfegeError の全列挙 (SPEC §15.2、I0a で使う範囲)。 */
enum SolfegeError:
  case InitFailed(reason: String)
  case AbiMismatch(host: Int, wasm: Int)
  /** full snapshot 自体が上限を超えた (致命、A6)。 */
  case BridgeOverflow(patches: Int)
  case LimitExceeded(what: String)
  case InvalidPatch(op: Int, id: Long, reason: String)
  /** wasm が trap した。復旧を試みたかどうかは restartsLeft で分かる。 */
  case Trapped(kind: TrapKind, message: String, restartsLeft: Int)
  /** 復旧は済んだ (次フレームは full snapshot)。 */
  case TrapRecovered(cause: TrapKind, restartsLeft: Int)
  /** 待ち時間中または恒久フォールバック中。入力はゲームへ素通しする。 */
  case Unavailable(permanent: Boolean)
  case InvalidState(expected: String, actual: String)
  case Shutdown
