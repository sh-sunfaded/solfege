package solfege.ui

import solfege.ir.*

/** wasm の代わりに JVM で UI を動かし、出てきたパッチを本物のデコーダと保持型ツリーに当てる。 */
final class Harness(app: SolfegeApp, val gen: Int = 1):
  val host = RetainedTree()
  private var frameNo = 0L
  var lastPatches = Vector.empty[Patch]
  var wantsNext = false

  Port.reset()
  UiRuntime.shutdown()
  UiRuntime.install(app)
  assertOk(UiRuntime.setConfig(Abi.ConfigKey.InstanceGen, gen.toLong), "INSTANCE_GEN")
  assertOk(UiRuntime.setConfig(Abi.ConfigKey.SurfaceW, 640L), "SURFACE_W")
  assertOk(UiRuntime.setConfig(Abi.ConfigKey.SurfaceH, 360L), "SURFACE_H")
  assertOk(UiRuntime.init(), "init")
  host.expectInstance(gen)

  private def assertOk(r: Int, what: String): Unit = if r != 0 then throw new AssertionError(s"$what: $r")

  /** 1 フレーム。body の中で入力や状態を送る。 */
  def frame(full: Boolean = false, dtUs: Long = 16_667L)(body: => Unit = ()): Unit =
    Port.patches.clear()
    frameNo += 1
    val snapshot = full || frameNo == 1L
    UiRuntime.beginFrame(dtUs, if snapshot then Abi.FrameFlag.FullSnapshot else 0): Unit
    body
    val bits = UiRuntime.endFrame()
    wantsNext = (bits & Abi.EndFrameBit.WantsNextFrame) != 0
    if ((bits & Abi.EndFrameBit.SnapshotComplete) != 0) != snapshot then throw new AssertionError("snapshotComplete が要求と合わない")
    lastPatches = PatchCodec.decode(Port.patches).fold(e => throw new AssertionError(e.toString), identity)
    val e = host.apply(Port.patches, frameNo)
    if e != PatchError.Ok then throw new AssertionError(s"frame $frameNo: ${PatchError.describe(e)}\n${lastPatches.mkString("\n")}")
    val bad = host.checkInvariants()
    if bad.nonEmpty then throw new AssertionError(bad.mkString("\n"))
    if host.nodeCount != Tree.nodeCount then throw new AssertionError(s"ノード数の食い違い: host ${host.nodeCount} / ui ${Tree.nodeCount}")

  /** 差分を当て続けた木と、同じ時点の full snapshot が一致すること (SPEC §11 I5 の冪等性を UI 側から見たもの)。 */
  def checkSnapshotEquals(): Unit =
    val before = host.dump()
    frame(full = true)()
    val after = host.dump()
    if before != after then throw new AssertionError(s"差分適用と全置換が違う\n--- 差分\n$before\n--- 全置換\n$after")

  def send(e: Event): Boolean =
    val w = EventCodec.encode(e)
    (UiRuntime.event(w.kind, w.target, w.a, w.b) & Abi.EventResultBit.Consumed) != 0
  def click(id: Id): Boolean = send(Event.Action(id, ActionKind.Activate, InputSource.Pointer, Vec2.zero))
  def notices: Vector[Notice] = Port.notices.toVector.map(w => NoticeCodec.decode(w.kind, w.target, w.a, w.b))

  // ---- 木を読む ----
  def base: TreeNode = host.root(Layer.Base).child(0)
  def layer(l: Layer): TreeNode = host.root(l)
  def texts(n: TreeNode = host.root(Layer.Base)): Vector[String] =
    (if n.kind == NodeKind.Text.code then Vector(n.text.toString) else Vector.empty) ++
      (0 until n.childCount).toVector.flatMap(i => texts(n.child(i)))
  def find(text: String, n: TreeNode = host.root(Layer.Base)): Option[TreeNode] =
    if n.kind == NodeKind.Text.code && n.text.toString == text then Some(n)
    else (0 until n.childCount).iterator.flatMap(i => find(text, n.child(i))).nextOption()

object Harness:
  def apply(v: => Element): Harness = new Harness(new SolfegeApp:
    def view(): Element = v)
