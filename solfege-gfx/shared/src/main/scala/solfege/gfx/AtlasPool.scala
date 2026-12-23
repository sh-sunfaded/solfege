package solfege.gfx

/** 登録された画像アトラスのうち、今 GPU に置いておくものを決める (SPEC §16: LRU、上限は `atlasBudgetMiB`)。
  *
  * 画素は CPU 側に持ち続け、描く場面が必要としたときに送る。上限を超えたら、しばらく使っていないものから降ろす。
  * 今の場面が使うものは降ろさない。それだけで上限を超えるなら、入らなかった画像は描かずに知らせる。
  */
final class AtlasPool(gfx: Gfx, budgetBytes: Long):
  private val images   = Array.fill[Option[ImageData]](AtlasPool.Slots)(None)
  private val resident = new Array[Boolean](AtlasPool.Slots)
  private val lastUse  = new Array[Long](AtlasPool.Slots)
  private var clock    = 0L
  private var used     = 0L

  def usedBytes: Long = used
  def isResident(atlas: Int): Boolean = resident(atlas)
  def isRegistered(atlas: Int): Boolean = images(atlas).nonEmpty

  /** 画像を登録する。すでにあれば置き換える。 */
  def register(atlas: Int, image: ImageData): Either[String, Unit] =
    if atlas < 0 || atlas >= AtlasPool.Slots then Left(s"アトラス番号が範囲外です: $atlas")
    else if image.width < 1 || image.height < 1 || image.rgba.length != image.width * image.height * 4 then
      Left(s"アトラス $atlas の画素の数が大きさと合いません")
    else if bytes(image) > budgetBytes then Left(s"アトラス $atlas だけで上限 (${budgetBytes >> 20} MiB) を超えます")
    else
      drop(atlas)
      images(atlas) = Some(image)
      Right(())

  /** 場面が使う画像を GPU に揃える。レンダーパスの外で呼ぶこと。 */
  def prepare(scene: Scene): Either[String, Unit] =
    clock += 1
    var b = 0
    while b < scene.batchCount do
      val t = textureOf(scene, b)
      if t >= 0 then lastUse(t) = clock
      b += 1
    var failure: Option[String] = None
    b = 0
    while b < scene.batchCount do
      val t = textureOf(scene, b)
      if t >= 0 && !resident(t) then
        images(t).foreach { im =>
          load(t, im) match
            case Left(e) => failure = failure.orElse(Some(e))
            case _       => ()
        }
      b += 1
    failure.toLeft(())

  private def textureOf(scene: Scene, b: Int): Int =
    val at = b * Scene.BatchWords
    val t  = scene.batches(at + 1)
    if scene.batches(at) == Scene.KindShape && t < AtlasPool.Slots then t else -1

  private def load(atlas: Int, im: ImageData): Either[String, Unit] =
    while used + bytes(im) > budgetBytes && evictOldest() do ()
    if used + bytes(im) > budgetBytes then Left(s"1 画面で使う画像が上限 (${budgetBytes >> 20} MiB) を超えたので、アトラス $atlas を描けません")
    else
      gfx.loadAtlas(atlas, im).map { _ =>
        resident(atlas) = true
        used += bytes(im)
      }

  /** 今の場面が使わないもののうち、最後に使ったのがいちばん古いものを降ろす。 */
  private def evictOldest(): Boolean =
    var best = -1
    var i = 0
    while i < AtlasPool.Slots do
      if resident(i) && lastUse(i) < clock && (best < 0 || lastUse(i) < lastUse(best)) then best = i
      i += 1
    if best >= 0 then drop(best)
    best >= 0

  private def drop(atlas: Int): Unit =
    if resident(atlas) then
      gfx.unloadAtlas(atlas)
      resident(atlas) = false
      images(atlas).foreach(im => used -= bytes(im))

  private def bytes(im: ImageData): Long = im.width.toLong * im.height * 4

object AtlasPool:
  /** `AtlasRef` の番号の数 (0〜255)。 */
  inline val Slots = 256
