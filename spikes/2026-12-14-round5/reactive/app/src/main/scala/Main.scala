package solfege.app

import solfege.glue.{Glue, Host, Ui}
import scala.collection.mutable.ArrayBuffer

// ---- 自前最小リアクティブコア (C6 用の使い捨て試作) ----
// 押し出し + rank 順の再計算でグリッチを出さない。Var の変更はトランザクションに溜め、flush で一括伝播する。
object Rx:
  var recomputes = 0L
  private val buckets = ArrayBuffer.fill(64)(ArrayBuffer.empty[Node])
  private var pending = 0
  private val effects = ArrayBuffer.empty[Observer[?]]
  def schedule(n: Node): Unit =
    if !n.queued then { n.queued = true; buckets(n.rank) += n; pending += 1 }
  def flush(): Unit =
    var r = 0
    while pending > 0 && r < buckets.length do
      val b = buckets(r)
      var i = 0
      while i < b.length do
        val n = b(i); n.queued = false; pending -= 1
        n.recompute()
        i += 1
      b.clear(); r += 1
    var j = 0
    while j < effects.length do { effects(j).fire(); j += 1 }
    effects.clear()
  def enqueueEffect(o: Observer[?]): Unit = effects += o

final class Owner:
  private val subs = ArrayBuffer.empty[() => Unit]
  def onKill(f: () => Unit): Unit = subs += f
  def kill(): Unit = { subs.foreach(_()); subs.clear() }

abstract class Node:
  var rank = 0
  var queued = false
  val children = ArrayBuffer.empty[Node]
  def recompute(): Unit
  def notifyChildren(): Unit =
    var i = 0
    while i < children.length do { Rx.schedule(children(i)); i += 1 }

abstract class Signal[A] extends Node:
  def now: A
  def map[B](f: A => B): Signal[B] = Mapped(this, f)
  def combine[B, C](o: Signal[B])(f: (A, B) => C): Signal[C] = Combined(this, o, f)
  def foreach(f: A => Unit)(using owner: Owner): Observer[A] =
    val ob = Observer(this, f); children += ob; ob.rank = rank + 1
    owner.onKill(() => children -= ob); f(now); ob

final class Var[A](init: A) extends Signal[A]:
  private var v = init
  def now: A = v
  def set(a: A): Unit = if a != v then { v = a; notifyChildren() }
  def recompute(): Unit = ()

final class Mapped[A, B](src: Signal[A], f: A => B) extends Signal[B]:
  rank = src.rank + 1; src.children += this
  private var v = f(src.now)
  def now: B = v
  def recompute(): Unit =
    Rx.recomputes += 1
    val nv = f(src.now); if nv != v then { v = nv; notifyChildren() }

final class Combined[A, B, C](a: Signal[A], b: Signal[B], f: (A, B) => C) extends Signal[C]:
  rank = math.max(a.rank, b.rank) + 1; a.children += this; b.children += this
  private var v = f(a.now, b.now)
  def now: C = v
  def recompute(): Unit =
    Rx.recomputes += 1
    val nv = f(a.now, b.now); if nv != v then { v = nv; notifyChildren() }

final class Observer[A](src: Signal[A], f: A => Unit) extends Node:
  def recompute(): Unit = Rx.enqueueEffect(this)
  def fire(): Unit = f(src.now)

// ---- パッチ発行 (§17 の op 表に沿った形だけ) ----
object Patch:
  val SET_PROP = 0x02000001
  val STR_BEGIN = 0x03000001
  val STR_CHUNK = 0x03000002
  var count = 0L
  def setProp(id: Long, prop: Int, v: Long): Unit = { Host.emitPatch(SET_PROP, id, prop.toLong, v); count += 1 }
  def setText(id: Long, s: String): Unit =
    val bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8)
    Host.emitPatch(STR_BEGIN, id, bytes.length.toLong, 0L); count += 1
    var i = 0
    while i < bytes.length do
      var a = 0L; var b = 0L; var k = 0
      while k < 16 && i + k < bytes.length do
        val byte = (bytes(i + k) & 0xff).toLong
        if k < 8 then a |= byte << (8 * k) else b |= byte << (8 * (k - 8))
        k += 1
      Host.emitPatch(STR_CHUNK, id, a, b); count += 1
      i += 16

// UTF-8 を配列を作らずに 16B ずつ long 2 本へ詰めて送る版
object FastText:
  private var a = 0L; private var b = 0L; private var k = 0; private var id = 0L
  private inline def put(byte: Int): Unit =
    if k < 8 then a |= (byte & 0xffL) << (8 * k) else b |= (byte & 0xffL) << (8 * (k - 8))
    k += 1
    if k == 16 then { Host.emitPatch(Patch.STR_CHUNK, id, a, b); Patch.count += 1; a = 0L; b = 0L; k = 0 }
  def utf8Len(s: String): Int =
    var n = 0; var i = 0
    while i < s.length do
      val c = s.charAt(i)
      n += (if c < 0x80 then 1 else if c < 0x800 then 2 else if Character.isHighSurrogate(c) then { i += 1; 4 } else 3)
      i += 1
    n
  def setText(nid: Long, s: String): Unit =
    id = nid; a = 0L; b = 0L; k = 0
    Host.emitPatch(Patch.STR_BEGIN, id, utf8Len(s).toLong, 0L); Patch.count += 1
    var i = 0
    while i < s.length do
      val c = s.charAt(i).toInt
      if c < 0x80 then put(c)
      else if c < 0x800 then { put(0xc0 | (c >> 6)); put(0x80 | (c & 0x3f)) }
      else if c >= 0xd800 && c < 0xdc00 && i + 1 < s.length then
        val cp = 0x10000 + ((c - 0xd800) << 10) + (s.charAt(i + 1) - 0xdc00); i += 1
        put(0xf0 | (cp >> 18)); put(0x80 | ((cp >> 12) & 0x3f)); put(0x80 | ((cp >> 6) & 0x3f)); put(0x80 | (cp & 0x3f))
      else { put(0xe0 | (c >> 12)); put(0x80 | ((c >> 6) & 0x3f)); put(0x80 | (c & 0x3f)) }
      i += 1
    if k > 0 then { Host.emitPatch(Patch.STR_CHUNK, id, a, b); Patch.count += 1 }

