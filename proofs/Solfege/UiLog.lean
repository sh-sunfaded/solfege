import Solfege.Utf8
/-!
# 開発ビルドの UI のログ (`UiLogDecoder`)

UI は、ログの 1 行を 64 ビットの語に詰めて送る。1 語目は印と長さ、続けて 8 バイトずつの本文。長さも中身も UI が決めるので、
途中で切れたものや、でたらめな語も届く。示すのは、どんな語がどんな順に来ても

* 行を溜めるバッファの外に書かない (`none` にならない)
* 溜めるのは 1,024 バイトまで
* 文字列に戻すのは、UTF-8 の検査を通ったものだけ
-/
namespace Solfege.UiLog

/-- `UiLogDecoder.Magic` ("SLOG") -/
def magic : UInt64 := 0x534c4f47
/-- `UiLogDecoder.MaxBytes` -/
def maxBytes : Nat := 1024

structure Decoder where
  /-- 本文の残り (バイト) -/
  left : Nat := 0
  buf  : ByteArray := .empty
  /-- 次に書く所 -/
  pos  : Nat := 0

/-- 1 語の結果 -/
inductive Line where
  /-- まだ行がそろっていない。 -/
  | more
  | text (b : ByteArray)
  /-- そろったが、UTF-8 として読めない。 -/
  | broken

/-- 本文の 1 語。k は、語の中の何バイト目か。 -/
def Decoder.fill (d : Decoder) (w : UInt64) : Nat → Nat → Option Decoder
  | 0, _ => some d
  | n + 1, k =>
    if d.left > 0 then
      if h : d.pos < d.buf.size then
        fill { left := d.left - 1, buf := d.buf.set d.pos (w >>> UInt64.ofNat (k * 8)).toUInt8 h, pos := d.pos + 1 } w n (k + 1)
      else none
    else some d

def finish (b : ByteArray) : Line := if Utf8.isValid b b.size (Nat.le_refl _) then .text b else .broken

/-- `push` -/
def Decoder.push (d : Decoder) (w : UInt64) : Option (Decoder × Line) :=
  if d.left = 0 then
    let n := (w &&& 0xffffffff).toNat
    -- 実装では、n が 2 の 31 乗以上なら負の数になって断られる
    if w >>> 32 = magic ∧ n ≤ maxBytes then
      let d : Decoder := { left := n, buf := ⟨Array.replicate n 0⟩, pos := 0 }
      some (d, if n = 0 then .text d.buf else .more)
    else some (d, .more)
  else (d.fill w 8 0).map fun d => (d, if d.left = 0 then finish d.buf else .more)

def Decoder.run (d : Decoder) : List UInt64 → Option (Decoder × List Line)
  | [] => some (d, [])
  | w :: ws => (d.push w).bind fun r => (r.1.run ws).map fun q => (q.1, r.2 :: q.2)

/-- いつでも成り立っていること -/
structure Decoder.Ok (d : Decoder) : Prop where
  room : d.pos + d.left = d.buf.size
  size : d.buf.size ≤ maxBytes

/-- 返す文字列は、検査を通っている。 -/
def Line.Ok : Line → Prop
  | .text b => Utf8.isValid b b.size (Nat.le_refl _) = true ∧ b.size ≤ maxBytes
  | _ => True

theorem fill_ok (w : UInt64) : ∀ (n k : Nat) {d : Decoder}, d.Ok → ∃ d', d.fill w n k = some d' ∧ d'.Ok
  | 0, _, d, h => ⟨d, rfl, h⟩
  | n + 1, k, d, h => by
    unfold Decoder.fill
    by_cases hl : d.left > 0
    · have hp : d.pos < d.buf.size := by have := h.room; omega
      rw [ite_eq_left hl, dite_eq_left hp]
      refine fill_ok w n (k + 1) ⟨?_, ?_⟩
      · have := h.room
        simp only [ByteArray.set, ByteArray.size, Array.size_set] at this ⊢; omega
      · have := h.size
        simp only [ByteArray.set, ByteArray.size, Array.size_set] at this ⊢; exact this
    · rw [ite_eq_right hl]; exact ⟨d, rfl, h⟩

theorem finish_ok {b : ByteArray} (h : b.size ≤ maxBytes) : (finish b).Ok := by
  unfold finish
  split
  · rename_i hv; exact ⟨hv, h⟩
  · trivial

theorem push_ok {d : Decoder} (h : d.Ok) (w : UInt64) : ∃ d' l, d.push w = some (d', l) ∧ d'.Ok ∧ l.Ok := by
  unfold Decoder.push
  by_cases h0 : d.left = 0
  · rw [ite_eq_left h0]
    simp only
    generalize (w &&& 0xffffffff).toNat = n
    by_cases h1 : w >>> 32 = magic ∧ n ≤ maxBytes
    · rw [ite_eq_left h1]
      have hs : (⟨Array.replicate n 0⟩ : ByteArray).size = n := by simp [ByteArray.size]
      refine ⟨_, _, rfl, ⟨by simp [hs], by rw [hs]; exact h1.2⟩, ?_⟩
      by_cases h2 : n = 0
      · subst h2
        exact ⟨by unfold Utf8.isValid; simp [ByteArray.size], by simp [ByteArray.size]⟩
      · rw [ite_eq_right h2]; trivial
    · rw [ite_eq_right h1]; exact ⟨d, _, rfl, h, trivial⟩
  · rw [ite_eq_right h0]
    obtain ⟨d', e, h'⟩ := fill_ok w 8 0 h
    rw [e]
    refine ⟨d', _, rfl, h', ?_⟩
    split
    · exact finish_ok h'.size
    · trivial

/-- **どんな語がどんな順に来ても、バッファの外に書かず、返す文字列は UTF-8 の検査を通っている。** -/
theorem run_ok : ∀ (ws : List UInt64) {d : Decoder}, d.Ok → ∃ d' ls, d.run ws = some (d', ls) ∧ d'.Ok ∧ (∀ l ∈ ls, l.Ok) ∧ ls.length = ws.length
  | [], d, h => ⟨d, [], rfl, h, by simp, rfl⟩
  | w :: ws, d, h => by
    obtain ⟨d1, l, e1, h1, hl⟩ := push_ok h w
    obtain ⟨d2, ls, e2, h2, hs, hn⟩ := run_ok ws h1
    refine ⟨d2, l :: ls, by simp only [Decoder.run, e1, Option.bind_some, e2, Option.map_some], h2, ?_, by simp [hn]⟩
    intro x hx
    rcases List.mem_cons.1 hx with rfl | hx
    · exact hl
    · exact hs x hx

theorem new_ok : ({} : Decoder).Ok := ⟨rfl, Nat.zero_le _⟩

end Solfege.UiLog
