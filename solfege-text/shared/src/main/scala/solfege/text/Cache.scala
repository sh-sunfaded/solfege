package solfege.text

import scala.reflect.ClassTag

/** 四捨五入。`math.round` と違って関数を呼ばない (字形ごとに使うので効く)。 */
private[text] inline def rounded(v: Float): Int =
  val t = v + 0.5f
  val i = t.toInt
  if i > t then i - 1 else i

/** 忘れてもよいものを、Long のキーで引く表。ないキーには none を返す。字形ごとに引くので、箱も閉包も作らない。
  *
  * 1 つのキーを置けるのは、キーで決まる場所から続く `Reach` 個の中だけ。そこがすべてふさがっていたら、前からあるものを 1 つ忘れて
  * 入れ替える。キーのもとは UI が決めるので、1 か所に集まるものばかりを選ぶこともできる。それでも、1 回に見るのは `Reach` 個まで、
  * 置き場は most 個 (2 の累乗) までで済む。
  */
private[text] final class Cache[A <: AnyRef: ClassTag](none: A, most: Int):
  import Cache.*
  private var keys   = new Array[Long](Initial)
  private var values = blank(Initial)
  private var n      = 0

  /** 入っている数。 */
  def size: Int = n
  /** 置き場の数。 */
  def capacity: Int = keys.length
  /** 入っているものの大きさの和 (計測用)。 */
  def total(size: A => Int): Long = values.iterator.filter(_ ne none).map(size(_).toLong).sum

  def apply(key: Long): A =
    val i = find(key)
    if keys(i) == key then values(i) else none

  /** none を入れてはならない (消すときは `retain`)。 */
  def update(key: Long, v: A): Unit =
    if (n + 1) * 2 > capacity && capacity < most then rebuild(capacity * 2, _ => true)
    val i = find(key)
    if values(i) eq none then n += 1
    keys(i) = key
    values(i) = v

  /** 条件に合うものだけを残す。 */
  def retain(p: A => Boolean): Unit = rebuild(capacity, p)

  def clear(): Unit =
    keys = new Array[Long](Initial)
    values = blank(Initial)
    n = 0

  /** key のある場所。なければ、入れるべき場所: 空き、それもなければ最初に見た場所。 */
  private def find(key: Long): Int =
    val mask  = keys.length - 1
    val first = ((key * 0x9e3779b97f4a7c15L) >>> java.lang.Long.numberOfLeadingZeros(mask)).toInt
    var i     = first
    var left  = Reach
    while left > 0 && !(values(i) eq none) && keys(i) != key do
      i = (i + 1) & mask
      left -= 1
    if left > 0 then i else first

  private def rebuild(size: Int, p: A => Boolean): Unit =
    val ks = keys
    val vs = values
    keys = new Array[Long](size)
    values = blank(size)
    n = 0
    var i = 0
    while i < ks.length do
      if !(vs(i) eq none) && p(vs(i)) then update(ks(i), vs(i))
      i += 1

  private def blank(size: Int): Array[A] =
    val a = new Array[A](size)
    var i = 0
    while i < size do
      a(i) = none
      i += 1
    a

private[text] object Cache:
  private inline val Initial = 256
  /** 1 回に見る数。半分まで埋まっていても、ふつうのキーで足りなくなるのは 10 万回に 1 回もない。 */
  inline val Reach = 64
