package solfege.i1

import java.nio.charset.StandardCharsets.UTF_8

import scala.util.Random

import solfege.host.*
import solfege.ir.*
import solfege.kit.*

/** I1 の検査と計測 (SPEC §11 I1 行)。
  *
  * 使い方: i1 <verify|bench|soak|fuzz|precompile> <main.wasm> [--cwasm <事前コンパイル済み>] [--dev <fastLink の main.wasm>] [--fixtures <dir>] [--frames N] [--seed N] [--deadline ms]
  * CHECK が 1 つでも FAIL なら終了コード 1。
  */
object Main:
  // ---- UI との約束 (examples/i1/ui の Main と同じ番号) ----
  val scene = NumTopic(0, 1)
  val units = NumTopic(1, 60)
  val rows  = NumTopic(2, 300)
  val fault = NumTopic(3, 2)

  import Check.{must, section}

  def main(raw: Array[String]): Unit =
    val args = Args(raw)
    args.positional match
      case Vector(cmd, wasmPath) =>
        val wasm = Io.read(wasmPath)
        cmd match
          case "precompile" => precompile(wasm, args)
          case "verify" => Verify.run(wasm, args)
          case "bench"  => Bench.run(load(_, wasm, args), args.int("frames", 20_000))
          case "soak"   => Soak.run(load(_, wasm, args), args.int("frames", 200_000), config(args))
          case "fuzz"   => FuzzRun.run(load(_, wasm, args), args.int("frames", 20_000), args.int("seed", 1), config(args))
          case other =>
            println(s"知らないコマンド: $other")
            sys.exit(2)
        Check.finish()
      case _ =>
        println("usage: i1 <verify|bench|soak|fuzz|precompile> <main.wasm> [--cwasm main.cwasm] [--dev main.wasm] [--fixtures dir] [--frames N] [--seed N] [--deadline ms]")
        sys.exit(2)

  /** `--deadline ミリ秒`: 1 フレームの制限時間。他の仕事と相乗りする環境で長く回すときに延ばす。 */
  private def config(args: Args): HostConfig =
    val c = HostConfig()
    c.copy(frameDeadlineMs = args.int("deadline", c.frameDeadlineMs))

  /** UI モジュールを読む。`--cwasm` があれば、出荷時と同じく事前コンパイル済みのものを SHA-256 で確かめて読む。 */
  private def load(engine: WasmEngine, wasm: Array[Byte], args: Args): WasmModule =
    val pre = args.get("cwasm").map { p =>
      val code = Io.read(p)
      Precompiled(code, Sha256.hex(code))
    }
    val m = must(WasmModule.load(engine, pre, wasm), "load")
    if pre.nonEmpty then Check(m.loadedBy == LoadPath.Precompiled, "事前コンパイル済みの .cwasm で動かす")
    m

  /** .cwasm を書き出す (`--out`、`--baseline` で CPU 機能を下限に合わせる)。 */
  private def precompile(wasm: Array[Byte], args: Args): Nothing =
    val cfg = HostConfig()
    val engine = must(WasmEngine.create(if args.flag("baseline") then EngineConfig.baseline(cfg) else EngineConfig.of(cfg)), "engine")
    val code = must(WasmModule.compile(engine, wasm).flatMap(_.serialize()), "compile")
    Io.write(args.get("out").getOrElse("main.cwasm"), code)
    println(s"${Sha256.hex(code)}  ${code.length} バイト")
    sys.exit(0)

/** 1 つの UI モジュールと、そこから作った host。 */
final class Rig(module: UiModule, val cfg: HostConfig, clock: () => Long = () => Clock.nowNs()):
  import Check.must
  val host = SolfegeHost(module, cfg, clock)
  var faults = Vector.empty[(SolfegeError, Int)]
  var reports = Vector.empty[UiReport]
  var noisy = 0
  host.onUiFault = (e, n) => faults = faults :+ (e, n)
  host.onReport = r => if reports.size < 1000 then reports = reports :+ r
  host.on(AppEvent[Int](0x1001))(_ => noisy += 1)
  must(host.init(), "init")

  def frame(dtUs: Long = 16_667L)(body: => Unit = ()): Result[SolfegeError, FrameInfo] =
    must(host.beginFrame(dtUs), "beginFrame")
    body
    host.endFrame()
  def ok(dtUs: Long = 16_667L)(body: => Unit = ()): FrameInfo = must(frame(dtUs)(body), "frame")
  def scene(n: Int): Unit = put(Main.scene, n.toLong)
  def put(t: NumTopic, v: Long*): Unit =
    val a = new Array[Long](t.size)
    v.copyToArray(a): Unit
    must(host.topics.put(t, a), "put")
  def texts: Vector[String] =
    val out = Vector.newBuilder[String]
    def go(n: TreeNode): Unit =
      if n.kind == NodeKind.Text.code then out += n.text.toString
      var i = 0
      while i < n.childCount do
        go(n.child(i))
        i += 1
    go(host.tree.root(Layer.Base))
    out.result()
  /** 差分を当て続けた木と、いま取り直した全量が同じか。 */
  def sameAsSnapshot(): Boolean =
    val a = host.tree.dump()
    host.resync()
    ok()(): Unit
    a == host.tree.dump()

