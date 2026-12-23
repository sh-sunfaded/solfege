package solfege.text

import solfege.ir.{TextAlign, TextOverflow, TextWrap}

/** 文字列の組み方。長さは px。 */
final case class TextStyle(
    font: Int = 0,
    size: Float = 16f,
    /** 行の高さ。0 はフォントの標準。 */
    lineHeight: Float = 0f,
    align: TextAlign = TextAlign.Start,
    wrap: TextWrap = TextWrap.Wrap,
    /** 行数の上限。0 は制限なし。 */
    maxLines: Int = 0,
    overflow: TextOverflow = TextOverflow.Clip,
    letterSpacing: Float = 0f
)

/** 1 行。first から until の手前までが、`TextBlock` の中での字形の位置。 */
private[text] final class TextLine(val first: Int, val until: Int, val width: Float, val baseline: Int):
  // ---- 字形の絵を引いた結果。`GlyphStore` の中身が変わったら引き直す ----
  var evictions = -1
  var arrivals  = -1
  /** よりよい絵を待っている字があるか。 */
  var waiting = false
  /** 使っている板 (ビットの和)。 */
  var pages = 0
  // 絵の範囲。行の左端とベースラインから、右と下が正
  var x0 = 0f
  var y0 = 0f
  var x1 = 0f
  var y1 = 0f

/** ある幅に組んだ文字列。字形の位置は行の左端から。 */
private[text] final class TextBlock(
    val style: TextStyle,
    val lines: Array[TextLine],
    /** 字形の番号とフォント (`Shaped.glyph` / `Shaped.font`)。「…」を足していなければ `Shaped` と同じ配列を指す。 */
    val codes: Array[Int],
    val xs: Array[Float],
    /** ベースラインから上へのずれ (px)。1 つもずれていなければ空。 */
    val rises: Array[Int],
    /** 必要な幅。この幅に組み直しても結果は変わらない。 */
    val width: Float,
    val height: Float,
    /** この幅より広く組むと、行の分け方が変わるかもしれない。 */
    val widest: Float,
    /** 組んだときの幅の制限。 */
    val limit: Float
):
  /** 字形ごとの絵。`TextLine.evictions` などが今の値と合う行だけ、正しいものが入っている。 */
  val cells: Array[Cell] = new Array[Cell](codes.length)
  def rise(g: Int): Int = if rises.length == 0 then 0 else rises(g)
  /** 幅 w で組み直しても同じ結果になるか。 */
  def fits(w: Float): Boolean = w == limit || (w >= width - Typesetter.Slack && w <= widest)

