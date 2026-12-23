package solfege.i2

import solfege.gfx.*
import solfege.host.*
import solfege.kit.*
import solfege.stage.*

/** 図形だけの画面のフレーム時間と、図形の数に対する伸び。 */
object Bench:
  import Check.{must, section}
  import FrameTimes.within

  def run(wasm: Array[Byte], args: Args): Unit =
    val stage = Main.openStage(args, validate = false)
    val frames = args.int("frames", 5000)
    val warm = math.min(1000, frames / 4)
    val s = Screen(stage, Main.start(wasm))
    val hud = new Array[Long](60)
    def feed(f: Int): Unit =
      var i = 0
      while i < 20 do
        hud(i * 3) = (f * 7L + i * 13L) % 1000L + 1L
        hud(i * 3 + 1) = 1000L
        hud(i * 3 + 2) = ((f * 0x010203L + i * 0x111L) & 0xffffffL) << 8 | 0xffL
        i += 1
      must(s.ui.topics.put(Main.units, hud), "put")

    s.show(5)
    feed(0)
    s.ok(): Unit
    val idle = FrameTimes.measure(s, "変化なし", warm, frames)(_ => ())
    val busy = FrameTimes.measure(s, "HUD 100 ノードすべてが毎フレーム変わる (文字は描かない)", warm, frames)(feed)
    within(busy.layout, 0.2, "レイアウト")
    within(busy.scene, 0.2, "Scene")
    within(busy.upload, 0.05, "アップロード")
    if stage.cpuDriver then println("参考: 描画命令に頂点の計算が混ざるドライバなので、描画命令と変化なしのフレームのしきい値は判定しない")
    else
      within(busy.draw, 0.05, "描画命令")
      within(idle.all, 0.05, "変化なしのフレーム")
    must(s.ui.shutdown(), "shutdown")
    quads(stage, frames / 5)
    stage.close()

  /** 図形の数に対する伸び。 */
  private def quads(stage: Stage, frames: Int): Unit =
    val gfx = SokolGfx.create().fold(e => throw IllegalStateException(e), identity)
    for n <- Vector(100, 1000, 10_000) do
      val scene = Scene()
      val (build, upload, draw) = (Samples("  Scene", frames), Samples("  アップロード", frames), Samples("  描画命令", frames))
      var f = 0
      while f < frames do
        val t0 = Clock.nowNs()
        scene.begin(stage.width, stage.height)
        var i = 0
        while i < n do
          scene.box(((i * 7 + f) % 630).toFloat, ((i * 13) % 470).toFloat, 9f, 9f, 0x4080e0ff, 0, 2f, 0f, 1f): Unit
          i += 1
        scene.finish()
        val t1 = Clock.nowNs()
        gfx.upload(scene).fold(e => throw IllegalStateException(e), identity)
        val t2 = Clock.nowNs()
        var t3 = 0L
        stage.pass() {
          val t = Clock.nowNs()
          gfx.draw(scene, stage.width, stage.height).fold(e => throw IllegalStateException(e), identity): Unit
          t3 = Clock.nowNs() - t
        }
        stage.commit()
        stage.finish()
        build.add(t1 - t0)
        upload.add(t2 - t1)
        draw.add(t3)
        f += 1
      section(s"四角 $n 個 (バッチ ${scene.batchCount})")
      println(build.line)
      println(upload.line)
      println(draw.line)
    gfx.close()
