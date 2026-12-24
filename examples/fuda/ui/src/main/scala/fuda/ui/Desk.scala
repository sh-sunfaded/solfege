package fuda.ui

import fuda.Contract
import fuda.Contract.{Phase, Table}
import solfege.ir.*
import solfege.ui.*

/** ゲームから届く値と、場所の決め方。画面を作るときに 1 度だけ作る。 */
final class Desk:
  private def int(i: Int): Signal[Int] = Contract.table.int(i)
  val scene    = int(Table.Scene)
  val stage    = int(Table.Stage)
  val phase    = int(Table.Phase)
  val breath   = int(Table.Breath)
  val myHp     = int(Table.MyHp)
  val myGuard  = int(Table.MyGuard)
  val myPower  = int(Table.MyPower)
  val myWeak   = int(Table.MyWeak)
  val foeHp    = int(Table.FoeHp)
  val foeGuard = int(Table.FoeGuard)
  val foePower = int(Table.FoePower)
  val foeWeak  = int(Table.FoeWeak)
  val foeOpen  = int(Table.FoeOpen)
  val foeCurse = int(Table.FoeCurse)
  val next     = int(Table.Next)
  val threat   = int(Table.Threat)
  val foeJolt  = int(Table.FoeJolt)
  val myJolt   = int(Table.MyJolt)
  val foeShown = int(Table.FoeShown)
  val turns    = int(Table.Turns)
  val paused   = Contract.table.bool(Table.Paused)
  val piles    = Contract.piles.signal

  val mine: Signal[Boolean] = phase.map(_ == Phase.Mine.ordinal)
  val might: Might = Might.fighting(myPower, myWeak, foeOpen, myGuard)
  val hints: Hints = Hints()

  // ---- 場所。後ろの絵 (1280 × 720) は、窓を覆うように拡大して中央に置く ----
  val w: Signal[Float] = Ui.surface.map(_.x)
  val h: Signal[Float] = Ui.surface.map(_.y)
  val zoom: Signal[Float] = w.combineWith(h)((a, b) => math.max(a / 1280f, b / 720f))
  /** 絵の中の場所に当たる、画面の場所。 */
  def across(x: Float): Signal[Float] = w.combineWith(zoom)((a, k) => a / 2f + (x - 640f) * k)
  def down(y: Float): Signal[Float]   = h.combineWith(zoom)((b, k) => b / 2f + (y - 360f) * k)