/** 20 人ぶんの HUD の値。毎フレーム割り当てなしで書き換える。 */
final class HudData:
  val words = new Array[Long](60)
  def fill(frame: Int, colors: Boolean): Unit =
    var i = 0
    while i < 20 do
      words(i * 3) = ((frame * 7L + i * 13L) % 1000L) + 1L
      words(i * 3 + 1) = 1000L
      if colors || frame == 0 then words(i * 3 + 2) = (((frame * 0x010203L + i * 0x111L) & 0xffffffL) << 8) | 0xffL
      i += 1

object Verify:
  import Check.{must, section}

  private def ms(ns: Long): String = f"${ns / 1e6}%.2f ms"

  def run(wasm: Array[Byte], args: Args): Unit =
    val cfg = HostConfig()
    val engine = must(WasmEngine.create(EngineConfig.of(cfg)), "engine")

    section("モジュールの検査")
    val feat = WasmFeatures.probe(wasm)
    println(s"features: $feat")
    Check(feat.valid, "全機能を有効にした wasmtime で検証が通る")
    Check(feat.gc && feat.exceptions && feat.tailCall && feat.functionReferences, "GC / exceptions / tail-call / function-references がどれも必須")
    Check(wasm.length <= (1 << 20), s"wasm ≤1MB (${wasm.length} バイト)")

    val t0 = Clock.nowNs()
    val module = must(WasmModule.compile(engine, wasm), "compile")
    println(s"compile: ${ms(Clock.nowNs() - t0)}")

    cwasm(engine, module, wasm, cfg)
    args.get("fixtures").foreach(d => rejects(engine, d))
    basics(module)
    list(module)
    events(module)
    faults(wasm, module)
    recycle(module)
    determinism(wasm)
    args.get("dev").foreach(p => devBuild(engine, Io.read(p)))
    module.close()
    engine.close()

  private def cwasm(engine: WasmEngine, module: WasmModule, wasm: Array[Byte], cfg: HostConfig): Unit =
    section(".cwasm (事前コンパイル)")
    // FIPS 180-4 の例題
    val known = List(
      "" -> "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
      "abc" -> "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
      "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq" -> "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
      "a" * 1_000_000 -> "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0"
    )
    Check(known.forall((m, h) => List(false, true).forall(p => Sha256.hex(m.getBytes("US-ASCII"), p) == h)), "SHA-256 が例題と一致する (SHA 命令あり・なしの両方)")
    val code = must(module.serialize(), "serialize")
    val t0 = Clock.nowNs()
    val sha = Sha256.hex(code)
    val shaNs = Clock.nowNs() - t0
    val t1 = Clock.nowNs()
    Check(Sha256.hex(code, portable = true) == sha, "2 つの経路が同じ値になる")
    val softNs = Clock.nowNs() - t1
    // 起動のときは、wasmtime の Engine もできたばかりで、GC の型の登録から始まる。同じ Engine で読み直すと、型が登録済みなので
    // 半分ほどの時間で済んでしまう (参考に両方を測る)
    val load  = Samples("load (起動時。照合込み)", 20)
    val again = Samples("load (同じ Engine で 2 回目)", 20)
    for _ <- 0 until 20 do
      val fresh = must(WasmEngine.create(EngineConfig.of(cfg)), "engine")
      def one(into: Samples): WasmModule =
        val t = Clock.nowNs()
        val m = must(WasmModule.load(fresh, Some(Precompiled(code, sha)), wasm), "load")
        into.add(Clock.nowNs() - t)
        if m.loadedBy != LoadPath.Precompiled then Check(false, s".cwasm から読む: ${m.loadedBy}")
        m
      val m = one(load)
      one(again).close()
      m.close()
      fresh.close()
    println(s"${code.length} バイト、SHA-256 ${ms(shaNs)} (SHA 命令なしの経路 ${ms(softNs)})")
    println(load.line)
    println(again.line)
    Check.perf(load.pct(50) <= 20_000_000L, ".cwasm の読み込み ≤20ms (起動時の p50、SHA-256 照合込み)")
    def fallback(what: String, pre: Precompiled, e: WasmEngine = engine): Unit =
      val m = must(WasmModule.load(e, Some(pre), wasm), what)
      val good = m.loadedBy match
        case LoadPath.Fallback(why) =>
          println(s"  $what → $why")
          true
        case _ => false
      Check(good && Rig(m, cfg.copy(fuel = e.config.fuel)).ok()().snapshot, s"$what なら .wasm から作り直して動く")
      m.close()
    val broken = code.clone()
    broken(broken.length / 2) = (broken(broken.length / 2) ^ 1).toByte
    fallback("1 ビット化けた .cwasm", Precompiled(broken, sha))
    fallback("別物の SHA-256", Precompiled(code, "0" * 64))
    val fuelEngine = must(WasmEngine.create(EngineConfig.of(cfg.copy(fuel = true))), "engine")
    fallback("Engine の設定が違う .cwasm", Precompiled(code, sha), fuelEngine)
    fuelEngine.close()
    // 配布用: CPU 機能を下限に合わせたコード。この機械の engine でもそのまま読める
    val base = must(WasmEngine.create(EngineConfig.baseline(cfg)), "engine")
    val bm = must(WasmModule.compile(base, wasm), "compile")
    val bcode = must(bm.serialize(), "serialize")
    bm.close()
    base.close()
    val m = must(WasmModule.load(engine, Some(Precompiled(bcode, Sha256.hex(bcode))), wasm), "load")
    println(s"  下限 CPU 向け .cwasm ${bcode.length} バイト → ${m.loadedBy}")
    Check(m.loadedBy == LoadPath.Precompiled && Rig(m, cfg).ok()().snapshot, "下限の CPU に合わせた .cwasm も読めて動く")
    m.close()

  private def rejects(engine: WasmEngine, dir: String): Unit =
    section("受け付けないモジュール")
    def read(file: String): String = String(Io.read(s"$dir/$file"), UTF_8)
    def tryInit(wat: String): Result[SolfegeError, Unit] =
      for
        wasm <- WasmModule.fromWat(wat.getBytes(UTF_8))
        m    <- WasmModule.compile(engine, wasm)
        host = SolfegeHost(m, HostConfig(), () => Clock.nowNs())
        _    <- host.init()
        _    <- host.shutdown()
      yield ()
    val a = tryInit(read("bad-import.wat"))
    println(s"  solfege 以外の import: ${a.left.map(_.message)}")
    Check(a match { case Left(_: SolfegeError.InitFailed) => true; case _ => false }, "solfege 以外の import は InitFailed")
    val b = tryInit(read("abi-mismatch.wat"))
    println(s"  版違い: ${b.left.map(_.message)}")
    Check(b == Left(SolfegeError.AbiMismatch(Abi.Version, 0x00020000)), "major の違いは AbiMismatch")
    // メモリの上限は線形メモリ 1 本ごと、表 1 つごとに掛かるので、数で逃げられないように、使わないものは 1 つも認めない。
    // ほかの理由で断られたのと取り違えないように、そのままなら受け付けるモジュールに 1 つだけ足して比べる
    val plain = read("minimal.wat")
    Check(tryInit(plain) == Right(()), "何もしない正しいモジュールは受け付ける")
    val extra = List(
      "(memory 1)"        -> "線形メモリ",
      "(table 1 funcref)" -> "表",
      "(func (result i32) (i32x4.extract_lane 0 (v128.const i32x4 0 0 0 0)))" -> "SIMD"
    )
    for (part, what) <- extra do
      val r = tryInit(plain.replace("(;part;)", part))
      println(s"  $what: ${r.left.map(_.message)}")
      Check(r match { case Left(_: SolfegeError.InitFailed) => true; case _ => false }, s"$what を使うものは InitFailed")

  private def basics(module: UiModule): Unit =
    section("往復の基本")
    val r = Rig(module, HostConfig())
    val f0 = r.ok()()
    Check(f0.snapshot && r.texts == Vector("idle"), s"最初のフレームは full snapshot (${f0.patches} パッチ、${r.texts})")
    val f1 = r.ok()()
    Check(!f1.uiRan, "変化のないフレームは wasm を呼ばない")
    val hud = HudData()
    hud.fill(0, true)
    r.scene(1)
    must(r.host.topics.put(Main.units, hud.words), "put")
    val f2 = r.ok()()
    println(s"HUD 表示: ${f2.patches} パッチ、ノード ${r.host.tree.nodeCount}")
    val want = (0 until 20).toVector.flatMap(i => Vector(s"ユニット$i", s"HP ${hud.words(i * 3)} / 1000"))
    Check(r.texts == want, "HUD の文字列が値どおり")
    hud.fill(1, true)
    must(r.host.topics.put(Main.units, hud.words), "put")
    val f3 = r.ok()()
    println(s"HUD 全更新: ${f3.patches} パッチ、変わったノード ${r.host.tree.dirtyCount}")
    Check(r.host.tree.dirtyCount == 100, "HUD の 100 ノードすべてが 1 フレームで更新される")
    Check(r.host.tree.checkInvariants().isEmpty && r.sameAsSnapshot(), "差分適用の結果 = 全置換の結果")
    Check(r.faults.isEmpty && r.reports.isEmpty, "停止も報告もない")
    must(r.host.shutdown(), "shutdown")

  private def list(module: UiModule): Unit =
    section("一覧の並べ替え (キー付き)")
    val r = Rig(module, HostConfig())
    r.scene(2)
    val rnd = Random(7)
    var items = Vector.empty[(Int, Int)]
    var next = 1
    var same = true
    var snap = true
    for f <- 0 until 400 do
      rnd.nextInt(5) match
        case 0 if items.size < 280 => items = items.patch(rnd.nextInt(items.size + 1), List((next, rnd.nextInt(100))), 0); next += 1
        case 1 if items.nonEmpty   => items = items.patch(rnd.nextInt(items.size), Nil, 1)
        case 2                     => items = rnd.shuffle(items)
        case 3                     => items = items.map((k, _) => (k, rnd.nextInt(100)))
        case _                     => for _ <- 0 until math.min(20, 280 - items.size) do { items = items :+ (next, 0); next += 1 }
      r.put(Main.rows, (items.size.toLong +: items.map((k, v) => (k.toLong << 32) | v.toLong))*)
      r.ok()(): Unit
      same &&= r.texts == items.flatMap((k, v) => Vector(s"#$k", s"$v"))
      if f % 20 == 0 then snap &&= r.sameAsSnapshot()
    Check(same, s"400 フレームの追加・削除・並べ替え・値の変更がすべて反映される (最後は ${items.size} 件)")
    Check(snap && r.host.tree.checkInvariants().isEmpty, "途中のどこで全量を取り直しても同じ木になる")
    Check(r.faults.isEmpty, "停止しない")
    must(r.host.shutdown(), "shutdown")

  private def events(module: UiModule): Unit =
    section("入力の往復")
    val r = Rig(module, HostConfig())
    r.scene(3)
    r.put(Main.units, 0L)
    r.ok()(): Unit
    val root = r.host.tree.root(Layer.Base).child(0).child(0)
    val row = root.child(root.childCount - 1).child(0)
    def click(id: Id) = must(r.host.event(Event.Action(id, ActionKind.Activate, InputSource.Pointer, Vec2.zero)), "event")
    var consumed = false
    r.ok() { consumed = click(row.id) }: Unit
    // 行の onClick と、泡のように上がった先の列の onClick の両方が動く
    println(s"  クリック後: ${r.texts.take(3)}")
    Check(consumed && r.texts.head == "tick 0 total 1", "クリックが UI の状態を変え、結果が差分で戻る")
    var miss = true
    r.ok() { miss = click(Id.fromRaw(0x7000L)) }: Unit
    Check(!miss, "知らない宛先は消費しない")
    val n = 1_000_000
    must(r.host.beginFrame(0L), "begin")
    val e = Event.Wheel(Id.none, Vec2.zero, Vec2.zero)
    val t0 = Clock.nowNs()
    var i = 0
    while i < n do
      if i % 2000 == 1999 then // 1 フレームの制限時間に収まるように区切る
        must(r.host.endFrame(), "end"): Unit
        must(r.host.beginFrame(0L), "begin")
      must(r.host.event(e), "event"): Unit
      i += 1
    val per = (Clock.nowNs() - t0).toDouble / n
    must(r.host.endFrame(), "end"): Unit
    println(f"  solfege_event の往復: $per%.0f ns/回 ($n 回の平均、符号化と計時を含む)")
    Check.perf(per <= 2000.0, "スカラー往復 ≤2µs/回")
    must(r.host.shutdown(), "shutdown")

  private def faults(wasm: Array[Byte], module: UiModule): Unit =
    section("故障の分類と復旧")
    def expect(what: String, kind: Long, arg: Long, cfg: HostConfig = HostConfig(), m: UiModule = module)(ok: FaultKind => Boolean): Unit =
      val r = Rig(m, cfg)
      val hud = HudData()
      hud.fill(3, true)
      r.scene(1)
      must(r.host.topics.put(Main.units, hud.words), "put")
      r.ok()(): Unit
      val before = r.host.tree.dump(withIds = false)
      r.put(Main.fault, kind, arg)
      val t0 = Clock.nowNs()
      val res = r.frame()()
      val hit = Clock.nowNs() - t0 - r.host.lastRecoveryNs
      // 故障の命令は topic に残っているので、直してから次のフレームを回す
      r.put(Main.fault, 0L, 0L)
      val t1 = Clock.nowNs()
      val f = r.ok()()
      val back = r.host.lastRecoveryNs + (Clock.nowNs() - t1)
      val got = res match
        case Left(SolfegeError.UiFault(k, _)) => Some(k)
        case _                                => None
      val detail = res.left.toOption.map(_.message).getOrElse("止まらなかった").linesIterator.nextOption().getOrElse("").take(110)
      println(f"  $what%-28s 検出まで ${hit / 1e6}%.2f ms、復旧 ${back / 1e6}%.2f ms: $detail")
      Check(got.exists(ok), s"$what → ${got.fold("検出なし")(_.toString)}")
      Check(f.snapshot && r.host.instanceGen == 2 && r.host.tree.dump(withIds = false) == before, s"$what: 作り直して同じ画面に戻る")
      Check.perf(back <= 50_000_000L, s"$what: 復旧 ≤50ms")
      must(r.host.shutdown(), "shutdown")

    expect("無限ループ", 2, 0)(_ == FaultKind.WasmTrap(10))
    expect("無制限の確保", 3, 0)(k => k == FaultKind.WasmTrap(10) || k == FaultKind.EngineError)
    expect("無制限の確保 (deadline 5 秒)", 3, 0, HostConfig(frameDeadlineMs = 5000))(_ == FaultKind.EngineError)
    expect("深い再帰", 4, 0)(_ == FaultKind.WasmTrap(0))
    expect("emit_event 1000 件", 5, 1000)(_ == FaultKind.HostLimit)
    expect("host 呼び出し 60,000 回", 6, 60_000)(_ == FaultKind.HostLimit)
    expect("配列の範囲外", 7, 100)(_ == FaultKind.WasmTrap(14))
    val fuelCfg = HostConfig(fuel = true, fuelPerFrame = 5_000_000L)
    val fe = must(WasmEngine.create(EngineConfig.of(fuelCfg).copy(epoch = false)), "engine")
    val fm = must(WasmModule.compile(fe, wasm), "compile")
    expect("無限ループ (fuel だけで止める)", 2, 0, fuelCfg, fm)(_ == FaultKind.WasmTrap(11))
    fm.close()
    fe.close()

    // UI の中で受け止める例外は止まらない
    val r = Rig(module, HostConfig())
    r.ok()(): Unit
    r.put(Main.fault, 1L, 0L)
    val f = r.frame()()
    val sites = r.reports.collect { case UiReport.CodeError(_, site, _, hash) => (site, hash) }
    println(s"  effect の例外: $sites")
    Check(f.isRight && r.faults.isEmpty && sites == Vector((UiErrorSite.Effect, Fnv.string("java.lang.IllegalStateException"))), "effect の例外は報告だけして動き続ける")
    // 上限ちょうどまでは通る
    r.put(Main.fault, 5L, 256L)
    r.ok()(): Unit
    Check(r.noisy == 256 && r.faults.isEmpty, "emit_event は上限の 256 件まで届く")
    must(r.host.shutdown(), "shutdown")

    // view の例外: 捕まえられずに host へ届き、再起動の回数を使い切って諦める
    var now = 0L
    val c = Rig(module, HostConfig(locale = "xx-crash"), () => now)
    while c.host.health == UiHealth.Restarting do
      now += 100_000_000L
      c.ok()(): Unit
    println(s"  view の例外: ${c.faults.map((e, n) => s"${e.message.take(60)} (残り $n)").mkString(" / ")}")
    Check(c.faults.headOption.exists { case (SolfegeError.UiFault(FaultKind.ScalaException, _), 2) => true; case _ => false }, "view の例外 → ScalaException")
    Check(c.host.health == UiHealth.Stopped && c.faults.map(_._2) == Vector(2, 1, 0, 0) && now >= 6_000_000_000L && now <= 6_200_000_000L, s"0 / 1 / 5 秒の間隔で 3 回試して諦める (${now / 1e9} 秒)")
    Check(c.ok()() == FrameInfo(false, false, 0, false, 0, false), "諦めた後もフレームは回る")
    must(c.host.shutdown(), "shutdown")

  private def recycle(module: UiModule): Unit =
    section("recycleUi (計画的な作り直し)")
    val r = Rig(module, HostConfig())
    val hud = HudData()
    hud.fill(5, true)
    r.scene(1)
    must(r.host.topics.put(Main.units, hud.words), "put")
    r.ok()(): Unit
    val before = r.host.tree.dump(withIds = false)
    val s = Samples("recycleUi + 描き直し", 500)
    var same = true
    var start = 0L
    for i <- 0 until 500 do
      if i == 200 then start = Memory.usedKiB()
      val t0 = Clock.nowNs()
      must(r.host.recycleUi(), "recycle")
      r.ok()(): Unit
      s.add(Clock.nowNs() - t0)
      same &&= r.host.tree.dump(withIds = false) == before
    println(s.line)
    val used = Memory.usedKiB()
    val grown = (used - start) * 100.0 / start
    println(f"  メモリ ${used / 1024} MiB (200 回目からの増分 $grown%+.2f%%)")
    Check(grown <= 2.0, "作り直しを繰り返してもメモリが増え続けない")
    Check(same && r.faults.isEmpty && r.host.instanceGen == 501, "500 回作り直しても同じ画面に戻り、再起動の回数には数えない")
    must(r.host.shutdown(), "shutdown")

  private def determinism(wasm: Array[Byte]): Unit =
    section("決定性 (fuel あり、仮想時計)")
    val cfg = HostConfig(fuel = true, virtualClock = true, frameDeadlineMs = 1000)
    val engine = must(WasmEngine.create(EngineConfig.of(cfg)), "engine")
    val module = must(WasmModule.compile(engine, wasm), "compile")
    def play(seed: Long): (Long, Vector[Long]) =
      val r = Rig(module, cfg.copy(seed = seed))
      val rnd = Random(11)
      var h = 0L
      val fuel = Vector.newBuilder[Long]
      for f <- 0 until 300 do
        r.scene(1 + (f / 50) % 4)
        r.put(Main.units, Vector.fill(60)(rnd.nextLong(1000L))*)
        r.ok()(): Unit
        h = h * 31 + Fnv.string(r.host.tree.dump())
        fuel += r.host.lastFuelUsed
      must(r.host.shutdown(), "shutdown")
      (h, fuel.result())
    val a = play(1L)
    val b = play(1L)
    println(f"  木のハッシュ ${a._1}%016x、命令数 最小 ${a._2.min} / 最大 ${a._2.max}")
    Check(a == b, "同じ入力なら 300 フレームの木も消費命令数も完全に一致する")
    module.close()
    engine.close()

  private def devBuild(engine: WasmEngine, dev: Array[Byte]): Unit =
    section("開発ビルド (fastLink)")
    val m = must(WasmModule.compile(engine, dev), "compile")
    val r = Rig(m, HostConfig())
    r.ok()(): Unit
    r.put(Main.fault, 1L, 0L)
    r.ok()(): Unit
    val logs = r.reports.collect { case UiReport.Log(l) => l }
    println(s"  ${logs.size} 行のログ: ${logs.headOption.getOrElse("").linesIterator.nextOption().getOrElse("")}")
    Check(logs.exists(_.contains("effect の例外")), "開発ビルドでは例外の文面が log_i64 で届く")
    must(r.host.shutdown(), "shutdown")
    m.close()

