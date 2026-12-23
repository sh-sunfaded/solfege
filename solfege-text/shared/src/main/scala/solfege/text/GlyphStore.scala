package solfege.text

import solfege.gfx.GlyphPages

/** 板に置いた絵 1 つ。left / top は、原点から絵の左上の角まで (右と上が正)。 */
private[text] final class Cell(
    val page: Int, val x: Int, val y: Int, val w: Int, val h: Int, val left: Int, val top: Int,
    /** 距離の絵か。大きさは `FontEngine.SdfSize` で描いたときのもの。 */
    val sdf: Boolean
)
private[text] object Cell:
  private def empty = Cell(0, 0, 0, 0, 0, 0, 0, false)
  /** 絵のない字 (空白)。 */
  val blank: Cell = empty
  /** 置けなかった字。 */
  val none: Cell = empty
  // 距離の絵の状態
  val unknown: Cell = empty
  /** 別のスレッドで作っている。 */
  val pending: Cell = empty
  /** 作ってみたが線が痩せるので使わない。 */
  val poor: Cell = empty

/** 字形の絵の置き場 (SPEC §7)。
  *
  *  - `Boundary` px 未満は濃さの絵 (横線を画素の格子に合わせたもの)。大きさと、横の端数 (1/4 px ごと) の数だけ作る
  *  - `Boundary` px 以上は距離の絵。どの大きさにも同じ 1 枚を使う。作るのは別のスレッドで、できるまでは濃さの絵で代用する
  *  - 距離の絵では痩せる細い字は、大きくても濃さの絵で描く
  *  - 板がいっぱいになったら、いちばん長く使っていない板を空にする。描いている画面が使う板は空にしない
  */
private[text] final class GlyphStore(engine: FontEngine, val pages: GlyphPages):
  import GlyphStore.*
  private val coverage = CellTable()
  private val distance = CellTable()
  private val packers  = Array.fill(GlyphPages.Max)(Skyline(GlyphPages.Size - 1))
  private val used     = new Array[Long](GlyphPages.Max)
  private var paint    = 0L // 何回目の描画か
  private val image    = GlyphImage()
  private val arrived  = SdfImage()

  /** 板を空にした回数。変わったら、覚えておいた `Cell` は引き直す。 */
  var evictions = 0
  /** 距離の絵を受け取った回数。変わったら、待っていた字は引き直す。 */
  var arrivals = 0
  /** 作っている最中の距離の絵の数。 */
  var inFlight = 0
  /** 今の描画で、置く場所がなくて描けなかった字の数。 */
  var missing = 0
  /** 直前の `cell` が、よりよい絵を待っている間の代用品を返したか。 */
  var waiting = false
  /** 濃さの絵を描いた回数 (計測用)。 */
  var rendered = 0L

  /** 画面を描き始める。 */
  def begin(): Unit =
    paint += 1
    missing = 0

  /** 今の描画で使う板 (ビットの和)。 */
  def use(mask: Int): Unit =
    var m = mask
    while m != 0 do
      used(Integer.numberOfTrailingZeros(m)) = paint
      m &= m - 1

  /** 大きさ size (px)、横の端数 phase (1/4 px) で描く字の絵。 */
  def cell(font: Int, glyph: Int, size: Float, phase: Int): Cell =
    waiting = false
    if size < Boundary then flat(font, glyph, size, phase, hinted = true)
    else
      val key = font.toLong << 32 | glyph
      val d   = distance(key)
      if d.sdf then touch(d)
      else if d eq Cell.blank then d
      else
        val c = flat(font, glyph, size, phase, hinted = false)
        if d eq Cell.unknown then
          if c eq Cell.blank then distance(key) = c
          else if engine.requestSdf(font, glyph) then
            distance(key) = Cell.pending
            inFlight += 1
        waiting = !(c eq Cell.blank) && !(d eq Cell.poor)
        if (c eq Cell.none) && !waiting then missing += 1
        c

  /** 濃さの絵。 */
  private def flat(font: Int, glyph: Int, size: Float, phase: Int, hinted: Boolean): Cell =
    val s   = rounded(size * 64f) // FreeType の刻み
    val key = ((s.toLong << 2 | phase) << 9 | font) << 32 | glyph
    val c   = coverage(key)
    if !(c eq Cell.unknown) then touch(c)
    else
      rendered += 1
      engine.render(font, glyph, s / 64f, phase, hinted, image)
      if image.w == 0 || image.h == 0 then
        coverage(key) = Cell.blank
        Cell.blank
      else
        val made = put(image, sdf = false)
        if made eq Cell.none then { if hinted then missing += 1 }
        else coverage(key) = made
        made

  private def touch(c: Cell): Cell =
    if c.w > 0 then used(c.page) = paint
    c

  /** できあがった距離の絵を受け取って並べる。描いた画面に代用品があり、それを替えられるなら true。 */
  def collect(): Boolean =
    var n = 0
    while n < MaxArrivals && engine.takeSdf(arrived) do
      n += 1
      val key = arrived.font.toLong << 32 | arrived.glyph
      // フォントを読み直した後に届いた古い依頼は捨てる
      if distance(key) eq Cell.pending then
        inFlight -= 1
        if !arrived.usable && !tooLarge(arrived.image) then distance(key) = Cell.poor
        else
          val c = put(arrived.image, sdf = true)
          // 置く場所がなければ、次に描くときに頼み直す
          if c eq Cell.none then distance.retain((k, _) => k != key) else distance(key) = c
    if n > 0 then arrivals += 1
    n > 0

  /** 大きく描くと濃さの絵が 1 枚の板に収まらない、とても幅の広い字か。品質によらず距離の絵を使う。 */
  private def tooLarge(i: GlyphImage): Boolean =
    (math.max(i.w, i.h) - 2 * FontEngine.SdfSpread) * (MaxFontSize / FontEngine.SdfSize) > GlyphPages.Size - 2

  /** 絵を板に写す。まわりに 1 px の空きを取る (拡大縮小して描くときに隣の字が混ざらないように)。 */
  private def put(i: GlyphImage, sdf: Boolean): Cell =
    val w  = i.w + 1
    val h  = i.h + 1
    var p  = 0
    var at = -1
    if w < GlyphPages.Size && h < GlyphPages.Size then
      while p < pages.count && at < 0 do
        at = packers(p).place(w, h)
        if at < 0 then p += 1
      if at < 0 then
        p = freePage()
        if p >= 0 then at = packers(p).place(w, h)
    if at < 0 then Cell.none
    else
      val x = (at & 0xffff) + 1
      val y = (at >>> 16) + 1
      engine.copy(pages.page(p), y * GlyphPages.Size + x, GlyphPages.Size)
      pages.touch(p, y, y + i.h)
      touch(Cell(p, x, y, i.w, i.h, i.left, i.top, sdf))

  /** 空の板を用意する。用意できなければ -1。 */
  private def freePage(): Int =
    if pages.count < GlyphPages.Max then pages.add()
    else
      var oldest = 0
      var i      = 1
      while i < GlyphPages.Max do
        if used(i) < used(oldest) then oldest = i
        i += 1
      if used(oldest) >= paint then -1
      else
        empty(oldest)
        coverage.retain((_, c) => c.w == 0 || c.page != oldest)
        distance.retain((_, c) => c.w == 0 || c.page != oldest)
        evictions += 1
        oldest

  private def empty(p: Int): Unit =
    pages.wipe(p)
    packers(p).clear()

  /** フォントが変わったので、すべて捨てる。 */
  def clear(): Unit =
    coverage.clear()
    distance.clear()
    var i = 0
    while i < pages.count do
      empty(i)
      i += 1
    inFlight = 0
    evictions += 1

