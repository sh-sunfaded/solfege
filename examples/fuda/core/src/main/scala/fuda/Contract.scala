package fuda

import solfege.ir.*

/** ゲームと UI の約束。
  *
  * UI (wasm) とゲーム (ネイティブ) が同じこのファイルをコンパイルするので、番号や型は食い違わない。
  */
object Contract:
  /** 場面。決めるのはゲーム。 */
  enum Scene derives CanEqual:
    case Title, Battle, Reward, Fallen, Dawn

  /** 戦いの進み具合。札を使えるのは `Mine` の間だけ。 */
  enum Phase derives CanEqual:
    case Meet, Mine, Theirs, Won, Lost

  // ---- ゲーム → UI ----
  /** 数で表せるもの。毎フレーム渡しても、割り当ては起きない。 */
  val table = NumTopic(0, Table.Size)
  object Table:
    /** `Scene` の番号。 */
    inline val Scene    = 0
    /** 何番目の妖か。0 から。 */
    inline val Stage    = 1
    /** `Phase` の番号。 */
    inline val Phase    = 2
    inline val Breath   = 3
    inline val MyHp     = 4
    inline val MyGuard  = 5
    inline val MyPower  = 6
    inline val MyWeak   = 7
    inline val FoeHp    = 8
    inline val FoeGuard = 9
    inline val FoePower = 10
    inline val FoeWeak  = 11
    inline val FoeOpen  = 12
    inline val FoeCurse = 13
    /** 妖の次の手。`Foe.moves` の番号。 */
    inline val Next     = 14
    /** その手が攻めなら、1 回のダメージ (力や弱りを入れた値)。 */
    inline val Threat   = 15
    /** 打たれた勢い (0〜100)。画面を揺らすのに使う。 */
    inline val FoeJolt  = 16
    inline val MyJolt   = 17
    /** 妖の濃さ (0〜100)。現れるときと、はらったときに変わる。 */
    inline val FoeShown = 18
    /** この旅で使った番の数。 */
    inline val Turns    = 19
    /** ひと休みしている間は 1。 */
    inline val Paused   = 20
    inline val Size     = 21

  /** 手札 1 枚。uid は旅の間変わらない。place は手札での位置で、負ならば手を離れた先 (`Away`)。 */
  final case class Slip(uid: Int, card: Int, place: Int) derives StateCodec, CanEqual
  object Away:
    /** 妖へ飛ぶ・自分に効く・捨て札へ行く。 */
    inline val ToFoe  = -1
    inline val ToMe   = -2
    inline val ToUsed = -3
  val hand = Topic[Vector[Slip]](1, Vector.empty)

  /** 飛び出す数字や言葉。 */
  final case class Pop(id: Int, mine: Boolean, nth: Int, kind: Int, n: Int) derives StateCodec, CanEqual
  object Pop:
    inline val Hurt    = 0
    inline val Blocked = 1
    inline val Guard   = 2
    inline val Heal    = 3
    /** ここから先は `Mark` の番号を足す。 */
    inline val Marks   = 4
  val pops = Topic[Vector[Pop]](2, Vector.empty)

  /** 札の置き場 (`Cards.all` の番号)。山札は、引く順が分からないように並べ替えて渡す。 */
  final case class Piles(pile: Vector[Int], used: Vector[Int], deck: Vector[Int]) derives StateCodec, CanEqual
  val piles = Topic[Piles](3, Piles(Vector.empty, Vector.empty, Vector.empty))

  /** 褒美の候補 (`Cards.all` の番号)。 */
  val offer = Topic[Vector[Int]](4, Vector.empty)

  // ---- UI → ゲーム ----
  val start   = AppEvent[Unit](0x1000)
  val toTitle = AppEvent[Unit](0x1001)
  val quit    = AppEvent[Unit](0x1002)
  /** 札を使う (uid)。 */
  val play    = AppEvent[Int](0x1003)
  val endTurn = AppEvent[Unit](0x1004)
  /** 褒美を選ぶ (`offer` の位置)。-1 なら、札を取らずに休む。 */
  val choose  = AppEvent[Int](0x1005)
  /** ひと休みする・続ける。 */
  val pause   = AppEvent[Boolean](0x1006)
