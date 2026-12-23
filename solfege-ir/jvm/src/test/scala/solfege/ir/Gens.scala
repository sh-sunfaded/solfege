package solfege.ir

import org.scalacheck.Gen

/** 型付き API を通してだけ作った、形の正しい値の生成器。 */
object Gens:
  val id: Gen[Id] =
    for
      g <- Gen.choose(1, 0xffff)
      s <- Gen.choose(0, 0xffff)
      i <- Gen.choose(0, 20_000)
    yield Id.make(g, s, i)

  val float: Gen[Float] = Gen.oneOf(
    Gen.choose(-1.0e6f, 1.0e6f),
    Gen.oneOf(0f, -0f, 1f, 0.5f, 1.0e6f, -1.0e6f, java.lang.Float.MIN_VALUE)
  )
  val positive: Gen[Float] = Gen.choose(0f, 1.0e6f)
  val dim: Gen[Dim] = Gen.oneOf(positive.map(Dim.px), Gen.choose(0f, 100f).map(Dim.percent), Gen.const(Dim.auto))
  val color: Gen[Color] = Gen.choose(Int.MinValue, Int.MaxValue).map(Color.rgba)
  val state: Gen[StyleState] = Gen.oneOf(StyleState.values.toSeq)
  val easing: Gen[Easing] = Gen.oneOf(Easing.values.toSeq)
  val kind: Gen[NodeKind] = Gen.oneOf(NodeKind.values.toSeq)

  /** 1〜4 バイト文字、サロゲートペア、制御文字を混ぜた文字列。 */
  val string: Gen[String] =
    val cp: Gen[Int] = Gen.frequency(
      6 -> Gen.choose(0x20, 0x7e),
      2 -> Gen.choose(0x80, 0x7ff),
      6 -> Gen.oneOf(Gen.choose(0x3041, 0x3096), Gen.choose(0x4e00, 0x9fff)),
      2 -> Gen.choose(0x1f300, 0x1faff),
      1 -> Gen.oneOf(0, 0xfffd, 0xffff, 0x10ffff)
    )
    Gen.choose(0, 60).flatMap(n => Gen.listOfN(n, cp)).map { cps =>
      val sb = new StringBuilder
      cps.foreach(c => sb ++= new String(Character.toChars(c)))
      sb.toString
    }

  val setPatch: Gen[Patch] = id.flatMap { i =>
    Gen.oneOf(
      dim.map(Patch.set(i, Props.Width, _)),
      Gen.choose(1f, 512f).map(Patch.set(i, Props.FontSize, _)),
      color.map(Patch.set(i, Props.TextColor, _)),
      Gen.choose(0f, 1f).map(Patch.set(i, Props.Opacity, _)),
      Gen.oneOf(Align.values.toSeq).map(Patch.set(i, Props.AlignItems, _)),
      Gen.oneOf(true, false).map(Patch.set(i, Props.Focusable, _)),
      Gen.choose(0, 10_000).map(Patch.set(i, Props.MaxLines, _)),
      Gen.choose(Long.MinValue, Long.MaxValue).map(k => Patch.set(i, Props.Key, NodeKey.of(k))),
      for
        x <- Gen.choose(0f, 16384f)
        y <- Gen.choose(0f, 16384f)
      yield Patch.set(i, Props.ImageSrcPos, Vec2.of(x, y)),
      for
        s <- state
        c <- color
      yield Patch.setIn(i, Props.BackgroundColor, s, c),
      Gen.const(Patch.unset(i, Props.Width)),
      state.map(Patch.unsetIn(i, Props.BackgroundColor, _)),
      string.map(Patch.text(i, Props.TextContent, _)),
      string.map(Patch.text(i, Props.Label, _)),
      for
        ms <- Gen.choose(0, 60_000)
        e <- easing
      yield Patch.transition(i, Props.Opacity, ms, e)
    )
  }

  val patch: Gen[Patch] = Gen.frequency(
    8 -> setPatch,
    2 -> (for
      i <- id
      p <- id
      at <- Gen.choose(0, 10_000)
      k <- kind
    yield Patch.Add(i, p, at, k)),
    1 -> id.map(Patch.Remove(_)),
    1 -> (for
      i <- id
      p <- id
      at <- Gen.choose(0, 10_000)
    yield Patch.Move(i, p, at)),
    1 -> (for
      i <- id
      x <- float
      y <- float
      an <- Gen.oneOf(true, false)
    yield Patch.SetScroll(i, x, y, an)),
    1 -> id.map(Patch.SetFocus(_)),
    1 -> (for
      i <- id
      on <- Gen.oneOf(true, false)
    yield Patch.Capture(i, on)),
    1 -> (for
      i <- id
      on <- Gen.oneOf(true, false)
    yield Patch.SubscribeLayout(i, on)),
    1 -> Gen.choose(0L, Long.MaxValue).map(Patch.DeltaBegin(_)),
    1 -> (for
      f <- Gen.choose(0L, Long.MaxValue)
      n <- Gen.choose(0, 10_000)
    yield Patch.SnapshotBegin(f, n)),
    1 -> Gen.choose(0L, Long.MaxValue).map(Patch.SnapshotEnd(_))
  )

  // ---- 宣言的ツリー ----
  private val style: Gen[Style] =
    for
      w <- Gen.option(dim)
      c <- Gen.option(color)
      h <- Gen.option(color)
      o <- Gen.option(Gen.choose(0f, 1f))
      t <- Gen.option(Gen.choose(1, 1000))
    yield
      var s = Style.empty
      w.foreach(v => s = s.set(Props.Width, v))
      c.foreach(v => s = s.set(Props.BorderColor, v))
      h.foreach(v => s = s.setIn(Props.BorderColor, StyleState.Hover, v))
      o.foreach(v => s = s.set(Props.Opacity, v))
      t.foreach(v => s = s.transition(Props.Opacity, v))
      s

  /** Id の候補 (index 3〜) を親子に割り振った木。同じ候補から作った 2 つの木は Id を共有する。 */
  def forest(instanceGen: Int, maxNodes: Int): Gen[Vector[Node]] =
    for
      n <- Gen.choose(0, maxNodes)
      order <- Gen.pick(n, 3 until 3 + maxNodes * 2).map(_.toVector)
      shuffled <- Gen.listOfN(n, Gen.choose(0, Int.MaxValue)).map(ks => order.zip(ks).sortBy(_._2).map(_._1))
      parents <- Gen.listOfN(n, Gen.choose(0, Int.MaxValue))
      kinds <- Gen.listOfN(n, Gen.frequency(4 -> Gen.const(0), 2 -> Gen.const(1), 1 -> Gen.const(2)))
      styles <- Gen.listOfN(n, style)
      texts <- Gen.listOfN(n, string)
    yield
      // parent(i) は 0〜i-1 番目の Box か、-1 (レイヤー直下)
      val parentOf = Array.fill(n)(-1)
      val boxes = scala.collection.mutable.ArrayBuffer.empty[Int]
      (0 until n).foreach { i =>
        if boxes.nonEmpty && parents(i) % 3 != 0 then parentOf(i) = boxes(parents(i) % boxes.length)
        if kinds(i) == 0 then boxes += i
      }
      def idAt(i: Int): Id = Id.make(instanceGen, 1, shuffled(i))
      def build(i: Int): Node = kinds(i) match
        case 0 => Node.Box(idAt(i), (0 until n).filter(j => parentOf(j) == i).map(build).toVector, styles(i))
        case 1 => Node.Text(idAt(i), texts(i), styles(i))
        case _ => Node.Image(idAt(i), AtlasRef.of(i % 7), Vec2.of(1f, i.toFloat), Vec2.of(8f, 8f), styles(i))
      (0 until n).filter(parentOf(_) == -1).map(build).toVector
