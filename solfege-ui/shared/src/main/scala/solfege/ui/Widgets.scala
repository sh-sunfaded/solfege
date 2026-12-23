package solfege.ui

import solfege.ir.*
import solfege.ir.Props.BoxKind

/** 基本ウィジェットの見た目。`given Theme = Theme.dark.copy(accent = …)` を使う場所に置けば、そこから先が変わる。 */
final case class Theme(
    /** 窓の地。 */
    panel: Color,
    /** 押せるものの地。順に、ふだん・載せたとき・押しているとき・使えないとき。 */
    face: Color, over: Color, down: Color, off: Color,
    /** 枠と溝。 */
    line: Color,
    /** 選んだものと、値の分だけ塗る所。 */
    accent: Color,
    /** 文字とつまみ。順に、ふだん・使えないとき。 */
    ink: Color, faint: Color,
    fontSize: Float, font: Option[FontRef], radius: Float,
    /** 色が移り変わる時間。 */
    motionMs: Int)

object Theme:
  given dark: Theme = Theme(
    panel = Color.rgb(0x2c3444), face = Color.rgb(0x3c4a64), over = Color.rgb(0x5474b0), down = Color.rgb(0x28324a), off = Color.rgb(0x323a4a),
    line = Color.rgb(0x50607c), accent = Color.rgb(0x3c9c70), ink = Color.White, faint = Color.rgb(0x8890a0),
    fontSize = 16f, font = None, radius = 6f, motionMs = 120
  )

/** ウィジェットが見せて、変える値。`Var` はそのまま渡せる。ゲームが持つ値なら、変えたいことの届け先を添える。
  *
  * ゲームが持つ値の表示は、ゲームが topic を変えてから変わる (ゲームが認めなければ変わらない)。
  * 例: `slider(Editable(volume.map(_ / 100f), v => setVolume.emit((v * 100f).toInt)), 0f, 1f, 0.05f)`
  */
into final class Editable[A](val value: Signal[A], val change: Observer[A])
object Editable:
  given ofVar[A]: Conversion[Var[A], Editable[A]] = v => Editable(v, v.writer)

// どれも `box` の組み合わせで、host に専用の処理はない。後ろに並べた指定は、既定の見た目より優先する

/** 窓の地。中身を縦に並べる。 */
def panel(mods: Mod[BoxKind]*)(using t: Theme): Element =
  box(backgroundColor := t.panel, borderWidth := 1f, borderColor := t.line, cornerRadius := t.radius, padding := 16.px, gap := 12.px, style(mods*))

/** ボタン。押したことは `onClick` で受け、使えなくするのは `disabled`。 */
def button(label: String, mods: Mod[BoxKind]*)(using t: Theme): Element = button(TextFormat.of(label), mods*)
def button(label: TextFormat, mods: Mod[BoxKind]*)(using t: Theme): Element = button(caption(label), mods*)
/** 中身を自分で組み立てるボタン (アイコンなど)。 */
def button(content: Element, mods: Mod[BoxKind]*)(using t: Theme): Element =
  row(
    role := Role.Button, focusable := true, justifyContent := Justify.Center, alignItems := Align.Center, gap := 8.px, paddingX := 16.px, paddingY := 8.px,
    cornerRadius := t.radius, borderWidth := 1f, borderColor := t.line, faces(t), content, style(mods*)
  )

/** 入り切り。押すたびに、反対の値を届ける。 */
def checkbox(label: String, checked: Editable[Boolean], mods: Mod[BoxKind]*)(using t: Theme): Element =
  row(
    role := Role.Checkbox, focusable := true, alignItems := Align.Center, gap := 8.px,
    onClick --> (_ => checked.change.onNext(!checked.value.now())),
    box(
      width := 20.px, height := 20.px, justifyContent := Justify.Center, alignItems := Align.Center,
      cornerRadius := math.min(4f, t.radius), borderWidth := 1f, borderColor := t.line, faces(t),
      box(
        width := 10.px, height := 10.px, cornerRadius := math.min(2f, t.radius), backgroundColor := t.accent, backgroundColor.disabled := t.faint,
        opacity <-- checked.value.map(on => if on then 1f else 0f), opacity.transition(t.motionMs)
      )
    ),
    caption(TextFormat.of(label)), style(mods*)
  )

/** min〜max から値を選ぶつまみ。値は min から step ごとで、max を超えない所まで (0 なら区切らない)。
  *
  * ドラッグと、フォーカスがあるときの左右キー・Home・End で変わる。上下キーと Tab はフォーカスの移動のまま。
  */
