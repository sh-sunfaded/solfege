package fuda

/** 妖が自分の番にすること。何をするかは、いつも先に見えている。 */
enum Move derives CanEqual:
  case Strike(n: Int, times: Int = 1)
  case Brace(n: Int)
  /** 力をためる。 */
  case Roar(n: Int)
  /** こちらを弱らせる。その間、札のダメージが 3/4 になる。 */
  case Hex(turns: Int)

/** 妖 1 種類。moves を順にくり返す。 */
final case class Foe(name: String, hp: Int, moves: Vector[Move])

object Foes:
  import Move.*

  /** 出会う順。最後が主。 */
  val road: Vector[Foe] = Vector(
    Foe("提灯お化け", 38, Vector(Strike(7), Strike(9), Brace(6))),
    Foe("鬼火", 52, Vector(Strike(4, 3), Hex(1), Strike(12))),
    Foe("からかさ小僧", 66, Vector(Brace(10), Strike(15), Strike(7, 2))),
    Foe("化け猫", 84, Vector(Roar(2), Strike(4, 3), Strike(13), Hex(2))),
    Foe("九尾の狐", 115, Vector(Strike(2, 8), Brace(14), Roar(2), Strike(14), Hex(2)))
  )
