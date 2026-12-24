import Solfege.Utf8
/-!
# 文字の分類 (`Chars`)

検証済みの UTF-8 から文字を取り出し、行を分けてよいかや、字形に直すときに飛ばされる文字かを答える。分類そのものの正しさ
(どの文字がどれにあたるか) は言わない。示すのは、文字の切れ目から読むなら、配列の外を読まないこと (`charAt_ok`)。
-/
namespace Solfege.Chars

/-- 0x10000 までの文字の集まり。1 文字 1 ビット。 -/
abbrev Table := Vector UInt64 1024

def table (s : String) : Table :=
  s.foldl (fun t c => if h : c.toNat < 0x10000 then
    t.set (c.toNat / 64) (t[c.toNat / 64] ||| 1 <<< (UInt64.ofNat (c.toNat % 64))) else t) (Vector.replicate 1024 0)

/-- `Chars.in` -/
def has (t : Table) (cp : UInt32) : Bool :=
  if h : cp.toNat < 0x10000 then t[cp.toNat / 64] &&& 1 <<< (UInt64.ofNat (cp.toNat % 64)) != 0 else false

def noStart : Table := table "’”）〕］｝〉》」』】〙〗〟｠»)]}‐゠–〜～！？‼⁇⁈⁉!?・：；/:;。．、，.,ヽヾゝゞ々〻ー…‥ぁぃぅぇぉっゃゅょゎゕゖァィゥェォッャュョヮヵヶㇰㇱㇲㇳㇴㇵㇶㇷㇸㇹㇺㇻㇼㇽㇾㇿ％‰℃°′″%｡､｣･ｧｨｩｪｫｬｭｮｯｰﾞﾟ\u3099\u309a"
def noEnd : Table := table "‘“（〔［｛〈《「『【〘〖〝｟«([{｢"
def paired : Table := table "…‥—―"

def isControl (cp : UInt32) : Bool := cp < 0x20 || (cp ≥ 0x7f && cp < 0xa0)

def isSpace (cp : UInt32) : Bool :=
  cp == 0x20 || cp == 0x3000 || cp == 0x200b || (cp ≥ 0x2000 && cp ≤ 0x200a && cp != 0x2007) || isControl cp

def isAttached (cp : UInt32) : Bool :=
  cp == 0xad || (cp ≥ 0x200c && cp ≤ 0x200f) || (cp ≥ 0x202a && cp ≤ 0x202e) || (cp ≥ 0x2060 && cp ≤ 0x206f) ||
    (cp ≥ 0xfe00 && cp ≤ 0xfe0f) || cp == 0xfeff || (cp ≥ 0x180b && cp ≤ 0x180e) || (cp ≥ 0xe0100 && cp ≤ 0xe01ef)

/-- 字形に直すとき、ないものとして飛ばされる文字 -/
def isIgnorable (cp : UInt32) : Bool :=
  if cp < 0x300 then cp == 0xad || cp == 13
  else
    cp == 0x34f || cp == 0x61c || (cp ≥ 0x17b4 && cp ≤ 0x17b5) || (cp ≥ 0x180b && cp ≤ 0x180f) || (cp ≥ 0x200b && cp ≤ 0x200f) ||
    (cp ≥ 0x202a && cp ≤ 0x202e) || (cp ≥ 0x2060 && cp ≤ 0x206f) || (cp ≥ 0xfe00 && cp ≤ 0xfe0f) || cp == 0xfeff ||
    (cp ≥ 0xfff0 && cp ≤ 0xfff8) || (cp ≥ 0x1d173 && cp ≤ 0x1d17a) || (cp ≥ 0xe0000 && cp ≤ 0xe0fff)

def glue (cp : UInt32) : Bool := cp == 0xa0 || cp == 0x202f || cp == 0x2007 || cp == 0x2060 || cp == 0xfeff

def isWide (cp : UInt32) : Bool :=
  cp ≥ 0x1100 && (cp ≤ 0x115f || (cp ≥ 0x2e80 && cp ≤ 0xa4cf) || (cp ≥ 0xa960 && cp ≤ 0xa97f) || (cp ≥ 0xac00 && cp ≤ 0xd7ff) ||
    (cp ≥ 0xf900 && cp ≤ 0xfaff) || (cp ≥ 0xfe30 && cp ≤ 0xfe6f) || (cp ≥ 0xff00 && cp ≤ 0xffef) || (cp ≥ 0x1b000 && cp ≤ 0x1b2ff) ||
    (cp ≥ 0x1f000 && cp ≤ 0x1faff) || (cp ≥ 0x20000 && cp ≤ 0x3ffff))

def isSkipped (cp : UInt32) : Bool := isAttached cp && !glue cp

