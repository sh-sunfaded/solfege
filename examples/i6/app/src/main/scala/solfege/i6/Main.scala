package solfege.i6

import solfege.host.*
import solfege.kit.*
import solfege.stage.*

/** I6 の検査と計測 (SPEC §11 I6 行)。見本のゲーム「灯守」を、台本や自動操作で動かす。
  *
  * 使い方:
  *  - i6 verify [--golden <dir>] [--out <dir>] [--update]: 画面のない舞台で、台本どおりに遊ぶ
  *  - i6 bench [--frames N]: ゲームを動かしながら、UI のフレーム時間を測る (SPEC §12)
  *  - i6 soak [--frames N]: 自動操作で長く遊ぶ
  *  - i6 start [--times N] [--broken]: 起動の内訳。--broken は、中の .cwasm を化けさせた実行ファイルで使う
  *  - i6 window [--golden <dir>] [--out <dir>]: 本物のウィンドウを、OS の側から操作する
  *  - i6 play [--seconds N]: 本物のウィンドウで、自動操作で遊びながら測る。実物の GPU での計測に使う
  *
  * 共通: [--assets <フォントのフォルダ>] [--deadline <ミリ秒>]。window と play 以外は [--hardware] で GPU を使う
  */
object Main:
  val Width  = 960
  val Height = 540
  /** 台本のための種。 */
  val Seed = 7
  /** 題名の絵を撮るまでに進めるフレームの数。 */
  val TitleFrames = 60

  def main(raw: Array[String]): Unit =
    val args = Args(raw)
    args.positional match
      case Vector("verify") => Verify.run(args)
      case Vector("bench")  => Bench.run(args)
      case Vector("soak")   => Soak.run(args)
      case Vector("start")  => Start.run(args)
      case Vector("window") => Real.check(args)
      case Vector("play")   => Real.play(args)
      case _ =>
        println("usage: i6 <verify|bench|soak|start|window|play> [--golden dir] [--out dir] [--update] [--frames N] [--times N] [--broken] [--seconds N] [--assets dir] [--deadline ms] [--hardware]")
        sys.exit(2)
    Check.finish()

  def stage(args: Args, width: Int, height: Int, validate: Boolean): Stage =
    Stage.open(width, height, args.flag("hardware"), validate) match
      case Right(s) =>
        println(s"描画: ${s.backend} / ${s.renderer}")
        s
      case Left(e) => fail("描画の用意", e)

  /** 実行ファイルに入れた UI でゲームを始める。 */
  def open(args: Args, width: Int, height: Int, seed: Int)(tune: HostConfig => HostConfig = identity): Either[String, Game] =
    solfege.game.Launcher.startEmbedded(tune(config(args, width, height)))
      .left.map(_.message).flatMap(Game.assemble(_, assets(args), seed))

  def config(args: Args, width: Int, height: Int): HostConfig =
    val c = Game.config(width, height)
    c.copy(frameDeadlineMs = args.int("deadline", c.frameDeadlineMs))

  def assets(args: Args): String = args.get("assets").getOrElse("deps/vendor")

  def fail(what: String, why: String): Nothing =
    println(s"FATAL $what: $why")
    sys.exit(2)
