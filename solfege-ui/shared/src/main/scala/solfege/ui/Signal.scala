package solfege.ui

import scala.compiletime.summonFrom

import solfege.ir.Bits

/** 数値で表せない値の入れ物。Step と Signal の両方から参照されるが、入れ物からはどこも指さない。 */
final class Cell[A](var value: A)

/** 値の届け先。ラムダをそのまま渡せる。 */
trait Observer[-A]:
  def onNext(a: A): Unit

/** Signal と EventStream の共通部分: グラフのノード番号と値の置き場所。
  *
  * 数値で表せる型 (`Bits` のある型) の値は `Rx.num` に、それ以外は `Cell` に置く。
  */
sealed abstract class Source[+A](val id: Int, val gen: Int, val isNum: Boolean):
  /** 表現を問わない読み出し (数値は boxing される)。hot path は `Source.read` を使う。 */
  def generic: A

object Source:
  /** 型が確定していれば boxing も仮想呼び出しもなしで読む。 */
  inline def read[A](s: Source[A]): A = summonFrom {
    case b: Bits[A] => if s.isNum then b.from(Rx.num(s.id)) else s.generic
    case _          => s.generic
  }

/** 時間とともに変わる値 (常に現在値を持つ)。
  *
  * `map` / `combineWith` などは、呼んだ時点の所有スコープ (view、split の行、when の枝) に属し、
  * スコープの破棄で止まる。依存は作った時点で固定される。
  */
sealed abstract class Signal[+A](id: Int, gen: Int, isNum: Boolean) extends Source[A](id, gen, isNum)

object Signal:
  final class Num[A](id: Int, gen: Int, val bits: Bits[A]) extends Signal[A](id, gen, true):
    def generic: A = bits.from(Rx.num(id))
  final class Ref[A](id: Int, gen: Int, val cell: Cell[A]) extends Signal[A](id, gen, false):
    def generic: A = cell.value

  /** 変わらない値。グラフのノードを 1 つ使う。 */
  inline def const[A](v: A): Signal[A] = summonFrom {
    case b: Bits[A] => constNum(b.to(v), b)
    case _          => constRef(v)
  }
  def constNum[A](v: Long, b: Bits[A]): Signal[A] =
    val i = Rx.alloc(Rx.PhaseSignal, Step.Nothing)
    Rx.num(i) = v
    Num(i, Rx.genOf(i), b)
  def constRef[A](v: A): Signal[A] =
    val i = Rx.alloc(Rx.PhaseSignal, Step.Nothing)
    Ref(i, Rx.genOf(i), Cell(v))

  // ---- 生成 (inline 展開から呼ばれる)。step は self の値を更新し、変わったら true を返す ----
  def derivedNum[A](b: Bits[A], step: Step, up: Source[?]): Signal[A] =
    val i = Rx.alloc(Rx.PhaseSignal, step)
    Rx.link(up.id, up.gen, i)
    step(i): Unit
    Num(i, Rx.genOf(i), b)
  def derivedNum[A](b: Bits[A], step: Step, u1: Source[?], u2: Source[?]): Signal[A] =
    val i = Rx.alloc(Rx.PhaseSignal, step)
    Rx.link(u1.id, u1.gen, i)
    Rx.link(u2.id, u2.gen, i)
    step(i): Unit
    Num(i, Rx.genOf(i), b)
  def derivedNum[A](b: Bits[A], step: Step, u1: Source[?], u2: Source[?], u3: Source[?]): Signal[A] =
    val i = Rx.alloc(Rx.PhaseSignal, step)
    Rx.link(u1.id, u1.gen, i)
    Rx.link(u2.id, u2.gen, i)
    Rx.link(u3.id, u3.gen, i)
    step(i): Unit
    Num(i, Rx.genOf(i), b)

  /** 値を Cell に持つ派生シグナル。`make` は現在の上流から値を計算する。 */
  final class RefStep[A](make: () => A, cell: Cell[A]) extends Step:
    def apply(self: Int): Boolean =
      val v = make()
      if v == cell.value then false
      else
        cell.value = v
        true
  def derivedRef[A](make: () => A, up: Source[?]*): Signal[A] =
    val cell = Cell(make())
    val i = Rx.alloc(Rx.PhaseSignal, RefStep(make, cell))
    up.foreach(u => Rx.link(u.id, u.gen, i))
    Ref(i, Rx.genOf(i), cell)

  /** 3 つを合成する。 */
  inline def combine[A, B, C, D](a: Signal[A], b: Signal[B], c: Signal[C])(inline f: (A, B, C) => D): Signal[D] = summonFrom {
    case bits: Bits[D] =>
      derivedNum[D](bits, self => Rx.store(self, bits.to(f(Source.read(a), Source.read(b), Source.read(c)))), a, b, c)
    case _ => derivedRef[D](() => f(Source.read(a), Source.read(b), Source.read(c)), a, b, c)
  }

  extension [A](s: Signal[A])
    /** 現在値。ハンドラやエフェクトの中で使う (依存は張られない)。 */
    inline def now(): A =
      Rx.checkRead(s)
      Source.read(s)

    inline def map[B](inline f: A => B): Signal[B] = summonFrom {
      case b: Bits[B] => derivedNum[B](b, self => Rx.store(self, b.to(f(Source.read(s)))), s)
      case _          => derivedRef[B](() => f(Source.read(s)), s)
    }

    inline def combineWith[B, C](o: Signal[B])(inline f: (A, B) => C): Signal[C] = summonFrom {
      case c: Bits[C] => derivedNum[C](c, self => Rx.store(self, c.to(f(Source.read(s), Source.read(o)))), s, o)
      case _          => derivedRef[C](() => f(Source.read(s), Source.read(o)), s, o)
    }

    /** 今すぐ 1 回と、変わるたびに呼ぶ。現在のスコープの破棄で止まる。 */
    inline def foreach(inline f: A => Unit): Unit =
      Rx.effect(s, _ => { f(Source.read(s)); false }, runNow = true)

    /** 変わるたびに発火するストリーム (現在値では発火しない)。 */
    def changes: EventStream[A] = EventStream.ofChanges(s)

  extension (s: Signal[Boolean])
    inline def unary_! : Signal[Boolean] = s.map(v => !v)
    inline def &&(o: Signal[Boolean]): Signal[Boolean] = s.combineWith(o)((a, b) => a && b)
    inline def ||(o: Signal[Boolean]): Signal[Boolean] = s.combineWith(o)((a, b) => a || b)

