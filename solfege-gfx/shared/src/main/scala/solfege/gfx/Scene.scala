package solfege.gfx

import java.lang.Float.{floatToRawIntBits, intBitsToFloat}

/** 画面 1 枚ぶんの図形。描く順に受け取り、1 回の描画命令で済む組 (バッチ) に分ける (SPEC §6)。
  *
  *  - 図形は 1 つにつき `Stride` 個の i32 (小数はビット列)。並びはそのまま GPU のインスタンスデータになる
  *  - 同じ設定で描ける図形は、間に挟まる図形と重ならない限り前のバッチへ足す。行ごとに「背景 → 文字」と
  *    交互に並ぶ一覧でも、背景 1 回と文字 1 回の描画で済む
  *  - 重なりは画面を格子に分けたビット表で判定する。同じマスに触れたら重なりとみなすので、
  *    描く順序が変わって見た目が変わることはない (離れていてもまとめ損なうことはある)
  *
  * クリップ (overflow=hidden) は整数の矩形で、はみ出す図形にだけ scissor を使う。
  *
  * 図形の数・バッチの数・塗る量には上限がある。超えた分は描かずに、`truncated` で知らせる。UI が何を描こうとしても、使うメモリと
  * GPU の時間が限られるように (塗る量が多すぎると、OS が GPU ごと止めることがある)。
  */
