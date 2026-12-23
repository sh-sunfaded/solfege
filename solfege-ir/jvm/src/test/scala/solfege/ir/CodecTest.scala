package solfege.ir

import org.scalacheck.{Gen, Prop as Law}
import org.scalacheck.Prop.forAll

class CodecTest extends munit.ScalaCheckSuite:
  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(500)

  property("Patch: encode → decode で元に戻る") {
    forAll(Gen.listOf(Gens.patch)) { ps =>
      val buf = new PatchBuffer
      PatchCodec.encodeAll(ps, buf)
      assertEquals(PatchCodec.decode(buf), Right(ps.toVector))
    }
  }

  test("文字列は 24 バイトごとに区切る。空文字列・境界の長さも戻る") {
    val id = Id.make(1, 1, 5)
    Seq(0, 1, 23, 24, 25, 47, 48, 49, 4096).foreach { n =>
      val p = Patch.text(id, Props.TextContent, "x" * n)
      val buf = new PatchBuffer
      PatchCodec.encode(p, buf)
      assertEquals(buf.length, 1 + (n + 23) / 24, s"n=$n")
      assertEquals(PatchCodec.decode(buf), Right(Vector(p)))
    }
  }

  test("4KiB を超える文字列・不正な UTF-8・途切れた文字列は拒否する") {
    val id = Id.make(1, 1, 5)
    def err(f: PatchBuffer => Unit): Int =
      val b = new PatchBuffer
      f(b)
      PatchCodec.decode(b).fold(_.code, _ => PatchError.Ok)
    val prop = Props.TextContent.id.toLong
    assertEquals(err(b => PatchCodec.encode(Patch.text(id, Props.TextContent, "x" * 4097), b)), PatchError.StringTooLong)
    assertEquals(err { b =>
      b.emit(Abi.Op.StrBegin, id.raw, prop, 2L)
      b.emit(Abi.Op.StrChunk, 0x80c0L, 0L, 0L)
    }, PatchError.InvalidUtf8)
    assertEquals(err(b => b.emit(Abi.Op.StrBegin, id.raw, prop, 2L)), PatchError.Truncated)
    assertEquals(err(b => b.emit(Abi.Op.StrChunk, 0L, 0L, 0L)), PatchError.StringProtocol)
    assertEquals(err { b =>
      b.emit(Abi.Op.StrBegin, id.raw, prop, 30L)
      b.emit(Abi.Op.StrChunk, 0L, 0L, 0L)
      b.emit(Abi.Op.Remove, id.raw, 0L, 0L)
    }, PatchError.StringProtocol)
    assertEquals(err(b => b.emit(Abi.Op.StrBegin, id.raw, Props.Width.id.toLong, 1L)), PatchError.UnknownProp)
  }

  test("未知の op はエラー、class 0x80 以上は無視する") {
    def err(op: Int): Int =
      val b = new PatchBuffer
      b.emit(op, Id.make(1, 1, 5).raw, 0L, 0L)
      PatchCodec.decode(b).fold(_.code, _ => PatchError.Ok)
    assertEquals(err(0x01000004), PatchError.UnknownOp)
    assertEquals(err(0x05000001), PatchError.UnknownOp)
    assertEquals(err(0x7f000009), PatchError.UnknownOp)
    assertEquals(err(0x00000000), PatchError.UnknownOp)
    assertEquals(err(0x80000001), PatchError.Ok)
    assertEquals(err(0xff123456), PatchError.Ok)
  }

  test("値の検査: NaN・無限大・範囲外・未知の propId・状態ビット (A10)") {
    val id = Id.make(1, 1, 5).raw
    def err(op: Int, a: Long, b: Long = 0L): Int =
      val buf = new PatchBuffer
      buf.emit(op, id, a, b)
      PatchCodec.decode(buf).fold(_.code, _ => PatchError.Ok)
    def set(p: Prop[?, ?], a: Long, state: Int = 0): Int = err(Abi.Op.setProp(p.id, state), a)
    assertEquals(set(Props.Width, F32.pack(Float.NaN)), PatchError.BadValue)
    assertEquals(set(Props.Width, F32.pack(Float.PositiveInfinity)), PatchError.BadValue)
    assertEquals(set(Props.Width, F32.pack(1.1e6f)), PatchError.BadValue)
    assertEquals(set(Props.Width, F32.pack(-1f)), PatchError.BadValue)
    assertEquals(set(Props.MarginLeft, F32.pack(-1f)), PatchError.Ok)
    assertEquals(set(Props.Width, 3L << 32), PatchError.BadValue)
    assertEquals(set(Props.PaddingLeft, Dim.bits.to(Dim.auto)), PatchError.BadValue)
    // 間隔は px だけ
    assertEquals(set(Props.RowGap, Dim.bits.to(Dim.px(8f))), PatchError.Ok)
    assertEquals(set(Props.RowGap, Dim.bits.to(Dim.percent(8f))), PatchError.BadValue)
    assertEquals(set(Props.ColumnGap, Dim.bits.to(Dim.auto)), PatchError.BadValue)
    assertEquals(set(Props.Opacity, F32.pack(1.5f)), PatchError.BadValue)
    assertEquals(set(Props.AlignItems, 9L), PatchError.BadValue)
    assertEquals(set(Props.AlignItems, -1L), PatchError.BadValue)
    assertEquals(set(Props.Focusable, 2L), PatchError.BadValue)
    assertEquals(set(Props.BackgroundColor, 1L << 32), PatchError.BadValue)
    assertEquals(set(Props.ImageSrcPos, F32.pack2(0f, Float.NaN)), PatchError.BadValue)
    assertEquals(err(Abi.Op.setProp(63, 0), 0L), PatchError.UnknownProp)
    assertEquals(err(Abi.Op.setProp(0xffff, 0), 0L), PatchError.UnknownProp)
    assertEquals(set(Props.BackgroundColor, 0L, 1), PatchError.Ok)
    assertEquals(set(Props.BackgroundColor, 0L, 3), PatchError.BadState)
    assertEquals(set(Props.BackgroundColor, 0L, 16), PatchError.BadState)
    assertEquals(set(Props.Width, 0L, 1), PatchError.BadState) // Layout 系に状態の上書きはない
    assertEquals(err(Abi.Op.setProp(Props.Width.id, 0), 0L, 2L), PatchError.BadValue)
  }

  property("Event: encode → decode で元に戻る") {
    val pos = for { x <- Gens.float; y <- Gens.float } yield Vec2.of(x, y)
    val info = for
      b <- Gen.choose(0, 255); bs <- Gen.choose(0, 255); m <- Gen.choose(0, 15)
      p <- Gen.choose(0, 255); c <- Gen.choose(0, 255)
    yield PointerInfo.of(b, bs, Mods.of(m), p, c)
    val ev: Gen[Event] = Gens.id.flatMap { t =>
      Gen.oneOf(
        for { p <- pos; i <- info } yield Event.PointerDown(t, p, i),
        for { p <- pos; i <- info } yield Event.PointerUp(t, p, i),
        for { p <- pos; i <- info } yield Event.PointerMove(t, p, i),
        for { p <- pos; i <- info } yield Event.PointerEnter(t, p, i),
        for { p <- pos; i <- info } yield Event.PointerLeave(t, p, i),
        for { p <- pos; i <- info } yield Event.PointerCancel(t, p, i),
        for { d <- pos; p <- pos } yield Event.Wheel(t, d, p),
        for { k <- Gen.choose(0, 400); r <- Gen.oneOf(true, false); m <- Gen.choose(0, 15) }
        yield Event.KeyDown(t, KeyCode.of(k), r, Mods.of(m)),
        for { k <- Gen.choose(0, 400); m <- Gen.choose(0, 15) } yield Event.KeyUp(t, KeyCode.of(k), Mods.of(m)),
        Gen.choose(0, 0x10ffff).map(Event.Char(t, _)),
        Gen.oneOf(FocusReason.values.toSeq).map(Event.Focus(t, _)),
        Gen.oneOf(FocusReason.values.toSeq).map(Event.Blur(t, _)),
        for { a <- Gen.oneOf(ActionKind.values.toSeq); s <- Gen.oneOf(InputSource.values.toSeq); p <- pos }
        yield Event.Action(t, a, s, p),
        for { a <- pos; b <- pos } yield Event.Scroll(t, a, b),
        for { a <- pos; b <- pos } yield Event.Layout(t, a, b),
        for { a <- pos; b <- pos } yield Event.LayoutContent(t, a, b),
        for { a <- pos; s <- Gen.choose(0.5f, 4f) } yield Event.Resize(a, s),
        Gen.oneOf(true, false).map(Event.AppFocus(_)),
        Gen.choose(0, 100_000).map(Event.QueueOverflow(_))
      )
    }
    forAll(ev) { e =>
      val w = EventCodec.encode(e)
      assertEquals(EventCodec.decode(w.kind, w.target, w.a, w.b), Some(e))
    }
  }

  property("Event: どんな 4 スカラーでも例外を投げない") {
    forAll { (k: Int, t: Long, a: Long, b: Long) =>
      EventCodec.decode(k, t, a, b): Unit
      EventCodec.decode(k & 31, t, a, b): Unit
      NoticeCodec.decode(k, t, a, b): Unit
      NoticeCodec.decode(k & 7, t, a & 0xfffffffffL, b): Unit
      Law.passed
    }
  }

  test("Notice: encode → decode で元に戻る") {
    val id = Id.make(3, 2, 9)
    UiErrorSite.values.foreach { s =>
      val n = Notice.UiError(id, s, 12345, -7L)
      val w = NoticeCodec.encode(n)
      assertEquals(NoticeCodec.decode(w.kind, w.target, w.a, w.b), n)
    }
    assertEquals(NoticeCodec.decode(0x1001, 1L, 2L, 3L), Notice.App(0x1001, 1L, 2L, 3L))
    assertEquals(NoticeCodec.decode(0x0123, 1L, 2L, 3L), Notice.Unknown(0x0123, 1L, 2L, 3L))
  }

