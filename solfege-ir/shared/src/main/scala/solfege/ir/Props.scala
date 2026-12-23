package solfege.ir

/** プロパティの型付きキー (SPEC §17 の propId 表)。
  *
  *  - `V` は値の型。違う型の値や Signal を渡すとコンパイルエラーになる
  *  - `K` は付けられるノードの種類 (反変)。`FontSize` を Box に付けるとコンパイルエラーになる
  */
sealed class Prop[-K <: NodeKind, V] private[ir] (val id: Int, val name: String)

/** 見た目だけを変えるプロパティ。状態 (hover など) の上書きと host 側 transition が使えるのはこれだけ。 */
final class PaintProp[-K <: NodeKind, V] private[ir] (id: Int, name: String) extends Prop[K, V](id, name)

/** 文字列プロパティ (STR_BEGIN / STR_CHUNK で運ぶ)。 */
final class StrProp[-K <: NodeKind] private[ir] (val id: Int, val name: String)

/** propId の正本。番号を変えない・再利用しない (変えるなら ABI major を上げる)。 */
object Props:
  type AnyKind = NodeKind
  type BoxKind   = NodeKind.Box.type
  type TextKind  = NodeKind.Text.type
  type ImageKind = NodeKind.Image.type

  import PropRegistry.*

  // ---- レイアウト (1〜39) ----
  val Display        = layout[AnyKind, solfege.ir.Display](1, "Display", enumOf(solfege.ir.Display))
  val PositionType   = layout[AnyKind, Position](2, "PositionType", enumOf(Position))
  val FlexDirection  = layout[BoxKind, solfege.ir.FlexDirection](3, "FlexDirection", enumOf(solfege.ir.FlexDirection))
  val JustifyContent = layout[BoxKind, Justify](4, "JustifyContent", enumOf(Justify))
  val AlignItems     = layout[BoxKind, Align](5, "AlignItems", enumOf(Align), Align.Stretch.code.toLong)
  val AlignSelf      = layout[AnyKind, Align](6, "AlignSelf", enumOf(Align))
  val AlignContent   = layout[BoxKind, Align](7, "AlignContent", enumOf(Align), Align.Start.code.toLong)
  val FlexWrap       = layout[BoxKind, Wrap](8, "FlexWrap", enumOf(Wrap))
  val FlexGrow       = layout[AnyKind, Float](9, "FlexGrow", f32(0f, 1.0e6f))
  val FlexShrink     = layout[AnyKind, Float](10, "FlexShrink", f32(0f, 1.0e6f))
  val FlexBasis      = layout[AnyKind, Dim](11, "FlexBasis", dim(0f, auto = true), AutoRaw)
  val Width          = layout[AnyKind, Dim](12, "Width", dim(0f, auto = true), AutoRaw)
  val Height         = layout[AnyKind, Dim](13, "Height", dim(0f, auto = true), AutoRaw)
  /** 最小・最大の auto は「制約なし」。 */
  val MinWidth       = layout[AnyKind, Dim](14, "MinWidth", dim(0f, auto = true), AutoRaw)
  val MinHeight      = layout[AnyKind, Dim](15, "MinHeight", dim(0f, auto = true), AutoRaw)
  val MaxWidth       = layout[AnyKind, Dim](16, "MaxWidth", dim(0f, auto = true), AutoRaw)
  val MaxHeight      = layout[AnyKind, Dim](17, "MaxHeight", dim(0f, auto = true), AutoRaw)
  /** 0 は「指定なし」。 */
  val AspectRatio    = layout[AnyKind, Float](18, "AspectRatio", f32(0f, 1.0e4f))
  /** 間隔は px だけ (Yoga 3.0.2 に割合の間隔が無い)。 */
  val RowGap         = layout[BoxKind, Dim](19, "RowGap", px(0f))
  val ColumnGap      = layout[BoxKind, Dim](20, "ColumnGap", px(0f))
  val PaddingLeft    = layout[AnyKind, Dim](21, "PaddingLeft", dim(0f, auto = false))
  val PaddingTop     = layout[AnyKind, Dim](22, "PaddingTop", dim(0f, auto = false))
  val PaddingRight   = layout[AnyKind, Dim](23, "PaddingRight", dim(0f, auto = false))
  val PaddingBottom  = layout[AnyKind, Dim](24, "PaddingBottom", dim(0f, auto = false))
  val MarginLeft     = layout[AnyKind, Dim](25, "MarginLeft", dim(-1.0e6f, auto = true))
  val MarginTop      = layout[AnyKind, Dim](26, "MarginTop", dim(-1.0e6f, auto = true))
  val MarginRight    = layout[AnyKind, Dim](27, "MarginRight", dim(-1.0e6f, auto = true))
  val MarginBottom   = layout[AnyKind, Dim](28, "MarginBottom", dim(-1.0e6f, auto = true))
  val Left           = layout[AnyKind, Dim](29, "Left", dim(-1.0e6f, auto = true), AutoRaw)
  val Top            = layout[AnyKind, Dim](30, "Top", dim(-1.0e6f, auto = true), AutoRaw)
  val Right          = layout[AnyKind, Dim](31, "Right", dim(-1.0e6f, auto = true), AutoRaw)
  val Bottom         = layout[AnyKind, Dim](32, "Bottom", dim(-1.0e6f, auto = true), AutoRaw)
  /** 四辺共通。レイアウトの内寸にも効く。 */
  val BorderWidth    = layout[AnyKind, Float](33, "BorderWidth", f32(0f, 1.0e3f))
  val Overflow       = layout[BoxKind, solfege.ir.Overflow](34, "Overflow", enumOf(solfege.ir.Overflow))

  // ---- テキスト (40〜47)。寸法に効くのでレイアウトも汚す ----
  val FontSize      = text[Float](40, "FontSize", f32(1f, 512f), F32.pack(16f))
  val FontId        = text[FontRef](41, "FontId", int(0, 255))
  /** 行の高さ (px)。0 はフォントの標準。 */
  val LineHeight    = text[Float](42, "LineHeight", f32(0f, 2048f))
  val TextAlign     = text[solfege.ir.TextAlign](43, "TextAlign", enumOf(solfege.ir.TextAlign))
  val TextWrap      = text[solfege.ir.TextWrap](44, "TextWrap", enumOf(solfege.ir.TextWrap))
  /** 0 は制限なし。 */
  val MaxLines      = text[Int](45, "MaxLines", int(0, 10_000))
  val TextOverflow  = text[solfege.ir.TextOverflow](46, "TextOverflow", enumOf(solfege.ir.TextOverflow))
  val LetterSpacing = text[Float](47, "LetterSpacing", f32(-256f, 256f))

  // ---- 見た目 (64〜95) ----
  val BackgroundColor = paint[BoxKind, Color](64, "BackgroundColor", color)
  val BorderColor     = paint[AnyKind, Color](65, "BorderColor", color)
  val CornerRadius    = paint[AnyKind, Float](66, "CornerRadius", f32(0f, 4096f))
  /** 部分木全体に掛かる。 */
  val Opacity         = paint[AnyKind, Float](67, "Opacity", f32(0f, 1f), F32.pack(1f))
  val TextColor       = paint[TextKind, Color](68, "TextColor", color, 0xffffffffL)
  val ImageTint       = paint[ImageKind, Color](69, "ImageTint", color, 0xffffffffL)

  // ---- 画像 (72〜79)。寸法に効くのでレイアウトも汚す ----
  val ImageAtlas   = image[AtlasRef](72, "ImageAtlas", int(0, 255))
  val ImageSrcPos  = image[Vec2](73, "ImageSrcPos", vec2(0f, 16384f))
  val ImageSrcSize = image[Vec2](74, "ImageSrcSize", vec2(0f, 16384f))

  // ---- 操作 (128〜159) ----
  val Focusable     = interaction[AnyKind, Boolean](128, "Focusable", bool)
  val Disabled      = interaction[AnyKind, Boolean](129, "Disabled", bool)
  val PointerEvents = interaction[AnyKind, solfege.ir.PointerEvents](130, "PointerEvents", enumOf(solfege.ir.PointerEvents))
  /** Popup レイヤーの直下でだけ意味を持つ。下の層への入力を遮断する。 */
  val Modal         = interaction[BoxKind, Boolean](131, "Modal", bool)
  val Key           = interaction[AnyKind, NodeKey](132, "Key", i64)
  val Role          = interaction[AnyKind, solfege.ir.Role](133, "Role", enumOf(solfege.ir.Role))
  /** 予約 (A20)。v1 では効果なし。 */
  val AcceptsText   = interaction[AnyKind, Boolean](134, "AcceptsText", bool)
  val ScrollAxis    = interaction[BoxKind, solfege.ir.ScrollAxis](135, "ScrollAxis", enumOf(solfege.ir.ScrollAxis))
  /** 購読する入力 kind の集合 (`1<<kind`)。host はここに無い kind で wasm を呼ばない。 */
  val EventMask     = interaction[AnyKind, Int](136, "EventMask", int(0, (1 << (Abi.EventKind.Last + 1)) - 1))

  // ---- 文字列 (200〜) ----
  val TextContent = str[TextKind](200, "TextContent")
  /** アクセシビリティ用に予約 (N12)。 */
  val Label       = str[AnyKind](201, "Label")

  /** 登録を終えた数。この object の初期化を起こす。 */
  private[ir] val registered: Int = PropRegistry.nProps

