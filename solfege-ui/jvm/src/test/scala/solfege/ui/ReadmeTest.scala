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

  /** README の i 番目 (0 から) の Scala の例が、このファイルにそのまま (字下げだけ変えて) あること。 */
  private def same(i: Int, indent: String): Unit =
    val sample = file("README.md").split("```scala\n")(i + 1).split("```")(0)
    val here   = file("solfege-ui/jvm/src/test/scala/solfege/ui/ReadmeTest.scala")
    assert(here.contains(sample.linesIterator.map(l => if l.isEmpty then l else indent + l).mkString("\n")), s"README の $i 番目のコード例と違う")

  test("README の例が動き、README の本文と一致する") {
    same(0, "  ")
    val h = new Harness(Main)
    h.frame()()
    assertEquals(h.texts(), Vector("HP 0 / 0", "回復"))
    h.click(h.base.child(2).id): Unit
    assertEquals(h.notices, Vector(Notice.App(0x1001, 10L, 0L, 0L))) // 「回復」の通知だけ。範囲外の値の報告などは無い
  }

  object Settings extends SolfegeApp:
    val config    = NumTopic(1, 1)
    val setVolume = AppEvent[Int](0x1002)
    val saved     = AppEvent[Unit](0x1003)
    def volume    = config.int(0)
    def view(): Element =
      val page  = Var(0)                               // UI だけが使う状態
      val quiet = Var(false)
      column(
        gap := 12.px,
        tabBar(page, Seq("音", "画面")),
        checkbox("後ろにあるときは鳴らさない", quiet),
        // ゲームが持つ値は、見せる値と、変えたいことの届け先を渡す。ゲームが topic を変えると、つまみが動く
        slider(Editable(volume.map(_.toFloat), v => setVolume.emit(v.toInt)), 0f, 100f, 5f),
        button("決定", backgroundColor := Color.rgb(0x3c9c70), onClick --> (_ => saved.emit(())))
      )

  test("README の基本ウィジェットの例が動き、README の本文と一致する") {
    same(1, "      ")
    val h = new Harness(Settings)
    h.frame()()
    val (tabs, check, slide, ok) = (h.base.child(0), h.base.child(1), h.base.child(2), h.base.child(3))
    assertEquals(h.texts(), Vector("音", "画面", "後ろにあるときは鳴らさない", "決定"))
    assertEquals(tabs.childCount, 2)
    assertEquals(ok.get(Props.BackgroundColor), Color.rgb(0x3c9c70))
    // UI が持つ値は押せば変わる
    h.frame()(assert(h.click(check.id)))
    assertEquals(check.child(0).child(0).f32(Props.Opacity), 1f)
    // ゲームが持つ値は、変えたいことが届くだけ
    h.frame()(assert(h.send(Event.KeyDown(slide.id, KeyCode.Right, false, Mods.none))))
    assertEquals(h.notices, Vector(Notice.App(0x1002, 5L, 0L, 0L)))
    h.frame()(assert(h.click(ok.id)))
    assertEquals(h.notices.last, Notice.App(0x1003, 0L, 0L, 0L))
  }