/** 書き込める Signal。 */
sealed abstract class Var[A](id: Int, gen: Int, isNum: Boolean) extends Signal[A](id, gen, isNum):
  def setGeneric(v: A): Unit
  /** 読み取り専用として渡すとき。 */
  def signal: Signal[A] = this
  /** `onClick --> v.writer` のように届け先として使うとき。 */
  def writer: Observer[A] = a => setGeneric(a)

object Var:
  final class Num[A](id: Int, gen: Int, val bits: Bits[A]) extends Var[A](id, gen, true):
    def generic: A = bits.from(Rx.num(id))
    def setGeneric(v: A): Unit =
      Rx.checkAlive(this)
      Rx.setNum(id, bits.to(v))
  final class Ref[A](id: Int, gen: Int, val cell: Cell[A]) extends Var[A](id, gen, false):
    def generic: A = cell.value
    def setGeneric(v: A): Unit =
      Rx.checkAlive(this)
      if v != cell.value then
        cell.value = v
        Rx.propagate(id)

  inline def apply[A](initial: A): Var[A] = summonFrom {
    case b: Bits[A] => num(b.to(initial), b)
    case _          => ref(initial)
  }
  def num[A](v: Long, b: Bits[A]): Var[A] =
    val i = Rx.alloc(Rx.PhaseSignal, Step.Nothing)
    Rx.num(i) = v
    Num(i, Rx.genOf(i), b)
  def ref[A](v: A): Var[A] =
    val i = Rx.alloc(Rx.PhaseSignal, Step.Nothing)
    Ref(i, Rx.genOf(i), Cell(v))

  extension [A](v: Var[A])
    /** 値を入れる。同じ値なら何も起きない。画面への反映はこのフレームの終わり。 */
    inline def set(a: A): Unit = summonFrom {
      case b: Bits[A] =>
        if v.isNum then
          Rx.checkAlive(v)
          Rx.setNum(v.id, b.to(a))
        else v.setGeneric(a)
      case _ => v.setGeneric(a)
    }
    inline def update(inline f: A => A): Unit = v.set(f(Source.read(v)))

/** 出来事の流れ (現在値を持たない)。発火はその場で購読した順に届く。 */
sealed abstract class EventStream[+A](id: Int, gen: Int, isNum: Boolean) extends Source[A](id, gen, isNum)

/** 自分で発火できる EventStream。 */
sealed abstract class EventBus[A](id: Int, gen: Int, isNum: Boolean) extends EventStream[A](id, gen, isNum):
  def emit(a: A): Unit
  def events: EventStream[A] = this
  def writer: Observer[A] = a => emit(a)

