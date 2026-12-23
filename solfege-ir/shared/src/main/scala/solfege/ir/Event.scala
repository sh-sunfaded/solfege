package solfege.ir

/** 修飾キー (sokol_app / GLFW と同じビット)。 */
opaque type Mods = Int
object Mods:
  val none: Mods  = 0
  val Shift: Mods = 1
  val Ctrl: Mods  = 2
  val Alt: Mods   = 4
  val Super: Mods = 8
  def of(bits: Int): Mods = bits & 0xff
  extension (m: Mods)
    def value: Int = m
    def has(o: Mods): Boolean = (m & o) == o
    infix def |(o: Mods): Mods = m | o

/** キーコード。番号は sokol_app / GLFW と同じ (ゲーム側の変換を不要にするため)。 */
opaque type KeyCode = Int
object KeyCode:
  val Space: KeyCode     = 32
  val Escape: KeyCode    = 256
  val Enter: KeyCode     = 257
  val Tab: KeyCode       = 258
  val Backspace: KeyCode = 259
  val Insert: KeyCode    = 260
  val Delete: KeyCode    = 261
  val Right: KeyCode     = 262
  val Left: KeyCode      = 263
  val Down: KeyCode      = 264
  val Up: KeyCode        = 265
  val PageUp: KeyCode    = 266
  val PageDown: KeyCode  = 267
  val Home: KeyCode      = 268
  val End: KeyCode       = 269
  val F1: KeyCode        = 290
  val KpEnter: KeyCode   = 335
  /** 英数字キー ('A'〜'Z'、'0'〜'9')。 */
  def char(c: Char): KeyCode = c.toUpper.toInt
  def of(code: Int): KeyCode = code & 0xffff
  extension (k: KeyCode) def code: Int = k

/** ポインタの付帯情報 (ABI の b)。`button | buttons<<8 | mods<<16 | pointerId<<24 | clickCount<<32`。 */
opaque type PointerInfo = Long
object PointerInfo:
  inline val ButtonLeft   = 0
  inline val ButtonRight  = 1
  inline val ButtonMiddle = 2
  /** ボタンに依らないイベント (move など)。 */
  inline val ButtonNone   = 0xff
  def of(button: Int, buttons: Int, mods: Mods = Mods.none, pointerId: Int = 0, clickCount: Int = 0): PointerInfo =
    (button & 0xffL) | ((buttons & 0xffL) << 8) | ((Mods.value(mods) & 0xffL) << 16) | ((pointerId & 0xffL) << 24) |
      ((clickCount & 0xffL) << 32)
  def fromRaw(b: Long): PointerInfo = b
  extension (p: PointerInfo)
    def raw: Long       = p
    def button: Int     = (p & 0xff).toInt
    def buttons: Int    = ((p >>> 8) & 0xff).toInt
    def mods: Mods      = Mods.of(((p >>> 16) & 0xff).toInt)
    def pointerId: Int  = ((p >>> 24) & 0xff).toInt
    def clickCount: Int = ((p >>> 32) & 0xff).toInt

enum FocusReason(val code: Int):
  case Pointer   extends FocusReason(0)
  case Tab       extends FocusReason(1)
  case Direction extends FocusReason(2)
  /** wasm の SET_FOCUS か、ノードの消滅・無効化。 */
  case Program   extends FocusReason(3)
object FocusReason:
  def fromCode(c: Long): Option[FocusReason] = values.find(_.code.toLong == c)

/** 入力源に依らない操作 (SPEC §8 アクション層)。クリックと Enter/Space は Activate、Esc は Cancel になる。 */
enum ActionKind(val code: Int):
  case Activate extends ActionKind(1)
  case Cancel   extends ActionKind(2)
object ActionKind:
  def fromCode(c: Long): Option[ActionKind] = values.find(_.code.toLong == c)

enum InputSource(val code: Int):
  case Pointer  extends InputSource(0)
  case Keyboard extends InputSource(1)
object InputSource:
  def fromCode(c: Long): Option[InputSource] = values.find(_.code.toLong == c)

/** host→wasm の入力イベント (SPEC §4 / §17)。wasm→host の通知は別型 `Notice`。 */
enum Event derives CanEqual:
  case PointerDown(target: Id, pos: Vec2, info: PointerInfo)
  case PointerUp(target: Id, pos: Vec2, info: PointerInfo)
  case PointerMove(target: Id, pos: Vec2, info: PointerInfo)
  case PointerEnter(target: Id, pos: Vec2, info: PointerInfo)
  case PointerLeave(target: Id, pos: Vec2, info: PointerInfo)
  case PointerCancel(target: Id, pos: Vec2, info: PointerInfo)
  /** delta は論理ピクセル (行単位の入力は host が換算済み、A11)。 */
  case Wheel(target: Id, delta: Vec2, pos: Vec2)
  case KeyDown(target: Id, key: KeyCode, repeat: Boolean, mods: Mods)
  case KeyUp(target: Id, key: KeyCode, mods: Mods)
  /** 予約 (A20)。v1 の host は送らない。 */
  case Char(target: Id, codepoint: Int)
  case Focus(target: Id, reason: FocusReason)
  case Blur(target: Id, reason: FocusReason)
  case Action(target: Id, action: ActionKind, source: InputSource, pos: Vec2)
  /** offset は絶対値 (host 所有、F3)。max は端の位置。 */
  case Scroll(target: Id, offset: Vec2, max: Vec2)
  /** レイアウト後の矩形 (サーフェス座標)。SUBSCRIBE_LAYOUT したノードだけに届く。 */
  case Layout(target: Id, pos: Vec2, size: Vec2)
  case LayoutContent(target: Id, content: Vec2, viewport: Vec2)
  case Resize(size: Vec2, scale: Float)
  case AppFocus(focused: Boolean)
  /** キューが溢れて畳んだ件数 (F1)。 */
  case QueueOverflow(merged: Int)