object Bench:
  import Check.{must, section}

  def run(load: WasmEngine => WasmModule, frames: Int): Unit =
    val engine = must(WasmEngine.create(EngineConfig.of(HostConfig())), "engine")
    val module = load(engine)
    val warm = math.min(2000, frames / 4)

    def measure(title: String, scene: Int, update: (Rig, Int) => Unit): (Samples, Samples, Samples, Long) =
      val r = Rig(module, HostConfig())
      r.scene(scene)
      update(r, 0)
      r.ok()(): Unit
      val total = Samples("合計 (begin〜end)", frames)
      val w = Samples("  wasm の計算", frames)
      val a = Samples("  検証と木への適用", frames)
      var patches = 0L
      var f = 1
      while f <= warm + frames do
        update(r, f)
        val t0 = Clock.nowNs()
        val info = r.ok()()
        val t = Clock.nowNs() - t0
        if f > warm then
          total.add(t)
          w.add(r.host.wasmNs)
          a.add(r.host.applyNs)
          patches += info.patches
        f += 1
      section(s"$title (${patches / frames} パッチ/フレーム、ノード ${r.host.tree.nodeCount})")
      println(total.line)
      println(w.line)
      println(a.line)
      Check(r.faults.isEmpty, s"$title: 停止なし")
      must(r.host.shutdown(), "shutdown")
      (total, w, a, patches / frames)

    val hud = HudData()
    def feed(colors: Boolean): (Rig, Int) => Unit = (r, f) =>
      hud.fill(f, colors)
      must(r.host.topics.put(Main.units, hud.words), "put")
    val _ = measure("HUD: 値だけ毎フレーム変わる", 1, feed(false))
    val (_, w, a, _) = measure("HUD: 100 ノードすべてが毎フレーム変わる", 1, feed(true))
    Check.perf(w.pct(99) <= 200_000L, f"HUD 100 ノード更新: wasm の計算 ≤0.2ms (p99 ${w.pct(99) / 1e6}%.3f ms)")
    Check.perf(a.pct(99) <= 100_000L, f"HUD 100 ノード更新: 適用 ≤0.1ms (p99 ${a.pct(99) / 1e6}%.3f ms)")
    // 転送のコスト。UI は計算せず、持っている木の全量を送り直す (ADD・プロパティ・文字列が混ざった実際の op の並び)。
    // 届いた側では木を丸ごと作り直すので、適用は差分より重い。画面全体の作り直しのときだけ払う
    val (_, sent, rebuilt, n) = measure("route (a): 全量の再送", 4, (r, _) => r.host.resync())
    def per1000(s: Samples, patches: Long): Double = s.pct(50).toDouble / patches / 1000 // ns/パッチ → ms/1000 パッチ
    val route = per1000(sent, n)
    // 1000 個の束縛がすべて違う値になる更新。wasm の時間には 900 個あまりの再計算と 100 個の書式化を含む
    val (_, _, set, m) = measure("1000 個の値の更新 (計算 + 転送 + 適用)", 4, (r, f) => r.put(Main.units, f.toLong))
    println(f"  1000 パッチ換算の内訳 (p50): 転送 $route%.3f ms、値の更新の検証と適用 ${per1000(set, m)}%.3f ms、木の作り直しの検証と適用 ${per1000(rebuilt, n)}%.3f ms")
    Check.perf(route <= 0.15, f"route (a) の転送 1000 パッチ ≤0.15ms (実際の op 表、p50 $route%.3f ms)")
    Check.perf(route + per1000(set, m) <= 0.15, f"値の更新なら検証と木への適用を足しても ≤0.15ms (p50 ${route + per1000(set, m)}%.3f ms)")
    coldScreen(module)
    module.close()
    engine.close()

  /** 画面を開くフレーム。要素の組み立てが 1 フレームに集中するので、制限時間 (`frameDeadlineMs`) の決め方に効く。 */
  private def coldScreen(module: UiModule): Unit =
    section("画面を開く (一覧の行を 1 フレームで組み立てる。1 行 3 ノード)")
    val cfg = HostConfig(frameDeadlineMs = 5000)
    for n <- List(10, 70, 140, 280) do
      val first = Samples(s"$n 行 (${n * 3} ノード) 初回", 30)
      val again = Samples(s"$n 行 (${n * 3} ノード) 2 回目", 30)
      for _ <- 0 until 30 do
        val r = Rig(module, cfg)
        r.ok()(): Unit
        r.put(Main.rows, (n.toLong +: Vector.tabulate(n)(k => ((k + 1).toLong << 32) | k))*)
        def open(into: Samples): Unit =
          r.scene(2)
          val t0 = Clock.nowNs()
          r.ok()(): Unit
          into.add(Clock.nowNs() - t0)
        open(first)
        r.scene(0)
        r.ok()(): Unit
        open(again)
        must(r.host.shutdown(), "shutdown")
      println(first.line)
      println(again.line)

