package solfege.ui

import scala.compiletime.testing.typeCheckErrors
import scala.util.Random

import solfege.ir.*

class RxTest extends munit.FunSuite:
  /** 素のグラフだけを使うテスト。 */
  private def graph[A](body: => A): A =
    Port.reset()
    UiErrors.reset()
    UiErrors.beginFrame()
    Rx.reset()
    Rx.within(Rx.newOwner(-1))(body)

  test("同じ Var へ書くエフェクトが何個あっても、下流の計算は 1 回") {
    Harness(box()): Unit
    Rx.within(Rx.newOwner(-1)) {
      val src = Vector.fill(200)(Var(0))
      val sum = Var(0L)
      var computed = 0
      var seen = List.empty[Long]
      src.foreach(_.foreach(v => sum.update(_ + v)))
      val shown = sum.map { v =>
        computed += 1
        v * 2
      }
      shown.foreach(v => seen ::= v)
      Rx.flush()
      computed = 0
      seen = Nil
      src.foreach(_.set(3))
      Rx.flush()
      assertEquals(seen, List(1200L))
      assertEquals(computed, 1)
    }
  }

  test("数値と参照の Signal: map / combineWith / combine / now") {
    graph {
      val a = Var(1)
      val b = a.map(_ * 2)
      val c = a.combineWith(b)(_ + _)
      val d = Signal.combine(a, b, c)((x, y, z) => s"$x-$y-$z")
      assertEquals((b.now(), c.now(), d.now()), (2, 3, "1-2-3"))
      a.set(10)
      // ハンドラの中と同じく、flush 前でも最新の値が読める
      assertEquals((b.now(), c.now(), d.now()), (20, 30, "10-20-30"))
      a.update(_ + 1)
      assertEquals(c.now(), 33)
      assertEquals(Var(1.5).map(_ * 2).now(), 3.0)
      assertEquals(Var(1.5f).map(_ * 2).now(), 3.0f)
      assertEquals(Var(true).map(!_).now(), false)
      assertEquals(Var(Color.White).map(_.withAlpha(0)).now(), Color.rgba(0xffffff00))
      assertEquals(Var(Align.Center).map(x => if x == Align.Center then Align.End else x).now(), Align.End)
      assertEquals(Signal.const(7L).now(), 7L)
    }
  }

  test("不透明型の値は、companion の定数もその場の式も、そのまま渡せる") {
    graph {
      val Red = Color.rgb(0xff0000)
      val a   = Var(1)
      val ink = a.map(x => if x > 0 then Red else Color.Transparent)
      assertEquals(ink.now(), Red)
      a.set(0)
      assertEquals(ink.now(), Color.Transparent)
      val mix = a.combineWith(ink)((x, c) => if x > 0 then c else if x < 0 then Color.White else Red)
      assertEquals(mix.now(), Red)
      val v = Var(Color.White)
      v.set(if a.now() > 0 then Red else Color.Black)
      v.update(c => if c == Red then c else Color.Transparent)
      assertEquals(v.now(), Color.Transparent)
      assertEquals(a.map(x => if x > 0 then Dim.auto else Dim.px(4f)).now(), Dim.px(4f))
      assertEquals(a.map(x => if x > 0 then Vec2.of(1f, 2f) else Vec2.zero).now(), Vec2.zero)
      val fixed = List(backgroundColor := Color.White, backgroundColor.hover := (if a.now() > 0 then Color.Black else Color.Transparent))
      assertEquals(fixed.length, 2)
    }
  }

  test("ダイヤモンド依存で中間状態を見せず、1 回だけ計算する") {
    graph {
      val a = Var(1)
      val b = a.map(_ + 1)
      val c = b.map(_ * 10)
      var seen = List.empty[(Int, Int)]
      var runs = 0
      val d = a.combineWith(c) { (x, y) =>
        runs += 1
        x * 1000 + y
      }
      a.combineWith(d)((x, y) => (x, y)).foreach(p => seen = p :: seen)
      (2 to 5).foreach { i =>
        a.set(i)
        Rx.flush()
      }
      assertEquals(seen.reverse, (1 to 5).toList.map(i => (i, i * 1000 + (i + 1) * 10)))
      assertEquals(runs, 5)
    }
  }

  test("値が変わらなければ下流は動かない") {
    graph {
      val a = Var(1)
      val parity = a.map(_ % 2)
      var n = 0
      parity.foreach(_ => n += 1)
      Seq(3, 5, 7).foreach { i =>
        a.set(i)
        Rx.flush()
      }
      assertEquals(n, 1)
      a.set(8)
      Rx.flush()
      assertEquals(n, 2)
    }
  }

  test("スコープを破棄すると購読も辺もノードも残らない") {
    graph {
      val a = Var(0)
      val base = (Rx.nodeCount, Rx.edgeCount, Rx.ownerCount)
      var n = 0
      (0 until 100).foreach { _ =>
        val o = Rx.newOwner(Rx.currentOwner)
        Rx.within(o) {
          val inner = Rx.newOwner(o)
          Rx.within(inner)(a.map(_ + 1).foreach(_ => n += 1))
          a.map(_.toString).foreach(_ => n += 1)
        }
        a.update(_ + 1) // 更新待ちのまま破棄されても安全
        Rx.dispose(o)
      }
      Rx.flush()
      assertEquals(n, 200)
      assertEquals((Rx.nodeCount, Rx.edgeCount, Rx.ownerCount), base)
    }
  }

  test("破棄済みの Signal を使うと例外 (黙って別の値を読まない)") {
    graph {
      val o = Rx.newOwner(Rx.currentOwner)
      val leaked = Rx.within(o)(Var(1))
      Rx.dispose(o)
      intercept[IllegalStateException](leaked.now())
      intercept[IllegalStateException](leaked.set(2))
      intercept[IllegalStateException](leaked.map(_ + 1))
    }
    Rx.reset()
    intercept[IllegalStateException](Var(1)) // スコープの外
  }

  test("例外は前の値を保って報告し、ほかの更新は続く (F9)") {
    graph {
      val a = Var(1)
      val bad = a.map(x => if x == 2 then throw new RuntimeException("boom") else x)
      val good = a.map(_ * 2)
      var seen = List.empty[Int]
      good.foreach(v => seen = v :: seen)
      a.foreach(x => if x == 3 then throw new IllegalArgumentException("effect"))
      a.set(2)
      Rx.flush()
      assertEquals((bad.now(), good.now(), seen), (1, 4, List(4, 2)))
      a.set(3)
      Rx.flush()
      assertEquals((bad.now(), good.now(), seen), (3, 6, List(6, 4, 2)))
      val sites = Port.notices.toList.map(w => NoticeCodec.decode(w.kind, w.target, w.a, w.b)).collect { case Notice.UiError(_, s, _, h) => (s, h) }
      assertEquals(sites, List(
        (UiErrorSite.Signal, Fnv.string("java.lang.RuntimeException")),
        (UiErrorSite.Effect, Fnv.string("java.lang.IllegalArgumentException"))))
    }
  }

  test("収束しない更新は打ち切って報告する") {
    graph {
      val a = Var(0)
      a.foreach(x => if x > 0 then a.set(x + 1))
      a.set(1)
      Rx.flush()
      assert(!Rx.hasPending)
      assert(Port.notices.exists(w => NoticeCodec.decode(w.kind, w.target, w.a, w.b) match
        case Notice.UiError(_, UiErrorSite.Runaway, _, _) => true
        case _ => false))
    }
  }

  test("EventStream: map / filter / merge / foldLeft / startWith / changes、購読した順に届く") {
    graph {
      val bus = EventBus[Int]()
      var log = List.empty[String]
      bus.foreach(v => log = s"a$v" :: log)
      bus.filter(_ % 2 == 0).map(v => s"even$v").foreach(v => log = v :: log)
      val sum = bus.foldLeft(0)(_ + _)
      val last = bus.map(_.toString).startWith("-")
      val names = EventBus[String]()
      bus.map(_.toString).merge(names).foreach(v => log = s"m$v" :: log)
      Seq(1, 2).foreach(bus.emit)
      names.emit("x")
      assertEquals(log.reverse, List("a1", "m1", "a2", "even2", "m2", "mx"))
      assertEquals((sum.now(), last.now()), (3, "2"))
      val v = Var(1)
      var ch = List.empty[Int]
      v.changes.foreach(x => ch = x :: ch)
      v.set(2)
      v.set(3)
      Rx.flush()
      assertEquals(ch, List(3)) // 同じフレームの途中経過は見えない
    }
  }

  test("発火の途中で購読者が消えても・増えても壊れない") {
    graph {
      val bus = EventBus[Int]()
      var log = List.empty[String]
      val o = Rx.newOwner(Rx.currentOwner)
      bus.foreach { v =>
        log = s"first$v" :: log
        if v == 1 then
          Rx.dispose(o)
          bus.foreach(x => log = s"late$x" :: log)
      }
      Rx.within(o)(bus.foreach(v => log = s"gone$v" :: log))
      bus.foreach(v => log = s"last$v" :: log)
      bus.emit(1)
      bus.emit(2)
      assertEquals(log.reverse, List("first1", "last1", "first2", "last2", "late2"))
    }
  }

  test("乱数で作ったグラフが、毎回の全計算と一致する (グリッチなし・計算は高々 1 回)") {
    (1 to 60).foreach { seed =>
      graph {
        val rnd = Random(seed)
        val vars = Vector.fill(6)(Var(rnd.nextInt(10)))
        val sigs = scala.collection.mutable.ArrayBuffer.from[Signal[Int]](vars)
        val want = scala.collection.mutable.ArrayBuffer.from[() => Int](vars.map(v => () => v.now()))
        val runs = scala.collection.mutable.ArrayBuffer.fill(6)(0)
        (0 until 60).foreach { _ =>
          val i = rnd.nextInt(sigs.length)
          val j = rnd.nextInt(sigs.length)
          val at = runs.length
          runs += 0
          val (wi, wj) = (want(i), want(j))
          if rnd.nextInt(3) == 0 then
            sigs += sigs(i).map { x => runs(at) += 1; x / 2 }
            want += (() => wi() / 2)
          else
            sigs += sigs(i).combineWith(sigs(j)) { (x, y) => runs(at) += 1; (x * 31 + y) % 101 }
            want += (() => (wi() * 31 + wj()) % 101)
        }
        (0 until 20).foreach { _ =>
          runs.indices.foreach(runs(_) = 0)
          (0 to rnd.nextInt(4)).foreach(_ => vars(rnd.nextInt(6)).set(rnd.nextInt(10)))
          Rx.flush()
          assert(runs.forall(_ <= 1), s"seed=$seed")
          sigs.indices.foreach(k => assertEquals(sigs(k).now(), want(k)(), s"seed=$seed node=$k"))
        }
      }
    }
  }

