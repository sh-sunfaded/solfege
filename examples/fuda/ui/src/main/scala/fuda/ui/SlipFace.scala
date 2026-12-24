package fuda.ui

import fuda.*
import solfege.ir.*
import solfege.ui.*

import Look.{*, given}

/** 札に書くダメージを決めるもの。 */
trait Might:
  /** もとが n のダメージ。 */
  def of(n: Int): Signal[Int]
  /** 守りと同じだけのダメージ。まだ決まらないなら None。 */
  def mirror: Option[Signal[Int]]
object Might:
  /** 戦いの外で見る札。書いてあるとおりの数字を出す。 */
  val plain: Might = new Might:
    def of(n: Int): Signal[Int] = Signal.const(n)
    def mirror: Option[Signal[Int]] = None
  /** 戦いの間の札。力や隙に合わせて数字が変わる。 */
  def fighting(power: Signal[Int], weak: Signal[Int], open: Signal[Int], guard: Signal[Int]): Might = new Might:
    def of(n: Int): Signal[Int] = Signal.combine(power, weak, open)((p, w, o) => Damage.of(n, p, w > 0, o > 0))
    def mirror: Option[Signal[Int]] = Some(Signal.combine(power.combineWith(guard)(_ + _), weak, open)((n, w, o) => Damage.of(n, 0, w > 0, o > 0)))

object SlipFace:
  inline val Width  = 140
  inline val Height = 196

  /** 札 1 枚の表。 */
  def apply(card: Card, might: Might): Element =
    val hue = suit(card.suit)
    box(
      width := Width.px, height := Height.px, flexShrink := 0f,
      picture("slips", 0f, 0f, Width, Height, full),
      picture("slips", Width, 0f, Width, Height, full, imageTint := hue),
      text(card.glyph, bold, fontSize := 54f, lineHeight := 74f, textColor := Sumi, position := Position.Absolute, left := 0.px, right := 0.px, top := 45.px, textAlign := TextAlign.Center),
      text(card.name, bold, fontSize := 13f, lineHeight := 18f, textColor := Sumi, position := Position.Absolute, left := 0.px, right := 0.px, top := 128.px, textAlign := TextAlign.Center),
      column(
        position := Position.Absolute, left := 6.px, right := 6.px, top := 149.px, height := 36.px, justifyContent := Justify.Center, alignItems := Align.Center,
        style(card.effects.flatMap(words(_, might)).map((before, n, after) => line(before, n, after))*)
      ),
      box(
        position := Position.Absolute, left := (-7).px, top := (-7).px, width := 32.px, height := 32.px, cornerRadius := 16f, justifyContent := Justify.Center, alignItems := Align.Center,
        backgroundColor := hue, borderWidth := 2f, borderColor := Gold, text(card.cost.toString, bold, fontSize := 17f, textColor := Paper)
      ),
      if card.once then
        box(position := Position.Absolute, right := 9.px, top := 10.px, paddingX := 5.px, cornerRadius := 3f, borderWidth := 1.5f, borderColor := Color.rgb(0xb0382a),
          text("使い切り", fontSize := 10f, lineHeight := 15f, bold, textColor := Color.rgb(0xb0382a)))
      else style[Props.BoxKind]()
    )

  /** 効き目の書き方。前の言葉・数・後の言葉。 */
  private def words(e: Effect, m: Might): List[(String, Element, String)] =
    def fixed(s: String): Element = number(TextFormat.of(s))
    e match
      case Effect.Hit(n, times) => List(("", damage(n, m.of(n)), if times > 1 then s"ダメージ × $times" else "ダメージ"))
      case Effect.Mirror =>
        val same = ("", text("守りと同じだけ", fontSize := 12f, lineHeight := 17f, textColor := Sumi), "")
        List(same, m.mirror.fold(("ダメージ", box(), ""))(now => ("", damage(0, now), "ダメージ")))
      case Effect.Guard(n)      => List(("守り", fixed(s"$n"), ""))
      case Effect.Heal(n)       => List(("体力", fixed(s"+$n"), ""))
      case Effect.Draw(n)       => List(("札を", fixed(s"$n"), "枚引く"))
      case Effect.Breath(n)     => List(("気", fixed(s"+$n"), ""))
      case Effect.Power(n)      => List(("力", fixed(s"+$n"), ""))
      case Effect.Weaken(turns) => List(("弱り", fixed(s"$turns"), ""))
      case Effect.Expose(turns) => List(("隙", fixed(s"$turns"), ""))
      case Effect.Curse(n)      => List(("祟り", fixed(s"$n"), ""))

  private def line(before: String, n: Element, after: String): Element =
    def word(s: String): Element = text(s, fontSize := 12f, lineHeight := 17f, textColor := Sumi)
    row(alignItems := Align.Baseline, gap := 3.px, style((if before.isEmpty then Nil else List(word(before)))*), n, style((if after.isEmpty then Nil else List(word(after)))*))
  private def number(s: TextFormat, mods: Mod[Props.TextKind]*): Element = text(s, bold, fontSize := 15f, lineHeight := 17f, textColor := Sumi, style(mods*))
  /** もとより増えていれば緑、減っていれば朱で書く。 */
  private def damage(base: Int, now: Signal[Int]): Element =
    number(fmt"$now", textColor <-- now.map(d => if base == 0 || d == base then Sumi else if d > base then Color.rgb(0x1f7a34) else Color.rgb(0xc03020)))

  /** 札に出てくる言葉の説明。 */
  def glossary(card: Card): (String, String) =
    val notes = card.effects.collect {
      case Effect.Weaken(_) => "弱り: 妖の与えるダメージが 3/4 になる。"
      case Effect.Expose(_) => "隙: 妖の受けるダメージが 1.5 倍になる。"
      case Effect.Curse(_)  => "祟り: 妖の番のはじめに、残りの数だけダメージ。1 ずつ弱まる。"
      case Effect.Power(_)  => "力: この戦いの間、与えるダメージが 1 回ごとに増える。"
    } ++ (if card.once then List("使い切り: この戦いの間は戻ってこない。") else Nil)
    (card.name, notes.mkString(" "))
