package solfege.game

import scala.collection.mutable
import scala.util.Random

import munit.FunSuite

import solfege.host.*
import solfege.ir.*
import solfege.ui.*

/** でたらめな入力と画面の変化を混ぜて、届くイベントの規則が崩れないことを確かめる。 */
class InputFuzzTest extends FunSuite:
  import Input.*
  private inline val Flags = 12
  private val flags = NumTopic(0, Flags)

  /** 要素 1 つが受け取ったイベントから分かる状態。 */
  private final class Seen:
    var over    = false
    var focused = false
    var keys    = Set.empty[Int]
  private val seen   = mutable.Map.empty[String, Seen]
  private val clicks = mutable.ArrayBuffer.empty[String]
  private val broken = mutable.ArrayBuffer.empty[String]
  private def of(name: String): Seen = seen.getOrElseUpdate(name, Seen())
  private def expect(ok: Boolean, what: => String): Unit = if !ok then broken += what

  /** 記録を取るボタン。画面から消えたら記録も消す。 */
  private def button(name: String, x: Int, y: Int, mods: Mod[Props.BoxKind]*): Element =
    val handle = NodeRef()
    box(
      key := NodeKey.of(name), ref := handle, focusable := true,
      style(left := x.px, top := y.px, width := 40.px, height := 20.px),
      backgroundColor := Color.rgb(0x202020), backgroundColor.hover := Color.rgb(0x404040),
      backgroundColor.active := Color.rgb(0x606060), backgroundColor.transition(80),
      onPointerEnter --> { _ => expect(!of(name).over, s"$name に 2 度入った"); of(name).over = true },
      onPointerLeave --> { _ => expect(of(name).over, s"$name に入っていないのに出た"); of(name).over = false },
      onFocus --> { _ => expect(!of(name).focused, s"$name に 2 度フォーカスした"); of(name).focused = true },
      onBlur --> { _ => expect(of(name).focused, s"$name はフォーカスしていない"); of(name).focused = false },
      onPointerDown.passive --> { e => if e.info.clickCount == 2 then handle.capturePointer() },
      onKeyDown.passive --> { _ => expect(of(name).focused, s"$name はフォーカスしていないのにキーが届いた") },
      onClick --> { _ => clicks += name },
      style(mods*)
    )

  private def view(): Element = box(
    button("a", 10, 10),
    button("b", 60, 10, solfege.ui.disabled <-- flags.bool(0)),
    when(flags.bool(1))(button("c", 110, 10)),
    button("d", 160, 10, display <-- flags.bool(2).map(b => if b then Display.None else Display.Flex)),
    box(
      key := NodeKey.of("list"), scrollAxis := ScrollAxis.Vertical, style(left := 10.px, top := 50.px, width := 100.px, height := 80.px),
      box(style((0 until 8).map(i => button(s"l$i", 5, 5 + i * 30))*)),
      when(flags.bool(3))(button("l8", 50, 400))
    ),
    box(
      key := NodeKey.of("sub"), solfege.ui.disabled <-- flags.bool(4), opacity <-- flags.bool(5).map(b => if b then 0f else 1f),
      style(left := 130.px, top := 50.px, width := 60.px, height := 80.px),
      button("s0", 5, 5), button("s1", 5, 30, pointerEvents <-- flags.bool(6).map(b => if b then PointerEvents.None else PointerEvents.Auto))
    ),
    // 現れては消える、スクロールする入れ物。どこに置かれたかも知りたがる
    when(flags.bool(10))(box(
      key := NodeKey.of("pane"), scrollAxis := ScrollAxis.Vertical, style(left := 120.px, top := 90.px, width := 110.px, height := 50.px),
      onLayout --> { e => expect(e.size.x == 110f, s"pane の幅が ${e.size.x}") },
      button("r0", 5, 5, onLayout --> { e => expect(e.size.x == 40f, s"r0 の幅が ${e.size.x}") }), button("r1", 60, 100)
    )),
    layer(Layer.Popup)(
      button("p", 180, 100),
      when(flags.bool(7))(box(
        key := NodeKey.of("m1"), modal := true, backgroundColor := Color.rgb(0x101010), onCancel --> (_ => ()),
        style(left := 30.px, top := 30.px, width := 100.px, height := 60.px), button("m1a", 5, 5), button("m1b", 50, 5)
      )),
      when(flags.bool(8))(box(
        key := NodeKey.of("m2"), modal := true, backgroundColor := Color.rgb(0x101010),
        style(left := 60.px, top := 60.px, width := 100.px, height := 60.px), button("m2a", 5, 5)
      ))
    ),
    layer(Layer.Tooltip)(when(flags.bool(9))(button("t", 100, 60)))
  )

  private val keys = Vector(
    KeyCode.Tab, KeyCode.Tab, KeyCode.Enter, KeyCode.Space, KeyCode.Escape, KeyCode.Left, KeyCode.Right, KeyCode.Up, KeyCode.Down, KeyCode.char('w')
  )

  /** 座標として使えない値。 */
  private val unusable = Vector(Float.NaN, Float.PositiveInfinity, Float.NegativeInfinity, Float.MaxValue)

  private def input(rnd: Random): Input =
    def number(v: Int) = if rnd.nextInt(60) == 0 then unusable(rnd.nextInt(unusable.length)) else v.toFloat
    def x = number(rnd.nextInt(240))
    def y = number(rnd.nextInt(150))
    val mods = if rnd.nextInt(4) == 0 then Mods.Shift else Mods.none
    rnd.nextInt(20) match
      case 0                => Leave
      case 1                => AppFocus(rnd.nextBoolean())
      case 2 | 3            => Wheel(x, y, number(rnd.nextInt(3) - 1), number(rnd.nextInt(5) - 2), WheelUnit.values(rnd.nextInt(3)), mods)
      case 4 | 5 | 6        => KeyDown(keys(rnd.nextInt(keys.length)), rnd.nextInt(4) == 0, mods)
      case 7 | 8            => KeyUp(keys(rnd.nextInt(keys.length)), mods)
      case 9 | 10 | 11 | 12 => Down(x, y, rnd.nextInt(2), mods)
      case 13 | 14 | 15     => Up(x, y, rnd.nextInt(2), mods)
      case _                => Move(x, y, mods)

  /** でたらめに動かす。seed ごとに 1 本。
    * @param faults UI をときどき止める
    * @param steady 差分だけを受け取りながら続け、毎フレーム画面を変える。UI を作り直したり全量を取り直したりすると、溜まったものも
    *               捨てられて、漏れがあっても分からない
    */
  private def run(seed: Int, frames: Int, faults: Boolean, steady: Boolean = false): Unit =
    seen.clear()
    clicks.clear()
    broken.clear()
    val rnd = Random(seed)
    var fragile = false
    val module = Flaky(
      DirectModule.of(view()),
      call => if fragile && (call == "event" || call == "end_frame") && rnd.nextInt(100) == 0 then Some(Flaky.trap()) else None
    )
    val r = Rig(module, HostConfig(
      surfaceWidth = 240, surfaceHeight = 150, restart = RestartPolicy(maxRestarts = 10_000, backoffMs = Vector(0L, 40L, 0L))
    ))
    val tree = r.ui.host.tree
    val gone = Afterlife(tree)
    val state = new Array[Long](Flags)
    var where = ""
    val trail = mutable.Queue.empty[String]
    def note(s: String): Unit =
      trail.enqueue(s): Unit
      if trail.length > 12 then trail.dequeue(): Unit
    def check(ok: Boolean, what: => String): Unit =
      if !ok || broken.nonEmpty then
        fail(s"seed $seed $where: ${if broken.nonEmpty then broken.mkString(", ") else what}\n直前の操作:\n${trail.mkString("\n")}")
    /** UI が受け取った、押している最中のボタンとキー。 */
    var held = Set.empty[Int]
    var game = Set.empty[Int]
    var down = Set.empty[Int]
    def feed(e: Input): Unit =
      val before = clicks.length
      // 渡し方は 2 通り。溜める方は、途中で UI が止まっても、どちらが受け取ったかが必ず返る
      val res =
        if rnd.nextBoolean() then r.ui.handleInput(e)
        else
          check(r.ui.injectEvent(e) == Right(true), "フレームの中では必ず受け取る")
          val back = r.ui.takeConsumed()
          check(back.map(_.input) == Vector(e), s"返ってきた入力: $back")
          Right(back.exists(_.consumed))
      val used = res.getOrElse(false)
      note(s"$e → ${if res.isLeft then "故障" else if used then "UI" else "ゲーム"}")
      e match
        case Down(_, _, b, _) =>
          // 離したところが届いていなければ、前のことは忘れる
          held -= b
          game -= b
          if used then held += b else game += b
          check(!(used && game.nonEmpty), "ゲームのドラッグ中に UI が押された")
        case Up(_, _, b, _) =>
          check(res.isLeft || used == held(b), s"$b を離した結果が押したときと違う")
          held -= b
          game -= b
        case KeyDown(k, repeat, _) =>
          if !repeat then { if used then down += k.code else down -= k.code }
          else check(res.isLeft || used == down(k.code), s"${k.code} の繰り返しの結果が押したときと違う")
        case KeyUp(k, _) =>
          check(res.isLeft || used == down(k.code), s"${k.code} を離した結果が押したときと違う")
          down -= k.code
        case AppFocus(false) =>
          held = Set.empty
          game = Set.empty
          down = Set.empty
        case _ => ()
      // クリックは、離すか Enter・Space を押したときだけ、1 つの入力に 1 回まで
      val n = clicks.length - before
      check(n == 0 || n == 1 && (e.isInstanceOf[Up] || e.isInstanceOf[KeyDown]), s"$e でクリックが $n 回")
      if n == 1 then
        val at    = nodes(clicks.last)
        val modal = HitTest(tree, r.layout.rects).topModal
        check(NodeRules.reachable(at), s"${clicks.last} は操作できないはず")
        check((modal eq tree.noNode) || NodeRules.within(at, modal) || at.parent.id == tree.root(Layer.Tooltip).id, s"${clicks.last} はモーダルの外")
    /** 画面にある、名前の付いた要素。 */
    def nodes: Map[String, TreeNode] =
      val b = Map.newBuilder[String, TreeNode]
      def walk(n: TreeNode): Unit =
        names.get(n.get(Props.Key).value).foreach(s => b += s -> n)
        (0 until n.childCount).foreach(i => walk(n.child(i)))
      Layer.values.foreach(l => walk(tree.root(l)))
      b.result()
    var gen = r.ui.host.instanceGen
    /** 1 フレーム進めて、記録を画面に合わせる。 */
    def step(dtMs: Long)(body: => Unit = ()): Result[SolfegeError, FrameInfo] =
      val res = r.frame(dtMs)(body)
      check(faults || res.isRight, res.toString)
      if gen != r.ui.host.instanceGen then // 新しい UI は何も受け取っていない
        note("UI が新しくなった")
        gen = r.ui.host.instanceGen
        seen.clear()
      // 消えた要素は、記録ごと消える
      val live = nodes
      seen.filterInPlace((k, _) => live.contains(k)): Unit
      check(true, "")
      res
    /** 前の画面を覚えているところがあっても、続けるほど溜まることはない。 */
    def forgotten(): Unit =
      val left = gone.count(Screen * 2)
      check(left <= Screen * 2, s"消えた要素が $left 個残っている (足した数 ${gone.added})")
      check(gone.added > Screen * 20, s"要素を ${gone.added} 個しか足していない")
    for f <- 1 to frames do
      where = s"フレーム $f"
      fragile = faults && f > 1
      if rnd.nextInt(40) == 0 && !steady then
        note("UI を作り直す")
        r.ui.recycleUi(): Unit
      if rnd.nextInt(30) == 0 && !steady then
        note("全量を取り直す")
        r.ui.host.resync()
      step(rnd.nextInt(30).toLong) {
        if rnd.nextInt(3) == 0 || steady then
          val i = rnd.nextInt(Flags)
          state(i) = 1L - state(i)
        r.ui.topics.put(flags, state): Unit
        for _ <- 1 to rnd.nextInt(6) do feed(input(rnd))
      }: Unit
      // 見た目は、いまの状態だけで決まる。どう変わってきたかにはよらない
      if !faults && !steady && rnd.nextInt(8) == 0 then
        // 動いているものが止まってから比べる
        def still(): Vector[Quad] =
          (1 to 3).foreach(_ => step(500)(): Unit)
          r.quads
        val shown = still()
        note("全量を取り直して比べる")
        r.ui.host.resync()
        still(): Unit
        check(r.quads == shown, s"全量を取り直したら画面が変わった:\n${r.quads.diff(shown)}\n${shown.diff(r.quads)}")
    fragile = false
    // 押しているものを離す (押している操作は、UI を作り直すと続かない)
    step(16) {
      feed(Up(20f, 20f, 0))
      feed(Up(100f, 100f, 1))
    }: Unit
    // 何もしなければ、いずれ止まる
    var quiet = 0
    var spent = 0
    while quiet < 3 do
      val res = step(50)()
      check(res.isRight, res.toString)
      quiet = if res.exists(i => !i.uiRan && !i.needsNextFrame) && !r.ui.repainted then quiet + 1 else 0
      spent += 1
      check(spent < 100, "いつまでも止まらない")
    // UI の知っている状態は、host の状態と一致する
    check(seen.count(_._2.focused) <= 1, "フォーカスが 2 つある")
    if steady then forgotten()
    // 作り直しても、見た目も状態も変わらない
    val before = r.quads
    assertEquals(r.ui.recycleUi(), Right(()))
    (1 to 4).foreach(_ => step(500)(): Unit)
    check(r.quads == before, s"作り直したら画面が変わった:\n${r.quads.diff(before)}\n${before.diff(r.quads)}")
    assertEquals(module.misuse.toList, Nil)
    if frames > 150 then forgotten()

  private val names: Map[Long, String] =
    (List("a", "b", "c", "d", "s0", "s1", "p", "m1a", "m1b", "m2a", "t", "r0", "r1") ++ (0 to 8).map(i => s"l$i")).map(n => NodeKey.of(n).value -> n).toMap

  private inline val Runs = 200
  /** いちばん多いときの要素の数より多めの数。 */
  private inline val Screen = 50

  test("でたらめな操作と画面の変化") {
    (1 to Runs).foreach(run(_, 150, faults = false))
  }

  test("ときどき UI が止まる中での、でたらめな操作と画面の変化") {
    (1 to Runs).foreach(run(_, 150, faults = true))
  }

  test("続けても、消えた要素は溜まらない") {
    (1 to 2).foreach(i => run(Runs + i, 1500, faults = true))
    (3 to 4).foreach(i => run(Runs + i, 3000, faults = false, steady = true))
  }