object Soak:
  import Check.{must, section}

  def run(load: WasmEngine => WasmModule, frames: Int, cfg: HostConfig): Unit =
    val engine = must(WasmEngine.create(EngineConfig.of(cfg)), "engine")
    val module = load(engine)
    section(s"循環 soak: 画面の入れ替え・購読の付け外し・イベント往復 $frames フレーム (GC ヒープ上限 ${cfg.memoryLimitMiB} MiB)")
    val r = Rig(module, cfg)
    r.scene(3)
    r.put(Main.units, 0L)
    r.ok()(): Unit
    val s = Samples("1 フレーム", frames)
    var settled = 0L
    var patches = 0L
    var clicked = 0L
    val t0 = Clock.nowNs()
    var f = 1
    while f <= frames && r.faults.isEmpty do
      r.put(Main.units, f.toLong)
      val t = Clock.nowNs()
      r.frame() {
        val root = r.host.tree.root(Layer.Base).child(0).child(0)
        // 毎フレーム、いま出ている行のどれかと列そのものを押す
        val rows = root.child(root.childCount - 1)
        val target = if (f & 1) == 0 || rows.childCount == 0 then root.id else rows.child(f % rows.childCount).id
        if r.host.event(Event.Action(target, ActionKind.Activate, InputSource.Pointer, Vec2.zero)).contains(true) then clicked += 1
      } match
        case Right(i) => patches += i.patches
        case Left(e)  => println(s"  $f フレーム目で停止: ${e.message}")
      s.add(Clock.nowNs() - t)
      if f == frames / 10 then settled = Memory.usedKiB()
      if f % math.max(1, frames / 5) == 0 then println(s"  $f フレーム: メモリ ${Memory.usedKiB()} KiB")
      f += 1
    val growth = (Memory.usedKiB() - settled) * 100.0 / math.max(1L, settled)
    println(s.line)
    println(f"  ${(Clock.nowNs() - t0) / 1e9}%.1f 秒、${patches / frames} パッチ/フレーム、消費された入力 $clicked、メモリの増分 (10%% 時点→終了) $growth%+.2f%%")
    println(s"  最後の表示: ${r.texts.head}")
    Check(r.faults.isEmpty, s"$frames フレームを StoreLimiter ${cfg.memoryLimitMiB} MiB の下で停止なしに回せる (循環のごみが溜まらない)")
    Check(r.reports.isEmpty, s"UI の例外報告なし ${r.reports.headOption.getOrElse("")}")
    Check(math.abs(growth) <= 5.0, f"メモリの増分 ±5%% 以内 ($growth%+.2f%%)")
    Check(clicked == frames, "すべてのクリックが届く")
    Check(r.host.tree.checkInvariants().isEmpty && r.sameAsSnapshot(), "最後の木 = 全量の取り直し")
    must(r.host.shutdown(), "shutdown")
    module.close()
    engine.close()

