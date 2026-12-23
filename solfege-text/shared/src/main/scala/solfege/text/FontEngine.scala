package solfege.text

/** フォントの縦の寸法。1em を 1 とし、descent は下向きを正とする。 */
final case class FontMetrics(ascent: Float, descent: Float, gap: Float):
  /** 標準の行の高さ。 */
  def line: Float = ascent + descent + gap

/** 描いた字形 1 つの大きさと位置。left / top は、ベースライン上の原点から絵の左上の角まで (右と上が正)。 */
final class GlyphImage:
  var w    = 0
  var h    = 0
  var left = 0
  var top  = 0

/** 別スレッドで作り終えた距離の絵。 */
final class SdfImage:
  val image = GlyphImage()
  var font  = 0
  var glyph = 0
  /** 距離の絵にしても線が痩せないか。false なら、この字は大きくても濃さの絵で描く。 */
  var usable = false

/** 字形の列を受け取る入れ物。長さは 1em を 1 とする。 */
final class GlyphBuffer:
  var count    = 0
  var glyphs   = new Array[Int](64)
  /** もとの文字の位置 (バイト)。 */
  var clusters = new Array[Int](64)
  var advances = new Array[Float](64)
  var dxs      = new Array[Float](64)
  /** 上向きが正。 */
  var dys      = new Array[Float](64)

  /** 後ろにあと more 個入るようにする。 */
  def reserve(more: Int): Unit =
    if count + more > glyphs.length then
      val n = math.max(count + more, glyphs.length * 2)
      glyphs = java.util.Arrays.copyOf(glyphs, n)
      clusters = java.util.Arrays.copyOf(clusters, n)
      advances = java.util.Arrays.copyOf(advances, n)
      dxs = java.util.Arrays.copyOf(dxs, n)
      dys = java.util.Arrays.copyOf(dys, n)

  def add(glyph: Int, cluster: Int, advance: Float, dx: Float, dy: Float): Unit =
    reserve(1)
    glyphs(count) = glyph
    clusters(count) = cluster
    advances(count) = advance
    dxs(count) = dx
    dys(count) = dy
    count += 1

/** フォントファイルを扱う側。実物は HarfBuzz と FreeType (native)、単体テストでは偽物を使う。
  *
  * font は `FontRef` の番号 (0〜255) か `Builtin`。読み込みに成功していない番号を渡してはならない。
  */
trait FontEngine:
  /** フォントを読む。同じ番号に前のものがあれば置き換える。weight は可変フォントの太さ (太さの軸がなければ使わない)。 */
  def load(font: Int, data: Array[Byte], weight: Int): Either[String, FontMetrics]
  /** 内蔵フォント (ASCII だけ) の寸法。いつでも `Builtin` として使える。 */
  def builtin: FontMetrics
  /** 文字 cp の字形があるか。 */
  def covers(font: Int, cp: Int): Boolean
  /** 文字の用字系。ISO 15924 の 4 文字を整数にしたもの。 */
  def scriptOf(cp: Int): Int
  /** 同じフォント・同じ用字系の範囲 [from, until) を字形に直し、out の後ろへ足す。前後の文字も見る。 */
  def shape(font: Int, script: Int, utf8: Array[Byte], length: Int, from: Int, until: Int, ligatures: Boolean, out: GlyphBuffer): Unit
  /** 濃さの絵を描く。size は px、phase は右へのずらし (1/4 px 単位)、hinted は横線を画素の格子に合わせるか。
    * 描けない字は大きさ 0 にする。
    */
  def render(font: Int, glyph: Int, size: Float, phase: Int, hinted: Boolean, out: GlyphImage): Unit
  /** 距離の絵を別のスレッドに頼む。頼めなければ false。 */
  def requestSdf(font: Int, glyph: Int): Boolean
  /** 作り終えた距離の絵を 1 つ受け取る。なければ false。 */
  def takeSdf(out: SdfImage): Boolean
  /** 直前の `render` か `takeSdf` の絵を、dst の at から 1 行 stride バイトで書く。 */
  def copy(dst: Array[Byte], at: Int, stride: Int): Unit
  def close(): Unit

object FontEngine:
  /** 内蔵フォントの番号。 */
  inline val Builtin = 256
  inline val Slots   = 257
  /** 距離の絵を描く大きさ (px) と、線の縁から何 px までの距離を持つか。slf_text.c と同じ値。 */
  inline val SdfSize   = 48
  inline val SdfSpread = 2