/** ABI の 4 スカラー (kind, target, a, b)。 */
final case class EventWords(kind: Int, target: Long, a: Long, b: Long)

object EventCodec:
  import Abi.EventKind as K

  def encode(e: Event): EventWords = e match
    case Event.PointerDown(t, p, i)   => pointer(K.PointerDown, t, p, i)
    case Event.PointerUp(t, p, i)     => pointer(K.PointerUp, t, p, i)
    case Event.PointerMove(t, p, i)   => pointer(K.PointerMove, t, p, i)
    case Event.PointerEnter(t, p, i)  => pointer(K.PointerEnter, t, p, i)
    case Event.PointerLeave(t, p, i)  => pointer(K.PointerLeave, t, p, i)
    case Event.PointerCancel(t, p, i) => pointer(K.PointerCancel, t, p, i)
    case Event.Wheel(t, d, p)         => EventWords(K.Wheel, t.raw, Vec2.bits.to(d), Vec2.bits.to(p))
    case Event.KeyDown(t, k, r, m)    => EventWords(K.KeyDown, t.raw, key(k, r), m.value.toLong)
    case Event.KeyUp(t, k, m)         => EventWords(K.KeyUp, t.raw, key(k, false), m.value.toLong)
    case Event.Char(t, cp)            => EventWords(K.Char, t.raw, cp.toLong, 0L)
    case Event.Focus(t, r)            => EventWords(K.Focus, t.raw, r.code.toLong, 0L)
    case Event.Blur(t, r)             => EventWords(K.Blur, t.raw, r.code.toLong, 0L)
    case Event.Action(t, a, s, p)     => EventWords(K.Action, t.raw, action(a, s), Vec2.bits.to(p))
    case Event.Scroll(t, o, m)        => EventWords(K.Scroll, t.raw, Vec2.bits.to(o), Vec2.bits.to(m))
    case Event.Layout(t, p, s)        => EventWords(K.Layout, t.raw, Vec2.bits.to(p), Vec2.bits.to(s))
    case Event.LayoutContent(t, c, v) => EventWords(K.LayoutContent, t.raw, Vec2.bits.to(c), Vec2.bits.to(v))
    case Event.Resize(s, sc)          => EventWords(K.Resize, 0L, Vec2.bits.to(s), F32.pack(sc))
    case Event.AppFocus(f)            => EventWords(K.AppFocus, 0L, if f then 1L else 0L, 0L)
    case Event.QueueOverflow(n)       => EventWords(K.QueueOverflow, 0L, n.toLong, 0L)

  private def pointer(kind: Int, t: Id, p: Vec2, i: PointerInfo): EventWords =
    EventWords(kind, t.raw, Vec2.bits.to(p), i.raw)

  inline def key(k: KeyCode, repeat: Boolean): Long = k.code.toLong | (if repeat then 1L << 32 else 0L)
  inline def action(a: ActionKind, s: InputSource): Long = a.code.toLong | (s.code.toLong << 8)

  /** 4 スカラーを ADT に戻す。知らない kind や範囲外の値は None (捨ててよい)。 */
  def decode(kind: Int, target: Long, a: Long, b: Long): Option[Event] =
    val t = Id.fromRaw(target)
    val va = Vec2.bits.from(a)
    val vb = Vec2.bits.from(b)
    kind match
      case K.PointerDown | K.PointerUp | K.PointerMove | K.PointerEnter | K.PointerLeave | K.PointerCancel =>
        val i = PointerInfo.fromRaw(b)
        if !finite(va) then None
        else
          Some(kind match
            case K.PointerDown  => Event.PointerDown(t, va, i)
            case K.PointerUp    => Event.PointerUp(t, va, i)
            case K.PointerMove  => Event.PointerMove(t, va, i)
            case K.PointerEnter => Event.PointerEnter(t, va, i)
            case K.PointerLeave => Event.PointerLeave(t, va, i)
            case _              => Event.PointerCancel(t, va, i))
      case K.Wheel   => if finite(va) && finite(vb) then Some(Event.Wheel(t, va, vb)) else None
      case K.KeyDown => Some(Event.KeyDown(t, KeyCode.of(a.toInt), (a & (1L << 32)) != 0L, Mods.of(b.toInt)))
      case K.KeyUp   => Some(Event.KeyUp(t, KeyCode.of(a.toInt), Mods.of(b.toInt)))
      case K.Char    => Some(Event.Char(t, a.toInt))
      case K.Focus   => FocusReason.fromCode(a).map(Event.Focus(t, _))
      case K.Blur    => FocusReason.fromCode(a).map(Event.Blur(t, _))
      case K.Action =>
        for
          k <- ActionKind.fromCode(a & 0xffL)
          s <- InputSource.fromCode(a >>> 8)
          if finite(vb)
        yield Event.Action(t, k, s, vb)
      case K.Scroll        => if finite(va) && finite(vb) then Some(Event.Scroll(t, va, vb)) else None
      case K.Layout        => if finite(va) && finite(vb) then Some(Event.Layout(t, va, vb)) else None
      case K.LayoutContent => if finite(va) && finite(vb) then Some(Event.LayoutContent(t, va, vb)) else None
      case K.Resize        => if finite(va) && F32.ok(F32.unpack(b)) then Some(Event.Resize(va, F32.unpack(b))) else None
      case K.AppFocus      => Some(Event.AppFocus(a != 0L))
      case K.QueueOverflow => Some(Event.QueueOverflow(a.toInt))
      case _               => None

  private def finite(v: Vec2): Boolean = F32.ok(v.x) && F32.ok(v.y)