private[text] object GlyphStore:
  /** 距離の絵で描き始める大きさ (px)。I3 の比較で決めた (SPEC §7)。 */
  inline val Boundary = 32f
  /** 1 フレームに受け取る距離の絵の数。 */
  private inline val MaxArrivals = 64
  /** `Props.FontSize` の上限。 */
  private inline val MaxFontSize = 512f

/** 正方形の板に、四角を下から詰めていく。置いたものの上端の並び (スカイライン) だけを覚える。 */
private[text] final class Skyline(size: Int):
  // 左から順に、段の始まりの x と高さ。段は次の段の始まり (最後は size) まで続く
  private var xs = new Array[Int](64)
  private var ys = new Array[Int](64)
  private var n  = 1

  def clear(): Unit =
    n = 1
    xs(0) = 0
    ys(0) = 0

  /** w × h を置く。戻り値は `y << 16 | x`、入らなければ -1。 */
  def place(w: Int, h: Int): Int =
    var best  = -1
    var bestY = size
    var i     = 0
    while i < n && xs(i) + w <= size do
      var y = ys(i)
      var j = i + 1
      while j < n && xs(j) < xs(i) + w do
        if ys(j) > y then y = ys(j)
        j += 1
      if y + h <= size && y < bestY then
        best = i
        bestY = y
      i += 1
    if best < 0 then -1
    else
      val x = xs(best)
      raise(best, x + w, bestY + h)
      bestY << 16 | x

  /** 段 i の始まりから right までを、高さ top の 1 段にする。 */
  private def raise(i: Int, right: Int, top: Int): Unit =
    var j = i
    while j < n && xs(j) < right do j += 1
    val restY = ys(j - 1)
    val rest  = (if j < n then xs(j) else size) > right // 最後の段が右に残るか
    val added = if rest then 2 else 1
    val m     = i + added + (n - j)
    if m > xs.length then
      xs = java.util.Arrays.copyOf(xs, m * 2)
      ys = java.util.Arrays.copyOf(ys, m * 2)
    System.arraycopy(xs, j, xs, i + added, n - j)
    System.arraycopy(ys, j, ys, i + added, n - j)
    ys(i) = top
    if rest then
      xs(i + 1) = right
      ys(i + 1) = restY
    n = m
