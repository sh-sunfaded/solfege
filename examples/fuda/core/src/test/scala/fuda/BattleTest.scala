package fuda

import munit.FunSuite

class BattleTest extends FunSuite:
  private def held(cards: Int*): Vector[Held] = cards.toVector.zipWithIndex.map((c, i) => Held(i, c))
  private def fight(foe: Foe, cards: Int*): Battle =
    val b = Battle(foe, held(cards*), 60, 60, Dice(1))
    b.begin()
    b
  private def use(b: Battle, card: Int): Vector[Fact] = b.play(b.hand.find(_.card == card).get)
  private def id(glyph: String): Int = Cards.all.indexWhere(_.glyph == glyph)
  private val post = Foe("杭", 100, Vector(Move.Strike(10)))

  test("札は気を払って使い、使った札は捨て札へ行く") {
    val b = fight(post, id("火"), id("火"), id("雷"), id("結"), id("結"))
    assertEquals(use(b, id("火")), Vector(Fact.Hurt(false, 6, 0)))
    assertEquals((b.breath, b.foe.hp, b.hand.size, b.used.size), (2, 94, 4, 1))
    use(b, id("雷")): Unit
    assertEquals((b.breath, b.foe.hp), (0, 78))
    assertEquals(use(b, id("火")), Vector.empty, "気が足りない札は使えない")
  }

  test("守りはダメージを先に受け、次の自分の番になくなる") {
    val b = fight(post, id("結"), id("結"), id("火"), id("火"), id("火"))
    use(b, id("結")): Unit
    b.finish()
    assertEquals(b.answer(), Vector(Fact.Hurt(true, 5, 5)))
    assertEquals((b.me.hp, b.me.guard), (55, 0))
    b.begin()
    use(b, id("結")): Unit
    use(b, id("結")): Unit
    b.begin()
    assertEquals(b.me.guard, 0)
  }

  test("隙は 1.5 倍、弱りは 3/4、力は 1 回ごとに足す。端数は切り捨てる") {
    assertEquals(Damage.of(5, 0, weak = false, open = true), 7)
    assertEquals(Damage.of(5, 0, weak = true, open = false), 3)
    assertEquals(Damage.of(3, 2, weak = true, open = true), 4)
    val b = fight(post, id("灯"), id("連"), id("縛"), id("結"), id("結"))
    use(b, id("灯")): Unit
    use(b, id("縛")): Unit // 4 + 2。隙はこの札の後から効く
    assertEquals(b.foe.hp, 94)
    assertEquals(use(b, id("連")), Vector.fill(3)(Fact.Hurt(false, 7, 0)))
  }

  test("隙は、次の自分の番まで続く") {
    val b = fight(post, id("縛"), id("火"), id("火"), id("火"), id("火"))
    use(b, id("縛")): Unit
    b.finish()
    b.answer(): Unit
    b.begin()
    assertEquals(use(b, id("火")), Vector(Fact.Hurt(false, 9, 0)))
    b.finish()
    b.answer(): Unit
    b.begin()
    assertEquals(use(b, id("火")), Vector(Fact.Hurt(false, 6, 0)))
  }

  test("祟りは妖の番のはじめに効き、守りでは防げず、1 ずつ弱まる") {
    val b = fight(Foe("岩", 9, Vector(Move.Brace(20))), id("呪"), id("呪"), id("結"), id("結"), id("結"))
    use(b, id("呪")): Unit
    b.finish()
    assertEquals(b.answer(), Vector(Fact.Hurt(false, 5, 0), Fact.Guarded(false, 20)))
    b.begin()
    b.finish()
    assertEquals(b.answer(), Vector(Fact.Hurt(false, 4, 0)), "倒れたら、その番の手は出ない")
    assert(b.won)
  }

  test("使い切りの札は戻らず、山札が尽きたら捨て札を混ぜて引く") {
    val b = fight(post, id("気"), id("火"), id("火"), id("結"), id("結"), id("風"))
    if b.hand.exists(_.card == id("気")) then use(b, id("気")): Unit
    val once = held(id("気")).head
    for _ <- 1 to 4 do
      b.finish()
      b.answer(): Unit
      b.begin()
      assertEquals(b.hand.size, 5)
      b.hand.find(_.card == id("気")).foreach(b.play(_): Unit)
    assert(!(b.hand ++ b.pile ++ b.used).contains(once))
  }

  test("手札は上限まで。引ききれない分は山札に残る") {
    val b = fight(post, Seq.fill(12)(id("月"))*)
    use(b, id("月")): Unit
    use(b, id("月")): Unit
    use(b, id("月")): Unit
    assertEquals((b.hand.size, b.pile.size, b.used.size), (8, 1, 3))
  }

  test("旅は同じ種なら同じ。褒美を取ると札が増え、休むと体力が戻る") {
    val a = Journey(7)
    val b = Journey(7)
    assertEquals(a.battle.pile, b.battle.pile)
    a.battle.me.hp = 30
    a.win()
    assertEquals(a.offer.distinct.size, 3)
    val got = a.offer(1)
    a.choose(1)
    assertEquals((a.stage, a.hp, a.deck.last), (1, 30, Held(10, got)))
    a.win()
    a.choose(-1)
    assertEquals((a.stage, a.hp, a.deck.size), (2, 45, 11))
  }

  test("難しさ: 自動の役が、4 回に 1 回から 2 回に 1 回の旅で勝つ") {
    val ends = (1 to 2000).map { seed =>
      val j = Journey(seed)
      var over = false
      while !over do
        val b = j.battle
        while !b.won && !b.lost do
          b.begin()
          var h = Bot.pick(b)
          while h.nonEmpty do
            h.foreach(b.play(_): Unit)
            h = Bot.pick(b)
          if !b.won then
            b.finish()
            b.answer(): Unit
        over = b.lost || j.last
        if !over then
          j.win()
          j.choose(Bot.choose(j))
      (j.stage, j.battle.won)
    }
    val wins = ends.count(_._2)
    println(s"勝ち $wins / ${ends.size}、倒れた所 ${(0 to 4).map(s => ends.count(e => e._1 == s && !e._2)).mkString(" ")}")
    assert(wins >= ends.size / 4 && wins <= ends.size / 2, s"$wins / ${ends.size}")
  }
