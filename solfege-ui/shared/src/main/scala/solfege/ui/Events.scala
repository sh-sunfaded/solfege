package solfege.ui

import solfege.ir.{Abi, ActionKind, Event, EventCodec, Id, NodeKind, UiErrorSite}

/** ノードに付いた入力ハンドラ。戻り値は `Handler.Consumed` と `Handler.Stop` のビット。 */
trait Handler:
  def apply(e: Event): Int

object Handler:
  inline val PhaseBubble  = 0
  inline val PhaseCapture = 1
  inline val Consumed = 1
  inline val Stop     = 2
  object Nothing extends Handler:
    def apply(e: Event): Int = 0

/** capture → target → bubble の配送 (SPEC §8)。 */
object Dispatch:
  private var path = new Array[Int](64)

  /** 戻り値は EventResultBit。 */
  def run(kind: Int, target: Int, e: Event): Int =
    var n = 0
    var p = target
    while p >= 0 do
      if n == path.length then path = java.util.Arrays.copyOf(path, n * 2)
      path(n) = p
      n += 1
      p = Tree.parentOf(p)
    var bits = 0
    if bubbles(kind) then
      var i = n - 1
      while i >= 0 && (bits & Handler.Stop) == 0 do
        bits |= at(path(i), kind | (Handler.PhaseCapture << 8), e)
        i -= 1
      i = 0
      while i < n && (bits & Handler.Stop) == 0 do
        bits |= at(path(i), kind, e)
        i += 1
    else bits = at(target, kind | (Handler.PhaseCapture << 8), e) | at(target, kind, e)
    if (bits & Handler.Consumed) != 0 then Abi.EventResultBit.Consumed else 0

  /** そのノードだけに届く種類かどうか。 */
  private def bubbles(kind: Int): Boolean = kind match
    case Abi.EventKind.PointerEnter | Abi.EventKind.PointerLeave | Abi.EventKind.Focus | Abi.EventKind.Blur |
        Abi.EventKind.Scroll | Abi.EventKind.Layout | Abi.EventKind.LayoutContent => false
    case _ => true

  private def at(node: Int, key: Int, e: Event): Int =
    var h = Tree.handlersOf(node)
    var bits = 0
    while h >= 0 do
      val nx = Tree.handlerNext(h)
      if Tree.handlerKind(h) == key then
        bits |= (
          try Tree.handlerFn(h)(e)
          catch
            case ex: Throwable =>
              UiErrors.report(UiErrorSite.Handler, node, ex)
              Handler.Consumed
        )
      h = nx
    bits

/** `onClick --> observer` の左辺。`E` は届く値の型。 */
final class EventProp[E] private[ui] (kind: Int, phase: Int, result: Int, pick: Event => Option[E]):
  /** 親から子へ下る段階で受ける。 */
  def capture: EventProp[E] = EventProp(kind, Handler.PhaseCapture, result, pick)
  /** これより先のノードへ伝えない。 */
  def stopPropagation: EventProp[E] = EventProp(kind, phase, result | Handler.Stop, pick)
  /** 受けても「消費した」ことにしない (ゲーム側にも届く)。 */
  def passive: EventProp[E] = EventProp(kind, phase, result & ~Handler.Consumed, pick)
  /** 当てはまるものだけを受ける。それ以外は、付いていないのと同じ (host の決まった働きも残る)。 */
  def filter(p: E => Boolean): EventProp[E] = EventProp(kind, phase, result, e => pick(e).filter(p))

  def -->(o: Observer[E]): Mod[NodeKind] = node =>
    if kind == Abi.EventKind.Layout || kind == Abi.EventKind.LayoutContent then Tree.subscribeLayout(node)
    Tree.addHandler(node, kind, phase, e =>
      pick(e) match
        case Some(v) =>
          o.onNext(v)
          result
        case None => 0)

