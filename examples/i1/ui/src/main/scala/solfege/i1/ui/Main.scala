package solfege.i1.ui

import solfege.ir.*
import solfege.ui.*

/** I1 の計測用 UI。場面はゲーム側 (examples/i1/app) が topic で切り替える。 */
object Main extends SolfegeApp:
  // ---- ゲームとの約束 (app 側の Wire と同じ番号) ----
  /** 語 0 = 場面。 */
  val scene = NumTopic(0, 1)
  /** 20 人ぶんの (hp, maxHp, 名前の色)。 */
  val units = NumTopic(1, 60)
  /** 並べ替えるリスト: 語 0 = 件数、以降は 1 件 1 語 (id<<32 | 値)。 */
  val rows = NumTopic(2, 300)
  /** 故障を起こす命令 (種類, 引数)。 */
  val fault = NumTopic(3, 2)

  val UnitCount = 20

  private def unitPlate(i: Int): Element =
    val hp  = units.int(i * 3)
    val max = units.int(i * 3 + 1)
    val color = units.long(i * 3 + 2).map(c => Color.rgba(c.toInt))
    val ratio = hp.combineWith(max)((h, m) => if m > 0 then h.toFloat / m else 0f)
    column(
      width := 160.px,
      padding := 4.px,
      cornerRadius := 4f,
      backgroundColor := Color.rgb(0x202028),
      opacity <-- ratio.map(r => 0.5f + r * 0.5f),
      text(s"ユニット$i", fontSize := 14f, textColor <-- color),
      text(fmt"HP $hp / $max", fontSize := 12f),
      box(
        height := 6.px,
        borderColor <-- color,
        backgroundColor := Color.rgb(0x404040),
        box(
          height := 100.pct,
          width <-- ratio.map(r => (r * 100f).pct),
          backgroundColor <-- ratio.map(r => if r < 0.3f then Color.rgb(0xe04040) else Color.rgb(0x40c060))
        )
      )
    )

  /** 1 ユニット 5 ノード × 20 = 100 ノード。値が変わると全ノードが更新される。 */
  private def hud(): Element =
    row(flexWrap := Wrap.Wrap, gap := 4.px, style((0 until UnitCount).map(unitPlate)*))

  final case class Item(id: Int, value: Int)
  private val rowWords = rows

  /** 並べ替え・追加・削除のある一覧。 */
  private def list(): Element =
    val count = rowWords.int(0)
    val words = (1 until rowWords.size).map(i => rowWords.long(i))
    val ver = Var(0L)
    words.foreach(_.foreach(_ => ver.update(_ + 1L)))
    val items: Signal[Seq[Item]] = ver.combineWith(count) { (_, n) =>
      (0 until n).map { i =>
        val w = words(i).generic
        Item((w >>> 32).toInt, w.toInt)
      }
    }
    column(children <-- items.split(_.id) { (id, it) =>
      row(text(s"#$id"), text(fmt"${it.map(_.value)}"))
    })

  /** 1 フレームに 1000 パッチを出す (100 行 × (レイアウト 4 + 色 4 + 文字列 2))。route (a) を実 op 表で測るため。 */
  private def storm(): Element =
    val t = units.int(0)
    column(style((0 until 100).map { i =>
      val v = t.map(x => ((x + i) & 63).toFloat)
      val c = t.map(x => Color.rgba((x * 0x01010101) ^ (i << 8)))
      row(
        paddingLeft <-- v.map(_.px),
        paddingTop <-- v.map(x => (x + 1f).px),
        box(
          width <-- v.map(x => (x + 2f).px),
          height <-- v.map(x => (x + 3f).px),
          backgroundColor <-- c,
          borderColor <-- c.map(x => Color.rgba(x.value ^ 0xff))
        ),
        text(fmt"値 ${t.map(_ + i)}", textColor <-- c),
        box(backgroundColor <-- c.map(x => Color.rgba(x.value ^ 0xff00)))
      )
    }*))

  def view(): Element =
    // view の例外は捕まえずに host へ届く。復旧の確認用
    if Ui.locale == "xx-crash" then throw new IllegalStateException("view の例外")
    val which = scene.int(0)
    val kind = fault.int(0)
    val arg = fault.int(1)
    column(
      width := 1280.px,
      height := 720.px,
      style(Faults.install(kind, arg)),
      switch(which) {
        case 1 => hud()
        case 2 => list()
        case 3 => Soak.view(units)
        case 4 => storm()
        case _ => text("idle")
      }
    )

/** 循環 soak (SPEC §15.3 A16): 画面の入れ替え、購読の付け外し、イベントの往復を毎フレーム行う。 */
object Soak:
  def view(units: NumTopic): Element =
    val tick = units.int(0)
    val open = tick.map(t => (t & 7) < 4)
    val clicks = EventBus[Int]()
    val total = clicks.foldLeft(0)(_ + _)
    val ids: Signal[Seq[Int]] = tick.map(t => (0 until 8).map(k => (t / 3 + k * 5) % 17).distinct)
    column(
      onClick --> (_ => clicks.emit(1)),
      text(fmt"tick $tick total $total"),
      when(open)(box(
        text(tick.map(t => s"開いた $t")),
        onPointerMove --> (_ => clicks.emit(tick.now())),
        when(tick.map(t => (t & 1) == 0))(text(fmt"$total"))
      )).otherwise(text("閉じた")),
      children <-- ids.split(identity) { (id, v) =>
        val local = Var(0)
        tick.foreach(t => local.set(t + id))
        row(text(fmt"$id:${v.combineWith(local)(_ + _)}"), onClick --> (_ => local.update(_ + 1)))
      }
    )

/** わざと壊す (trap の分類と復旧の確認用)。 */
object Faults:
  private var sink = 0L
  def install(kind: Signal[Int], arg: Signal[Int]): Mod[NodeKind] = _ =>
    kind.foreach {
      case 1 => throw new IllegalStateException("effect の例外") // 報告して続行する
      case 2 =>
        var i = 0L
        while i >= 0L do i += 1 + (i & 1)
        sink = i
      case 3 =>
        var l: List[Array[Long]] = Nil
        while sink >= 0L do l = new Array[Long](1 << 14) :: l
        sink = l.length.toLong
      case 4 => sink = recurse(1L)
      case 5 => (0 until arg.now()).foreach(i => noisy.emit(i)) // emit_event の上限
      case 6 => (0 until arg.now()).foreach(_ => Ui.random()) // host コールバックの上限
      case 7 => sink = new Array[Long](4)(arg.now()) // 範囲外 (リリースビルドでは wasm の trap)
      case _ => ()
    }
  private val noisy = AppEvent[Int](0x1001)
  private def recurse(n: Long): Long = if n == 0L then 0L else 1L + recurse(n + 1L)
