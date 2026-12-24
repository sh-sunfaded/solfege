package solfege.ir

/** パッチ列の検査結果 (SPEC §9 A10)。hot path で割り当てをしないよう整数で返し、報告時に文へ直す。 */
object PatchError:
  inline val Ok             = 0
  inline val UnknownOp      = 1
  inline val UnknownProp    = 2
  inline val BadValue       = 3
  inline val BadState       = 4
  inline val WrongInstance  = 5
  inline val UnknownId      = 6
  inline val DuplicateId    = 7
  inline val BadParent      = 8
  inline val BadIndex       = 9
  inline val Cycle          = 10
  inline val TooDeep        = 11
  inline val TooManyNodes   = 12
  inline val BadKind        = 13
  inline val StringProtocol = 14
  inline val StringTooLong  = 15
  inline val InvalidUtf8    = 16
  inline val SnapshotOrder  = 17
  inline val FrameMismatch  = 18
  inline val FixedRoot      = 19
  inline val WrongKind      = 20
  inline val Truncated      = 21
  inline val TooMuchText    = 22
  inline val TooMuchWork    = 23

  def describe(code: Int): String = code match
    case Ok             => "ok"
    case UnknownOp      => "unknown op"
    case UnknownProp    => "unknown propId"
    case BadValue       => "value out of range"
    case BadState       => "invalid state bits"
    case WrongInstance  => "instance_gen mismatch"
    case UnknownId      => "unknown or stale id"
    case DuplicateId    => "duplicate id"
    case BadParent      => "parent does not exist"
    case BadIndex       => "child index out of range"
    case Cycle          => "node would become its own descendant"
    case TooDeep        => "tree depth limit exceeded"
    case TooManyNodes   => "node limit exceeded"
    case BadKind        => "invalid node kind"
    case StringProtocol => "STR_BEGIN / STR_CHUNK out of order"
    case StringTooLong  => "string length limit exceeded"
    case InvalidUtf8    => "invalid UTF-8"
    case SnapshotOrder  => "SNAPSHOT_BEGIN / SNAPSHOT_END out of order"
    case FrameMismatch  => "frame number mismatch"
    case FixedRoot      => "layer roots cannot be added, moved or removed"
    case WrongKind      => "property not applicable to this node kind"
    case Truncated      => "batch ended inside a string or snapshot"
    case TooMuchText    => "total text limit exceeded"
    case TooMuchWork    => "tree work limit exceeded"
    case n              => s"error $n"
