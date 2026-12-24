package solfege.gfx

/** 登録された画像アトラスのうち、今 GPU に置いておくものを決める (SPEC §16: LRU、上限は `atlasBudgetMiB`)。
  *
  * 画素は CPU 側に持ち続け、描く場面が必要としたときに送る。上限を超えたら、しばらく使っていないものから降ろす。
  * 今の場面が使うものは降ろさない。それだけで上限を超えるなら、入らなかった画像は描かずに知らせる。
  *
  * 1 つの場面のために送る画素も、同じ上限まで。GPU が受け取らなくても手間は同じだけかかるので、その分も数える。
  */
final class AtlasPool(gfx: Gfx, budgetBytes: Long):
  private val images   = Array.fill[Option[ImageData]](AtlasPool.Slots)(None)
  private val resident = new Array[Boolean](AtlasPool.Slots)
  private val lastUse  = new Array[Long](AtlasPool.Slots)
  private val seen     = new Array[Long](AtlasPool.Slots) // 最後に、置くかどうかを決めた場面
  private val failed   = new Array[Long](AtlasPool.Slots) // 最後に、GPU が受け取らなかった場面
  private var clock    = 0L // 場面の番号
  private var used     = 0L

  def usedBytes: Long = used
  def isResident(atlas: Int): Boolean = resident(atlas)
  def isRegistered(atlas: Int): Boolean = images(atlas).nonEmpty

  /** 画像を登録する。すでにあれば置き換える。 */
  def register(atlas: Int, image: ImageData): Either[String, Unit] =
    if atlas < 0 || atlas >= AtlasPool.Slots then Left(s"アトラス番号が範囲外です: $atlas")
    else if image.width < 1 || image.height < 1 || image.rgba.length != bytes(image) then
      Left(s"アトラス $atlas の画素の数が大きさと合いません")
    else if bytes(image) > budgetBytes then Left(s"アトラス $atlas だけで上限 (${budgetBytes >> 20} MiB) を超えます")
    else
      drop(atlas)
      images(atlas) = Some(image)
      Right(())

  /** 場面が使う画像を GPU に揃える。レンダーパスの外で呼ぶこと。 */
  def prepare(scene: Scene): Either[String, Unit] =
    clock += 1
    var missing = false
    var b = 0
    while b < scene.batchCount do
      val t = textureOf(scene, b)
      if t >= 0 then
        lastUse(t) = clock
        missing |= !resident(t)
      b += 1
    if missing then fill() else Right(())

  /** 今の場面が使うのに GPU にない画像を送る。1 枚につき 1 度だけ試す。 */
  private def fill(): Either[String, Unit] =
    var failure: Option[String] = None
    var sent = 0L // 送った画素。GPU が受け取らなかった分も含む
    var t = next()
    while t >= 0 do
      seen(t) = clock
      images(t).foreach { im =>
        val n = bytes(im)
        while used + n > budgetBytes && evictOldest() do ()
        if used + n > budgetBytes then
          failure = failure.orElse(Some(s"1 画面で使う画像が上限 (${budgetBytes >> 20} MiB) を超えたので、アトラス $t を描けません"))
        else if sent + n <= budgetBytes then // 収まらないのは、受け取られなかったものがあるときだけ。次の場面で先に試す
          sent += n
          gfx.loadAtlas(t, im) match
            case Right(_) =>
              resident(t) = true
              used += n
            case Left(e) =>
              failed(t) = clock
              failure = failure.orElse(Some(e))
      }
      t = next()
    failure.toLeft(())

  /** 次に送るもの。GPU が受け取らなかったことのあるものは後に回す。なければ -1。 */
  private def next(): Int = oldest(failed)(i => lastUse(i) == clock && seen(i) < clock && !resident(i) && images(i).nonEmpty)

  /** 今の場面が使わないもののうち、最後に使ったのがいちばん古いものを降ろす。 */
  private def evictOldest(): Boolean =
    val i = oldest(lastUse)(i => resident(i) && lastUse(i) < clock)
    if i >= 0 then drop(i)
    i >= 0

  /** want に合うもののうち、at がいちばん小さいもの。同じなら番号の小さいほう。なければ -1。 */
  private inline def oldest(at: Array[Long])(inline want: Int => Boolean): Int =
    var best = -1
    var i = 0
    while i < AtlasPool.Slots do
      if want(i) && (best < 0 || at(i) < at(best)) then best = i
      i += 1
    best

  /** バッチが使う画像の番号。使わないなら -1。 */
  private def textureOf(scene: Scene, b: Int): Int =
    val at = b * Scene.BatchWords
    val t  = scene.batches(at + 1)
    if scene.batches(at) == Scene.KindShape && t < AtlasPool.Slots then t else -1

  private def drop(atlas: Int): Unit =
    if resident(atlas) then
      gfx.unloadAtlas(atlas)
      resident(atlas) = false
      images(atlas).foreach(im => used -= bytes(im))

  private def bytes(im: ImageData): Long = im.width.toLong * im.height * 4

object AtlasPool:
  /** `AtlasRef` の番号の数 (0〜255)。 */
  inline val Slots = 256
