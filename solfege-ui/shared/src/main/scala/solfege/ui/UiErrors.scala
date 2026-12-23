package solfege.ui

import solfege.ir.{Abi, Fnv, Id, UiErrorSite, UiLogDecoder, Utf8}

/** UI コードの例外の扱い (SPEC §16 F9)。例外は伝播を止めず、通知と開発ログに変える。 */
object UiErrors:
  /** 1 フレームに送る通知の上限。超えた分は数だけ数える (emit_event の上限 256 を使い切らないため)。 */
  inline val MaxPerFrame = 8

  private var seq = 0
  private var thisFrame = 0

  /** これまでに報告した件数。 */
  def count: Int = seq
  def reset(): Unit =
    seq = 0
    thisFrame = 0
  def beginFrame(): Unit = thisFrame = 0

  /** node は `Tree` のノード番号 (-1 = 不明)。 */
  def report(site: UiErrorSite, node: Int, e: Throwable): Unit =
    seq += 1
    thisFrame += 1
    if thisFrame <= MaxPerFrame then
      val id = if node >= 0 then Tree.idOf(node) else Id.none.raw
      Port.emitEvent(Abi.NoticeKind.UiError, id, (site.code.toLong << 32) | (seq.toLong & 0xffffffffL), Fnv.string(e.getClass.getName))
      if Port.isDebug then UiLog(s"[solfege] $site: $e")

/** 開発ビルド専用のログ (SPEC §17 log_i64)。並びは `UiLogDecoder` が読む。リリースビルドでは import ごと消える。 */
object UiLog:
  def apply(line: String): Unit =
    if Port.isDebug then
      val b = Utf8.encode(line)
      // 長すぎる行は文字の境目で切る
      var n = math.min(b.length, UiLogDecoder.MaxBytes)
      while n > 0 && n < b.length && (b(n) & 0xc0) == 0x80 do n -= 1
      Port.debugLog((UiLogDecoder.Magic << 32) | n)
      var i = 0
      while i < n do
        var w = 0L
        var k = 0
        while k < 8 && i + k < n do
          w |= (b(i + k) & 0xffL) << (k * 8)
          k += 1
        Port.debugLog(w)
        i += 8
