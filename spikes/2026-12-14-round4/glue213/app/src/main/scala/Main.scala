package solfege.app

import solfege.glue.{Glue, Host, Ui}

enum Op(val code: Int):
  case SetText extends Op(0x02000001)

object App extends Ui:
  private var counter = 0L
  private var frames = 0
  def init(): Int = { counter = 0L; 0 }
  def echo(x: Long): Long = x + 1
  def event(kind: Int, target: Long, a: Long, b: Long): Int =
    counter += a ^ b
    if kind == 99 then throw IllegalStateException("boom")
    1
  def endFrame(n: Int): Int =
    var i = 0
    while i < n do
      Host.emitPatch(Op.SetText.code, i.toLong, counter, i.toLong * 3)
      i += 1
    frames += 1
    frames

object Main:
  def main(args: Array[String]): Unit =
    Glue.ui = App
