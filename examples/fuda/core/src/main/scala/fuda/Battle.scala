package fuda

/** 札 1 枚。uid は旅の間ずっと同じで、同じ種類の札を見分ける。card は `Cards.all` の番号。 */
final case class Held(uid: Int, card: Int) derives CanEqual

/** 戦う者の、いまの値。札師も妖も同じ。 */
final class Side(var hp: Int, val maxHp: Int):
  /** 受けるダメージを減らす。自分の番が来るとなくなる。 */
  var guard = 0
  var power = 0
  /** 弱りと隙の、残りの番の数。 */
  var weak = 0
  var open = 0
  var curse = 0

  /** ダメージを受ける。減った体力と、守りで止めた分を返す。 */
  def take(n: Int): (Int, Int) =
    val stopped = math.min(guard, n)
    val lost    = math.min(hp, n - stopped)
    guard -= stopped
    hp -= lost
    (lost, stopped)

enum Mark derives CanEqual:
  case Power, Weak, Open, Curse, Breath

/** 戦いで起きたこと。画面に数字や揺れを出すのに使う。mine は、札師の側で起きたかどうか。 */
enum Fact(val mine: Boolean) derives CanEqual:
  case Hurt(who: Boolean, lost: Int, stopped: Int) extends Fact(who)
  case Guarded(who: Boolean, n: Int) extends Fact(who)
  case Healed(n: Int) extends Fact(true)
  case Marked(who: Boolean, mark: Mark, n: Int) extends Fact(who)

/** 1 つの戦いの規則。画面も時間も知らない。
  *
  * 1 巡は `begin` (札を引く) → 好きなだけ `play` → `finish` (残りを捨てる) → `answer` (妖の番)。
  */
final class Battle(val kind: Foe, deck: Vector[Held], hp: Int, maxHp: Int, dice: Dice):
  import Battle.*

  val me  = Side(hp, maxHp)
  val foe = Side(kind.hp, kind.hp)
  var breath = 0
  var hand   = Vector.empty[Held]
  /** 山札。先頭から引く。 */
  var pile   = dice.shuffle(deck)
  /** 使った札。山札が尽きたら、混ぜて山札に戻す。 */
  var used   = Vector.empty[Held]
  private var turn = 0

  def won: Boolean  = foe.hp == 0
  def lost: Boolean = me.hp == 0
  /** 妖が次の番にすること。 */
  def next: Move = kind.moves(turn % kind.moves.size)

  /** 妖の攻めが 1 回に与えるダメージ。 */
  def threat(n: Int): Int = Damage.of(n, foe.power, foe.weak > 0, me.open > 0)
  /** 札が 1 回に与えるダメージ。 */
  def force(n: Int): Int = Damage.of(n, me.power, me.weak > 0, foe.open > 0)

  def begin(): Unit =
    me.guard = 0
    breath = Breath
    draw(HandSize)

  def playable(h: Held): Boolean = hand.contains(h) && Cards.all(h.card).cost <= breath && !won && !lost

  /** 札を使う。使えない札なら何も起きない。 */
  def play(h: Held): Vector[Fact] =
    if !playable(h) then Vector.empty
    else
      val c = Cards.all(h.card)
      breath -= c.cost
      hand = hand.filterNot(_ == h)
      if !c.once then used = used :+ h
      c.effects.toVector.flatMap(perform)

  private def perform(e: Effect): Vector[Fact] = e match
    case Effect.Hit(n, times) => Vector.fill(times)(n).flatMap(strike)
    case Effect.Mirror        => strike(me.guard)
    case Effect.Guard(n) =>
      me.guard += n
      Vector(Fact.Guarded(true, n))
    case Effect.Heal(n) =>
      val got = math.min(n, me.maxHp - me.hp)
      me.hp += got
      Vector(Fact.Healed(got))
    case Effect.Draw(n) =>
      draw(n)
      Vector.empty
    case Effect.Breath(n) =>
      breath += n
      Vector(Fact.Marked(true, Mark.Breath, n))
    case Effect.Power(n) =>
      me.power += n
      Vector(Fact.Marked(true, Mark.Power, n))
    case Effect.Weaken(turns) =>
      foe.weak += turns
      Vector(Fact.Marked(false, Mark.Weak, turns))
    case Effect.Expose(turns) =>
      foe.open += turns
      Vector(Fact.Marked(false, Mark.Open, turns))
    case Effect.Curse(n) =>
      foe.curse += n
      Vector(Fact.Marked(false, Mark.Curse, n))

  /** 倒れた相手には、続きは当たらない。 */
  private def strike(n: Int): Vector[Fact] =
    if won then Vector.empty
    else
      val (lost, stopped) = foe.take(force(n))
      Vector(Fact.Hurt(false, lost, stopped))

  private def draw(n: Int): Unit =
    var left = math.min(n, HandMax - hand.size)
    while left > 0 && (pile.nonEmpty || used.nonEmpty) do
      if pile.isEmpty then
        pile = dice.shuffle(used)
        used = Vector.empty
      hand = hand :+ pile.head
      pile = pile.tail
      left -= 1

  /** 自分の番を終える。手札は残らない。 */
  def finish(): Unit =
    used = used ++ hand
    hand = Vector.empty
    me.weak = math.max(0, me.weak - 1)

  /** 妖の番。先に祟りが効く。 */
  def answer(): Vector[Fact] =
    val cursed =
      if foe.curse == 0 then Vector.empty
      else
        val lost = math.min(foe.hp, foe.curse)
        foe.hp -= lost
        foe.curse -= 1
        Vector(Fact.Hurt(false, lost, 0))
    if won then cursed
    else
      foe.guard = 0
      val done = next match
        case Move.Strike(n, times) =>
          Vector.fill(times)(threat(n)).flatMap { d =>
            if lost then None
            else
              val (l, s) = me.take(d)
              Some(Fact.Hurt(true, l, s))
          }
        case Move.Brace(n) =>
          foe.guard += n
          Vector(Fact.Guarded(false, n))
        case Move.Roar(n) =>
          foe.power += n
          Vector(Fact.Marked(false, Mark.Power, n))
        case Move.Hex(turns) =>
          me.weak += turns
          Vector(Fact.Marked(true, Mark.Weak, turns))
      turn += 1
      foe.weak = math.max(0, foe.weak - 1)
      foe.open = math.max(0, foe.open - 1)
      cursed ++ done

object Battle:
  /** 番のはじめの気。 */
  inline val Breath   = 3
  /** 番のはじめに引く枚数。 */
  inline val HandSize = 5
  /** 手札の上限。超える分は引かない。 */
  inline val HandMax  = 8
