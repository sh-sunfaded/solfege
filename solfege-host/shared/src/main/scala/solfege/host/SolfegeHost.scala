package solfege.host

import scala.collection.mutable

import solfege.ir.*

/** フレームのどこにいるか (SPEC §5.3)。 */
enum Phase derives CanEqual:
  case Uninit, Idle, InFrame, Delivering, Shutdown

/** UI (wasm) の状態。SPEC §5.3 の Faulted(Restarting) に当たる。
  *
  * UI が止まってもゲームのフレームは続くので、`Phase` とは別に持つ。
  */
enum UiHealth derives CanEqual:
  case Running
  /** 待ち時間が過ぎたら作り直す。 */
  case Restarting
  /** 諦めた。以後は host 内蔵のフォールバック表示だけになる。 */
  case Stopped

/** 1 フレームの結果。 */
final case class FrameInfo(
    /** 入力がなくても次のフレームで UI を動かす必要がある。 */
    needsNextFrame: Boolean,
    /** このフレームで wasm を呼んだか (idle なら呼ばない)。 */
    uiRan: Boolean,
    patches: Int,
    snapshot: Boolean,
    events: Int,
    /** 差分を捨てた (上限超過・停止)。次のフレームで full snapshot から描き直す。 */
    discarded: Boolean
)

/** 開発者への知らせ。どれも UI は動き続けている。 */
enum UiReport derives CanEqual:
  /** UI コードの例外 (SPEC §16 F9)。例外のクラス名はリリースビルドでは hash だけが届く。 */
  case CodeError(node: Id, site: UiErrorSite, count: Int, classHash: Long)
  /** 登録していない種類のイベントを UI が送ってきた (SPEC §9 の allowlist)。 */
  case UnknownEvent(kind: Int)
  /** 開発ビルドの UI のログ。 */
  case Log(line: String)

/** wasm の UI とのやりとり全体: インスタンスの寿命、フレームの調停、状態の配布、停止からの復旧 (SPEC §5.3 / §15.3)。
  *
  * 1 フレームの流れは `beginFrame` → `event` / `push` → `endFrame`。入力も状態の変化もなく、UI も
  * 次のフレームを求めていないなら、wasm は 1 度も呼ばない (SPEC §6 A4)。
  *
  * ゲームの関数 (`on` / `onUiFault` / `onReport`) は、処理の途中で呼ばれる。その中から呼んだものは、次のフレームに回るか
  * `InvalidState` で断られ、途中の処理には割り込まない (SPEC §5.3)。
  */
