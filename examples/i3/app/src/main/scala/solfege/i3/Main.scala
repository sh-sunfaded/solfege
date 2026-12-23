package solfege.i3

import solfege.game.*
import solfege.host.*
import solfege.ir.*
import solfege.kit.*
import solfege.stage.*

/** I3 の検査と計測 (SPEC §11 I3 行)。
  *
  * 使い方: i3 <verify|bench> <main.wasm> [--fonts <dir>] [--answers <file>] [--golden <dir>] [--out <dir>] [--update] [--frames N] [--hardware]
  *
  *  - フォントは deps/fetch.py が置いたもの (deps/vendor) を読む
  *  - 描画は CPU で動く GPU ドライバで行う (`--hardware` で実物の GPU)。`--update` はいまの出力をゴールデン画像として保存する
  */
object Main:
  // ---- UI との約束 (examples/i3/ui の Main と同じ番号)。topic 0 は `Screen` が使う ----
  val units = NumTopic(1, 60)
  val story = Topic[Utf8Text](2, Utf8Text.empty)

  val Width  = 640
  val Height = 480

  import Check.must

  def main(raw: Array[String]): Unit =
    val args = Args(raw)
    args.positional match
      case Vector("verify", wasm) => Verify.run(Io.read(wasm), Fonts.of(args), args)
      case Vector("bench", wasm)  => Bench.run(Io.read(wasm), Fonts.of(args), args)
      case _ =>
        println("usage: i3 <verify|bench> <main.wasm> [--fonts dir] [--answers file] [--golden dir] [--out dir] [--update] [--frames N] [--hardware]")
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

  def config: HostConfig = HostConfig(surfaceWidth = Width, surfaceHeight = Height, fonts = Vector("mplus", "noto", "bold"))

  def start(wasm: Array[Byte], fonts: Fonts, cfg: HostConfig = config): Solfege =
    val ui = must(Launcher.start(cfg, wasm), "start")
    must(ui.setFont("mplus", fonts.mplus), "mplus")
    must(ui.setFont("noto", fonts.noto, weight = 400), "noto")
    must(ui.setFont("bold", fonts.bold), "bold")
    ui

/** 検査に使うフォントのファイル。 */
final class Fonts(dir: String):
  val mplus: Array[Byte] = Io.read(s"$dir/mplus1p-regular/MPLUS1p-Regular.ttf")
  val bold: Array[Byte]  = Io.read(s"$dir/mplus1p-bold/MPLUS1p-Bold.ttf")
  val noto: Array[Byte]  = Io.read(s"$dir/notosansjp/NotoSansJP-wght.ttf")
object Fonts:
  def of(args: Args): Fonts = Fonts(args.get("fonts").getOrElse("deps/vendor"))
