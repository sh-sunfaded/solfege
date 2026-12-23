package solfege.i6

import solfege.game.Input
import solfege.ir.*

import Contract.*

/** 自動で遊ぶ人。遊んでいる間はいちばん近い影をねらって投げ続け、ほかの画面はキーボードだけで操作する。
  *
  * 同じ種なら、同じゲームに同じ入力を返す。
  */
final class Pilot(game: Game, seed: Int = 1):
  private var rng   = seed
  private var n     = 0
  private var held  = Set.empty[KeyCode]
  private var pulls = false
  private var night = game.sim
  private var weary = false
  /** 休んだり、人のそばへ話しに行ったりもする。ときどき、途中で戦うのをやめて力尽きる夜もある。 */
  var wanders = true

  private def dice(k: Int): Int =
    rng = rng * 1103515245 + 12345
    ((rng >>> 8) & 0x7fffff) % k
  private def tap(k: KeyCode): Vector[Input] = Vector(Input.KeyDown(k), Input.KeyUp(k))

  /** このフレームの入力。 */
  def next(): Vector[Input] =
    n += 1
    if game.mode == Mode.Playing then fight()
    else
      held = Set.empty
      pulls = false
      // 人が読んで選ぶくらいの間をあける
      if n % 12 != 0 then Vector.empty
      else
        dice(8) match
          case 0 | 1 | 2 => tap(KeyCode.Tab)
          case 3         => tap(KeyCode.Right)
          case 4         => tap(KeyCode.Down)
          case 5         => if game.mode == Mode.Title then tap(KeyCode.Tab) else tap(KeyCode.Escape)
          case _         => tap(KeyCode.Enter)

  private def fight(): Vector[Input] =
    val sim = game.sim
    val out = Vector.newBuilder[Input]
    if sim ne night then
      night = sim
      weary = wanders && dice(3) == 0
    if weary && sim.steps > 600 then return drop()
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
    // 1800 フレームに 1 度は、誰かのそばへ行く
    val visit = if wanders && n % 1800 < 240 then Some(Story.people(n / 1800 % Story.people.length)) else None
    val (goalX, goalY) = visit.fold((Sim.FireX, Sim.FireY + 60f))(p => (p.x, p.y + 30f))
    val tx = if away && visit.isEmpty then sim.x - sim.foes.x(best) else goalX - sim.x
    val ty = if away && visit.isEmpty then sim.y - sim.foes.y(best) else goalY - sim.y
    val want = (if tx > 24f then Set(Pilot.Right) else if tx < -24f then Set(Pilot.Left) else Set.empty[KeyCode]) ++
      (if ty > 24f then Set(Pilot.Down) else if ty < -24f then Set(Pilot.Up) else Set.empty[KeyCode])
    (held -- want).foreach(k => out += Input.KeyUp(k))
    (want -- held).foreach(k => out += Input.KeyDown(k))
    held = want
    if close >= 3 then out ++= tap(KeyCode.Space)
    if sim.hp < 45 then out ++= tap(KeyCode.char('1'))
    if wanders then
      if n % 1800 == 239 then out ++= tap(KeyCode.char('E'))
      if n % 1500 == 0 then out ++= tap(KeyCode.Escape)
    out.result()

  /** 何もかも手放す。 */
  private def drop(): Vector[Input] =
    val out = held.toVector.map(Input.KeyUp(_)) ++ (if pulls then Vector(Input.Up(game.pointerX, game.pointerY)) else Vector.empty)
    held = Set.empty
    pulls = false
    out

object Pilot:
  private val Up    = KeyCode.char('W')
  private val Left  = KeyCode.char('A')
  private val Down  = KeyCode.char('S')
  private val Right = KeyCode.char('D')
