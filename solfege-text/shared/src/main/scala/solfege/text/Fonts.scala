package solfege.text

/** 読み込んだフォントの表と、文字ごとのフォント選び。
  *
  * 選ぶ順序は「指定のフォント → 登録順 → 内蔵フォント」。どれにも字形がなければ、指定のフォントの .notdef (□ など) になる。
  */
private[text] final class Fonts(engine: FontEngine):
  import FontEngine.{Builtin, Slots}
  private val metricsOf = Array.fill(Slots)(engine.builtin)
  private val loaded    = new Array[Boolean](Slots)
  private val ascii     = new Array[Boolean](Slots)
  private var order     = Array(Builtin)
  /** 読み込むたびに増える。 */
  var version = 0
  loaded(Builtin) = true
  ascii(Builtin) = coversAscii(Builtin)

  def load(font: Int, data: Array[Byte], weight: Int): Either[String, Unit] =
    if font < 0 || font >= Builtin then Left(s"フォントの番号 $font は使えません")
    else if data.length == 0 then Left("フォントのデータが空です")
    else
      engine.load(font, data, weight).map { m =>
        metricsOf(font) = m
        loaded(font) = true
        ascii(font) = coversAscii(font)
        order = (0 until Slots).filter(loaded(_)).toArray
        version += 1
      }

  /** 実際に使う番号。まだ読み込んでいなければ、読み込んである中で登録がいちばん早いもの。 */
  def resolve(font: Int): Int = if loaded(font) then font else order(0)

  def metrics(font: Int): FontMetrics = metricsOf(font)

  /** ASCII の文字をすべて持っているか。 */
  def hasAscii(font: Int): Boolean = ascii(font)

  /** 文字 cp を描くフォント。font は読み込み済みのもの。 */
  def pick(font: Int, cp: Int): Int =
    val c = if Chars.isControl(cp) then ' '.toInt else cp
    if engine.covers(font, c) then font
    else
      var i = 0
      while i < order.length && !engine.covers(order(i), c) do i += 1
      if i < order.length then order(i) else font

  private def coversAscii(font: Int): Boolean =
    var c = 0x20
    while c < 0x7f && engine.covers(font, c) do c += 1
    c == 0x7f
