package solfege.i4.ui

import solfege.ir.*
import solfege.ui.*

/** I4 の操作の検査用の画面 (640 × 480)。場面はゲーム側 (examples/i4/app) が topic で切り替える。
  *
  * 基本ウィジェットは I5 で入るので、ボタンもここで組み立てる。位置はすべて絶対配置で、レイアウトの実装が変わっても同じ絵になる。
  */
object Main extends SolfegeApp:
  // ---- ゲームとの約束 (app 側の Main と同じ番号) ----
  /** 語 0 = 場面。 */
  val scene = NumTopic(0, 2)
  /** 語 0 = 所持金、語 1 = 買い物の回数、語 2〜 = 品物ごとの持っている数。 */
  val purse = NumTopic(1, 2 + Goods.length)
  /** (品物の番号, 個数) を買いたい。買えるかどうかはゲームが決める。 */
  val buy = AppEvent[(Int, Int)](0x1000)

  private lazy val Goods = Vector(
    "薬草" -> 8, "解毒草" -> 10, "聖水" -> 20, "松明" -> 15, "銀の鍵" -> 30, "革の盾" -> 90, "銅の剣" -> 150, "旅人の服" -> 70,
    "鎖かたびら" -> 350, "鉄の斧" -> 560, "魔法の巻物" -> 120, "天馬の羽" -> 25, "満月の石" -> 240, "王者の冠" -> 9800
  )

  private val White  = Color.White
  private val Dim    = Color.rgb(0x8890a0)
  private val Gold   = Color.rgb(0xf0c850)
  private val Panel  = Color.rgb(0x2c3444)
  private val Line   = Color.rgb(0x50607c)
  private val Face   = Color.rgb(0x3c4a64)
  private val Over   = Color.rgb(0x5474b0)
  private val Down   = Color.rgb(0x28324a)
  private val Accent = Color.rgb(0x2c7c58)

  private def at(x: Double, y: Double, w: Double, h: Double): Mod[NodeKind] =
    style(position := Position.Absolute, left := x.px, top := y.px, width := w.px, height := h.px)
  private def bold: Mod[Props.TextKind] = style(Ui.font("bold").map(font := _).toList*)

  // ---- 部品 ----
  /** ボタン。載せた・押した・使えないの見た目は host が切り替えるので、wasm は動かない。 */
  private def button(x: Double, y: Double, w: Double, h: Double, label: String, mods: Mod[Props.BoxKind]*): Element =
    box(
      at(x, y, w, h), focusable := true, cornerRadius := 6f, borderWidth := 1f, borderColor := Line, borderColor.hover := White,
      backgroundColor := Face, backgroundColor.hover := Over, backgroundColor.active := Down, backgroundColor.disabled := Panel,
      backgroundColor.transition(120), borderColor.transition(120),
      text(label, at(0, (h - 24) / 2, w, 24), fontSize := 16f, textAlign := TextAlign.Center, textColor.disabled := Dim),
      style(mods*)
    )

  // ---- 店 ----
  private def shop(): Element =
    val picked  = Var(0)
    val count   = Var(1)
    val asking  = Var(false)
    val thanked = Var(false)
    val gold    = purse.int(0)
    val total   = picked.map(i => Goods(i)._2).combineWith(count)(_ * _)
    val short   = total.combineWith(gold)(_ > _)
    def pick(i: Int): Unit =
      picked.set(i)
      count.set(1)
      thanked.set(false)
    purse.int(1).changes.foreach(_ => thanked.set(true))

    def line(i: Int): Element =
      val (name, price) = Goods(i)
      box(
        at(0, i * 44, 336, 40), focusable := true, cornerRadius := 6f, onClick --> (_ => pick(i)),
        backgroundColor <-- picked.map(p => if p == i then Accent else Color.Transparent), backgroundColor.hover := Over,
        backgroundColor.transition(120),
        box(at(10, 8, 24, 24), cornerRadius := 4f + i, backgroundColor := Color.rgb(0x406080 + i * 0x0a0713)),
        text(name, at(46, 8, 150, 24), fontSize := 16f),
        text(fmt"${purse.int(2 + i)} 個", at(190, 10, 50, 20), fontSize := 12f, textAlign := TextAlign.End, textColor := Dim, textColor.hover := White),
        text(s"$price G", at(246, 8, 80, 24), fontSize := 16f, textAlign := TextAlign.End, textColor := Gold)
      )

    box(
      at(0, 0, 640, 480),
      box(
        at(16, 12, 608, 44), backgroundColor := Panel, cornerRadius := 8f,
        text("よろず屋", at(16, 7, 200, 30), fontSize := 20f, bold),
        text(fmt"所持金 $gold G", at(392, 10, 200, 24), fontSize := 16f, textAlign := TextAlign.End, textColor := Gold)
      ),
      box(
        at(16, 68, 368, 300), backgroundColor := Panel, cornerRadius := 8f,
        box(at(16, 12, 336, 276), scrollAxis := ScrollAxis.Vertical, style(Goods.indices.map(line)*))
      ),
      box(
        at(400, 68, 224, 300), backgroundColor := Panel, cornerRadius := 8f,
        text(picked.map(i => Goods(i)._1), at(16, 16, 192, 36), fontSize := 24f, textAlign := TextAlign.Center, bold),
        button(24, 76, 48, 48, "−", solfege.ui.disabled <-- count.map(_ <= 1), onClick --> (_ => count.update(_ - 1))),
        text(fmt"$count", at(80, 82, 64, 36), fontSize := 24f, textAlign := TextAlign.Center),
        button(152, 76, 48, 48, "＋", solfege.ui.disabled <-- count.map(_ >= 99), onClick --> (_ => count.update(_ + 1))),
        text(fmt"合計 $total G", at(16, 144, 192, 24), fontSize := 16f, textAlign := TextAlign.Center,
          textColor <-- short.map(s => if s then Color.rgb(0xf07060) else White), textColor.transition(120)),
        button(24, 184, 176, 44, "買う", solfege.ui.disabled <-- short, onClick --> (_ => asking.set(true))),
        button(24, 240, 176, 44, "店を出る", solfege.ui.disabled := true)
      ),
      layer(Layer.Popup)(when(asking)(
        confirm(fmt"${picked.map(i => Goods(i)._1)}を $count 個 買いますか？", yes = buy.emit((picked.now(), count.now())), close = asking.set(false))
      )),
      // 出たり消えたりは、不透明度の移り変わりで見せる。操作は受けない
      layer(Layer.Tooltip)(box(
        at(220, 400, 200, 40), pointerEvents := PointerEvents.None, backgroundColor := Accent, cornerRadius := 20f,
        opacity <-- thanked.map(t => if t then 1f else 0f), opacity.transition(200),
        text("まいどあり！", at(0, 8, 200, 24), fontSize := 16f, textAlign := TextAlign.Center)
      ))
    )

  /** 確認の窓。開いている間は、後ろの画面もゲームも操作を受けない。 */
  private def confirm(question: TextFormat, yes: => Unit, close: => Unit): Element =
    box(
      at(0, 0, 640, 480), modal := true, backgroundColor := Color.rgba(0x00000099), onCancel --> (_ => close),
      box(
        at(150, 150, 340, 160), backgroundColor := Panel, cornerRadius := 10f, borderWidth := 1f, borderColor := Line,
        text(question, at(16, 32, 308, 30), fontSize := 20f, textAlign := TextAlign.Center),
        button(40, 96, 120, 40, "はい", onClick --> { _ => close; yes }),
        button(180, 96, 120, 40, "いいえ", onClick --> (_ => close))
      )
    )

  // ---- 計測用 ----
  /** 1 ユニット 5 ノード × 20 = 100 ノード。shade で、ノードごとの色と、操作したときの見た目を付ける。 */
  private def units(shade: Int => Mod[Props.BoxKind], ink: Mod[Props.TextKind], face: Mod[Props.BoxKind]): Mod[Props.BoxKind] =
    style((0 until 20).map { i =>
      box(
        at(8 + i % 4 * 158, 8 + i / 4 * 90, 150, 82), cornerRadius := 6f, shade(i),
        text(s"ユニット$i", at(8, 6, 134, 20), fontSize := 14f, ink),
        text(s"HP ${i * 37 % 100} / 100", at(8, 30, 134, 18), fontSize := 12f, ink),
        box(at(8, 58, 134, 12), overflow := Overflow.Hidden, borderWidth := 1f, borderColor := Line, face, box(at(0, 0, 100, 10), face))
      )
    }*)

  /** ユニットごとに操作を受ける。 */
  private def cards(extra: Int => Mod[Props.BoxKind]): Mod[Props.BoxKind] =
    units(
      i => style(focusable := true, backgroundColor := Panel, backgroundColor.hover := Over, backgroundColor.active := Down, extra(i)),
      textColor.hover := Gold, backgroundColor := Accent
    )

  /** 全体で 1 つの操作を受ける。載せると 100 ノードすべての色が移り変わる。 */
  private def together(): Element =
    def turn: Mod[Props.BoxKind] = style(backgroundColor := Panel, backgroundColor.hover := Over, backgroundColor.transition(500))
    box(at(0, 0, 640, 480), focusable := true, units(_ => turn, style(textColor := White, textColor.hover := Gold, textColor.transition(500)), turn))

  /** 載っているユニットの名前を wasm が書く。 */
  private def named(): Element =
    val on = Var(-1)
    box(
      at(0, 0, 640, 480),
      cards(i => style(onPointerEnter --> (_ => on.set(i)), onPointerLeave --> (_ => if on.now() == i then on.set(-1)))),
      text(fmt"ユニット $on", at(8, 456, 300, 20), fontSize := 14f)
    )

  /** 200 行 (600 ノード) の一覧。 */
  private def long(): Element =
    box(at(8, 8, 400, 464), scrollAxis := ScrollAxis.Vertical, backgroundColor := Panel, style((0 until 200).map { i =>
      box(
        at(4, 4 + i * 30, 392, 28), focusable := true, backgroundColor := Face, backgroundColor.hover := Over,
        text(s"$i 番目の行", at(8, 4, 200, 20), fontSize := 14f), text(s"${i * 7919 % 1000} 点", at(280, 4, 100, 20), fontSize := 14f, textAlign := TextAlign.End)
      )
    }*))

  /** 押すと止まるボタンと、ふつうのボタン。 */
  private def trap(): Element =
    val n = Var(0)
    box(
      at(0, 0, 640, 480),
      button(20, 20, 160, 44, "無限ループ", onClick --> { _ =>
        var i = 1L
        while i != 0L do i = i * 6364136223846793005L | 1L
        n.set(i.toInt)
      }),
      button(200, 20, 160, 44, "数える", onClick --> (_ => n.update(_ + 1))),
      text(fmt"$n 回", at(380, 30, 100, 24), fontSize := 16f)
    )

  def view(): Element = box(
    at(0, 0, 640, 480),
    switch(scene.int(0)) {
      case 1 => shop()
      case 2 => box(at(0, 0, 640, 480), cards(_ => style()))
      case 3 => together()
      case 4 => named()
      case 5 => long()
      case 6 => trap()
      case _ => box()
    }
  )