/** 行に分けて、字形の位置を決める (SPEC §7)。行分割は貪欲法、禁則は次の行へ送る追い出しだけ。 */
private[text] final class Typesetter:
  import Typesetter.*
  // 行ごとの、`Shaped` の中での字形の範囲 (末尾の空白は除く)・幅・「…」を付けるか
  private var from   = new Array[Int](16)
  private var until  = new Array[Int](16)
  private var widths = new Array[Float](16)
  private var dotted = new Array[Boolean](16)
  private var n      = 0
  private var broken = false // 幅のせいで行を分けたか、切り詰めたか
  private var need   = 0f    // 必要な幅
  // 仕上げの途中の値
  private var codes = Typesetter.flat
  private var xs    = new Array[Float](0)
  private var rises = Typesetter.flat
  private var at    = 0
  private var pen   = 0f

  /** limit は幅の制限 (px)、dots は「…」を字形に直したもの。 */
  def compose(s: Shaped, style: TextStyle, m: FontMetrics, limit: Float, dots: Shaped): TextBlock =
    n = 0
    broken = false
    need = 0f
    val max  = if style.maxLines > 0 then style.maxLines else Int.MaxValue
    val wrap = if style.wrap == TextWrap.Wrap then limit else Float.PositiveInfinity
    var p    = 0
    var g    = 0
    var rest = false // 行数の上限で入りきらなかったか
    while p < s.ends.length && !rest do
      rest = n == max || !paragraph(s, g, s.ends(p), style, wrap, max)
      g = s.ends(p)
      p += 1
    if style.overflow == TextOverflow.Ellipsis then
      if rest then
        // 折り返すときは、削る前の幅がないと最後の行の区切りが変わる
        if style.wrap == TextWrap.Wrap then need = widths(n - 1)
        trim(s, n - 1, style, limit, dots)
      if style.wrap == TextWrap.NoWrap then
        var l = 0
        while l < n do
          if widths(l) > limit + Slack then trim(s, l, style, limit, dots)
          l += 1
    place(s, style, m, limit, dots)

  /** 段落 [g0, g1) を行に分ける。行数の上限に届いて途中で終わったら false。 */
  private def paragraph(s: Shaped, g0: Int, g1: Int, style: TextStyle, limit: Float, max: Int): Boolean =
    var start  = g0  // 行の先頭
    var pen    = 0f  // 次の字の位置
    var ink    = 0f  // 末尾の空白と字間を除いた幅
    var end    = g0  // その終わり
    var br     = -1  // 行を分けてよい、いちばん後ろの位置
    var brInk  = 0f
    var brEnd  = g0
    var i      = g0
    var fits   = true
    while i < g1 && fits do
      val f = s.codes(i)
      val j = next(s, i, g1)
      val w = advance(s, i, j) * style.size
      if (f & Shaped.Break) != 0 && i > start then
        br = i
        brInk = ink
        brEnd = end
      if (f & Shaped.Space) == 0 && i > start && pen + w > limit + Slack then
        broken = true
        if br > start then
          add(start, brEnd, brInk)
          i = br
        else add(start, end, ink) // 分けてよい所がないので、入るところまでで切る
        start = i
        pen = 0f
        ink = 0f
        end = i
        br = -1
        fits = n < max
      else
        pen += w
        if (f & Shaped.Space) == 0 then
          ink = pen
          end = j
        pen += style.letterSpacing
        i = j
    if fits then add(start, end, ink)
    fits

  /** 行 l を、後ろに「…」を付けて limit に収まるところまで削る。 */
  private def trim(s: Shaped, l: Int, style: TextStyle, limit: Float, dots: Shaped): Unit =
    val tail = advance(dots, 0, dots.count) * style.size
    val end  = until(l)
    var pen  = 0f
    var ink  = 0f
    var last = from(l)
    var i    = from(l)
    var fits = true
    while i < end && fits do
      val j = next(s, i, end)
      pen += advance(s, i, j) * style.size
      if (s.codes(i) & Shaped.Space) == 0 then
        if pen + style.letterSpacing + tail > limit + Slack then
          fits = false
          broken = true
        else
          ink = pen
          last = j
      pen += style.letterSpacing
      i = j
    until(l) = last
    widths(l) = if last > from(l) then ink + style.letterSpacing + tail else tail
    dotted(l) = true

  private def add(a: Int, b: Int, w: Float): Unit =
    if n == from.length then
      from = java.util.Arrays.copyOf(from, n * 2)
      until = java.util.Arrays.copyOf(until, n * 2)
      widths = java.util.Arrays.copyOf(widths, n * 2)
      dotted = java.util.Arrays.copyOf(dotted, n * 2)
    from(n) = a
    until(n) = b
    widths(n) = math.max(0f, w)
    dotted(n) = false
    n += 1

  /** 字形の位置を決めて仕上げる。ベースラインと行の上下は整数の px に載せる (横線がにじまないように)。 */
  private def place(s: Shaped, style: TextStyle, m: FontMetrics, limit: Float, dots: Shaped): TextBlock =
    val ascent  = rounded(m.ascent * style.size)
    val descent = rounded(m.descent * style.size)
    val height  = if style.lineHeight > 0f then style.lineHeight else (ascent + descent + rounded(m.gap * style.size)).toFloat
    var extra   = 0
    var l       = 0
    while l < n do
      if dotted(l) then extra += dots.count
      l += 1
    // 「…」を足さなければ、字形の並びは `Shaped` のものをそのまま使える
    codes = if extra == 0 then s.codes else new Array[Int](s.count + extra)
    xs = new Array[Float](codes.length)
    rises = if s.shifts.length + dots.shifts.length == 0 then Typesetter.flat else new Array[Int](codes.length)
    at = 0
    val lines = new Array[TextLine](n)
    l = 0
    while l < n do
      if extra == 0 then at = from(l)
      val first = at
      pen = 0f
      append(s, from(l), until(l), style)
      if dotted(l) then
        if at > first then pen += style.letterSpacing
        append(dots, 0, dots.count, style)
      need = math.max(need, widths(l))
      lines(l) = TextLine(first, at, widths(l), rounded(l * height + (height - ascent - descent) / 2f) + ascent)
      l += 1
    TextBlock(style, lines, codes, xs, rises, need, n * height, if broken then limit else Float.PositiveInfinity, limit)

  /** t の字形 a から b の手前までを、at 番目に、横の位置 pen から並べる。 */
  private def append(t: Shaped, a: Int, b: Int, style: TextStyle): Unit =
    val size = style.size
    var i    = at
    var x    = pen
    var g    = a
    while g < b do
      val c = t.codes(g)
      if g > a && (c & Shaped.Start) != 0 then x += style.letterSpacing
      if !(codes eq t.codes) then codes(i) = c
      xs(i) = x + t.dx(g) * size
      if rises.length != 0 then rises(i) = rounded(t.dy(g) * size)
      x += t.advances(g) * size
      i += 1
      g += 1
    at = i
    pen = x

  /** i から始まるまとまりの次の番号。 */
  private def next(s: Shaped, i: Int, end: Int): Int =
    var j = i + 1
    while j < end && (s.codes(j) & Shaped.Start) == 0 do j += 1
    j

  private def advance(s: Shaped, a: Int, b: Int): Float =
    var w = 0f
    var g = a
    while g < b do
      w += s.advances(g)
      g += 1
    w

private[text] object Typesetter:
  /** 幅を比べるときの遊び (px)。小数の足し算の誤差で行が変わらないように。 */
  inline val Slack = 0.015625f
  private val flat = new Array[Int](0)
