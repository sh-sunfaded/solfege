package solfege.i3

import solfege.host.Clock
import solfege.ir.Utf8Text
import solfege.kit.*
import solfege.stage.*
import solfege.text.*

/** 文字の入った画面のフレーム時間と、部品ごとの費用。 */
object Bench:
  import Check.{must, section}
  import FrameTimes.within

  def run(wasm: Array[Byte], fonts: Fonts, args: Args): Unit =
    val frames = args.int("frames", 5000)
    val warm = math.min(1000, frames / 4)
    val texts = Texts(fonts)
    parts(fonts, texts)
    val stage = Main.openStage(args, validate = false)
    val s = Screen(stage, Main.start(wasm, fonts))
    val hud = new Array[Long](60)
    def feed(f: Int): Unit =
      var i = 0
      while i < 20 do
        hud(i * 3) = (f * 7L + i * 13L) % 1000L + 1L
        hud(i * 3 + 1) = 1000L
        hud(i * 3 + 2) = ((f * 0x010203L + i * 0x111L) & 0xffffffL) << 8 | 0xffL
        i += 1
      must(s.ui.topics.put(Main.units, hud), "put")

    s.show(4)
    feed(0)
    s.settle()
    val idle = FrameTimes.measure(s, "変化なし (HUD)", warm, frames)(_ => ())
    val busy = FrameTimes.measure(s, "HUD 100 ノードすべてが毎フレーム変わる (文字 40 個のうち 20 個は文字列、20 個は色)", warm, frames)(feed)
    within(busy.layout, 0.2, "レイアウト")
    within(busy.scene, 0.2, "Scene")
    within(busy.upload, 0.05, "アップロード")
    if stage.cpuDriver then println("参考: 描画命令に頂点の計算が混ざるドライバなので、描画命令と合計のしきい値は判定しない")
    else
      within(busy.draw, 0.05, "描画命令")
      within(busy.all, 0.8, "HUD の更新の合計")
      within(idle.all, 0.05, "変化なしのフレーム")

    // ここから下は予算を決めていない。画面を開くときや初めて出る字の、1 回だけの費用
    val lines = Texts.story.split("。").filter(_.length > 4)
    def tell(text: String): Unit = must(s.ui.topics.put(Main.story, Utf8Text.of(text)), "put")
    for (scene, how) <- Vector(5 -> "UI は Utf8Text で受ける", 7 -> "UI は String で受ける") do
      s.show(scene)
      val _ = FrameTimes.measure(s, s"長い文章が毎フレーム入れ替わる (字形の絵はそろっている、$how)", 40, math.min(frames, 1000)) { f =>
        tell(lines.indices.map(i => lines((i * 7 + f) % lines.length)).mkString("。") + f)
      }
    s.show(5)
    val _ = FrameTimes.measure(s, "初めて出る 16px の漢字 100 字が毎フレーム", 0, 180)(f => tell(texts.kanji(f * 100, 100)))
    s.show(6)
    val _ = FrameTimes.measure(s, "初めて出る 40px の漢字 10 字が毎フレーム (SDF は別のスレッド)", 0, 180)(f => tell(texts.kanji(f * 10, 10)))
    must(s.ui.shutdown(), "shutdown")
    stage.close()

  /** 部品だけの費用。 */
  private def parts(fonts: Fonts, texts: Texts): Unit =
    section("部品ごとの費用")
    val engine = NativeFontEngine.create().fold(e => throw IllegalStateException(e), identity)
    def time(what: String, n: Int, unit: String)(f: => Unit): Unit =
      val t0 = Clock.nowNs()
      f
      val dt = Clock.nowNs() - t0
      println(f"$what%-44s ${dt / 1e3 / n}%9.2f µs/$unit  (n=$n)")
    for ((name, data, i) <- Vector(("M PLUS 1p Regular", fonts.mplus, 0), ("Noto Sans JP 400", fonts.noto, 1))) do
      time(s"$name: 読み込み (${data.length / 1024} KiB)", 20, "回")(for _ <- 0 until 20 do engine.load(i, data, 400).fold(e => throw IllegalStateException(e), identity): Unit)
      val utf8 = texts.kanji(0, 1000).getBytes("UTF-8")
      val buf  = GlyphBuffer()
      time(s"$name: 整形 (1000 字の和文)", 20 * 1000, "字") {
        for _ <- 0 until 20 do
          buf.count = 0
          engine.shape(i, 0x48697261, utf8, utf8.length, 0, utf8.length, true, buf)
      }
      val glyphs = (0 until buf.count).map(buf.glyphs(_)).filter(_ != 0).distinct.toArray
      val image  = GlyphImage()
      for size <- Vector(14, 24, 31) do
        time(s"$name: 濃さの絵 ${size}px (ヒントあり)", glyphs.length, "字")(for g <- glyphs do engine.render(i, g, size.toFloat, 0, true, image))
      time(s"$name: 代用の濃さの絵 48px (ヒントなし)", glyphs.length, "字")(for g <- glyphs do engine.render(i, g, 48f, 0, false, image))
      val few  = glyphs.take(200)
      var left = 0
      time(s"$name: 距離の絵を頼む", few.length, "字")(for g <- few do if engine.requestSdf(i, g) then left += 1)
      val done = SdfImage()
      time(s"$name: 距離の絵ができるまで (別のスレッド)", few.length, "字") {
        while left > 0 do if engine.takeSdf(done) then left -= 1 else Thread.sleep(1)
      }
    engine.close()
