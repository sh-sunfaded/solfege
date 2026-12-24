package solfege.text

import solfege.ir.Utf8Text

/** 字形に直した文字列。行に分ける前のもので、長さは 1em を 1 とする。文字の大きさや幅が変わっても作り直さなくてよい。
  *
  * 毎フレーム変わる数値の表示でも読むメモリが少なくて済むように、番号・フォント・印は 1 つの整数に詰め、ずれは無ければ持たない。
  */
private[text] final class Shaped(
    val text: Utf8Text,
    /** 指定されたフォント。字形ごとに実際に使ったものは `Shaped.font`。 */
    val base: Int,
    val ligatures: Boolean,
    val codes: Array[Int],
    val advances: Array[Float],
    /** 字形ごとのずれ (横、縦)。1 つもずれていなければ空。 */
    val shifts: Array[Float],
    /** 改行で区切った段落ごとの、終わりの字形番号。改行が n 個なら n + 1 個。 */
    val ends: Array[Int]
):
  def count: Int = codes.length
  /** 覚えておくのに使うメモリの目安 (バイト)。改行だけの文字列は、字形が 1 つもなくても、段落の数だけ場所を取る。 */
  def bytes: Int = text.length + (codes.length + advances.length + shifts.length + ends.length) * 4
  def same(t: Utf8Text, f: Int, l: Boolean): Boolean = base == f && ligatures == l && text.sameBytes(t)
  def dx(g: Int): Float = if shifts.length == 0 then 0f else shifts(g * 2)
  /** 上向きが正。 */
  def dy(g: Int): Float = if shifts.length == 0 then 0f else shifts(g * 2 + 1)

private[text] object Shaped:
  // 詰め方: 下から字形の番号 20 ビット、フォント 9 ビット、印 3 ビット
  def code(glyph: Int, font: Int): Int = (glyph & 0xfffff) | font << 20
  inline def glyph(code: Int): Int = code & 0xfffff
  inline def font(code: Int): Int  = code >>> 20 & 0x1ff

  /** 文字のまとまり (合字や結合文字を含む) の先頭。行はこの単位でしか分けない。 */
  inline val Start = 1 << 29
  /** この前で行を分けてよい。 */
  inline val Break = 1 << 30
  /** 空白。行の終わりでは幅に数えない。 */
  inline val Space = 1 << 31

  val none: Shaped = Shaped(Utf8Text.empty, -1, false, new Array[Int](0), new Array[Float](0), new Array[Float](0), new Array[Int](0))