/** `Props` の各定義が自分を登録する先。参照には使わない (表が埋まっている保証がないため `PropTable` を使う)。 */
private[ir] object PropRegistry:
  import PropTable.{GInteraction, GLayout, GPaint, GText, MaxId, TBool, TColor, TDim, TF32, TI64, TInt, TStr, TUnknown, TVec2}

  val AutoRaw: Long = Dim.UnitAuto.toLong << 32

  val vtype  = new Array[Int](MaxId)
  val groups = new Array[Int](MaxId)
  val minV   = new Array[Float](MaxId)
  val maxV   = new Array[Float](MaxId)
  val units  = new Array[Int](MaxId) // 長さに使える単位 (1<<単位)
  val kinds  = new Array[Int](MaxId) // 付けられる NodeKind (1<<code)
  val names  = Array.fill(MaxId)("")
  val dflt   = new Array[Long](MaxId)
  val slots  = Array.fill(MaxId)(-1)
  val paints = Array.fill(MaxId)(-1)
  val slotToProp  = new Array[Int](MaxId)
  val paintToProp = new Array[Int](MaxId)
  var nSlots  = 0
  var nPaints = 0
  var nProps  = 0

  /** 値の型と範囲。units は長さに使える単位 (1<<単位)。 */
  final class Spec(val vtype: Int, val min: Float, val max: Float, val units: Int = 0)

  private inline val PxOnly  = 1 << Dim.UnitPx
  private inline val Lengths = PxOnly | (1 << Dim.UnitPercent)
  def f32(min: Float, max: Float): Spec      = Spec(TF32, min, max)
  def dim(min: Float, auto: Boolean): Spec   = Spec(TDim, min, Limits.MaxAbsFloat, if auto then Lengths | (1 << Dim.UnitAuto) else Lengths)
  def px(min: Float): Spec                   = Spec(TDim, min, Limits.MaxAbsFloat, PxOnly)
  def vec2(min: Float, max: Float): Spec     = Spec(TVec2, min, max)
  def int(min: Int, max: Int): Spec          = Spec(TInt, min.toFloat, max.toFloat)
  def enumOf(c: CodedCompanion[?]): Spec     = Spec(TInt, 0f, (c.all.length - 1).toFloat)
  val color: Spec = Spec(TColor, 0f, 0f)
  val bool: Spec  = Spec(TBool, 0f, 1f)
  val i64: Spec   = Spec(TI64, 0f, 0f)

  inline val KindsAll   = 0x0e // Box | Text | Image
  inline val KindsText  = 0x04
  inline val KindsImage = 0x08

  private def register(id: Int, name: String, spec: Spec, group: Int, kindMask: Int, default: Long): Unit =
    require(vtype(id) == TUnknown, s"propId $id が重複しています ($name)")
    vtype(id) = spec.vtype
    groups(id) = group
    minV(id) = spec.min
    maxV(id) = spec.max
    units(id) = spec.units
    kinds(id) = kindMask
    names(id) = name
    dflt(id) = default
    if spec.vtype != TStr then
      slots(id) = nSlots
      slotToProp(nSlots) = id
      nSlots += 1
    if (group & GPaint) != 0 && spec.vtype != TStr then
      paints(id) = nPaints
      paintToProp(nPaints) = id
      nPaints += 1
    nProps += 1

  /** 型引数 K と実行時の kindMask を一致させるための対応 (型だけ・表だけの食い違いを防ぐ)。 */
  trait KindMask[K]:
    def mask: Int
  object KindMask:
    given any: KindMask[Props.AnyKind] with
      def mask: Int = KindsAll
    given box: KindMask[Props.BoxKind] with
      def mask: Int = 0x02
    given text: KindMask[Props.TextKind] with
      def mask: Int = KindsText
    given image: KindMask[Props.ImageKind] with
      def mask: Int = KindsImage

  def layout[K <: NodeKind, V](id: Int, name: String, spec: Spec, default: Long = 0L)(using k: KindMask[K]): Prop[K, V] =
    register(id, name, spec, GLayout, k.mask, default)
    Prop[K, V](id, name)
  def text[V](id: Int, name: String, spec: Spec, default: Long = 0L): Prop[Props.TextKind, V] =
    register(id, name, spec, GText | GLayout, KindsText, default)
    Prop[Props.TextKind, V](id, name)
  def image[V](id: Int, name: String, spec: Spec, default: Long = 0L): Prop[Props.ImageKind, V] =
    register(id, name, spec, GLayout, KindsImage, default)
    Prop[Props.ImageKind, V](id, name)
  def paint[K <: NodeKind, V](id: Int, name: String, spec: Spec, default: Long = 0L)(using k: KindMask[K]): PaintProp[K, V] =
    register(id, name, spec, GPaint, k.mask, default)
    PaintProp[K, V](id, name)
  def interaction[K <: NodeKind, V](id: Int, name: String, spec: Spec, default: Long = 0L)(using k: KindMask[K]): Prop[K, V] =
    register(id, name, spec, GInteraction, k.mask, default)
    Prop[K, V](id, name)
  def str[K <: NodeKind](id: Int, name: String)(using k: KindMask[K]): StrProp[K] =
    register(id, name, Spec(TStr, 0f, 0f), GText | GLayout, k.mask, 0L)
    StrProp[K](id, name)

