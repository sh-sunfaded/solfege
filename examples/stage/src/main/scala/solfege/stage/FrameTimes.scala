package solfege.stage

import solfege.game.Solfege
import solfege.host.Clock
import solfege.kit.*
import solfege.kit.Check.must

/** `beginFrame` から `draw` までの CPU 時間を、区間ごとに測ったもの。
  *
  * 画素の計算は待ってから次のフレームへ進むので混ざらない。頂点の計算は、CPU 描画のドライバでは「描画命令」に混ざるので、
  * 描画命令と合計のしきい値は、命令を捨てるドライバ (`GALLIUM_NOOP=1 GALLIUM_THREAD=0`) で測ったもので判定する。
  * 逆にそのドライバはデータの写しも省くので、アップロードはふつうのドライバで判定する。
  */
final class FrameTimes(n: Int):
  val all    = Samples("beginFrame〜draw", n)
  /** `beginFrame` の時間。入力で wasm を呼んだなら、その分は「wasm の計算」にも入る。 */
  val input  = Samples("  入力の処理", n)
  val wasm   = Samples("  wasm の計算", n)
  val apply  = Samples("  検証と適用", n)
  val layout = Samples("  レイアウト", n)
  val scene  = Samples("  Scene", n)
  val upload = Samples("  アップロード", n)
  val draw   = Samples("  描画命令", n)

  /** 描き終えたフレームを 1 つ足す。begin は `beginFrame` の時間、frame は `beginFrame` から `endFrame` まで。 */
  def add(ui: Solfege, begin: Long, frame: Long): Unit =
    all.add(frame + ui.drawNs)
    input.add(begin)
    wasm.add(ui.host.wasmNs)
    apply.add(ui.host.applyNs)
    layout.add(ui.layoutNs)
    scene.add(ui.sceneNs)
    upload.add(ui.uploadNs)
    draw.add(ui.drawNs)

  def print(title: String, ui: Solfege): Unit =
    Check.section(s"$title (ノード ${ui.host.tree.nodeCount}、図形 ${ui.scene.count}、描画命令 ${ui.drawCalls})")
    Seq(all, input, wasm, apply, layout, scene, upload, draw).foreach(x => println(x.line))

object FrameTimes:
  /** warm フレーム回してから frames フレーム測り、結果を書き出す。update は毎フレーム、beginFrame の前に呼ぶ。 */
  def measure(s: Screen, title: String, warm: Int, frames: Int)(update: Int => Unit): FrameTimes =
    val t = FrameTimes(frames)
    val ui = s.ui
    var f = 1
    while f <= warm + frames do
      update(f)
      val t0 = Clock.nowNs()
      must(ui.beginFrame(16_667L), "beginFrame")
      val begun = Clock.nowNs() - t0
      must(ui.endFrame(), "endFrame"): Unit
      val frame = Clock.nowNs() - t0
      s.stage.pass()(must(ui.draw(), "draw"))
      s.stage.commit()
      s.stage.finish() // 裏で続くラスタライズを次のフレームの計測に混ぜない
      if f > warm then t.add(ui, begun, frame)
      f += 1
    t.print(title, ui)
    t

  /** p99 が ms ミリ秒以下か。 */
  def within(x: Samples, ms: Double, what: String): Unit =
    Check.perf(x.pct(99) <= ms * 1e6, f"$what ≤${ms}ms (p99 ${x.pct(99) / 1e6}%.4f ms)")
