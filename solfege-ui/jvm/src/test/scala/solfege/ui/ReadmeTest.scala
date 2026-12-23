package solfege.ui

import java.nio.file.{Files, Paths}

import solfege.ir.*

/** README.md に載せているコードがそのまま動くこと。README を直したらここも直す。 */
class ReadmeTest extends munit.FunSuite:
  object Main extends SolfegeApp:
    val hp   = NumTopic(0, 2)                    // ゲームから届く状態 (hp, 最大 hp)
    val heal = AppEvent[Int](0x1001)             // ゲームへ送るイベント

    def view(): Element =
      val ratio = hp.int(0).combineWith(hp.int(1))((h, m) => if m > 0 then h.toFloat / m else 0f)
      column(
        padding := 8.px,
        text(fmt"HP ${hp.int(0)} / ${hp.int(1)}", fontSize := 20f),
        box(height := 6.px, width <-- ratio.map(r => (r * 100f).pct), backgroundColor := Color.rgb(0x40c060)),
        box(hover(backgroundColor) := Color.rgb(0x404060), onClick --> (_ => heal.emit(10)), text("回復"))
      )

  /** リポジトリの根 (テストの作業ディレクトリはビルドツールの都合で変わるので、上へたどる)。 */
  private def file(name: String): String =
    val root = Iterator.iterate(Paths.get("").toAbsolutePath)(_.getParent).takeWhile(_ != null)
      .find(d => Files.exists(d.resolve("SPEC.md"))).getOrElse(fail("リポジトリの根が見つからない"))
    Files.readString(root.resolve(name)).replace("\r\n", "\n")

  test("README の例が動き、README の本文と一致する") {
    val sample = file("README.md").split("```scala\n")(1).split("```")(0)
    val here   = file("solfege-ui/jvm/src/test/scala/solfege/ui/ReadmeTest.scala")
    assert(here.contains(sample.linesIterator.map(l => if l.isEmpty then l else "  " + l).mkString("\n")), "README のコード例と違う")

    val h = new Harness(Main)
    h.frame()()
    assertEquals(h.texts(), Vector("HP 0 / 0", "回復"))
    h.click(h.base.child(2).id): Unit
    assertEquals(h.notices, Vector(Notice.App(0x1001, 10L, 0L, 0L))) // 「回復」の通知だけ。範囲外の値の報告などは無い
  }