/** でたらめな入力と状態を送り続け、UI も host も壊れないことを確かめる。 */
object FuzzRun:
  import Check.{must, section}

  def run(load: WasmEngine => WasmModule, frames: Int, seed: Int, cfg: HostConfig): Unit =
    section(s"入力 fuzz: $frames フレーム (seed $seed)")
    val engine = must(WasmEngine.create(EngineConfig.of(cfg)), "engine")
    val module = load(engine)
    val r = Rig(module, cfg)
    val rnd = Random(seed)
    var sent = 0L
    var decoded = 0L
    var bad = Vector.empty[String]
    def bits(): Long = rnd.nextInt(5) match
      case 0 => rnd.nextLong()
      case 1 => rnd.nextInt(64).toLong
      case 2 => java.lang.Float.floatToRawIntBits(rnd.nextFloat() * 2000f - 500f).toLong << 32 | (java.lang.Float.floatToRawIntBits(rnd.nextFloat() * 900f).toLong & 0xffffffffL)
      case 3 => 0L
      case _ => -1L
    var f = 0
    while f < frames && r.faults.isEmpty && bad.isEmpty do
      if rnd.nextInt(30) == 0 then r.scene(rnd.nextInt(6) - 1)
      if rnd.nextInt(3) == 0 then
        r.put(Main.units, Vector.fill(60)(if rnd.nextInt(4) == 0 then rnd.nextLong() else rnd.nextInt(2000).toLong)*)
      if rnd.nextInt(5) == 0 then
        // キーの重複も、範囲を外れた件数も送る
        val n = rnd.nextInt(40)
        r.put(Main.rows, ((if rnd.nextInt(8) == 0 then rnd.nextInt(400) - 50 else n).toLong +: Vector.fill(n)((rnd.nextInt(30).toLong << 32) | rnd.nextInt(100)))*)
      must(r.host.beginFrame(rnd.nextInt(50_000).toLong), "begin")
      for _ <- 0 until rnd.nextInt(8) do
        sent += 1
        val target =
          if rnd.nextInt(4) == 0 then bits()
          else
            // いま木にあるノードを根から適当に降りて選ぶ
            var n = r.host.tree.root(Layer.Base)
            while n.childCount > 0 && rnd.nextInt(6) != 0 do n = n.child(rnd.nextInt(n.childCount))
            n.id.raw
        EventCodec.decode(rnd.nextInt(20) - (if rnd.nextInt(10) == 0 then 50 else 0), target, bits(), bits()).foreach { e =>
          decoded += 1
          r.host.event(e): Unit
        }
      r.host.endFrame() match
        case Left(e) => bad = bad :+ s"$f フレーム目: ${e.message}"
        case _       => ()
      if f % 50 == 0 then
        val errs = r.host.tree.checkInvariants()
        if errs.nonEmpty then bad = bad :+ s"$f フレーム目: ${errs.head}"
        else if !r.sameAsSnapshot() then bad = bad :+ s"$f フレーム目: 差分適用と全置換が違う"
      f += 1
    println(s"  送った入力 $sent、形式の正しかったもの $decoded、UI の報告 ${r.reports.size} 件以上")
    bad.foreach(b => println(s"  $b"))
    Check(bad.isEmpty && r.faults.isEmpty, "停止・不正パッチ・不変条件違反なし")
    must(r.host.shutdown(), "shutdown")
    module.close()
    engine.close()
