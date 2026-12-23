package solfege.ir

import scala.compiletime.testing.typeCheckErrors

/** コンパイル時契約違反デモ (SPEC §11 I1)。下の各コードはコンパイルエラーにならなければならない。
  *
  * sealed の扱い漏れ (E029) は型検査の後の段階で出るので、`irNegative / checkNegative` が別に確かめる。
  */
class ContractTest extends munit.FunSuite:
  private def rejected(errs: List[scala.compiletime.testing.Error], mustMention: String): Unit =
    assert(errs.nonEmpty, "コンパイルが通ってしまった")
    assert(errs.exists(_.message.contains(mustMention)), errs.map(_.message).mkString("\n"))

  test("正しい書き方は通る (対照)") {
    assertEquals(typeCheckErrors("""
      val id = Id.make(1, 1, 3)
      Patch.set(id, Props.Width, Dim.px(10f))
      Patch.setIn(id, Props.BackgroundColor, StyleState.Hover, Color.White)
      Patch.text(id, Props.TextContent, "x")
    """), Nil)
  }

  test("プロパティに違う型の値は入れられない") {
    rejected(typeCheckErrors("Patch.set(Id.make(1, 1, 3), Props.Width, Color.White)"), "Dim")
    rejected(typeCheckErrors("Patch.set(Id.make(1, 1, 3), Props.BackgroundColor, 0xff0000ff)"), "Color")
    rejected(typeCheckErrors("Patch.set(Id.make(1, 1, 3), Props.AlignItems, Justify.Center)"), "Align")
  }

  test("レイアウト系に状態 (hover など) の上書きは書けない") {
    rejected(typeCheckErrors("Patch.setIn(Id.make(1, 1, 3), Props.Width, StyleState.Hover, Dim.px(1f))"), "PaintProp")
  }

  test("transition は見た目のプロパティだけ") {
    rejected(typeCheckErrors("Patch.transition(Id.make(1, 1, 3), Props.Height, 100, Easing.Linear)"), "PaintProp")
  }

  test("文字列プロパティと数値プロパティは混ぜられない") {
    rejected(typeCheckErrors("""Patch.text(Id.make(1, 1, 3), Props.Width, "x")"""), "StrProp")
    rejected(typeCheckErrors("""Patch.set(Id.make(1, 1, 3), Props.TextContent, "x")"""), "Prop")
  }

  test("生の Long は Id として使えない") {
    rejected(typeCheckErrors("Patch.Remove(42L)"), "Id")
  }

  test("検査を通さない生値のパッチはモジュールの外から作れない (名前は見えても private[ir])") {
    // 同じパッケージ内のこのテストからは見えるので、外側のパッケージのテストで確かめる
    assert(ContractOutside.rawPatchRejected.nonEmpty)
    assert(ContractOutside.newPropRejected.nonEmpty)
  }

  test("入力イベントを通知として送れない (Event と Notice は別の型)") {
    rejected(typeCheckErrors("NoticeCodec.encode(Event.AppFocus(true))"), "Notice")
    rejected(typeCheckErrors("EventCodec.encode(Notice.App(0x1000, 0L, 0L, 0L))"), "Event")
  }

  test("topic の値の型が違うとエラー") {
    rejected(typeCheckErrors("""
      val t = Topic[Int](1, 0)
      val c: StateCodec[String] = t.codec
    """), "StateCodec")
  }

object ContractOutside:
  val rawPatchRejected: List[scala.compiletime.testing.Error] = outside.OutsideIr.rawPatch
  val newPropRejected: List[scala.compiletime.testing.Error]  = outside.OutsideIr.newProp