final class Scene(
    maxShapes: Int = Scene.MaxShapes, maxDraws: Int = Scene.MaxDraws,
    /** 塗ってよい量。面 (小さければ 2^20 画素とみなす) の何枚ぶんか。 */
    maxCover: Int = Scene.MaxCover
):
  import Scene.*

  private var width  = 1
  private var height = 1

  // 図形 (受け取った順)
  private var words = new Array[Int](256 * Stride)
  private var owner = new Array[Int](256) // 属するバッチ
  private var n     = 0

  // バッチ
  private var kinds    = new Array[Int](16)
  private var textures = new Array[Int](16)
  private var counts   = new Array[Int](16)
  private var clips    = new Array[Int](16 * 4) // x0, y0, x1, y1
  private var nBatches = 0

  // 重なりの表。新しいほうから Lookback 個のバッチのぶんを、使い回して持つ。バッチごとに gridRows 行、1 行は横 64 マス
  private var grid     = new Array[Long](0)
  private var gridRows = 1
  private var cellW    = 1f

  // 今のクリップと、入れ子の外側
  private var clipX0 = 0
  private var clipY0 = 0
  private var clipX1 = 1
  private var clipY1 = 1
  private var stack  = new Array[Int](16 * 4)
  private var nStack = 0

  // 塗った量 (画素) と、その上限
  private var covered = 0.0
  private var room    = 0.0
  private var cut     = false

  // 仕上げた結果
  private var out     = new Array[Int](256 * Stride)
  private var table   = new Array[Int](16 * BatchWords)
  private var starts  = new Array[Int](16)

  /** 空にして、大きさ w × h の画面を描き始める。 */
  def begin(w: Int, h: Int): Unit =
    width = math.max(1, w)
    height = math.max(1, h)
    n = 0
    nBatches = 0
    nStack = 0
    clipX0 = 0
    clipY0 = 0
    clipX1 = width
    clipY1 = height
    gridRows = (height + CellH - 1) / CellH
    cellW = width / 64f
    if grid.length < Lookback * gridRows then grid = new Array[Long](Lookback * gridRows)
    covered = 0.0
    room = maxCover.toDouble * math.max(width.toLong * height, MinSurface)
    cut = false

  // ---- クリップ ----
  /** 今のクリップと、端を整数に丸めた矩形との共通部分に絞る。`popClip` で戻す。 */
  def pushClip(x0: Float, y0: Float, x1: Float, y1: Float): Unit =
    if nStack * 4 == stack.length then stack = java.util.Arrays.copyOf(stack, stack.length * 2)
    val at = nStack * 4
    stack(at) = clipX0
    stack(at + 1) = clipY0
    stack(at + 2) = clipX1
    stack(at + 3) = clipY1
    nStack += 1
    clipX0 = math.max(clipX0, math.round(x0))
    clipY0 = math.max(clipY0, math.round(y0))
    clipX1 = math.min(clipX1, math.round(x1))
    clipY1 = math.min(clipY1, math.round(y1))

  def popClip(): Unit =
    nStack -= 1
    val at = nStack * 4
    clipX0 = stack(at)
    clipY0 = stack(at + 1)
    clipX1 = stack(at + 2)
    clipY1 = stack(at + 3)

  /** 今のクリップの左上と右下。 */
  def clip: (Int, Int, Int, Int) = (clipX0, clipY0, clipX1, clipY1)

  /** 何も見えないクリップの中にいるか。 */
  def clippedOut: Boolean = clipX0 >= clipX1 || clipY0 >= clipY1

  /** 矩形がクリップの中に少しでも入っているか。 */
  def visible(x0: Float, y0: Float, x1: Float, y1: Float): Boolean =
    !clippedOut && x1 > clipX0 && y1 > clipY0 && x0 < clipX1 && y0 < clipY1

  // ---- 図形 ----
  /** 角丸の四角。`texture` が 0 以上なら画像の (u0, v0)〜(u1, v1) (画素) を貼り、fill を掛ける。色は 0xRRGGBBAA。
    *
    * 見えないものは捨てる。戻り値は追加したか。
    */
  def box(
      x: Float, y: Float, w: Float, h: Float,
      fill: Int, border: Int, radius: Float, borderWidth: Float, opacity: Float,
      texture: Int = NoTexture, u0: Float = 0f, v0: Float = 0f, u1: Float = 0f, v1: Float = 0f
  ): Boolean =
    val hasBorder = borderWidth > 0f && (border & 0xff) != 0
    if !(w > 0f && h > 0f && opacity > 0f) || ((fill & 0xff) == 0 && !hasBorder) || !visible(x, y, x + w, y + h) then false
    else
      val b = open(KindShape, texture, x, y, x + w, y + h)
      put(b, x, y, w, h, u0, v0, u1, v1, fill, border, radius, borderWidth, opacity, if texture >= 0 then 1f else 0f)
      true

  /** 同じ種類・同じテクスチャの図形をいくつか描く場所を決める。外接矩形は x0〜y1。戻り値は `put` に渡すバッチ番号
    * (もう増やせなければ、何も描かない `Closed`)。
    *
    * 文字列のように小さな図形がまとまって並ぶものは、これを 1 回呼んでから `put` を繰り返す。
    */
  def open(kind: Int, texture: Int, x0: Float, y0: Float, x1: Float, y1: Float): Int =
    // 画素の途中にかかる縁まで含めた範囲
    val left   = math.floor(x0.toDouble).toInt
    val top    = math.floor(y0.toDouble).toInt
    val right  = math.ceil(x1.toDouble).toInt
    val bottom = math.ceil(y1.toDouble).toInt
    val inside = left >= clipX0 && top >= clipY0 && right <= clipX1 && bottom <= clipY1
    // 格子の範囲 (見える部分だけ)
    val gx0  = column(math.max(left, clipX0))
    val gx1  = column(math.min(right, clipX1) - 1)
    val gy0  = math.min(gridRows - 1, math.max(0, math.max(top, clipY0) / CellH))
    val gy1  = math.min(gridRows - 1, math.max(gy0, (math.min(bottom, clipY1) - 1) / CellH))
    val mask = (-1L >>> (63 - math.max(0, gx1 - gx0))) << gx0
    var b     = nBatches - 1
    var found = -1
    val last  = math.max(0, nBatches - Lookback)
    while b >= last do
      if joins(b, kind, texture, inside, left, top, right, bottom) then
        found = b
        b = -1
      else if touches(b, mask, gy0, gy1) then b = -1
      else b -= 1
    if found < 0 && (nBatches >= maxDraws || full) then
      cut = true
      Closed
    else
      if found < 0 then found = newBatch(kind, texture, inside)
      else if textures(found) < 0 then textures(found) = texture // 画像を使わない図形だけだったバッチに画像を足す
      var y = gy0
      val g = gridOf(found)
      while y <= gy1 do
        grid(g + y) |= mask
        y += 1
      found

  /** もう描き足せないか。 */
  private def full: Boolean = n >= maxShapes || covered > room

  /** 上限を超えたので、描かなかった図形がある。 */
  def truncated: Boolean = cut
  /** 塗った量 (画素)。重ねて塗った所は、その回数だけ数える。 */
  def cover: Double = covered

  /** バッチ b に 1 つ足す。param の 4 つの意味はシェーダごとに違う。 */
  def put(
      b: Int, x: Float, y: Float, w: Float, h: Float, u0: Float, v0: Float, u1: Float, v1: Float,
      fill: Int, border: Int, p0: Float, p1: Float, p2: Float, p3: Float
  ): Unit = if b < 0 || full then cut = true
  else
    // 見える部分の広さ。字形ごとに通るので、関数の呼び出しになる math.min / max は使わない
    val right  = x + w
    val bottom = y + h
    val vw     = (if right < clipX1 then right else clipX1.toFloat) - (if x > clipX0 then x else clipX0.toFloat)
    val vh     = (if bottom < clipY1 then bottom else clipY1.toFloat) - (if y > clipY0 then y else clipY0.toFloat)
    if vw > 0f && vh > 0f then covered += vw * vh
    if n == owner.length then
      owner = java.util.Arrays.copyOf(owner, n * 2)
      words = java.util.Arrays.copyOf(words, n * 2 * Stride)
    val a  = words
    val at = n * Stride
    a(at) = floatToRawIntBits(x)
    a(at + 1) = floatToRawIntBits(y)
    a(at + 2) = floatToRawIntBits(w)
    a(at + 3) = floatToRawIntBits(h)
    a(at + 4) = floatToRawIntBits(u0)
    a(at + 5) = floatToRawIntBits(v0)
    a(at + 6) = floatToRawIntBits(u1)
    a(at + 7) = floatToRawIntBits(v1)
    // GPU はバイトを R, G, B, A の順に読む
    a(at + 8) = Integer.reverseBytes(fill)
    a(at + 9) = Integer.reverseBytes(border)
    a(at + 10) = floatToRawIntBits(p0)
    a(at + 11) = floatToRawIntBits(p1)
    a(at + 12) = floatToRawIntBits(p2)
    a(at + 13) = floatToRawIntBits(p3)
    owner(n) = b
    counts(b) += 1
    n += 1

  private def column(x: Int): Int = math.min(63, math.max(0, (x / cellW).toInt))

  /** 図形をバッチ b に入れてよいか。 */
  private def joins(b: Int, kind: Int, texture: Int, inside: Boolean, x0: Int, y0: Int, x1: Int, y1: Int): Boolean =
    val c = b * 4
    kinds(b) == kind && (textures(b) == texture || (kind == KindShape && (texture < 0 || textures(b) < 0))) &&
      // はみ出さない図形は、範囲を含むクリップならどれでもよい。はみ出す図形は同じクリップに限る
      (if inside then clips(c) <= x0 && clips(c + 1) <= y0 && clips(c + 2) >= x1 && clips(c + 3) >= y1
       else clips(c) == clipX0 && clips(c + 1) == clipY0 && clips(c + 2) == clipX1 && clips(c + 3) == clipY1)

  /** バッチ b の、重なりの表の始まり。 */
  private def gridOf(b: Int): Int = b % Lookback * gridRows

  private def touches(b: Int, mask: Long, gy0: Int, gy1: Int): Boolean =
    val g = gridOf(b)
    var y = gy0
    while y <= gy1 && (grid(g + y) & mask) == 0L do y += 1
    y <= gy1

  private def newBatch(kind: Int, texture: Int, inside: Boolean): Int =
    if nBatches == kinds.length then
      val m = nBatches * 2
      kinds = java.util.Arrays.copyOf(kinds, m)
      textures = java.util.Arrays.copyOf(textures, m)
      counts = java.util.Arrays.copyOf(counts, m)
      clips = java.util.Arrays.copyOf(clips, m * 4)
    val b = nBatches
    nBatches += 1
    kinds(b) = kind
    textures(b) = texture
    counts(b) = 0
    val c = b * 4
    clips(c) = if inside then 0 else clipX0
    clips(c + 1) = if inside then 0 else clipY0
    clips(c + 2) = if inside then width else clipX1
    clips(c + 3) = if inside then height else clipY1
    java.util.Arrays.fill(grid, gridOf(b), gridOf(b) + gridRows, 0L)
    b

  // ---- 仕上げ ----
  /** 図形をバッチごとに並べ直す。以後 `data` と `batches` を読める。 */
  def finish(): Unit =
    if out.length < n * Stride then out = new Array[Int](words.length)
    if starts.length < nBatches then
      starts = new Array[Int](kinds.length)
      table = new Array[Int](kinds.length * BatchWords)
    var b = 0
    var first = 0
    while b < nBatches do
      starts(b) = first
      val t = b * BatchWords
      val c = b * 4
      table(t) = kinds(b)
      table(t + 1) = textures(b)
      table(t + 2) = first
      table(t + 3) = counts(b)
      table(t + 4) = clips(c)
      table(t + 5) = clips(c + 1)
      table(t + 6) = clips(c + 2) - clips(c)
      table(t + 7) = clips(c + 3) - clips(c + 1)
      first += counts(b)
      b += 1
    var i = 0
    while i < n do
      val o = owner(i)
      System.arraycopy(words, i * Stride, out, starts(o) * Stride, Stride)
      starts(o) += 1
      i += 1

  def surfaceWidth: Int  = width
  def surfaceHeight: Int = height
  /** 図形の数。 */
  def count: Int = n
  def batchCount: Int = nBatches
  /** バッチ順に並んだインスタンスデータ (先頭の `count * Stride` 個が有効)。 */
  def data: Array[Int] = out
  /** バッチの表。1 つにつき `BatchWords` 個: 種類, テクスチャ, 先頭の図形, 図形の数, scissor の x, y, 幅, 高さ。 */
  def batches: Array[Int] = table

  // ---- 確認用 ----
  /** 仕上げた並びで i 番目の図形の矩形。 */
  def rectAt(i: Int): (Float, Float, Float, Float) =
    val at = i * Stride
    (intBitsToFloat(out(at)), intBitsToFloat(out(at + 1)), intBitsToFloat(out(at + 2)), intBitsToFloat(out(at + 3)))
  /** 仕上げた並びで i 番目の図形の色 (0xRRGGBBAA)。 */
  def fillAt(i: Int): Int = Integer.reverseBytes(out(i * Stride + 8))
  def borderAt(i: Int): Int = Integer.reverseBytes(out(i * Stride + 9))
  def paramAt(i: Int, k: Int): Float = intBitsToFloat(out(i * Stride + 10 + k))

object Scene:
  /** 図形 1 つの語数: 矩形 4, 切り出し 4, 塗り 1, 枠の色 1, パラメータ 4。 */
  inline val Stride = 14
  inline val BatchWords = 8

  /** 四角・角丸・枠・画像。パラメータは 角の半径, 枠の幅, 不透明度, 画像なら 1。 */
  inline val KindShape = 0
  /** 文字。切り出しは字形の板 (`GlyphPages`) の中の画素。パラメータは 板の番号, 線の縁にあたる値, 値の差 1 が何 px か, 不透明度。 */
  inline val KindText  = 1

  inline val NoTexture = -1
  /** `open` が、もう描き足せないときに返す番号。 */
  inline val Closed = -1

  // 上限の既定値 (SPEC §6.2)。ふつうの画面では届かない
  inline val MaxShapes = 1_048_576
  inline val MaxDraws  = 4096
  inline val MaxCover  = 256
  /** 小さな面でも、塗る量はこの画素数の面があるものとして許す。 */
  private inline val MinSurface = 1_048_576L

  /** 格子の 1 マスの高さ (px)。横は画面幅の 1/64。 */
  private inline val CellH = 8
  /** さかのぼるバッチの数。 */
  private inline val Lookback = 16
