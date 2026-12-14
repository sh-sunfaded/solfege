package solfege.ui

import solfege.ir.{Abi, I0aEvent}
import solfege.ir.Abi.{ConfigKey, EndFrameBit, EventKind, FrameFlag, Id, Op, Prop}
import solfege.uiabi.{Exports, Host, Ui}

/** I0a の数値のみ Hello UI。
  *
  * 保持型のノード表 (A6) を持ち、full snapshot 要求ではノード表を走査して ADD + SET_PROP を出す。
  * 通常フレームは値が変わったノードだけ SET_PROP を出す (細粒度束縛の代役)。
  * 時計と乱数は host の import (now_ms / rng) から取るので、host が決定的に与えれば出力も決定的になる。
  */
final class HelloUi extends Ui:
  private val NodeCount   = 1024
  private val StateMaxLongs = 512 // 4 KiB (§9 状態 payload 上限)

  private var initialized = false
  private var instanceGen = 0
  private var seed        = 0L

  private val values = new Array[Long](NodeCount) // ノード表のプロパティ値
  private var cursor = 0
  private var fullRequested = true
  private var frame = 0L
  private var accum = 0L
  private var patchesPerFrame = 8
  private var stringsPerFrame = 0
  private var cyclesPerFrame = 0
  private var cyclic = true

  private val topicValue   = new Array[Long](32)
  private val topicVersion = new Array[Int](32)
  private val stateBuf     = new Array[Long](StateMaxLongs)
  private var stateOpen    = false
  private var stateTopic   = 0
  private var stateVersion = 0
  private var stateLongs   = 0
  private var stateTotal   = 0

  // soak 用: 毎フレーム少量の短命オブジェクトを作る (上限つきで保持)
  private var garbage: List[Array[Long]] = Nil
  private var sinkLen = 0L

  private inline def nodeId(i: Int): Long = Id.make(instanceGen, 1, i)

  def abiVersion(): Int = Abi.Version

  def setConfig(key: Int, value: Long): Int =
    if initialized then 1
    else
      if key == ConfigKey.InstanceGen then instanceGen = value.toInt
      else if key == ConfigKey.Seed then seed = value
      0

  def init(): Int =
    var i = 0
    while i < NodeCount do
      values(i) = i.toLong
      i += 1
    Host.subscribeState(1)
    initialized = true
    fullRequested = true
    0

  def shutdown(): Unit =
    initialized = false
    garbage = Nil

  def beginFrame(dtUs: Long, flags: Int): Int =
    frame += 1
    accum += dtUs
    if (flags & FrameFlag.FullSnapshot) != 0 then fullRequested = true
    0

  def event(kind: Int, target: Long, a: Long, b: Long): Int =
    if kind == EventKind.PointerMove then
      accum = accum * 31 + (a ^ b)
      if (a & 1L) == 0L then 1 else 0
    else if kind == EventKind.PointerDown then
      Host.emitEvent(I0aEvent.Clicked, target, a, frame)
      1
    else if kind == I0aEvent.SetPatchesPerFrame then
      patchesPerFrame = a.toInt
      0
    else if kind == I0aEvent.SetStringsPerFrame then
      stringsPerFrame = a.toInt
      0
    else if kind == I0aEvent.SetCyclesPerFrame then
      cyclesPerFrame = a.toInt
      cyclic = b == 0L // b=1 なら片方向参照だけ (対照実験)
      0
    else if kind == I0aEvent.Throw then throw new IllegalStateException("boom")
    else if kind == I0aEvent.OutOfBounds then
      val arr = new Array[Int](1)
      arr(a.toInt + 5) = 1
      arr(0)
    else if kind == I0aEvent.NullDeref then
      val s: String = if a == 12345L then "x" else null
      s.length
    else if kind == I0aEvent.InfiniteLoop then
      var i = 0L
      while i >= 0L do i += 1 + (i & 1)
      i.toInt
    else if kind == I0aEvent.UnboundedAlloc then
      var l: List[Array[Long]] = Nil
      var n = 0
      while n >= 0 do
        l = new Array[Long](1 << 16) :: l
        n += 1
      l.length
    else if kind == I0aEvent.DeepRecursion then recurse(a)
    else if kind == I0aEvent.EventFlood then
      var i = 0
      while i < a.toInt do
        Host.emitEvent(I0aEvent.Clicked, target, i.toLong, frame)
        i += 1
      1
    else if kind == I0aEvent.PatchFlood then
      var i = 0
      while i < a.toInt do
        Host.emitPatch(Op.setProp(Prop.Value), nodeId(i % NodeCount), i.toLong, 0L)
        i += 1
      1
    else 0

  private def recurse(n: Long): Int =
    if n < 0L then 0 else 1 + recurse(n + 1)

  def stateBegin(topic: Int, version: Int, totalLen: Int): Int =
    if topic < 0 || topic >= 32 || totalLen < 0 || totalLen > StateMaxLongs * 8 then 1
    else
      stateOpen = true
      stateTopic = topic
      stateVersion = version
      stateLongs = 0
      stateTotal = totalLen
      0

  def stateChunk(a: Long, b: Long, c: Long, d: Long): Int =
    if !stateOpen || stateLongs + 4 > StateMaxLongs then 1
    else
      stateBuf(stateLongs) = a
      stateBuf(stateLongs + 1) = b
      stateBuf(stateLongs + 2) = c
      stateBuf(stateLongs + 3) = d
      stateLongs += 4
      0

  def stateCommit(): Int =
    if !stateOpen then 1
    else
      stateOpen = false
      if stateVersion < topicVersion(stateTopic) then 2 // 古い version は破棄
      else
        var h = 0L
        var i = 0
        while i < stateLongs do
          h = h * 1099511628211L ^ stateBuf(i)
          i += 1
        topicVersion(stateTopic) = stateVersion
        topicValue(stateTopic) = h ^ stateTotal.toLong
        0

  def pushState(topic: Int, version: Int, a: Long, b: Long, c: Long): Int =
    if topic < 0 || topic >= 32 then 1
    else if version < topicVersion(topic) then 2
    else
      topicVersion(topic) = version
      topicValue(topic) = a ^ (b * 31) ^ (c * 961)
      0

  def endFrame(): Int =
    var bits = EndFrameBit.WantsNextFrame
    if fullRequested then
      Host.emitPatch(Op.SnapshotBegin, 0L, frame, NodeCount.toLong)
      var i = 0
      while i < NodeCount do
        Host.emitPatch(Op.Add, nodeId(i), if i == 0 then -1L else nodeId(0), i.toLong)
        Host.emitPatch(Op.setProp(Prop.Value), nodeId(i), values(i), 0L)
        i += 1
      Host.emitPatch(Op.SnapshotEnd, 0L, frame, 0L)
      fullRequested = false
      bits |= EndFrameBit.SnapshotComplete
    else
      val r = Host.rng()
      val t = Host.nowMs()
      val n = patchesPerFrame
      var k = 0
      while k < n do
        val idx = cursor
        values(idx) = values(idx) * 6364136223846793005L + (r ^ t ^ accum ^ topicValue(1) ^ k.toLong)
        Host.emitPatch(Op.setProp(Prop.Value), nodeId(idx), values(idx), frame)
        cursor = if idx + 1 == NodeCount then 0 else idx + 1
        k += 1
    if stringsPerFrame > 0 then
      // フレーム内で文字列を作る (GC 停止が epoch deadline に入るかの校正用、SPEC §5.4)
      var s = 0
      while s < stringsPerFrame do
        val str = "node-" + s + ":" + values(s % NodeCount) + "/" + frame
        sinkLen += str.length
        s += 1
    if cyclesPerFrame > 0 then
      // 循環参照のごみ (SPEC §15.3 A16: DRC は循環を回収できない)。作ってすぐ捨てる
      var c = 0
      while c < cyclesPerFrame do
        val x = new Cell(new Array[Long](16))
        val y = new Cell(new Array[Long](16))
        x.other = y
        if cyclic then y.other = x
        sinkLen += x.payload.length + x.other.payload.length
        c += 1
    garbage = new Array[Long](16) :: (if (frame & 63L) == 0L then Nil else garbage)
    bits

final class Cell(val payload: Array[Long]):
  var other: Cell = null

object Main:
  def main(args: Array[String]): Unit =
    Exports.ui = new HelloUi
