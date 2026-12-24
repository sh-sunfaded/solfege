package solfege.game

import scala.collection.mutable.ArrayBuffer

import solfege.gfx.{AtlasPool, Gfx, ImageData, Scene}
import solfege.host.*
import solfege.ir.*
import solfege.layout.{LayoutEngine, LayoutError}
import solfege.text.{FontEngine, TextEngine, TextStyle}

/** ゲームに組み込む Solfege 一式 (SPEC §5.3 / §6 / §16)。
  *
  * 1 フレームの流れ:
  * {{{
  * ui.beginFrame(dtUs)       // 前のフレームからの時間 (マイクロ秒)。溜まった入力もここで処理する
  * ui.takeConsumed()         // 溜まった入力の結果。UI が使わなかったものをゲームで使う
  * ui.topics.put(topic, ...) // ゲームの状態を渡す
  * ui.endFrame()             // UI の計算からアップロードまで。レンダーパスの外で呼ぶ
  * // sg_begin_pass、ゲームの描画
  * ui.draw(width, height)    // ゲームのレンダーパスの中で呼ぶ
  * // sg_end_pass、sg_commit
  * }}}
  * 入力は、OS から届いたらいつでも `injectEvent` で渡す。フレームの中で結果がすぐ要るなら `handleInput` を使う。
  *
  * UI が止まっても例外は投げず、最後に描けた画面を出したまま作り直す (SPEC §15.3)。
  */
