package solfege.host

import solfege.ir.PatchError

/** 公開 API の戻り値 (SPEC §15.2)。 */
type Result[+E, +A] = Either[E, A]

/** UI モジュールの呼び出しが失敗した理由の分類 (SPEC §15.3)。どれも復旧の手順は同じ。 */
enum FaultKind derives CanEqual:
  /** wasm の trap (epoch / fuel / 範囲外 / スタック溢れなど)。code は wasmtime_trap_code_t。 */
  case WasmTrap(code: Int)
  /** 捕まえられなかった Scala の例外。 */
  case ScalaException
  /** trap 以外の wasmtime のエラー (GC ヒープの枯渇など)。 */
  case EngineError
  /** host 側の上限 (import の呼び出し回数 / emit_event の件数 / 画面を出す手間) で止めた。 */
  case HostLimit

object FaultKind:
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
    case 13 => "NULL_REFERENCE"
    case 14 => "ARRAY_OUT_OF_BOUNDS"
    case 15 => "ALLOCATION_TOO_LARGE"
    case 16 => "CAST_FAILURE"
    case n  => s"CODE_$n"

/** Solfege のエラーの全列挙 (SPEC §15.2)。 */
enum SolfegeError derives CanEqual:
  /** エンジンやモジュールの用意に失敗した。 */
  case InitFailed(reason: String)
  /** `solfege_abi_version` の major が合わない。 */
  case AbiMismatch(host: Int, wasm: Int)
  case ConfigInvalid(field: String, reason: String)
  /** full snapshot 自体が 1 フレームの上限を超えた (致命的、A6)。 */
  case BridgeOverflow(patches: Int)
  case LimitExceeded(what: String)
  case InvalidPatch(code: Int, op: Int, id: Long)
  /** UI が止まった。残り再起動回数は `onUiFault` に渡る。 */
  case UiFault(kind: FaultKind, detail: String)
  /** 60 秒以内に規定回数を超えて止まったので、UI を恒久的に諦めた。 */
  case UiGivenUp(last: SolfegeError)
  case LayoutFailed(reason: String)
  /** font は `HostConfig.fonts` に書いた名前。 */
  case TextFailed(font: String, reason: String)
  case GfxFailed(reason: String)
  /** 呼ぶ順序が違う (例: beginFrame の前の endFrame、コールバックの中の beginFrame)。 */
  case InvalidState(expected: String, actual: String)
  case Shutdown

  /** UI を作り直せば直る見込みがあるか。モジュールや設定の誤りは何度やっても同じなので諦める。 */
  private[host] def restartable: Boolean = this match
    case _: (UiFault | InvalidPatch) => true
    case _                           => false

  /** 画面に出す番号 (SPEC §15.2)。`UiGivenUp` は、諦める原因になったエラーの番号。 */
  def displayCode: Int = this match
    case _: InitFailed      => 1
    case _: AbiMismatch     => 2
    case _: ConfigInvalid   => 3
    case _: BridgeOverflow  => 4
    case _: InvalidPatch    => 5
    case _: LimitExceeded   => 6
    case _: LayoutFailed    => 7
    case _: TextFailed      => 8
    case _: GfxFailed       => 9
    case _: InvalidState    => 10
    case Shutdown           => 11
    case UiGivenUp(e)       => e.displayCode
    case UiFault(kind, _) => kind match
      case FaultKind.ScalaException => 20
      case FaultKind.EngineError    => 21
      case FaultKind.HostLimit      => 22
      case FaultKind.WasmTrap(c)    => 100 + c

  def message: String = this match
    case InitFailed(r)          => s"初期化に失敗しました: $r"
    case AbiMismatch(h, w)      => f"ABI 版が合いません (host ${h >>> 16}%d.${h & 0xffff}%d / UI ${w >>> 16}%d.${w & 0xffff}%d)"
    case ConfigInvalid(f, r)    => s"設定 $f が不正です: $r"
    case BridgeOverflow(n)      => s"full snapshot が 1 フレームの上限を超えました ($n パッチ)"
    case LimitExceeded(w)       => s"上限を超えました: $w"
    case InvalidPatch(c, op, _) => f"不正なパッチを受け取りました (op 0x$op%08x): ${PatchError.describe(c)}"
    case UiFault(k, m) =>
      val what = k match
        case FaultKind.WasmTrap(c) => FaultKind.codeName(c)
        case other                 => other.toString
      s"UI が停止しました ($what): $m"
    case UiGivenUp(e)       => s"UI を再起動できませんでした: ${e.message}"
    case LayoutFailed(r)    => s"レイアウトに失敗しました: $r"
    case TextFailed(f, r)   => s"フォント $f を使えません: $r"
    case GfxFailed(r)       => s"描画に失敗しました: $r"
    case InvalidState(e, a) => s"呼び出しの順序が違います ($e で呼ぶこと。現在は $a)"
    case Shutdown           => "Solfege は終了しています"
