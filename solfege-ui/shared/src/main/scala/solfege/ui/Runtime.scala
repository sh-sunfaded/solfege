package solfege.ui

import solfege.ir.*

/** UI の入り口。`object` で継承し、`main` をそのまま wasm のエントリにする。 */
abstract class SolfegeApp:
  /** UI を組み立てる。インスタンスごとに 1 回だけ呼ばれる。 */
  def view(): Element
  def main(args: Array[String]): Unit = Launcher.start(this)

/** 実行環境。 */
object Ui:
  private[ui] var surfaceVar: Option[Var[Vec2]] = None
  private[ui] var focusedVar: Option[Var[Boolean]] = None
  private[ui] var fonts = Map.empty[Long, Int]
  private[ui] var atlases = Map.empty[Long, Int]
  private[ui] var localeBits = 0L
  private[ui] var seedValue = 0L

  private def started[A](o: Option[A]): A = o match
    case Some(a) => a
    case None    => throw new IllegalStateException("view の中でだけ使えます")

  /** UI サーフェスの大きさ (論理ピクセル)。 */
  def surface: Signal[Vec2] = started(surfaceVar)
  /** ゲームのウィンドウが前面にあるか。 */
  def appFocused: Signal[Boolean] = started(focusedVar)
  /** host に登録された名前のフォント。なければ None。 */
  def font(name: String): Option[FontRef]   = fonts.get(Fnv.string(name)).map(FontRef.of)
  def atlas(name: String): Option[AtlasRef] = atlases.get(Fnv.string(name)).map(AtlasRef.of)
  /** 言語タグ (例 "ja-JP")。 */
  def locale: String =
    val sb = new StringBuilder
    var i = 0
    while i < 8 do
      val c = ((localeBits >>> (i * 8)) & 0xff).toInt
      if c != 0 then sb += c.toChar
      i += 1
    sb.toString
  /** ms 精度の時計。 */
  def nowMs(): Long = Port.nowMs()
  /** SEED から決まる乱数列の次の値。 */
  def random(): Long = Port.rng()
  /** 開発ビルドでだけ host のログに出る。 */
  def debug(line: => String): Unit = if Port.isDebug then UiLog(line)
  /** フォーカスを外す。 */
  def blur(): Unit = Tree.request(Abi.Op.SetFocus, -1, 0, 0L, 0L)
  /** 今のスコープが消えるときに呼ぶ。 */
  def onCleanup(f: => Unit): Unit = Rx.onCleanup(() => f)

/** フレームの時間 (JS のタイマーはないので、これが唯一の時間源。SPEC §16)。
  * 購読している間は毎フレーム wasm が動く (wantsNextFrame) ので、使い終わったスコープは消すこと。
  */
object Ticker:
  private[ui] var framesBus: Option[EventBus[Double]] = None
  private[ui] var elapsedVar: Option[Var[Double]] = None
  private def started[A](o: Option[A]): A = o match
    case Some(a) => a
    case None    => throw new IllegalStateException("view の中でだけ使えます")
  /** 毎フレーム、前のフレームからの秒数で発火する。 */
  def frames: EventStream[Double] = started(framesBus)
  /** UI が始まってからの秒数。 */
  def elapsed: Signal[Double] = started(elapsedVar)

  private[ui] def running: Boolean =
    framesBus.exists(b => Rx.hasDownstream(b.id)) || elapsedVar.exists(v => Rx.hasDownstream(v.id))
  private[ui] def tick(dtUs: Long): Unit =
    val dt = dtUs.toDouble / 1.0e6
    framesBus.foreach(b => if Rx.hasDownstream(b.id) then b.emit(dt))
    elapsedVar.foreach(v => Rx.setNum(v.id, Bits.double.to(Source.read(v) + dt)))

/** wasm の GC を、ごみがたまりすぎる前に始めさせる (SPEC §15.3)。
  *
  * wasmtime の GC は、前の GC の後に触れたものが 1024 個を超えると始まる。ただし、超えたかどうかを確かめるのは「前の GC の
  * 後でまだ触れていないもの」を読んだときだけで、割り当てでは確かめない。毎フレーム同じものだけを触る画面では、捨てたものが
  * 何万個もたまってから一度に片付けられ、10 ms 前後止まる。そこで、ほかでは使わないものを少しずつ読んで、確かめる機会を作る。
  */
private object GcNudge:
  /** 1 つも GC のないまま一周することはない (読んだものだけで 1024 個になる)。 */
  private inline val Beads = 1024
  /** 何フレームに 1 つ読むか。 */
  private inline val Every = 8

  private final class Bead(val next: Int)
  private val ring = Array.tabulate(Beads)(i => Bead((i + 1) % Beads))
  private var at = 0
  private var frames = 0

  def step(): Unit =
    frames += 1
    if frames % Every == 0 then at = ring(at).next // 読んだ値を次に使うので、最適化で消えない

