package solfege.i5

import solfege.ir.*
import solfege.layout.Measure

/** 検査用の文字。`30,20,40x14` は、幅 30・20・40、高さ 10・10・14 の語が並んだもの。入りきらなければ次の行へ送る。
  *
  * ブラウザーでは、同じ大きさの inline-block を並べて測る。
  */
object Words extends Measure:
  /** 小数の誤差で行が変わらないようにする遊び (本物の文字組みと同じ)。 */
  private inline val Slack = 0.015625f

  private final case class Word(w: Float, h: Float)

  private def words(n: TreeNode): Vector[Word] = n.text.toString.split(",").toVector.filter(_.nonEmpty).map { t =>
    t.split("x") match
      case Array(w, h) => Word(w.toFloat, h.toFloat)
      case _           => Word(t.toFloat, 10f)
  }

  /** 行ごとの (幅, 高さ)。 */
  private def lines(n: TreeNode, width: Float): Vector[(Float, Float)] =
    words(n).foldLeft(Vector.empty[(Float, Float)]) {
      case (done :+ ((w, h)), word) if w + word.w <= width + Slack => done :+ (w + word.w, math.max(h, word.h))
      case (done, word)                                    => done :+ (word.w, word.h)
    }

  def apply(n: TreeNode, maxWidth: Float): Vec2 =
    val ls = lines(n, maxWidth)
    Vec2.of(ls.map(_._1).maxOption.getOrElse(0f), ls.map(_._2).sum)
  override def baseline(n: TreeNode, width: Float): Float = lines(n, width).headOption.fold(0f)(_._2)
