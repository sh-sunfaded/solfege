package solfege.i0a

import java.nio.file.{Files, Path, Paths}

import solfege.host.*
import solfege.ir.Abi.EventKind
import solfege.ir.I0aEvent

/** I0a の計測ランナー (SPEC v0.9 §11 の I0a 行)。
  *
  * 使い方: i0a <main.wasm> <outDir> <bad-import.wasm> <abi-mismatch.wasm> [soakFrames]
  * 標準出力に計測値と CHECK 行を出す。CHECK が 1 つでも FAIL なら終了コード 1。
  */
object Main:
  private var failures = 0
  private def check(ok: Boolean, what: String): Unit =
    println(s"CHECK ${if ok then "PASS" else "FAIL"} $what")
    if !ok then failures += 1
  private def section(t: String): Unit = println(s"\n## $t")
  private def ms(ns: Double): String  = f"${ns / 1e6}%.4f ms"
  private def us(ns: Double): String  = f"${ns / 1e3}%.3f µs"

  private def pct(xs: Array[Long], p: Double): Long =
    val s = xs.sorted
    s(math.min(s.length - 1, math.max(0, math.ceil(p / 100.0 * s.length).toInt - 1)))

  private val realClock: Clock = () => Clock.nowNs()

  private final class FakeClock(var t: Long) extends Clock:
    def nowNs(): Long = t

  private def must[A](r: Result[SolfegeError, A], what: String): A = r match
    case Right(a) => a
    case Left(e) =>
      println(s"FATAL $what: $e")
      sys.exit(2)

  /** 1 フレーム (begin → 入力 → end)。 */
  private def frame(h: SolfegeHost, dtUs: Long)(body: => Unit): Result[SolfegeError, FrameInfo] =
    h.beginFrame(dtUs).flatMap { _ =>
      body
      h.endFrame()
    }

  def main(args: Array[String]): Unit =
    if args.length < 4 then
      println("usage: i0a <main.wasm> <outDir> <bad-import.wasm> <abi-mismatch.wasm> [soakFrames]")
      sys.exit(2)
    val wasm       = Files.readAllBytes(Paths.get(args(0)))
    val outDir     = Paths.get(args(1))
    val badImport  = Files.readAllBytes(Paths.get(args(2)))
    val abiBad     = Files.readAllBytes(Paths.get(args(3)))
    val soakFrames = if args.length > 4 then args(4).toLong else 1_000_000L
    Files.createDirectories(outDir)

    println(s"# I0a run (wasm ${wasm.length} bytes, soak $soakFrames frames)")

    section("wasm-features (wasmtime 検証プローブ)")
    val feat = WasmFeatures.probe(wasm)
    println(s"features: $feat")
    check(feat.validWithAll, "全機能有効の wasmtime で検証が通る")
    check(feat.gc && feat.exceptions && feat.tailCall && feat.functionReferences,
      "GC / exceptions / tail-call / function-references がいずれも必須 (1 つ切ると検証失敗)")
    check(wasm.length <= (1 << 20), s"Hello wasm ≤1MB (${wasm.length} bytes)")

    val configs = Seq(EngineConfig(fuel = false, epoch = true), EngineConfig(fuel = true, epoch = true))
    val summary = scala.collection.mutable.LinkedHashMap.empty[String, Seq[String]]
    def note(k: String, v: String): Unit = summary(k) = summary.getOrElse(k, Seq.empty) :+ v

    for cfg <- configs do
      val label = if cfg.fuel then "fuel+epoch" else "epoch のみ"
      section(s"Engine: $label")
      val engine = must(Engine.create(cfg), "engine")

      // JIT コンパイルと .cwasm
      val t0 = Clock.nowNs()
      val jit = must(Module.compile(engine, wasm), "compile")
      val compileNs = Clock.nowNs() - t0
      val cwasm = must(jit.serialize(), "serialize")
      val cwasmPath = outDir.resolve(if cfg.fuel then "main-fuel.cwasm" else "main.cwasm")
      Files.write(cwasmPath, cwasm)
      val deser = Array.fill(20) {
        val s = Clock.nowNs()
        val m = must(Module.deserialize(engine, cwasm), "deserialize")
        val d = Clock.nowNs() - s
        m.close()
        d
      }
      println(s"compile (JIT, Cranelift): ${ms(compileNs.toDouble)}")
      println(s".cwasm ${cwasm.length} bytes, deserialize best ${ms(deser.min.toDouble)} / median ${ms(pct(deser, 50).toDouble)} / max ${ms(deser.max.toDouble)} (20 回)")
      note("JIT compile", s"$label ${ms(compileNs.toDouble)}")
      note(".cwasm deserialize median", s"$label ${ms(pct(deser, 50).toDouble)}")
      check(pct(deser, 50) <= 20_000_000L, s"[$label] .cwasm deserialize ≤20ms (median)")

      val (module, path) = must(Module.load(engine, Some(cwasm), wasm), "load")
      println(s"load path: $path")
      check(path == LoadPath.Precompiled, s"[$label] .cwasm 優先でロード")

      val h = new SolfegeHost(module, HostConfig(), realClock)
      must(h.init(), "init")
      println(s"init (instantiate + start 関数 + ABI 照合 + set_config + solfege_init): ${ms(h.lastInitNs.toDouble)}")
      check(h.subscriptions == 2, s"[$label] subscribe_state(1) が host に届く (mask=${h.subscriptions})")
      note("init", s"$label ${ms(h.lastInitNs.toDouble)}")

      // 初回フレームは full snapshot
      val f0 = must(frame(h, 16_666)(()), "first frame")
      check(f0.snapshot && f0.patches == 2 + 2 * 1024, s"[$label] 初回フレームは full snapshot (${f0.patches} パッチ)")

      // スカラー往復: solfege_event を 1 フレーム 10,000 回 × 100 フレーム
      val perFrame = 10_000
      var evNs = 0L
      var consumed = 0L
      var fr = 0
      while fr < 100 do
        must(h.beginFrame(16_666), "begin")
        val s = Clock.nowNs()
        var i = 0
        while i < perFrame do
          if must(h.handleInput(EventKind.PointerMove, 0L, i.toLong, 0L), "event") then consumed += 1
          i += 1
        evNs += Clock.nowNs() - s
        must(h.endFrame(), "end")
        fr += 1
      val scalarNs = evNs.toDouble / (perFrame * 100)
      println(f"scalar round-trip (handleInput → solfege_event, 1,000,000 回平均): $scalarNs%.1f ns/回 (consumed=$consumed)")
      check(scalarNs <= 2000, s"[$label] スカラー往復 ≤2µs/回")
      check(consumed == 500_000L, s"[$label] consumed ビットが往復する (偶数 a のみ consumed)")
      note("scalar round-trip", f"$label $scalarNs%.1f ns")

      // route (a): end_frame + C バッファ + 検証 + commit
      for n <- Seq(1000, 8192, 20000) do
        must(frame(h, 16_666)(must(h.handleInput(I0aEvent.SetPatchesPerFrame, 0L, n.toLong, 0L), "set n")), "set")
        val xs = Array.fill(200) {
          must(h.beginFrame(16_666), "begin")
          val s = Clock.nowNs()
          val fi = must(h.endFrame(), "end")
          val d = Clock.nowNs() - s
          if fi.patches != n then
            println(s"FATAL patch count ${fi.patches} != $n")
            sys.exit(2)
          d
        }
        val mean = xs.sum.toDouble / xs.length
        println(f"route (a) $n%5d パッチ/フレーム: mean ${ms(mean)}, p50 ${ms(pct(xs, 50).toDouble)}, p99 ${ms(pct(xs, 99).toDouble)} (${mean / n}%.1f ns/パッチ、end_frame+検証+commit)")
        if n == 1000 then
          check(pct(xs, 50) <= 150_000L, s"[$label] route (a) 1000 パッチ ≤0.15ms (p50)")
          note("route (a) 1000 patches p50", s"$label ${ms(pct(xs, 50).toDouble)}")
      must(frame(h, 16_666)(must(h.handleInput(I0aEvent.SetPatchesPerFrame, 0L, 8L, 0L), "set n")), "set")

      // soak: 1 フレーム = begin + pointer move 2 件 + (10 フレームに 1 回) push_state + end (8 パッチ)
      val warm = soakFrames / 10
      var rssWarm = 0L
      var faults = 0L
      var maxFrameNs = 0L
      val sStart = Clock.nowNs()
      val rssStart = Clock.rssKiB()
      var k = 0L
      while k < soakFrames do
        val fs = Clock.nowNs()
        val r = frame(h, 16_666) {
          val _ = h.handleInput(EventKind.PointerMove, 0L, k, 1L)
          val _ = h.handleInput(EventKind.PointerMove, 0L, k + 1, 2L)
          if k % 10 == 0 then
            val _ = h.pushState(1, k.toInt, k, k * 2, k * 3)
        }
        val fd = Clock.nowNs() - fs
        if fd > maxFrameNs then maxFrameNs = fd
        if r.isLeft then faults += 1
        if k == warm then rssWarm = Clock.rssKiB()
        if k % (soakFrames / 10) == 0 then println(s"  frame $k rss ${Clock.rssKiB()} KiB")
        k += 1
      val soakNs = (Clock.nowNs() - sStart).toDouble / soakFrames
      val rssEnd = Clock.rssKiB()
      val growth = (rssEnd - rssWarm).toDouble * 100.0 / rssWarm
      println(f"soak $soakFrames フレーム: ${us(soakNs)}/フレーム, 最大 ${ms(maxFrameNs.toDouble)}, RSS 開始 $rssStart KiB / 10%% 時点 $rssWarm KiB / 終了 $rssEnd KiB ($growth%+.2f%%), trap $faults 回, fuel/frame ${h.lastFuelUsed}")
      check(faults == 0, s"[$label] soak 中の trap 0 回 (StoreLimiter 32MiB 下)")
      check(math.abs(growth) <= 5.0, f"[$label] soak でヒープ (RSS 代理) 増分 ±5%% 以内 ($growth%+.2f%%)")
      note("soak ns/frame", s"$label ${us(soakNs)}")
      note("soak RSS growth (10%→end)", f"$label $growth%+.2f%%")
      note("soak max frame", s"$label ${ms(maxFrameNs.toDouble)}")
      if cfg.fuel then note("fuel/frame (soak)", s"${h.lastFuelUsed}")
      must(h.shutdown(), "shutdown")
      module.close()
      jit.close()
      engine.close()

    // ---- 決定性 (fuel 下、仮想時計、同じ seed) ----
    section("往復決定性 (fuel+epoch、仮想時計)")
    val engF = must(Engine.create(EngineConfig(fuel = true, epoch = true)), "engine")
    val modF = must(Module.compile(engF, wasm), "compile")
    def script(seed: Long): (Long, Long, Vector[Long]) =
      val h = new SolfegeHost(modF, HostConfig(seed = seed, virtualClock = true), realClock)
      must(h.init(), "init")
      var clicks = 0L
      h.onEvent = (kind, id, a, b) => if kind == I0aEvent.Clicked then clicks += a + b
      val fuels = Vector.newBuilder[Long]
      var i = 0
      while i < 2000 do
        must(frame(h, 16_666) {
          must(h.handleInput(EventKind.PointerMove, 0L, i.toLong, 7L), "ev")
          if i % 50 == 0 then must(h.handleInput(EventKind.PointerDown, 3L, i.toLong, 0L), "down")
          if i % 7 == 0 then must(h.pushStateLongs(1, i, Array.tabulate(9)(j => (i * 31 + j).toLong)), "state")
        }, "frame")
        fuels += h.lastFuelUsed
        i += 1
      val r = (h.patchHash, clicks, fuels.result())
      must(h.shutdown(), "shutdown")
      r
    val a1 = script(42L)
    val a2 = script(42L)
    val b1 = script(43L)
    println(f"seed 42: hash=${a1._1}%016x clicks=${a1._2} fuel/frame(最終)=${a1._3.last}")
    println(f"seed 42: hash=${a2._1}%016x clicks=${a2._2}")
    println(f"seed 43: hash=${b1._1}%016x")
    check(a1._1 == a2._1 && a1._2 == a2._2, "同じ seed・同じ入力で 2000 フレームのパッチ列ハッシュと emit_event が一致")
    check(a1._3 == a2._3, "同じ入力で 1 フレームごとの fuel 消費が一致")
    check(a1._1 != b1._1, "seed を変えるとパッチ列が変わる (rng import が効いている)")

    // ---- trap とクラッシュ耐性 ----
    section("制限下 trap・クラッシュ耐性・復旧時間")
    val engE = must(Engine.create(EngineConfig(fuel = false, epoch = true)), "engine")
    val modE = must(Module.compile(engE, wasm), "compile")
    val engFo = must(Engine.create(EngineConfig(fuel = true, epoch = false)), "engine")
    val modFo = must(Module.compile(engFo, wasm), "compile")
    final case class Case(name: String, engine: Engine, module: Module, kind: Int, a: Long, expect: TrapKind => Boolean,
        hcfg: HostConfig = HostConfig(), judged: Boolean = true)
    val cases = Seq(
      Case("Scala 例外 (throw)", engE, modE, I0aEvent.Throw, 0, _ == TrapKind.ScalaException),
      Case("配列の範囲外", engE, modE, I0aEvent.OutOfBounds, 0, _ == TrapKind.WasmTrap(14)),
      Case("null 参照", engE, modE, I0aEvent.NullDeref, 0, _ == TrapKind.WasmTrap(13)),
      Case("無限ループ (epoch)", engE, modE, I0aEvent.InfiniteLoop, 0, _ == TrapKind.WasmTrap(10)),
      Case("無限ループ (fuel のみの Engine)", engFo, modFo, I0aEvent.InfiniteLoop, 0, _ == TrapKind.WasmTrap(11)),
      Case("無限ループ (fuel+epoch、先に来た方)", engF, modF, I0aEvent.InfiniteLoop, 0, k => k == TrapKind.WasmTrap(11) || k == TrapKind.WasmTrap(10)),
      Case("無制限の GC 確保 (既定 deadline 20ms、StoreLimiter 32MiB が先)", engE, modE, I0aEvent.UnboundedAlloc, 0, _ == TrapKind.EngineError),
      Case("無制限の GC 確保 (旧既定 deadline 4ms)", engE, modE, I0aEvent.UnboundedAlloc, 0, _ == TrapKind.WasmTrap(10), HostConfig(frameDeadlineTicks = 4)),
      Case("無制限の GC 確保 (deadline 5 秒、StoreLimiter 32MiB)", engE, modE, I0aEvent.UnboundedAlloc, 0, _ == TrapKind.EngineError,
        HostConfig(frameDeadlineTicks = 5000)),
      Case("無制限の GC 確保 (deadline 5 秒、StoreLimiter 128MiB)", engE, modE, I0aEvent.UnboundedAlloc, 0, _ == TrapKind.EngineError,
        HostConfig(frameDeadlineTicks = 5000, memoryLimitMiB = 128)),
      Case("無制限の GC 確保 (deadline 5 秒、StoreLimiter なし)", engE, modE, I0aEvent.UnboundedAlloc, 0, _ => true,
        HostConfig(frameDeadlineTicks = 5000, memoryLimitMiB = 0), judged = false),
      Case("深い再帰", engE, modE, I0aEvent.DeepRecursion, 0, _ == TrapKind.WasmTrap(0)),
      Case("emit_event 1000 件 (上限 256)", engE, modE, I0aEvent.EventFlood, 1000, _ == TrapKind.HostLimit),
      Case("emit_patch 60,000 回 (コールバック上限 50,000)", engE, modE, I0aEvent.PatchFlood, 60000, _ == TrapKind.HostLimit)
    )
    val recov = Array.newBuilder[Long]
    for c <- cases do
      val h = new SolfegeHost(c.module, c.hcfg, realClock)
      must(h.init(), "init")
      must(frame(h, 16_666)(()), "snapshot")
      must(h.beginFrame(16_666), "begin")
      val s = Clock.nowNs()
      val r = h.handleInput(c.kind, 0L, c.a, 0L)
      val trapNs = Clock.nowNs() - s
      // 復旧後の初回フレーム (full snapshot) まで
      val f = frame(h, 16_666)(())
      val totalNs = Clock.nowNs() - s
      val (kind, msg) = r match
        case Left(SolfegeError.Trapped(k, m, _)) => (Some(k), m)
        case other                               => (None, other.toString)
      val kindStr = kind.map {
        case TrapKind.WasmTrap(code) => s"WasmTrap(${TrapKind.codeName(code)})"
        case k                       => k.toString
      }.getOrElse("なし")
      val snap = f.exists(_.snapshot)
      val cause = msg.indexOf("Caused by:") match
        case -1 => msg.linesIterator.toSeq.lastOption.getOrElse("").trim
        case i  => msg.substring(i + 10).trim.replace('\n', ' ')
      val snapNs = totalNs - trapNs
      // 復旧完了 = trap 検出 → Store 破棄 → 再生成 + init → 次フレームの full snapshot 完了
      val recoverMs = (h.lastRecoveryNs + snapNs).toDouble
      println(f"- ${c.name}: 分類 $kindStr, trap まで ${ms(trapNs.toDouble)}, Store 破棄+再生成+init ${ms(h.lastRecoveryNs.toDouble)}, snapshot フレーム ${ms(snapNs.toDouble)}, 復旧完了 ${ms(recoverMs)}${if c.judged then "" else " (参考、判定外)"}, gen=${h.currentInstanceGen}, 原因=${cause.take(160)}")
      check(kind.exists(c.expect), s"${c.name} → 期待どおりの分類 ($kindStr)")
      check(snap && h.state == HostState.Idle, s"${c.name} → 復旧し full snapshot を再送")
      if c.judged then recov += recoverMs.toLong
      must(h.shutdown(), "shutdown")
    val rs = recov.result()
    println(s"復旧完了の最大 (StoreLimiter ありの全ケース): ${ms(rs.max.toDouble)}")
    check(rs.max <= 50_000_000L, "trap 復旧完了 ≤50ms (StoreLimiter ありの全ケースの最大)")
    note("trap 復旧完了の最大", ms(rs.max.toDouble))

    // パッチ上限超過 (snapshot 以外) → フレーム破棄 + full 再同期
    {
      val h = new SolfegeHost(modE, HostConfig(), realClock)
      must(h.init(), "init")
      must(frame(h, 16_666)(()), "snapshot")
      val before = h.committedPatches
      // このフレームの end_frame で 30,000 パッチ (上限 20,000) を出す
      val f1 = must(frame(h, 16_666)(must(h.handleInput(I0aEvent.SetPatchesPerFrame, 0L, 30000L, 0L), "set")), "overflow frame")
      val committedAfterOverflow = h.committedPatches - before
      must(h.beginFrame(16_666), "begin")
      must(h.handleInput(I0aEvent.SetPatchesPerFrame, 0L, 8L, 0L), "set")
      val f2 = must(h.endFrame(), "resync")
      println(s"- パッチ 30,000 (上限 20,000): 破棄=${f1.discarded}, commit されたパッチ=$committedAfterOverflow, 次フレーム snapshot=${f2.snapshot} (${f2.patches} パッチ)")
      check(f1.discarded && committedAfterOverflow == 0, "パッチ上限超過のフレームは丸ごと破棄 (一部だけ適用しない)")
      check(f2.snapshot, "破棄の次フレームで full snapshot により再同期")
      must(h.shutdown(), "shutdown")
    }

    // Id 世代: 他世代の Id を拒否する (復旧後 instance_gen が進む)
    {
      val h = new SolfegeHost(modE, HostConfig(), realClock)
      must(h.init(), "init")
      val g1 = h.currentInstanceGen
      must(frame(h, 16_666)(()), "snapshot")
      must(h.beginFrame(16_666), "begin")
      val _ = h.handleInput(I0aEvent.Throw, 0L, 0L, 0L)
      val f = must(frame(h, 16_666)(()), "after")
      val (_, id, _, _) = h.patchAt(1)
      val gen = ((id >>> 48) & 0xffffL).toInt
      println(s"- instance_gen: 復旧前 $g1 → 復旧後 ${h.currentInstanceGen} (パッチの Id 上位 16bit = $gen)")
      check(h.currentInstanceGen == g1 + 1 && gen == h.currentInstanceGen, "復旧で instance_gen が進み、新しい Id で snapshot が届く")
      must(h.shutdown(), "shutdown")
    }

    // ---- 再起動ポリシー (60 秒窓で最大 3 回、待ち 0/1/5 秒) ----
    section("再起動ポリシー (仮想時計)")
    {
      val clk = new FakeClock(1_000_000_000L)
      val h = new SolfegeHost(modE, HostConfig(), clk)
      var faults = Vector.empty[Int]
      h.onUiFault = (_, left) => faults = faults :+ left
      must(h.init(), "init")
      def boom(): Unit =
        must(h.beginFrame(16_666), "begin")
        val _ = h.handleInput(I0aEvent.Throw, 0L, 0L, 0L)
      boom() // 1 回目: 待ち 0 → 即復旧
      val s1 = h.state
      clk.t += 100_000_000L
      boom() // 2 回目: 待ち 1 秒
      val waiting = h.beginFrame(16_666)
      clk.t += 1_000_000_000L
      val after1s = h.beginFrame(16_666).isRight
      val _ = h.handleInput(I0aEvent.Throw, 0L, 0L, 0L) // 3 回目: 待ち 5 秒
      clk.t += 4_000_000_000L
      val at4s = h.beginFrame(16_666)
      clk.t += 1_000_000_000L
      val at5s = h.beginFrame(16_666).isRight
      val _ = h.handleInput(I0aEvent.Throw, 0L, 0L, 0L) // 4 回目 (60 秒以内): 恒久フォールバック
      val passthrough = h.handleInput(EventKind.PointerDown, 0L, 0L, 0L)
      println(s"- 1 回目後 state=$s1, 2 回目直後 beginFrame=$waiting, 1 秒後再開=$after1s, 3 回目後 4 秒時点=$at4s, 5 秒後再開=$at5s, 4 回目後 恒久=${h.isPermanentlyFaulted}, 入力素通し=$passthrough, onUiFault restartsLeft=${faults.mkString(",")}")
      check(s1 == HostState.Idle, "1 回目: 待ち 0 で即復旧")
      check(waiting == Left(SolfegeError.Unavailable(false)) && after1s, "2 回目: 1 秒待ってから復旧")
      check(at4s == Left(SolfegeError.Unavailable(false)) && at5s, "3 回目: 5 秒待ってから復旧")
      check(h.isPermanentlyFaulted && passthrough == Right(false), "4 回目 (60 秒以内): 恒久フォールバック、入力はゲームへ素通し")
      check(faults == Vector(2, 1, 0, 0), "onUiFault に restartsLeft が 2,1,0,0 で届く")

      val clk2 = new FakeClock(1_000_000_000L)
      val h2 = new SolfegeHost(modE, HostConfig(), clk2)
      must(h2.init(), "init")
      var ok = true
      for _ <- 0 until 6 do
        must(h2.beginFrame(16_666), "begin")
        val _ = h2.handleInput(I0aEvent.Throw, 0L, 0L, 0L)
        clk2.t += 61_000_000_000L
        ok = ok && !h2.isPermanentlyFaulted
      check(ok, "60 秒より間隔があけば、何度 trap しても恒久フォールバックにならない")
    }

    // ---- 不正モジュール ----
    section("不正モジュール")
    {
      val m1 = must(Module.compile(engE, badImport), "compile bad-import")
      val r1 = new SolfegeHost(m1, HostConfig(), realClock).init()
      println(s"- solfege 以外の import (env.foo): $r1")
      check(r1.left.exists { case SolfegeError.InitFailed(_) => true; case _ => false }, "solfege 以外の import を持つモジュールは InitFailed")
      val m2 = must(Module.compile(engE, abiBad), "compile abi-mismatch")
      val r2 = new SolfegeHost(m2, HostConfig(), realClock).init()
      println(s"- abi_version major=2: $r2")
      check(r2.left.exists { case SolfegeError.AbiMismatch(_, _) => true; case _ => false }, "ABI major 不一致は AbiMismatch")
      val corrupt = Files.readAllBytes(outDir.resolve("main.cwasm")).clone()
      corrupt(corrupt.length / 2) = (corrupt(corrupt.length / 2) ^ 0x5a).toByte
      val truncated = java.util.Arrays.copyOf(corrupt, corrupt.length / 3)
      val t = Clock.nowNs()
      val r3 = Module.load(engE, Some(truncated), wasm)
      val fallbackNs = Clock.nowNs() - t
      println(s"- 壊れた .cwasm (途中で切断): ${r3.map(_._2)} (${ms(fallbackNs.toDouble)})")
      check(r3.exists { case (_, LoadPath.JitFallback(_)) => true; case _ => false }, "壊れた .cwasm は JIT へフォールバック")
      val engF2 = must(Engine.create(EngineConfig(fuel = true, epoch = true)), "engine")
      val r4 = Module.load(engE, Some(Files.readAllBytes(outDir.resolve("main-fuel.cwasm"))), wasm)
      println(s"- Engine 設定違い (fuel 有効で作った .cwasm を epoch のみの Engine で): ${r4.map(_._2)}")
      check(r4.exists { case (_, LoadPath.JitFallback(_)) => true; case _ => false }, "Engine 設定の違う .cwasm は拒否され JIT へフォールバック")
      engF2.close()
    }

    // ---- epoch deadline の校正 (GC 停止が deadline に入る、§5.4) ----
    section("epoch deadline の校正 (フレーム内の文字列生成)")
    for strings <- Seq(0, 100, 1000) do
      val h = new SolfegeHost(modE, HostConfig(frameDeadlineTicks = 1000), realClock)
      must(h.init(), "init")
      must(frame(h, 16_666)(must(h.handleInput(I0aEvent.SetStringsPerFrame, 0L, strings.toLong, 0L), "set")), "set")
      val xs = Array.fill(20000) {
        val s = Clock.nowNs()
        must(frame(h, 16_666)(()), "frame")
        Clock.nowNs() - s
      }
      println(f"- 文字列 $strings%4d 個/フレーム: p50 ${ms(pct(xs, 50).toDouble)}, p99 ${ms(pct(xs, 99).toDouble)}, p99.9 ${ms(pct(xs, 99.9).toDouble)}, max ${ms(xs.max.toDouble)}")
      note(s"frame time strings=$strings (p50/p99/max)", s"${ms(pct(xs, 50).toDouble)} / ${ms(pct(xs, 99).toDouble)} / ${ms(xs.max.toDouble)}")
      must(h.shutdown(), "shutdown")
      // 旧既定 4 tick (約 3〜4ms) と新既定 20 tick で同じ負荷を回したときの trap 回数
      for ticks <- Seq(4L, 20L) do
        val h4 = new SolfegeHost(modE, HostConfig(frameDeadlineTicks = ticks), realClock)
        must(h4.init(), "init")
        must(frame(h4, 16_666)(must(h4.handleInput(I0aEvent.SetStringsPerFrame, 0L, strings.toLong, 0L), "set")), "set")
        var traps = 0
        var i = 0
        while i < 20000 do
          frame(h4, 16_666)(()) match
            case Left(SolfegeError.Trapped(_, _, _)) => traps += 1 // 待ち中の Unavailable は数えない
            case _                                  => ()
          if h4.isPermanentlyFaulted then i = 20000
          i += 1
        println(s"  deadline $ticks tick で 20,000 フレーム: trap $traps 回${if h4.isPermanentlyFaulted then " (恒久フォールバックに到達)" else ""}")
        note(s"deadline $ticks tick traps strings=$strings", s"$traps")
        if ticks == 20L then check(traps == 0, s"新既定 deadline 20 tick では文字列 $strings 個/フレームでも trap しない")

    // ---- 循環ごみの soak (A16) ----
    section("循環参照ごみの soak (SPEC §15.3 A16)")
    var cycleMaxNs = 0L
    def cycleSoak(cyclicMode: Boolean, deadline: Long = 20): (Long, String, Double, Boolean) =
      cycleMaxNs = 0L
      val h = new SolfegeHost(modE, HostConfig(frameDeadlineTicks = deadline), realClock)
      must(h.init(), "init")
      must(frame(h, 16_666)(must(h.handleInput(I0aEvent.SetCyclesPerFrame, 0L, 10L, if cyclicMode then 0L else 1L), "set")), "set")
      val n = math.min(soakFrames, 200_000L)
      var i = 0L
      var firstFault = -1L
      var why = ""
      val s = Clock.nowNs()
      val lastNs = new Array[Long](100)
      while i < n && firstFault < 0 do
        val fs = Clock.nowNs()
        val fr = frame(h, 16_666)(())
        val fd = Clock.nowNs() - fs
        lastNs((i % 100).toInt) = fd
        if fd > cycleMaxNs then cycleMaxNs = fd
        fr match
          case Left(SolfegeError.Trapped(k, m, _)) =>
            firstFault = i
            why = s"$k: " + m.indexOf("Caused by:").match
              case -1 => m.linesIterator.toSeq.headOption.getOrElse("")
              case j  => m.substring(j + 10).trim.replace('\n', ' ')
          case Left(e)  => firstFault = i; why = e.toString
          case Right(_) => ()
        i += 1
      val per = (Clock.nowNs() - s).toDouble / i
      if firstFault >= 0 then println(f"  (失敗直前まで、deadline $deadline tick) 最終 100 フレームの平均 ${us(lastNs.sum.toDouble / lastNs.length)}")
      val recovered = h.state == HostState.Idle && frame(h, 16_666)(()).exists(_.snapshot)
      must(h.shutdown(), "shutdown")
      (firstFault, why, per, recovered)
    val limit = math.min(soakFrames, 200_000L)
    val (cf, cwhy, cper, crec) = cycleSoak(true)
    // 対照は「漏れるか」だけを見るので deadline を長くする (GC 停止による epoch trap と分ける)
    val (af, awhy, aper, _) = cycleSoak(false, deadline = 5000)
    val aMax = cycleMaxNs
    val (lf, lwhy, _, _) = cycleSoak(true, deadline = 5000)
    println(f"- 循環ペア (deadline 5 秒): ${if lf < 0 then "失敗なし" else s"フレーム $lf で失敗, 原因 $lwhy"}")
    if cf >= 0 then println(f"- 循環ペア 10 組/フレーム: フレーム $cf で失敗 (${cf * 10} ペア), ${us(cper)}/フレーム, 原因 $cwhy, 復旧して snapshot 再送=$crec")
    else println(f"- 循環ペア 10 組/フレーム: $limit フレーム失敗なし, ${us(cper)}/フレーム")
    println(f"- 対照 (片方向参照 10 組/フレーム、deadline 5 秒): ${if af < 0 then s"$limit フレーム失敗なし" else s"フレーム $af で失敗 ($awhy)"}, ${us(aper)}/フレーム, 最大フレーム ${ms(aMax.toDouble)}")
    check(af < 0, s"非循環のごみは回収される ($limit フレーム、StoreLimiter 32MiB 下で失敗なし)")
    check(cf < 0 || crec, "循環ごみで GC ヒープが溢れても host は落ちず、復旧して snapshot を再送する")
    note("循環ごみ soak (10 ペア/フレーム)", if cf < 0 then s"$limit frames OK" else s"フレーム $cf で GC ヒープ枯渇 (非循環の対照は $limit フレーム OK)")

    // ---- N9: 重めの負荷で fuel+epoch と epoch のみを交互に比べる ----
    section("N9: fuel+epoch vs epoch のみ (1000 パッチ + 文字列 100 個/フレーム)")
    {
      val res = scala.collection.mutable.Map.empty[String, Vector[Long]]
      for round <- 0 until 3; (name, eng, mod) <- Seq(("epoch のみ", engE, modE), ("fuel+epoch", engF, modF)) do
        val h = new SolfegeHost(mod, HostConfig(frameDeadlineTicks = 1000), realClock)
        must(h.init(), "init")
        must(frame(h, 16_666) {
          must(h.handleInput(I0aEvent.SetPatchesPerFrame, 0L, 1000L, 0L), "set")
          must(h.handleInput(I0aEvent.SetStringsPerFrame, 0L, 100L, 0L), "set")
        }, "set")
        val xs = Array.fill(5000) {
          val s = Clock.nowNs()
          must(frame(h, 16_666)(()), "frame")
          Clock.nowNs() - s
        }
        res(name) = res.getOrElse(name, Vector.empty) :+ pct(xs, 50)
        if round == 2 && eng.config.fuel then println(s"  fuel/frame ${h.lastFuelUsed}")
        must(h.shutdown(), "shutdown")
      res.foreach((k, v) => println(s"- $k: p50 ${v.map(x => ms(x.toDouble)).mkString(" / ")} (3 巡)"))
      val e = res("epoch のみ").sorted.apply(1).toDouble
      val f = res("fuel+epoch").sorted.apply(1).toDouble
      println(f"- fuel を足した増分 (中央値どうし): ${(f - e) * 100 / e}%+.1f%%")
      note("N9 heavy frame p50 (epoch / fuel+epoch)", f"${ms(e)} / ${ms(f)} (${(f - e) * 100 / e}%+.1f%%)")
    }

    section("要約")
    summary.foreach((k, v) => println(s"- $k: ${v.mkString(" | ")}"))
    println(s"\nFAILURES $failures")
    if failures > 0 then sys.exit(1)
