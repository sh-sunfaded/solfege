package solfege.spike

import scala.scalajs.wasm
import scala.scalajs.wasm.annotation.{WasmExport, WasmImport}

// Scala 2.13 / Scala 3 両対応の書式 (Scala 3 では @WasmExport が出力されないため、計測は 2.13.18 で行う)
object Host {
  @WasmImport("solfege", "emit_patch")
  def emitPatch(op: Int, id: Long, a: Long, b: Long): Unit = wasm.native
  @WasmImport("solfege", "now_ms")
  def nowMs(): Long = wasm.native
}

object Exports {
  private var counter: Long = 0L
  private var frames: Int = 0
  private var nodes: List[Array[Long]] = Nil

  @WasmExport("solfege_abi_version")
  def abiVersion(): Int = (0 << 16) | 1

  @WasmExport("solfege_init")
  def init(): Int = { counter = 0L; 0 }

  @WasmExport("echo")
  def echo(x: Long): Long = x + 1

  @WasmExport("solfege_event")
  def event(kind: Int, target: Long, a: Long, b: Long): Int = {
    counter += a ^ b
    if (kind == 99) throw new IllegalStateException("boom")
    if (kind == 98) { var i = 0L; while (true) i += 1 }
    if (kind == 97) { var l: List[Array[Long]] = Nil; while (true) l = new Array[Long](1 << 16) :: l }
    if (kind == 96) { val a = new Array[Int](1); a(5) = 1 } // ArrayIndexOutOfBounds
    if (kind == 95) { val s: String = null; s.length } // NPE
    1
  }

  @WasmExport("solfege_end_frame_n")
  def endFrameN(n: Int): Int = {
    var i = 0
    while (i < n) { Host.emitPatch(0x02000001, i.toLong, counter, i.toLong * 3); i += 1 }
    frames += 1
    0
  }

  @WasmExport("take_patches")
  def takePatches(n: Int): Array[Long] = {
    val arr = new Array[Long](n); var i = 0
    while (i < n) { arr(i) = i.toLong * 7; i += 1 }
    arr
  }

  @WasmExport("take_bytes")
  def takeBytes(n: Int): Array[Byte] = {
    val arr = new Array[Byte](n); var i = 0
    while (i < n) { arr(i) = (i - 128).toByte; i += 1 }
    arr
  }

  @WasmExport("sum_longs")
  def sumLongs(xs: Array[Long]): Long = {
    var s = 0L; var i = 0
    while (i < xs.length) { s += xs(i); i += 1 }
    s
  }

  @WasmExport("soak_frame")
  def soakFrame(): Int = {
    nodes = new Array[Long](16) :: (if (nodes.length > 64) nodes.take(32) else nodes)
    frames += 1
    nodes.length
  }

  @WasmExport("frames")
  def framesCount(): Int = frames

  @WasmExport("str_len")
  def strLen(n: Int): Int = ("x" * n + Host.nowMs().toString).length
}