class Utf8Test extends munit.ScalaCheckSuite:
  property("String.getBytes と同じバイト列になる") {
    forAll(Gens.string) { s =>
      val want = s.getBytes("UTF-8")
      assertEquals(Utf8.encode(s).toVector, want.toVector)
      assertEquals(Utf8.length(s), want.length)
      assert(Utf8.isValid(want, want.length))
      assertEquals(Utf8.decode(want, want.length), s)
      assertEquals(Utf8Text.of(s).hash, Fnv.string(s))
    }
  }

  property("検証は JDK の厳密なデコーダと一致する") {
    val byte = Gen.oneOf(Gen.choose(0, 255), Gen.oneOf(0x7f, 0x80, 0xbf, 0xc0, 0xc1, 0xc2, 0xe0, 0xed, 0xf0, 0xf4, 0xf5, 0x9f, 0xa0, 0x8f, 0x90))
    forAll(Gen.choose(0, 6).flatMap(n => Gen.listOfN(n, byte))) { bs =>
      val b = bs.map(_.toByte).toArray
      val strict = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
      val want = scala.util.Try(strict.decode(java.nio.ByteBuffer.wrap(b))).isSuccess
      assertEquals(Utf8.isValid(b, b.length), want)
    }
  }

  test("対になっていないサロゲートは U+FFFD にして送る") {
    assertEquals(Utf8.encode("a\ud800b").toVector, "a\ufffdb".getBytes("UTF-8").toVector)
    assertEquals(Utf8.encode("\udc00").toVector, "\ufffd".getBytes("UTF-8").toVector)
    assertEquals(Utf8.encode("\ud83d").toVector, "\ufffd".getBytes("UTF-8").toVector)
  }

