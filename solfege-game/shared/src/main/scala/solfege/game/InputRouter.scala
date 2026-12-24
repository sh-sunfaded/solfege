package solfege.game

import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer

import solfege.host.{SolfegeError, SolfegeHost}
import solfege.ir.*
import solfege.ir.Abi.EventKind
import solfege.layout.Rects

/** 生の入力を要素へのイベントに変え、UI が使った入力かどうかを決める (SPEC §8)。
  *
  * ポインタの下の要素・押している要素・フォーカスはここが持つ。hover などの見た目は wasm を待たずに決まり、
  * wasm を呼ぶのは、対象か祖先に受け取るハンドラがあるときだけ。
  *
  * 木とレイアウトが変わるのは `endFrame` の中だけなので、入力は必ず「いま画面に出ているもの」に当たる。
  * 変わった後は `settle` で対象を選び直す。そこで生じた知らせは溜めておき、次のフレームの始めに送る。
  */
final class InputRouter(host: SolfegeHost, rects: Rects, scroller: Scroller):
  import InputRouter.*
  private val tree  = host.tree
  private val nil   = tree.noNode
  private val hits  = HitTest(tree, rects)
  private val spots = FocusSpots(tree, rects)
  private val place = Locator(rects)

  // ---- ポインタ ----
  private var px = 0f
  private var py = 0f
  private var mods = Mods.none
  /** ポインタがウィンドウの中にあるか。 */
  private var inside = false
  /** 押している最中のボタン。UI が受け取ったものと、ゲームが受け取ったもの。離したときも同じ側へ渡す。 */
  private var uiButtons   = 0
  private var gameButtons = 0
  /** ポインタの下の要素。 */
  private var under = nil
  /** ポインタが中にある要素。外側から順。 */
  private var entered = ArrayBuffer.empty[TreeNode]
  /** 左ボタンで押した要素。 */
  private var pressed = nil
  /** ポインタの入力をすべて受け取ると求めた要素。 */
  private var captured = nil
  // 続けて押した回数
  private var clockUs     = 0L
  private var clicks      = 0
  private var clickOn     = nil
  private var clickButton = 0
  private var clickAtUs   = 0L
  private var clickX      = 0f
  private var clickY      = 0f

  // ---- キーボード ----
  /** ウィンドウが前に出ているか。 */
  private var front = true
  private var focused = nil
  /** フォーカスの場所として UI に最後に知らせた要素。 */
  private var told = nil
  /** フォーカスを画面に示しているか。示していないフォーカスは、Enter や方向キーをゲームから奪わない。 */
  private var shown = false
  /** UI が受け取った、押している最中のキー。 */
  private val uiKeys = mutable.BitSet.empty
  /** 開いているモーダルのうち、いちばん手前のもの。 */
  private var modal = nil
  private val scopes = ArrayBuffer.empty[Scope]

  // ---- 見た目 ----
  /** 要素ごとの状態。添字は `TreeNode.index`。 */
  private var marks  = new Array[Byte](0)
  /** 0 でない所の一覧 (`index<<8 | 状態`)。 */
  private var marked  = ArrayBuffer.empty[Int]
  private var changed = false

  // ---- 知らせ ----
  /** 次のフレームの始めに送るもの。 */
  private val news    = ArrayBuffer.empty[(Id, Event)]
  private val watches = ArrayBuffer.empty[Watch]
  /** `watches` にいるか。添字は `TreeNode.index`。`watch` の間だけ使う。 */
  private var watched = new Array[Boolean](0)
  private var fault: Option[SolfegeError] = None
  private var gen = 0
  private var rebuilt = false

  tree.addListener(new TreeListener:
    override def snapshotApplied(): Unit = rebind()
  )

  // ---- 描く側が読むもの ----
  /** その要素の状態 (`StyleState` のビットの和)。focus は、フォーカスを画面に示しているときだけ。 */
  def stateOf(n: TreeNode): Int =
    val i = n.index
    (if i < marks.length then marks(i).toInt else 0) | (if n.get(Props.Disabled) then StyleState.Disabled.code else 0)
  /** フォーカスの枠を付ける要素か。フォーカス中の見た目を自分で決めている要素には付けない。 */
  def ringed(n: TreeNode): Boolean = shown && (n eq focused) && !n.hasOverridesIn(StyleState.column(StyleState.Focus.code))
  /** 前に聞いてから、どれかの状態かスクロールの位置が変わったか。 */
  def takeChanged(): Boolean =
    val c = changed
    changed = false
    c
  /** 次のフレームで UI に知らせることがあるか。 */
  def hasNews: Boolean = news.nonEmpty

  // ---- 入力 ----
  /** フレームを始める。前のフレームの終わりに溜めた知らせを送る。 */
  def begin(dtUs: Long): Unit =
    fault = None
    clockUs += math.max(0L, dtUs)
    if news.nonEmpty then
      val xs = news.toVector
      news.clear()
      if host.accepting then xs.foreach((id, e) => if id.isNone || tree.contains(id) then call(e): Unit)

  /** 入力を 1 つ処理する。戻り値は UI が使ったか。
    *
    * UI がいない間と、処理の途中で UI が止まったときの入力は、ゲームのものになる。ただし、UI が押したのを受け取って
    * いたものは、離したのも UI が受け取る。
    */
  def route(e: Input): Boolean =
    fault = None
    val held = mine(e)
    val used = if host.accepting then Some(handle(e)).filter(_ => fault.isEmpty) else None
    used.getOrElse {
      track(e)
      held
    }
  /** 直近の `route` の途中で UI が止まった理由。 */
  def failure: Option[SolfegeError] = fault

  private def handle(e: Input): Boolean = e match
    case Input.Move(x, y, m)             => move(x, y, m)
    case Input.Down(x, y, b, m)          => valid(b) && down(x, y, b, m)
    case Input.Up(x, y, b, m)            => valid(b) && up(x, y, b, m)
    case Input.Leave                     => leave()
    case Input.Wheel(x, y, dx, dy, u, m) => wheel(x, y, dx, dy, u, m)
    case Input.KeyDown(k, r, m)          => keyDown(k, r, m)
    case Input.KeyUp(k, m)               => keyUp(k, m)
    case Input.AppFocus(f)               => appFocus(f)

  /** UI が押したのを受け取っていたものの続きか。 */
  private def mine(e: Input): Boolean = e match
    case _: Input.Move             => uiButtons != 0
    case Input.Up(_, _, b, _)      => valid(b) && (uiButtons & (1 << b)) != 0
    case Input.KeyDown(k, true, _) => uiKeys.contains(k.code)
    case Input.KeyUp(k, _)         => uiKeys.contains(k.code)
    case _                         => false

  /** ゲームに渡した入力。UI が戻ってきたときに取り違えないように、位置と押しているものだけは追い続ける。 */
  private def track(e: Input): Unit = e match
    case Input.Move(x, y, m) => at(x, y, m)
    case Input.Down(x, y, b, m) =>
      at(x, y, m)
      if valid(b) then
        uiButtons &= ~(1 << b)
        gameButtons |= 1 << b
    case Input.Up(x, y, b, m) =>
      at(x, y, m)
      if valid(b) then
        uiButtons &= ~(1 << b)
        gameButtons &= ~(1 << b)
    case Input.Leave                 => inside = false
    case Input.KeyDown(k, repeat, _) => if !repeat then uiKeys -= k.code
    case Input.KeyUp(k, _)           => uiKeys -= k.code
    case Input.AppFocus(f)           => setFront(f)
    case _: Input.Wheel              => ()

  private def valid(button: Int): Boolean = button >= 0 && button < 8

  /** 位置として扱えない値 (NaN など) なら、直前の位置のままとする。ボタンを離したことまで捨てると押しっぱなしになる。 */
  private def at(x: Float, y: Float, m: Mods): Unit =
    mods = m
    if F32.ok(x) && F32.ok(y) then
      px = x
      py = y
      inside = true

  /** ポインタの下を調べ直す。ゲームがドラッグしている間は、UI の上を通っても反応しない。 */
  private def look(): Unit =
    under = if inside && gameButtons == 0 && host.attached then hits.at(px, py, modal) else nil
    enter(target)

  /** ポインタの入力の届き先。 */
  private def target: TreeNode = if captured ne nil then captured else outside(under)
  /** disabled の要素の上か。押せないが、後ろのゲームにも渡さない。 */
  private def muted: Boolean = outside(under) ne under
  /** UI の上か。モーダルが開いている間は、画面のどこでも UI のものとして扱う。 */
  private def covered: Boolean = (modal ne nil) || muted || solid(target)

  private def move(x: Float, y: Float, m: Mods): Boolean =
    at(x, y, m)
    if gameButtons != 0 then false
    else
      look()
      val n = target
      send(n, EventKind.PointerMove, Event.PointerMove(n.id, pos, info())) || uiButtons != 0 || covered

  private def down(x: Float, y: Float, button: Int, m: Mods): Boolean =
    at(x, y, m)
    val bit = 1 << button
    if ((uiButtons | gameButtons) & bit) != 0 then lost(button)
    if gameButtons != 0 then
      gameButtons |= bit
      false
    else
      look()
      count(button)
      val held = uiButtons != 0
      uiButtons |= bit
      val used = muted || {
        if !held then
          // モーダルの上に出ているもの (Tooltip) を押しても、フォーカスはモーダルの中に残す
          val f = focusable(under)
          if (f eq nil) || accepts(f) then focus(f, FocusReason.Pointer, show = false)
        val n = target
        send(n, EventKind.PointerDown, Event.PointerDown(n.id, pos, info(button, clicks))) || held || covered
      }
      if !used then
        uiButtons &= ~bit
        gameButtons |= bit
        look()
      else if button == PointerInfo.ButtonLeft && !muted then
        pressed = target
        mark()
      used

  private def up(x: Float, y: Float, button: Int, m: Mods): Boolean =
    at(x, y, m)
    val bit = 1 << button
    if (uiButtons & bit) == 0 then // ゲームが受け取っていたか、押したところを見ていない
      gameButtons &= ~bit
      if gameButtons == 0 then look()
      false
    else
      look()
      uiButtons &= ~bit
      // 何もないところで離したら、押した要素に知らせる
      val n = if target ne nil then target else pressed
      send(n, EventKind.PointerUp, Event.PointerUp(n.id, pos, info(button, clicks))): Unit
      if button == PointerInfo.ButtonLeft then
        val on = common(pressed, outside(under))
        pressed = nil
        mark()
        send(on, EventKind.Action, Event.Action(on.id, ActionKind.Activate, InputSource.Pointer, pos)): Unit
      if uiButtons == 0 && (captured ne nil) then
        captured = nil
        look()
      true

  /** ウィンドウの外へ出た。押している操作は続くが (捕捉した要素には届き続ける)、いま離してもクリックにはならないので見た目は戻す。 */
  private def leave(): Boolean =
    inside = false
    look()
    false

  private def wheel(x: Float, y: Float, dx: Float, dy: Float, unit: WheelUnit, m: Mods): Boolean =
    at(x, y, m)
    if gameButtons != 0 then false
    else
      look()
      // 要素へは「中身のどちらへ進むか」で渡す (右と下が正)。Shift を押しながらの縦は横へ送る
      val sideways = dx == 0f && m.has(Mods.Shift)
      def amount(v: Float) = if F32.ok(v * unit.px) then 0f - v * unit.px else 0f
      val mx = amount(if sideways then dy else dx)
      val my = if sideways then 0f else amount(dy)
      val n  = target
      send(n, EventKind.Wheel, Event.Wheel(n.id, Vec2.of(mx, my), pos)) ||
        (fault.isEmpty && scroller.push(outside(under), mx, my, smooth = unit != WheelUnit.Pixel)) || covered

  /** 続けて押した回数を数える。同じ要素の近い場所を、間を置かずに押したら増える。 */
  private def count(button: Int): Unit =
    val again = (under eq clickOn) && button == clickButton && clockUs - clickAtUs <= ClickUs &&
      math.abs(px - clickX) <= ClickPx && math.abs(py - clickY) <= ClickPx
    clicks = if again then math.min(clicks + 1, 0xff) else 1
    clickOn = under
    clickButton = button
    clickAtUs = clockUs
    clickX = px
    clickY = py

  private def appFocus(on: Boolean): Boolean =
    call(Event.AppFocus(on)): Unit
    if !on then release()
    setFront(on)
    if !on then look()
    false

  private def setFront(on: Boolean): Unit =
    front = on
    if !on then // 後ろにいる間に離されても届かない
      uiButtons = 0
      gameButtons = 0
      uiKeys.clear()

  /** 離したところが届かないまま、また押された。前の操作は取りやめたものとする。 */
  private def lost(button: Int): Unit =
    uiButtons &= ~(1 << button)
    gameButtons &= ~(1 << button)
    if uiButtons == 0 || button == PointerInfo.ButtonLeft then release()

  /** 押している操作を途中でやめる。 */
  private def release(): Unit =
    val n = if captured ne nil then captured else pressed
    captured = nil
    pressed = nil
    mark()
    if listens(n, EventKind.PointerCancel) then post(n.id, Event.PointerCancel(n.id, pos, info()))

  // ---- キーボード ----
  /** キーの届き先。フォーカスがなければ、開いているモーダル。 */
  private def keyTarget: TreeNode = if focused ne nil then focused else modal

  private def keyDown(key: KeyCode, repeat: Boolean, m: Mods): Boolean =
    // 押し続けている間の繰り返しは、押したときに受け取った側のもの
    if repeat && !uiKeys.contains(key.code) then false
    else
      val n = keyTarget
      val used = send(n, EventKind.KeyDown, Event.KeyDown(n.id, key, repeat, m)) ||
        (fault.isEmpty && (m.value & commands) == 0 && standard(key, repeat, m)) || repeat || (modal ne nil)
      if used then uiKeys += key.code else uiKeys -= key.code
      used

  private def keyUp(key: KeyCode, m: Mods): Boolean =
    val n = keyTarget
    send(n, EventKind.KeyUp, Event.KeyUp(n.id, key, m)): Unit
    uiKeys.remove(key.code)

  /** ハンドラが使わなかったキーの、決まった働き。 */
  private def standard(key: KeyCode, repeat: Boolean, m: Mods): Boolean =
    if key == KeyCode.Tab then tab(back = m.has(Mods.Shift))
    else if key == KeyCode.Left then arrow(-1, 0)
    else if key == KeyCode.Right then arrow(1, 0)
    else if key == KeyCode.Up then arrow(0, -1)
    else if key == KeyCode.Down then arrow(0, 1)
    else if key == KeyCode.Enter || key == KeyCode.KpEnter || key == KeyCode.Space then
      if shown && !repeat then act(focused, ActionKind.Activate): Unit
      shown
    else key == KeyCode.Escape && !repeat && cancel()

  private def act(n: TreeNode, action: ActionKind): Boolean =
    listens(n, EventKind.Action) && {
      place.locate(n)
      call(Event.Action(n.id, action, InputSource.Keyboard, place.center))
    }

  /** Esc。UI が使わなければ、示しているフォーカスを消して、キーボードをゲームに返す。 */
  private def cancel(): Boolean =
    act(keyTarget, ActionKind.Cancel) || {
      val leaving = shown && (modal eq nil)
      if leaving then focus(nil, FocusReason.Program, show = false)
      leaving
    }

  private def tab(back: Boolean): Boolean =
    spots.collect(modal)
    val n = spots.length
    if n > 0 then
      val i = spots.indexOf(focused)
      focus(spots(if back then (if i <= 0 then n - 1 else i - 1) else (i + 1) % n), FocusReason.Tab, show = true)
    n > 0

  private def arrow(dx: Int, dy: Int): Boolean =
    if shown then
      spots.collect(modal)
      val i  = spots.indexOf(focused)
      val to = if i < 0 then -1 else spots.toward(i, dx, dy)
      if to >= 0 then focus(spots(to), FocusReason.Direction, show = true)
      else scroller.push(focused, dx * ArrowPx, dy * ArrowPx, smooth = true): Unit
      true
    else (modal ne nil) && {
      // モーダルの中では、最初の 1 回で今の場所を示す
      if focused ne nil then focus(focused, FocusReason.Direction, show = true) else tab(back = false): Unit
      true
    }

  // ---- フォーカス ----
  private def focus(n: TreeNode, why: FocusReason, show: Boolean): Unit =
    focused = n
    shown = show && (n ne nil)
    mark()
    tell(why)
    if shown then scroller.reveal(n)

  /** フォーカスの場所が、前に知らせたところと違えば知らせる。 */
  private def tell(why: FocusReason): Unit =
    val old = told
    if focused ne old then
      told = focused
      if listensItself(old, EventKind.Blur) then post(old.id, Event.Blur(old.id, why))
      if listensItself(focused, EventKind.Focus) then post(focused.id, Event.Focus(focused.id, why))

  /** n を含む、いちばん内側のフォーカスできる要素。 */
  private def focusable(n: TreeNode): TreeNode =
    var x = n
    while !x.isLayerRoot && !x.get(Props.Focusable) do x = x.parent
    if x.isLayerRoot then nil else x

  /** 今の画面でフォーカスを置けるか。 */
  private def accepts(n: TreeNode): Boolean =
    usable(n) && n.get(Props.Focusable) && ((modal eq nil) || NodeRules.within(n, modal))

  /** 表示されていて、操作できるか。 */
  private def usable(n: TreeNode): Boolean = tree.isLive(n) && NodeRules.reachable(n)

  // ---- 木が変わった後 ----
  /** `endFrame` でレイアウトまで済んだ後に呼ぶ。wasm からの要求に応え、対象を選び直し、スクロールを進める。
    * @param moved 木かレイアウトが変わった
    */
  def settle(moved: Boolean, stepUs: Long): Unit =
    val fresh = host.attached && gen != host.instanceGen
    if fresh then
      // 新しい UI の最初の画面。今の状態を知らせ直す
      gen = host.instanceGen
      detach()
      told = nil
      if !front then post(Id.none, Event.AppFocus(false))
    else if !host.attached then detach()
    val asked = tree.takeRequests()
    val dirty = moved || fresh || rebuilt || asked.nonEmpty
    rebuilt = false
    if dirty then
      scroller.settle()
      refocus(asked.collect { case HostRequest.Focus(id) => id }.lastOption)
      tell(FocusReason.Program)
      if ((pressed ne nil) && !holds(pressed)) || ((captured ne nil) && !holds(captured)) then release()
      asked.foreach {
        case HostRequest.Scroll(id, x, y, smooth) => if tree.contains(id) then scroller.to(tree.find(id), x, y, smooth)
        case HostRequest.Capture(id, on) =>
          val n = tree.find(id)
          if on then { if uiButtons != 0 && holds(n) then captured = n }
          else if n eq captured then captured = nil
        case HostRequest.Focus(_) => ()
      }
      watch()
    scroller.advance(stepUs)
    if dirty || scroller.moved.nonEmpty then
      look()
      mark()
      if scroller.moved.nonEmpty then changed = true
      scroller.moved.foreach { n =>
        if listensItself(n, EventKind.Scroll) then
          post(n.id, Event.Scroll(n.id, Vec2.of(n.scrollX, n.scrollY), Vec2.of(scroller.limitX(n), scroller.limitY(n))))
      }
      scroller.moved.clear()
      watches.foreach(report)

  /** UI とのつながりが切れた。押している操作は続けられず、溜めた知らせも届かない。 */
  private def detach(): Unit =
    news.clear()
    watches.clear()
    pressed = nil
    captured = nil
    under = nil
    entered = ArrayBuffer.empty
    mark()

  /** 押している操作を続けられる要素か。 */
  private def holds(n: TreeNode): Boolean = usable(n) && ((modal eq nil) || hits.inFront(n))

  /** モーダルの出入りに合わせてフォーカスを移す。開いたら中へ、閉じたら元の場所へ。
    * @param asked wasm が求めた行き先 (`Id.none` は外す)
    */
  private def refocus(asked: Option[Id]): Unit =
    val top = hits.topModal
    // 閉じたものを外す。間のものが閉じたら、その「元の場所」は上のものが引き継ぐ
    var back   = nil
    var closed = false
    scopes.filterInPlace { s =>
      val open = tree.isLive(s.modal) && HitTest.isModal(s.modal)
      if open && closed then s.before = back
      else if !open && !closed then back = s.before
      closed = !open
      open
    }: Unit
    val opened = (top ne nil) && !scopes.exists(_.modal eq top)
    if opened then scopes += Scope(top, if closed then back else focused)
    // 消えた要素には戻れない。覚えたままだと、モーダルが開いている間ずっと残る
    scopes.foreach(s => if !tree.isLive(s.before) then s.before = nil)
    modal = top
    val byKey = shown
    asked.map(tree.find) match
      case Some(n) if accepts(n) || asked.exists(_.isNone) => focus(n, FocusReason.Program, show = true)
      case _ if closed && accepts(back)                    => focus(back, FocusReason.Program, show = byKey)
      case _ if accepts(focused)                           => ()
      case _ =>
        // キーボードで開いたモーダルは、中の最初の要素から始める。マウスで開いたなら、キーが押されるまで示さない
        val first = if opened && byKey then { spots.collect(modal); if spots.length > 0 then spots(0) else nil } else nil
        if (first ne focused) || shown then focus(first, FocusReason.Program, show = true)

  /** 位置と大きさを知りたい要素を拾う。 */
  private def watch(): Unit =
    if watched.length < tree.capacity then watched = new Array[Boolean](tree.capacity)
    /** 知りたい要素で、まだ拾っていなければ true。 */
    def fresh(n: TreeNode): Boolean = n.wantsLayout && tree.isLive(n) && !watched(n.index) && {
      watched(n.index) = true
      true
    }
    // 木が作り直されると、2 つが同じ要素を指すようになることがある
    watches.filterInPlace(w => fresh(w.node)): Unit
    var i = 0
    while i < tree.dirtyCount do
      val n = tree.dirtyNode(i)
      if fresh(n) then watches += Watch(n)
      i += 1
    watches.foreach(w => watched(w.node.index) = false)

  /** 前に知らせたときと違えば知らせる。 */
  private def report(w: Watch): Unit =
    val n = w.node
    place.locate(n)
    if listensItself(n, EventKind.Layout) && w.outer.put(place.x, place.y, place.w, place.h) then
      post(n.id, Event.Layout(n.id, Vec2.of(place.x, place.y), Vec2.of(place.w, place.h)))
    if listensItself(n, EventKind.LayoutContent) && NodeRules.scrolls(n) then
      val i = n.index
      val vw = scroller.viewW(n)
      val vh = scroller.viewH(n)
      if w.inner.put(rects.contentW(i), rects.contentH(i), vw, vh) then
        post(n.id, Event.LayoutContent(n.id, Vec2.of(rects.contentW(i), rects.contentH(i)), Vec2.of(vw, vh)))

  /** 木が作り直された。同じ Id か同じキーの要素へ付け替える。 */
  private def rebind(): Unit =
    def again(n: TreeNode): TreeNode = tree.find(tree.remap(n.id))
    rebuilt = true
    under = nil
    pressed = again(pressed)
    captured = again(captured)
    focused = again(focused)
    told = again(told)
    clickOn = again(clickOn)
    modal = again(modal)
    entered = entered.map(again).filter(_ ne nil)
    scopes.foreach { s =>
      s.modal = again(s.modal)
      s.before = again(s.before)
    }
    watches.foreach(w => w.node = again(w.node))
    scroller.rebind(again)

  // ---- 部品 ----
  private def pos: Vec2 = Vec2.of(px, py)
  private def info(button: Int = PointerInfo.ButtonNone, clicks: Int = 0): PointerInfo =
    PointerInfo.of(button, uiButtons, mods, clickCount = clicks)

  /** n か祖先が、画面で場所を占めているか。 */
  private def solid(n: TreeNode): Boolean =
    var x = n
    while !x.isLayerRoot && !NodeRules.solid(x) do x = x.parent
    !x.isLayerRoot

  /** n か祖先が受け取るか。 */
  private def listens(n: TreeNode, kind: Int): Boolean =
    var x = n
    while !x.isLayerRoot && (x.get(Props.EventMask) & (1 << kind)) == 0 do x = x.parent
    !x.isLayerRoot && tree.isLive(n)
  private def listensItself(n: TreeNode, kind: Int): Boolean =
    (n.get(Props.EventMask) & (1 << kind)) != 0 && tree.isLive(n)

  /** 受け取る要素があるときだけ wasm を呼ぶ。戻り値は UI が使ったか。 */
  private def send(n: TreeNode, kind: Int, e: => Event): Boolean = listens(n, kind) && call(e)

  private def call(e: Event): Boolean =
    fault.isEmpty && (host.event(e) match
      case Right(used) => used
      case Left(err) =>
        fault = Some(err)
        false
    )

  /** 返事の要らない知らせ。フレームの終わりに気づいたことは、次のフレームの始めに送る。 */
  private def post(to: Id, e: Event): Unit = if host.accepting then call(e): Unit else news += ((to, e))

  /** ポインタが n の中に入った。出た要素には内側から、入った要素には外側から知らせる。 */
  private def enter(n: TreeNode): Unit =
    var i = entered.length - 1
    var x = n
    while i >= 0 && !x.isLayerRoot && (entered(i) eq x) do
      i -= 1
      x = x.parent
    if i >= 0 || !x.isLayerRoot then
      val old  = entered
      val path = ArrayBuffer.empty[TreeNode]
      x = n
      while !x.isLayerRoot do
        path += x
        x = x.parent
      entered = path.reverse
      mark()
      i = old.length - 1
      while i >= 0 do
        val o = old(i)
        if !path.exists(_ eq o) && listensItself(o, EventKind.PointerLeave) then post(o.id, Event.PointerLeave(o.id, pos, info()))
        i -= 1
      entered.foreach { p =>
        if !old.exists(_ eq p) && listensItself(p, EventKind.PointerEnter) then post(p.id, Event.PointerEnter(p.id, pos, info()))
      }

  /** disabled の部分木の中なら、その外側の要素に読み替える。 */
  private def outside(n: TreeNode): TreeNode =
    var r = n
    var x = n
    while !x.isLayerRoot do
      if x.get(Props.Disabled) then r = x.parent
      x = x.parent
    if r.isLayerRoot then nil else r

  /** a と b の両方を含む、いちばん内側の要素。 */
  private def common(a: TreeNode, b: TreeNode): TreeNode =
    var x = a
    while !x.isLayerRoot && !NodeRules.within(b, x) do x = x.parent
    if x.isLayerRoot then nil else x

  /** 要素ごとの状態を付け直す。 */
  private def mark(): Unit =
    val next = ArrayBuffer.empty[Int]
    def put(n: TreeNode, s: StyleState): Unit = if tree.isLive(n) then next += (n.index << 8) | s.code
    entered.foreach(put(_, StyleState.Hover))
    // 押している見た目は、いま離せばクリックになる要素とその祖先に付ける
    var x = if pressed eq nil then nil else if captured ne nil then captured else common(pressed, outside(under))
    while !x.isLayerRoot do
      put(x, StyleState.Active)
      x = x.parent
    if shown then put(focused, StyleState.Focus)
    if next != marked then
      marked.foreach(v => marks(v >> 8) = 0)
      if marks.length < tree.capacity then marks = new Array[Byte](tree.capacity)
      next.foreach(v => marks(v >> 8) = (marks(v >> 8) | v).toByte)
      marked = next
      changed = true

object InputRouter:
  /** 続けて押したとみなす間隔と、ずれてよい幅。 */
  private inline val ClickUs = 400_000L
  private inline val ClickPx = 4f
  /** これを押しながらのキーは、決まった働きをしない (ショートカットに使われるため)。 */
  private val commands = Mods.Ctrl.value | Mods.Alt.value | Mods.Super.value
  /** 方向キーの先に移る要素がないときに、中身を送る量。 */
  private inline val ArrowPx = 48f

  /** 開いているモーダルと、開く前にフォーカスのあった要素。 */
  private final class Scope(var modal: TreeNode, var before: TreeNode)

  /** レイアウトを知りたい要素と、最後に知らせた値。 */
  private final class Watch(var node: TreeNode):
    val outer = Last()
    val inner = Last()
  private final class Last:
    private var a = Float.NaN
    private var b = 0f
    private var c = 0f
    private var d = 0f
    /** 覚え直す。前と違えば true。 */
    def put(p: Float, q: Float, r: Float, s: Float): Boolean =
      val differs = p != a || q != b || r != c || s != d
      a = p
      b = q
      c = r
      d = s
      differs
