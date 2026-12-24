package fuda.ui

import fuda.Suit
import solfege.ir.*
import solfege.ui.*

/** 色と、どの画面でも使う小さな部品。 */
object Look:
  val Paper  = Color.rgb(0xf4ead4)
  val Sumi   = Color.rgb(0x2a1c16)
  val Gold   = Color.rgb(0xe6bc6a)
  val Red    = Color.rgb(0xe2604a)
  val Blue   = Color.rgb(0x74a8ea)
  val Green  = Color.rgb(0x86cc84)
  val Violet = Color.rgb(0xb48ae0)
  val Faint  = Color.rgb(0xa8a2c2)
  val Dark   = Color.rgba(0x0c0e22d8)

  given Theme = Theme.dark.copy(
    panel = Color.rgba(0x12142cf2), face = Color.rgb(0x2b2f5a), over = Color.rgb(0x454b86), down = Color.rgb(0x1c1f40), off = Color.rgb(0x1d2038),
    line = Color.rgb(0x5a5a88), accent = Color.rgb(0xb8452f), ink = Paper, faint = Color.rgb(0x77749a)
  )
  /** いちばん押してほしいボタンの色。 */
  def main: Mod[Props.BoxKind] = style(
    backgroundColor := Color.rgb(0xa83a28), backgroundColor.hover := Color.rgb(0xce5038), backgroundColor.active := Color.rgb(0x7c281c), borderColor := Gold
  )

  def suit(s: Suit): Color = s match
    case Suit.Attack => Color.rgb(0xb0382a)
    case Suit.Ward   => Color.rgb(0x2c5c9c)
    case Suit.Rite   => Color.rgb(0x3e7a44)

  /** 親いっぱいに広げる。 */
  def full: Mod[NodeKind] = style(position := Position.Absolute, inset := 0.px)
  /** 操作を受けない飾り。 */
  def ghost: Mod[NodeKind] = pointerEvents := PointerEvents.None
  def bold: Mod[Props.TextKind] = style(Ui.font("bold").map(font := _).toList*)
  /** アトラスの (x, y) から w × h を描く。 */
  def picture(atlas: String, x: Float, y: Float, w: Float, h: Float, mods: Mod[Props.ImageKind]*): Element =
    image(Ui.atlas(atlas).getOrElse(AtlasRef.none), Vec2.of(x, y), Vec2.of(w, h), mods*)

  /** 残りの量の棒。減った分は、明るい色で少し残ってから縮む。 */
  def gauge(value: Signal[Int], max: Signal[Int], color: Color, mods: Mod[Props.BoxKind]*): Element =
    val part = value.combineWith(max)((v, m) => if m > 0 then v * 100f / m else 0f)
    val late = Var(part.now())
    Ticker.frames.foreach(dt => if part.now() > late.now() then late.set(part.now()) else near(late, part.now(), dt.toFloat * 3.5f))
    def bar(c: Color, w: Signal[Float]): Element =
      box(position := Position.Absolute, left := 0.px, top := 0.px, bottom := 0.px, cornerRadius := 3f, backgroundColor := c, width <-- w.map(_.pct))
    box(
      height := 14.px, padding := 1.px, cornerRadius := 5f, backgroundColor := Color.rgba(0x05060fd0), borderWidth := 1f, borderColor := Color.rgb(0x5a5a88),
      box(flex := 1f, bar(Color.rgb(0xf4d8a0), late), bar(color, part)),
      style(mods*)
    )

  /** v を goal へ近づける。速さは、残りの距離に比例する。tiny より近ければ、ぴったり合わせる。 */
  def near(v: Var[Float], goal: Float, rate: Float, tiny: Float = 0.4f): Unit =
    val gap = goal - v.now()
    v.set(if math.abs(gap) < tiny then goal else v.now() + gap * (rate / (1f + rate)))

  /** 影の付いた字。後ろが明るくても読める。 */
  def shadowed(words: String, size: Float, color: Color): Element =
    def layer(c: Color, d: Float): Element = text(
      words, bold, fontSize := size, textColor := c, textAlign := TextAlign.Center, textWrap := TextWrap.NoWrap, position := Position.Absolute, left := d.px, right := (-d).px, top := d.px
    )
    box(full, layer(Color.rgba(0x0a0816d0), 2f), layer(color, 0f))

  /** キーの絵。 */
  def keycap(name: String): Element = box(
    paddingX := 6.px, paddingY := 1.px, cornerRadius := 3f, borderWidth := 1f, borderColor := Color.rgb(0x6a6a98), backgroundColor := Color.rgb(0x1c1f40),
    text(name, fontSize := 11f)
  )

/** 載せると出る説明。1 度に 1 つだけ。 */
final class Hints:
  import Look.*
  private final case class Hint(title: String, body: String, x: Float, y: Float, h: Float) derives CanEqual
  private val shown = Var(Option.empty[Hint])

  /** この要素に説明を付ける。words は載せたときに作る。 */
  def on(words: => (String, String)): Mod[NodeKind] =
    var at   = Vec2.zero
    var size = Vec2.zero
    def hide(): Unit = shown.set(None)
    style(
      onLayout --> { e =>
        at = e.pos
        size = e.size
      },
      onPointerEnter --> { _ =>
        val (title, body) = words
        shown.set(Some(Hint(title, body, at.x + size.x / 2f, at.y, size.y)))
      },
      onPointerLeave --> (_ => hide()), onRemoved(hide())
    )

  def view: Mod[NodeKind] =
    val area = Ui.surface
    layer(Layer.Tooltip)(switch(shown) {
      case None => box(display := Display.None)
      case Some(h) =>
        val w = area.now().x
        val low = h.y > area.now().y / 2f
        column(
          position := Position.Absolute, ghost, width := HintWidth.px, left := math.max(8f, math.min(w - HintWidth - 8f, h.x - HintWidth / 2f)).px,
          if low then bottom := (area.now().y - h.y + 8f).px else top := (h.y + h.h + 8f).px,
          padding := 10.px, gap := 3.px, cornerRadius := 6f, backgroundColor := Color.rgba(0x080a1af4), borderWidth := 1f, borderColor := Gold,
          text(h.title, fontSize := 14f, bold, textColor := Gold), text(h.body, fontSize := 13f, lineHeight := 19f)
        )
    })
  private inline val HintWidth = 236f
