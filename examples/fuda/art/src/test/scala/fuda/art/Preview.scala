package fuda.art

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** 絵を PNG にして確かめる。`sbt "artJVM/Test/runMain fuda.art.Preview 出力先"` */
object Preview:
  def main(args: Array[String]): Unit =
    val out = File(args.headOption.getOrElse("target/art"))
    out.mkdirs(): Unit
    def save(name: String, s: Sheet): Unit =
      val im = BufferedImage(s.width, s.height, BufferedImage.TYPE_INT_ARGB)
      val b  = s.rgba
      for y <- 0 until s.height; x <- 0 until s.width do
        def c(k: Int): Int = b((y * s.width + x) * 4 + k) & 255
        im.setRGB(x, y, (c(3) << 24) | (c(0) << 16) | (c(1) << 8) | c(2))
      ImageIO.write(im, "png", File(out, s"$name.png")): Unit
    val t0 = System.nanoTime()
    FoeArt.all.zipWithIndex.foreach((s, i) => save(s"foe$i", s))
    save("night", Scenery.night())
    save("dawn", Scenery.dawn())
    save("slips", Slips.all())
    println(s"ART ${(System.nanoTime() - t0) / 1000000} ms → ${out.getAbsolutePath}")
