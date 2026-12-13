import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*

@extern object Yoga:
  def YGNodeNew(): Ptr[Byte] = extern
  def YGNodeFreeRecursive(n: Ptr[Byte]): Unit = extern
  def YGNodeInsertChild(p: Ptr[Byte], c: Ptr[Byte], i: CSize): Unit = extern
  def YGNodeStyleSetWidth(n: Ptr[Byte], v: CFloat): Unit = extern
  def YGNodeStyleSetHeight(n: Ptr[Byte], v: CFloat): Unit = extern
  def YGNodeStyleSetFlexDirection(n: Ptr[Byte], d: CInt): Unit = extern
  def YGNodeStyleSetPadding(n: Ptr[Byte], e: CInt, v: CFloat): Unit = extern
  def YGNodeSetContext(n: Ptr[Byte], c: Ptr[Byte]): Unit = extern
  def YGNodeMarkDirty(n: Ptr[Byte]): Unit = extern
  def YGNodeCalculateLayout(n: Ptr[Byte], w: CFloat, h: CFloat, dir: CInt): Unit = extern
  def YGNodeLayoutGetWidth(n: Ptr[Byte]): CFloat = extern
  def ys_set_cb(cb: CFuncPtr6[CLong, CFloat, CInt, CFloat, CInt, Ptr[CFloat], Unit]): Unit = extern
  def ys_use_scala(n: Ptr[Byte]): Unit = extern
  def ys_use_c(n: Ptr[Byte]): Unit = extern
  def ys_set_len(n: Ptr[Byte], len: CInt): Unit = extern

object Main:
  import Yoga.*
  var calls = 0L
  val cb = CFuncPtr6.fromScalaFunction[CLong, CFloat, CInt, CFloat, CInt, Ptr[CFloat], Unit] { (ctx, w, wm, h, hm, out) =>
    calls += 1
    val len = ctx.toInt
    val tw = len * 8.0f
    if wm != 0 && tw > w then { out(0) = w; out(1) = ((tw / w).toInt + 1) * 16.0f }
    else { out(0) = tw; out(1) = 16.0f }
  }
  def build(useScala: Boolean, leaves: Array[Ptr[Byte]]): Ptr[Byte] =
    val root = YGNodeNew(); YGNodeStyleSetWidth(root, 1280f); YGNodeStyleSetHeight(root, 720f)
    var k = 0
    for r <- 0 until 10 do
      val row = YGNodeNew(); YGNodeStyleSetFlexDirection(row, 2 /*row*/); YGNodeInsertChild(root, row, r.toCSize)
      for c <- 0 until 10 do
        val b = YGNodeNew(); YGNodeStyleSetPadding(b, 8 /*all*/, 4f)
        val t = YGNodeNew(); ys_set_len(t, 5 + (r * 7 + c) % 20)
        if useScala then ys_use_scala(t) else ys_use_c(t)
        YGNodeInsertChild(b, t, 0.toCSize); YGNodeInsertChild(row, b, c.toCSize); leaves(k) = t; k += 1
    root
  def now(): Double = System.nanoTime() / 1e6
  def main(args: Array[String]): Unit =
    ys_set_cb(cb)
    for useScala <- Seq(false, true, false, true) do
      val leaves = new Array[Ptr[Byte]](100)
      val N = 5000
      val full = new Array[Double](N); val one = new Array[Double](N)
      var i = 0
      while i < N do
        val root = build(useScala, leaves)
        val t0 = now(); YGNodeCalculateLayout(root, 1280f, 720f, 1); full(i) = now() - t0
        val t = leaves(i % 100); YGNodeMarkDirty(t)
        val t1 = now(); YGNodeCalculateLayout(root, 1280f, 720f, 1); one(i) = now() - t1
        YGNodeFreeRecursive(root); i += 1
      java.util.Arrays.sort(full); java.util.Arrays.sort(one)
      println(f"measure=${if useScala then "Scala CFuncPtr" else "C"}%-15s 211 nodes full p50 ${full(N/2)}%.4f p99 ${full(N*99/100)}%.4f ms | 1 dirty p50 ${one(N/2)}%.4f p99 ${one(N*99/100)}%.4f ms")
    println(s"scala measure calls=$calls")
