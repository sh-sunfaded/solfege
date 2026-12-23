package solfege.stage

import solfege.game.*
import solfege.gfx.{ImageData, Scene}
import solfege.host.FrameInfo
import solfege.ir.*
import solfege.kit.*
import solfege.kit.Check.must

/** UI を操作する人。相手をするゲームがあれば、継いで `feed` でその状態を渡す。 */
class Play(val s: Screen):
  val ui: Solfege = s.ui
  /** ゲームの状態を topic に入れる。毎フレーム、UI の計算の前に呼ばれる。 */
  protected def feed(): Unit = ()

  /** 直近のフレームの結果。 */
  var last = FrameInfo(false, false, 0, false, 0, false)
  /** 溜めておいた入力とゲームの状態で 1 フレーム進める。戻り値は、それぞれを UI が使ったか。 */
  def frame(es: Input*)(dtUs: Long = 16_667L): List[Boolean] =
    es.foreach(e => Check.quiet(must(ui.injectEvent(e), "injectEvent"), s"$e を受け取れない"))
    feed()
    var back = Vector.empty[Handled]
    last = must(s.frame(dtUs) { back = ui.takeConsumed() }, "frame")
    Check.quiet(back.map(_.input) == es.toVector, s"入力 $es の結果が $back")
    back.map(_.consumed).toList
  def apply(es: Input*): List[Boolean] = frame(es*)()

  /** 動いているものがなくなるまで進める。戻り値は進めたフレームの数。 */
  def rest(): Int =
    var n = 0
    while
      apply(): Unit
      n += 1
      last.needsNextFrame && n < 1000
    do ()
    Check.quiet(n < 1000, "いつまでも止まらない")
    n

  def click(x: Int, y: Int): List[Boolean] = apply(Input.Move(x.toFloat, y.toFloat), Input.Down(x.toFloat, y.toFloat), Input.Up(x.toFloat, y.toFloat))
  def press(key: KeyCode, mods: Mods = Mods.none): List[Boolean] = apply(Input.KeyDown(key, mods = mods), Input.KeyUp(key, mods))

  /** いま出ている画面。 */
  def look(): ImageData = s.stage.read()
  /** 動きが止まるまで待ってから、ゴールデン画像と比べる。 */
  def shot(golden: Golden, name: String): ImageData =
    rest(): Unit
    val im = look()
    golden(name, im)
    im

  /** 場面の図形を 1 行ずつ (食い違いを調べるため)。 */
  def shapes: Vector[String] =
    val sc = ui.scene
    (0 until sc.count).toVector.map(i => f"${sc.rectAt(i)} ${sc.fillAt(i)}%08x ${sc.borderAt(i)}%08x ${(0 until 6).map(k => sc.paramAt(i, k)).mkString(" ")}")
  /** 場面の中身をまとめた値。同じなら同じ絵になる。 */
  def picture: Long =
    val sc = ui.scene
    var h  = 17L
    def add(v: Int): Unit = h = h * 0x100000001b3L ^ v
    var i = 0
    while i < sc.batchCount * Scene.BatchWords do
      add(sc.batches(i))
      i += 1
    i = 0
    while i < sc.count do
      val (x, y, w, z) = sc.rectAt(i)
      List(x, y, w, z).foreach(v => add(java.lang.Float.floatToRawIntBits(v)))
      add(sc.fillAt(i))
      add(sc.borderAt(i))
      (0 until 6).foreach(k => add(java.lang.Float.floatToRawIntBits(sc.paramAt(i, k))))
      i += 1
    h
