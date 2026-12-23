package solfege.i6

import solfege.ir.*

/** ゲームと UI の約束。
  *
  * UI (wasm) とゲーム (ネイティブ) が同じこのファイルをコンパイルするので、番号や型は食い違わない。
  */
object Contract:
  /** いまどの場面か。決めるのはゲーム。 */
  enum Mode derives CanEqual:
    case Title, Playing, Talking, Paused, Over, Dawn

  // ---- ゲーム → UI ----
  /** `Mode` の番号。 */
  val mode = NumTopic(0, 1)

  /** 守り手と夜のようす。 */
  val status = NumTopic(1, Status.Size)
  object Status:
    inline val Hp      = 0
    inline val MaxHp   = 1
    /** かがり火の勢い (0〜100)。 */
    inline val Fire    = 2
    inline val Score   = 3
    /** 夜明けまでの秒数。 */
    inline val Left    = 4
    inline val Potions = 5
    /** 「はらい火」のたまり具合 (0〜100)。 */
    inline val Flare   = 6
    inline val Slain   = 7
    /** 話しかけられる近さにいる人の、名前の番号。いなければ 0。 */
    inline val Near    = 8
    inline val Size    = 9

  /** 頭の上の札。1 枠 4 語: 名前の番号 (0 なら空き)、x、y (画面の論理ピクセル)、体力 (0〜100)。 */
  val tags = NumTopic(2, Tags * 4)
  inline val Tags = 26
  /** 名札の名前。番号 0 は空き。 */
  val Names: Vector[String] = Vector("", "影", "大きな影", "速い影", "薬師ヨモギ", "旅人レオン")

  /** 当たった所に出る数字。1 枠 4 語: 数 (0 なら空き、負なら守り手が受けたもの)、x、y、濃さ (0〜100)。 */
  val hits = NumTopic(3, Hits * 4)
  inline val Hits = 12

  /** 設定。値はゲームが持つ。 */
  val options = NumTopic(4, Options.Size)
  object Options:
    /** 明るさ (50〜150)。 */
    inline val Light   = 0
    /** 影の多さ (1〜3)。 */
    inline val Crowd   = 1
    /** 当たったときに画面を揺らすか。 */
    inline val Shake   = 2
    /** 当たった数字を出すか。 */
    inline val Numbers = 3
    inline val Size    = 4

  /** 左下のお知らせ。新しいものが後ろ。 */
  final case class Message(id: Int, text: Utf8Text) derives StateCodec, CanEqual
  val notices = Topic[Vector[Message]](5, Vector.empty)

  /** 話している相手と、いまのページ。台本はゲームが持つ。答えがなければ、次へ進むだけ。 */
  final case class Talk(name: String, body: Utf8Text, answers: Vector[String]) derives StateCodec
  val talk = Topic[Talk](6, Talk("", Utf8Text.of(""), Vector.empty))

  // ---- UI → ゲーム ----
  val start     = AppEvent[Unit](0x1000)
  val resume    = AppEvent[Unit](0x1001)
  val toTitle   = AppEvent[Unit](0x1002)
  val quit      = AppEvent[Unit](0x1003)
  val potion    = AppEvent[Unit](0x1004)
  val flare     = AppEvent[Unit](0x1005)
  /** 話の答えの番号。答えのないページなら 0。 */
  val answer    = AppEvent[Int](0x1006)
  /** (`Options` の番号, 新しい値)。 */
  val setOption = AppEvent[(Int, Int)](0x1007)