def slider(value: Editable[Float], min: Float, max: Float, step: Float, mods: Mod[BoxKind]*)(using t: Theme): Element =
  val span = max - min
  val last = if step > 0f then math.floor(span / step + 1e-3).toInt else 0
  /** 範囲に収めて、刻みに乗せる。数でない値は min にする。 */
  def fit(v: Float): Float =
    val x = if v > min then math.min(max, v) else min
    // math.round は JS を使うので、この wasm にはリンクできない
    if step > 0f then min + math.min(math.floor((x - min) / step + 0.5).toInt, last).toFloat * step else x
  val ratio = value.value.map(v => share((v - min) / span))
  def put(v: Float): Unit =
    val to = fit(v)
    if to != value.value.now() then value.change.onNext(to)
  def press(k: KeyCode): Unit =
    val by = if step > 0f then step else span / 20f
    put(k match
      case KeyCode.Left  => fit(value.value.now()) - by
      case KeyCode.Right => fit(value.value.now()) + by
      case KeyCode.Home  => min
      case _             => max)

  val self = NodeRef()
  var held = false
  // 溝の画面上の位置と幅
  var left0 = 0f
  var width0 = 0f
  def drag(x: Float): Unit = if width0 > Knob then put(min + (x - left0 - Knob / 2f) / (width0 - Knob) * span)
  def primary(i: PointerInfo): Boolean = i.button == PointerInfo.ButtonLeft
  box(
    role := Role.Slider, focusable := true, minWidth := 80.px, ref := self,
    onPointerDown.filter(e => primary(e.info)) --> { e =>
      held = true
      self.capturePointer() // 要素の外へ出ても追いかける
      drag(e.pos.x)
    },
    onPointerMove.filter(_ => held) --> (e => drag(e.pos.x)),
    onPointerUp.filter(e => primary(e.info)) --> (_ => held = false),
    onPointerCancel --> (_ => held = false),
    onKeyDown.filter(e => e.mods == Mods.none && SliderKeys(e.key)) --> (e => press(e.key)),
    box(
      height := Knob.px, justifyContent := Justify.Center,
      onLayout --> { e =>
        left0 = e.pos.x
        width0 = e.size.x
      },
      box(
        height := 6.px, cornerRadius := math.min(3f, t.radius), backgroundColor := t.line,
        box(width <-- ratio, height := 100.pct, cornerRadius := math.min(3f, t.radius), backgroundColor := t.accent, backgroundColor.disabled := t.faint)
      ),
      // つまみの左端が動く範囲
      box(
        position := Position.Absolute, top := 0.px, bottom := 0.px, left := 0.px, right := Knob.px,
        box(
          position := Position.Absolute, left <-- ratio, width := Knob.px, height := Knob.px,
          cornerRadius := (if t.radius > 0f then Knob / 2f else 0f), backgroundColor := t.ink, backgroundColor.disabled := t.faint
        )
      )
    ),
    style(mods*)
  )
/** 0〜1 を幅の割合に。範囲の外と、数でない値は端に寄せる。 */
private def share(r: Float): Dim = Dim.percent(if r > 0f then math.min(1f, r) * 100f else 0f)
private inline val Knob = 16f
private val SliderKeys = Set(KeyCode.Left, KeyCode.Right, KeyCode.Home, KeyCode.End)

/** 0〜1 の進み具合。 */
def progressBar(value: Signal[Float], mods: Mod[BoxKind]*)(using t: Theme): Element =
  box(
    role := Role.ProgressBar, height := 8.px, cornerRadius := math.min(4f, t.radius), backgroundColor := t.line,
    box(
      width <-- value.map(share), height := 100.pct,
      cornerRadius := math.min(4f, t.radius), backgroundColor := t.accent
    ),
    style(mods*)
  )

/** 見出しの並び。選んだものの番号を届ける。中身は `switch(選んだ番号)(…)` で切り替える。 */
def tabBar(selected: Editable[Int], labels: Seq[String], mods: Mod[BoxKind]*)(using t: Theme): Element =
  row(
    gap := 4.px,
    style(labels.zipWithIndex.map { (label, i) =>
      val on = selected.value.map(_ == i)
      box(
        role := Role.Tab, focusable := true, paddingX := 16.px, paddingY := 8.px, cornerRadius := t.radius,
        faces(t), backgroundColor <-- on.map(o => if o then t.accent else t.face), backgroundColor.hover <-- on.map(o => if o then t.accent else t.over),
        onClick --> (_ => if !on.now() then selected.change.onNext(i)), caption(TextFormat.of(label))
      )
    }*),
    style(mods*)
  )

/** 手前の層の中央に出す窓。開いている間は、後ろの画面もゲームも操作を受けない。Esc で閉じる。中身は開くたびに作る。 */
def dialog(open: Editable[Boolean])(content: => Element): Mod[NodeKind] =
  layer(Layer.Popup)(when(open.value)(box(
    role := Role.Dialog, modal := true, position := Position.Absolute, inset := 0.px,
    justifyContent := Justify.Center, alignItems := Align.Center, backgroundColor := Color.rgba(0x00000099),
    onCancel --> (_ => open.change.onNext(false)), content
  )))

/** 押せるものの地。切り替えも移り変わりも host が行う。 */
private def faces(t: Theme): Mod[BoxKind] = style(
  backgroundColor := t.face, backgroundColor.hover := t.over, backgroundColor.active := t.down, backgroundColor.disabled := t.off,
  backgroundColor.transition(t.motionMs)
)
private def caption(label: TextFormat)(using t: Theme): Element =
  // 入りきらないときは、はみ出さずに折り返す
  text(label, flexShrink := 1f, fontSize := t.fontSize, textColor := t.ink, textColor.disabled := t.faint, style(t.font.map(font := _).toList*))
