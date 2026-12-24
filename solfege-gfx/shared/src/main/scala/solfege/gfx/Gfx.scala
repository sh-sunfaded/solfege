package solfege.gfx

/** 画像 1 枚。画素は左上から右へ、R, G, B, A の順の 1 バイトずつで、色は alpha を掛けていないもの。 */
final class ImageData(val width: Int, val height: Int, val rgba: Array[Byte])

/** Scene を GPU に渡す側。実物は sokol (native)、単体テストでは偽物を使う。
  *
  * 失敗の理由は文字列で返し、公開 API での種類 (`GfxFailed`) は host 側で付ける。
  */
trait Gfx:
  /** 画像を GPU に置く。atlas は `AtlasRef` の番号で、まだ置いていないこと。レンダーパスの外で呼ぶ。失敗しても、手間は置けたときと同じだけかかる。 */
  def loadAtlas(atlas: Int, image: ImageData): Either[String, Unit]
  /** GPU から降ろす。以後その番号を使う図形は透明になる。 */
  def unloadAtlas(atlas: Int): Unit
  /** 字形の板のうち、変わったところを送る。`upload` と同じくレンダーパスの外で、`draw` より前に呼ぶ。送り終えた分は `pages.clean()` にする。 */
  def uploadGlyphs(pages: GlyphPages): Either[String, Unit]
  /** 図形のデータを送る。レンダーパスの外で、描くフレームごとに 1 回呼ぶ。 */
  def upload(scene: Scene): Either[String, Unit]
  /** 直前に `upload` した場面を、今のレンダーパスの width × height (px) に描く。戻り値は描画命令の数。 */
  def draw(scene: Scene, width: Int, height: Int): Either[String, Int]
  def close(): Unit