/** 文字列を、フォントと用字系の同じ範囲に分けて字形に直し、結果を覚えておく (SPEC §7)。 */
private[text] final class Shaper(engine: FontEngine, fonts: Fonts):
  import Shaper.*
  private val buf    = GlyphBuffer()
  private var codes  = new Array[Int](64)
  private var ends   = new Array[Int](16)
  private var bytes  = new Array[Byte](256)
  private var length = 0

  // 2 世代の表。新しいほうがいっぱいになったら古いほうを捨て、使われたものだけが新しいほうへ移る
  private var recent = Shaper.table
  private var older  = Shaper.table
  private var held   = 0 // recent に入れたものの大きさの和 (バイト)

  /** 実際に字形へ直した回数 (計測用)。 */
  var shaped = 0L
  /** 覚えているものの大きさの和 (計測用)。 */
  private[text] def kept: Long = recent.total(_.bytes) + older.total(_.bytes)
  /** 新しいほうの表に入っている数 (計測用)。 */
  private[text] def newer: Int = recent.size

  /** font は読み込み済みの番号。 */
  def apply(text: Utf8Text, font: Int, ligatures: Boolean): Shaped =
    val key = text.hash * 31 + font * 2 + (if ligatures then 1 else 0)
    val hit = recent(key)
    if hit.same(text, font, ligatures) then hit
    else
      val old = older(key)
      val s   = if old.same(text, font, ligatures) then old else shape(text, font, ligatures)
      if recent.size >= MaxEntries || held >= MaxBytes then
        older = recent
        recent = Shaper.table
        held = 0
      recent(key) = s
      held += s.bytes
      s

  /** フォントが変わったので、覚えたものを捨てる。 */
  def clear(): Unit =
    recent = Shaper.table
    older = Shaper.table
    held = 0

  private def shape(text: Utf8Text, font: Int, ligatures: Boolean): Shaped =
    shaped += 1
    length = text.length
    if bytes.length < length then bytes = new Array[Byte](math.max(length, bytes.length * 2))
    text.copyTo(bytes, 0)
    buf.count = 0
    var lines = 0
    var from  = 0
    while from <= length do
      var until = from
      while until < length && bytes(until) != '\n' do until += 1
      val first = buf.count
      if until > from then split(from, until, font, ligatures)
      mark(first, from)
      if lines == ends.length then ends = java.util.Arrays.copyOf(ends, lines * 2)
      ends(lines) = buf.count
      lines += 1
      from = until + 1
    val n = buf.count
    Shaped(
      text, font, ligatures,
      java.util.Arrays.copyOf(codes, n), java.util.Arrays.copyOf(buf.advances, n), shifts(), java.util.Arrays.copyOf(ends, lines)
    )

  /** ずれている字形があれば、全部のずれを (横, 縦) の順に並べる。 */
  private def shifts(): Array[Float] =
    val n = buf.count
    var g = 0
    while g < n && buf.dxs(g) == 0f && buf.dys(g) == 0f do g += 1
    if g == n then Shaped.none.shifts
    else
      val a = new Array[Float](n * 2)
      while g < n do
        a(g * 2) = buf.dxs(g)
        a(g * 2 + 1) = buf.dys(g)
        g += 1
      a

  /** 1 段落を、同じフォントで同じ用字系の範囲に分ける。
    *
    * 字詰めは「飛ばされる文字」を越えて次の字を探すので、飛ばされる文字が続くと、フォントによっては手間がその長さの 2 乗になる。
    * ふつうの文章では数個しか続かないので、`MaxIgnored` 個続いたらそこで区切る。
    */
  private def split(from: Int, until: Int, font: Int, ligatures: Boolean): Unit =
    if fonts.hasAscii(font) && ascii(from, until) then run(font, Latin, from, until, ligatures)
    else
      var start  = from
      var f       = -1
      var script  = Undecided
      var ignored = 0 // start から i までの終わりに、飛ばされる文字がいくつ続いているか
      var i       = from
      while i < until do
        val cp = Chars.at(bytes, i)
        val s  = engine.scriptOf(cp)
        // 結合文字や異体字セレクタは、前の文字と同じフォントで扱わないと組み合わさらない
        val g  = if f >= 0 && (s == Inherited || Chars.isAttached(cp)) then f else fonts.pick(font, cp)
        val k  = s match
          case Common | Inherited | Unknown => Undecided // 記号や数字は隣に合わせる
          case Han | Katakana               => Hiragana  // 和文は、漢字と仮名をまたぐ字詰めが効くように 1 つにまとめる
          case _                            => s
        val skip = Chars.isIgnorable(cp)
        if f >= 0 && (g != f || (k != Undecided && script != Undecided && k != script) || (skip && ignored == MaxIgnored)) then
          run(f, script, start, i, ligatures)
          start = i
          script = Undecided
          ignored = 0
        ignored = if skip then ignored + 1 else 0
        f = g
        if script == Undecided then script = k
        i += Chars.length(bytes, i)
      run(f, script, start, until, ligatures)

  private def run(font: Int, script: Int, from: Int, until: Int, ligatures: Boolean): Unit =
    val first = buf.count
    engine.shape(font, if script == Undecided then Latin else script, bytes, length, from, until, ligatures, buf)
    if codes.length < buf.count then codes = java.util.Arrays.copyOf(codes, buf.glyphs.length)
    var g = first
    while g < buf.count do
      codes(g) = Shaped.code(buf.glyphs(g), font)
      g += 1

  /** from から始まる段落の、まとまりの先頭の字形に印を付ける。
    *
    * 「前の文字」は、段落を前から 1 度だけなぞって覚えておく。まとまりごとに後ろへ探すと、飛ばす文字ばかりの文字列で、手間が長さの 2 乗になる。
    */
  private def mark(first: Int, from: Int): Unit =
    var g    = first
    var seen = from // ここまでなぞった
    var last = 0    // なぞった中で、最後の飛ばさない文字
    while g < buf.count do
      val at = buf.clusters(g)
      if g == first || at != buf.clusters(g - 1) then
        while seen < at do
          val c = Chars.at(bytes, seen)
          if seen == from || !Chars.isSkipped(c) then last = c
          seen += Chars.length(bytes, seen)
        val cp = Chars.at(bytes, at)
        var f  = Shaped.Start
        if Chars.isSpace(cp) then f |= Shaped.Space
        if g > first && Chars.canBreak(last, cp) then f |= Shaped.Break
        codes(g) |= f
      g += 1

  /** 復帰を除く ASCII の文字だけか。 */
  private def ascii(from: Int, until: Int): Boolean =
    var i = from
    while i < until && bytes(i) >= 0 && bytes(i) != '\r' do i += 1
    i == until

private[text] object Shaper:
  /** 1 世代に覚える文字列の数と、その大きさの和 (バイト) の上限。どちらかに届いたら、次の世代に移る。 */
  private inline val MaxEntries = 1024
  private[text] inline val MaxBytes = 1 << 20
  /** 1 度に字形に直す範囲で、飛ばされる文字が続いてよい数。 */
  private[text] inline val MaxIgnored = 64
  private def table = Cache(Shaped.none, MaxEntries * 2)

  // ISO 15924 の 4 文字を整数にしたもの
  private inline val Common    = 0x5a797979 // Zyyy
  private inline val Inherited = 0x5a696e68 // Zinh
  private inline val Unknown   = 0x5a7a7a7a // Zzzz
  private inline val Latin     = 0x4c61746e // Latn
  private inline val Han       = 0x48616e69 // Hani
  private inline val Hiragana  = 0x48697261 // Hira
  private inline val Katakana  = 0x4b616e61 // Kana
  private inline val Undecided = 0