/-- 文字 a と b の間で行を分けてよいか -/
def canBreak (a b : UInt32) : Bool :=
  if isSpace b || isAttached b || glue a || glue b || has noStart b || has noEnd a || (a == b && has paired a) then false
  else isSpace a || isWide a || isWide b

/-- `Chars.at`: 位置 i から始まる文字。配列の外を読んだら `none`。 -/
def charAt (b : ByteArray) (i : Nat) : Option UInt32 := do
  let c ← b[i]?
  if c < 0x80 then some c.toUInt32
  else if c < 0xe0 then do
    let c1 ← b[i + 1]?
    some ((c &&& 0x1f).toUInt32 <<< 6 ||| (c1 &&& 0x3f).toUInt32)
  else if c < 0xf0 then do
    let c1 ← b[i + 1]?
    let c2 ← b[i + 2]?
    some ((c &&& 0x0f).toUInt32 <<< 12 ||| (c1 &&& 0x3f).toUInt32 <<< 6 ||| (c2 &&& 0x3f).toUInt32)
  else do
    let c1 ← b[i + 1]?
    let c2 ← b[i + 2]?
    let c3 ← b[i + 3]?
    some ((c &&& 0x07).toUInt32 <<< 18 ||| (c1 &&& 0x3f).toUInt32 <<< 12 ||| (c2 &&& 0x3f).toUInt32 <<< 6 ||| (c3 &&& 0x3f).toUInt32)

/-- `Chars.length` -/
def charLen (b : ByteArray) (i : Nat) : Option Nat := do
  let c ← b[i]?
  some (Utf8.width c)

/-! ## 文字の切れ目 -/

/-- i は文字の切れ目で、そこから後ろはすべて検査を通っている。 -/
def Edge (b : ByteArray) (i : Nat) : Prop := i ≤ b.size ∧ Utf8.isValid b b.size (Nat.le_refl _) i = true

theorem Edge.last (b : ByteArray) : Edge b b.size := by
  refine ⟨Nat.le_refl _, ?_⟩
  unfold Utf8.isValid; simp

/-- 1 文字進んでも切れ目。 -/
theorem Edge.next {b : ByteArray} (h : Edge b i) (hi : i < b.size) :
    ∃ n, Utf8.next b b.size (Nat.le_refl _) i hi = some n ∧ Utf8.width b[i] = n ∧ 0 < n ∧ i + n ≤ b.size ∧ Edge b (i + n) := by
  have hv := h.2
  unfold Utf8.isValid at hv
  rw [dite_eq_left hi] at hv
  split at hv
  · cases hv
  · rename_i n e
    have := Utf8.width_ok e
    exact ⟨n, e, this.1, Utf8.next_pos e, this.2, this.2, hv⟩

theorem cont_ge {b : ByteArray} (h : Utf8.cont b p b.size (Nat.le_refl _) = true) : ∃ hp : p < b.size, 0x80 ≤ b[p].toNat ∧ b[p].toNat < 0xc0 := by
  have hp := Utf8.lt_of_cont h
  refine ⟨hp, ?_⟩
  unfold Utf8.cont at h
  rw [dite_eq_left hp, Utf8.isCont] at h
  exact (Utf8.isCont_iff _).1 h

/-- 文字の途中は、どれも続きのバイト。 -/
theorem inner {b : ByteArray} {hi : i < b.size} (e : Utf8.next b b.size (Nat.le_refl _) i hi = some n) (h1 : i < p) (h2 : p < i + n) :
    ∃ hp : p < b.size, 0x80 ≤ b[p].toNat ∧ b[p].toNat < 0xc0 := by
  have k1 := @cont_ge (i + 1) b
  have k2 := @cont_ge (i + 2) b
  have k3 := @cont_ge (i + 3) b
  have hp : p = i + 1 ∨ p = i + 2 ∨ p = i + 3 := by grind [Utf8.next]
  rcases hp with rfl | rfl | rfl <;> grind [Utf8.next]

/-- 切れ目の先頭は、続きのバイトではない。 -/
theorem Edge.head {b : ByteArray} (h : Edge b i) (hi : i < b.size) : ¬ (0x80 ≤ b[i].toNat ∧ b[i].toNat < 0xc0) := by
  obtain ⟨n, e, -⟩ := h.next hi
  intro hc
  have : ¬ b[i] < 0x80 := by rw [UInt8.lt_iff_toNat_lt]; simp; omega
  have : b[i] < 0xc2 := by rw [UInt8.lt_iff_toNat_lt]; simp; omega
  grind [Utf8.next]

