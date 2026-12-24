package fuda.ui

import fuda.{Battle, Cards, Contract, Damage, Foes, Journey, Move}
import fuda.Contract.{Away, Phase, Pop, Slip}
import solfege.ir.*
import solfege.ui.*

import Look.{*, given}

/** 戦いの画面。 */
final class Field(d: Desk):
  import Field.*
  import d.hints

  /** 載せている札。なければ -1。 */
  private val hot = Var(-1)
  /** 見せている札の置き場。閉じていれば -1。 */
  private val looking = Var(-1)
  private val slips = Contract.hand.signal
  /** 手札の枚数。手を離れたものは数えない。 */
  private val held = slips.map(_.count(_.place >= 0))
  /** 気が足りないことを知らせる残り時間 (秒)。 */
  private val warn = Var(0f)
  Ticker.frames.foreach(dt => if warn.now() > 0f then warn.set(math.max(0f, warn.now() - dt.toFloat)))

  def view: Element = box(
    full,
    foe(), omen(), standing(), journey(), corner(), mine(), actions(),
    // 札は、ほかのものより手前に出す
    box(full, children <-- slips.split(_.uid)((uid, s) => slip(uid, s))),
    children <-- Contract.pops.signal.split(_.id)((_, p) => pop(p.now())),
    lack(), banner(),
    // 打たれたとき、画面のふちが赤くなる
    box(full, ghost, borderWidth := 14f, borderColor := Color.rgb(0xc02a20), opacity <-- d.myJolt.map(_ / 130f)),
    Piles.dialog(d, looking)
  )

  // ---- 妖 ----
  private def foe(): Element =
    val breathing = Ticker.elapsed.map(t => swing(t.toFloat / 4.2f) * 5f)
    // 打たれると左右に震え、打つときは前に出る
    val shake = d.foeJolt.map(j => if j % 16 < 8 then j * 0.14f else j * -0.14f)
    val lunge = d.myJolt.map(_ * 0.3f)
    picture(
      "foes", 0f, 0f, FoeSize, FoeSize, position := Position.Absolute, ghost,
      imageSrcPos <-- d.stage.map(i => Vec2.of(i * FoeSize, 0f)),
      width <-- d.zoom.map(k => (k * FoeShown).px), height <-- d.zoom.map(k => (k * FoeShown).px),
      left <-- d.across(640f - FoeShown / 2f).combineWith(shake)((x, s) => (x + s).px),
      top <-- Signal.combine(d.down(468f - FoeShown), breathing, lunge)((y, b, l) => (y + b + l).px),
      opacity <-- d.foeShown.map(_ / 100f),
      imageTint <-- d.foeJolt.map(j => Color.of(255, 255 - j * 3 / 2, 255 - j * 3 / 2))
    )

  /** 妖の名前と体力。 */
  private def standing(): Element =
    val max = d.stage.map(i => Foes.road(i).hp)
    column(
      position := Position.Absolute, top := 10.px, left := 0.px, right := 0.px, alignItems := Align.Center, gap := 4.px, opacity <-- d.foeShown.map(_ / 100f),
      row(alignItems := Align.Baseline, gap := 12.px, text(d.stage.map(i => Foes.road(i).name), fontSize := 20f, bold), text(fmt"${d.foeHp} / $max", fontSize := 14f, textColor := Faint)),
      gauge(d.foeHp, max, Color.rgb(0xd04a38), width := 380.px),
      row(
        gap := 6.px, minHeight := 24.px,
        badge("守り", Blue, d.foeGuard, n => s"受けるダメージを $n 減らす。妖の次の番になくなる。"),
        badge("力", Gold, d.foePower, n => s"与えるダメージが、1 回ごとに $n 増える。"),
        badge("弱り", Violet, d.foeWeak, n => s"与えるダメージが 3/4 になる。あと $n 番。"),
        badge("隙", Red, d.foeOpen, n => s"受けるダメージが 1.5 倍になる。あと $n 番。"),
        badge("祟り", Green, d.foeCurse, n => s"番のはじめに $n ダメージを受け、1 ずつ弱まる。守りでは防げない。")
      )
    )

  /** 妖の次の手。 */
  private def omen(): Element =
    def move: Move = Foes.road(d.stage.now()).moves(d.next.now())
    val seen = d.phase.map(p => if p == Phase.Mine.ordinal then 1f else 0f)
    // 妖か手が変わったら、書き直す。攻めの数字だけは、力や隙に合わせていつも変わる
    val turn = d.stage.combineWith(d.next)((s, n) => s * 100 + n)
    column(
      position := Position.Absolute, left <-- d.across(836f).map(_.px), top <-- d.down(250f).map(_.px), opacity <-- seen, opacity.transition(180),
      paddingX := 14.px, paddingY := 8.px, gap := 2.px, cornerRadius := 8f, backgroundColor := Dark, borderWidth := 1f, borderColor := Color.rgb(0x5a5a88),
      hints.on(move match
        case Move.Strike(_, times) => ("攻め", s"${d.threat.now()} ダメージ" + (if times > 1 then s"を $times 回。" else "。") + "守りで受けられる。")
        case Move.Brace(n)         => ("守り", s"守りを $n 固める。")
        case Move.Roar(n)          => ("力をためる", s"この戦いの間、攻めが 1 回ごとに $n 強くなる。")
        case Move.Hex(turns)       => ("呪い", s"$turns 番の間、こちらの与えるダメージが 3/4 になる。")
      ),
      text("次の手", fontSize := 11f, textColor := Faint),
      switch(turn)(_ => row(
        alignItems := Align.Center, gap := 8.px,
        style((move match
          case Move.Strike(_, times) => List(seal("攻", Red), text(if times > 1 then fmt"${d.threat} × $times" else fmt"${d.threat}", fontSize := 24f, bold))
          case Move.Brace(n)         => List(seal("守", Blue), text(n.toString, fontSize := 24f, bold))
          case Move.Roar(n)          => List(seal("力", Gold), text(s"+$n", fontSize := 24f, bold))
          case Move.Hex(turns)       => List(seal("呪", Violet), text(s"弱り $turns", fontSize := 18f, bold))
        )*)
      ))
    )
  private def seal(glyph: String, color: Color): Element = box(
    width := 30.px, height := 30.px, cornerRadius := 6f, backgroundColor := color, justifyContent := Justify.Center, alignItems := Align.Center,
    text(glyph, fontSize := 18f, bold, textColor := Color.rgb(0x15162e))
  )

  /** 効いているもの 1 つ。0 の間は出ない。 */
  private def badge(name: String, color: Color, n: Signal[Int], about: Int => String): Child = when(n.map(_ > 0))(row(
    alignItems := Align.Center, gap := 5.px, paddingX := 8.px, height := 24.px, cornerRadius := 12f, backgroundColor := Dark, borderWidth := 1f, borderColor := color,
    hints.on((name, about(n.now()))), text(name, fontSize := 12f, textColor := color), text(fmt"$n", fontSize := 14f, bold)
  ))

  // ---- 上のすみ ----
  /** いま何番目の妖か。 */
  private def journey(): Element = row(
    position := Position.Absolute, left := 16.px, top := 14.px, gap := 8.px, alignItems := Align.Center,
    style(Foes.road.indices.map { i =>
      val last = i == Foes.road.size - 1
      box(
        width := (if last then 20 else 14).px, height := (if last then 20 else 14).px, cornerRadius := (if last then 5f else 7f), borderWidth := 2f,
        borderColor <-- d.stage.map(s => if s == i then Red else if s > i then Gold else Color.rgb(0x5a5a88)),
        backgroundColor <-- d.stage.map(s => if s > i then Gold else if s == i then Color.rgb(0x7c281c) else Color.Transparent)
      )
    }*),
    text(fmt"${d.stage.map(_ + 1)} / ${Foes.road.size}", fontSize := 13f, textColor := Faint)
  )
  private def corner(): Element = row(
    position := Position.Absolute, right := 16.px, top := 12.px, gap := 8.px,
    button(fmt"持ち札 ${d.piles.map(_.deck.size)}", paddingY := 6.px, onClick --> (_ => looking.set(0))),
    button("休む", paddingY := 6.px, onClick --> (_ => Contract.pause.emit(true)))
  )

  // ---- 自分 ----
  private def mine(): Element = column(
    position := Position.Absolute, left := 16.px, bottom := 16.px, width := SideWidth.px, gap := 8.px,
    marginLeft <-- d.myJolt.map(j => (if j % 14 < 7 then j * 0.1f else j * -0.1f).px),
    row(
      gap := 6.px, flexWrap := Wrap.Wrap,
      badge("守り", Blue, d.myGuard, n => s"受けるダメージを $n 減らす。次の自分の番になくなる。"),
      badge("力", Gold, d.myPower, n => s"札のダメージが、1 回ごとに $n 増える。"),
      badge("弱り", Violet, d.myWeak, n => s"札のダメージが 3/4 になる。あと $n 番。")
    ),
    panel(
      padding := 12.px, gap := 6.px,
      row(justifyContent := Justify.SpaceBetween, alignItems := Align.Baseline, text("札師", fontSize := 15f, bold), text(fmt"${d.myHp} / ${Journey.MaxHp}", fontSize := 14f)),
      gauge(d.myHp, Signal.const(Journey.MaxHp), Color.rgb(0x5fae5c))
    ),
    stack("山札", d.piles.map(_.pile.size), 1)
  )

  private def actions(): Element = column(
    position := Position.Absolute, right := 16.px, bottom := 16.px, width := SideWidth.px, gap := 10.px,
    row(
      alignItems := Align.Center, gap := 12.px,
      box(
        width := 68.px, height := 68.px, cornerRadius := 34f, borderWidth := 3f, borderColor := Gold, justifyContent := Justify.Center, alignItems := Align.Center,
        backgroundColor <-- d.breath.map(n => if n > 0 then Color.rgb(0x2a4f8e) else Color.rgb(0x23243c)), backgroundColor.transition(200),
        hints.on(("気", "札を使うのに要る。左上の数だけ減り、番のはじめに 3 に戻る。")),
        text(fmt"${d.breath}", fontSize := 30f, lineHeight := 34f, bold), text("気", fontSize := 11f, lineHeight := 13f, textColor := Faint)
      ),
      stack("捨て札", d.piles.map(_.used.size), 2)
    ),
    button(
      row(gap := 10.px, alignItems := Align.Center, text("番を終える", fontSize := 17f, bold, textColor.disabled := Faint), keycap("E")),
      main, height := 48.px, disabled <-- !d.mine, onClick --> (_ => Contract.endTurn.emit(()))
    )
  )

  /** 札の束。押すと中身を見せる。 */
  private def stack(name: String, n: Signal[Int], tab: Int): Element = button(
    row(
      gap := 10.px, alignItems := Align.Center,
      picture("slips", SlipFace.Width * 2f, 0f, SlipFace.Width, SlipFace.Height, width := 30.px, height := 42.px),
      column(text(name, fontSize := 12f, textColor := Faint), text(fmt"$n", fontSize := 18f, lineHeight := 22f, bold))
    ),
    flexGrow := 1f, justifyContent := Justify.Start, paddingX := 10.px, paddingY := 6.px, onClick --> (_ => looking.set(tab))
  )

  // ---- 手札 ----
  /** 手札 1 枚。並びの位置を追いかけて動き、使われると飛んでいって消える。 */
  private def slip(uid: Int, s: Signal[Slip]): Element =
    val card  = Cards.all(s.now().card)
    val ready = d.mine.combineWith(d.breath)((on, have) => on && card.cost <= have)
    // 山札から出て、1 枚ずつ遅れて並ぶ
    val x    = Var(40f)
    val y    = Var(d.h.now() - 150f)
    val rise = Var(0f)
    val fade = Var(0f)
    var wait = math.max(0, s.now().place) * 0.06f
    Ticker.frames.foreach { dt =>
      val t = dt.toFloat
      if wait > 0f then wait -= t
      else
        val place = s.now().place
        near(x, goalX(place), t * (if place < 0 then 9f else 13f))
        near(y, goalY(place), t * (if place < 0 then 9f else 13f))
        near(rise, if place >= 0 && hot.now() == uid then 1f else 0f, t * 20f, 0.01f)
        near(fade, if place < 0 then 0f else 1f, t * (if place < 0 then 7f else 14f), 0.01f)
    }
    def leave(): Unit = if hot.now() == uid then hot.set(-1)
    val notes = SlipFace.glossary(card)
    box(
      if notes._2.isEmpty then style[Props.BoxKind]() else hints.on(notes),
      position := Position.Absolute, left <-- x.map(_.px), top <-- y.map(v => (v - Rise).px), width := SlipFace.Width.px, height := (SlipFace.Height + Rise).px,
      opacity <-- fade, role := Role.Button, focusable := true, pointerEvents <-- s.map(v => if v.place < 0 then PointerEvents.None else PointerEvents.Auto),
      onPointerEnter --> (_ => hot.set(uid)), onPointerLeave --> (_ => leave()), onRemoved(leave()),
      onFocus.filter(_.reason != FocusReason.Pointer) --> (_ => hot.set(uid)), onBlur --> (_ => leave()),
      onClick --> (_ => if ready.now() then Contract.play.emit(uid) else if d.mine.now() then warn.set(1.4f)),
      box(
        position := Position.Absolute, left := 0.px, top <-- rise.map(r => (Rise * (1f - r)).px), width := SlipFace.Width.px, height := SlipFace.Height.px,
        // 使える札は、ふちが光る
        box(position := Position.Absolute, inset := (-3).px, cornerRadius := 12f, borderWidth := 3f, borderColor := Gold, opacity <-- ready.map(r => if r then 0.95f else 0f), opacity.transition(160)),
        SlipFace(card, d.might),
        box(full, cornerRadius := 9f, backgroundColor := Color.rgba(0x0a0c2066), opacity <-- ready.map(r => if r then 0f else 1f), opacity.transition(160))
      )
    )

  /** 手札の間隔。枚数が増えると重ねる。 */
  private def spacing: Float =
    val n = held.now()
    if n <= 1 then 0f else math.min(SlipFace.Width + 12f, (d.w.now() - (SideWidth + 40f) * 2f - SlipFace.Width) / (n - 1))
  private def goalX(place: Int): Float =
    if place >= 0 then
      val step = spacing
      // 重なっているときは、載せた札が全部見えるように、左右へよける
      val over = hotPlace
      val room = if over < 0 || over == held.now() - 1 then 0f else math.max(0f, SlipFace.Width + 8f - step) / 2f
      d.w.now() / 2f - ((held.now() - 1) * step + SlipFace.Width) / 2f + place * step + (if place > over then room else -room)
    else if place == Away.ToFoe then d.w.now() / 2f - SlipFace.Width / 2f
    else if place == Away.ToMe then 50f
    else d.w.now() - 150f
  private def goalY(place: Int): Float =
    if place >= 0 then d.h.now() - SlipFace.Height - 16f
    else if place == Away.ToFoe then d.h.now() * 0.3f
    else d.h.now() - 220f
  /** 載せている札の、手札での位置。 */
  private def hotPlace: Int = if hot.now() < 0 then -1 else slips.now().find(_.uid == hot.now()).fold(-1)(_.place)

  // ---- 知らせ ----
  /** 飛び出す数字や言葉。 */
  private def pop(p: Pop): Element =
    val age = Var(-0.1f * p.nth)
    Ticker.frames.foreach(dt => age.set(age.now() + dt.toFloat))
    val (words, color, size) = p.kind match
      case Pop.Hurt    => (s"${p.n}", if p.mine then Red else Paper, if p.n >= 12 then 46f else 36f)
      case Pop.Blocked => ("防いだ", Blue, 24f)
      case Pop.Guard   => (s"守り +${p.n}", Blue, 24f)
      case Pop.Heal    => (s"体力 +${p.n}", Green, 24f)
      case k =>
        val (name, hue) = Marks(math.min(Marks.size - 1, k - Pop.Marks))
        (s"$name +${p.n}", hue, 24f)
    // 続けて出るものは、まん中・右・左の順にずらす
    val side = p.nth % 3 match
      case 0 => 0f
      case 1 => 78f
      case _ => -78f
    box(
      position := Position.Absolute, ghost, width := 200.px, height := 60.px, marginLeft := (-100).px, shadowed(words, size, color),
      left <-- (if p.mine then Signal.const(230f + side * 0.6f) else d.across(640f + side)).map(_.px),
      top <-- (if p.mine then d.h.map(_ - 240f) else d.down(280f)).combineWith(age)((y, a) => (y - 74f * out(a / 1.1f)).px),
      opacity <-- age.map(a => if a < 0f then 0f else math.max(0f, math.min(1f, (1.15f - a) / 0.35f)))
    )

  private def lack(): Element = text(
    "気が足りない", ghost, bold, fontSize := 18f, textColor := Red, textAlign := TextAlign.Center,
    position := Position.Absolute, left := 0.px, right := 0.px, bottom := (SlipFace.Height + 62).px, opacity <-- warn.map(w => math.min(1f, w * 2.5f))
  )

  /** 番が変わったときに、まん中を横切る帯。 */
  private def banner(): Element =
    val age = Var(9f)
    d.phase.changes.foreach(_ => age.set(0f))
    Ticker.frames.foreach(dt => if age.now() < 2f then age.set(age.now() + dt.toFloat))
    row(
      position := Position.Absolute, ghost, left := 0.px, right := 0.px, height := 64.px, top <-- d.down(330f).map(_.px),
      justifyContent := Justify.Center, alignItems := Align.Center, backgroundColor := Color.rgba(0x080a1ac8),
      opacity <-- age.map(a => if a < 0.12f then a / 0.12f else math.max(0f, math.min(1f, (0.9f - a) / 0.25f))),
      text(d.phase.map(p => Banners(p)), fontSize := 30f, bold, letterSpacing := 6f)
    )

object Field:
  private inline val FoeSize   = 420f
  /** 絵の大きさが 1280 × 720 のときの、妖の大きさ。 */
  private inline val FoeShown  = 352f
  private inline val SideWidth = 212
  /** 載せた札が持ち上がる高さ。 */
  private inline val Rise      = 26
  /** `Contract.Phase` の順。 */
  private val Banners = Vector("", "あなたの番", "妖の番", "はらった", "力尽きた")
  /** `fuda.Mark` の順。色は、状態の印とそろえる。 */
  private val Marks = Vector("力" -> Gold, "弱り" -> Violet, "隙" -> Red, "祟り" -> Green, "気" -> Blue)

  /** t が 1 進むごとに 1 往復する、-1〜1 の揺れ。`math.sin` は JS の Math を呼ぶので、JS のない wasm には入れられない。 */
  private def swing(t: Float): Float =
    val u = (t - math.floor(t).toFloat) * 2f
    if u < 1f then 4f * u * (1f - u) else -4f * (u - 1f) * (2f - u)
  /** 始めは速く、だんだん遅く。 */
  private def out(t: Float): Float =
    val u = 1f - math.max(0f, math.min(1f, t))
    1f - u * u * u