class TextTest extends munit.FunSuite:
  private def render(f: => TextFormat): String =
    Port.reset()
    UiErrors.reset()
    UiErrors.beginFrame()
    Rx.reset()
    Rx.within(Rx.newOwner(-1)) {
      val x = f
      TextBuf.begin()
      x.write()
      TextBuf.end(-1)
      read()
    }
  private def read(): String =
    val b = Array.tabulate(TextBuf.length)(i => (TextBuf.words(i >> 3) >>> ((i & 7) * 8)).toByte)
    assert(Utf8.isValid(b, b.length))
    new String(b, "UTF-8")

  test("fmt: 整数・桁区切り・小数・文字列・固定値") {
    assertEquals(render { val hp = Var(120); fmt"HP $hp / ${200}" }, "HP 120 / 200")
    assertEquals(render { val n = Var(-1234567L); fmt"${n.grouped} G" }, "-1,234,567 G")
    assertEquals(render { val n = Var(Long.MinValue); fmt"$n" }, Long.MinValue.toString)
    assertEquals(render { val n = Var(0); fmt"[$n]" }, "[0]")
    assertEquals(render { val s = Var("日本語"); fmt"<$s>🎮" }, "<日本語>🎮")
    assertEquals(render { val d = Var(1234.5678); fmt"${d.fixed(2)}|${d.fixedGrouped(1)}|${d.fixed(0)}|$d" }, "1234.57|1,234.6|1235|1234.6")
    assertEquals(render { val d = Var(-0.04); fmt"${d.fixed(1)}" }, "0.0")
    assertEquals(render { val d = Var(-0.05f); fmt"${d.fixed(1)}" }, "-0.1")
    assertEquals(render { val d = Var(Double.NaN); fmt"$d" }, "NaN")
    assertEquals(render { val d = Var(Double.NegativeInfinity); fmt"$d" }, "-∞")
    assertEquals(render { val d = Var(1e300); fmt"$d" }, 1e300.toString)
    assertEquals(render(TextFormat.of("")), "")
  }

  test("fmt の固定部分: エスケープ・8 バイトの境目・差し込みの評価は 1 回だけ") {
    assertEquals(render(fmt"改行\n引用\"\\ \u3042 $$1"), "改行\n引用\"\\ あ $1")
    assertEquals(render(fmt""), "")
    // 前の長さを 0〜9 バイトずらし、固定部分の継ぎ目があらゆる位置に来るようにする
    for pad <- 0 to 9 do
      val head = "x" * pad
      assertEquals(render(fmt"${head}0123456789あいう🎮${7}いろはにほへと"), s"${head}0123456789あいう🎮7いろはにほへと")
    var made = 0
    def next(): Int =
      made += 1
      made
    render { val f = fmt"${next()}-${next()}"; f.write(); f }: Unit
    assertEquals(made, 2)
    assert(typeCheckErrors("val x: Option[Int] = None; fmt\"$x\"").nonEmpty, "差し込めない型はコンパイルエラー")
  }

  test("上限の手前で固定部分が切れるときも文字の境目で切る") {
    for n <- 4070 to 4100 do
      val s = render(fmt"${"a" * n}日本語テキスト🎮")
      val want = ("a" * n + "日本語テキスト🎮").codePoints.toArray.foldLeft((new StringBuilder, 0)) { case ((sb, len), cp) =>
        val c = new String(Character.toChars(cp))
        val k = c.getBytes("UTF-8").length
        // 1 文字でも入らなくなったら、そこで終わり
        if len < 0 || len + k > 4096 then (sb, -1) else (sb.append(c), len + k)
      }._1.toString
      assertEquals(s, want, s"n=$n")
  }

  test("整数と小数の書式は JDK と一致する") {
    val rnd = Random(7)
    val v = Rx.reset()
    Rx.within(Rx.newOwner(-1)) {
      val n = Var(0L)
      val d = Var(0.0)
      val fn = fmt"$n"
      val fg = fmt"${n.grouped}"
      val fd = fmt"${d.fixed(3)}"
      def str(f: TextFormat): String =
        TextBuf.begin()
        f.write()
        TextBuf.end(-1)
        read()
      (0 until 3000).foreach { _ =>
        val x = rnd.nextLong() >> rnd.nextInt(63)
        n.set(x)
        assertEquals(str(fn), x.toString)
        assertEquals(str(fg), f"$x%,d")
        val y = math.round((rnd.nextDouble() - 0.5) * 1e9) / 1000.0
        d.set(y)
        assertEquals(str(fd), java.math.BigDecimal.valueOf(y).setScale(3).toPlainString)
      }
    }
  }

  test("上限を超える文字列は文字の境目で切り、報告する") {
    val s = render(TextFormat.of("a" + "あ" * 2000))
    assertEquals(s, "a" + "あ" * 1365) // 1 + 3*1365 = 4096
    val s2 = render(TextFormat.of("あ" * 2000))
    assertEquals(s2, "あ" * 1365)
    assertEquals(Port.notices.length, 1)
  }

  test("StringCache は同じ値を作り直さない") {
    var made = 0
    val c = StringCache(8, v => { made += 1; s"#$v" })
    assertEquals(Seq(1L, 2L, 1L, 2L, 1L).map(c(_)), Seq("#1", "#2", "#1", "#2", "#1"))
    assertEquals(made, 2)
    assertEquals(c(9L), "#9") // 1 と同じ場所
    assertEquals(c(1L), "#1")
  }
