package solfege.i4

import solfege.game.*
import solfege.host.*
import solfege.ir.*
import solfege.kit.*
import solfege.stage.*

/** I4 の検査と計測 (SPEC §11 I4 行)。
  *
  * 使い方: i4 <verify|bench> <main.wasm> [--fonts <dir>] [--golden <dir>] [--out <dir>] [--update] [--frames N] [--hardware]
  *
  * 描画は CPU で動く GPU ドライバで行う (`--hardware` で実物の GPU)。`--update` はいまの出力をゴールデン画像として保存する。
  */
object Main:
  // ---- UI との約束 (examples/i4/ui の Main と同じ番号)。topic 0 は `Screen` が使う ----
  /** 品物の値段。 */
  val Prices = Vector(8, 10, 20, 15, 30, 90, 150, 70, 350, 560, 120, 25, 240, 9800)
  /** 語 0 = 所持金、語 1 = 買い物の回数、語 2〜 = 品物ごとの持っている数。 */
  val purse = NumTopic(1, 2 + Prices.length)
  /** (品物の番号, 個数) を買いたい。 */
  val buy = AppEvent[(Int, Int)](0x1000)

  val Width  = 640
  val Height = 480

  import Check.must

  def main(raw: Array[String]): Unit =
    val args = Args(raw)
    args.positional match
      case Vector("verify", wasm) => Verify.run(Io.read(wasm), Fonts.of(args), args)
      case Vector("bench", wasm)  => Bench.run(Io.read(wasm), Fonts.of(args), args)
      case _ =>
        println("usage: i4 <verify|bench> <main.wasm> [--fonts dir] [--golden dir] [--out dir] [--update] [--frames N] [--hardware]")
        sys.exit(2)
    Check.finish()

  def openStage(args: Args, validate: Boolean): Stage =
    Stage.open(Width, Height, args.flag("hardware"), validate) match
      case Right(s) =>
        println(s"描画: ${s.backend} / ${s.renderer}")
        s
      case Left(e) =>
        println(s"FATAL 描画の用意: $e")
        sys.exit(2)

  def config: HostConfig = HostConfig(surfaceWidth = Width, surfaceHeight = Height, fonts = Vector("mplus", "bold"))

  def start(wasm: Array[Byte], fonts: Fonts, cfg: HostConfig = config): Solfege =
    val ui = must(Launcher.start(cfg, wasm), "start")
    must(ui.setFont("mplus", fonts.mplus), "mplus")
    must(ui.setFont("bold", fonts.bold), "bold")
    ui

/** 操作する人と、店の画面の相手をするゲーム。 */
final class Play(val s: Screen):
  import Check.must
  val ui: Solfege = s.ui
  // ---- ゲームの状態。買い物の規則はゲームが持ち、UI は頼むだけ ----
  var gold = 500L
  var deals = 0L
  val owned = new Array[Long](Main.Prices.length)
  /** 届いた注文。 */
  var orders = Vector.empty[(Int, Int)]
  ui.host.on(Main.buy) { (item, n) =>
    orders = orders :+ (item, n)
    val cost = Main.Prices.lift(item).fold(Long.MaxValue)(_.toLong * n)
    if n > 0 && cost <= gold then
      gold -= cost
      owned(item) += n
      deals += 1
  }

  /** 直近のフレームの結果。 */
  var last = FrameInfo(false, false, 0, false, 0, false)
  /** 溜めておいた入力とゲームの状態で 1 フレーム進める。戻り値は、それぞれを UI が使ったか。 */
  def frame(es: Input*)(dtUs: Long = 16_667L): List[Boolean] =
    es.foreach(e => Check.quiet(must(ui.injectEvent(e), "injectEvent"), s"$e を受け取れない"))
    must(ui.topics.put(Main.purse, Array(gold, deals) ++ owned), "put")
    var back = Vector.empty[Handled]
    last = must(s.frame(dtUs) { back = ui.takeConsumed() }, "frame")
    Check.quiet(back.map(_.input) == es.toVector, s"入力 $es の結果が $back")
    back.map(_.consumed).toList
  def apply(es: Input*): List[Boolean] = frame(es*)()

  /** 動いているものがなくなるまで進める。戻り値は進めたフレームの数。 */
  def rest(): Int =
    var n = 0
    while
      apply(): Unit
      n += 1
      last.needsNextFrame && n < 1000
    do ()
    Check.quiet(n < 1000, "いつまでも止まらない")
    n

  def click(x: Int, y: Int): List[Boolean] = apply(Input.Move(x.toFloat, y.toFloat), Input.Down(x.toFloat, y.toFloat), Input.Up(x.toFloat, y.toFloat))
  def press(key: KeyCode, mods: Mods = Mods.none): List[Boolean] = apply(Input.KeyDown(key, mods = mods), Input.KeyUp(key, mods))
