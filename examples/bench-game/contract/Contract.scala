package solfege.benchgame

import solfege.ir.*

/** ゲームと UI の約束。examples/i6「灯守」の約束から、題名・戦い・休む・終わりに要るものだけを残した。
  *
  * UI (wasm) とゲーム (ネイティブ) が同じこのファイルをコンパイルする。GPUI の実装 (README の「GPUI の側」) も、同じ番号と意味で書く。
  */
object Contract:
  /** いまどの場面か。決めるのはゲーム。Over と Dawn は、どちらも「終わり」の画面 (見出しだけが違う)。 */
  enum Mode derives CanEqual:
    case Title, Playing, Paused, Over, Dawn

  // ---- ゲーム → UI ----
  val mode = NumTopic(0, 1)

  /** 守り手と夜のようす。 */
  val status = NumTopic(1, Status.Size)
  object Status:
    inline val Hp    = 0
    inline val MaxHp = 1
    /** かがり火の勢い (0〜100)。 */
    inline val Fire  = 2
    inline val Score = 3
    /** 夜明けまでの秒数。 */
    inline val Left  = 4
    /** 「はらい火」のたまり具合 (0〜100)。 */
    inline val Flare = 5
    inline val Slain = 6
    inline val Size  = 7

  /** 影の頭の上の札。1 枠 4 語: 名前の番号 (0 なら空き)、x、y (画面の論理ピクセル)、体力 (0〜100)。 */
  val tags = NumTopic(2, Tags * 4)
  inline val Tags = 24
  /** 名札の名前。番号 0 は空き。 */
  val Names: Vector[String] = Vector("", "影", "大きな影", "速い影")

  /** 当たった所に出る数字。1 枠 4 語: 数 (0 なら空き、負なら守り手が受けたもの)、x、y、濃さ (0〜100)。 */
  val hits = NumTopic(3, Hits * 4)
  inline val Hits = 12

  /** 左下のお知らせ。新しいものが後ろ。 */
  final case class Message(id: Int, text: Utf8Text) derives StateCodec, CanEqual
  val notices = Topic[Vector[Message]](4, Vector.empty)

  // ---- UI → ゲーム ----
  val start   = AppEvent[Unit](0x1000)
  val resume  = AppEvent[Unit](0x1001)
  val toTitle = AppEvent[Unit](0x1002)
  val quit    = AppEvent[Unit](0x1003)
  val flare   = AppEvent[Unit](0x1004)