object EventBus:
  inline def apply[A](): EventBus[A] = summonFrom {
    case b: Bits[A] => num(b)
    case _          => ref[A]
  }
  final class Num[A](id: Int, gen: Int, val bits: Bits[A]) extends EventBus[A](id, gen, true):
    def generic: A = bits.from(Rx.num(id))
    def emit(a: A): Unit =
      if Rx.alive(id, gen) then
        Rx.num(id) = bits.to(a)
        Rx.fire(id)
  final class Ref[A](id: Int, gen: Int, val cell: Slot[A]) extends EventBus[A](id, gen, false):
    def generic: A = cell.get
    def emit(a: A): Unit =
      if Rx.alive(id, gen) then
        cell.put(a)
        Rx.fire(id)
  def num[A](b: Bits[A]): EventBus[A] =
    val i = Rx.alloc(Rx.PhaseStream, Step.Nothing)
    Num(i, Rx.genOf(i), b)
  def ref[A]: EventBus[A] =
    val i = Rx.alloc(Rx.PhaseStream, Step.Nothing)
    Ref(i, Rx.genOf(i), Slot[A]())

/** 発火中の値の置き場所 (初期値がない)。 */
final class Slot[A]:
  private var v: List[A] = Nil
  def put(a: A): Unit = v = a :: Nil
  def get: A = v.head

object EventStream:
  final class Num[A](id: Int, gen: Int, val bits: Bits[A]) extends EventStream[A](id, gen, true):
    def generic: A = bits.from(Rx.num(id))
  final class Ref[A](id: Int, gen: Int, val slot: Slot[A]) extends EventStream[A](id, gen, false):
    def generic: A = slot.get

  def derivedNum[A](b: Bits[A], step: Step, up: Source[?]): EventStream[A] =
    val i = Rx.alloc(Rx.PhaseStream, step)
    Rx.link(up.id, up.gen, i)
    Num(i, Rx.genOf(i), b)
  def derivedRef[A](slot: Slot[A], step: Step, up: Source[?]): EventStream[A] =
    val i = Rx.alloc(Rx.PhaseStream, step)
    Rx.link(up.id, up.gen, i)
    Ref(i, Rx.genOf(i), slot)

  private[ui] def ofChanges[A](s: Signal[A]): EventStream[A] =
    val bus = EventBus.ref[A]
    Rx.effect(s, _ => { bus.emit(s.generic); false }, runNow = false)
    bus

  extension [A](s: EventStream[A])
    inline def map[B](inline f: A => B): EventStream[B] = summonFrom {
      case b: Bits[B] => derivedNum[B](b, self => { Rx.num(self) = b.to(f(Source.read(s))); true }, s)
      case _ =>
        val slot = Slot[B]()
        derivedRef[B](slot, _ => { slot.put(f(Source.read(s))); true }, s)
    }

    inline def filter(inline p: A => Boolean): EventStream[A] = summonFrom {
      case b: Bits[A] =>
        derivedNum[A](b, self => { val v = Source.read(s); if p(v) then { Rx.num(self) = b.to(v); true } else false }, s)
      case _ =>
        val slot = Slot[A]()
        derivedRef[A](slot, _ => { val v = Source.read(s); if p(v) then { slot.put(v); true } else false }, s)
    }

    /** どちらかが発火したら発火する。 */
    def merge(o: EventStream[A]): EventStream[A] =
      val bus = EventBus.ref[A]
      s.foreach(a => bus.emit(a))
      o.foreach(a => bus.emit(a))
      bus

    /** 発火のたびに畳み込む。 */
    inline def foldLeft[B](init: B)(inline f: (B, A) => B): Signal[B] = summonFrom {
      case b: Bits[B] =>
        Signal.Num[B](Rx.fold(s, self => Rx.store(self, b.to(f(b.from(Rx.num(self)), Source.read(s)))), b.to(init)), Rx.lastGen, b)
      case _ =>
        val cell = Cell[B](init)
        Signal.Ref[B](
          Rx.fold(s, _ => { val v = f(cell.value, Source.read(s)); if v == cell.value then false else { cell.value = v; true } }, 0L),
          Rx.lastGen,
          cell
        )
    }

    /** 最後に発火した値を持つ Signal。 */
    inline def startWith(init: A): Signal[A] = s.foldLeft[A](init)((_, a) => a)

    inline def foreach(inline f: A => Unit): Unit =
      Rx.subscribe(s, _ => { f(Source.read(s)); false })

    def addObserver(o: Observer[A]): Unit = s.foreach(a => o.onNext(a))