/** ABI の export の実体 (SPEC §17)。引数も戻り値も数値だけ。JS 側の薄いアダプタとテストの両方から呼ぶ。 */
object UiRuntime:
  private var app: Option[SolfegeApp] = None
  private var inited = false
  private var full = false

  // 設定 (init まで溜める)
  private var instanceGen = 0
  private var width = 0f
  private var height = 0f

  def install(a: SolfegeApp): Unit =
    app = Some(a)
    inited = false

  def abiVersion(): Int = Abi.Version

  def setConfig(key: Int, value: Long): Int =
    import Abi.ConfigKey as K
    import Abi.ConfigResult as R
    if inited then R.AfterInit
    else
      key match
        case K.InstanceGen =>
          if value >= 1L && value <= 0xffffL then
            instanceGen = value.toInt
            R.Ok
          else R.InvalidValue
        case K.SurfaceW => size(value, v => width = v)
        case K.SurfaceH => size(value, v => height = v)
        case K.ScaleF32Bits => if F32.unpack(value) == 1f then R.Ok else R.InvalidValue // v1 は 1.0 固定 (SPEC §1)
        case K.Seed =>
          Ui.seedValue = value
          R.Ok
        case K.Locale =>
          Ui.localeBits = value
          R.Ok
        case K.MaxStringBytes =>
          if value >= 16L && value <= 65_536L then
            TextBuf.setMax(value.toInt)
            R.Ok
          else R.InvalidValue
        case K.MaxStateBytes =>
          if value >= 32L && value <= 1_048_576L then
            Topics.setMax(value.toInt)
            R.Ok
          else R.InvalidValue
        // host 側で効く上限。UI は知っておくだけでよい
        case K.MemoryLimitMiB | K.FuelPerFrame | K.EpochIntervalMs | K.AtlasBudgetBytes | K.MaxNodes | K.MaxDepth |
            K.MaxPatches | K.MaxHostCalls | K.MaxEvents | K.InputQueueCap => R.Ok
        case k if k >= K.FontBase && k < K.FontBase + 256 =>
          Ui.fonts = Ui.fonts.updated(value, k - K.FontBase)
          R.Ok
        case k if k >= K.AtlasBase && k < K.AtlasBase + 256 =>
          Ui.atlases = Ui.atlases.updated(value, k - K.AtlasBase)
          R.Ok
        case _ => R.UnknownKey

  private def size(raw: Long, put: Float => Unit): Int =
    if raw >= 0L && raw <= 65_536L then
      put(raw.toFloat)
      Abi.ConfigResult.Ok
    else Abi.ConfigResult.InvalidValue

  /** UI を組み立てる。view の例外はそのまま host へ届く (Scala 例外として復旧手順に入る)。 */
  def init(): Int = app match
    case None => 1
    case Some(a) =>
      Rx.reset()
      Tree.reset(instanceGen)
      UiErrors.reset()
      val root = Rx.newOwner(-1)
      try
        Rx.within(root) {
          Ui.surfaceVar = Some(Var.num(Vec2.bits.to(Vec2.of(width, height)), Vec2.bits))
          Ui.focusedVar = Some(Var.num(1L, Bits.bool))
          Ticker.framesBus = Some(EventBus.num(Bits.double))
          Ticker.elapsedVar = Some(Var.num(0L, Bits.double))
          Tree.insert(Tree.rootOf(Layer.Base), a.view().node, -1)
        }
      catch
        case e: Throwable =>
          UiErrors.report(UiErrorSite.View, -1, e)
          throw e
      inited = true
      0

  def shutdown(): Unit =
    inited = false
    Rx.reset()
    Tree.reset(0)
    Topics.reset()

  def beginFrame(dtUs: Long, flags: Int): Int =
    full = (flags & Abi.FrameFlag.FullSnapshot) != 0
    GcNudge.step()
    UiErrors.beginFrame()
    Tree.beginFrame(full)
    if dtUs > 0L then Ticker.tick(dtUs) // 時間が進んでいないフレーム (host の描き直しなど) では発火しない
    0

  def event(kind: Int, target: Long, a: Long, b: Long): Int =
    EventCodec.decode(kind, target, a, b) match
      case None => 0
      case Some(e) =>
        e match
          case Event.Resize(s, _) =>
            Ui.surfaceVar.foreach(_.set(s))
            0
          case Event.AppFocus(f) =>
            Ui.focusedVar.foreach(_.set(f))
            0
          case Event.QueueOverflow(_) => 0
          case _ =>
            val n = Tree.resolve(target)
            if n < 0 then 0 else Dispatch.run(kind, n, e)

  def stateBegin(topic: Int, version: Int, len: Int): Int = Topics.begin(topic, version, len)
  def stateChunk(a: Long, b: Long, c: Long, d: Long): Int = Topics.chunk(a, b, c, d)
  def stateCommit(): Int = Topics.commit()
  def pushState(topic: Int, version: Int, a: Long, b: Long, c: Long): Int = Topics.push(topic, version, a, b, c)

  def endFrame(): Int =
    Topics.abandon()
    Rx.flush()
    Tree.endFrame()
    (if Ticker.running || Rx.hasPending then Abi.EndFrameBit.WantsNextFrame else 0) |
      (if full then Abi.EndFrameBit.SnapshotComplete else 0)