/** wasm→host の通知 (emit_event)。入力 `Event` とは別の型 (N8-1)。 */
enum Notice derives CanEqual:
  /** UI コードの例外・規約違反。UI は動き続けている。 */
  case UiError(node: Id, site: UiErrorSite, seq: Int, classHash: Long)
  /** アプリ定義 (kind ≥ 0x1000)。型付きの入口は `AppEvent`。 */
  case App(kind: Int, id: Long, a: Long, b: Long)
  /** フレームワーク予約域の知らない kind。 */
  case Unknown(kind: Int, id: Long, a: Long, b: Long)

/** どこで起きた例外か。 */
enum UiErrorSite(val code: Int):
  case Signal      extends UiErrorSite(1)
  case Effect      extends UiErrorSite(2)
  case Handler     extends UiErrorSite(3)
  case View        extends UiErrorSite(4)
  /** 1 フレーム内で更新が収束しなかった。 */
  case Runaway     extends UiErrorSite(5)
  case TextTooLong extends UiErrorSite(6)
  case DuplicateKey extends UiErrorSite(7)
  case StateDecode extends UiErrorSite(8)
object UiErrorSite:
  def fromCode(c: Int): Option[UiErrorSite] = values.find(_.code == c)

object NoticeCodec:
  def encode(n: Notice): EventWords = n match
    case Notice.UiError(node, site, seq, h) =>
      EventWords(Abi.NoticeKind.UiError, node.raw, (site.code.toLong << 32) | (seq.toLong & 0xffffffffL), h)
    case Notice.App(k, id, a, b)     => EventWords(k, id, a, b)
    case Notice.Unknown(k, id, a, b) => EventWords(k, id, a, b)

  def decode(kind: Int, id: Long, a: Long, b: Long): Notice =
    if kind >= Abi.NoticeKind.AppBase then Notice.App(kind, id, a, b)
    else if kind == Abi.NoticeKind.UiError then
      UiErrorSite.fromCode((a >>> 32).toInt) match
        case Some(s) => Notice.UiError(Id.fromRaw(id), s, a.toInt, b)
        case None    => Notice.Unknown(kind, id, a, b)
    else Notice.Unknown(kind, id, a, b)

/** 開発ビルドの `log_i64` の並びを行に戻す (SPEC §17 N10)。
  * 1 語目は `Magic<<32 | UTF-8 のバイト数`、続けて 8 バイトずつ詰めた本文。
  */
final class UiLogDecoder:
  private var left = 0
  private var buf = new Array[Byte](0)
  private var at = 0
  /** 1 語を受け取る。行がそろったら返す。先頭の印が合わない語は読み飛ばす。 */
  def push(w: Long): Option[String] =
    if left == 0 then
      val n = (w & 0xffffffffL).toInt
      if (w >>> 32) == UiLogDecoder.Magic && n >= 0 && n <= UiLogDecoder.MaxBytes then
        buf = new Array[Byte](n)
        at = 0
        left = n
        if n == 0 then Some("") else None
      else None
    else
      var k = 0
      while k < 8 && left > 0 do
        buf(at) = (w >>> (k * 8)).toByte
        at += 1
        left -= 1
        k += 1
      if left == 0 then Some(if Utf8.isValid(buf, buf.length) then Utf8.decode(buf, buf.length) else "(UTF-8 として読めないログ)")
      else None

object UiLogDecoder:
  /** "SLOG" */
  inline val Magic = 0x534c4f47L
  inline val MaxBytes = 1024
