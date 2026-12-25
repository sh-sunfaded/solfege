package solfege.benchgame

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import scala.collection.mutable.ArrayBuffer

import solfege.game.Input
import solfege.ir.*

/** 入力の台本。1 行に 1 つの入力: `フレーム番号 種類 [引数]`。番号は 1 から (フォントの用意ができて、数え始めたフレームが 1)。
  *
  * 種類は `move x y`・`down x y`・`up x y` (左ボタン、論理ピクセルの整数)・`key 名前`・`keyup 名前`。名前は W A S D Space Escape。
  * GPUI の側も同じ書式を読む。`#` で始まる行は注記。
  */
object Script:
  final case class Event(frame: Int, kind: String, a: String, b: String = ""):
    def line: String = if b.isEmpty then s"$frame $kind $a" else s"$frame $kind $a $b"

  val Keys: Map[String, KeyCode] = Map(
    "W" -> KeyCode.char('W'), "A" -> KeyCode.char('A'), "S" -> KeyCode.char('S'), "D" -> KeyCode.char('D'),
    "Space" -> KeyCode.Space, "Escape" -> KeyCode.Escape
  )
  def keyName(k: KeyCode): String = Keys.collectFirst { case (n, c) if c == k => n }.getOrElse(throw IllegalArgumentException(s"台本に書けないキー $k"))

  def read(path: String): Vector[Event] =
    String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8).linesIterator
      .map(_.trim).filter(l => l.nonEmpty && !l.startsWith("#"))
      .map { l =>
        l.split(' ') match
          case Array(f, k, a)    => Event(f.toInt, k, a)
          case Array(f, k, a, b) => Event(f.toInt, k, a, b)
          case _                 => throw IllegalArgumentException(s"台本の行が読めません: $l")
      }
      .toVector

  def write(path: String, comment: String, events: Iterable[Event]): Unit =
    val text = (s"# $comment" +: events.map(_.line).toVector).mkString("", "\n", "\n")
    Files.write(Paths.get(path), text.getBytes(StandardCharsets.UTF_8)): Unit

  /** 台本の 1 行を、ゲームに渡す入力にする。 */
  def input(e: Event): Input = e.kind match
    case "move"  => Input.Move(e.a.toFloat, e.b.toFloat)
    case "down"  => Input.Down(e.a.toFloat, e.b.toFloat)
    case "up"    => Input.Up(e.a.toFloat, e.b.toFloat)
    case "key"   => Input.KeyDown(Keys(e.a))
    case "keyup" => Input.KeyUp(Keys(e.a))
    case other   => throw IllegalArgumentException(s"台本の種類が違います: $other")

  /** 入力を台本の行にする (記録するとき)。座標は整数に丸める。 */
  def event(frame: Int, i: Input): Option[Event] =
    def r(v: Float): String = math.round(v).toString
    i match
      case Input.Move(x, y, _)                       => Some(Event(frame, "move", r(x), r(y)))
      case Input.Down(x, y, PointerInfo.ButtonLeft, _) => Some(Event(frame, "down", r(x), r(y)))
      case Input.Up(x, y, PointerInfo.ButtonLeft, _)   => Some(Event(frame, "up", r(x), r(y)))
      case Input.KeyDown(k, false, _)                => Some(Event(frame, "key", keyName(k)))
      case Input.KeyUp(k, _)                         => Some(Event(frame, "keyup", keyName(k)))
      case _                                         => None

  /** フレームごとにまとめる。 */
  def byFrame(all: Vector[Event]): Map[Int, Vector[Event]] = all.groupBy(_.frame)

/** 記録するときに、台本を溜めておく所。 */
final class Recorder:
  val events = ArrayBuffer.empty[Script.Event]
  def add(frame: Int, i: Input): Unit = Script.event(frame, i).foreach(events += _)
