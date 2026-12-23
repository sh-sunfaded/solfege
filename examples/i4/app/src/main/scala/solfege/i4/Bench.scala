package solfege.i4

import solfege.game.*
import solfege.kit.*
import solfege.stage.*

/** 操作の種類ごとのフレーム時間 (SPEC §12 の hover と transition)。 */
object Bench:
  import Check.must
  import FrameTimes.within
  import Input.*

  def run(wasm: Array[Byte], fonts: Fonts, args: Args): Unit =
    val frames = args.int("frames", 5000)
    val warm   = math.min(1000, frames / 4)
    val stage  = Main.openStage(args, validate = false)
    val p = Play(Screen(stage, Main.start(wasm, fonts)))
    def send(e: Input): Unit = Check.quiet(must(p.ui.injectEvent(e), "injectEvent"), "入力を受け取れない")
    def open(scene: Int): Unit =
      p(Move(630f, 478f)): Unit
      p.s.show(scene)
      p.rest(): Unit
    /** i 番目のユニットの上。 */
    def over(i: Int): Input = Move(20f + i % 20 % 4 * 158f, 20f + i % 20 / 4 * 90f)
    def quietly(t: FrameTimes, what: String): Unit = Check(t.wasm.max == 0L, s"$what: wasm は一度も呼ばない")

    open(2)
    val still = FrameTimes.measure(p.s, "ポインタが同じ要素の上で動く (HUD 100 ノード)", warm, frames)(f => send(Move(20f + f % 100, 20f)))
    quietly(still, "同じ要素の上")
    val hover = FrameTimes.measure(p.s, "hover: ポインタが毎フレーム別のユニットへ移る", warm, frames)(f => send(over(f)))
    quietly(hover, "hover")
    open(3)
    // 出入りを繰り返して、100 ノードの色がいつも移り変わっているようにする
    val turning = FrameTimes.measure(p.s, "transition: 100 ノードすべての色が移り変わっている", warm, frames) { f =>
      if f % 20 == 0 then send(if f % 40 == 0 then over(0) else Leave)
    }
    quietly(turning, "transition")

    open(4)
    val told = FrameTimes.measure(p.s, "載った・外れたを毎フレーム wasm に知らせ、wasm が文字を 1 つ書き換える", warm, frames)(f => send(over(f)))
    open(1)
    val click = FrameTimes.measure(p.s, "毎フレーム「＋」か「−」を押して離す (店の画面)", warm, frames) { f =>
      val x = if f / 50 % 2 == 0 then 560f else 440f
      send(Down(x, 160f))
      send(Up(x, 160f))
    }
    open(5)
    val scroll = FrameTimes.measure(p.s, "200 行 (600 ノード) の一覧を毎フレームスクロールする", warm, frames) { f =>
      send(Wheel(200f, 200f, 0f, if f / 200 % 2 == 0 then -1f else 1f))
    }
    quietly(scroll, "スクロール")

    if stage.cpuDriver then println("参考: 描画命令に頂点の計算が混ざるドライバなので、合計のしきい値は判定しない")
    else
      within(still.all, 0.1, "同じ要素の上で動くフレーム")
      within(hover.all, 0.2, "hover")
      within(turning.all, 0.3, "transition 中")
      within(told.all, 0.8, "載った・外れたを wasm に知らせるフレーム")
      within(click.all, 0.8, "ボタンの往復")
      within(scroll.all, 0.8, "スクロール")
    must(p.ui.shutdown(), "shutdown")
    stage.close()
