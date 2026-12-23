package solfege.game

import solfege.ir.{TreeNode, Vec2}
import solfege.layout.Measure
import solfege.text.TextEngine

/** レイアウトに文字の寸法を教える。 */
final class TextMeasure(text: TextEngine) extends Measure:
  def apply(n: TreeNode, maxWidth: Float): Vec2 = text.measure(n, maxWidth)
  override def baseline(n: TreeNode, width: Float): Float = text.baseline(n, width)
