package solfege.i2

import scala.util.Random

import solfege.game.{Launcher, Solfege}
import solfege.gfx.*
import solfege.host.*
import solfege.ir.*
import solfege.kit.*
import solfege.stage.*

object Verify:
  import Check.{must, section}

  private val scenes = Vector(1 -> "shapes", 2 -> "clips", 3 -> "order", 4 -> "images", 5 -> "hud")

  def run(wasm: Array[Byte], args: Args): Unit =
    val stage = Main.openStage(args, validate = true)
    png()
    val s = Screen(stage, Main.start(wasm))
    drawings(s, args)
    idle(s)
    survives(s)
    misuse(stage, s.ui)
    must(s.ui.shutdown(), "shutdown")
    random(stage)
    atlasChurn(stage)
    slots(stage, wasm)
    stage.noProblems("全体")
    stage.close()

  private def png(): Unit =
    section("PNG の読み込み")
    for (name, im) <- Vector("icons" -> Pictures.icons, "disc" -> Pictures.disc) do
      Check(Png.decode(Png.encode(im)).exists(b => b.width == im.width && b.rgba.sameElements(im.rgba)), s"$name: 書いて読むと同じ画素になる (透明な画素の色も残る)")
    Check(Png.decode(Array[Byte](1, 2, 3)).isLeft && Png.decode(Array.empty).isLeft, "壊れたファイルは理由つきで断る")
    Check(Png.decode(Png.encode(Pictures.disc).dropRight(200)).isLeft, "途中で切れたファイルは理由つきで断る")

  // ---- ピクセルスモークとゴールデン画像 ----
  private def drawings(s: Screen, args: Args): Unit =
    val stage = s.stage
    val golden = Golden.of(args, "i2", stage.backend)
    section(s"wasm の UI → 画素 (${golden.rule})")
    val hud = new Array[Long](60)
    for i <- 0 until 20 do
      hud(i * 3) = i * 5L
      hud(i * 3 + 1) = 95L
      hud(i * 3 + 2) = 0x40a0e0ffL + i * 0x08000000L
    must(s.ui.topics.put(Main.units, hud), "put")
    for (n, name) <- scenes do
      s.show(n)
      s.ok(): Unit
      val im = stage.read()
      println(s"$name: ノード ${s.ui.host.tree.nodeCount}, 図形 ${s.ui.scene.count}, 描画命令 ${s.ui.drawCalls}")
      Smoke(name, im)
      golden(name, im)
      stage.noProblems(name)

  private def idle(s: Screen): Unit =
    section("変化のないフレーム")
    val before = s.stage.read()
    val r = s.ok()
    Check(!r.uiRan && !s.ui.repainted, "UI も場面の組み立ても動かない")
    Check(Diff.of(before, s.stage.read(), 0).pixels == 0, "それでも同じ絵が出る")
    // 別の大きさのパスへ描く
    must(s.ui.beginFrame(16_667L), "beginFrame")
    must(s.ui.endFrame(), "endFrame"): Unit
    s.stage.pass()(must(s.ui.draw(320, 240), "draw"))
    s.stage.commit()
    val half = s.stage.read()
    def at(im: ImageData, x: Int, y: Int) = Pixel.at(im, x, y)
    val same = (for y <- 20 until 220 by 20; x <- 20 until 300 by 20 yield Pixel.near(at(half, x, y), at(before, x * 2, y * 2), 40)).count(identity)
    Check(same >= 140 * 9 / 10, s"半分の大きさのパスにも描ける ($same / 140 点が一致)")
    Check(at(half, 600, 440) == Pixel.background, "パスの外側には描かない")

  private def survives(s: Screen): Unit =
    section("UI が止まっても画面は消えない (SPEC §15.3)")
    s.show(1)
    s.ok(): Unit
    val before = s.stage.read()
    s.show(1, stop = true)
    val r = s.frame()()
    Check(r.left.exists(_.isInstanceOf[SolfegeError.UiFault]), s"無限ループは制限時間で止まる (${r.left.map(_.message).left.getOrElse("止まらない")})")
    Check(Diff.of(before, s.stage.read(), 0).pixels == 0, "止まったフレームも、最後の画面のまま")
    s.show(1)
    var tries = 0
    while tries < 5 && s.frame()().isLeft do tries += 1
    Check(tries < 5 && Diff.of(before, s.stage.read(), 0).pixels == 0, "作り直した UI が同じ画面を描く")
    s.stage.noProblems("復旧")

  private def misuse(stage: Stage, ui: Solfege): Unit =
    section("呼ぶ順序の誤り")
    def failed(r: Result[SolfegeError, Any]): Boolean = r.left.exists {
      case SolfegeError.GfxFailed(_) => true
      case _                         => false
    }
    must(ui.beginFrame(16_667L), "beginFrame")
    stage.pass()(Check(failed(ui.endFrame()), "endFrame をレンダーパスの中で呼ぶ → GfxFailed"))
    stage.commit()
    stage.pass()(Check(failed(ui.draw()), "endFrame を呼ばずに draw → GfxFailed"))
    stage.commit()
    must(ui.beginFrame(16_667L), "beginFrame")
    must(ui.endFrame(), "endFrame"): Unit
    Check(failed(ui.draw()), "draw をレンダーパスの外で呼ぶ → GfxFailed")
    stage.pass()(must(ui.draw(), "draw"))
    must(ui.beginFrame(16_667L), "beginFrame")
    Check(failed(ui.endFrame()), "sg_commit の前に次の endFrame → GfxFailed")
    stage.commit()
    must(ui.beginFrame(16_667L), "beginFrame")
    Check(ui.endFrame().isRight, "次のフレームからは元どおり")
    stage.pass()(must(ui.draw(), "draw"))
    stage.commit()
    stage.noProblems("順序の誤り")

  // ---- 参照実装との比較 ----
  private def random(stage: Stage): Unit =
    section("でたらめな場面 20 枚 × 300 図形を、CPU の参照実装と比べる")
    val gfx = SokolGfx.create().fold(e => throw IllegalStateException(e), identity)
    val scene = Scene()
    var worst = Diff(0, 0, 1)
    var batches = 0
    for seed <- 1 to 20 do
      val ops = Op.random(Random(seed), 300, stage.width, stage.height)
      Op.feed(ops, scene, stage.width, stage.height)
      batches += scene.batchCount
      val r = gfx.upload(scene)
      stage.pass()(Check.quiet(r.flatMap(_ => gfx.draw(scene, stage.width, stage.height)).isRight, s"seed $seed を描く"))
      stage.commit()
      val d = Diff.of(stage.read(), Reference.render(ops, stage.width, stage.height, Stage.Background), 3)
      if d.pixels > worst.pixels || d.max > worst.max then worst = Diff(math.max(d.pixels, worst.pixels), math.max(d.max, worst.max), d.total)
    println(s"バッチは平均 ${batches / 20}")
    Check(worst.ratio <= 0.0005, s"どの場面も参照実装と一致 (成分の差 3 まで許容。いちばん悪い場面: $worst)")
    gfx.close()
    stage.noProblems("でたらめな場面")

  /** 上限より多い画像を順に使い、入れ替えながら正しい絵が出るか。 */
  private def atlasChurn(stage: Stage): Unit =
    section("画像の入れ替え (上限 1 MiB に 256 × 256 の画像 8 枚)")
    val gfx = SokolGfx.create(8).fold(e => throw IllegalStateException(e), identity)
    val pool = AtlasPool(gfx, 1L << 20)
    val colors = Vector.tabulate(8)(i => 0x102030 + i * 0x181410)
    for i <- 0 until 8 do
      val px = Array.tabulate(256 * 256 * 4)(k => (if k % 4 == 3 then 255 else colors(i) >>> (16 - k % 4 * 8)).toByte)
      Check.quiet(pool.register(i, ImageData(256, 256, px)).isRight, s"画像 $i の登録")
    val scene = Scene()
    var bad = 0
    var peak = 0L
    for f <- 0 until 64 do
      val show = Vector(f % 8, (f * 3 + 1) % 8, (f * 5 + 2) % 8).distinct
      scene.begin(stage.width, stage.height)
      for (a, k) <- show.zipWithIndex do scene.box(k * 100f, 0f, 90f, 90f, -1, 0, 0f, 0f, 1f, a, 0f, 0f, 256f, 256f): Unit
      scene.finish()
      Check.quiet(pool.prepare(scene).flatMap(_ => gfx.upload(scene)).isRight, s"フレーム $f の用意")
      peak = math.max(peak, pool.usedBytes)
      stage.pass()(Check.quiet(gfx.draw(scene, stage.width, stage.height).isRight, s"フレーム $f を描く"))
      stage.commit()
      val im = stage.read()
      for (a, k) <- show.zipWithIndex if Pixel.at(im, k * 100 + 45, 45) != colors(a) do bad += 1
    Check(bad == 0 && peak <= (1L << 20), s"64 フレームとも正しい画像が出て、上限を超えない (最大 $peak バイト)")
    gfx.close()
    stage.noProblems("画像の入れ替え")

  /** sokol の画像の枠を、残り 1 つもなくなるまで使う。UI が画像をすべて並べても、文字を出しても、足りなくなってはいけない。 */
  private def slots(stage: Stage, wasm: Array[Byte]): Unit =
    // 既定の 128 から、描画先の 1 枚と、Solfege が自分で使う 2 枚を引いた数
    val most = 125
    section(s"sokol の画像の枠を使い切る (画像 $most 枚)")
    def start(n: Int) = Launcher.start(Main.config.copy(atlases = Vector.tabulate(n)(i => s"a$i")), wasm)
    def color(i: Int) = 0x204060 + i * 0x010101
    def dot(c: Int) = ImageData(1, 1, Array((c >>> 16).toByte, (c >>> 8).toByte, c.toByte, 255.toByte))
    // 断ったときも、閉じたときも、取った枠を返していなければ、2 度目は始められない
    for round <- 1 to 2 do
      Check(start(most + 1).left.exists(_.message.contains("image_pool_size")), s"$round 度目: 1 枚でも多ければ、始めに理由つきで断る")
      stage.forget()
      val s = Screen(stage, must(start(most), "start"))
      for i <- 0 until most do must(s.ui.setAtlas(s"a$i", dot(color(i))), s"a$i")
      s.show(6)
      s.settle()
      val im = stage.read()
      val wrong = (0 until 200).filter(i => Pixel.at(im, i % 20 * 32 + 12, i / 20 * 32 + 12) != (if i < most then color(i) else Pixel.background))
      Check(wrong.isEmpty, s"$round 度目: すべての画像が 1 画面に出る (違うもの: ${wrong.mkString(" ")})")
      val ink = (for y <- 400 until 440; x <- 20 until 220 if Pixel.at(im, x, y) == 0xffffff yield 1).sum
      Check(ink > 50, s"$round 度目: 後から来た文字も出る (白い画素 $ink)")
      must(s.ui.shutdown(), "shutdown")
      stage.noProblems(s"$round 度目")

