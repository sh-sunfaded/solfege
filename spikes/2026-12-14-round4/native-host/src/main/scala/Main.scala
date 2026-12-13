import scala.scalanative.unsafe._

@extern object Shim {
  def sh_init(path: CString, cb: CFuncPtr4[CInt, CLongLong, CLongLong, CLongLong, Unit]): CInt = extern
  def sh_echo(v: CLongLong): CLongLong = extern
  def sh_end_frame(n: CInt): CInt = extern
  def sh_now(): CDouble = extern
  def sh_stop(): Unit = extern
  def sh_set_mode(m: CInt): Unit = extern
  def sh_buf(): Ptr[CLongLong] = extern
  def sh_take_len(): CInt = extern
}

object Main {
  var patches = 0L
  var sink: List[Array[Long]] = Nil
  val cb = CFuncPtr4.fromScalaFunction[CInt, CLongLong, CLongLong, CLongLong, Unit] { (op, id, a, b) =>
    Main.patches += 1
    if ((Main.patches & 1023) == 0) { Main.sink = new Array[Long](32) :: (if (Main.sink.size > 64) Nil else Main.sink) }
  }
  def main(args: Array[String]): Unit = Zone {
    val rc = Shim.sh_init(toCString(args(0)), cb)
    println(s"init rc=$rc")
    if (rc != 0) sys.exit(1)
    // scalar round trip
    var s = 0L; var i = 0; val N = 1000000
    for (_ <- 0 until 3) { val t0 = Shim.sh_now(); i = 0; while (i < N) { s += Shim.sh_echo(i.toLong); i += 1 }; println(f"echo x$N: ${(Shim.sh_now() - t0) / N * 1e9}%.1f ns/call (sum=$s)") }
    // route (a) with Scala callback
    for (n <- Seq(1000, 8192)) {
      val reps = 200; val t0 = Shim.sh_now(); var r = 0
      while (r < reps) { Shim.sh_end_frame(n); r += 1 }
      println(f"route(a) n=$n: ${(Shim.sh_now() - t0) / reps * 1e3}%.4f ms/frame (${(Shim.sh_now() - t0) / reps / n * 1e9}%.1f ns/patch)")
    }
    val nop = CFuncPtr4.fromScalaFunction[CInt, CLongLong, CLongLong, CLongLong, Unit] { (op, id, a, b) => () }
    // buffered: C host func appends to a C array, Scala reads after end_frame
    Shim.sh_set_mode(1)
    for (n <- Seq(1000, 8192)) {
      val reps = 200; val t0 = Shim.sh_now(); var r = 0; var acc = 0L
      while (r < reps) { Shim.sh_end_frame(n); val len = Shim.sh_take_len(); val b = Shim.sh_buf(); var k = 0; while (k < len) { acc += b(k * 4 + 1) + b(k * 4 + 3); k += 1 }; r += 1 }
      println(f"route(a)+C buffer n=$n: ${(Shim.sh_now() - t0) / reps * 1e3}%.4f ms/frame (${(Shim.sh_now() - t0) / reps / n * 1e9}%.1f ns/patch) acc=$acc")
    }
    Shim.sh_set_mode(0)
    // longer run: GC churn on Scala side while epoch thread ticks
    val t0 = Shim.sh_now(); var f = 0
    while (Shim.sh_now() - t0 < 10.0) { Shim.sh_end_frame(1000); f += 1; if (f % 1000 == 0) System.gc() }
    println(s"10s churn: frames=$f patches=$patches ok")
    Shim.sh_stop()
  }
}
