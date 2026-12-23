package solfege.ui

import scala.collection.mutable

import solfege.ir.{EventWords, PatchBuffer}

/** JVM の単体テスト用の出口。host の代わりに記録するだけ。 */
object Port:
  val patches = new PatchBuffer
  val notices = mutable.ArrayBuffer.empty[EventWords]
  var subscriptions = 0
  var clockMs = 0L
  private var rngState = 0L
  val log = mutable.ArrayBuffer.empty[Long]

  def reset(): Unit =
    patches.clear()
    notices.clear()
    subscriptions = 0
    clockMs = 0L
    rngState = 0L
    log.clear()

  def emitPatch(op: Int, id: Long, a: Long, b: Long): Unit = patches.emit(op, id, a, b)
  def emitEvent(kind: Int, id: Long, a: Long, b: Long): Unit = notices += EventWords(kind, id, a, b)
  def subscribeState(topic: Int): Int =
    subscriptions |= 1 << topic
    subscriptions
  def nowMs(): Long = clockMs
  def rng(): Long =
    rngState += 0x9e3779b97f4a7c15L
    rngState
  def debugLog(v: Long): Unit = log += v
  def isDebug: Boolean = true

object Launcher:
  def start(app: SolfegeApp): Unit = UiRuntime.install(app)
