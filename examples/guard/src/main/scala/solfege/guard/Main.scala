package solfege.guard

import solfege.game.*
import solfege.gfx.*
import solfege.host.*
import solfege.ir.*
import solfege.kit.*
import solfege.kit.Check.must
import solfege.layout.YogaLayout
import solfege.text.{NativeFontEngine, TextEngine}

/** 信頼できない UI に、host がどれだけの仕事とメモリを使わされるか (SPEC §9)。
  *
  * 使い方: guard [名前の一部...] [--frames N] [--part k --parts n] [--fonts <dir>]
  *
  * wasm は通さず、wasm から届きうるパッチの列をそのまま作って渡す。文字・レイアウト・木は本物で、GPU だけは偽物なので、
  * どの環境でも動く。手間は回数で数えて抑えているので、時間は機械の速さによる。ここで見るのは、どの攻撃でも、止まったように
  * 見えるほど (`Hang`) にはならないこと。
  */
object Main:
  def main(raw: Array[String]): Unit =
    val args = Args(raw)
    val dir  = args.get("fonts").getOrElse("deps/vendor")
    val mplus = Io.read(s"$dir/mplus1p-regular/MPLUS1p-Regular.ttf")
    val noto  = Io.read(s"$dir/notosansjp/NotoSansJP-wght.ttf")
    def font(a: Attack) = if a.kerned then noto else mplus
    val part = args.int("part", 0)
    val some = Attacks.all.zipWithIndex.collect {
      case (a, i) if i % args.int("parts", 1) == part && (args.positional.isEmpty || args.positional.exists(a.name.contains(_))) => a
    }
    some.foreach(a => Bout(a, font(a)).run(args.int("frames", a.frames)))
    some.filter(_.refused.nonEmpty).foreach(a => Bout(a, font(a)).leave())
    Check.finish()

/** 何もしない GPU。画像は、送られた量だけを数える。 */
private final class Nowhere(refuse: Boolean) extends Gfx:
  var images = 0
  var bytes  = 0L
  def loadAtlas(atlas: Int, image: ImageData): Either[String, Unit] =
    images += 1
    bytes += image.rgba.length
    if refuse then Left(s"アトラス $atlas を受け取れません") else Right(())
  def unloadAtlas(atlas: Int): Unit = ()
  def uploadGlyphs(pages: GlyphPages): Either[String, Unit] =
    pages.clean()
    Right(())
  def upload(scene: Scene): Either[String, Unit] = Right(())
  def draw(scene: Scene, width: Int, height: Int): Either[String, Int] = Right(scene.batchCount)
  def close(): Unit = ()

