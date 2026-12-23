package solfege.i2

import solfege.game.*
import solfege.gfx.ImageData
import solfege.host.*
import solfege.ir.*
import solfege.kit.*
import solfege.stage.*

/** I2 の検査と計測 (SPEC §11 I2 行)。
  *
  * 使い方: i2 <verify|bench> <main.wasm> [--golden <dir>] [--out <dir>] [--update] [--frames N] [--hardware]
  *
  *  - 描画は CPU で動く GPU ドライバ (Linux は llvmpipe、Windows は WARP) で行う。`--hardware` で実物の GPU を使う
  *  - `--update` はいまの出力をゴールデン画像として保存する
  */
object Main:
  // ---- UI との約束 (examples/i2/ui の Main と同じ番号) ----
  val scene = NumTopic(0, 2)
  val units = NumTopic(1, 60)

  val Width  = 640
  val Height = 480

  import Check.must

  def main(raw: Array[String]): Unit =
    val args = Args(raw)
    args.positional match
      case Vector("verify", wasm) => Verify.run(Io.read(wasm), args)
      case Vector("bench", wasm)  => Bench.run(Io.read(wasm), args)
      case _ =>
        println("usage: i2 <verify|bench> <main.wasm> [--golden dir] [--out dir] [--update] [--frames N] [--hardware]")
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

  def config: HostConfig =
    // 2 番はわざと登録しない (画面側では 9 番も参照する)
    HostConfig(surfaceWidth = Width, surfaceHeight = Height, atlases = Vector("icons", "disc"), restart = RestartPolicy(backoffMs = Vector(0L)))

  def start(wasm: Array[Byte]): Solfege =
    val ui = must(Launcher.start(config, wasm), "start")
    must(ui.setAtlas("icons", Pictures.icons), "icons")
    must(ui.setAtlas("disc", Pictures.disc), "disc")
    ui

/** 検査用の画像。ファイルを置かずに計算で作る。 */
object Pictures:
  private def draw(w: Int, h: Int)(f: (Int, Int) => Int): ImageData =
    val px = new Array[Byte](w * h * 4)
    for y <- 0 until h; x <- 0 until w do
      val c = f(x, y)
      for k <- 0 until 4 do px((y * w + x) * 4 + k) = (c >>> (24 - k * 8)).toByte
    ImageData(w, h, px)

  /** 16 × 16 の絵が 4 つ。端まで色があり隣とはっきり違うので、にじめばすぐ分かる。 */
  val icons: ImageData = draw(64, 16) { (x, y) =>
    val (u, v) = (x % 16, y)
    x / 16 match
      case 0 => if (u + v) % 2 == 0 then 0xffffffff else 0x000000ff // 市松
      case 1 => (u * 17) << 24 | (v * 17) << 16 | 0x80ff            // 段階的な色
      case 2 => if math.abs(u - 7) + math.abs(v - 7) < 7 then 0xffd040ff else 0x802020ff // ひし形
      case _ => if v < 8 then 0x20c0c0ff else 0xc020c0ff
  }

  /** 縁へ向けて透けていく円。透明な画素の色は、混ざれば目立つ緑にしてある。 */
  val disc: ImageData = draw(64, 64) { (x, y) =>
    val r = math.hypot(x - 31.5, y - 31.5)
    val a = math.round(math.max(0.0, math.min(1.0, (31.0 - r) / 8.0)) * 255).toInt
    if a == 0 then 0x00ff0000 else 0xffffff00 | a
  }

/** UI 1 つと、それを描く舞台。 */
final class Screen(val stage: Stage, val ui: Solfege):
  import Check.must
  private val head = new Array[Long](2)

  def show(scene: Int, stop: Boolean = false): Unit =
    head(0) = scene.toLong
    head(1) = if stop then 1L else 0L
    must(ui.topics.put(Main.scene, head), "put")

  /** 1 フレーム進めて描く。UI の計算の結果を返す (止まっていても、描くところまでは必ず行う)。 */
  def frame(dtUs: Long = 16_667L)(body: => Unit = ()): Result[SolfegeError, FrameInfo] =
    must(ui.beginFrame(dtUs), "beginFrame")
    body
    val r = ui.endFrame()
    stage.pass()(must(ui.draw(stage.width, stage.height), "draw"))
    stage.commit()
    r
  def ok(body: => Unit = ()): FrameInfo = must(frame()(body), "frame")
