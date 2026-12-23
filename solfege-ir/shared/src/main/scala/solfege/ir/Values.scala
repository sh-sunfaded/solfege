package solfege.ir

/** 色。0xRRGGBBAA (非 premultiplied。premultiply は描画側が行う)。 */
opaque type Color = Int

object Color:
  val Transparent: Color = 0x00000000
  val Black: Color       = 0x000000ff
  val White: Color       = 0xffffffff

  /** 0xRRGGBBAA。 */
  def rgba(v: Int): Color = v
  /** 0xRRGGBB (不透明)。 */
  def rgb(v: Int): Color = (v << 8) | 0xff
  /** 各成分 0〜255 (範囲外は端に丸める)。 */
  def of(r: Int, g: Int, b: Int, a: Int = 255): Color =
    (clamp8(r) << 24) | (clamp8(g) << 16) | (clamp8(b) << 8) | clamp8(a)

  private def clamp8(v: Int): Int = if v < 0 then 0 else if v > 255 then 255 else v

  extension (c: Color)
    def value: Int = c
    def r: Int     = (c >>> 24) & 0xff
    def g: Int     = (c >>> 16) & 0xff
    def b: Int     = (c >>> 8) & 0xff
    def a: Int     = c & 0xff
    def withAlpha(alpha: Int): Color = (c & 0xffffff00) | clamp8(alpha)

  // 不透明型の変換は、中身を見る式をここ (型の内側) に置き、インライン展開されるのは呼び出しだけにする。
  // 展開先で `v.toLong` と書くと、`if a then Red else Blue` のような式を渡したときに型が合わなくなる
  private[ir] def pack(v: Color): Long   = v.toLong & 0xffffffffL
  private[ir] def unpack(b: Long): Color = b.toInt
  given bits: ColorBits = ColorBits()
  final class ColorBits extends Bits[Color]:
    inline def to(v: Color): Long   = pack(v)
    inline def from(b: Long): Color = unpack(b)

/** 長さ。下位 32bit に f32、その上に単位 (px=0 / percent=1 / auto=2)。 */
opaque type Dim = Long

object Dim:
  inline val UnitPx      = 0
  inline val UnitPercent = 1
  inline val UnitAuto    = 2

  val auto: Dim = UnitAuto.toLong << 32
  val zero: Dim = 0L

  def px(v: Float): Dim      = F32.pack(v)
  def percent(v: Float): Dim = F32.pack(v) | (UnitPercent.toLong << 32)

  extension (d: Dim)
    def value: Float = F32.unpack(d)
    def unit: Int    = (d >>> 32).toInt

  private[ir] def pack(v: Dim): Long   = v
  private[ir] def unpack(b: Long): Dim = b
  given bits: DimBits = DimBits()
  final class DimBits extends Bits[Dim]:
    inline def to(v: Dim): Long   = pack(v)
    inline def from(b: Long): Dim = unpack(b)

/** f32 の組 (画像の切り出し位置など)。 */
opaque type Vec2 = Long

object Vec2:
  val zero: Vec2 = 0L
  def of(x: Float, y: Float): Vec2 = F32.pack2(x, y)
  extension (v: Vec2)
    def x: Float = F32.x(v)
    def y: Float = F32.y(v)
  private[ir] def pack(v: Vec2): Long   = v
  private[ir] def unpack(b: Long): Vec2 = b
  given bits: Vec2Bits = Vec2Bits()
  final class Vec2Bits extends Bits[Vec2]:
    inline def to(v: Vec2): Long   = pack(v)
    inline def from(b: Long): Vec2 = unpack(b)

/** ユーザー指定の安定キー。文字列は FNV-1a64、整数はそのまま使う (SPEC §4)。0 は「キーなし」。 */
opaque type NodeKey = Long

object NodeKey:
  val none: NodeKey = 0L
  def of(s: String): NodeKey = nonZero(Fnv.string(s))
  def of(n: Long): NodeKey   = nonZero(n)
  private def nonZero(n: Long): Long = if n == 0L then 1L else n
  extension (k: NodeKey) def value: Long = k
  private[ir] def pack(v: NodeKey): Long   = v
  private[ir] def unpack(b: Long): NodeKey = b
  given bits: KeyBits = KeyBits()
  final class KeyBits extends Bits[NodeKey]:
    inline def to(v: NodeKey): Long   = pack(v)
    inline def from(b: Long): NodeKey = unpack(b)

