package solfege.stage

import java.nio.file.{Files, Path, Paths}

import solfege.gfx.ImageData
import solfege.kit.*

/** ゴールデン画像 (`<dir>/<バックエンド>/<名前>.png`) との比較。描いた画像は必ず out に残す。 */
final class Golden(dir: String, out: String, backend: String, update: Boolean):
  import Golden.*
  val rule: String = s"ゴールデン画像 $dir/$backend、許容: 成分の差 $Tolerance、画素の ${MaxRatio * 100}%"

  def apply(name: String, im: ImageData): Unit =
    Io.write(s"$out/$backend/$name.png", Png.encode(im))
    val p = path(backend, name)
    if update then
      Io.write(p.toString, Png.encode(im))
      println(s"保存しました: $p")
    else if !Files.exists(p) then Check(false, s"$name: ゴールデン画像 $p がありません")
    else
      val want = load(p)
      val d = Diff.of(im, want, Tolerance)
      Check(d.ratio <= MaxRatio, s"$name: ゴールデン画像と一致 ($d)")
      if d.pixels > 0 && d.ratio <= 1 then Io.write(s"$out/$backend/$name.diff.png", Png.encode(Diff.image(im, want)))
    cross(name, im)

  /** もう一方のバックエンドのゴールデン画像との差。混ぜ方の規則は同じなので、大きく違えばどちらかがおかしい。 */
  private def cross(name: String, im: ImageData): Unit =
    val other = if backend == "gl" then "d3d11" else "gl"
    val p = path(other, name)
    if Files.exists(p) then
      val d = Diff.of(im, load(p), 4)
      Check(d.ratio <= 0.005, s"$name: $other のゴールデン画像ともほぼ同じ (差 4 まで許容: $d)")

  private def path(b: String, name: String): Path = Paths.get(s"$dir/$b/$name.png")
  private def load(p: Path): ImageData = Png.decode(Files.readAllBytes(p)).fold(e => throw IllegalStateException(s"$p: $e"), identity)

object Golden:
  /** 成分の差がこれ以下なら同じ色とみなす (0〜255)。 */
  private val Tolerance = 2
  /** 違ってよい画素の割合。 */
  private val MaxRatio = 0.0005

  /** `--golden`・`--out`・`--update` を読む。example は examples の下のフォルダ名。 */
  def of(args: Args, example: String, backend: String): Golden =
    Golden(args.get("golden").getOrElse(s"examples/$example/golden"), args.get("out").getOrElse(s"out/$example"), backend, args.flag("update"))
