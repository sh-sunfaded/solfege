package solfege.stage

import solfege.kit.{Args, Io}

/** 検査に使うフォントのファイル (deps/fetch.py が置いたもの)。 */
final class Fonts(dir: String):
  val mplus: Array[Byte] = Io.read(s"$dir/mplus1p-regular/MPLUS1p-Regular.ttf")
  val bold: Array[Byte]  = Io.read(s"$dir/mplus1p-bold/MPLUS1p-Bold.ttf")
  val noto: Array[Byte]  = Io.read(s"$dir/notosansjp/NotoSansJP-wght.ttf")
object Fonts:
  def of(args: Args): Fonts = Fonts(args.get("fonts").getOrElse("deps/vendor"))
