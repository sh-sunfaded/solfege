package solfege.ir

import scala.compiletime.summonInline
import scala.deriving.Mirror

/** topic の payload の書き込み (リトルエンディアンのバイト列を i64 の並びに詰める)。使い回す。 */
final class StateWriter(maxBytes: Int = 4096):
  private val words = new Array[Long]((maxBytes + 7) / 8 + 4) // 末尾の 32B 単位の読み出し用に余白を取る
  private var n = 0
  private var over = false

  def reset(): Unit =
    java.util.Arrays.fill(words, 0L)
    n = 0
    over = false
  def byteLength: Int = n
  /** 上限を超えたか。超えた内容は送らない (`LimitExceeded`)。 */
  def overflowed: Boolean = over
  def word(i: Int): Long = if i < words.length then words(i) else 0L

  def u8(v: Int): Unit =
    if n >= maxBytes then over = true
    else
      words(n >> 3) |= (v & 0xffL) << ((n & 7) * 8)
      n += 1
  def i32(v: Int): Unit =
    u8(v)
    u8(v >>> 8)
    u8(v >>> 16)
    u8(v >>> 24)
  def i64(v: Long): Unit =
    i32(v.toInt)
    i32((v >>> 32).toInt)
  def str(s: String): Unit =
    i32(Utf8.length(s))
    Utf8.foreachByte(s)(b => u8(b))
  def utf8(t: Utf8Text): Unit =
    i32(t.length)
    var i = 0
    while i < t.length do
      u8(t.byteAt(i))
      i += 1

/** topic の payload の読み取り。範囲外を読むと 0 を返して `failed` を立てる (例外を投げない)。 */
final class StateReader:
  private var words = new Array[Long](0)
  private var len = 0
  private var pos = 0
  private var bad = false

  def reset(src: Array[Long], byteLen: Int): Unit =
    words = src
    len = math.min(byteLen, src.length * 8)
    pos = 0
    bad = byteLen < 0 || byteLen > src.length * 8
  def failed: Boolean = bad
  def fail(): Unit = bad = true
  def remaining: Int = len - pos

  def u8(): Int =
    if bad || pos >= len then
      bad = true
      0
    else
      val v = (words(pos >> 3) >>> ((pos & 7) * 8)).toInt & 0xff
      pos += 1
      v
  def i32(): Int =
    val a = u8()
    val b = u8()
    val c = u8()
    val d = u8()
    a | (b << 8) | (c << 16) | (d << 24)
  def i64(): Long =
    val lo = i32()
    val hi = i32()
    (lo.toLong & 0xffffffffL) | (hi.toLong << 32)
  def str(): String =
    val n = take()
    Utf8.decode(taken, n)
  def utf8(): Utf8Text =
    val n = take()
    Utf8Text.fromValid(taken, n)

  private var taken = new Array[Byte](256)

  /** 文字列の中身を `taken` に取り出して (足りなければ広げて) 長さを返す。壊れていれば 0。 */
  private def take(): Int =
    val n = i32()
    if bad || n < 0 || n > remaining then
      bad = true
      0
    else
      if taken.length < n then taken = new Array[Byte](math.max(n, taken.length * 2))
      var i = 0
      while i < n do
        taken(i) = u8().toByte
        i += 1
      if Utf8.isValid(taken, n) then n
      else
        bad = true
        0

/** host→wasm の状態 (topic) の型付き表現。ゲームと UI が同じ case class を共有し、
  * `derives StateCodec` で両側の並びを一致させる (食い違いはコンパイル時に起きない)。
  */
trait StateCodec[A]:
  def write(w: StateWriter, a: A): Unit
  def read(r: StateReader): A

