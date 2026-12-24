package fuda

/** 一夜の旅。戦いと戦いの間に残るもの (体力と札) を持つ。
  * @param road 出会う順の妖
  */
final class Journey(seed: Long, road: Vector[Foe] = Foes.road):
  import Journey.*

  private val dice = Dice(seed)
  var hp   = MaxHp
  var deck = Cards.starter.zipWithIndex.map((card, uid) => Held(uid, card))
  /** 何番目の妖か。0 から。 */
  var stage  = 0
  var battle = meet()
  /** 褒美の候補。戦いに勝つと並ぶ。 */
  var offer  = Vector.empty[Int]

  private def meet(): Battle = Battle(road(stage), deck, hp, MaxHp, dice)

  def last: Boolean = stage == road.size - 1

  /** 戦いに勝った後に呼ぶ。最後の妖でなければ、褒美が並ぶ。 */
  def win(): Unit =
    hp = battle.me.hp
    if !last then offer = dice.shuffle(Cards.rewards).take(3)

  /** 褒美を 1 つ選んで、次の妖へ進む。候補にない番号なら、札は取らずに休む。 */
  def choose(i: Int): Unit = if offer.nonEmpty then
    offer.lift(i) match
      case Some(card) => deck = deck :+ Held(deck.size, card)
      case None       => hp = math.min(MaxHp, hp + Rest)
    offer = Vector.empty
    stage += 1
    battle = meet()

object Journey:
  inline val MaxHp = 60
  /** 札を取らずに休むと戻る体力。 */
  inline val Rest  = 15
