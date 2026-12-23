package solfege.i5.ui

import solfege.ir.*
import solfege.ui.*

/** I5 の検査用の画面。並べ方はすべてフレックスボックスで決まり、場面はゲーム側 (examples/i5/app) が topic で切り替える。 */
object Main extends SolfegeApp:
  // ---- ゲームとの約束 (app 側の Main と同じ番号) ----
  /** 語 0 = 場面。 */
  val scene = NumTopic(0, 2)
  /** ゲームが持つ設定。語 0 = 全体の音量 (0〜100)、語 1 = 全画面か。 */
  val config = NumTopic(1, 2)
  /** 20 人ぶんの (hp, maxHp, 色)。 */
  val units = NumTopic(2, 60)
  /** でたらめな画面の種。 */
  val seeds = NumTopic(3, World.Seeds)
  val setVolume = AppEvent[Int](0x1000)
  val setFull   = AppEvent[Boolean](0x1001)
  /** 「決定」を押した。 */
  val saved     = AppEvent[Unit](0x1002)

  private val Faint  = Color.rgb(0x8890a0)
  private val Gold   = Color.rgb(0xf0c850)
  private val Red    = Color.rgb(0xe04040)
  private val Green  = Color.rgb(0x40c060)
  private val Panel  = Color.rgb(0x2c3444)
  private val Line   = Color.rgb(0x50607c)
  private val Accent = Color.rgb(0x3c9c70)

  private def full: Mod[NodeKind] = style(width := 100.pct, height := 100.pct)
  private def bold: Mod[Props.TextKind] = style(Ui.font("bold").map(font := _).toList*)

  // ---- 1: 設定の画面 (基本ウィジェット) ----
  private final class Draft:
    val music  = Var(0.8f)
    val effect = Var(0.4f)
    val scale  = Var(100f)
    val quiet  = Var(true)
    val mono   = Var(false)
    val text   = Var(true)
    def reset(): Unit =
      music.set(0.8f)
      effect.set(0.4f)
      scale.set(100f)
      quiet.set(true)
      mono.set(false)
      text.set(true)
    val changed: Signal[Boolean] =
      Signal.combine(music, effect, scale)((a, b, c) => a != 0.8f || b != 0.4f || c != 100f) ||
        Signal.combine(quiet, mono, text)((a, b, c) => !a || b || !c)

  private def options(): Element =
    val page  = Var(0)
    val ask   = Var(false)
    val draft = Draft()
    column(
      full, padding := 24.px, gap := 16.px,
      row(alignItems := Align.Center, gap := 16.px, text("設定", fontSize := 28f, bold, flexGrow := 1f), button("閉じる")),
      tabBar(page, Seq("音", "画面", "操作")),
      // 画面が狭くて入りきらなければ、スクロールで見る
      panel(
        flex := 1f, scrollAxis := ScrollAxis.Vertical,
        switch(page) {
          case 0 => sound(draft)
          case 1 => video(draft)
          case _ => controls()
        }
      ),
      row(
        justifyContent := Justify.End, gap := 12.px,
        button("元に戻す", solfege.ui.disabled <-- !draft.changed, onClick --> (_ => draft.reset())),
        button("決定", backgroundColor := Accent, minWidth := 120.px, onClick --> (_ => ask.set(true)))
      ),
      dialog(ask)(panel(
        width := 360.px, maxWidth := 90.pct, gap := 20.px,
        text("この設定に変えますか？ 音の大きさはすぐに変わり、画面の大きさは次に始めたときに変わります。", fontSize := 16f),
        row(
          justifyContent := Justify.Center, gap := 12.px,
          button("はい", flex := 1f, onClick --> { _ => ask.set(false); saved.emit(()) }),
          button("いいえ", flex := 1f, onClick --> (_ => ask.set(false)))
        )
      ))
    )

  private def line(name: String, control: Element, value: TextFormat): Element =
    row(alignItems := Align.Center, gap := 16.px, text(name, width := 96.px, fontSize := 16f), control, text(value, width := 48.px, fontSize := 16f, textAlign := TextAlign.End))
  /** 0〜1 を 0〜100 に。 */
  private def hundred(v: Float): Int = (v * 100f + 0.5f).toInt
  private def percent(v: Signal[Float]): TextFormat = fmt"${v.map(hundred)}%"

  private def sound(d: Draft): Element =
    val volume = config.int(0)
    column(
      gap := 14.px,
      // 全体の音量はゲームが持つ。UI は変えたいことだけを届ける
      line("全体", slider(Editable(volume.map(_ / 100f), v => setVolume.emit(hundred(v))), 0f, 1f, 0.05f, flexGrow := 1f), fmt"$volume%"),
      line("音楽", slider(d.music, 0f, 1f, 0.05f, flexGrow := 1f), percent(d.music)),
      line("効果音", slider(d.effect, 0f, 1f, 0.05f, flexGrow := 1f), percent(d.effect)),
      row(flexWrap := Wrap.Wrap, columnGap := 32.px, rowGap := 10.px, checkbox("後ろにあるときは鳴らさない", d.quiet), checkbox("モノラルで鳴らす", d.mono)),
      text("音が聞こえないときは、全体の音量と、パソコンの音量の両方を確かめてください。", fontSize := 13f, textColor := Faint)
    )
  private def video(d: Draft): Element = column(
    gap := 14.px,
    checkbox("全画面で遊ぶ", Editable(config.bool(1), v => setFull.emit(v))),
    checkbox("字幕を出す", d.text),
    line("文字", slider(d.scale, 80f, 150f, 10f, flexGrow := 1f), fmt"${d.scale.map(_.toInt)}%"),
    row(alignItems := Align.Center, gap := 16.px, text("準備", width := 96.px, fontSize := 16f), progressBar(d.scale.map(v => (v - 80f) / 70f), flexGrow := 1f), box(width := 48.px))
  )
  private def controls(): Element = column(
    gap := 8.px,
    style(Seq("決める" -> "Enter", "やめる" -> "Esc", "上下左右" -> "矢印", "次へ" -> "Tab").map { (what, key) =>
      row(
        justifyContent := Justify.SpaceBetween, alignItems := Align.Center, paddingX := 12.px, paddingY := 6.px, borderWidth := 1f, borderColor := Line, cornerRadius := 4f,
        text(what, fontSize := 16f), box(paddingX := 8.px, cornerRadius := 4f, backgroundColor := Line, text(key, fontSize := 14f))
      )
    }*)
  )

  // ---- 2: 並べ方の見本 ----
  private val Colors = Vector(0xe06060, 0x60a0e0, 0x60c080, 0xe0b050, 0xa070e0).map(Color.rgb)
  /** 16 × 12 の板。 */
  private def cell(i: Int, mods: Mod[Props.BoxKind]*): Element = box(width := 16.px, height := 12.px, backgroundColor := Colors(i % 5), style(mods*))
  private def cells(n: Int, mods: Mod[Props.BoxKind]*): Mod[Props.BoxKind] = style((0 until n).map(i => cell(i, mods*))*)
  private def frame(title: String, mods: Mod[Props.BoxKind]*): Element =
    // 3 列に等しく分ける。幅は 1 px に満たない端数になる
    column(
      flexBasis := 30.pct, flexGrow := 1f, height := 108.px, padding := 6.px, gap := 4.px, backgroundColor := Panel,
      text(title, fontSize := 12f, textColor := Faint), box(flex := 1f, borderWidth := 1f, borderColor := Line, style(mods*))
    )
  private def absolute: Mod[NodeKind] = position := Position.Absolute

  private def gallery(): Element = row(
    full, flexWrap := Wrap.Wrap, alignContent := Align.Start, gap := 8.px, padding := 8.px,
    frame("寄せ方", justifyContent := Justify.SpaceEvenly, style(Justify.values.toSeq.map(j => row(justifyContent := j, cells(3, height := 6.px)))*)),
    frame("そろえ方", flexDirection := FlexDirection.Row, gap := 4.px, cell(0, alignSelf := Align.Start), cell(1, alignSelf := Align.Center), cell(2, alignSelf := Align.End), cell(3, height := Dim.auto),
      row(flex := 1f, alignItems := Align.Baseline, gap := 4.px, text("Lv", fontSize := 12f), text("24", fontSize := 36f), text("剣士", fontSize := 16f))),
    frame("伸ばす・縮める", gap := 4.px, row(cells(3, flexGrow := 1f)), row(cell(0, flex := 1f), cell(1, flex := 2f), cell(2, flex := 3f)),
      row(cell(0, width := 160.px, flexShrink := 1f), cell(1, width := 160.px, flexShrink := 3f)), row(cell(3, width := 25.pct), cell(4, width := 50.pct))),
    frame("折り返す", flexDirection := FlexDirection.Row, flexWrap := Wrap.Wrap, gap := 4.px, padding := 4.px, alignContent := Align.Center, cells(11, width := 24.px)),
    frame("逆に並べる", gap := 4.px, row(flexDirection := FlexDirection.RowReverse, cells(4)),
      row(flex := 1f, column(flexDirection := FlexDirection.ColumnReverse, cells(3)), row(flex := 1f, flexWrap := Wrap.WrapReverse, cells(9, width := 24.px)))),
    frame("四隅に置く", cell(0, absolute, left := 4.px, top := 4.px), cell(1, absolute, right := 4.px, top := 4.px),
      cell(2, absolute, left := 4.px, bottom := 4.px), cell(3, absolute, right := 4.px, bottom := 4.px),
      cell(4, absolute, width := Dim.auto, left := 25.pct, right := 25.pct, top := 30.pct, height := 40.pct)),
    frame("余白", flexDirection := FlexDirection.Row, alignItems := Align.Start, cell(0), cell(1, marginLeft := Dim.auto), cell(2, margin := 8.px),
      box(backgroundColor := Colors(3), marginTop := Dim.auto, marginBottom := Dim.auto, padding := 10.px, cell(4))),
    frame("縦横比", flexDirection := FlexDirection.Row, gap := 4.px, padding := 4.px, alignItems := Align.Start, cell(0, width := Dim.auto, height := 60.px, aspectRatio := 1f),
      cell(1, width := 64.px, height := Dim.auto, aspectRatio := 16f / 9f), cell(2, width := Dim.auto, height := 100.pct, aspectRatio := 0.5f)),
    frame("ずらす・切り取る", flexDirection := FlexDirection.Row, gap := 6.px, cell(0, width := 40.px, height := 30.px, left := 8.px, top := 8.px), cell(1, width := 40.px, height := 30.px),
      box(width := 60.px, height := 50.px, overflow := Overflow.Hidden, borderWidth := 1f, borderColor := Gold, cell(2, width := 100.px, height := 30.px, marginTop := 34.px))),
    frame("文字の入れ物", flexDirection := FlexDirection.Row, gap := 6.px, alignItems := Align.Start, box(padding := 6.px, borderWidth := 1f, borderColor := Gold, text("ぴったり", fontSize := 14f)),
      box(flexShrink := 1f, padding := 6.px, borderWidth := 1f, borderColor := Gold, text("残りの幅で折り返す文章です。", fontSize := 14f))),
    frame("最小と最大", gap := 4.px, cell(0, minWidth := 50.pct), cell(1, width := Dim.auto, maxWidth := 60.px), row(cell(2, flex := 1f, maxWidth := 40.px), cell(3, flex := 1f), cell(4, flex := 1f))),
    frame("消す・重ねる", flexDirection := FlexDirection.Row, gap := 4.px, cell(0), cell(1, solfege.ui.display := Display.None), cell(2), cell(3, width := 60.px, height := Dim.auto, marginLeft := (-10).px, opacity := 0.5f))
  )

  // ---- 3: 文章の入った画面 ----
  private val Talk = Vector(
    (0, "セレナ", "北の塔から、また煙が上がっているわ。昨日より濃くなっている気がする。"),
    (1, "アルト", "様子を見に行こう。"),
    (0, "ジン", "待ってくれ。橋が落ちたままだ。川を渡るなら、上流の浅瀬まで半日は歩くことになる。松明と縄を用意しておいたほうがいい。"),
    (1, "アルト", "わかった。夜明けに出発しよう。Meet me at the north gate at 5:30."),
    (0, "マリー", "薬草は足りています。聖水はあと 3 本だけです。"),
    (0, "セレナ", "それなら、教会に寄ってから行きましょう。司祭さまが何か知っているかもしれない。"),
    (1, "アルト", "よし、決まりだ。")
  )
  private def talk(): Element = row(
    full, padding := 16.px, gap := 16.px, alignItems := Align.Stretch,
    column(
      flex := 1f, gap := 10.px, padding := 12.px, scrollAxis := ScrollAxis.Vertical, backgroundColor := Panel, cornerRadius := 8f,
      style(Talk.zipWithIndex.map { case ((mine, name, body), i) =>
        row(
          flexDirection := (if mine == 1 then FlexDirection.RowReverse else FlexDirection.Row), gap := 8.px, alignItems := Align.Start,
          box(width := 32.px, height := 32.px, cornerRadius := 16f, backgroundColor := Colors((name.length * 3 + i) % 5)),
          column(
            flexShrink := 1f, maxWidth := 80.pct, paddingX := 10.px, paddingY := 6.px, cornerRadius := 8f, backgroundColor := (if mine == 1 then Accent else Line),
            text(name, fontSize := 12f, textColor := Color.rgb(0xd0d8e8)), text(body, fontSize := 14f)
          )
        )
      }*)
    ),
    column(
      width := 200.px, gap := 12.px,
      column(
        gap := 6.px, padding := 12.px, backgroundColor := Panel, cornerRadius := 8f,
        text("依頼「北の塔の煙のわけを調べて、村長に知らせる」", fontSize := 16f, bold, maxLines := 2, textOverflow := TextOverflow.Ellipsis),
        style(Seq("手がかり" -> "2 / 5", "期限" -> "あと 3 日", "お礼" -> "1,200 G").map((k, v) =>
          row(justifyContent := Justify.SpaceBetween, text(k, fontSize := 14f, textColor := Faint), text(v, fontSize := 14f))
        )*),
        progressBar(Signal.const(0.4f))
      ),
      column(
        flexGrow := 1f, gap := 4.px, padding := 12.px, backgroundColor := Panel, cornerRadius := 8f,
        row(alignItems := Align.Baseline, gap := 4.px, text("Lv", fontSize := 12f), text("24", fontSize := 32f, bold), text("アルト", fontSize := 16f, marginLeft := Dim.auto)),
        style(Seq("力" -> 48, "速さ" -> 31, "賢さ" -> 9, "運のよさ" -> 120).map((k, v) =>
          row(gap := 8.px, alignItems := Align.Center, text(k, fontSize := 14f, width := 64.px), progressBar(Signal.const(v / 128f), flexGrow := 1f), text(v.toString, fontSize := 14f, width := 32.px, textAlign := TextAlign.End))
        )*),
        text("右手に銀の剣、左手に革の盾", fontSize := 14f, textColor := Gold, marginTop := Dim.auto)
      )
    )
  )

  // ---- 計測用 ----
  /** HUD: 1 ユニット 5 ノード × 20 = 100 ノード (うち文字 40)。値が変わると、名前の色と HP の文字と棒が変わる。 */
  private def hud(): Element = row(
    full, flexWrap := Wrap.Wrap, alignContent := Align.Start, gap := 8.px, padding := 8.px,
    style((0 until 20).map { i =>
      val hp    = units.int(i * 3)
      val max   = units.int(i * 3 + 1)
      val tint  = units.long(i * 3 + 2).map(c => Color.rgba(c.toInt))
      val ratio = hp.combineWith(max)((h, m) => if m > 0 then h.toFloat / m else 0f)
      column(
        width := 150.px, height := 82.px, padding := 8.px, gap := 4.px, backgroundColor := Panel, cornerRadius := 6f, opacity <-- ratio.map(r => 0.5f + r * 0.5f),
        text(Names(i), fontSize := 14f, textColor <-- tint, bold),
        text(fmt"HP $hp / $max", fontSize := 12f),
        box(
          height := 12.px, marginTop := Dim.auto, overflow := Overflow.Hidden, borderWidth := 1f, borderColor <-- tint, backgroundColor := Color.rgb(0x404040),
          box(height := 100.pct, width <-- ratio.map(r => (r * 100f).pct), backgroundColor <-- ratio.map(r => if r < 0.3f then Red else Green))
        )
      )
    }*)
  )
  private val Names = Vector(
    "勇者アルト", "賢者セレナ", "盗賊ジン", "僧侶マリー", "狩人レオン", "魔法使いノア", "騎士団長ガレス", "踊り子リタ", "錬金術師ハク", "剣豪ムサシ",
    "召喚士ユイ", "忍者サスケ", "吟遊詩人", "竜騎士カイン", "巫女サクラ", "砲術士ドーン", "薬師ヨモギ", "機工士レンチ", "格闘家リュウ", "風水師ランファ"
  )

  /** 200 行 (800 ノード) の一覧。中ほどの 1 行だけが変わる。 */
  private def long(): Element = column(
    width := 400.px, height := 100.pct, scrollAxis := ScrollAxis.Vertical, backgroundColor := Panel, padding := 8.px, gap := 4.px,
    style((0 until 200).map { i =>
      val score = if i == 100 then units.int(0) else Signal.const(i * 7919 % 1000)
      row(
        paddingX := 8.px, paddingY := 4.px, gap := 8.px, alignItems := Align.Center, borderWidth := 1f, borderColor := Line,
        box(width := 16.px, height := 16.px, backgroundColor := Colors(i % 5)), text(s"$i 番目の行", flexGrow := 1f, fontSize := 14f), text(fmt"$score 点", fontSize := 14f)
      )
    }*)
  )

  /** 位置を計算できない画面 (桁があふれる)。 */
  private def broken(): Element =
    (0 until 12).foldLeft(text("ここは出ない"))((e, _) => box(full, marginTop := (-1.0e6).pct, width := 1.0e6.pct, height := 1.0e6.pct, e))

  def view(): Element = box(
    full,
    switch(scene.int(0)) {
      case 1 => options()
      case 2 => gallery()
      case 3 => talk()
      case 4 => hud()
      case 5 => World.view(seeds)
      case 6 => long()
      case 7 => broken()
      case _ => box()
    }
  )
