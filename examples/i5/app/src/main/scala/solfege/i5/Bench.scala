package solfege.i5

import solfege.game.*
import solfege.kit.*
import solfege.stage.*

/** フレックスボックスで並べた画面のフレーム時間 (SPEC §12)。 */
object Bench:
  import Check.must
  import FrameTimes.within
  import Input.*

  def run(wasm: Array[Byte], fonts: Fonts, args: Args): Unit =
    val frames = args.int("frames", 5000)
    val warm   = math.min(1000, frames / 4)
    val stage  = Main.openStage(args, validate = false)
    val p      = Game(Screen(stage, Main.start(wasm, fonts, args)))
    def send(e: Input): Unit = Check.quiet(must(p.ui.injectEvent(e), "injectEvent"), "入力を受け取れない")
    def open(scene: Int): Unit =
      p(Move(630f, 478f)): Unit
      p.s.show(scene)
      p.rest(): Unit

    val units = new Array[Long](60)
    /** i 番目のユニットの HP と色を変える (I3 の計測と同じ値)。 */
    def change(i: Int, f: Int): Unit =
      units(i * 3) = (f * 7L + i * 13L) % 1000L + 1L
      units(i * 3 + 1) = 1000L
      units(i * 3 + 2) = ((f * 0x010203L + i * 0x111L) & 0xffffffL) << 8 | 0xffL
    def all(f: Int): Unit =
      var i = 0
      while i < 20 do
        change(i, f)
        i += 1
    def feed(): Unit = must(p.ui.topics.put(Main.units, units), "put")

    all(0)
    feed()
    open(4)
    val idle = FrameTimes.measure(p.s, "変化なし (HUD)", warm, frames)(_ => ())
    val busy = FrameTimes.measure(p.s, "HUD 100 ノードすべてが毎フレーム変わる", warm, frames) { f =>
      all(f)
      feed()
    }
    val one = FrameTimes.measure(p.s, "HUD の 20 ユニットのうち 1 つが毎フレーム変わる", warm, frames) { f =>
      change(f % 20, f)
      feed()
    }
    open(6)
    val row = FrameTimes.measure(p.s, "200 行 (800 ノード) の一覧の、1 行の数字だけが毎フレーム変わる", warm, frames) { f =>
      units(0) = f % 1000L
      feed()
    }
    val scroll = FrameTimes.measure(p.s, "同じ一覧を毎フレームスクロールする", warm, frames) { f =>
      send(Wheel(200f, 200f, 0f, if f / 200 % 2 == 0 then -1f else 1f))
    }
    open(1)
    send(Down(344f, 166f))
    val drag = FrameTimes.measure(p.s, "スライダーを毎フレーム動かす (設定の画面。値はゲームが持つ)", warm, frames) { f =>
      send(Move(161f + 366f * math.abs(f % 40 - 20) / 20f, 166f))
      must(p.ui.topics.put(Main.config, Array(p.volume.toLong, 0L)), "put")
    }
    p(Up(344f, 166f)): Unit

    if stage.cpuDriver then println("参考: 描画命令に頂点の計算が混ざるドライバなので、描画命令と合計のしきい値は判定しない")
    else
      within(busy.draw, 0.05, "描画命令")
      within(busy.all, 0.8, "HUD の更新の合計")
      within(idle.all, 0.05, "変化なしのフレーム")
      within(one.all, 0.8, "1 ユニットだけの更新")
      within(row.all, 0.8, "長い一覧の 1 行だけの更新")
      within(scroll.all, 0.8, "長い一覧のスクロール")
      within(drag.all, 0.8, "スライダーのドラッグ")
    within(busy.layout, 0.2, "HUD のレイアウト")
    within(busy.scene, 0.2, "HUD の Scene")
    within(busy.upload, 0.05, "HUD のアップロード")
    within(row.layout, 0.2, "長い一覧の 1 行だけのレイアウト")

    // ここから下は予算を決めていない。画面の大きさを変えたときや、画面を開いたときの 1 回だけの費用
    open(4)
    val _ = FrameTimes.measure(p.s, "HUD の面の幅が毎フレーム変わる (全体の計算し直し)", warm / 4, frames / 4)(f => must(p.ui.resize(Main.Width - f % 2, Main.Height), "resize"))
    must(p.ui.resize(Main.Width, Main.Height), "resize")
    for (scene, what) <- Seq(4 -> "HUD (100 ノード)", 1 -> "設定の画面", 6 -> "200 行の一覧 (800 ノード)") do
      open(0)
      val _ = FrameTimes.measure(p.s, s"$what を 1 フレームおきに開いて閉じる", 20, math.min(frames / 10, 200))(f => p.s.show(if f % 2 == 1 then scene else 0))
    must(p.ui.shutdown(), "shutdown")
    stage.close()
