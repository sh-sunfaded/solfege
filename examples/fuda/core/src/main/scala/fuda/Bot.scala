package fuda

/** 自動で遊ぶ役。強くはないが、筋の通った手を選ぶ。見せるため (`--auto`) と、難しさを確かめる試験に使う。 */
object Bot:
  import Effect.*

  /** 次に使う札。なければ番を終える。 */
  def pick(b: Battle): Option[Held] =
    b.hand.filter(b.playable).map(h => (h, worth(b, Cards.all(h.card)))).filter(_._2 > 0).maxByOption(_._2).map(_._1)

  /** 1 つの気あたりの、いまの値打ち。 */
  private def worth(b: Battle, c: Card): Double =
    val coming = b.next match
      case Move.Strike(n, times) => b.threat(n) * times
      case _                     => 0
    val unsafe = math.max(0, coming - b.me.guard)
    def hit(n: Int): Double =
      val d = math.max(0, math.min(b.foe.hp, b.force(n) - b.foe.guard))
      if d >= b.foe.hp then 100 else d
    val total = c.effects.map {
      case Hit(n, times) => hit(n * times + b.me.power * (times - 1))
      case Mirror        => hit(b.me.guard)
      // 来ると分かっている分までは、攻めるより少し大事にする
      case Guard(n)      => math.min(n, unsafe) * 1.3
      case Heal(n)       => math.min(n, b.me.maxHp - b.me.hp) * 0.8
      case Draw(n)       => if b.breath > c.cost then n * 3.0 else 0
      case Breath(n)     => n * 3.0
      case Power(n)      => if b.foe.hp > 30 then n * 7.0 else 0
      case Weaken(turns) => if b.foe.weak > 0 then 0 else coming * 0.25 + turns
      case Expose(turns) => if b.foe.open > 0 then 0 else turns * 3.0
      case Curse(n)      => if b.foe.hp > n * 2 then n * 2.4 else n * 0.5
    }.sum
    total / math.max(0.7, c.cost)

  /** 褒美の選び方。-1 なら休む。 */
  def choose(j: Journey): Int =
    if j.hp < Journey.MaxHp * 2 / 5 then -1
    else j.offer.indices.maxBy(i => Liking.indexOf(j.offer(i)))

  /** 後ろにあるものほど好む (`Cards.all` の番号)。 */
  private val Liking = Vector(6, 15, 14, 9, 13, 11, 7, 10, 8, 12, 5, 4)
