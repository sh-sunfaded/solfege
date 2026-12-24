package solfege.ir

import java.nio.charset.StandardCharsets.UTF_8

import solfege.proof.{Proof, ProofRandom}

/** Lean で証明した UI のログの組み立て (`proofs/Solfege/UiLog.lean`) と、`UiLogDecoder` が同じ結果になること。
  *
  * 入力の作り方は `proofs/Answers/Parts.lean` と同じにしてある。
  */
class UiLogProofTest extends munit.FunSuite:
  import Proof.add

  /** 1 行の始まり */
  private def head(n: Long): Long = (UiLogDecoder.Magic << 32) | n

  private def word(b: Array[Byte], i: Int): Long =
    (0 until 8).foldLeft(0L)((w, k) => w | (if i * 8 + k < b.length then (b(i * 8 + k) & 0xffL) << (k * 8) else 0L))

  /** UI が送る語の並び。たいていは正しい 1 行で、ときどき 1 語だけ壊れる。 */
  private def words(r: ProofRandom): Vector[Long] =
    if r.chance(15) then
      Vector.fill(r.below(5)) {
        val w = r.next()
        r.below(4) match
          case 0 => head(java.lang.Long.remainderUnsigned(w, 1030L))
          case 1 => head(w >>> 32)
          case _ => w
      }
    else
      val long  = r.chance(3)
      val extra = r.below(30)
      val short = r.below(40)
      val s = StringBuilder()
      for _ <- 0 until (if long then 1000 + extra else short) do
        r.below(12) match
          case 0 => s.append("あ")
          case 1 => s.append("🎮")
          case 2 => s.append("é")
          case k => s.append((0x61 + k).toChar)
      val b = s.result().getBytes(UTF_8)
      head(b.length.toLong) +: Vector.tabulate((b.length + 7) / 8) { i =>
        val bad = r.chance(1)
        val x   = r.next()
        if bad then word(b, i) ^ x else word(b, i)
      }

  test("でたらめな語が混じっても、証明した関数と同じ行になる") {
    val want = Proof.lines("parts").filter(_.startsWith("log "))
    assertEquals(want.length, 40)
    val got = want.indices.toVector.map { seed =>
      val r = ProofRandom(13000L + seed)
      val d = UiLogDecoder()
      var h = 0L
      var lines  = 0
      var broken = 0
      for _ <- 0 until 300; w <- words(r) do
        d.push(w) match
          case None => h = add(h, 0L)
          case Some("(UTF-8 として読めないログ)") =>
            h = add(h, 1L)
            broken += 1
          case Some(s) =>
            val b = s.getBytes(UTF_8)
            h = b.foldLeft(add(h, b.length + 2L))((h, x) => add(h, x & 0xffL))
            lines += 1
      s"log $seed $lines $broken ${Proof.hex(h)}"
    }
    assertEquals(got, want)
  }
