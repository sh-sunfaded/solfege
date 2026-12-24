package fuda.ui

import fuda.{Cards, Contract, Foes, Journey}
import solfege.ir.*
import solfege.ui.*

import Look.{*, given}

/** 札の置き場を見せる窓。 */
object Piles:
  private val Names = Vector("持ち札", "山札", "捨て札")

  /** open は、見せている置き場の番号。閉じていれば -1。 */
  def dialog(d: Desk, open: Var[Int]): Mod[NodeKind] =
    solfege.ui.dialog(Editable(open.map(_ >= 0), on => if !on then open.set(-1)))(frame(
      row(
        justifyContent := Justify.SpaceBetween, alignItems := Align.Center,
        tabBar(Editable(open, i => open.set(i)), Names), button("閉じる", onClick --> (_ => open.set(-1)))
      ),
      switch(open) { i =>
        val all = d.piles.now()
        val cards = if i == 1 then all.pile else if i == 2 then all.used else all.deck
        if cards.isEmpty then box(flex := 1f, justifyContent := Justify.Center, alignItems := Align.Center, text("ここには 1 枚もない", textColor := Faint))
        else shelf(cards, d.hints)
      }
    ))

  /** すべての札。 */
  def catalogue(d: Desk, open: Var[Boolean]): Mod[NodeKind] =
    solfege.ui.dialog(open)(frame(
      row(justifyContent := Justify.SpaceBetween, alignItems := Align.Center, text("札の一覧", fontSize := 22f, bold), button("閉じる", onClick --> (_ => open.set(false)))),
      shelf(Cards.all.indices, d.hints)
    ))

  private def frame(mods: Mod[Props.BoxKind]*): Element = panel(width := 90.pct, maxWidth := 844.px, height := 84.pct, style(mods*))

  /** 札を並べた棚。入りきらない分は、スクロールで見る。 */
  private def shelf(cards: Seq[Int], hints: Hints): Element =
    box(
      flex := 1f, scrollAxis := ScrollAxis.Vertical, overflow := Overflow.Hidden, focusable := true, cornerRadius := 6f, backgroundColor := Color.rgba(0x05060f80),
      row(
        flexWrap := Wrap.Wrap, gap := 18.px, padding := 18.px,
        style(cards.map { c =>
          val card  = Cards.all(c)
          val notes = SlipFace.glossary(card)
          box(if notes._2.isEmpty then style[Props.BoxKind]() else hints.on(notes), SlipFace(card, Might.plain))
        }*)
      )
    )