/** 位置ごとの色の期待値。UI のコード (examples/i2/ui) の数字から決まるもの。 */
object Smoke:
  import Pixel.{background, mix, near}

  private val Red    = 0xe04040
  private val Green  = 0x40c060
  private val Blue   = 0x4080e0
  private val Yellow = 0xe0c040
  private val White  = 0xffffff
  private val Panel  = 0x303848
  private val bg     = background

  private val expected: Map[String, Seq[(Int, Int, Int, String)]] = Map(
    "shapes" -> Seq(
      (21, 21, Red, "四角の内側の角"), (20, 20, Red, "四角の左上の画素"), (19, 30, bg, "四角のすぐ左"), (119, 40, Red, "四角の右端の画素"), (120, 40, bg, "四角のすぐ右"),
      (100, 60, mix(Blue, Red, 128 / 255.0), "半透明の重なり"), (150, 100, mix(Blue, bg, 128 / 255.0), "半透明"),
      (181, 21, bg, "角丸の外側"), (230, 50, Green, "角丸の内側"), (182, 92, bg, "半径は高さの半分で頭打ち"), (379, 110, Yellow, "半円の右端"), (330, 50, White, "円"),
      (20, 130, White, "1px の枠"), (21, 131, Panel, "1px の枠の内側"), (97, 137, Red, "8px の枠"), (98, 138, Panel, "8px の枠の内側"),
      (260, 170, bg, "枠だけの箱の中"), (305, 170, mix(White, Red, 128 / 255.0), "半透明の枠の下に地がある"),
      (30, 210, mix(White, bg, 0.5), "不透明度"), (60, 240, mix(Red, mix(White, bg, 0.5), 0.5), "不透明度は図形ごとに掛かる (子は親の地と混ざる)"),
      (110, 240, mix(Red, mix(White, bg, 0.5), 0.25), "入れ子の不透明度は掛け合わせる"),
      (200, 210, White, "1px の横線"), (200, 209, bg, "横線の上"), (200, 211, bg, "横線の下"), (160, 230, White, "1px の縦線"), (170, 220, White, "1px の点"), (171, 220, bg, "点の隣"),
      (0, 330, Blue, "画面の左端"), (639, 330, Blue, "画面の右端"), (330, 479, Blue, "画面の下端"),
      (400, 30, Red, "3 等分の左端"), (466, 30, Red, "1/3 の境目の左"), (467, 30, Green, "1/3 の境目の右"), (533, 30, Blue, "2/3 の境目の右"), (599, 30, Blue, "3 等分の右端"),
      (584, 154, Green, "右下からの距離"), (585, 154, Panel, "右の余白"), (490, 140, Green, "幅は枠の内側の 50%"), (489, 140, Panel, "割合の大きさの左の外")
    ),
    "clips" -> Seq(
      (41, 70, White, "枠は子に隠れない"), (44, 70, Red, "左で切れる"), (275, 70, Green, "右の枠のすぐ内側"), (278, 70, White, "右の枠"), (150, 44, Blue, "上で切れる"), (150, 214, Yellow, "下で切れる"), (150, 222, bg, "下へはみ出さない"),
      (200, 140, Red, "入れ子の中"), (193, 140, Panel, "入れ子の左の外"), (270, 185, Green, "入れ子の右下"),
      (470, 120, Blue, "hidden でなければ親の外にも描く"), (470, 200, bg, "全部が隠れる子"), (510, 170, bg, "大きさ 0 の切り抜き"),
      (60, 280, Panel, "3 段: 外側"), (100, 320, Blue, "3 段: 中"), (100, 345, Yellow, "3 段: 内側"), (100, 395, Red, "3 段: いちばん内側"), (239, 395, Red, "3 段: 右端で切れる"), (240, 395, bg, "3 段: 右の外")
    ),
    "order" -> Seq(
      (350, 30, Blue, "Base 層"), (400, 60, Red, "Popup は Base の上"), (440, 90, Green, "Tooltip は Popup の上"),
      (25, 24, Red, "列の最初"), (250, 130, Blue, "列の途中の四角が、前の画像の上に来る"),
      (365, 265, mix(Red, bg, 128 / 255.0), "半透明 1 枚"),
      (430, 320, mix(Green, mix(Red, bg, 128 / 255.0), 128 / 255.0), "半透明 2 枚"),
      (410, 320, mix(Blue, mix(Green, mix(Red, bg, 128 / 255.0), 128 / 255.0), 128 / 255.0), "半透明 3 枚"),
      (60, 250, Green, "一覧の印"), (300, 250, Panel, "一覧の地"), (300, 270, 0x283040, "一覧の地 (奇数行)")
    ),
    "images" -> Seq(
      (20, 20, 0xffffff, "等倍: 左上の画素"), (21, 20, 0x000000, "等倍: 隣の画素"), (44, 20, 0x000080, "等倍: 2 番目の絵の左上"), (59, 35, 0xffff80, "等倍: 2 番目の絵の右下"),
      (199, 129, 0xffff80, "拡大: 右下の角。隣の絵がにじまない"), (120, 50, 0x000080, "拡大: 左上の角"), (320, 60, 0x20c0c0, "拡大: 4 番目の上半分"), (399, 120, 0xc020c0, "拡大: 4 番目の右下"),
      (22, 152, 0x808080, "色付け"), (121, 151, bg, "角丸の外"), (260, 152, White, "画像の枠"), (330, 160, mix(0x20c0c0, bg, 0.5), "半透明の画像"),
      (52, 292, White, "円の中心"), (20, 260, bg, "透明な画素の色は出ない"), (180, 340, White, "拡大した円の中心"), (102, 262, bg, "拡大しても、透明な画素の色は出ない"),
      (292, 272, Yellow, "縮小と色付け"), (370, 310, mix(Red, White, 192 / 255.0), "半透明の色付け"), (470, 290, bg, "登録していないアトラスは透明"),
      (440, 150, 0x3d3d80, "切り抜いた画像の左上 (隣の画素と 0.4 : 0.6 で混ざる)")
    ),
    "hud" -> Seq(
      (12, 70, mix(Panel, bg, 0.5), "HP 0 の札 (不透明度 0.5)"),
      (500, 440, Panel, "HP 満タンの札"),
      (560, 432, Green, "HP 満タンの棒")
    )
  )

  def apply(name: String, im: ImageData): Unit =
    val bad = expected.getOrElse(name, Nil).filterNot((x, y, c, _) => near(Pixel.at(im, x, y), c, 2))
    Check(bad.isEmpty, s"$name: ピクセルスモーク ${expected.getOrElse(name, Nil).size} 点")
    bad.foreach((x, y, c, what) => println(f"    ($x%d, $y%d) $what: 期待 $c%06x、実際 ${Pixel.at(im, x, y)}%06x"))