object StateCodec:
  given StateCodec[Int] with
    def write(w: StateWriter, a: Int): Unit = w.i32(a)
    def read(r: StateReader): Int = r.i32()
  given StateCodec[Long] with
    def write(w: StateWriter, a: Long): Unit = w.i64(a)
    def read(r: StateReader): Long = r.i64()
  given StateCodec[Float] with
    def write(w: StateWriter, a: Float): Unit = w.i32(java.lang.Float.floatToRawIntBits(a))
    def read(r: StateReader): Float = java.lang.Float.intBitsToFloat(r.i32())
  given StateCodec[Double] with
    def write(w: StateWriter, a: Double): Unit = w.i64(java.lang.Double.doubleToRawLongBits(a))
    def read(r: StateReader): Double = java.lang.Double.longBitsToDouble(r.i64())
  given StateCodec[Boolean] with
    def write(w: StateWriter, a: Boolean): Unit = w.u8(if a then 1 else 0)
    def read(r: StateReader): Boolean = r.u8() != 0
  given StateCodec[String] with
    def write(w: StateWriter, a: String): Unit = w.str(a)
    def read(r: StateReader): String = r.str()
  /** 画面に出すだけの長い文章はこちらを使う。wasm の String は 1 文字ごとにオブジェクトを作るので、
    * 文章が変わるたびに GC の負担になる (SPEC §16)。
    */
  given StateCodec[Utf8Text] with
    def write(w: StateWriter, a: Utf8Text): Unit = w.utf8(a)
    def read(r: StateReader): Utf8Text = r.utf8()
  given StateCodec[Color] with
    def write(w: StateWriter, a: Color): Unit = w.i32(a.value)
    def read(r: StateReader): Color = Color.rgba(r.i32())

  given option[A](using c: StateCodec[A]): StateCodec[Option[A]] with
    def write(w: StateWriter, a: Option[A]): Unit = a match
      case Some(v) =>
        w.u8(1)
        c.write(w, v)
      case None => w.u8(0)
    def read(r: StateReader): Option[A] = if r.u8() != 0 then Some(c.read(r)) else None

  given vector[A](using c: StateCodec[A]): StateCodec[Vector[A]] with
    def write(w: StateWriter, a: Vector[A]): Unit =
      w.i32(a.length)
      a.foreach(c.write(w, _))
    def read(r: StateReader): Vector[A] =
      val n = r.i32()
      // 要素は 1 バイト以上なので、残りより多い件数は壊れた payload
      if r.failed || n < 0 || n > r.remaining then
        r.fail()
        Vector.empty
      else
        val b = Vector.newBuilder[A]
        var i = 0
        while i < n && !r.failed do
          b += c.read(r)
          i += 1
        b.result()

  // 直積型はタプルに直して要素ごとに並べる
  given emptyTuple: StateCodec[EmptyTuple] with
    def write(w: StateWriter, a: EmptyTuple): Unit = ()
    def read(r: StateReader): EmptyTuple = EmptyTuple
  given cons[H, T <: Tuple](using h: StateCodec[H], t: StateCodec[T]): StateCodec[H *: T] with
    def write(w: StateWriter, a: H *: T): Unit =
      h.write(w, a.head)
      t.write(w, a.tail)
    def read(r: StateReader): H *: T =
      val x = h.read(r)
      x *: t.read(r)

  inline def derived[A <: Product](using m: Mirror.ProductOf[A]): StateCodec[A] =
    ofProduct[A, m.MirroredElemTypes](m, summonInline[StateCodec[m.MirroredElemTypes]])

  def ofProduct[A <: Product, T <: Tuple](m: Mirror.ProductOf[A] { type MirroredElemTypes = T }, t: StateCodec[T]): StateCodec[A] =
    new StateCodec[A]:
      def write(w: StateWriter, a: A): Unit = t.write(w, Tuple.fromProductTyped(a)(using m))
      def read(r: StateReader): A = m.fromTuple(t.read(r))

/** 型付きの topic (0〜31)。ゲームは `pushState(topic, 値)`、UI は `topic.signal` で読む。 */
final class Topic[A](val id: Int, val initial: A)(using val codec: StateCodec[A]):
  require(id >= 0 && id < Abi.MaxTopics, s"topic は 0〜${Abi.MaxTopics - 1} (指定: $id)")

/** 数値だけを並べた topic。毎フレーム変わる値を割り当てなしで運ぶ (HUD の数値など)。 */
final class NumTopic(val id: Int, val size: Int):
  require(id >= 0 && id < Abi.MaxTopics, s"topic は 0〜${Abi.MaxTopics - 1} (指定: $id)")
  require(size > 0 && size <= 512, s"NumTopic の要素数は 1〜512 (指定: $size)")

/** emit_event の 3 スカラーに載る値。 */
trait Payload[A]:
  def id(a: A): Long
  def a(a: A): Long
  def b(a: A): Long
  def make(id: Long, a: Long, b: Long): A

object Payload:
  given unit: Payload[Unit] with
    def id(x: Unit): Long = 0L
    def a(x: Unit): Long = 0L
    def b(x: Unit): Long = 0L
    def make(id: Long, a: Long, b: Long): Unit = ()
  given one[A](using ba: Bits[A]): Payload[A] with
    def id(x: A): Long = ba.to(x)
    def a(x: A): Long = 0L
    def b(x: A): Long = 0L
    def make(id: Long, a: Long, b: Long): A = ba.from(id)
  given two[A, B](using ba: Bits[A], bb: Bits[B]): Payload[(A, B)] with
    def id(x: (A, B)): Long = ba.to(x._1)
    def a(x: (A, B)): Long = bb.to(x._2)
    def b(x: (A, B)): Long = 0L
    def make(id: Long, a: Long, b: Long): (A, B) = (ba.from(id), bb.from(a))
  given three[A, B, C](using ba: Bits[A], bb: Bits[B], bc: Bits[C]): Payload[(A, B, C)] with
    def id(x: (A, B, C)): Long = ba.to(x._1)
    def a(x: (A, B, C)): Long = bb.to(x._2)
    def b(x: (A, B, C)): Long = bc.to(x._3)
    def make(id: Long, a: Long, b: Long): (A, B, C) = (ba.from(id), bb.from(a), bc.from(b))

/** UI→ゲームの型付き通知。kind は 0x1000 以上。host は登録した kind だけを受け付ける (§9 allowlist)。 */
final class AppEvent[A](val kind: Int)(using val payload: Payload[A]):
  require(kind >= Abi.NoticeKind.AppBase && kind <= 0xffff, s"AppEvent の kind は 0x1000〜0xffff (指定: $kind)")