/** 題名・褒美・旅の終わり・休みの画面。 */
final class Screens(d: Desk):
  // ---- 題名 ----
  def title: Element =
    val cards = Var(false)
    val rules = Var(false)
    column(
      full, justifyContent := Justify.Center, alignItems := Align.Center, gap := 26.px, backgroundColor := Color.rgba(0x05060f58),
      row(gap := 18.px, style(Seq("祓", "い", "札").zipWithIndex.map((g, i) => plate(g, i))*)),
      text("月夜の参道に出る五つの妖を、札ではらって朝を迎える", fontSize := 17f, textColor := Paper),
      column(
        width := 240.px, gap := 10.px,
        button("旅に出る", main, onClick --> (_ => Contract.start.emit(()))),
        button("遊び方", onClick --> (_ => rules.set(true))),
        button("札の一覧", onClick --> (_ => cards.set(true))),
        button("終わる", onClick --> (_ => Contract.quit.emit(())))
      ),
      Piles.catalogue(d, cards), help(rules)
    )
  /** 題名の 1 字を書いた札。順に降りてくる。 */
  private def plate(glyph: String, i: Int): Element =
    val age = Var(-0.14f * i)
    Ticker.frames.foreach(dt => if age.now() < 1f then age.set(math.min(1f, age.now() + dt.toFloat * 1.6f)))
    def eased(a: Float): Float =
      val u = 1f - math.max(0f, a)
      1f - u * u * u
    box(
      width := SlipFace.Width.px, height := SlipFace.Height.px, top <-- age.map(a => (-40f * (1f - eased(a))).px), opacity <-- age.map(a => math.max(0f, math.min(1f, a * 2f))),
      justifyContent := Justify.Center, alignItems := Align.Center,
      picture("slips", 0f, 0f, SlipFace.Width, SlipFace.Height, full),
      text(glyph, bold, fontSize := 104f, lineHeight := 130f, textColor := Color.rgb(0x9c2a1e))
    )

  private def help(open: Var[Boolean]): Mod[NodeKind] =
    def rule(s: String): Element = row(gap := 10.px, text("・", textColor := Gold), text(s, fontSize := 15f, lineHeight := 23f, flex := 1f))
    dialog(open)(panel(
      width := 90.pct, maxWidth := 712.px, gap := 10.px, padding := 24.px,
      text("遊び方", fontSize := 24f, bold, marginBottom := 4.px),
      rule("札を押すと、左上の数だけ気を使って、効き目が出る。気は番のはじめに 3 に戻る。"),
      rule("妖が次にすることは、いつも横に見えている。攻めが来るなら、守りで受ける。"),
      rule("番を終えると、残った手札は捨て札へ行く。山札が尽きたら、混ぜて山札に戻す。"),
      rule("妖をはらうたびに、札を 1 枚もらうか、休んで体力を戻す。五つの妖をはらえば夜が明ける。"),
      row(
        gap := 18.px, marginY := 6.px, flexWrap := Wrap.Wrap,
        style(Seq("1〜8" -> "札を使う", "E" -> "番を終える", "Esc" -> "休む", "Tab・矢印・Enter" -> "選んで決める").map((k, what) =>
          row(gap := 6.px, alignItems := Align.Center, keycap(k), text(what, fontSize := 13f)))*)
      ),
      button("閉じる", onClick --> (_ => open.set(false)))
    ))

  // ---- 褒美 ----
  def reward: Element = column(
    full, justifyContent := Justify.Center, alignItems := Align.Center, gap := 24.px, backgroundColor := Color.rgba(0x05060f90),
    column(
      alignItems := Align.Center, gap := 6.px,
      text(d.stage.map(i => s"${Foes.road(i).name}をはらった"), fontSize := 30f, bold),
      text("札を 1 枚もらうか、休んで先へ進む", fontSize := 16f, textColor := Faint)
    ),
    row(gap := 34.px, paddingTop := 20.px, minHeight := 336.px, alignItems := Align.Start, children <-- Contract.offer.signal.map(_.zipWithIndex).split(_._2)((i, c) => gift(i, c.now()._1))),
    button(fmt"休む (体力 +${Journey.Rest})", width := 240.px, onClick --> (_ => Contract.choose.emit(-1))),
    text(fmt"いまの体力 ${d.myHp} / ${Journey.MaxHp}", fontSize := 14f, textColor := Faint)
  )
  private def gift(i: Int, c: Int): Element =
    val card  = Cards.all(c)
    val notes = SlipFace.glossary(card)
    column(
      width := 176.px, gap := 12.px, paddingY := 18.px, alignItems := Align.Center, cornerRadius := 12f, role := Role.Button, focusable := true,
      backgroundColor := Color.rgba(0x14163400), backgroundColor.hover := Color.rgba(0x3c427cd0), backgroundColor.active := Color.rgb(0x1c1f40), backgroundColor.transition(140),
      borderWidth := 2f, borderColor := Color.Transparent, borderColor.hover := Gold, borderColor.transition(140),
      onClick --> (_ => Contract.choose.emit(i)),
      SlipFace(card, Might.plain),
      // 言葉の説明は、選ぶ前にいつも読めるようにする
      if notes._2.isEmpty then style[Props.BoxKind]() else text(notes._2, fontSize := 12f, lineHeight := 18f, textColor := Faint, paddingX := 8.px)
    )

  // ---- 旅の終わり ----
  def ending(won: Boolean): Element =
    def fact(name: String, value: TextFormat): Element =
      row(justifyContent := Justify.SpaceBetween, alignItems := Align.Baseline, text(name, fontSize := 15f, textColor := Faint), text(value, fontSize := 20f, bold))
    column(
      // 夜が明けたときは、朝日が見えるように下へ寄せる
      full, justifyContent := (if won then Justify.End else Justify.Center), alignItems := Align.Center, padding := 18.px,
      backgroundColor := (if won then Color.Transparent else Color.rgba(0x05060fb0)),
      panel(
        width := 400.px, padding := 26.px, gap := 14.px, borderColor := (if won then Gold else Red),
        text(if won then "夜が明けた" else "力尽きた", fontSize := 38f, bold, textAlign := TextAlign.Center, textColor := (if won then Gold else Red)),
        text(
          if won then "五つの妖はみな去り、参道に朝の光がさす。" else s"${Foes.road(d.stage.now()).name}に敗れた。月はまだ高い。",
          fontSize := 15f, lineHeight := 23f, textAlign := TextAlign.Center
        ),
        fact("はらった妖", if won then fmt"${Foes.road.size}" else fmt"${d.stage}"), fact("使った番", fmt"${d.turns}"), fact("持ち札", fmt"${d.piles.map(_.deck.size)}"),
        row(
          gap := 10.px, marginTop := 6.px,
          button("もう一度", main, flex := 1f, onClick --> (_ => Contract.start.emit(()))), button("題名へ戻る", flex := 1f, onClick --> (_ => Contract.toTitle.emit(())))
        )
      )
    )

  // ---- ひと休み ----
  def paused: Mod[NodeKind] = dialog(Editable(d.paused, on => if !on then Contract.pause.emit(false)))(menu)
  private def menu: Element =
    val first = NodeRef()
    val e = panel(
      width := 320.px, gap := 10.px, padding := 24.px,
      text("ひと休み", fontSize := 24f, bold, textAlign := TextAlign.Center, marginBottom := 6.px),
      button("続ける", ref := first, main, onClick --> (_ => Contract.pause.emit(false))),
      button("題名へ戻る", onClick --> (_ => Contract.toTitle.emit(()))),
      button("終わる", onClick --> (_ => Contract.quit.emit(())))
    )
    // キーボードだけでも、Enter ですぐに戻れるようにする
    first.focus()
    e
