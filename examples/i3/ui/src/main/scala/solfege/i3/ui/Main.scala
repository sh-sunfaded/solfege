package solfege.i3.ui

import solfege.ir.*
import solfege.ui.*

/** I3 の文字検査用の画面 (640 × 480)。場面はゲーム側 (examples/i3/app) が topic で切り替える。
  *
  * 大きさを文字に任せるノードには幅も高さも書かず、測った大きさがそのまま絵に出るように枠を付けてある。
  */
object Main extends SolfegeApp:
  // ---- ゲームとの約束 (app 側の Main と同じ番号) ----
  /** 語 0 = 場面、語 1 = 1 なら無限ループに入る (UI を諦めた後の画面の確認用)。 */
  val scene = NumTopic(0, 2)
  /** 20 人ぶんの (hp, maxHp, 色)。 */
  val units = NumTopic(1, 60)
  /** 本文の場面に出す文章。 */
  val story = Topic[Utf8Text](2, Utf8Text.empty)
  /** 同じものを String として受ける (費用の比較用)。 */
  val storyAsString = Topic[String](2, "")

  private val Red    = Color.rgb(0xe04040)
  private val Green  = Color.rgb(0x40c060)
  private val Blue   = Color.rgb(0x4080e0)
  private val Yellow = Color.rgb(0xe0c040)
  private val White  = Color.White
  private val Panel  = Color.rgb(0x303848)
  private val Line   = Color.rgb(0x607090)

  private def at(x: Double, y: Double): Mod[NodeKind] = style(position := Position.Absolute, left := x.px, top := y.px)
  private def at(x: Double, y: Double, w: Double, h: Double): Mod[NodeKind] = style(at(x, y), width := w.px, height := h.px)
  private def outlined: Mod[NodeKind] = style(borderWidth := 1f, borderColor := Line)
  private def noto: Mod[Props.TextKind] = style(Ui.font("noto").map(font := _).toList*)
  private def bold: Mod[Props.TextKind] = style(Ui.font("bold").map(font := _).toList*)

  // ---- 場面 ----
  /** 大きさごとの見え方。31px までが濃さの絵、32px から距離の絵。 */
  private def sizes(): Element =
    def label(s: Int) = if s <= 20 then "鬱金香の護衛、Ag8「！」" else if s <= 32 then "鬱金香の Ag8" else "鬱金 Ag8"
    def list(x: Double, f: Mod[Props.TextKind]): Mod[Props.BoxKind] =
      var y = 4.0
      style(List(10, 12, 14, 16, 18, 20, 24, 28, 31, 32, 40, 48).map { s =>
        val e = text(label(s), at(x, y), fontSize := s.toFloat, f)
        y += math.ceil(s * 1.48) + 1
        e
      }*)
    box(at(0, 0, 640, 480), list(10, style()), list(330, noto))

  private val Cat = "「吾輩は猫である。名前はまだ無い。」どこで生れたかとんと見当がつかぬ。"

  /** 折り返しと寄せ方、省略と切り落とし。 */
  private def layout(): Element = box(
    at(0, 0, 640, 480),
    // 幅だけを決める。高さは行の数で決まり、行頭に句読点や閉じかっこは来ない
    text(Cat, at(8, 8), width := 120.px, fontSize := 16f, outlined),
    text(Cat, at(138, 8), width := 120.px, fontSize := 16f, textAlign := TextAlign.Center, outlined),
    text(Cat, at(268, 8), width := 120.px, fontSize := 16f, textAlign := TextAlign.End, outlined),
    text(Cat, at(398, 8), width := 120.px, fontSize := 16f, lineHeight := 32f, outlined),
    text(Cat, at(528, 8), width := 104.px, fontSize := 16f, letterSpacing := 3f, maxLines := 6, outlined),
    // 行の数と省略
    text(Cat, at(8, 190), width := 180.px, fontSize := 16f, maxLines := 2, textOverflow := TextOverflow.Ellipsis, outlined),
    text(Cat, at(8, 250), width := 180.px, fontSize := 16f, textWrap := TextWrap.NoWrap, textOverflow := TextOverflow.Ellipsis, outlined),
    text(Cat, at(8, 284), width := 180.px, fontSize := 16f, textWrap := TextWrap.NoWrap, outlined),
    // 欧文は単語で折り返す。長すぎる単語は途中で切る
    text("The quick brown fox jumps over the lazy dog. Donaudampfschifffahrtsgesellschaft!", at(200, 190), width := 130.px, fontSize := 16f, outlined),
    // 改行・空の行・行末の空白・混ざった文
    text("一行目\n\n三行目 HP 100/100   \n終わり", at(338, 230), fontSize := 16f, outlined),
    text("", at(338, 340), width := 20.px, fontSize := 16f, outlined),
    // 大きさを決めた枠の中の寄せ方と、親の切り抜き (上下左右で切れる)
    text("中央", at(500, 230, 130, 40), fontSize := 24f, textAlign := TextAlign.Center, outlined),
    text("右 End", at(500, 280, 130, 40), fontSize := 24f, textAlign := TextAlign.End, outlined),
    box(
      at(500, 330, 130, 60), overflow := Overflow.Hidden, backgroundColor := Panel,
      text("切り抜き切り抜き", at(-12, -8), fontSize := 24f, textWrap := TextWrap.NoWrap),
      text("SDF も切る", at(10, 30), fontSize := 40f, textWrap := TextWrap.NoWrap, textColor := Yellow)
    ),
    // 太い枠の内側から始まる
    text("枠の内側", at(8, 330), fontSize := 20f, borderWidth := 6f, borderColor := Red, cornerRadius := 8f),
    // 見出し
    text("第一章　はじまりの村", at(8, 405), fontSize := 44f, bold),
    text("HP 100% / MP 25%", at(500, 420), fontSize := 14f, letterSpacing := -0.5f)
  )

  /** フォントの補い合い、合字・結合文字、色と重なり。 */
  private def mixed(): Element = box(
    at(0, 0, 640, 480),
    // M PLUS 1p にない字は Noto Sans JP で、その逆も。どちらにもない字は豆腐
    text("株式㍿と𠀋夫、‽ 🍣", at(8, 8), fontSize := 24f),
    text("株式㍿と𠀋夫、‽ 🍣", at(330, 8), fontSize := 24f, noto),
    // 「か」+ 濁点、「か」+ 半濁点、異体字セレクタ 2 種
    text("か\u3099か\u309a 葛葛\udb40\udd00葛\udb40\udd01", at(8, 48), fontSize := 24f),
    text("か\u3099か\u309a 葛葛\udb40\udd00葛\udb40\udd01", at(330, 48), fontSize := 24f, noto),
    // 合字・字詰め・結合文字。字間を空けると合字にならない
    text("office AVATAR e\u0301a\u0323\u0308", at(8, 88), fontSize := 24f),
    text("office AVATAR e\u0301a\u0323\u0308", at(330, 88), fontSize := 24f, noto),
    text("office", at(8, 124), fontSize := 24f, letterSpacing := 2f),
    text("ΩμέγαПривет①②♪→", at(330, 124), fontSize := 24f),
    // 色・不透明度・重なりの順番
    box(at(8, 170, 300, 90), backgroundColor := Panel),
    text("重なり", at(20, 180), fontSize := 60f, textColor := Red),
    box(at(60, 200, 60, 40), backgroundColor := Blue.withAlpha(160)),
    text("順番", at(100, 190), fontSize := 60f, textColor := Green.withAlpha(160)),
    text("半分", at(240, 200), fontSize := 30f, opacity := 0.5f),
    box(at(330, 170, 300, 90), backgroundColor := White, text("白地に黒", at(10, 10), fontSize := 20f, textColor := Color.rgb(0x000000)),
      text("白地に色", at(10, 44), fontSize := 28f, textColor := Blue), text("大", at(200, -2), fontSize := 80f, textColor := Color.rgb(0x000000))),
    // とても大きな字
    text("永", at(8, 262), fontSize := 200f, textColor := Yellow),
    text("鷹 Rg", at(220, 270), fontSize := 120f, noto),
    text("太字 Bold 鬱", at(330, 420), fontSize := 36f, bold)
  )

  val UnitCount = 20

  /** HUD: 1 ユニット 5 ノード × 20 = 100 ノード (うち文字 40)。値が変わると、名前の色と HP の文字と棒が変わる。 */
  private def hud(): Element = box(at(0, 0, 640, 480), style((0 until UnitCount).map { i =>
    val hp    = units.int(i * 3)
    val max   = units.int(i * 3 + 1)
    val tint  = units.long(i * 3 + 2).map(c => Color.rgba(c.toInt))
    val ratio = hp.combineWith(max)((h, m) => if m > 0 then h.toFloat / m else 0f)
    box(
      at(8 + i % 4 * 158, 8 + i / 4 * 90, 150, 82), backgroundColor := Panel, cornerRadius := 6f,
      opacity <-- ratio.map(r => 0.5f + r * 0.5f),
      text(Names(i), at(8, 6), fontSize := 14f, textColor <-- tint, bold),
      text(fmt"HP $hp / $max", at(8, 30), fontSize := 12f),
      box(
        at(8, 58, 134, 12), overflow := Overflow.Hidden, borderWidth := 1f, borderColor <-- tint, backgroundColor := Color.rgb(0x404040),
        box(
          position := Position.Absolute, left := 0.px, top := 0.px, height := 100.pct, width <-- ratio.map(r => (r * 100f).pct),
          backgroundColor <-- ratio.map(r => if r < 0.3f then Red else Green)
        )
      )
    )
  }*))
  private val Names = Vector(
    "勇者アルト", "賢者セレナ", "盗賊ジン", "僧侶マリー", "狩人レオン", "魔法使いノア", "騎士団長ガレス", "踊り子リタ", "錬金術師ハク", "剣豪ムサシ",
    "召喚士ユイ", "忍者サスケ", "吟遊詩人", "竜騎士カイン", "巫女サクラ", "砲術士ドーン", "薬師ヨモギ", "機工士レンチ", "格闘家リュウ", "風水師ランファ"
  )

  /** 長い文章。中身はゲームが送る。 */
  private def body(size: Float): Element =
    box(at(0, 0, 640, 480), text(story.signal, at(8, 8), width := 624.px, fontSize := size))

  def view(): Element =
    scene.int(1).foreach { v =>
      var i = v
      while i == 1 do i |= 1
    }
    box(
      at(0, 0, 640, 480),
      switch(scene.int(0)) {
        case 1 => sizes()
        case 2 => layout()
        case 3 => mixed()
        case 4 => hud()
        case 5 => body(16f)
        case 6 => body(40f)
        case 7 => box(at(0, 0, 640, 480), text(storyAsString.signal, at(8, 8), width := 624.px, fontSize := 16f))
        case _ => box()
      }
    )
