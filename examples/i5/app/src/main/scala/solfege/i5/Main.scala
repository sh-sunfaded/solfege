package solfege.i5

import solfege.game.*
import solfege.host.*
import solfege.ir.*
import solfege.kit.*
import solfege.stage.*

/** I5 の検査と計測 (SPEC §11 I5 行)。
  *
  * 使い方:
  *  - i5 layout <答案...>: レイアウトの答案 (examples/i5/answers) と照らし合わせる
  *  - i5 same [--from N] [--worlds N]: でたらめに変えた木で、差分の計算と全体の計算を比べる
  *  - i5 faults: レイアウトを計算できないとき
  *  - i5 moves: 位置がずれただけのとき
  *  - i5 <verify|bench> <main.wasm> [--fonts <dir>] [--golden <dir>] [--out <dir>] [--update] [--frames N] [--seed N] [--deadline <ミリ秒>] [--hardware]
  *  - i5 record <答案> / i5 prune <答案>: 答えを今の結果で書き直す / 答えの合わない例を除く (答案を作るときだけ使う)
  *
  * 描画は CPU で動く GPU ドライバで行う (`--hardware` で実物の GPU)。`--update` はいまの出力をゴールデン画像として保存する。
  * `--deadline` は 1 フレームの制限時間。他の仕事と相乗りする環境で回すときに緩める (既定は `HostConfig` の値)。
  */
object Main:
  // ---- UI との約束 (examples/i5/ui の Main と同じ番号)。topic 0 は `Screen` が使う ----
  /** 語 0 = 全体の音量 (0〜100)、語 1 = 全画面か。 */
  val config = NumTopic(1, 2)
  /** 20 人ぶんの (hp, maxHp, 色)。 */
  val units = NumTopic(2, 60)
  /** でたらめな画面の種。 */
  val seeds = NumTopic(3, 8)
  val setVolume = AppEvent[Int](0x1000)
  val setFull   = AppEvent[Boolean](0x1001)
  val saved     = AppEvent[Unit](0x1002)

  val Width  = 640
  val Height = 480

  import Check.must

  def main(raw: Array[String]): Unit =
    val args = Args(raw)
    args.positional match
      case "layout" +: files if files.nonEmpty => files.foreach(Cases.run)
      case Vector("same")         => Same.run(args.int("from", 0), args.int("worlds", 400))
      case Vector("faults")       => Faults.run()
      case Vector("moves")        => Moves.run()
      case Vector("verify", wasm) => Verify.run(Io.read(wasm), Fonts.of(args), args)
      case Vector("bench", wasm)  => Bench.run(Io.read(wasm), Fonts.of(args), args)
      case Vector("record", file) => Cases.record(file)
      case Vector("prune", file)  => Cases.prune(file)
      case _ =>
        println("usage: i5 layout <file...> | same | faults | moves | <verify|bench> <main.wasm> [--fonts dir] [--golden dir] [--out dir] [--update] [--frames N] [--seed N] [--deadline ms] [--hardware]")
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

  def start(wasm: Array[Byte], fonts: Fonts, args: Args): Solfege =
    val c  = HostConfig(surfaceWidth = Width, surfaceHeight = Height, fonts = Vector("mplus", "bold"))
    val ui = must(Launcher.start(c.copy(frameDeadlineMs = args.int("deadline", c.frameDeadlineMs)), wasm), "start")
    must(ui.setFont("mplus", fonts.mplus), "mplus")
    must(ui.setFont("bold", fonts.bold), "bold")
    ui

/** 設定の画面の相手をするゲーム。全体の音量と全画面はゲームが持つ。 */
final class Game(s: Screen) extends Play(s):
  var volume = 60
  var full   = false
  var saves  = 0
  /** false の間は、頼まれても変えない。 */
  var willing = true
  /** でたらめな画面の種。 */
  val seeds = Array.tabulate(8)(_.toLong)
  ui.host.on(Main.setVolume)(v => if willing then volume = v)
  ui.host.on(Main.setFull)(v => if willing then full = v)
  ui.host.on(Main.saved)(_ => saves += 1)
  override protected def feed(): Unit =
    Check.must(ui.topics.put(Main.config, Array(volume.toLong, if full then 1L else 0L)), "put")
    Check.must(ui.topics.put(Main.seeds, seeds), "put")
