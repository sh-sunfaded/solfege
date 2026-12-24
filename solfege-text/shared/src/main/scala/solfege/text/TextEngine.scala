package solfege.text

import solfege.gfx.{GlyphPages, Scene}
import solfege.ir.*

/** 文字の寸法を測り、Scene に描く (SPEC §7)。
  *
  * 覚えておくものは 3 段ある: 字形に直した文字列 (文字列とフォントごと)、組んだ結果 (ノードと幅ごと)、字形の絵 (`GlyphPages`)。
  * 変わっていない文字は、描き直しても位置を写すだけで済む。
  *
  * 1 フレームの順序は `collect` → `refresh` → (`measure`) → `begin` → `draw`。
  */
final class TextEngine(engine: FontEngine):
  import TextEngine.*
  private val fonts  = Fonts(engine)
  private val shaper = Shaper(engine, fonts)
  private val setter = Typesetter()
  /** 字形の絵。変わった行を GPU へ送ること。 */
  val pages: GlyphPages = GlyphPages()
  private val store = GlyphStore(engine, pages)
  /** 組んだ結果。添字は `TreeNode.index`。木にいる文字の要素のぶんだけを持つ (`refresh`)。 */
  private var nodes = new Array[NodeText](0)
  private var shape = -1L // 直前の `refresh` での `structureRevision`
  private var waited = false // 直前に描いた画面に代用品があったか

  /** フォントを読む。font は `FontRef` の番号。読めたら、測った寸法はすべて無効になる。 */
  def load(font: Int, data: Array[Byte], weight: Int): Either[String, Unit] =
    fonts.load(font, data, weight).map { _ =>
      shaper.clear()
      store.clear()
    }

  /** 別のスレッドで作っている字形の数に、1 フレームでは描ききれなかった字があれば 1 を足したもの。0 になれば、画面の文字は
    * すべて仕上がった絵になっている。
    */
  def pending: Int = store.inFlight + (if store.behind then 1 else 0)
  /** 直前に描いた画面で、置く場所がなくて描けなかった字の数。 */
  def missing: Int = store.missing
  /** 文字列を字形に直した回数と、濃さの絵を描いた回数 (計測用)。 */
  def shapedCount: Long   = shaper.shaped
  def renderedCount: Long = store.rendered

  /** フレームの始めに呼ぶ。別のスレッドで作っていた字形を受け取る。画面を描き直すとよくなるなら true。 */
  def collect(): Boolean = store.collect() && waited

  /** このフレームに変わった文字と、いなくなった要素のぶんを捨てる。`tree` の dirty が残っているうちに、`measure` と `draw` より前に呼ぶ。
    *
    * 文字列の量には上限があるが、それは今の木にいるぶんだけの話なので、いなくなった要素のぶんを残すと、番号を変えながら文字を出しては
    * 消す UI に、いくらでもメモリを使わされる。
    */
  def refresh(tree: RetainedTree): Unit =
    if nodes.length < tree.capacity then
      val more = Array.fill(tree.capacity)(NodeText.none)
      System.arraycopy(nodes, 0, more, 0, nodes.length)
      nodes = more
    var i = 0
    if shape != tree.structureRevision then
      shape = tree.structureRevision
      while i < nodes.length do
        if nodes(i) ne NodeText.none then
          val n = tree.nodeAt(i)
          if n.kind != Text || n.id != nodes(i).id then nodes(i) = NodeText.none
        i += 1
    i = 0
    while i < tree.dirtyCount do
      val n = tree.dirtyNode(i)
      if n.kind == Text && (tree.dirtyBitsOf(n) & (TreeNode.DirtyText | TreeNode.DirtyNew)) != 0 then nodes(n.index) = NodeText.none
      i += 1

  /** 幅 maxWidth に組んだときの大きさ (枠と余白は含まない)。 */
  def measure(n: TreeNode, maxWidth: Float): Vec2 = if n.kind == Text then size(block(of(n), maxWidth)) else Vec2.zero

  /** 幅 width に組んだときの、上端から 1 行目のベースラインまで。 */
  def baseline(n: TreeNode, width: Float): Float =
    val b = block(of(n), width)
    if b.lines.length > 0 then b.lines(0).baseline.toFloat else 0f

  /** 折り返さずに組んだときの、文字列の大きさ。 */
  def measure(text: Utf8Text, style: TextStyle): Vec2 =
    size(block(NodeText(Id.none, text, style, fonts.version), Float.PositiveInfinity))

  private def size(b: TextBlock): Vec2 = Vec2.of(math.ceil(b.width - Typesetter.Slack).toFloat, math.ceil(b.height).toFloat)

  /** 画面を描き始める。 */
  def begin(): Unit =
    store.begin()
    waited = false

  /** ノードの文字を、左上が (x, y) の範囲に描く。wrap は折り返す幅 (大きさを測ったときの、丸める前の値)、w は行を寄せる幅。
    * color は 0xRRGGBBAA。
    */
  def draw(scene: Scene, n: TreeNode, x: Float, y: Float, w: Float, wrap: Float, color: Int, opacity: Float): Unit =
    if (color & 0xff) != 0 && !n.text.isEmpty then draw(scene, block(of(n), wrap), x, y, w, math.max(w, wrap), color, opacity)

  /** ノードを介さずに 1 つの文字列を描く (host が自分で出す画面用)。 */
  def draw(scene: Scene, text: Utf8Text, style: TextStyle, x: Float, y: Float, w: Float, color: Int): Unit =
    if (color & 0xff) != 0 then draw(scene, block(NodeText(Id.none, text, style, fonts.version), w), x, y, w, w, color, 1f)

  def close(): Unit = engine.close()

  /** 組んだ結果を持っている要素の数 (計測用)。 */
  private[text] def kept: Int = nodes.count(_ ne NodeText.none)

  // ---- 組む ----
  private def of(n: TreeNode): NodeText =
    val i = n.index
    val t = nodes(i)
    if t.id == n.id && t.version == fonts.version then t
    else
      val style = TextStyle(
        n.get(Props.FontId).id, n.f32(Props.FontSize), n.f32(Props.LineHeight), n.get(Props.TextAlign), n.get(Props.TextWrap),
        n.get(Props.MaxLines), n.get(Props.TextOverflow), n.f32(Props.LetterSpacing)
      )
      nodes(i) = NodeText(n.id, n.text, style, fonts.version)
      nodes(i)

  /** 幅 w に組んだもの。測るときと描くときで幅が違うことがあるので、2 つまで覚えておく。 */
  private def block(t: NodeText, w: Float): TextBlock =
    val limit = math.max(0f, w)
    if t.last.fits(limit) then t.last
    else if t.other.fits(limit) then
      val b = t.other
      t.other = t.last
      t.last = b
      b
    else
      val font = fonts.resolve(t.style.font)
      // 字間を空けるときは合字にしない (くっついた字の間は空けられない)
      val ligatures = t.style.letterSpacing == 0f
      if t.shaped eq Shaped.none then t.shaped = shaper(t.text, font, ligatures)
      val dots = if t.style.overflow == TextOverflow.Ellipsis then shaper(ellipsis, font, ligatures) else Shaped.none
      t.other = t.last
      t.last = setter.compose(t.shaped, t.style, fonts.metrics(font), limit, dots)
      t.last

  // ---- 描く ----
  /** w は行を寄せる幅。room より広い行は、w の端で切り落とす。 */
  private def draw(scene: Scene, b: TextBlock, x: Float, y: Float, w: Float, room: Float, color: Int, opacity: Float): Unit =
    val left = rounded(x).toFloat
    val top  = rounded(y).toFloat
    val size = b.style.size
    var l    = 0
    while l < b.lines.length do
      val line = b.lines(l)
      val base = top + line.baseline
      val gap  = w - line.width
      // 幅に入りきらない行は、寄せ方によらず行頭から見せる
      val x0 = left + (b.style.align match
        case TextAlign.Start  => 0f
        case TextAlign.Center => math.max(0f, math.floor(gap / 2f).toFloat)
        case TextAlign.End    => math.max(0f, math.floor(gap).toFloat)
      )
      if line.until > line.first && scene.visible(x0 - size, base - size * 2f, x0 + line.width + size, base + size * 2f) then
        if line.evictions != store.evictions || (line.waiting && line.arrivals != store.arrivals) then resolve(b, line)
        else store.use(line.pages)
        waited |= line.waiting
        if line.x1 > line.x0 then emit(scene, b, line, x0, base, if line.width > room + Typesetter.Slack then left + w else Float.PositiveInfinity, color, opacity)
      l += 1

  /** 1 行ぶんの字形の絵をそろえる。 */
  private def resolve(b: TextBlock, line: TextLine): Unit =
    val size  = b.style.size
    val scale = size / FontEngine.SdfSize
    line.waiting = false
    line.pages = 0
    line.x0 = Float.PositiveInfinity
    line.y0 = Float.PositiveInfinity
    line.x1 = Float.NegativeInfinity
    line.y1 = Float.NegativeInfinity
    var g = line.first
    while g < line.until do
      val q = rounded(b.xs(g) * 4f)
      val c = store.cell(Shaped.font(b.codes(g)), Shaped.glyph(b.codes(g)), size, q & 3)
      b.cells(g) = c
      line.waiting |= store.waiting
      if c.w > 0 then
        line.pages |= 1 << c.page
        val k  = if c.sdf then scale else 1f
        val x0 = (if c.sdf then b.xs(g) else (q >> 2).toFloat) + c.left * k
        val y0 = -b.rise(g) - c.top * k
        line.x0 = math.min(line.x0, x0)
        line.y0 = math.min(line.y0, y0)
        line.x1 = math.max(line.x1, x0 + c.w * k)
        line.y1 = math.max(line.y1, y0 + c.h * k)
      g += 1
    line.evictions = store.evictions
    line.arrivals = store.arrivals

  /** 1 行を Scene に足す。(x, base) は行頭のベースライン、right より右は切り落とす。 */
  private def emit(scene: Scene, b: TextBlock, line: TextLine, x: Float, base: Float, right: Float, color: Int, opacity: Float): Unit =
    val x1 = math.min(right, x + line.x1)
    if x1 > x + line.x0 && scene.visible(x + line.x0, base + line.y0, x1, base + line.y1) then
      val batch = scene.open(Scene.KindText, Scene.NoTexture, x + line.x0, base + line.y0, x1, base + line.y1)
      val scale = b.style.size / FontEngine.SdfSize
      var g = line.first
      while g < line.until do
        val c = b.cells(g)
        if c.w > 0 then
          val k  = if c.sdf then scale else 1f
          val gx = x + (if c.sdf then b.xs(g) else (rounded(b.xs(g) * 4f) >> 2).toFloat) + c.left * k
          val gy = base - b.rise(g) - c.top * k
          var gw = c.w * k
          var u1 = (c.x + c.w).toFloat
          if gx + gw > right then
            gw = right - gx
            u1 = c.x + gw / k
          if gw > 0f then
            scene.put(
              batch, gx, gy, gw, c.h * k, c.x.toFloat, c.y.toFloat, u1, (c.y + c.h).toFloat, color, 0,
              c.page.toFloat, if c.sdf then SdfEdge else 0.5f, if c.sdf then SdfGain * k else 1f, opacity
            )
        g += 1

object TextEngine:
  private inline val Text = 2
  private val ellipsis = Utf8Text.of("…")

  /** 距離の絵で、線の縁にあたる値 (0〜1)。 */
  private inline val SdfEdge = 128f / 255f
  /** 値の差 1 が、等倍で何 px にあたるか。 */
  private inline val SdfGain = 255f / 128f * FontEngine.SdfSpread

  /** ノード 1 つの文字と、組んだ結果。 */
  private final class NodeText(val id: Id, val text: Utf8Text, val style: TextStyle, val version: Int):
    /** 字形に直したもの。幅を変えて何度も測られるので、ここにも持っておく。まだなら `Shaped.none`。 */
    var shaped: Shaped = Shaped.none
    var last: TextBlock  = NodeText.nothing
    var other: TextBlock = NodeText.nothing
  private object NodeText:
    val nothing: TextBlock = TextBlock(
      TextStyle(), new Array[TextLine](0), new Array[Int](0), new Array[Float](0), new Array[Int](0), Float.PositiveInfinity, 0f, Float.NegativeInfinity, Float.NaN
    )
    val none: NodeText = NodeText(Id.none, Utf8Text.empty, TextStyle(), -1)