class StateCodecTest extends munit.ScalaCheckSuite:
  final case class Item(id: Int, name: String, color: Color) derives StateCodec
  final case class Hud(hp: Int, ratio: Double, alive: Boolean, items: Vector[Item], note: Option[String], line: Utf8Text) derives StateCodec

  private def words(w: StateWriter): Array[Long] = Array.tabulate((w.byteLength + 7) / 8)(w.word)

  property("derives StateCodec: 書いて読むと戻る") {
    val item = for { i <- Gen.choose(0, 1000); n <- Gens.string; c <- Gens.color } yield Item(i, n, c)
    val hud = for
      hp <- Gen.choose(Int.MinValue, Int.MaxValue)
      r <- Gen.choose(-1e9, 1e9)
      a <- Gen.oneOf(true, false)
      is <- Gen.choose(0, 5).flatMap(Gen.listOfN(_, item))
      n <- Gen.option(Gens.string)
      l <- Gens.string
    yield Hud(hp, r, a, is.toVector, n, Utf8Text.of(l))
    forAll(hud) { h =>
      val w = StateWriter()
      val c = summon[StateCodec[Hud]]
      c.write(w, h)
      assert(!w.overflowed)
      val r = StateReader()
      r.reset(words(w), w.byteLength)
      assertEquals(c.read(r), h)
      assert(!r.failed)
      assertEquals(r.remaining, 0)
    }
  }

  property("壊れた payload でも例外を投げず failed になるか値を返す") {
    forAll { (ws: List[Long], len: Int) =>
      val r = StateReader()
      r.reset(ws.toArray, len % 200)
      summon[StateCodec[Hud]].read(r): Unit
      Law.passed
    }
  }

  test("Utf8Text は String と同じ並びで、不正な UTF-8 を断る") {
    val r = StateReader()
    // 短いもの → 長いもの → 短いものの順に、同じ読み手で読む
    for s <- Vector("会話の文章 🍣\n2 行目", "長い文章。" * 200, "") do
      val a = StateWriter()
      val b = StateWriter()
      summon[StateCodec[String]].write(a, s)
      summon[StateCodec[Utf8Text]].write(b, Utf8Text.of(s))
      assertEquals(words(b).toVector, words(a).toVector)
      r.reset(words(a), a.byteLength)
      assertEquals(summon[StateCodec[Utf8Text]].read(r), Utf8Text.of(s))
      val again = StateReader()
      again.reset(words(a), a.byteLength)
      assertEquals(summon[StateCodec[String]].read(again), s)
    // 3 バイトの長さ + 途中で終わる文字
    r.reset(Array(3L | 0xe3L << 32 | 0x81L << 40 | 0x41L << 48), 7)
    assertEquals(summon[StateCodec[Utf8Text]].read(r), Utf8Text.empty)
    assert(r.failed)
  }

  test("上限を超えた書き込みは overflowed になる") {
    val w = StateWriter(16)
    (0 until 3).foreach(i => w.i64(i.toLong))
    assert(w.overflowed)
    w.reset()
    assert(!w.overflowed)
    assertEquals(w.byteLength, 0)
  }