/** host に登録済みのフォント (0〜255)。wasm からパスは渡せない (SPEC §9)。 */
opaque type FontRef = Int

object FontRef:
  /** 既定フォント。host は必ず 0 番を持つ。 */
  val default: FontRef = 0
  def of(id: Int): FontRef = id & 0xff
  extension (f: FontRef) def id: Int = f
  private[ir] def pack(v: FontRef): Long   = v.toLong
  private[ir] def unpack(b: Long): FontRef = b.toInt
  given bits: FontBits = FontBits()
  final class FontBits extends Bits[FontRef]:
    inline def to(v: FontRef): Long   = pack(v)
    inline def from(b: Long): FontRef = unpack(b)

/** host に登録済みの画像アトラス (0〜255)。 */
opaque type AtlasRef = Int

object AtlasRef:
  val none: AtlasRef = 0
  def of(id: Int): AtlasRef = id & 0xff
  extension (f: AtlasRef) def id: Int = f
  private[ir] def pack(v: AtlasRef): Long   = v.toLong
  private[ir] def unpack(b: Long): AtlasRef = b.toInt
  given bits: AtlasBits = AtlasBits()
  final class AtlasBits extends Bits[AtlasRef]:
    inline def to(v: AtlasRef): Long   = pack(v)
    inline def from(b: Long): AtlasRef = unpack(b)

/** ABI に載る列挙型。code は §17 の表の値で、並べ替えても変わらないよう明示する。 */
trait Coded:
  def code: Int

/** 列挙型の表。code は 0 からの連番であること (`AbiTableTest` が検査)。 */
abstract class CodedCompanion[E <: Coded]:
  def all: Array[E]
  def fallback: E
  final def fromCode(c: Int): E =
    val xs = all
    if c >= 0 && c < xs.length then xs(c) else fallback
  final def isValid(c: Long): Boolean = c >= 0L && c < all.length.toLong
  final given bits: Bits[E] = new Bits[E]:
    def to(a: E): Long   = a.code.toLong
    def from(b: Long): E = fromCode(b.toInt)

enum Layer(val code: Int):
  case Base    extends Layer(0)
  case Popup   extends Layer(1)
  case Tooltip extends Layer(2)

object Layer:
  inline val Count = 3

enum NodeKind(val code: Int) extends Coded:
  case Box   extends NodeKind(1)
  case Text  extends NodeKind(2)
  case Image extends NodeKind(3)

object NodeKind:
  def fromCode(c: Int): Option[NodeKind] = c match
    case 1 => Some(Box)
    case 2 => Some(Text)
    case 3 => Some(Image)
    case _ => None
  inline def isValid(c: Int): Boolean = c >= 1 && c <= 3

enum Display(val code: Int) extends Coded:
  case Flex extends Display(0)
  case None extends Display(1)
object Display extends CodedCompanion[Display]:
  val all: Array[Display] = values
  def fallback: Display   = Flex

enum Position(val code: Int) extends Coded:
  case Relative extends Position(0)
  case Absolute extends Position(1)
object Position extends CodedCompanion[Position]:
  val all: Array[Position] = values
  def fallback: Position   = Relative

enum FlexDirection(val code: Int) extends Coded:
  case Column        extends FlexDirection(0)
  case ColumnReverse extends FlexDirection(1)
  case Row           extends FlexDirection(2)
  case RowReverse    extends FlexDirection(3)
object FlexDirection extends CodedCompanion[FlexDirection]:
  val all: Array[FlexDirection] = values
  def fallback: FlexDirection   = Column

enum Justify(val code: Int) extends Coded:
  case Start        extends Justify(0)
  case Center       extends Justify(1)
  case End          extends Justify(2)
  case SpaceBetween extends Justify(3)
  case SpaceAround  extends Justify(4)
  case SpaceEvenly  extends Justify(5)
object Justify extends CodedCompanion[Justify]:
  val all: Array[Justify] = values
  def fallback: Justify   = Start

enum Align(val code: Int) extends Coded:
  case Auto         extends Align(0)
  case Start        extends Align(1)
  case Center       extends Align(2)
  case End          extends Align(3)
  case Stretch      extends Align(4)
  case Baseline     extends Align(5)
  case SpaceBetween extends Align(6)
  case SpaceAround  extends Align(7)
  case SpaceEvenly  extends Align(8)