final class Solfege(
    val host: SolfegeHost, layout: LayoutEngine, text: TextEngine, gfx: Gfx, nowNs: () => Long, release: () => Unit = () => ()
):
  private val cfg   = host.cfg
  private val pool  = AtlasPool(gfx, cfg.atlasBudgetMiB.toLong << 20)
  private var stale   = true  // 木は変わっていないが描き直しが要る
  private var noticed = false // UI を諦めたことを画面に出した

  private val scroller    = Scroller(host.tree, layout.rects)
  private val router      = InputRouter(host, layout.rects, scroller)
  private val transitions = Transitions(host.tree)
  private val queue       = InputQueue(cfg.limits.inputQueueCap)
  private val handled     = ArrayBuffer.empty[Handled]
  private var frameUs     = 0L    // このフレームの長さ
  private var animating   = false // 前のフレームの終わりに、動いている途中のものがあった

  /** 直近に作った場面。 */
  val scene: Scene = Scene()
  private val painter = Painter(host.tree, layout.rects, scene, text, router, transitions)

  // ---- 計測用 (直近のフレーム) ----
  /** レイアウトにかかった時間。文字の寸法を測る時間と、入力の対象を選び直す時間を含む。 */
  var layoutNs = 0L
  /** Scene を作るのにかかった時間。新しい字形の絵を描く時間を含む。 */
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
    registered("atlases", cfg.atlases, name).flatMap { i =>
      stale = true
      pool.register(i, image).left.map(SolfegeError.GfxFailed(_))
    }

  /** フォントを登録する。name は `HostConfig.fonts` に書いた名前、data は TrueType / OpenType のファイルの中身。
    *
    * 同じ名前でもう一度呼ぶと入れ替わる。指定のフォントにない文字は、`HostConfig.fonts` の並び順に探して代わりにする。
    * @param weight 可変フォントの太さ (100〜900)。太さを選べないフォントでは使わない
    */
  def setFont(name: String, data: Array[Byte], weight: Int = 400): Result[SolfegeError, Unit] =
    registered("fonts", cfg.fonts, name).flatMap { i =>
      text.load(i, data, weight).left.map(SolfegeError.TextFailed(name, _)).map { _ =>
        layout.invalidate()
        stale = true
      }
    }

  /** 登録名の番号。 */
  private def registered(field: String, names: Vector[String], name: String): Result[SolfegeError, Int] =
    if host.phase == Phase.Shutdown then Left(SolfegeError.Shutdown)
    else
      names.indexOf(name) match
        case -1 => Left(SolfegeError.ConfigInvalid(field, s"$name は登録されていません"))
        case i  => Right(i)

  /** まだ仕上がっていない文字の数の目安。別のスレッドで作っている大きな文字と、1 フレームでは描ききれなかった文字がある。
    * 0 でない間は、代わりの絵で描いているか、まだ出ていない文字があり、できしだい差し替わる。
    */
  def lettersPending: Int = text.pending

  /** フレームを始める。フレームの外で届いた入力をここで処理する (結果は `takeConsumed`)。
    *
    * UI が途中で止まっても成功する。残りの入力は、UI が使わなかったものとして返す。
    */
  def beginFrame(dtUs: Long): Result[SolfegeError, Unit] =
    host.beginFrame(dtUs).map { _ =>
      frameUs = math.max(0L, dtUs)
      handled.clear()
      router.begin(frameUs)
      drain()
      val merged = queue.takeMerged()
      if merged > 0 then host.event(Event.QueueOverflow(merged)): Unit
    }

  /** 溜まった入力を処理する。続けて届いた移動は、最後のものだけを UI に渡して、結果はどれも同じとする。
    *
    * 移動のたびに、ポインタの下を探して画面の要素を調べ直すため。1 秒に千回も届くマウスでは、要素が多いと、それだけで
    * ほかのことをする時間がなくなる。
    */
  private def drain(): Unit =
    var next = queue.pop()
    var from = handled.length // まだ結果の決まっていない移動の始まり
    while next.nonEmpty do
      val e = next
      next = queue.pop()
      e.foreach { x =>
        handled += Handled(x, false)
        if !Solfege.superseded(x, next) then
          if router.route(x) then
            while from < handled.length do
              handled(from) = handled(from).copy(consumed = true)
              from += 1
          from = handled.length
      }

  // ---- 入力 (SPEC §8) ----
  /** 入力を 1 つ渡し、UI が使ったかをその場で返す。`beginFrame` と `endFrame` の間で呼ぶ。
    *
    * 移動は、呼ぶたびにポインタの下を探す。1 フレームにいくつも届いたら、最後のものだけを渡せばよい
    * (フレームの外で `injectEvent` に渡しておけば、そうなる)。
    *
    * true ならゲームでは使わないこと。UI が止まっている間は false になる (UI が押したのを受け取っていたものを離したときだけ true)。
    * この入力の処理で UI が止まったら、その理由を返す。false と同じに扱ってよい。
    */
  def handleInput(e: Input): Result[SolfegeError, Boolean] = host.phase match
    case Phase.InFrame =>
      val used = router.route(e)
      router.failure.toLeft(used)
    case Phase.Shutdown => Left(SolfegeError.Shutdown)
    case p              => Left(SolfegeError.InvalidState("InFrame", p.toString))

  /** 入力を 1 つ渡す。`init` の後ならいつ呼んでもよく、フレームの外で届いたものは次の `beginFrame` で処理する。
    *
    * 結果は、途中で UI が止まっても、必ず `takeConsumed` で返る。戻り値が false なら、溜める場所がなく受け取れなかったので、
    * いまゲームで使ってよい。
    */
  def injectEvent(e: Input): Result[SolfegeError, Boolean] = host.phase match
    case Phase.InFrame =>
      handled += Handled(e, router.route(e))
      Right(true)
    case Phase.Idle | Phase.Delivering => Right(queue.push(e))
    case Phase.Shutdown                => Left(SolfegeError.Shutdown)
    case Phase.Uninit                  => Left(SolfegeError.InvalidState("Idle", Phase.Uninit.toString))

  /** このフレームで処理した `injectEvent` の入力を、届いた順に取り出す。UI が使わなかったものはゲームで使ってよい。
    *
    * 取り出さないまま次の `beginFrame` になると消える。
    */
  def takeConsumed(): Vector[Handled] =
    val r = handled.toVector
    handled.clear()
    r

  /** UI を描く面の大きさ (論理ピクセル) を変える。次の `endFrame` から効く。 */
  def resize(width: Int, height: Int): Result[SolfegeError, Unit] = host.resize(width, height)

  /** ゲームの状態を UI へ渡す。値は最新のものだけが残り、次の `endFrame` で届く。 */
  def topics: Topics = host.topics

  /** UI を動かして画面を作り、GPU へ送る。レンダーパスの外で呼ぶこと。
    *
    * UI が止まったフレームでも、そのとき見せられる画面を用意してからエラーを返す。ゲームの関数が投げた例外も、画面を用意してから出ていく。
    */
  def endFrame(): Result[SolfegeError, FrameInfo] =
    if host.phase != Phase.InFrame then host.endFrame() // 呼ぶ順序の誤り。理由は host が返す
    else
      var shown: Result[SolfegeError, Unit] = Right(())
      val r = try host.endFrame() finally shown = present()
      animating = transitions.moving || scroller.moving
      // 動いている途中のもの、知らせていないこと、届いていない絵があれば、次のフレームも要る
      val more = animating || router.hasNews || queue.length > 0 || text.pending > 0
      r.flatMap(info => shown.map(_ => if more then info.copy(needsNextFrame = true) else info))

  /** レイアウトを決めて、画面を作り、GPU へ送る。
    *
    * 木のどこが変わったかの一覧は、次の `beginFrame` で消える。途中でやめると、その変化は画面に出ないまま残るので、`host.reject` から
    * ゲームの関数の例外が抜けてくるときも、残りは必ず済ませる。
    */
  private def present(): Result[SolfegeError, Unit] =
    val t0 = nowNs()
    if text.collect() then stale = true
    text.refresh(host.tree)
    // 位置を決められなくても、前のフレームの位置のまま描く
    layout.run(host.tree, host.surfaceWidth.toFloat, host.surfaceHeight.toFloat) match
      case Right(moved) => show(t0, moved)
      case Left(LayoutError.TooMuchWork(most)) =>
        Left(try host.reject(s"レイアウトの手間が上限 ($most) を超えました") finally show(t0, false): Unit)
      case Left(LayoutError.Failed(r)) =>
        show(t0, false): Unit
        Left(SolfegeError.LayoutFailed(r))

  /** 入力の対象の選び直し → Scene → アップロード。
    * @param t0 レイアウトを始めた時刻
    * @param moved 要素の位置か大きさが変わった
    */
  private def show(t0: Long, moved: Boolean): Result[SolfegeError, Unit] =
    val changed = moved || host.tree.dirtyCount > 0
    // 止まっていたものが動き出すフレームが長くても、動きの始めを飛ばさない
    val step = if animating then frameUs else math.min(frameUs, Solfege.FirstStepUs)
    router.settle(changed, step)
    val t1 = nowNs()
    layoutNs = t1 - t0
    val restyled = router.takeChanged()
    val notice   = host.gaveUp.nonEmpty && !noticed
    repainted = changed || stale || restyled || transitions.moving || notice
    val ready =
      if repainted then
        stale = false
        host.gaveUp match
          case Some(e) =>
            noticed = true
            unavailable(e)
          case None => painter.paint(host.surfaceWidth, host.surfaceHeight, step)
        pool.prepare(scene).left.map(SolfegeError.GfxFailed(_)).flatMap { _ =>
          if text.missing > 0 then Left(SolfegeError.LimitExceeded(s"1 画面に出せる字形の数 (${text.missing} 字を描けませんでした)"))
          else Right(())
        }
      else Right(())
    val t2 = nowNs()
    sceneNs = t2 - t1
    // 画像や文字の一部を用意できなくても、残りは描く
    val glyphs = gfx.uploadGlyphs(text.pages)
    val sent   = gfx.upload(scene)
    uploadNs = nowNs() - t2
    if repainted && scene.truncated then Left(host.reject("1 画面に描ける量を超えました"))
    else ready.flatMap(_ => glyphs.flatMap(_ => sent).left.map(SolfegeError.GfxFailed(_)))

  /** UI を諦めた後に出す画面 (SPEC §15.3)。wasm にも登録したフォントにも頼らない。 */
  private def unavailable(e: SolfegeError): Unit =
    scene.begin(host.surfaceWidth, host.surfaceHeight)
    text.begin()
    transitions.begin(0L)
    val label = Utf8Text.of(s"UI unavailable (code ${e.displayCode})")
    val size  = text.measure(label, Solfege.notice)
    val _     = scene.box(16f, 16f, size.x + 24f, size.y + 16f, 0x000000cc, 0xffffff66, 6f, 1f, 1f)
    text.draw(scene, label, Solfege.notice, 28f, 24f, size.x, 0xffffffff)
    scene.finish()

  /** 直近の画面を、今のレンダーパスの width × height (px) に描く。`endFrame` の後、`sg_commit` の前に呼ぶ。 */
  def draw(width: Int = host.surfaceWidth, height: Int = host.surfaceHeight): Result[SolfegeError, Unit] =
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
      text.close()
      gfx.close()
      release()
    }

object Solfege:
  /** 止まっていたアニメーションが動き出すフレームで進める時間の上限 (µs)。 */
  private inline val FirstStepUs = 16_667L
  /** x が移動で、すぐ後にも移動が届いているか。位置として扱えない移動は、前の位置を消さない。 */
  private def superseded(x: Input, next: Option[Input]): Boolean = (x, next) match
    case (_: Input.Move, Some(Input.Move(a, b, _))) => F32.ok(a) && F32.ok(b)
    case _                                          => false
  /** 内蔵フォント (ASCII だけ) で書くお知らせの文字。 */
  private val notice = TextStyle(font = FontEngine.Builtin, size = 16f)
