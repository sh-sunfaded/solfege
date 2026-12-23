package solfege.i3

import solfege.game.Solfege
import solfege.gfx.*
import solfege.host.*
import solfege.ir.Utf8Text
import solfege.kit.*
import solfege.stage.*
import solfege.text.{Answers, NativeFontEngine, TextEngine, TextStyle}

object Verify:
  import Check.{must, section}

  private val scenes = Vector(1 -> "sizes", 2 -> "layout", 3 -> "mixed", 4 -> "hud", 5 -> "story")

  def run(wasm: Array[Byte], fonts: Fonts, args: Args): Unit =
    Answers.run(args.get("answers").getOrElse("examples/i3/answers/shaping.txt"), Map("mplus" -> fonts.mplus, "noto" -> fonts.noto))
    val texts  = Texts(fonts)
    val stage  = Main.openStage(args, validate = true)
    val golden = Golden.of(args, "i3", stage.backend)
    Outline.run(stage, fonts)
    noProblems(stage, "輪郭との比較")
    val s = Screen(stage, Main.start(wasm, fonts))
    drawings(s, golden)
    idle(s)
    offFrame(s, texts)
    replace(s, fonts)
    must(s.ui.shutdown(), "shutdown")
    churn(stage, fonts, texts)
    gaveUp(stage, wasm, fonts, golden)
    noProblems(stage, "全体")
    stage.close()

  private def noProblems(stage: Stage, what: String): Unit =
    val n = stage.problems
    Check(n == 0, s"$what: sokol の検査と GPU のエラーが 0 件")
    if n != 0 then println(stage.log)
    stage.clearLog()

  // ---- ゴールデン画像 ----
  private def drawings(s: Screen, golden: Golden): Unit =
    section(s"wasm の UI → 画素 (${golden.rule})")
    val hud = new Array[Long](60)
    for i <- 0 until 20 do
      hud(i * 3) = i * 5L
      hud(i * 3 + 1) = 95L
      hud(i * 3 + 2) = 0x40a0e0ffL + i * 0x08000000L
    must(s.ui.topics.put(Main.units, hud), "put")
    must(s.ui.topics.put(Main.story, Utf8Text.of(Texts.story)), "put")
    for (n, name) <- scenes do
      s.show(n)
      s.settle()
      val im = s.stage.read()
      println(s"$name: ノード ${s.ui.host.tree.nodeCount}, 図形 ${s.ui.scene.count}, 描画命令 ${s.ui.drawCalls}")
      if name == "layout" then placement(im)
      golden(name, im)
      noProblems(s.stage, name)

  /** 背景と違う色の画素がある範囲 (左, 上, 右, 下)。右と下は含まない。なければ None。 */
  private def ink(im: ImageData, x0: Int, y0: Int, x1: Int, y1: Int, ground: Int = Stage.Background): Option[(Int, Int, Int, Int)] =
    var (l, t, r, b) = (Int.MaxValue, Int.MaxValue, -1, -1)
    for y <- math.max(0, y0) until math.min(im.height, y1); x <- math.max(0, x0) until math.min(im.width, x1) do
      val i = (y * im.width + x) * 4
      if (0 until 3).exists(k => math.abs((im.rgba(i + k) & 0xff) - (ground >>> (24 - 8 * k) & 0xff)) > 24) then
        l = math.min(l, x); t = math.min(t, y); r = math.max(r, x + 1); b = math.max(b, y + 1)
    if r < 0 then None else Some((l, t, r, b))

  /** 「layout」の文字が、枠に対して正しい側にあるか (数字は examples/i3/ui のもの)。 */
  private def placement(im: ImageData): Unit =
    val center = ink(im, 502, 232, 628, 268)
    Check(center.exists((l, _, r, _) => math.abs((l - 500) - (630 - r)) <= 3), s"layout: 中央寄せの左右の余白が同じ ($center)")
    val end = ink(im, 502, 282, 628, 318)
    Check(end.exists((l, _, r, _) => r >= 624 && l > 530), s"layout: 右寄せは右の枠に着く ($end)")
    Check(ink(im, 188, 284, 199, 311).isEmpty && ink(im, 189, 250, 199, 277).isEmpty, "layout: 折り返さない文字は、幅の外へ出ない")
    val dots = ink(im, 170, 252, 187, 274)
    Check(dots.exists((_, t, _, b) => b - t <= 6 && t > 258), s"layout: 省略記号が行の終わりにある ($dots)")
    val around = Vector((490, 320, 640, 330), (490, 390, 640, 400), (490, 330, 500, 390), (630, 330, 640, 390)).flatMap(ink(im, _, _, _, _))
    Check(around.isEmpty, "layout: 親の切り抜きの外に文字が出ない")
    Check(ink(im, 339, 230 + 1 + 23, 420, 230 + 1 + 46).isEmpty, "layout: 改行が 2 つ続けば、間に空の行ができる")
    Check(ink(im, 10, 340, 13, 360, 0xe04040ff).isEmpty && ink(im, 14, 336, 94, 364).nonEmpty, "layout: 文字は太い枠の内側から始まる")

  private def idle(s: Screen): Unit =
    section("変化のないフレーム")
    val before = s.stage.read()
    val r = s.ok()
    Check(!r.uiRan && !s.ui.repainted, "UI も場面の組み立ても動かない")
    Check(Diff.of(before, s.stage.read(), 0).pixels == 0, "それでも同じ絵が出る")

  // ---- 距離の絵はフレームの外で作る ----
  private def offFrame(s: Screen, texts: Texts): Unit =
    section("大きな字の用意 (SDF はフレームの外で作る)")
    val n = 100
    s.show(6)
    must(s.ui.topics.put(Main.story, Utf8Text.of(texts.kanji(3000, n))), "put")
    val t0 = Clock.nowNs()
    s.ok(): Unit
    val first = s.ui.layoutNs + s.ui.sceneNs + s.ui.uploadNs
    val asked = s.ui.lettersPending
    val rough = s.stage.read()
    Check(asked >= n * 9 / 10, s"初めて出る 40px の字 $n 個のうち $asked 個は、描いた後もまだできていない (フレームの中では作っていない)")
    var frames = 0
    var slowest = 0L
    while s.ui.lettersPending > 0 && Clock.nowNs() - t0 < 10_000_000_000L do
      Thread.sleep(2)
      s.ok(): Unit
      frames += 1
      slowest = math.max(slowest, s.ui.layoutNs + s.ui.sceneNs + s.ui.uploadNs)
    val all = Clock.nowNs() - t0
    Check(s.ui.lettersPending == 0, f"その後の $frames%d フレームの間に全部届いた (${all / 1e6}%.1f ms、1 字 ${all / 1e6 / asked}%.2f ms)")
    println(f"レイアウト・Scene・アップロードの合計: 代用の絵を描いた最初のフレーム ${first / 1e6}%.3f ms、届いた絵に差し替えるフレーム 最大 ${slowest / 1e6}%.3f ms")
    Check.perf(first <= 10_000_000L && slowest <= 5_000_000L, "どのフレームも、1 字ぶんの SDF を作る時間の数倍に収まる (最初 ≤10ms、差し替え ≤5ms)")
    val fine = s.stage.read()
    val d = Diff.of(rough, fine, 64)
    Check(d.pixels > 0 && d.ratio < 0.05, s"差し替えても、形は大きく変わらない (差 64 超: $d)")
    noProblems(s.stage, "大きな字")

  // ---- フォントの入れ替え ----
  private def replace(s: Screen, fonts: Fonts): Unit =
    section("フォントの入れ替えと、壊れたファイル")
    s.show(1)
    s.settle()
    val before = s.stage.read()
    def refused(data: Array[Byte]) = s.ui.setFont("mplus", data) match
      case Left(SolfegeError.TextFailed("mplus", _)) => true
      case _                                         => false
    val broken = fonts.mplus.clone()
    java.util.Arrays.fill(broken, 0, 4096, 0x5a.toByte)
    Check(refused(Array.empty) && refused(Array.fill[Byte](1000)(1)) && refused(fonts.mplus.take(200)) && refused(broken), "空・でたらめ・途中で切れた・壊れたファイルは TextFailed で断る")
    s.settle()
    Check(Diff.of(before, s.stage.read(), 0).pixels == 0, "断った後も、前のフォントのまま同じ絵が出る")
    def weight(im: ImageData): Long = (0 until im.height).map(y => (330 until im.width).map(x => (im.rgba((y * im.width + x) * 4) & 0xff).toLong).sum).sum
    must(s.ui.setFont("noto", fonts.noto, weight = 900), "noto 900")
    s.settle()
    val black = s.stage.read()
    Check(weight(black) > weight(before) * 11 / 10, s"可変フォントを太さ 900 で読み直すと濃くなる (${weight(before)} → ${weight(black)})")
    must(s.ui.setFont("noto", fonts.noto, weight = 400), "noto 400")
    s.settle()
    Check(Diff.of(before, s.stage.read(), 0).pixels == 0, "太さを戻すと、元と同じ絵になる")
    noProblems(s.stage, "フォントの入れ替え")

  // ---- 字形の板の入れ替え ----
  /** 板 16 枚に入りきらない種類の字を順に出し、入れ替えながら正しい絵が出るか。 */
  private def churn(stage: Stage, fonts: Fonts, texts: Texts): Unit =
    section("字形の板の入れ替え")
    final class Rig:
      private val engine = NativeFontEngine.create().fold(e => throw IllegalStateException(e), identity)
      private val gfx = SokolGfx.create().fold(e => throw IllegalStateException(e), identity)
      private val scene = Scene()
      val text = TextEngine(engine)
      text.load(0, fonts.mplus, 400).fold(e => throw IllegalStateException(e), identity)
      def draw(k: Int): ImageData =
        scene.begin(stage.width, stage.height)
        text.begin()
        val size = 24f + k % 8
        val s = Utf8Text.of(texts.kanji(k * Rig.PerFrame, Rig.PerFrame))
        text.draw(scene, s, TextStyle(size = size), 0f, 0f, stage.width.toFloat, -1)
        scene.finish()
        Check.quiet(text.missing == 0, s"$k 枚目で描けない字がある")
        Check.quiet(gfx.uploadGlyphs(text.pages).flatMap(_ => gfx.upload(scene)).isRight, s"$k 枚目を送る")
        stage.pass()(Check.quiet(gfx.draw(scene, stage.width, stage.height).isRight, s"$k 枚目を描く"))
        stage.commit()
        stage.read()
      def close(): Unit =
        text.close()
        gfx.close()
    object Rig:
      val PerFrame = 220
    val long  = Rig()
    val first = long.draw(0)
    var full  = -1
    var worst = Diff(0, 0, stage.width * stage.height)
    val total = 160
    for k <- 1 until total do
      val im = long.draw(k)
      if full < 0 && long.text.pages.count == GlyphPages.Max then full = k
      if k % 16 == 15 then
        // 同じ場面を、何も描いたことのない側でも描いて比べる
        val fresh = Rig()
        val d = Diff.of(im, fresh.draw(k), Golden.Tolerance)
        if d.max > worst.max then worst = d
        fresh.close()
    Check(full > 0 && full < total * 3 / 4, s"$full 枚目で板 ${GlyphPages.Max} 枚を使い切り、その後は古い板から入れ替えた (字形 ${long.text.renderedCount} 種)")
    // 字が板のどこにあるかで、読み取る位置の丸めが変わる。Direct3D では、となりの画素がわずかに混ざることがある
    Check(worst.pixels == 0, s"入れ替えながら描いた絵は、新しく描き始めたものと同じ (差 ${Golden.Tolerance} まで許容: $worst)")
    Check(Diff.of(first, long.draw(0), 0).pixels == 0, "最初の画面に戻っても同じ絵になる")
    long.close()
    noProblems(stage, "板の入れ替え")

  // ---- UI を諦めた後 ----
  private def gaveUp(stage: Stage, wasm: Array[Byte], fonts: Fonts, golden: Golden): Unit =
    section("UI を諦めた後の画面 (SPEC §15.3)")
    val s = Screen(stage, Main.start(wasm, fonts, Main.config.copy(restart = RestartPolicy(maxRestarts = 0))))
    s.show(4)
    s.settle()
    s.show(1, stop = true)
    val r = s.frame()()
    Check(r.isLeft && s.ui.host.health == UiHealth.Stopped, "無限ループで止まり、再起動の回数を使い切った")
    s.frame()(): Unit
    golden("stopped", stage.read())
    Check(s.frame()().isRight && !s.ui.repainted, "以後は同じ画面を出し続け、フレームは失敗しない")
    must(s.ui.shutdown(), "shutdown")
    noProblems(stage, "諦めた後")

