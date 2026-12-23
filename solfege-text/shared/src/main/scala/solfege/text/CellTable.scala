package solfege.text

/** 四捨五入。`math.round` と違って関数を呼ばない (字形ごとに使うので効く)。 */
private[text] inline def rounded(v: Float): Int =
  val t = v + 0.5f
  val i = t.toInt
  if i > t then i - 1 else i

/** Long から `Cell` を引く表。ないキーには `Cell.unknown` を返す。字形ごとに引くので、箱も閉包も作らない。 */
private[text] final class CellTable:
  private var keys  = new Array[Long](CellTable.Initial)
  private var cells = CellTable.empty(CellTable.Initial)
  private var n     = 0

  def size: Int = n

  def apply(key: Long): Cell =
    var i = slot(key)
    while !(cells(i) eq Cell.unknown) && keys(i) != key do i = (i + 1) & (keys.length - 1)
    cells(i)

  /** `Cell.unknown` を入れてはならない (消すときは `retain`)。 */
  def update(key: Long, c: Cell): Unit =
    if (n + 1) * 2 > keys.length then rebuild(keys.length * 2, (_, _) => true)
    var i = slot(key)
    while !(cells(i) eq Cell.unknown) && keys(i) != key do i = (i + 1) & (keys.length - 1)
    if cells(i) eq Cell.unknown then n += 1
    keys(i) = key
    cells(i) = c

  /** 条件に合うものだけを残す。 */
  def retain(p: (Long, Cell) => Boolean): Unit = rebuild(keys.length, p)

  def clear(): Unit =
    keys = new Array[Long](CellTable.Initial)
    cells = CellTable.empty(CellTable.Initial)
    n = 0

  private def rebuild(capacity: Int, p: (Long, Cell) => Boolean): Unit =
    val ks = keys
    val cs = cells
    keys = new Array[Long](capacity)
    cells = CellTable.empty(capacity)
    n = 0
    var i = 0
    while i < ks.length do
      if !(cs(i) eq Cell.unknown) && p(ks(i), cs(i)) then update(ks(i), cs(i))
      i += 1

  private def slot(key: Long): Int = ((key * 0x9e3779b97f4a7c15L) >>> 32).toInt & (keys.length - 1)

private object CellTable:
  private inline val Initial = 256 // 2 の累乗
  private def empty(n: Int): Array[Cell] =
    val a = new Array[Cell](n)
    var i = 0
    while i < n do
      a(i) = Cell.unknown
      i += 1
    a
