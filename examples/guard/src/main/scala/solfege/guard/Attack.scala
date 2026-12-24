package solfege.guard

import solfege.game.Input
import solfege.ir.*

/** パッチの書き手。要素は 0 からの番号で指す。 */
final class Pen(gen: Int):
  val base: Id  = Id.layer(gen, Layer.Base)
  val popup: Id = Id.layer(gen, Layer.Popup)
  def id(i: Int, slot: Int = 0): Id = Id.make(gen, slot, Layer.Count + i)
  def add(i: Int, parent: Id, at: Int, kind: NodeKind = NodeKind.Box, slot: Int = 0): Patch = Patch.Add(id(i, slot), parent, at, kind)
  def set[V](i: Int, prop: Prop[?, V], v: V)(using Bits[V]): Patch = Patch.set(id(i), prop, v)
  def write(i: Int, s: String): Patch = Patch.text(id(i), Props.TextContent, s)
  /** 親の左上から (x, y) の所に、w × h で置く。 */
  def place(i: Int, x: Int, y: Int, w: Int, h: Int): Iterator[Patch] = Iterator(
    set(i, Props.PositionType, Position.Absolute), set(i, Props.Left, Dim.px(x.toFloat)), set(i, Props.Top, Dim.px(y.toFloat)),
    set(i, Props.Width, Dim.px(w.toFloat)), set(i, Props.Height, Dim.px(h.toFloat))
  )

/** 手順は守るが、host の仕事をできるだけ増やそうとする UI。 */
abstract class Attack(val name: String):
  /** 画面を作るパッチ。1 フレームに送れない量なら、何フレームかに分けて送る。 */
  def build(p: Pen): Iterator[Patch]
  /** 画面ができてから n 回目のフレームで送るもの。 */
  def each(p: Pen, n: Int): Iterator[Patch] = Iterator.empty
  /** 同じフレームに届く入力。 */
  def input(n: Int): Seq[Input] = Nil
  /** 画面ができてから続けるフレームの数。 */
  def frames: Int = 12
  /** 続けるのは、長くてもこの秒数まで。 */
  def seconds: Int = 4
  /** この UI のために host が使ってよいメモリ (MiB)。wasm の側の上限 (`HostConfig.memoryLimitMiB`) とは別。 */
  def memory: Int = 256
  /** 1 フレームおきに出力をあふれさせ、画面全体を送り直す。そのときは `build` だけを使う。 */
  def resend: Boolean = false
  def limits: Limits = Limits()
  /** ゲームが登録しておく画像の数。1 枚は 1 MiB。 */
  def images: Int = 0
  /** GPU が、画像を 1 枚も受け取らないか。 */
  def unplaceable: Boolean = false
  /** 字詰めの表が大きいフォントを使うか。 */
  def kerned: Boolean = false
  /** 上限を超えるので断られるはずのもの。エラーの文に含まれる言葉。 */
  def refused: Option[String] = None
