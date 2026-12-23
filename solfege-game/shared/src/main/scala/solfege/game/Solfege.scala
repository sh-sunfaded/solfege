package solfege.game

import solfege.gfx.{AtlasPool, Gfx, ImageData, Scene}
import solfege.host.*
import solfege.ir.*
import solfege.layout.LayoutEngine

/** ゲームに組み込む Solfege 一式 (SPEC §5.3 / §6 / §16)。
  *
  * 1 フレームの流れ:
  * {{{
  * ui.beginFrame(dtUs)       // 前のフレームからの時間 (マイクロ秒)
  * ui.topics.put(topic, ...) // ゲームの状態を渡す
  * ui.endFrame()             // UI の計算からアップロードまで。レンダーパスの外で呼ぶ
  * // sg_begin_pass、ゲームの描画
  * ui.draw(width, height)    // ゲームのレンダーパスの中で呼ぶ
  * // sg_end_pass、sg_commit
  * }}}
  *
  * UI が止まっても例外は投げず、最後に描けた画面を出したまま作り直す (SPEC §15.3)。
  */
final class Solfege(val host: SolfegeHost, layout: LayoutEngine, gfx: Gfx, nowNs: () => Long, release: () => Unit = () => ()):
  private val cfg   = host.cfg
  private val pool  = AtlasPool(gfx, cfg.atlasBudgetMiB.toLong << 20)
  private var stale = true // 木は変わっていないが描き直しが要る

  /** 直近に作った場面。 */
  val scene: Scene = Scene()
  private val painter = Painter(host.tree, layout.rects, scene, Look.Plain)

  // ---- 計測用 (直近のフレーム) ----
  /** レイアウトにかかった時間。 */
  var layoutNs = 0L
  /** Scene を作るのにかかった時間。 */
  var sceneNs = 0L
  /** GPU へ送るのにかかった CPU 時間。 */
  var uploadNs = 0L
  /** 描画命令を出すのにかかった CPU 時間。 */
  var drawNs = 0L
  /** 描画命令の数。 */
  var drawCalls = 0
  /** Scene を作り直したか。 */
  var repainted = false

  def init(): Result[SolfegeError, Unit] = host.init()

  /** 画像アトラスを登録する。name は `HostConfig.atlases` に書いた名前。画面に出るときに GPU へ送る。 */
  def setAtlas(name: String, image: ImageData): Result[SolfegeError, Unit] =
    cfg.atlases.indexOf(name) match
      case -1 => Left(SolfegeError.ConfigInvalid("atlases", s"$name は登録されていません"))
      case i =>
        stale = true
        pool.register(i, image).left.map(SolfegeError.GfxFailed(_))

  def beginFrame(dtUs: Long): Result[SolfegeError, Unit] = host.beginFrame(dtUs)

  /** ゲームの状態を UI へ渡す。値は最新のものだけが残り、次の `endFrame` で届く。 */
  def topics: Topics = host.topics

  /** UI を動かして画面を作り、GPU へ送る。レンダーパスの外で呼ぶこと。
    *
    * UI が止まったフレームでも、そのとき見せられる画面を用意してからエラーを返す。
    */
  def endFrame(): Result[SolfegeError, FrameInfo] =
    if host.phase != Phase.InFrame then host.endFrame() // 呼ぶ順序の誤り。理由は host が返す
    else
      val r = host.endFrame()
      val shown = present()
      r.flatMap(info => shown.map(_ => info))

  /** レイアウト → Scene → アップロード。 */
  private def present(): Result[SolfegeError, Unit] =
    val t0 = nowNs()
    val tree = host.tree
    layout.run(tree, cfg.surfaceWidth.toFloat, cfg.surfaceHeight.toFloat) match
      case Left(e) => Left(SolfegeError.LayoutFailed(e))
      case Right(moved) =>
        val t1 = nowNs()
        layoutNs = t1 - t0
        repainted = moved || stale || tree.dirtyCount > 0
        val ready =
          if repainted then
            stale = false
            painter.paint(cfg.surfaceWidth, cfg.surfaceHeight)
            pool.prepare(scene)
          else Right(())
        val t2 = nowNs()
        sceneNs = t2 - t1
        // 画像の一部を用意できなくても、残りは描く
        val sent = gfx.upload(scene)
        uploadNs = nowNs() - t2
        ready.flatMap(_ => sent).left.map(SolfegeError.GfxFailed(_))

  /** 直近の画面を、今のレンダーパスの width × height (px) に描く。`endFrame` の後、`sg_commit` の前に呼ぶ。 */
  def draw(width: Int = cfg.surfaceWidth, height: Int = cfg.surfaceHeight): Result[SolfegeError, Unit] =
    if host.phase == Phase.Shutdown then Left(SolfegeError.Shutdown)
    else
      val t0 = nowNs()
      val r = gfx.draw(scene, width, height)
      drawNs = nowNs() - t0
      r match
        case Right(n) =>
          drawCalls = n
          Right(())
        case Left(e) => Left(SolfegeError.GfxFailed(e))

  def recycleUi(): Result[SolfegeError, Unit] = host.recycleUi()

  /** 終了する。`sg_shutdown` の前に呼ぶこと。 */
  def shutdown(): Result[SolfegeError, Unit] =
    host.shutdown().map { _ =>
      layout.close()
      gfx.close()
      release()
    }
