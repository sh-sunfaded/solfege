package solfege.i2

import solfege.gfx.*
import solfege.host.*
import solfege.kit.*
import solfege.stage.*

/** フレームの CPU 時間を区間ごとに測る。
  *
  * 画素の計算は待ってから次のフレームへ進むので混ざらない。頂点の計算は、CPU 描画のドライバでは「描画命令」に混ざるので、
  * 描画命令のしきい値は、命令を捨てるドライバで測ったもので判定する (`scripts/run-i2.sh`)。逆にそのドライバはデータの写しも
  * 省くので、アップロードはふつうのドライバで判定する。
  */
object Bench:
  import Check.{must, section}

  def run(wasm: Array[Byte], args: Args): Unit =
    val stage = Main.openStage(args, validate = false)
    val frames = args.int("frames", 5000)
    val warm = math.min(1000, frames / 4)
    val s = Screen(stage, Main.start(wasm))
    val ui = s.ui
    val hud = new Array[Long](60)
    def feed(f: Int): Unit =
      var i = 0
      while i < 20 do
        hud(i * 3) = (f * 7L + i * 13L) % 1000L + 1L
        hud(i * 3 + 1) = 1000L
        hud(i * 3 + 2) = ((f * 0x010203L + i * 0x111L) & 0xffffffL) << 8 | 0xffL
        i += 1
      must(ui.topics.put(Main.units, hud), "put")

    def measure(title: String)(update: Int => Unit): Map[String, Samples] =
      val names = Vector("beginFrame〜draw", "  wasm の計算", "  検証と適用", "  レイアウト", "  Scene", "  アップロード", "  描画命令")
      val xs = names.map(Samples(_, frames))
      var f = 1
      while f <= warm + frames do
        update(f)
        val t0 = Clock.nowNs()
        must(ui.beginFrame(16_667L), "beginFrame")
        must(ui.endFrame(), "endFrame"): Unit
        val t = Clock.nowNs() - t0
        stage.pass()(must(ui.draw(), "draw"))
        stage.commit()
        stage.finish() // 裏で続くラスタライズを次のフレームの計測に混ぜない
        if f > warm then
          xs(0).add(t + ui.drawNs)
          xs(1).add(ui.host.wasmNs)
          xs(2).add(ui.host.applyNs)
          xs(3).add(ui.layoutNs)
          xs(4).add(ui.sceneNs)
          xs(5).add(ui.uploadNs)
          xs(6).add(ui.drawNs)
        f += 1
      section(s"$title (ノード ${ui.host.tree.nodeCount}、図形 ${ui.scene.count}、描画命令 ${ui.drawCalls})")
      xs.foreach(x => println(x.line))
      names.map(_.trim).zip(xs).toMap

    s.show(5)
    feed(0)
    s.ok(): Unit
    val idle = measure("変化なし")(_ => ())
    val busy = measure("HUD 100 ノードすべてが毎フレーム変わる (文字はまだ描かない)")(feed)
    def ms(ns: Long): String = f"${ns / 1e6}%.4f ms"
    Check.perf(busy("レイアウト").pct(99) <= 200_000L, s"レイアウト ≤0.2ms (p99 ${ms(busy("レイアウト").pct(99))})")
    Check.perf(busy("Scene").pct(99) <= 200_000L, s"Scene ≤0.2ms (p99 ${ms(busy("Scene").pct(99))})")
    val send = busy("アップロード").pct(99)
    Check.perf(send <= 50_000L, s"アップロード ≤0.05ms (p99 ${ms(send)})")
    if stage.cpuDriver then println("参考: 描画命令に頂点の計算が混ざるドライバなので、描画命令と変化なしのフレームのしきい値は判定しない")
    else
      val draw = busy("描画命令").pct(99)
      Check.perf(draw <= 50_000L, s"描画命令 ≤0.05ms (p99 ${ms(draw)})")
      Check.perf(idle("beginFrame〜draw").pct(99) <= 50_000L, s"変化なしのフレーム ≤0.05ms (p99 ${ms(idle("beginFrame〜draw").pct(99))})")
    must(ui.shutdown(), "shutdown")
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
