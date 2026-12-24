package fuda

/** 札の効き目。戦いの規則も、札に書く説明も、この値から作る。 */
enum Effect derives CanEqual:
  /** 妖に n のダメージを times 回。 */
  case Hit(n: Int, times: Int = 1)
  /** いまの守りと同じだけのダメージ。 */
  case Mirror
  /** 守り。次の自分の番が来るまで、受けるダメージを減らす。 */
  case Guard(n: Int)
  case Heal(n: Int)
  /** 山札から引く。 */
  case Draw(n: Int)
  /** 気。札を使うのに要る。 */
  case Breath(n: Int)
  /** 力。この戦いの間、与えるダメージが 1 回につき n 増える。 */
  case Power(n: Int)
  /** 弱り。その間、妖の与えるダメージが 3/4 になる。 */
  case Weaken(turns: Int)
  /** 隙。その間、妖の受けるダメージが 1.5 倍になる。 */
  case Expose(turns: Int)
  /** 祟り。妖の番のはじめに、残りの数だけ体力を減らし、1 ずつ弱まる。守りでは防げない。 */
  case Curse(n: Int)

/** 札の種類。色を分けるのに使う。 */
enum Suit derives CanEqual:
  case Attack, Ward, Rite

/** 札 1 種類。
  * @param glyph 札に大きく書く 1 字
  * @param once  使い切り。使うと、その戦いの間は戻ってこない
  */
final case class Card(glyph: String, name: String, cost: Int, suit: Suit, once: Boolean, effects: List[Effect])

object Cards:
  import Effect.*
  import Suit.*

  /** すべての札。並びの番号で呼ぶ。 */
  val all: Vector[Card] = Vector(
    Card("火", "火の札", 1, Attack, false, List(Hit(6))),
    Card("結", "結界の札", 1, Ward, false, List(Guard(5))),
    Card("縛", "縛りの札", 1, Attack, false, List(Hit(4), Expose(2))),
    Card("風", "風の札", 0, Attack, false, List(Hit(3), Draw(1))),
    // ここから下は、旅の途中で手に入る
    Card("雷", "雷の札", 2, Attack, false, List(Hit(16))),
    Card("連", "連ね札", 1, Attack, false, List(Hit(3, 3))),
    Card("鏡", "鏡の札", 1, Attack, false, List(Mirror)),
    Card("祓", "大祓い", 3, Attack, false, List(Hit(30))),
    Card("山", "山の札", 2, Ward, false, List(Guard(14))),
    Card("水", "清めの札", 1, Ward, true, List(Guard(4), Heal(6))),
    Card("鎮", "鎮めの札", 1, Ward, false, List(Guard(4), Weaken(2))),
    Card("月", "月の札", 1, Ward, false, List(Guard(3), Draw(2))),
    Card("呪", "呪いの札", 1, Rite, false, List(Curse(5))),
    Card("灯", "灯の札", 1, Rite, true, List(Power(2))),
    Card("気", "気合の札", 0, Rite, true, List(Breath(2))),
    Card("舞", "神楽の札", 1, Rite, true, List(Draw(3), Expose(1)))
  )

  /** 旅のはじめに持っている札。 */
  val starter: Vector[Int] = Vector(0, 0, 0, 0, 1, 1, 1, 1, 2, 3)
  /** 褒美に出る札。 */
  val rewards: Vector[Int] = (4 until all.size).toVector

/** ダメージの計算。戦いでも、手札に書く数字でも、同じものを使う。 */
object Damage:
  def of(n: Int, power: Int, weak: Boolean, open: Boolean): Int =
    val base = math.max(0, n + power)
    val cut  = if weak then base * 3 / 4 else base
    if open then cut * 3 / 2 else cut
