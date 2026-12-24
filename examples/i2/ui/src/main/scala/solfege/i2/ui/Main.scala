package solfege.i2.ui

import solfege.ir.*
import solfege.ui.*

/** I2 の描画検査用の画面 (640 × 480)。場面はゲーム側 (examples/i2/app) が topic で切り替える。
  *
  * どの要素も `position: absolute` と px / 割合の大きさだけで置く。レイアウトの実装が変わっても (I5 で Yoga になっても)
  * 同じ絵になるので、ゴールデン画像がそのまま回帰テストになる。
  */
object Main extends SolfegeApp:
  // ---- ゲームとの約束 (app 側の Main と同じ番号) ----
  /** 語 0 = 場面、語 1 = 1 なら無限ループに入る (止まっても画面が残ることの確認用)。 */
  val scene = NumTopic(0, 2)
  /** 20 人ぶんの (hp, maxHp, 色)。 */
  val units = NumTopic(1, 60)

  private val Red    = Color.rgb(0xe04040)
  private val Green  = Color.rgb(0x40c060)
  private val Blue   = Color.rgb(0x4080e0)
  private val Yellow = Color.rgb(0xe0c040)
  private val White  = Color.White
  private val Panel  = Color.rgb(0x303848)

  private def at(x: Double, y: Double, w: Double, h: Double): Mod[NodeKind] =
    style(position := Position.Absolute, left := x.px, top := y.px, width := w.px, height := h.px)
  private def rect(x: Double, y: Double, w: Double, h: Double, c: Color, mods: Mod[Props.BoxKind]*): Element =
    box(at(x, y, w, h), backgroundColor := c, style(mods*))

  /** 四角・角丸・枠・不透明度・画面の端。 */
  private def shapes(): Element = box(
    at(0, 0, 640, 480),
    rect(20, 20, 100, 60, Red),
    rect(60, 50, 100, 60, Blue.withAlpha(128)),
    rect(180, 20, 100, 60, Green, cornerRadius := 12f),
    rect(180, 90, 200, 40, Yellow, cornerRadius := 100f), // 半径は高さの半分で頭打ち
    rect(300, 20, 60, 60, White, cornerRadius := 30f),
    // 枠: 1px / 太い / 角丸 / 地なし / 半透明 (下の地が透ける)
    rect(20, 130, 60, 40, Panel, borderWidth := 1f, borderColor := White),
    rect(90, 130, 60, 40, Panel, borderWidth := 8f, borderColor := Red),
    rect(160, 150, 60, 40, Panel, borderWidth := 3f, borderColor := Yellow, cornerRadius := 10f),
    box(at(230, 150, 60, 40), borderWidth := 2f, borderColor := Green, cornerRadius := 6f),
    rect(300, 150, 60, 40, Red, borderWidth := 10f, borderColor := White.withAlpha(128)),
    // 不透明度は子へ掛け合わせる
    rect(20, 200, 120, 80, White, opacity := 0.5f, rect(20, 20, 40, 40, Red), rect(70, 20, 40, 40, Red, opacity := 0.5f)),
    // 1px の線と点
    rect(160, 210, 120, 1, White),
    rect(160, 214, 1, 60, White),
    rect(170, 220, 1, 1, White),
    rect(172, 220, 2, 2, White),
    // 画面からはみ出す
    rect(-30, 300, 60, 60, Blue, cornerRadius := 20f),
    rect(610, 300, 60, 60, Blue, cornerRadius := 20f),
    rect(300, 450, 60, 60, Blue, cornerRadius := 20f),
    rect(300, 440, 10, 10, Red),
    // 割合で並べた 3 等分 (隙間も重なりもない)
    box(at(400, 20, 200, 30), style(Seq(Red, Green, Blue).zipWithIndex.map { (c, i) =>
      box(position := Position.Absolute, left := (100.0 / 3 * i).pct, top := 0.px, width := (100.0 / 3).pct, height := 100.pct, backgroundColor := c)
    }*)),
    // 大きさの割合と、右下からの距離
    box(
      at(400, 70, 200, 100), backgroundColor := Panel, borderWidth := 5f, borderColor := White,
      box(position := Position.Absolute, right := 10.px, bottom := 10.px, width := 50.pct, height := 25.pct, backgroundColor := Green)
    )
  )

  /** 切り抜き (overflow: hidden) と入れ子。 */
  private def clips(): Element = box(
    at(0, 0, 640, 480),
    box(
      at(40, 40, 240, 180), overflow := Overflow.Hidden, backgroundColor := Panel, borderWidth := 4f, borderColor := White,
      rect(-20, 20, 60, 40, Red, cornerRadius := 8f),
      rect(200, 20, 60, 40, Green, cornerRadius := 8f),
      rect(80, -20, 60, 40, Blue, cornerRadius := 8f),
      rect(80, 150, 60, 40, Yellow, cornerRadius := 8f),
      rect(100, 80, 30, 30, White),
      box(
        at(150, 90, 120, 60), overflow := Overflow.Hidden, backgroundColor := Color.rgb(0x101418),
        rect(-10, -10, 80, 40, Red), rect(40, 40, 100, 40, Green, cornerRadius := 12f)
      )
    ),
    // hidden でなければ、親からはみ出しても見える
    box(at(340, 40, 100, 60), backgroundColor := Panel, rect(60, 30, 80, 60, Blue)),
    // 全部が隠れる
    box(at(340, 160, 100, 60), overflow := Overflow.Hidden, backgroundColor := Panel, rect(120, 0, 50, 50, Red)),
    // 大きさ 0 の切り抜き
    box(at(500, 160, 0, 60), overflow := Overflow.Hidden, rect(0, 0, 50, 50, Red)),
    // 3 段の入れ子
    box(
      at(40, 260, 200, 180), overflow := Overflow.Hidden, backgroundColor := Panel,
      box(
        at(40, 40, 200, 180), overflow := Overflow.Hidden, backgroundColor := Blue,
        box(at(-20, 40, 300, 60), overflow := Overflow.Hidden, backgroundColor := Yellow, rect(0, 30, 300, 60, Red, cornerRadius := 25f))
      )
    )
  )

  /** 重なりの順番: 図形と画像が交互に重なる列、半透明、レイヤー。 */
  private def order(): Element =
    val icons = Ui.atlas("icons").getOrElse(AtlasRef.none)
    box(
      at(0, 0, 640, 480),
      layer(Layer.Tooltip)(rect(420, 60, 80, 80, Green)),
      layer(Layer.Popup)(rect(380, 40, 80, 80, Red)),
      rect(340, 20, 80, 80, Blue),
      style((0 until 12).map { i =>
        if i % 2 == 0 then rect(20 + i * 22, 20 + i * 10, 40, 60, if i % 4 == 0 then Red else Blue)
        else image(icons, Vec2.of(0f, 0f), Vec2.of(16f, 16f), at(20 + i * 22, 20 + i * 10, 40, 40))
      }*),
      // 行ごとに「地 → 画像 → 印」と並ぶ一覧。まとめて描いても見た目は変わらない
      style((0 until 10).map { i =>
        box(
          at(20, 240 + i * 22, 300, 20), backgroundColor := (if i % 2 == 0 then Panel else Color.rgb(0x283040)),
          image(icons, Vec2.of((i % 4 * 16).toFloat, 0f), Vec2.of(16f, 16f), at(4, 2, 16, 16)),
          rect(30, 6, 20 + i * 24, 8, Green)
        )
      }*),
      // 半透明どうし。重ねる順で色が変わる
      rect(360, 260, 80, 80, Red.withAlpha(128)),
      rect(400, 300, 80, 80, Green.withAlpha(128)),
      rect(360, 300, 60, 60, Blue.withAlpha(128))
    )

  /** 画像: 等倍・拡大・縮小・色付け・角丸・枠・半透明の画素。 */
  private def images(): Element =
    val icons = Ui.atlas("icons").getOrElse(AtlasRef.none)
    val disc  = Ui.atlas("disc").getOrElse(AtlasRef.none)
    def icon(i: Int, mods: Mod[Props.ImageKind]*) = image(icons, Vec2.of((i * 16).toFloat, 0f), Vec2.of(16f, 16f), mods*)
    box(
      at(0, 0, 640, 480),
      style((0 until 4).map(i => icon(i, at(20 + i * 24, 20, 16, 16)))*),
      style((0 until 4).map(i => icon(i, at(20 + i * 100, 50, 80, 80)))*), // 拡大しても隣の色はにじまない
      icon(0, at(20, 150, 80, 80), imageTint := Color.rgb(0x808080)),
      icon(1, at(120, 150, 80, 80), cornerRadius := 20f),
      icon(2, at(220, 150, 80, 80), borderWidth := 6f, borderColor := White, cornerRadius := 12f),
      icon(3, at(320, 150, 80, 80), opacity := 0.5f),
      image(disc, Vec2.of(0f, 0f), Vec2.of(64f, 64f), at(20, 260, 64, 64)),
      image(disc, Vec2.of(0f, 0f), Vec2.of(64f, 64f), at(100, 260, 160, 160)),
      image(disc, Vec2.of(0f, 0f), Vec2.of(64f, 64f), at(280, 260, 24, 24), imageTint := Yellow),
      // 地の上に半透明の画像
      rect(320, 260, 100, 100, White, image(disc, Vec2.of(0f, 0f), Vec2.of(64f, 64f), at(10, 10, 80, 80), imageTint := Red.withAlpha(192))),
      // 登録していないアトラスは透明
      image(AtlasRef.of(9), Vec2.of(0f, 0f), Vec2.of(16f, 16f), at(440, 260, 60, 60)),
      // 切り抜きと画像
      box(at(440, 150, 60, 60), overflow := Overflow.Hidden, icon(1, at(-20, -20, 80, 80)))
    )

  /** 画像を 200 枚 (番号 0〜199) と、文字を 1 つ、同時に出す。登録されていない番号は透明になる。 */
  private def crowd(): Element = box(
    at(0, 0, 640, 480),
    style((0 until 200).map(i => image(AtlasRef.of(i), Vec2.of(0f, 0f), Vec2.of(1f, 1f), at(i % 20 * 32, i / 20 * 32, 24, 24)))*),
    text("OK", at(20, 400, 200, 40), fontSize := 32f, textColor := White)
  )

  val UnitCount = 20

  /** HUD: 1 ユニット 5 ノード × 20 = 100 ノード。値が変わると見た目の変わるノードがすべて更新される。
    *
    * ここで見るのは図形だけなので、文字は透明にして描かない (文字の検査は examples/i3)。
    */
  private def hud(): Element = box(at(0, 0, 640, 480), style((0 until UnitCount).map { i =>
    val hp  = units.int(i * 3)
    val max = units.int(i * 3 + 1)
    val tint = units.long(i * 3 + 2).map(c => Color.rgba(c.toInt))
    val ratio = hp.combineWith(max)((h, m) => if m > 0 then h.toFloat / m else 0f)
    box(
      at(8 + i % 4 * 158, 8 + i / 4 * 90, 150, 82), backgroundColor := Panel, cornerRadius := 6f,
      opacity <-- ratio.map(r => 0.5f + r * 0.5f),
      text(s"ユニット$i", at(8, 6, 134, 20), fontSize := 14f, textColor <-- tint, opacity := 0f),
      text(fmt"HP $hp / $max", at(8, 30, 134, 18), fontSize := 12f, opacity := 0f),
      box(
        at(8, 58, 134, 12), overflow := Overflow.Hidden, borderWidth := 1f, borderColor <-- tint, backgroundColor := Color.rgb(0x404040),
        box(
          position := Position.Absolute, left := 0.px, top := 0.px, height := 100.pct, width <-- ratio.map(r => (r * 100f).pct),
          backgroundColor <-- ratio.map(r => if r < 0.3f then Red else Green)
        )
      )
    )
  }*))

  def view(): Element =
    scene.int(1).foreach { v =>
      var i = v
      while i == 1 do i |= 1
    }
    box(
      at(0, 0, 640, 480),
      switch(scene.int(0)) {
        case 1 => shapes()
        case 2 => clips()
        case 3 => order()
        case 4 => images()
        case 5 => hud()
        case 6 => crowd()
        case _ => box()
      }
    )