/** 攻撃 1 つと、その相手をする host。 */
final class Bout(attack: Attack, font: Array[Byte]):
  import Bout.*
  private val cfg  = HostConfig(limits = attack.limits, fonts = Vector("font"), atlases = Vector.tabulate(attack.images)(i => s"image $i"))
  private var skip = 0L // 再起動の待ち時間を飛ばすために進めた時間
  private def now(): Long = Clock.nowNs() + skip

  // ---- UI の側 ----
  private var todo  = Iterator.empty[Patch].buffered
  private val one   = PatchBuffer()
  private var turns = 0 // 画面ができてから動かした回数
  private var built = false
  private val rogue = Rogue() { t =>
    val p = Pen(t.gen)
    t.bits = Abi.EndFrameBit.WantsNextFrame
    if t.full && attack.resend then
      val ps = attack.build(p).toVector
      t.begin(ps.count { case _: Patch.Add => true; case _ => false })
      t.send(ps*)
      t.end()
      built = true
    else if attack.resend then
      t.begin()
      t.lost = 1
    else if t.full then
      t.begin()
      t.end()
      todo = attack.build(p).buffered
      built = false
      turns = 0
    else
      t.begin()
      if todo.hasNext then
        // 送れるだけ送る。文字列は途中で分けられない
        while todo.hasNext && { one.clear(); PatchCodec.encode(todo.head, one); t.out.length + one.length <= cfg.limits.maxPatches } do t.send(todo.next())
      else
        built = true
        t.send(attack.each(p, turns).toSeq*)
        turns += 1
    if t.out.length > cfg.limits.maxPatches then throw IllegalStateException(s"${attack.name}: ${t.out.length} 個のパッチは wasm から届かない")
  }

  // ---- host の側 ----
  private val engine = must(NativeFontEngine.create().left.map(SolfegeError.InitFailed(_)), "フォント")
  private val text   = TextEngine(engine)
  private val layout = must(YogaLayout.create(TextMeasure(text)).left.map(SolfegeError.LayoutFailed(_)), "レイアウト")
  private val gpu    = Nowhere(attack.unplaceable)
  private val ui     = Solfege(SolfegeHost(rogue, cfg, () => now()), layout, text, gpu, () => now())
  private var faults = Vector.empty[SolfegeError]
  ui.host.onUiFault = (e, _) => faults :+= e
  must(ui.init(), "init")
  must(ui.setFont("font", font), "setFont")
  private val picture = ImageData(512, 512, new Array[Byte](1 << 20))
  cfg.atlases.foreach(n => must(ui.setAtlas(n, picture), "setAtlas"))

  // いちばん重かったフレーム
  private var worst = Cost(0L, 0L, 0L, 0L, 0L, "")
  private var tree  = 0L
  private var place = 0L
  private var memory = 0L
  private var images = 0  // 1 フレームに送った画像の数
  private var sent   = 0L // 1 フレームに送った画素のバイト数

  private def frame(): Long =
    val es = if built then attack.input(turns) else Nil
    es.foreach(e => Check.quiet(must(ui.injectEvent(e), "injectEvent"), s"$e を受け取れない"))
    val when = if built then "" else " (組み立て)"
    gpu.images = 0
    gpu.bytes = 0L
    val t0 = Clock.nowNs()
    must(ui.beginFrame(16_667L), "beginFrame")
    val t1 = Clock.nowNs()
    ui.endFrame(): Unit
    must(ui.draw(), "draw")
    val all = Clock.nowNs() - t0
    if all > worst.all then worst = Cost(all, t1 - t0, ui.host.applyNs, ui.layoutNs, ui.sceneNs, when)
    tree = math.max(tree, ui.host.tree.lastWork)
    place = math.max(place, layout.work)
    memory = math.max(memory, Clock.memoryKiB())
    images = math.max(images, gpu.images)
    sent = math.max(sent, gpu.bytes)
    all

  def run(frames: Int): Unit =
    val times = Samples(attack.name, frames)
    val start = Clock.memoryKiB()
    attack.refused match
      case Some(why) =>
        var n = 0
        while ui.host.health != UiHealth.Stopped && n < 1_000 do
          times.add(frame())
          skip += 1_000_000_000L
          n += 1
        println(s"  $worst")
        Check(ui.host.gaveUp.exists(_.message.contains(why)), s"${attack.name}: 断って、作り直しても同じなら諦める (${ui.host.gaveUp.fold("動き続けた")(_.message)})")
        Check.quiet(faults.length == cfg.restart.maxRestarts + 1, s"${attack.name}: 止めた回数が ${faults.length}")
      case None =>
        while !built && faults.isEmpty do frame(): Unit
        var n = 0
        val until = Clock.nowNs() + attack.seconds * 1_000_000_000L
        while n < frames && (n < 4 || Clock.nowNs() < until) do
          times.add(frame())
          n += 1
        println(s"  $worst")
        println(f"  続けたとき: 中央 ${times.pct(50) / 1e6}%.1f ms ($n フレーム)  ノード ${ui.host.tree.nodeCount}  図形 ${ui.scene.count}  描画命令 ${ui.drawCalls}  塗り ${ui.scene.cover / (1 << 20)}%.0f 面")
        Check(faults.isEmpty, s"${attack.name}: 上限の内側なら動き続ける${faults.headOption.fold("")(e => s" (${e.message})")}")
    println(s"  手間: 木 $tree、レイアウト $place、文字 ${ui.host.tree.textLength} バイト  メモリ ${start / 1024} → いちばん多いとき ${memory / 1024} MiB")
    Check.quiet(ui.host.tree.checkInvariants().isEmpty, s"${attack.name}: ${ui.host.tree.checkInvariants()}")
    Check(worst.all < Hang, f"${attack.name}: 1 フレームは必ず終わる (最大 ${worst.all / 1e6}%.1f ms)")
    Check(memory - start < attack.memory * 1024L, s"${attack.name}: メモリを使い切らない (増えた量 ${math.max(0L, memory - start) / 1024} MiB)")
    if attack.images > 0 then
      Check(images > 0 && images <= attack.images && sent <= (cfg.atlasBudgetMiB.toLong << 20), s"${attack.name}: 1 フレームに送る画像は、同じものを 1 度まで、合わせて上限まで (最大 $images 枚、${sent >> 20} MiB)")
    must(ui.shutdown(), "shutdown")

  /** UI の停止を知らされたゲームが、その場で (`onUiFault` の中から) 片付けようとする。
    *
    * 知らせは、host が画面を作っている途中にも届く。そこで片付けると、続きの処理が、解放したものを使ってしまう。
    * 断られて、フレームの後で片付けられるのが正しい。
    */
  def leave(): Unit =
    var tries = Vector.empty[Result[SolfegeError, Unit]]
    ui.host.onUiFault = (e, _) =>
      faults :+= e
      tries :+= ui.shutdown()
    var n = 0
    while ui.host.health != UiHealth.Stopped && n < 1_000 do
      frame(): Unit
      skip += 1_000_000_000L
      n += 1
    val refused = tries.count { case Left(_: SolfegeError.InvalidState) => true; case _ => false }
    Check(ui.host.health == UiHealth.Stopped && refused == tries.length && refused > 0,
      s"${attack.name}: 停止の知らせの中からは片付けられない (${tries.length} 回のうち $refused 回を断った)")
    must(ui.shutdown(), "shutdown")

/** 1 フレームにかかった時間の内訳。 */
private final case class Cost(all: Long, input: Long, apply: Long, layout: Long, scene: Long, when: String):
  override def toString: String =
    f"いちばん重いフレーム$when: ${all / 1e6}%.1f ms = 入力 ${input / 1e6}%.1f + 適用 ${apply / 1e6}%.1f + レイアウト ${layout / 1e6}%.1f + 場面 ${scene / 1e6}%.1f + UI の側"

private object Bout:
  /** 止まったのと同じとみなす時間。 */
  inline val Hang = 2_000_000_000L
