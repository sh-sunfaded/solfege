package solfege.benchgame

import solfege.game.Input
import solfege.ir.*

import Contract.*

/** 台本を作るときの、自動で遊ぶ人 (examples/i6 の Pilot を、W A S D・クリック・Space・Esc だけで遊ぶようにしたもの)。
  *
  * 遊んでいる間はいちばん近い影をねらって投げ続け、ほかの画面ではボタンをマウスで押す (押す前に、ボタンの間でマウスを動かす)。
  * 3 晩に 1 晩は途中で戦うのをやめて、終わりの画面まで行く。記録した台本は、Solfege も GPUI もそのまま読む。
  *
  * `toDawn` のときは、休まず、題名へも戻らず、朝まで戦う (夜明けの画面を出すための台本)。
  * 夜が明けたら、題名へ戻るを押す。
  */
final class Pilot(game: Game, seed: Int = 1, toDawn: Boolean = false):
  private var rng   = seed
  private var n     = 0
  private var held  = Set.empty[KeyCode]
  private var pulls = false
  private var night = game.sim
  private var nights = 0
  private var weary = false
  /** いまの場面になってからのフレーム数。 */
  private var since = 0
  private var shown = game.mode
  /** 次のフレームに渡すもの (クリックの「離す」)。 */
  private var later = Vector.empty[Input]
  private var pauses = 0
  private var ends   = 0

  private def dice(k: Int): Int =
    rng = rng * 1103515245 + 12345
    ((rng >>> 8) & 0x7fffff) % k
  private def tap(k: KeyCode): Vector[Input] = Vector(Input.KeyDown(k), Input.KeyUp(k))

  /** このフレームの入力。 */
  def next(): Vector[Input] =
    n += 1
    if game.mode != shown then
      shown = game.mode
      since = 0
    since += 1
    val pending = later
    later = Vector.empty
    pending ++ (game.mode match
      case Mode.Playing => fight()
      case Mode.Title   => calm() ++ (if since == 60 then click("はじめる") else Vector.empty)
      case Mode.Paused  =>
        // ボタンの間を行き来してから押す (hover の色が変わる)
        val a = Look.center(game, "続ける")
        val b = Look.center(game, "題名へ戻る")
        if since < 48 && since % 4 == 1 then (if since % 8 == 1 then a else b).map((x, y) => Input.Move(x, y)).toVector
        else if since == 48 then
          pauses += 1
          click(if pauses % 3 == 0 then "題名へ戻る" else "続ける")
        else Vector.empty
      case Mode.Over | Mode.Dawn =>
        if since == 90 then
          ends += 1
          click(if toDawn then (if game.mode == Mode.Dawn then "題名へ戻る" else "もう一度") else if ends % 2 == 0 then "題名へ戻る" else "もう一度")
        else Vector.empty
    )

  /** 押しているものを離す (遊んでいない場面)。 */
  private def calm(): Vector[Input] =
    val out = held.toVector.map(Input.KeyUp(_)) ++ (if pulls then Vector(Input.Up(game.pointerX, game.pointerY)) else Vector.empty)
    held = Set.empty
    pulls = false
    out

  private def click(label: String): Vector[Input] = Look.center(game, label) match
    case Some((x, y)) =>
      later = Vector(Input.Up(x, y))
      calm() ++ Vector(Input.Move(x, y), Input.Down(x, y))
    case None => Vector.empty

  private def fight(): Vector[Input] =
    val sim = game.sim
    val out = Vector.newBuilder[Input]
    if sim ne night then
      night = sim
      nights += 1
      weary = !toDawn && nights % 3 == 1
    if weary && sim.steps > 2000 then return calm()
    var best  = -1
    var least = Float.MaxValue
    var close = 0
    sim.foes.each { i =>
      val dx = sim.foes.x(i) - sim.x
      val dy = sim.foes.y(i) - sim.y
      val d  = dx * dx + dy * dy
      if d < least then
        least = d
        best = i
      if d < 170f * 170f then close += 1
    }
    if best >= 0 then out += Input.Move(sim.foes.x(best) - game.viewX, sim.foes.y(best) - game.viewY)
    // 押したまま動かして投げ続ける。UI の上で押したときは UI のものになるので、ときどき押し直す
    if n % 40 == 0 && pulls then
      out += Input.Up(game.pointerX, game.pointerY)
      pulls = false
    else if !pulls then
      out += Input.Down(game.pointerX, game.pointerY)
      pulls = true
    // 近い影からは離れ、いなければかがり火のそばへ戻る
    val away = best >= 0 && least < 130f * 130f
    val tx = if away then sim.x - sim.foes.x(best) else Sim.FireX - sim.x
    val ty = if away then sim.y - sim.foes.y(best) else Sim.FireY + 60f - sim.y
    val want = (if tx > 24f then Set(Pilot.Right) else if tx < -24f then Set(Pilot.Left) else Set.empty[KeyCode]) ++
      (if ty > 24f then Set(Pilot.Down) else if ty < -24f then Set(Pilot.Up) else Set.empty[KeyCode])
    (held -- want).foreach(k => out += Input.KeyUp(k))
    (want -- held).foreach(k => out += Input.KeyDown(k))
    held = want
    if close >= 3 then out ++= tap(KeyCode.Space)
    if n % 1500 == 0 && !toDawn then
      out ++= calm()
      out ++= tap(KeyCode.Escape)
    // まれにでたらめに歩く向きを変える (同じ動きばかりにしない)
    if dice(97) == 0 then out ++= Vector(Input.KeyDown(Pilot.Up), Input.KeyUp(Pilot.Up))
    out.result()

object Pilot:
  private val Up    = KeyCode.char('W')
  private val Left  = KeyCode.char('A')
  private val Down  = KeyCode.char('S')
  private val Right = KeyCode.char('D')
