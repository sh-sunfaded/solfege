import java.io.File
import java.nio.file.Files
import scala.jdk.CollectionConverters._

/** 「コンパイルエラーになること」の検査。`// E029` のような印を付けた行と、実際のエラーの行・番号を突き合わせる。 */
object NegativeCheck {
  private val Mark = """//\s*(E\d{3})\b""".r
  private val Code = """\[(E\d{3})\]""".r

  def run(sources: Seq[File], result: sbt.Result[?]): Unit = {
    val want = (for {
      f <- sources
      (line, i) <- Files.readAllLines(f.toPath).asScala.zipWithIndex
      m <- Mark.findFirstMatchIn(line)
    } yield s"${f.getName}:${i + 1} ${m.group(1)}").sorted
    val got = result match {
      case sbt.Result.Value(_) => Nil
      case sbt.Result.Inc(inc) =>
        val problems = failures(inc).flatMap(_.problems.toSeq).filter(_.severity == xsbti.Severity.Error)
        problems.map { p =>
          val name = p.position.sourceFile.map[String](_.getName).orElse("?")
          val line = p.position.line.map[String](_.toString).orElse("?")
          // 番号 (diagnosticCode) は sbt 2 のキャッシュから読み戻すと消えるので、表示用の文から取る
          val code = p.rendered.map[String](r => Code.findFirstMatchIn(r).fold("?")(_.group(1))).orElse("?")
          s"$name:$line $code"
        }.distinct.sorted
    }
    if (want.isEmpty) sys.error("負例に印が 1 つもない")
    if (got != want) sys.error(s"負例の結果が違う\n  期待: ${want.mkString(", ")}\n  実際: ${got.mkString(", ")}")
    println(s"負例 ${want.length} 件がすべて狙った理由で落ちた: ${want.mkString(", ")}")
  }

  private def failures(i: sbt.Incomplete): Seq[xsbti.CompileFailed] =
    i.directCause.collect { case c: xsbti.CompileFailed => c }.toSeq ++ i.causes.flatMap(failures)
}