final class SolfegeHost(module: UiModule, val cfg: HostConfig, nowNs: () => Long):
  /** UI の保持型ツリー。`endFrame` が成功するたびに最新になる。
    * 変更のあったノードの一覧 (`dirtyNode`) は直近のフレームのぶんだけで、次の `beginFrame` で空になる。
    */
  val tree: RetainedTree = RetainedTree(cfg.limits)
  val topics: Topics = Topics(cfg.limits.maxStateBytes)

  private var ui: Option[UiInstance] = None
  private var phaseNow = Phase.Uninit
  private var healthNow = UiHealth.Running
  private var gaveUpFor: Option[SolfegeError] = None
  private var gen = 0
  private var frameNo = 0L      // 今のインスタンスの begin_frame の回数 (UI 側と同じ数え方)
  private var needFull = true
  private var wantsNext = false
  private var opened = false    // このフレームで solfege_begin_frame を呼んだか
  private var settled = false   // 今のインスタンスが 1 フレームをやり遂げたか
  private var broken = false    // このフレームの途中で UI が止まった
  private var dtUs = 0L         // 前回の solfege_begin_frame からの経過
  private var virtualUs = 0L
  private var recycleAsked = false
  private var width = cfg.surfaceWidth
  private var height = cfg.surfaceHeight
  private var resized = false   // 大きさが変わったことを、まだ UI に知らせていない
  private var restarts: List[Long] = Nil
  private var retryAt = 0L

  /** UI が止まるたびに呼ぶ (エラー, この後さらに何回まで再起動できるか)。諦めたときのエラーは `UiGivenUp`。
    *
    * この中では `shutdown` できない。終わるときは、覚えておいてフレームの後で呼ぶ。
    */
  var onUiFault: (SolfegeError, Int) => Unit = (_, _) => ()
  var onReport: UiReport => Unit = _ => ()

  private val appEvents = mutable.LongMap.empty[(Long, Long, Long) => Unit]
  /** UI からのイベントを受け取る。登録した種類だけが届く (これが §9 の allowlist になる)。 */
  def on[A](e: AppEvent[A])(f: A => Unit): Unit =
    appEvents(e.kind.toLong) = (id, a, b) => f(e.payload.make(id, a, b))

  /** ゲームの関数を呼ぶ。どこから呼ぶときも、その間は `Delivering` にする。
    *
    * そうしないと、途中の処理の足もとで片付けられて (`shutdown`)、続きが解放したものを使うことになる。
    */
  private def tell(f: => Unit): Unit =
    val before = phaseNow
    phaseNow = Phase.Delivering
    try f
    finally phaseNow = before

  // ---- 計測用 ----
  /** このフレームで wasm の呼び出しにかかった時間。 */
  var wasmNs = 0L
  /** このフレームで差分の検証と適用にかかった時間。 */
  var applyNs = 0L
  /** 直近の復旧にかかった時間 (停止の検出から新しいインスタンスの init 完了まで)。 */
  var lastRecoveryNs = 0L
  /** このフレームで UI が使った命令数。`HostConfig.fuel` のときだけ数える。 */
  var lastFuelUsed = 0L
  var totalPatches = 0L

  /** UI モジュールをどう用意したか。`Fallback` なら、配布物の .cwasm が壊れているか、作ったときと設定が違う。 */
  def loadedBy: LoadPath = module.loadedBy
  def phase: Phase = phaseNow
  def health: UiHealth = healthNow
  /** UI を諦めた原因。`health` が `Stopped` のときだけある。 */
  def gaveUp: Option[SolfegeError] = gaveUpFor
  def instanceGen: Int = gen
  /** いま画面に出ている木が、動いている UI のものか。UI を作ってから最初の画面が届くまでは false。 */
  def attached: Boolean = ui.nonEmpty && settled && tree.currentInstanceGen == gen
  /** 今、入力イベントを渡せるか。 */
  def accepting: Boolean = phaseNow == Phase.InFrame && attached

  /** UI を描く面の大きさ (論理ピクセル)。 */
  def surfaceWidth: Int  = width
  def surfaceHeight: Int = height
  /** 面の大きさを変える。次の `endFrame` で UI に届き、画面もその大きさで組み直す。 */
  def resize(w: Int, h: Int): Result[SolfegeError, Unit] =
    if phaseNow == Phase.Shutdown then Left(SolfegeError.Shutdown)
    else
      cfg.copy(surfaceWidth = w, surfaceHeight = h).problem.toLeft {
        resized ||= w != width || h != height
        width = w
        height = h
      }

  // ---- 起動と終了 ----
  def init(): Result[SolfegeError, Unit] =
    if phaseNow != Phase.Uninit then Left(SolfegeError.InvalidState("Uninit", phaseNow.toString))
    else
      cfg.problem match
        case Some(e) => Left(e)
        case None =>
          phaseNow = Phase.Idle
          create(nowNs()) match
            case Left(e) if e.restartable =>
              // UI コードの不具合。再起動の回数に数え、待ってから作り直す (SPEC §15.3)
              stopped(e, nowNs())
              if healthNow == UiHealth.Stopped then Left(SolfegeError.UiGivenUp(e)) else Right(())
            case Left(e) =>
              val old = ui
              ui = None
              phaseNow = Phase.Uninit
              healthNow = UiHealth.Running
              old.foreach(dispose)
              Left(e)
            case ok => ok

  /** 新しいインスタンスを作って solfege_init まで進める。途中で失敗したものは `ui` に残すので、呼んだ側が捨てる。 */
  private def create(t0: Long): Result[SolfegeError, Unit] =
    healthNow = UiHealth.Restarting
    retryAt = t0
    // 世代は 16bit。使い切ったら 1 に戻る (0 は使わない)
    gen = if gen >= 0xffff then 1 else gen + 1
    module.instantiate(cfg).flatMap { u =>
      ui = Some(u)
      u.setClock(virtualUs / 1000L)
      val bad = cfg.copy(surfaceWidth = width, surfaceHeight = height).entries(gen).iterator.flatMap { (k, v) =>
        if !u.setConfig(k, v) then Some(u.fault)
        // 知らない key は UI が古いだけなので構わない
        else if u.value == Abi.ConfigResult.Ok || u.value == Abi.ConfigResult.UnknownKey then None
        else Some(SolfegeError.InitFailed(s"solfege_set_config($k) が ${u.value} を返しました"))
      }.nextOption()
      bad match
        case Some(e) => Left(e)
        case None =>
          if !u.init() then Left(u.fault)
          else if u.value != 0 then Left(SolfegeError.InitFailed(s"solfege_init が ${u.value} を返しました"))
          else
            healthNow = UiHealth.Running
            frameNo = 0L
            needFull = true
            wantsNext = false
            opened = false
            settled = false
            resized = false
            dtUs = 0L
            tree.expectInstance(gen)
            topics.repushAll()
            logs(u)
            Right(())
    }

  def shutdown(): Result[SolfegeError, Unit] = phaseNow match
    case Phase.Shutdown => Left(SolfegeError.Shutdown)
    case Phase.InFrame | Phase.Delivering => Left(SolfegeError.InvalidState("Idle", phaseNow.toString))
    case _ =>
      ui.foreach { u =>
        u.arm(building = false)
        u.shutdown()
        u.close()
      }
      ui = None
      tree.clear()
      phaseNow = Phase.Shutdown
      Right(())

  /** UI を計画的に作り直す (SPEC §15.3 A16)。画面の切り替わりで呼ぶ。
    *
    * 状態は topic から復元し、安定キーの一致するノードのスクロール位置やフォーカスは引き継ぐ。
    * フレームの途中で呼んだ場合は、次の `beginFrame` で行う。再起動の回数には数えない。
    */
  def recycleUi(): Result[SolfegeError, Unit] = phaseNow match
    case Phase.Uninit   => Left(SolfegeError.InvalidState("Idle", phaseNow.toString))
    case Phase.Shutdown => Left(SolfegeError.Shutdown)
    case Phase.Idle     => recycleNow()
    case _ =>
      recycleAsked = true
      Right(())

  private def recycleNow(): Result[SolfegeError, Unit] =
    recycleAsked = false
    if healthNow != UiHealth.Running then Right(()) // どのみち作り直す
    else
      val t0 = nowNs()
      ui.foreach(_.close())
      ui = None
      create(t0) match
        case Right(()) =>
          lastRecoveryNs = nowNs() - t0
          Right(())
        case Left(e) =>
          stopped(e, t0)
          Left(e)

  /** 次のフレームで全量を取り直す (診断用。通常は必要になったときに自動で行う)。 */
  def resync(): Unit = needFull = true

  // ---- 停止と復旧 (SPEC §15.3) ----
  /** UI が止まった。インスタンスを捨て、方針に従って作り直す。
    * @param remade 作り直したものが動き出せなかった。続けてはやり直さず、次のフレームまで待つ (設定によらず必ず戻るように)
    */
  private def stopped(e: SolfegeError, t0: Long, remade: Boolean = false): Unit =
    // この先でゲームの関数が例外を投げても、次のフレームから続けられるように、状態を先に決めておく
    val old = ui
    ui = None
    opened = false
    broken = true
    needFull = true
    val window = cfg.restart.windowMs * 1_000_000L
    restarts = (t0 :: restarts).filter(t => t0 - t < window)
    val left = cfg.restart.maxRestarts - restarts.length
    if left < 0 || !e.restartable then
      healthNow = UiHealth.Stopped
      gaveUpFor = Some(e)
      tree.clear()
      old.foreach(dispose)
      tell(onUiFault(SolfegeError.UiGivenUp(e), 0))
    else
      healthNow = UiHealth.Restarting
      val b = cfg.restart.backoffMs
      val wait = b(math.min(restarts.length, b.length) - 1)
      retryAt = t0 + wait * 1_000_000L
      old.foreach(dispose)
      tell(onUiFault(e, left))
      if wait == 0L && !remade then restart(t0)

  private def restart(t0: Long): Unit =
    create(t0) match
      case Right(()) => lastRecoveryNs = nowNs() - t0
      case Left(e)   => stopped(e, nowNs(), remade = true)

  /** 残っているログを渡して、インスタンスを捨てる。 */
  private def dispose(u: UiInstance): Unit =
    try logs(u)
    finally u.close()

  /** 呼び出しが失敗したときの共通処理。 */
  private def failed[A](u: UiInstance): Result[SolfegeError, A] =
    val e = u.fault
    stopped(e, nowNs())
    Left(e)

  /** 受け取った画面を出すのに、host の仕事が上限を超えた。wasm の中で止まったときと同じに扱う。`endFrame` の後で呼ぶ。
    *
    * 画面が今の UI のものでなければ、原因の UI はもう止めてあるので、何もしない。
    */
  private[solfege] def reject(reason: String): SolfegeError =
    val e = SolfegeError.UiFault(FaultKind.HostLimit, reason)
    if phaseNow == Phase.Idle && attached then stopped(e, nowNs())
    e

  // ---- フレーム ----
  def beginFrame(dt: Long): Result[SolfegeError, Unit] = phaseNow match
    case Phase.Idle =>
      opened = false
      broken = false
      wasmNs = 0L
      applyNs = 0L
      lastFuelUsed = 0L
      tree.clearDirty() // 読む側がいなくても溜まり続けないように、必ずここで空にする
      dtUs += math.max(0L, dt)
      if cfg.virtualClock then virtualUs += math.max(0L, dt)
      if recycleAsked then recycleNow(): Unit
      if healthNow == UiHealth.Restarting && nowNs() >= retryAt then restart(nowNs())
      phaseNow = Phase.InFrame
      Right(())
    case Phase.Shutdown => Left(SolfegeError.Shutdown)
    case p              => Left(SolfegeError.InvalidState("Idle", p.toString))

  /** このフレームでまだ呼んでいなければ solfege_begin_frame を呼ぶ。 */
  private def open(u: UiInstance): Boolean =
    if opened then true
    else
      // 作り直した直後は画面全体を組み立てる。ふだんの制限時間のままだと、一度止まった重い画面は何度作り直しても止まる
      // (使えるのは、作ってから 2 巡まで)
      u.arm(building = !settled && frameNo < 2)
      if cfg.virtualClock then u.setClock(virtualUs / 1000L)
      frameNo += 1
      val ok = u.beginFrame(dtUs, if needFull then Abi.FrameFlag.FullSnapshot else 0)
      if ok then
        opened = true
        dtUs = 0L
      ok

  /** 宛先の決まった入力イベントを UI に渡す。戻り値は UI が消費したか。UI が止まっている間は常に false。 */
  def event(e: Event): Result[SolfegeError, Boolean] = phaseNow match
    case Phase.InFrame =>
      ui match
        case None => Right(false)
        case Some(_) if broken => Right(false) // 作り直した直後。宛先の Id は前の世代のもの
        case Some(u) =>
          val w = EventCodec.encode(e)
          val t0 = nowNs()
          val ok = open(u) && u.event(w.kind, w.target, w.a, w.b)
          wasmNs += nowNs() - t0
          if ok then Right((u.value & Abi.EventResultBit.Consumed) != 0) else failed(u)
    case Phase.Shutdown => Left(SolfegeError.Shutdown)
    case p              => Left(SolfegeError.InvalidState("InFrame", p.toString))

  /** 状態を配り、差分を受け取って木に当て、UI からのイベントをゲームへ渡す。 */
  def endFrame(): Result[SolfegeError, FrameInfo] = phaseNow match
    case Phase.InFrame =>
      try
        ui match
          case None => Right(FrameInfo(healthNow == UiHealth.Restarting, false, 0, false, 0, broken))
          case Some(u) =>
            if opened || needFull || wantsNext || resized || topics.hasPending(u.subscriptions) then run(u)
            else Right(FrameInfo(false, false, 0, false, 0, false))
      finally phaseNow = Phase.Idle // ゲームのコールバックが例外を投げても、次のフレームは始められる
    case Phase.Shutdown => Left(SolfegeError.Shutdown)
    case p              => Left(SolfegeError.InvalidState("InFrame", p.toString))

  /** 面の大きさが変わっていれば知らせる。 */
  private def fitted(u: UiInstance): Boolean = !resized || {
    resized = false
    val w = EventCodec.encode(Event.Resize(Vec2.of(width.toFloat, height.toFloat), 1f))
    u.event(w.kind, w.target, w.a, w.b)
  }

  /** 状態を配って差分を受け取る。画面が変わって新しく購読された topic があれば、同じフレームのうちに
    * 値を渡してもう一巡だけ回す (そうしないと、最初の 1 フレームだけ初期値が見えてしまう)。
    */
  private def run(u: UiInstance, second: Boolean = false): Result[SolfegeError, FrameInfo] =
    val t0 = nowNs()
    val ok = open(u) && fitted(u) && topics.flush(u) && u.endFrame()
    val t1 = nowNs()
    wasmNs += t1 - t0
    lastFuelUsed += u.fuelUsed
    opened = false
    if !ok then failed(u)
    else
      val bits = u.value
      val n = u.patches.length
      val full = needFull
      if u.overflowed > 0 then
        if full then
          // snapshot でも入りきらない。もう一度頼んでも同じなので諦める (A6)
          val e = SolfegeError.BridgeOverflow(n + u.overflowed)
          stopped(e, nowNs())
          Left(e)
        else
          // このフレームの差分は使わず、次のフレームで全量を取り直す。イベントは有効
          needFull = true
          wantsNext = true
          settled = true // 最初のフレームの 2 巡目でも、画面は 1 巡目で届いている。次からはふだんの制限時間にする
          val k = deliver(u)
          Right(FrameInfo(true, true, 0, false, k, true))
      else
        val code = tree.apply(u.patches, frameNo)
        applyNs += nowNs() - t1
        if code != PatchError.Ok then
          val e = SolfegeError.InvalidPatch(code, tree.failedOp, tree.failedId)
          stopped(e, nowNs())
          Left(e)
        else
          totalPatches += n
          needFull = false
          val fresh = topics.hasPending(u.subscriptions)
          wantsNext = (bits & Abi.EndFrameBit.WantsNextFrame) != 0 || (second && fresh)
          val k = deliver(u)
          if fresh && !second then
            run(u, second = true).map(f => f.copy(patches = f.patches + n, snapshot = f.snapshot || full, events = f.events + k))
          else
            settled = true
            Right(FrameInfo(wantsNext, true, n, full, k, false))

  /** UI が送ったイベントをゲームへ渡す。 */
  private def deliver(u: UiInstance): Int =
    logs(u)
    val src = u.notices
    val n = src.length
    var i = 0
    while i < n do
      val kind = src.op(i)
      if kind >= Abi.NoticeKind.AppBase then
        appEvents.get(kind.toLong) match
          case Some(f) => tell(f(src.id(i), src.a(i), src.b(i)))
          case None    => tell(onReport(UiReport.UnknownEvent(kind)))
      else
        NoticeCodec.decode(kind, src.id(i), src.a(i), src.b(i)) match
          case Notice.UiError(node, site, seq, hash) => tell(onReport(UiReport.CodeError(node, site, seq, hash)))
          case _                                     => tell(onReport(UiReport.UnknownEvent(kind)))
      i += 1
    n

  private def logs(u: UiInstance): Unit = u.drainLogs(line => tell(onReport(UiReport.Log(line))))