object EventProp:
  import Abi.EventKind as K
  private[ui] def consuming[E](kind: Int)(pick: PartialFunction[Event, E]): EventProp[E] =
    EventProp(kind, Handler.PhaseBubble, Handler.Consumed, pick.lift)
  private[ui] def watching[E](kind: Int)(pick: PartialFunction[Event, E]): EventProp[E] =
    EventProp(kind, Handler.PhaseBubble, 0, pick.lift)

  /** クリック、または フォーカス中の Enter / Space。 */
  val onClick: EventProp[Event.Action]  = consuming(K.Action) { case e @ Event.Action(_, ActionKind.Activate, _, _) => e }
  /** Esc。いちばん内側で受けたものだけに届くので、窓の中で開いたものは内側から 1 つずつ閉じる。 */
  val onCancel: EventProp[Event.Action] =
    consuming(K.Action) { case e @ Event.Action(_, ActionKind.Cancel, _, _) => e }.stopPropagation
  val onPointerDown: EventProp[Event.PointerDown]     = consuming(K.PointerDown) { case e: Event.PointerDown => e }
  val onPointerUp: EventProp[Event.PointerUp]         = consuming(K.PointerUp) { case e: Event.PointerUp => e }
  val onPointerMove: EventProp[Event.PointerMove]     = consuming(K.PointerMove) { case e: Event.PointerMove => e }
  val onPointerCancel: EventProp[Event.PointerCancel] = watching(K.PointerCancel) { case e: Event.PointerCancel => e }
  val onPointerEnter: EventProp[Event.PointerEnter]   = watching(K.PointerEnter) { case e: Event.PointerEnter => e }
  val onPointerLeave: EventProp[Event.PointerLeave]   = watching(K.PointerLeave) { case e: Event.PointerLeave => e }
  val onWheel: EventProp[Event.Wheel]     = consuming(K.Wheel) { case e: Event.Wheel => e }
  val onKeyDown: EventProp[Event.KeyDown] = consuming(K.KeyDown) { case e: Event.KeyDown => e }
  val onKeyUp: EventProp[Event.KeyUp]     = consuming(K.KeyUp) { case e: Event.KeyUp => e }
  val onFocus: EventProp[Event.Focus]     = watching(K.Focus) { case e: Event.Focus => e }
  val onBlur: EventProp[Event.Blur]       = watching(K.Blur) { case e: Event.Blur => e }
  /** host が確定したスクロール位置 (絶対値)。 */
  val onScroll: EventProp[Event.Scroll]   = watching(K.Scroll) { case e: Event.Scroll => e }
  /** レイアウト後の矩形。変わったときだけ届く。 */
  val onLayout: EventProp[Event.Layout]   = watching(K.Layout) { case e: Event.Layout => e }
  val onLayoutContent: EventProp[Event.LayoutContent] = watching(K.LayoutContent) { case e: Event.LayoutContent => e }

/** 要素への参照。フォーカスやスクロールを要求するのに使う。要素が消えた後の要求は無視される。 */
final class NodeRef:
  private var node = -1
  private var gen = 0
  private[ui] def bind(n: Int): Unit =
    node = n
    gen = Tree.genOf(n)
  private def ask(op: Int, a: Long, b: Long): Unit = if node >= 0 then Tree.request(op, node, gen, a, b)
  def focus(): Unit = ask(Abi.Op.SetFocus, 0L, 0L)
  /** 論理ピクセルの絶対位置。端を超えた分は host が丸める。 */
  def scrollTo(x: Float, y: Float, animated: Boolean = false): Unit =
    ask(Abi.Op.SetScroll, solfege.ir.F32.pack2(x, y), if animated then 1L else 0L)
  /** 以後のポインタ入力をこの要素に固定する。ボタンを離すと自動で解ける。 */
  def capturePointer(on: Boolean = true): Unit = ask(Abi.Op.Capture, if on then 1L else 0L, 0L)