/-- 前の切れ目から 1 文字ずつ進むと、後ろの切れ目を飛び越さない。 -/
theorem Edge.hop {b : ByteArray} (h : Edge b i) (hj : i < j) (h' : Edge b j) : ∃ hi : i < b.size, i + Utf8.width b[i] ≤ j ∧ Edge b (i + Utf8.width b[i]) := by
  have hi : i < b.size := by have := h'.1; omega
  obtain ⟨n, e, hw, hn, hle, hE⟩ := h.next hi
  refine ⟨hi, ?_, hw ▸ hE⟩
  rw [hw]
  false_or_by_contra
  obtain ⟨hp, hc⟩ := inner e hj (by omega)
  exact h'.head hp hc

/-- 1 バイトの文字 (改行など) のある所は、いつも切れ目。 -/
theorem Edge.ascii {b : ByteArray} (h : Edge b i) (hj : i ≤ j) (hs : j < b.size) (hc : b[j] < 0x80) : Edge b j := by
  by_cases e : i = j
  · exact e ▸ h
  · obtain ⟨n, en, hw, hn, hle, hE⟩ := h.next (by omega)
    have : i + n ≤ j := by
      false_or_by_contra
      obtain ⟨hp, hc'⟩ := inner en (show i < j by omega) (by omega)
      rw [UInt8.lt_iff_toNat_lt] at hc
      simp at hc; omega
    exact hE.ascii this hs hc
termination_by j - i

theorem Edge.after {b : ByteArray} (h : Edge b j) (hs : j < b.size) (hc : b[j] < 0x80) : Edge b (j + 1) := by
  obtain ⟨n, -, hw, -, -, hE⟩ := h.next hs
  have : Utf8.width b[j] = 1 := by unfold Utf8.width; exact ite_eq_left hc
  rw [← hw, this] at hE; exact hE

/-- 位置 i の文字。外なら 0。 -/
def chr (b : ByteArray) (i : Nat) : UInt32 := (charAt b i).getD 0
/-- 位置 i の文字の長さ。外なら 1。 -/
def size (b : ByteArray) (i : Nat) : Nat := (charLen b i).getD 1

theorem charLen_eq {b : ByteArray} (hi : i < b.size) : charLen b i = some (size b i) := by
  simp [size, charLen, getElem?_pos b i hi]

theorem size_eq {b : ByteArray} (hi : i < b.size) : size b i = Utf8.width b[i] := by
  simp [size, charLen, getElem?_pos b i hi]

theorem size_pos (b : ByteArray) (i : Nat) : 0 < size b i := by
  by_cases hi : i < b.size
  · rw [size_eq hi]; unfold Utf8.width; split <;> (try split) <;> (try split) <;> decide
  · simp [size, charLen, getElem?_neg b i hi]

/-- **文字の切れ目から読むなら、文字の途中で配列が終わることはない。** -/
theorem charAt_ok {b : ByteArray} (h : Edge b i) (hi : i < b.size) : charAt b i = some (chr b i) := by
  obtain ⟨n, -, hw, -, hle, -⟩ := h.next hi
  have : ∃ c, charAt b i = some c := by
    unfold charAt
    rw [getElem?_pos b i hi]
    simp only [Option.bind_eq_bind, Option.bind_some]
    unfold Utf8.width at hw
    by_cases h1 : b[i] < 0x80
    · exact ⟨_, ite_eq_left h1⟩
    · rw [ite_eq_right h1] at hw ⊢
      by_cases h2 : b[i] < 0xe0
      · rw [ite_eq_left h2] at hw ⊢
        rw [getElem?_pos b (i + 1) (by omega)]; exact ⟨_, rfl⟩
      · rw [ite_eq_right h2] at hw ⊢
        by_cases h3 : b[i] < 0xf0
        · rw [ite_eq_left h3] at hw ⊢
          rw [getElem?_pos b (i + 1) (by omega), getElem?_pos b (i + 2) (by omega)]; exact ⟨_, rfl⟩
        · rw [ite_eq_right h3] at hw ⊢
          rw [getElem?_pos b (i + 1) (by omega), getElem?_pos b (i + 2) (by omega), getElem?_pos b (i + 3) (by omega)]; exact ⟨_, rfl⟩
  obtain ⟨c, e⟩ := this
  simp [chr, e]

theorem Edge.on {b : ByteArray} (h : Edge b i) (hi : i < b.size) : i + size b i ≤ b.size ∧ Edge b (i + size b i) := by
  obtain ⟨n, -, hw, -, hle, hE⟩ := h.next hi
  rw [size_eq hi, hw]; exact ⟨hle, hE⟩

theorem Edge.skip {b : ByteArray} (h : Edge b i) (hj : i < j) (h' : Edge b j) : i + size b i ≤ j ∧ Edge b (i + size b i) := by
  obtain ⟨hi, h1, h2⟩ := h.hop hj h'
  rw [size_eq hi]; exact ⟨h1, h2⟩

end Solfege.Chars
