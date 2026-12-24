package fuda

import java.io.IOException
import java.nio.file.{Files, Path, Paths}

import fuda.art.{FoeArt, Scenery, Sheet, Slips}
import solfege.game.{Launcher, Solfege}
import solfege.gfx.ImageData
import solfege.host.HostConfig

/** 始める所。
  *
  * {{{
  * fuda [--auto [--once]] [--seed 数] [フォントのフォルダ]
  * }}}
  * `--auto` は自動で遊ぶ。`--once` を付けると、旅が 1 つ終わったところで閉じる (動くかを確かめるとき)。
  */
object Main:
  private final case class Options(auto: Boolean = false, once: Boolean = false, seed: Option[Long] = None, fonts: Option[String] = None)

  private def parse(args: List[String], o: Options = Options()): Either[String, Options] = args match
    case Nil                                     => Right(o)
    case "--auto" :: rest                        => parse(rest, o.copy(auto = true))
    case "--once" :: rest                        => parse(rest, o.copy(once = true))
    case "--seed" :: n :: rest                   => n.toLongOption.toRight(s"--seed には整数を渡してください: $n").flatMap(v => parse(rest, o.copy(seed = Some(v))))
    case folder :: Nil if !folder.startsWith("--") => Right(o.copy(fonts = Some(folder)))
    case other :: _                              => Left(s"分からない引数です: $other")

  def main(args: Array[String]): Unit =
    parse(args.toList).flatMap(play).left.foreach { e =>
      System.err.println(s"終わりました: $e")
      sys.exit(1)
    }

  private def play(o: Options): Either[String, Unit] =
    // 旅ごとに種を 1 つ進める
    var seed = o.seed.getOrElse(System.currentTimeMillis())
    def next(): Long =
      seed += 1
      seed - 1
    Window.run("祓い札", 1280, 720)((w, h) => open(w, h, o.fonts.fold(vendor)(Paths.get(_))).map(Game(_, () => next(), o.auto, o.once)))

  /** 使うフォント。名前は UI の `Ui.font(…)` と同じで、始めのものが既定になる。 */
  private val fonts = Vector("body" -> "mplus1p-regular/MPLUS1p-Regular.ttf", "bold" -> "mplus1p-bold/MPLUS1p-Bold.ttf")
  /** Solfege のソースの `deps/vendor`。いまいるフォルダから上へたどって探す。 */
  private def vendor: Path =
    val here = Paths.get("").toAbsolutePath
    Iterator.unfold(Option(here))(_.map(d => (d.resolve("deps/vendor"), Option(d.getParent)))).find(Files.isDirectory(_)).getOrElse(here)

  /** UI を起動し、フォントと絵を渡す。 */
  private def open(width: Int, height: Int, folder: Path): Either[String, Solfege] =
    // 絵のファイルはない。ここで塗る
    def foes: Sheet =
      val all = FoeArt.all
      val row = Sheet(FoeArt.Size * all.size, FoeArt.Size)
      all.zipWithIndex.foreach((s, i) => row.place(s, i * FoeArt.Size, 0))
      row
    val atlases = Vector[(String, () => Sheet)]("night" -> (() => Scenery.night()), "dawn" -> (() => Scenery.dawn()), "foes" -> (() => foes), "slips" -> (() => Slips.all()))
    val config  = HostConfig(surfaceWidth = width, surfaceHeight = height, fonts = fonts.map(_._1), atlases = atlases.map(_._1))
    Launcher.startEmbedded(config).left.map(_.message).flatMap { ui =>
      val given_ = for
        _ <- each(fonts)((name, file) => read(folder.resolve(file)).flatMap(ui.setFont(name, _).left.map(_.message)))
        _ <- each(atlases) { (name, draw) =>
          val s = draw()
          ui.setAtlas(name, ImageData(s.width, s.height, s.rgba)).left.map(_.message)
        }
      yield ui
      if given_.isLeft then ui.shutdown(): Unit
      given_
    }

  /** 順に行い、だめなら始めの理由で止める。 */
  private def each[A](xs: Vector[A])(f: A => Either[String, Unit]): Either[String, Unit] =
    xs.foldLeft[Either[String, Unit]](Right(()))((done, x) => done.flatMap(_ => f(x)))

  private def read(path: Path): Either[String, Array[Byte]] =
    try Right(Files.readAllBytes(path))
    catch case e: IOException => Left(s"フォントを読めません。Solfege のリポジトリの中で動かすか、フォントのフォルダを引数で渡してください: $e")
