package solfege.text

/** 行分割のための文字の分類 (SPEC §7: 和文は文字ごと、欧文は空白ごと、禁則は最小の組)。 */
private[text] object Chars:
  /** 行の先頭に置かない文字。閉じ括弧・句読点・中点・長音・繰り返し・小書きの仮名・単位の記号。 */
  private val noStart = table(
    "’”）〕］｝〉》」』】〙〗〟｠»)]}" + "‐゠–〜～" + "！？‼⁇⁈⁉!?" + "・：；/:;" + "。．、，.," + "ヽヾゝゞ々〻" + "ー" + "…‥" +
      "ぁぃぅぇぉっゃゅょゎゕゖァィゥェォッャュョヮヵヶㇰㇱㇲㇳㇴㇵㇶㇷㇸㇹㇺㇻㇼㇽㇾㇿ" +
      "％‰℃°′″%" + "｡､｣･ｧｨｩｪｫｬｭｮｯｰﾞﾟ" + "\u3099\u309a"
  )
  /** 行の末尾に置かない文字。開き括弧。 */
  private val noEnd = table("‘“（〔［｛〈《「『【〘〖〝｟«([{｢")
  /** 同じ文字が続くとき、間で分けない文字。 */
  private val paired = table("…‥—―")

  private def table(s: String): Array[Long] =
    val t = new Array[Long](1024)
    s.foreach(c => t(c >> 6) |= 1L << (c & 63))
    t
  private def in(t: Array[Long], cp: Int): Boolean = cp < 0x10000 && (t(cp >> 6) & (1L << (cp & 63))) != 0L

  /** 改行のほかの制御文字。空白として扱う。 */
  def isControl(cp: Int): Boolean = cp < 0x20 || (cp >= 0x7f && cp < 0xa0)

  /** 行の末尾にはみ出してよい空白。 */
  def isSpace(cp: Int): Boolean =
    cp == 0x20 || cp == 0x3000 || cp == 0x200b || (cp >= 0x2000 && cp <= 0x200a && cp != 0x2007) || isControl(cp)

  /** 前の文字に付いて働き、自分では形を持たない文字 (異体字セレクタ、接合子、書字方向の指定など)。 */
  def isAttached(cp: Int): Boolean =
    cp == 0xad || (cp >= 0x200c && cp <= 0x200f) || (cp >= 0x202a && cp <= 0x202e) || (cp >= 0x2060 && cp <= 0x206f) ||
      (cp >= 0xfe00 && cp <= 0xfe0f) || cp == 0xfeff || (cp >= 0x180b && cp <= 0x180e) || (cp >= 0xe0100 && cp <= 0xe01ef)

  /** 字形に直すとき、ないものとして飛ばされる文字 (Unicode の Default_Ignorable_Code_Point のうち、HarfBuzz が飛ばすもの)。復帰も同じに扱う。 */
  def isIgnorable(cp: Int): Boolean =
    if cp < 0x300 then cp == 0xad || cp == '\r'
    else
      cp == 0x34f || cp == 0x61c || (cp >= 0x17b4 && cp <= 0x17b5) || (cp >= 0x180b && cp <= 0x180f) || (cp >= 0x200b && cp <= 0x200f) ||
      (cp >= 0x202a && cp <= 0x202e) || (cp >= 0x2060 && cp <= 0x206f) || (cp >= 0xfe00 && cp <= 0xfe0f) || cp == 0xfeff ||
      (cp >= 0xfff0 && cp <= 0xfff8) || (cp >= 0x1d173 && cp <= 0x1d17a) || (cp >= 0xe0000 && cp <= 0xe0fff)

  /** 前後で行を分けない文字 (改行しない空白など)。 */
  private def glue(cp: Int): Boolean = cp == 0xa0 || cp == 0x202f || cp == 0x2007 || cp == 0x2060 || cp == 0xfeff

  /** 文字ごとに行を分けてよい文字 (漢字・仮名・全角・ハングル・絵文字)。 */
  def isWide(cp: Int): Boolean =
    cp >= 0x1100 && (cp <= 0x115f || (cp >= 0x2e80 && cp <= 0xa4cf) || (cp >= 0xa960 && cp <= 0xa97f) || (cp >= 0xac00 && cp <= 0xd7ff) ||
      (cp >= 0xf900 && cp <= 0xfaff) || (cp >= 0xfe30 && cp <= 0xfe6f) || (cp >= 0xff00 && cp <= 0xffef) || (cp >= 0x1b000 && cp <= 0x1b2ff) ||
      (cp >= 0x1f000 && cp <= 0x1faff) || (cp >= 0x20000 && cp <= 0x3ffff))

  /** 行を分けてよいかを決めるとき、前の文字とみなさずに飛ばす文字。その付いている先の文字で決める。 */
  def isSkipped(cp: Int): Boolean = isAttached(cp) && !glue(cp)

  /** 文字 a と b の間で行を分けてよいか。a は、b より前で `isSkipped` でない最後の文字 (なければ段落の先頭の文字)。 */
  def canBreak(a: Int, b: Int): Boolean =
    if isSpace(b) || isAttached(b) || glue(a) || glue(b) || in(noStart, b) || in(noEnd, a) || (a == b && in(paired, a)) then false
    else isSpace(a) || isWide(a) || isWide(b)

  /** 位置 i から始まる文字 (検証済みの UTF-8)。 */
  def at(b: Array[Byte], i: Int): Int =
    val c = b(i) & 0xff
    if c < 0x80 then c
    else if c < 0xe0 then ((c & 0x1f) << 6) | (b(i + 1) & 0x3f)
    else if c < 0xf0 then ((c & 0x0f) << 12) | ((b(i + 1) & 0x3f) << 6) | (b(i + 2) & 0x3f)
    else ((c & 0x07) << 18) | ((b(i + 1) & 0x3f) << 12) | ((b(i + 2) & 0x3f) << 6) | (b(i + 3) & 0x3f)

  /** 位置 i から始まる文字の長さ (バイト)。 */
  def length(b: Array[Byte], i: Int): Int =
    val c = b(i) & 0xff
    if c < 0x80 then 1 else if c < 0xe0 then 2 else if c < 0xf0 then 3 else 4
