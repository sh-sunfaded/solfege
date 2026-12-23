package solfege.i6

/** 遊ぶときの入口。引数はフォントのフォルダ (省くと deps/vendor)。 */
object Play:
  def main(args: Array[String]): Unit =
    val assets = args.headOption.getOrElse("deps/vendor")
    // 夜ごとに違う影が来る
    val seed = (System.currentTimeMillis() & 0x7fffffff).toInt
    Window.run("灯守", 1280, 720)((w, h) => Game.open(w, h, assets, seed)).left.foreach { e =>
      System.err.println(s"灯守を始められません: $e")
      sys.exit(1)
    }