// ---- HUD 100 ノード ----
object Hud:
  given owner: Owner = Owner()
  val hp = Var(100); val maxHp = Var(150); val score = Var(0L); val time = Var(0)
  val items = Array.tabulate(100)(i => Var(i))
  val diamondHits = Var(0)
  def setup(): Unit =
    // ヘッダ: 3 本の派生
    hp.combine(maxHp)((a, b) => s"HP $a/$b").foreach(Patch.setText(1L, _))
    hp.combine(maxHp)((a, b) => if a * 4 < b then 0xffff4040L else 0xffffffffL).foreach(Patch.setProp(1L, 7, _))
    score.map(s => f"スコア $s%,d").foreach(Patch.setText(2L, _))
    time.map(t => s"${t / 60}:${t % 60}").foreach(Patch.setText(3L, _))
    // 100 行: item 値 × hp 倍率 (ダイヤモンド: hp → ratio → 各行)
    val ratio = hp.combine(maxHp)((a, b) => a.toDouble / b)
    var i = 0
    while i < 100 do
      val id = 100L + i
      val it = items(i)
      it.combine(ratio)((v, r) => "アイテム " + v + " ×" + (v * r).toInt).foreach(t => if fast then FastText.setText(id, t) else Patch.setText(id, t))
      it.map(v => if v % 2 == 0 then 0L else 1L).foreach(Patch.setProp(id, 3, _))
      i += 1
    // グリッチ検査用ダイヤモンド: d = (x+1) と (x*2) の和。flush ごとに 1 回だけ再計算されるべき
    val l = diamondHits.map(_ + 1); val r = diamondHits.map(_ * 2)
    l.combine(r)(_ + _).foreach(v => if v != diamondHits.now * 3 + 1 then glitches += 1)
  var glitches = 0L
  var fast = false
  // 数値のみのグラフ (文字列なし) との比較用
  val nums = Array.tabulate(100)(i => Var(i))
  def setupNums(): Unit =
    var i = 0
    while i < 100 do
      val id = 1000L + i
      nums(i).combine(hp)((v, h) => v.toLong * h).foreach(Patch.setProp(id, 5, _))
      i += 1

object App extends Ui:
  def init(): Int = { Hud.setup(); Hud.setupNums(); Rx.flush(); 0 }
  var sink = 0L
  val fixed = "アイテム 12345 ×678"
  def benchFrame(scenario: Int, frame: Int): Int =
    val before = Patch.count
    scenario match
      case 0 => () // idle
      case 1 => Hud.items(frame % 100).set(frame) // hover 相当: 1 行
      case 2 => Hud.score.set(frame.toLong * 10); Hud.time.set(frame) // ヘッダ 2 本
      case 3 => Hud.hp.set(frame % 150) // 1 変更が 100 行に波及 (ダイヤモンド)
      case 4 => var i = 0; while i < 100 do { Hud.items(i).set(frame * 100 + i); i += 1 } // 全 100 行
      case 5 => Hud.diamondHits.set(frame) // グリッチ検査
      case 6 => var i = 0; while i < 100 do { val v = frame * 100 + i; sink += s"アイテム ${v} ×${(v * 0.7).toInt}".length; i += 1 } // 文字列生成のみ
      case 7 => var i = 0; while i < 100 do { val v = frame * 100 + i; sink += s"アイテム ${v} ×${(v * 0.7).toInt}".getBytes(java.nio.charset.StandardCharsets.UTF_8).length; i += 1 } // 生成+UTF-8
      case 8 => var i = 0; while i < 100 do { Patch.setText(100L + i, fixed); i += 1 } // 固定文字列の符号化+送出
      case 9 => var i = 0; while i < 100 do { Patch.setProp(100L + i, 3, frame.toLong); i += 1 } // 数値パッチ送出のみ
      case 11 => var i = 0; while i < 100 do { FastText.setText(100L + i, fixed); i += 1 } // 配列なし符号化
      case 12 => var i = 0; while i < 100 do { val v = frame * 100 + i; FastText.setText(100L + i, "アイテム " + v + " ×" + (v * 0.7).toInt); i += 1 } // 連結+配列なし符号化
      case 13 => Hud.fast = true; var i = 0; while i < 100 do { Hud.items(i).set(frame * 100 + i); i += 1 } // 全 100 行を配列なし符号化で
      case 10 => var i = 0; while i < 100 do { Hud.nums(i).set(frame * 100 + i); i += 1 } // Rx 数値のみ 100 行
      case _ => ()
    Rx.flush()
    (Patch.count - before).toInt
  def stat(k: Int): Long = k match
    case 0 => Rx.recomputes
    case 1 => Hud.glitches
    case _ => Patch.count

object Main:
  def main(args: Array[String]): Unit =
    Glue.ui = App
