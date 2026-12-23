package solfege.i6.ui

import solfege.i6.Contract
import solfege.i6.Contract.*
import solfege.ir.*
import solfege.ui.*

/** 見本のゲーム「灯守」の画面。場面も値もゲームが持ち、ここは見せることと、したいことを届けることだけをする。 */
object Main extends SolfegeApp:
  private val Amber = Color.rgb(0xf2a541)
  private val Ember = Color.rgb(0xe8663a)
  private val Blood = Color.rgb(0xd84a4a)
  private val Leaf  = Color.rgb(0x7fc06a)
  private val Paper = Color.rgb(0xf6ecd8)
  private val Faint = Color.rgb(0xa39c8f)
  private val Key   = Color.rgb(0x2b3340)

  private given Theme = Theme.dark.copy(
    panel = Color.rgba(0x141a22f0), face = Color.rgb(0x2a3442), over = Color.rgb(0x44546c), down = Color.rgb(0x1c232e), off = Color.rgb(0x20262f),
    line = Color.rgb(0x465264), accent = Amber, ink = Paper, faint = Faint
  )

  private def full: Mod[NodeKind] = style(position := Position.Absolute, inset := 0.px)
  private def bold: Mod[Props.TextKind] = style(Ui.font("bold").map(font := _).toList*)

  def view(): Element =
    val m = Contract.mode.int(0)
    def at(which: Mode*): Signal[Boolean] = m.map(v => which.exists(_.ordinal == v))
    box(
      width := 100.pct, height := 100.pct,
      when(at(Mode.Playing, Mode.Talking, Mode.Paused, Mode.Over, Mode.Dawn))(hud()),
      layer(Layer.Popup)(
        when(at(Mode.Title))(title()),
        when(at(Mode.Talking))(conversation()),
        when(at(Mode.Over, Mode.Dawn))(result(at(Mode.Dawn)))
      ),
      dialog(Editable(at(Mode.Paused), open => if !open then resume.emit(())))(paused())
    )

  // ---- 遊んでいる間 ----
  private def hud(): Element =
    val near = status.int(Status.Near)
    box(
      full,
      // 札と数字は、上にあってもゲームのクリックを受けない
      box(full, pointerEvents := PointerEvents.None, style((0 until Tags).map(tag(_, near))*), style((0 until Hits).map(number)*)),
      vitals(), clock(), log(), skills()
    )

  /** 頭の上の札。名前と体力の棒の位置は、毎フレーム変わる。 */
  private def tag(i: Int, near: Signal[Int]): Element =
    val name = tags.int(i * 4)
    column(
      position := Position.Absolute, width := 96.px, marginLeft := (-48).px, alignItems := Align.Center, gap := 2.px,
      left <-- tags.int(i * 4 + 1).map(_.px), top <-- tags.int(i * 4 + 2).map(_.px),
      display <-- name.map(n => if n == 0 then Display.None else Display.Flex),
      text(name.map(n => if n > 0 && n < Names.size then Names(n) else ""), fontSize := 12f, textColor <-- name.map(n => if n >= 4 then Leaf else Paper)),
      box(
        width := 44.px, height := 5.px, cornerRadius := 2f, backgroundColor := Color.rgba(0x000000b0), padding := 1.px,
        display <-- name.map(n => if n >= 4 then Display.None else Display.Flex),
        box(height := 100.pct, cornerRadius := 1f, backgroundColor := Blood, width <-- tags.int(i * 4 + 3).map(_.pct))
      ),
      // 話せる相手だけに、名前の上に出る
      when(near.combineWith(name)((a, b) => a != 0 && a == b))(
        row(position := Position.Absolute, bottom := 100.pct, gap := 4.px, alignItems := Align.Center, key("E"), text("話す", fontSize := 12f))
      )
    )

  /** 当たった所の数字。 */
  private def number(i: Int): Element =
    val n = hits.int(i * 4)
    text(
      fmt"${n.map(v => if v < 0 then -v else v)}", bold,
      position := Position.Absolute, width := 60.px, marginLeft := (-30).px, textAlign := TextAlign.Center,
      left <-- hits.int(i * 4 + 1).map(_.px), top <-- hits.int(i * 4 + 2).map(_.px), opacity <-- hits.int(i * 4 + 3).map(_ / 100f),
      display <-- n.map(v => if v == 0 then Display.None else Display.Flex),
      fontSize <-- n.map(v => if v >= 20 || v <= -10 then 24f else 16f), textColor <-- n.map(v => if v < 0 then Blood else if v >= 20 then Amber else Paper)
    )

  private def key(name: String): Element =
    box(paddingX := 6.px, paddingY := 1.px, cornerRadius := 3f, borderWidth := 1f, borderColor := Color.rgb(0x5a6678), backgroundColor := Key, text(name, fontSize := 11f))

  private def gauge(ratio: Signal[Float], color: Mod[Props.BoxKind], tall: Int): Element =
    box(
      height := tall.px, padding := 2.px, cornerRadius := 4f, backgroundColor := Color.rgba(0x000000a0), borderWidth := 1f, borderColor := Color.rgb(0x465264),
      box(height := 100.pct, cornerRadius := 2f, color, width <-- ratio.map(r => (r * 100f).pct))
    )

  private def vitals(): Element =
    val hp   = status.int(Status.Hp)
    val max  = status.int(Status.MaxHp)
    val fire = status.int(Status.Fire)
    panel(
      position := Position.Absolute, left := 16.px, top := 16.px, width := 232.px, padding := 12.px, gap := 6.px,
      row(justifyContent := Justify.SpaceBetween, alignItems := Align.Baseline, text("守り手", fontSize := 14f, bold), text(fmt"HP $hp / $max", fontSize := 13f)),
      gauge(hp.combineWith(max)((h, m) => if m > 0 then h.toFloat / m else 0f), backgroundColor <-- hp.map(h => if h <= 30 then Blood else Leaf), 14),
      row(justifyContent := Justify.SpaceBetween, alignItems := Align.Baseline, text("かがり火", fontSize := 14f, bold), text(fmt"$fire%", fontSize := 13f)),
      gauge(fire.map(_ / 100f), backgroundColor <-- fire.map(f => if f <= 30 then Ember else Amber), 10)
    )

  private def clock(): Element =
    val rest = status.int(Status.Left)
    column(
      position := Position.Absolute, top := 14.px, left := 260.px, right := 260.px, alignItems := Align.Center, gap := 0.px,
      text("夜明けまで", fontSize := 12f, textColor := Faint),
      // 1:05 のように、秒は 2 桁にそろえる
      row(alignItems := Align.Baseline, text(fmt"${rest.map(_ / 60)}:${rest.map(_ % 60 / 10)}${rest.map(_ % 10)}", fontSize := 32f, bold)),
      text(fmt"${status.int(Status.Score).grouped} 点", fontSize := 15f, textColor := Amber)
    )

  private def log(): Element = column(
    position := Position.Absolute, left := 16.px, bottom := 16.px, width := 300.px, gap := 4.px, alignItems := Align.Start,
    children <-- notices.signal.split(_.id)((_, n) => box(
      paddingX := 10.px, paddingY := 4.px, cornerRadius := 4f, backgroundColor := Color.rgba(0x0c1016b0), text(n.map(_.text), fontSize := 13f)
    ))
  )

  private def skills(): Element =
    val potions = status.int(Status.Potions)
    val charge  = status.int(Status.Flare)
    row(
      position := Position.Absolute, bottom := 16.px, right := 16.px, gap := 10.px,
      skill("1", "薬", fmt"× $potions", potions.map(n => if n > 0 then 1f else 0f), potions.map(_ == 0), potion),
      skill("Space", "はらい火", fmt"$charge%", charge.map(_ / 100f), charge.map(_ < 100), flare)
    )
  private def skill(shortcut: String, name: String, state: TextFormat, ready: Signal[Float], off: Signal[Boolean], use: AppEvent[Unit]): Element =
    button(
      column(
        width := 100.px, gap := 5.px,
        row(justifyContent := Justify.SpaceBetween, alignItems := Align.Center, key(shortcut), text(state, fontSize := 13f)),
        text(name, fontSize := 15f, bold, textColor.disabled := Faint),
        progressBar(ready, height := 4.px)
      ),
      // 遊んでいる間の Tab と Space は、ゲームのもの
      focusable := false, paddingX := 12.px, disabled <-- off, onClick --> (_ => use.emit(()))
    )

  // ---- 題名 ----
  /** 場面いっぱいの板。開いている間は、操作をすべて受ける。 */
  private def screen(shade: Color, mods: Mod[Props.BoxKind]*): Element = column(full, modal := true, backgroundColor := shade, style(mods*))

  private def title(): Element =
    val tuning = Var(false)
    screen(
      Color.rgba(0x060a0e58), alignItems := Align.Start, justifyContent := Justify.Center, gap := 28.px, paddingLeft := 9.pct,
      column(
        gap := 6.px,
        text("灯守", fontSize := 92f, bold, letterSpacing := 14f, textColor := Paper),
        text("影の森で、かがり火を朝まで守る", fontSize := 18f, textColor := Amber)
      ),
      when(tuning)(panel(width := 400.px, settings(tuning))).otherwise(column(
        width := 220.px, gap := 10.px,
        button("はじめる", backgroundColor := Color.rgb(0x8a5a1e), backgroundColor.hover := Color.rgb(0xb0762a), onClick --> (_ => start.emit(()))),
        button("設定", onClick --> (_ => tuning.set(true))),
        button("終わる", onClick --> (_ => quit.emit(())))
      )),
      row(
        position := Position.Absolute, bottom := 20.px, left := 0.px, right := 0.px, justifyContent := Justify.Center, gap := 20.px,
        style(Seq("WASD" -> "歩く", "クリック" -> "灯の玉", "Space" -> "はらい火", "1" -> "薬", "E" -> "話す", "Esc" -> "休む").map((k, what) =>
          row(gap := 6.px, alignItems := Align.Center, key(k), text(what, fontSize := 13f))
        )*)
      )
    )

  // ---- 休む・設定 ----
  private def paused(): Element =
    val tuning = Var(false)
    panel(
      width := 400.px, maxWidth := 90.pct,
      when(tuning)(settings(tuning)).otherwise(menu(tuning))
    )
  private def menu(tuning: Var[Boolean]): Element =
    val first = NodeRef()
    val e = column(
      gap := 10.px,
      text("ひと休み", fontSize := 24f, bold, textAlign := TextAlign.Center, marginBottom := 6.px),
      button("続ける", ref := first, onClick --> (_ => resume.emit(()))),
      button("設定", onClick --> (_ => tuning.set(true))),
      button("題名へ戻る", onClick --> (_ => toTitle.emit(()))),
      button("終わる", onClick --> (_ => quit.emit(())))
    )
    // キーボードだけでも、Enter ですぐに戻れるようにする
    first.focus()
    e

  private def settings(open: Var[Boolean]): Element =
    val light = options.int(Options.Light)
    val crowd = options.int(Options.Crowd)
    def number(which: Int): Editable[Float]  = Editable(options.int(which).map(_.toFloat), v => setOption.emit((which, (v + 0.5f).toInt)))
    def toggle(which: Int): Editable[Boolean] = Editable(options.bool(which), on => setOption.emit((which, if on then 1 else 0)))
    column(
      gap := 14.px, onCancel --> (_ => open.set(false)),
      text("設定", fontSize := 22f, bold),
      line("明るさ", slider(number(Options.Light), 50f, 150f, 10f, flexGrow := 1f), text(fmt"$light%", fontSize := 15f, width := 56.px, textAlign := TextAlign.End)),
      line("影の多さ", slider(number(Options.Crowd), 1f, 3f, 1f, flexGrow := 1f),
        text(crowd.map(c => if c <= 1 then "少ない" else if c == 2 then "ふつう" else "多い"), fontSize := 15f, width := 56.px, textAlign := TextAlign.End)),
      checkbox("当たったときに画面を揺らす", toggle(Options.Shake)),
      checkbox("当たった数字を出す", toggle(Options.Numbers)),
      button("戻る", onClick --> (_ => open.set(false)))
    )
  private def line(name: String, control: Element, value: Element): Element =
    row(alignItems := Align.Center, gap := 12.px, text(name, width := 72.px, fontSize := 15f), control, value)

  // ---- 話 ----
  private def conversation(): Element = screen(
    Color.rgba(0x06090c50), justifyContent := Justify.End, alignItems := Align.Center, paddingX := 24.px, paddingBottom := 28.px,
    onCancel --> (_ => answer.emit(-1)),
    switch(talk.signal) { t =>
      panel(
        width := 100.pct, maxWidth := 680.px, gap := 10.px, borderColor := Amber,
        text(t.name, fontSize := 16f, bold, textColor := Amber),
        text(Signal.const(t.body), fontSize := 18f, lineHeight := 29f, minHeight := 58.px),
        row(
          justifyContent := Justify.End, flexWrap := Wrap.Wrap, gap := 8.px,
          style((if t.answers.isEmpty then Vector("次へ") else t.answers).zipWithIndex.map((a, i) => button(a, onClick --> (_ => answer.emit(i))))*)
        )
      )
    }
  )

  // ---- 終わり ----
  private def result(won: Signal[Boolean]): Element =
    def fact(name: String, value: TextFormat): Element =
      row(justifyContent := Justify.SpaceBetween, alignItems := Align.Baseline, text(name, fontSize := 15f, textColor := Faint), text(value, fontSize := 20f, bold))
    screen(
      Color.rgba(0x06090ca0), justifyContent := Justify.Center, alignItems := Align.Center, onCancel --> (_ => toTitle.emit(())),
      panel(
        width := 380.px, gap := 14.px, padding := 24.px,
        text(won.map(w => if w then "夜が明けた" else "灯が消えた"), fontSize := 36f, bold, textAlign := TextAlign.Center, textColor <-- won.map(w => if w then Amber else Blood)),
        text(won.map(w => if w then "かがり火を守りきった。森に朝の光がもどる。" else "森は、また影のものになった。"), fontSize := 15f, textAlign := TextAlign.Center),
        fact("得点", fmt"${status.int(Status.Score).grouped}"),
        fact("はらった影", fmt"${status.int(Status.Slain)}"),
        row(gap := 10.px, marginTop := 4.px, button("もう一度", flex := 1f, onClick --> (_ => start.emit(()))), button("題名へ戻る", flex := 1f, onClick --> (_ => toTitle.emit(()))))
      )
    )
