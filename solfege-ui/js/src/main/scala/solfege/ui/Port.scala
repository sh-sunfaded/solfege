package solfege.ui

import solfege.uiabi.{Exports, Host}
import solfege.uiabi.Ui as AbiUi

/** host への出口 (wasm の import)。静的に解決されるので呼び出しの間接はない。 */
object Port:
  inline def emitPatch(op: Int, id: Long, a: Long, b: Long): Unit = Host.emitPatch(op, id, a, b)
  inline def emitEvent(kind: Int, id: Long, a: Long, b: Long): Unit = Host.emitEvent(kind, id, a, b)
  inline def subscribeState(topic: Int): Int = Host.subscribeState(topic)
  inline def nowMs(): Long = Host.nowMs()
  inline def rng(): Long = Host.rng()
  inline def debugLog(v: Long): Unit = Host.debugLog(v)
  inline def isDebug: Boolean = Host.isDebug

/** export を実装につなぐ。 */
object Launcher:
  def start(app: SolfegeApp): Unit =
    UiRuntime.install(app)
    Exports.ui = Adapter

  private object Adapter extends AbiUi:
    def abiVersion(): Int = UiRuntime.abiVersion()
    def setConfig(key: Int, value: Long): Int = UiRuntime.setConfig(key, value)
    def init(): Int = UiRuntime.init()
    def shutdown(): Unit = UiRuntime.shutdown()
    def beginFrame(dtUs: Long, flags: Int): Int = UiRuntime.beginFrame(dtUs, flags)
    def event(kind: Int, target: Long, a: Long, b: Long): Int = UiRuntime.event(kind, target, a, b)
    def stateBegin(topic: Int, version: Int, totalLen: Int): Int = UiRuntime.stateBegin(topic, version, totalLen)
    def stateChunk(a: Long, b: Long, c: Long, d: Long): Int = UiRuntime.stateChunk(a, b, c, d)
    def stateCommit(): Int = UiRuntime.stateCommit()
    def pushState(topic: Int, version: Int, a: Long, b: Long, c: Long): Int = UiRuntime.pushState(topic, version, a, b, c)
    def endFrame(): Int = UiRuntime.endFrame()
