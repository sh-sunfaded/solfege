package solfege.game

import scala.collection.mutable.ArrayBuffer

import solfege.ir.TreeNode

/** 要素の集まり。番号で引くので、足すのも探すのも外すのも、入っている数によらず同じ手間で済む。
  *
  * 要素の数は UI が決めるので、ここを並びの中から探すと、1 フレームの手間が要素の数の 2 乗になる。
  *
  * 1 つの番号には 1 つしか入らない。同じ番号の別の要素を足すと入れ替わる (前のものは、もう木にいない)。
  */
private[game] final class NodeSet:
  private val items = ArrayBuffer.empty[TreeNode]
  private var place = new Array[Int](64) // 番号 → items の中の位置 + 1。0 なら、いない

  def length: Int = items.length
  def nonEmpty: Boolean = items.nonEmpty
  def foreach(f: TreeNode => Unit): Unit = items.foreach(f)
  def toVector: Vector[TreeNode] = items.toVector

  def has(n: TreeNode): Boolean =
    val at = placeOf(n)
    at > 0 && (items(at - 1) eq n)

  private def placeOf(n: TreeNode): Int = if n.index < place.length then place(n.index) else 0

  def add(n: TreeNode): Unit =
    val i = n.index
    if i >= place.length then place = java.util.Arrays.copyOf(place, math.max(i + 1, place.length * 2))
    if place(i) > 0 then items(place(i) - 1) = n
    else
      items += n
      place(i) = items.length

  /** 外す。空いた所には、いちばん後ろのものが入る。 */
  def remove(n: TreeNode): Unit = if has(n) then
    val at   = placeOf(n)
    val last = items.remove(items.length - 1)
    place(n.index) = 0
    if last ne n then
      items(at - 1) = last
      place(last.index) = at

  /** 条件に合うものだけを、並びを変えずに残す。 */
  def retain(p: TreeNode => Boolean): Unit =
    var kept = 0
    var i    = 0
    while i < items.length do
      val n = items(i)
      place(n.index) = 0
      if p(n) then
        items(kept) = n
        kept += 1
        place(n.index) = kept
      i += 1
    items.takeInPlace(kept): Unit

  def clear(): Unit =
    items.foreach(n => place(n.index) = 0)
    items.clear()
