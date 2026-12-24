package solfege.host

import solfege.ir.{Abi, Fnv, Limits}

/** 止まった UI をどう作り直すか (SPEC §15.3 A8)。 */
final case class RestartPolicy(
    windowMs: Long = 60_000L,
    maxRestarts: Int = 3,
    backoffMs: Vector[Long] = Vector(0L, 1_000L, 5_000L)
)

/** host の設定。既定値は SPEC §5.4 / §9 / §15.3。 */
final case class HostConfig(
    /** UI サーフェスの大きさ (論理ピクセル)。 */
    surfaceWidth: Int = 1280,
    surfaceHeight: Int = 720,
    /** 言語タグ。ASCII 8 文字まで。 */
    locale: String = "ja-JP",
    /** wasm の GC ヒープの上限。 */
    memoryLimitMiB: Int = 32,
    /** epoch の刻み。 */
    epochIntervalMs: Int = 1,
    /** instantiate から solfege_init までの制限時間。作り直した直後の、画面全体を組み立てるフレームにも使う。 */
    initDeadlineMs: Int = 1000,
    /** 1 フレームの wasm 呼び出し全体の制限時間。暴走を止めるためのもので、予算ではない。
      * 大きな画面を 1 フレームで開くなら、遅い機械でもその時間に収まるようにする (目安は examples/i1 の bench)。
      */
    frameDeadlineMs: Int = 20,
    /** 命令数でも制限する。決定性テスト用 (N9)。 */
    fuel: Boolean = false,
    initFuel: Long = 1_000_000_000L,
    fuelPerFrame: Long = 100_000_000L,
    atlasBudgetMiB: Int = 64,
    seed: Long = 0x5eedL,
    /** `now_ms` を beginFrame の dt だけで進める (決定性テスト用)。 */
    virtualClock: Boolean = false,
    limits: Limits = Limits(),
    restart: RestartPolicy = RestartPolicy(),
    /** 登録名。並び順がそのまま FontRef / AtlasRef の番号になる。 */
    fonts: Vector[String] = Vector.empty,
    atlases: Vector[String] = Vector.empty
):
  /** 範囲を調べる。問題がなければ None。 */
  def problem: Option[SolfegeError] =
    def bad(field: String, reason: String) = Some(SolfegeError.ConfigInvalid(field, reason))
    if surfaceWidth < 1 || surfaceWidth > 16_384 then bad("surfaceWidth", "1〜16384")
    else if surfaceHeight < 1 || surfaceHeight > 16_384 then bad("surfaceHeight", "1〜16384")
    else if locale.length > 8 || locale.exists(c => c <= ' ' || c > '~') then bad("locale", "ASCII 8 文字まで")
    else if memoryLimitMiB < 1 || memoryLimitMiB > 1024 then bad("memoryLimitMiB", "1〜1024")
    else if epochIntervalMs < 1 || epochIntervalMs > 100 then bad("epochIntervalMs", "1〜100")
    else if initDeadlineMs < epochIntervalMs then bad("initDeadlineMs", "epochIntervalMs 以上")
    else if frameDeadlineMs < epochIntervalMs * 2 then bad("frameDeadlineMs", "epochIntervalMs の 2 倍以上")
    else if fuel && (initFuel <= 0L || fuelPerFrame <= 0L) then bad("fuelPerFrame", "1 以上")
    else if atlasBudgetMiB < 1 || atlasBudgetMiB > 4096 then bad("atlasBudgetMiB", "1〜4096")
    else if limits.inputQueueCap < 16 || limits.inputQueueCap > 65_536 then bad("limits", "inputQueueCap は 16〜65536")
    else if restart.maxRestarts < 0 || restart.windowMs < 1L || restart.windowMs > HostConfig.MaxWaitMs then bad("restart", s"windowMs は 1〜${HostConfig.MaxWaitMs}")
    else if restart.backoffMs.isEmpty || restart.backoffMs.exists(ms => ms < 0L || ms > HostConfig.MaxWaitMs) then bad("restart", s"backoffMs は 0〜${HostConfig.MaxWaitMs} を 1 つ以上")
    else if fonts.length > 256 || fonts.distinct.length != fonts.length then bad("fonts", "名前は重複なしで 256 個まで")
    else if atlases.length > 256 || atlases.distinct.length != atlases.length then bad("atlases", "名前は重複なしで 256 個まで")
    else if limits.maxNodes < 1 || limits.maxNodes > 1_000_000 || limits.maxDepth < 1 || limits.maxDepth > 256 then bad("limits", "maxNodes / maxDepth")
    else if limits.maxPatches < 16 || limits.maxPatches > 1_000_000 || limits.maxEvents < 0 || limits.maxEvents > 65_536 then bad("limits", "maxPatches / maxEvents")
    else if limits.maxHostCalls < 16 then bad("limits", "maxHostCalls は 16 以上")
    else if limits.maxStringBytes < 16 || limits.maxStringBytes > 65_536 then bad("limits", "maxStringBytes は 16〜65536")
    else if limits.maxStateBytes < 32 || limits.maxStateBytes > 1_048_576 then bad("limits", "maxStateBytes は 32〜1048576")
    else if limits.maxTextBytes < 0 || limits.maxTextBytes > (1 << 30) then bad("limits", "maxTextBytes は 0〜1073741824")
    else if limits.maxTreeWork < 1 || limits.maxLayoutWork < 1 then bad("limits", "maxTreeWork / maxLayoutWork は 1 以上")
    else None

  /** init の前に `solfege_set_config` で渡す値 (SPEC §17 の key 表)。 */
  private[host] def entries(instanceGen: Int): List[(Int, Long)] =
    import Abi.ConfigKey as K
    val tag = locale.iterator.zipWithIndex.map((c, i) => c.toLong << (i * 8)).sum
    List(
      K.InstanceGen      -> instanceGen.toLong,
      K.SurfaceW         -> surfaceWidth.toLong,
      K.SurfaceH         -> surfaceHeight.toLong,
      K.ScaleF32Bits     -> java.lang.Float.floatToRawIntBits(1f).toLong,
      K.Seed             -> seed,
      K.MemoryLimitMiB   -> memoryLimitMiB.toLong,
      K.FuelPerFrame     -> (if fuel then fuelPerFrame else 0L),
      K.EpochIntervalMs  -> epochIntervalMs.toLong,
      K.AtlasBudgetBytes -> (atlasBudgetMiB.toLong << 20),
      K.Locale           -> tag,
      K.MaxNodes         -> limits.maxNodes.toLong,
      K.MaxDepth         -> limits.maxDepth.toLong,
      K.MaxPatches       -> limits.maxPatches.toLong,
      K.MaxHostCalls     -> limits.maxHostCalls.toLong,
      K.MaxEvents        -> limits.maxEvents.toLong,
      K.MaxStringBytes   -> limits.maxStringBytes.toLong,
      K.MaxStateBytes    -> limits.maxStateBytes.toLong,
      K.InputQueueCap    -> limits.inputQueueCap.toLong
    ) ++ fonts.zipWithIndex.map((n, i) => (K.FontBase + i) -> Fnv.string(n)) ++
      atlases.zipWithIndex.map((n, i) => (K.AtlasBase + i) -> Fnv.string(n))

object HostConfig:
  /** 再起動までの待ち時間と、再起動の回数を数える期間の上限 (1 日)。 */
  private inline val MaxWaitMs = 86_400_000L