/** propId → 型・範囲・既定値の表。host の検証 (A10) と保持型ツリーが使う。
  *
  * hot path で引くので並列配列で持つ。`slot` は非文字列プロパティを詰めた番号で、
  * ノードごとの値配列の添字になる。
  */
object PropTable:
  inline val MaxId = 256

  // 値の型
  inline val TUnknown = 0
  inline val TF32     = 1
  inline val TDim     = 2
  inline val TColor   = 3
  inline val TInt     = 4 // 列挙・整数
  inline val TBool    = 5
  inline val TI64     = 6
  inline val TVec2    = 7
  inline val TStr     = 8

  // 影響範囲 (dirty の分類)
  inline val GLayout      = 1
  inline val GText        = 2
  inline val GPaint       = 4
  inline val GInteraction = 8

  // object は最初に触ったときに初期化される。host 側は `Props` に触らないので、ここで必ず登録を済ませる
  private val nProps      = Props.registered
  private val nSlots      = PropRegistry.nSlots
  private val nPaints     = PropRegistry.nPaints
  private val vtype       = PropRegistry.vtype
  private val groups      = PropRegistry.groups
  private val minV        = PropRegistry.minV
  private val maxV        = PropRegistry.maxV
  private val units       = PropRegistry.units
  private val kinds       = PropRegistry.kinds
  private val names       = PropRegistry.names
  private val dflt        = PropRegistry.dflt
  private val slots       = PropRegistry.slots
  private val paints      = PropRegistry.paints
  private val slotToProp  = PropRegistry.slotToProp
  private val paintToProp = PropRegistry.paintToProp
  private val AutoRaw     = PropRegistry.AutoRaw

  // ---- 参照 ----
  def count: Int      = nProps
  /** 非文字列プロパティの数 (= ノードごとの値配列の長さ)。 */
  def slotCount: Int  = nSlots
  /** 状態で上書きできるプロパティの数。 */
  def paintCount: Int = nPaints

  inline def inRange(propId: Int): Boolean = propId >= 0 && propId < MaxId
  def typeOf(propId: Int): Int     = if inRange(propId) then vtype(propId) else TUnknown
  def nameOf(propId: Int): String  = if inRange(propId) then names(propId) else ""
  def groupOf(propId: Int): Int    = if inRange(propId) then groups(propId) else 0
  def kindMask(propId: Int): Int   = if inRange(propId) then kinds(propId) else 0
  def slotOf(propId: Int): Int     = if inRange(propId) then slots(propId) else -1
  /** 上書き表の行番号。Paint 系でなければ -1。 */
  def paintIndex(propId: Int): Int = if inRange(propId) then paints(propId) else -1
  /** 値の範囲 (端を含む)。数値・長さ・列挙で意味を持つ。 */
  def minOf(propId: Int): Float = if inRange(propId) then minV(propId) else 0f
  def maxOf(propId: Int): Float = if inRange(propId) then maxV(propId) else 0f
  /** 長さに、この単位 (`Dim.UnitPx` など) を使えるか。 */
  def allowsUnit(propId: Int, unit: Int): Boolean =
    inRange(propId) && unit >= Dim.UnitPx && unit <= Dim.UnitAuto && (units(propId) & (1 << unit)) != 0
  def propOfSlot(slot: Int): Int   = slotToProp(slot)
  def propOfPaint(p: Int): Int     = paintToProp(p)
  def default(propId: Int): Long   = dflt(propId)
  def copyDefaults(into: Array[Long]): Unit =
    var i = 0
    while i < nSlots do
      into(i) = dflt(slotToProp(i))
      i += 1

  /** 値の検査 (A10: propId は既知で型と範囲が正しい)。0 = 正しい。 */
  def check(propId: Int, raw: Long): Int =
    typeOf(propId) match
      case TF32 =>
        val v = F32.unpack(raw)
        if (raw >>> 32) != 0L then PatchError.BadValue
        else if v >= minV(propId) && v <= maxV(propId) then PatchError.Ok
        else PatchError.BadValue
      case TDim =>
        val unit = (raw >>> 32).toInt
        if !allowsUnit(propId, unit) then PatchError.BadValue
        else if unit == Dim.UnitAuto then if raw == AutoRaw then PatchError.Ok else PatchError.BadValue
        else
          val v = F32.unpack(raw)
          if v >= minV(propId) && v <= maxV(propId) then PatchError.Ok else PatchError.BadValue
      case TColor => if (raw >>> 32) == 0L then PatchError.Ok else PatchError.BadValue
      case TInt | TBool =>
        if raw == raw.toInt.toLong && raw >= minV(propId).toLong && raw <= maxV(propId).toLong then PatchError.Ok
        else PatchError.BadValue
      case TI64 => PatchError.Ok
      case TVec2 =>
        val x = F32.x(raw)
        val y = F32.y(raw)
        val lo = minV(propId)
        val hi = maxV(propId)
        if x >= lo && x <= hi && y >= lo && y <= hi then PatchError.Ok else PatchError.BadValue
      case TStr => PatchError.BadValue // 文字列は STR_BEGIN で運ぶ
      case _    => PatchError.UnknownProp