/** 検査に使う文章。 */
final class Texts(fonts: Fonts):
  /** M PLUS 1p にある漢字。番号順に並べると似た形が続くので、飛び飛びに混ぜる。 */
  private val all: Array[Int] =
    val engine = NativeFontEngine.create().fold(e => throw IllegalStateException(e), identity)
    engine.load(0, fonts.mplus, 400).fold(e => throw IllegalStateException(e), identity): Unit
    val found = (0x4e00 to 0x9fff).filter(engine.covers(0, _)).toArray
    engine.close()
    Array.tabulate(found.length)(i => found((i * 1009L % found.length).toInt))

  /** from 番目から n 字の漢字。all.length 字で一巡する。 */
  def kanji(from: Int, n: Int): String =
    val b = java.lang.StringBuilder()
    for i <- 0 until n do b.appendCodePoint(all((from + i) % all.length)): Unit
    b.toString

object Texts:
  /** 宮沢賢治「ポラーノの広場」と夏目漱石「吾輩は猫である」の一節 (著作権の保護期間は終わっている)。 */
  val story: String =
    "あのイーハトーヴォのすきとおった風、夏でも底に冷たさをもつ青いそら、うつくしい森で飾られたモリーオ市、郊外のぎらぎらひかる草の波。\n" +
      "またそのなかでいっしょになったたくさんのひとたち、ファゼーロとロザーロ、羊飼のミーロや、顔の赤いこどもたち、地主のテーモ、山猫博士のボーガント・デストゥパーゴなど、いまこの暗い巨きな石の建物のなかで考えていると、みんなむかし風のなつかしい青い幻燈のように思われます。\n\n" +
      "　吾輩は猫である。名前はまだ無い。\n　どこで生れたかとんと見当がつかぬ。何でも薄暗いじめじめした所でニャーニャー泣いていた事だけは記憶している。吾輩はここで始めて人間というものを見た。しかもあとで聞くとそれは書生という人間中で一番獰悪な種族であったそうだ。"
