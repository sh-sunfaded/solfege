package negative

import solfege.ir.*

/** 種類を足したときの扱い漏れは、コンパイルが通らないことで見つかる (SPEC §4)。
  * 印を付けた行だけが、その番号のエラーで落ちること (`sbt irNegative/checkNegative`)。
  */
object Exhaustive:
  def patch(p: Patch): Int = p match // E029
    case Patch.Remove(_) => 0
    case Patch.Move(_, _, _) => 1

  def event(e: Event): Int = e match // E029
    case Event.PointerDown(_, _, _) => 0
    case Event.AppFocus(_) => 1

  def notice(n: Notice): Int = n match // E029
    case Notice.App(_, _, _, _) => 0

  def kind(k: NodeKind): Int = k match // E029
    case NodeKind.Box => 0
    case NodeKind.Text => 1

  def request(r: HostRequest): Int = r match // E029
    case HostRequest.Focus(_) => 0

  /** 対照: 全部書けば通る。 */
  def layer(l: Layer): Int = l match
    case Layer.Base    => 0
    case Layer.Popup   => 1
    case Layer.Tooltip => 2