object Align extends CodedCompanion[Align]:
  val all: Array[Align] = values
  def fallback: Align   = Auto

enum Wrap(val code: Int) extends Coded:
  case NoWrap      extends Wrap(0)
  case Wrap        extends Wrap(1)
  case WrapReverse extends Wrap(2)
object Wrap extends CodedCompanion[Wrap]:
  val all: Array[Wrap] = values
  def fallback: Wrap   = NoWrap

enum Overflow(val code: Int) extends Coded:
  case Visible extends Overflow(0)
  case Hidden  extends Overflow(1)
object Overflow extends CodedCompanion[Overflow]:
  val all: Array[Overflow] = values
  def fallback: Overflow   = Visible

enum ScrollAxis(val code: Int) extends Coded:
  case None       extends ScrollAxis(0)
  case Vertical   extends ScrollAxis(1)
  case Horizontal extends ScrollAxis(2)
  case Both       extends ScrollAxis(3)
object ScrollAxis extends CodedCompanion[ScrollAxis]:
  val all: Array[ScrollAxis] = values
  def fallback: ScrollAxis   = None

enum TextAlign(val code: Int) extends Coded:
  case Start  extends TextAlign(0)
  case Center extends TextAlign(1)
  case End    extends TextAlign(2)
object TextAlign extends CodedCompanion[TextAlign]:
  val all: Array[TextAlign] = values
  def fallback: TextAlign   = Start

enum TextWrap(val code: Int) extends Coded:
  case Wrap   extends TextWrap(0)
  case NoWrap extends TextWrap(1)
object TextWrap extends CodedCompanion[TextWrap]:
  val all: Array[TextWrap] = values
  def fallback: TextWrap   = Wrap

enum TextOverflow(val code: Int) extends Coded:
  case Clip     extends TextOverflow(0)
  case Ellipsis extends TextOverflow(1)
object TextOverflow extends CodedCompanion[TextOverflow]:
  val all: Array[TextOverflow] = values
  def fallback: TextOverflow   = Clip

/** auto = 見た目かハンドラを持つノードがヒットする。none = 部分木ごとヒットしない。 */
enum PointerEvents(val code: Int) extends Coded:
  case Auto extends PointerEvents(0)
  case None extends PointerEvents(1)
object PointerEvents extends CodedCompanion[PointerEvents]:
  val all: Array[PointerEvents] = values
  def fallback: PointerEvents   = Auto

/** アクセシビリティ用に予約 (N12)。v1 の host は保持するだけ。 */
enum Role(val code: Int) extends Coded:
  case None        extends Role(0)
  case Button      extends Role(1)
  case Label       extends Role(2)
  case Image       extends Role(3)
  case List        extends Role(4)
  case ListItem    extends Role(5)
  case Dialog      extends Role(6)
  case Checkbox    extends Role(7)
  case Slider      extends Role(8)
  case ProgressBar extends Role(9)
  case Tab         extends Role(10)
object Role extends CodedCompanion[Role]:
  val all: Array[Role] = values
  def fallback: Role   = None

enum Easing(val code: Int) extends Coded:
  case Linear    extends Easing(0)
  case EaseIn    extends Easing(1)
  /** easeOutCubic。既定。 */
  case EaseOut   extends Easing(2)
  case EaseInOut extends Easing(3)
object Easing extends CodedCompanion[Easing]:
  val all: Array[Easing] = values
  def fallback: Easing   = EaseOut

/** 見た目の上書きが効く状態 (A19)。優先順は normal < focus < hover < active < disabled。 */
enum StyleState(val code: Int):
  case Hover    extends StyleState(1)
  case Active   extends StyleState(2)
  case Focus    extends StyleState(4)
  case Disabled extends StyleState(8)

object StyleState:
  inline val Normal = 0
  /** 上書き表の列番号 (0〜3)。不正な state は -1。 */
  def column(code: Int): Int = code match
    case 1 => 0
    case 2 => 1
    case 4 => 2
    case 8 => 3
    case _ => -1
  /** 列番号を優先度の低い順に並べたもの (focus, hover, active, disabled)。 */
  val byPriority: Array[Int] = Array(2, 0, 1, 3)

  def fromCode(c: Int): Option[StyleState] = c match
    case 1 => Some(Hover)
    case 2 => Some(Active)
    case 4 => Some(Focus)
    case 8 => Some(Disabled)
    case _ => Option.empty
