package solfege.ui

import scala.quoted.*

import solfege.ir.Utf8

/** `fmt"..."` の展開。
  *
  * 固定部分はコンパイル時に UTF-8 へ直して i64 の定数にする。呼び出し箇所ごとにクラスが 1 つでき、
  * 実行時に作るのは「書式 1 つ + 差し込み 1 つにつき 1 つ」のオブジェクトだけになる (配列も変換も要らない)。
  */
object FmtMacro:
  def expand(sc: Expr[StringContext], args: Expr[Seq[TextArg]])(using Quotes): Expr[TextFormat] =
    import quotes.reflect.report
    (sc, args) match
      case ('{ StringContext(${ Varargs(Exprs(raw)) }*) }, Varargs(as)) =>
        val parts = raw.map { p =>
          try StringContext.processEscapes(p)
          catch case e: StringContext.InvalidEscapeException => report.errorAndAbort(s"エスケープが不正です: ${e.getMessage}", sc)
        }
        bind(parts.toList, as.toList, Nil)
      case _ => report.errorAndAbort("fmt は fmt\"...\" の形でだけ使えます")

  /** 差し込みを 1 度だけ評価して名前を付ける。 */
  private def bind(parts: List[String], rest: List[Expr[TextArg]], done: List[Expr[TextArg]])(using Quotes): Expr[TextFormat] =
    rest match
      case a :: more => '{ val arg = $a; ${ bind(parts, more, 'arg :: done) } }
      case Nil       => make(parts, done.reverse)

  private def make(parts: List[String], args: List[Expr[TextArg]])(using Quotes): Expr[TextFormat] =
    val writes = parts.zipWithIndex.flatMap((p, i) => literal(p) ++ args.lift(i).map(a => '{ $a.write() }))
    '{
      new TextFormat:
        def write(): Unit = ${ Expr.block(writes, '{ () }) }
        def linkTo(step: Int): Int = ${ args.foldLeft('{ 0 })((n, a) => '{ $n + $a.linkTo(step) }) }
    }

  /** 8 バイトずつの定数にする。 */
  private def literal(s: String)(using Quotes): List[Expr[Unit]] =
    Utf8.encode(s).grouped(8).map { bs =>
      val w = bs.zipWithIndex.foldLeft(0L) { case (acc, (b, i)) => acc | ((b & 0xffL) << (i * 8)) }
      '{ TextBuf.lit(${ Expr(w) }, ${ Expr(bs.length) }) }
    }.toList
