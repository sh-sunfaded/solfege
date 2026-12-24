/-!
# UTF-8 の検査 (`Utf8.isValid`, `Utf8.decode`)

文字列は UI (wasm) がバイト列で送ってくる。ここで示すのは

* 検査は、どんなバイト列でも配列の外を読まない (`b[i]` は、範囲内だという証明がないと書けない)
* 検査を通るのは、Unicode の文字の並びを UTF-8 にしたものだけで、そのすべてが通る
-/
namespace Solfege.Utf8

open ByteArray ByteArray.utf8DecodeChar?

/-- `Utf8.cont`: `i` 番目が続きのバイト (`0b10xxxxxx`) か。 -/
def cont (b : ByteArray) (i len : Nat) (h : len ≤ b.size) : Bool :=
  if h' : i < len then b[i] &&& 0xc0 == 0x80 else false

theorem lt_of_cont {b : ByteArray} {h : len ≤ b.size} (hc : cont b i len h = true) : i < len := by
  unfold cont at hc; split at hc <;> simp_all

/-- `Utf8.isValid` の 1 文字ぶん。進むバイト数を返す。不正なら `none`。 -/
def next (b : ByteArray) (len : Nat) (h : len ≤ b.size) (i : Nat) (hi : i < len) : Option Nat :=
  let c := b[i]
  if c < 0x80 then some 1
  else if c < 0xc2 then none
  else if c < 0xe0 then
    if cont b (i + 1) len h then some 2 else none
  else if c < 0xf0 then
    if h1 : cont b (i + 1) len h && cont b (i + 2) len h then
      let c1 := b[i + 1]'(by simp at h1; have := lt_of_cont h1.1; omega)
      if !(c == 0xe0 && c1 < 0xa0) && !(c == 0xed && c1 ≥ 0xa0) then some 3 else none
    else none
  else if c < 0xf5 then
    if h1 : cont b (i + 1) len h && cont b (i + 2) len h && cont b (i + 3) len h then
      let c1 := b[i + 1]'(by simp at h1; have := lt_of_cont h1.1.1; omega)
      if !(c == 0xf0 && c1 < 0x90) && !(c == 0xf4 && c1 ≥ 0x90) then some 4 else none
    else none
  else none

theorem next_pos {b : ByteArray} {h : len ≤ b.size} : next b len h i hi = some n → 0 < n := by
  grind [next]

/-- `Utf8.isValid` -/
def isValid (b : ByteArray) (len : Nat) (h : len ≤ b.size) (i : Nat := 0) : Bool :=
  if hi : i < len then
    match e : next b len h i hi with
    | none   => false
    | some n => have : 0 < n := next_pos e; isValid b len h (i + n)
  else true
termination_by len - i

/-- `Utf8.decode` が 1 文字ごとに進むバイト数。先頭のバイトだけで決める。 -/
def width (c : UInt8) : Nat :=
  if c < 0x80 then 1 else if c < 0xe0 then 2 else if c < 0xf0 then 3 else 4

/-- 検査を通ったバイト列なら、`decode` は、検査と同じ文字の切れ目を進み、`len` を超えて読まない。 -/
theorem width_ok {b : ByteArray} {h : len ≤ b.size} (e : next b len h i hi = some n) :
    width b[i] = n ∧ i + n ≤ len := by
  have h1 := @lt_of_cont len (i + 1) b h
  have h2 := @lt_of_cont len (i + 2) b h
  have h3 := @lt_of_cont len (i + 3) b h
  grind [next, width]

/-! ## Lean 本体の UTF-8 の定義との一致 -/

deriving instance DecidableEq for FirstByte

theorem byte_cases (c : UInt8) :
    (parseFirstByte c = .done ∧ c.toNat < 0x80) ∨
    (parseFirstByte c = .invalid ∧ 0x80 ≤ c.toNat ∧ (c.toNat < 0xc0 ∨ 0xf8 ≤ c.toNat)) ∨
    (parseFirstByte c = .oneMore ∧ 0xc0 ≤ c.toNat ∧ c.toNat < 0xe0) ∨
    (parseFirstByte c = .twoMore ∧ 0xe0 ≤ c.toNat ∧ c.toNat < 0xf0) ∨
    (parseFirstByte c = .threeMore ∧ 0xf0 ≤ c.toNat ∧ c.toNat < 0xf8) := by
  have key : ∀ n < 256, let c := UInt8.ofNat n
    (parseFirstByte c = .done ∧ c.toNat < 0x80) ∨
    (parseFirstByte c = .invalid ∧ 0x80 ≤ c.toNat ∧ (c.toNat < 0xc0 ∨ 0xf8 ≤ c.toNat)) ∨
    (parseFirstByte c = .oneMore ∧ 0xc0 ≤ c.toNat ∧ c.toNat < 0xe0) ∨
    (parseFirstByte c = .twoMore ∧ 0xe0 ≤ c.toNat ∧ c.toNat < 0xf0) ∨
    (parseFirstByte c = .threeMore ∧ 0xf0 ≤ c.toNat ∧ c.toNat < 0xf8) := by decide +kernel
  have := key c.toNat (by have := c.toNat_lt; omega)
  simpa using this

theorem and_mod (x : UInt8) (k : Nat) (hk : k ≤ 8) : (x &&& UInt8.ofNat (2 ^ k - 1)).toNat = x.toNat % 2 ^ k := by
  have : 2 ^ k - 1 < 256 := by have := Nat.pow_le_pow_right (n := 2) (by decide) hk; omega
  rw [UInt8.toNat_and, UInt8.toNat_ofNat', Nat.mod_eq_of_lt this, Nat.and_two_pow_sub_one_eq_mod]

theorem join (k : Nat) {a b : Nat} (h : b < 2 ^ k) : a * 2 ^ k ||| b = a * 2 ^ k + b := by
  rw [Nat.mul_comm]; exact (Nat.two_pow_add_eq_or_of_lt h a).symm

theorem toNat_assemble₂ (w x : UInt8) : (assemble₂Unchecked w x).toNat = w.toNat % 32 * 64 + x.toNat % 64 := by
  have h1 := and_mod w 5 (by decide)
  have h2 := and_mod x 6 (by decide)
  simp only [Nat.reducePow, Nat.reduceSub, UInt8.reduceOfNat] at h1 h2
  simp only [assemble₂Unchecked, UInt32.toNat_or, UInt32.toNat_shiftLeft, UInt8.toNat_toUInt32, h1, h2, UInt32.reduceToNat,
    Nat.reduceMod, Nat.reducePow]
  have lw : w.toNat % 32 < 32 := by omega
  have lx : x.toNat % 64 < 64 := by omega
  generalize w.toNat % 32 = p at *; generalize x.toNat % 64 = q at *
  simp only [Nat.shiftLeft_eq, Nat.reducePow]
  rw [Nat.mod_eq_of_lt (by omega)]
  exact join 6 (by omega)

theorem toNat_assemble₃ (w x y : UInt8) :
    (assemble₃Unchecked w x y).toNat = w.toNat % 16 * 4096 + x.toNat % 64 * 64 + y.toNat % 64 := by
  have h1 := and_mod w 4 (by decide)
  have h2 := and_mod x 6 (by decide)
  have h3 := and_mod y 6 (by decide)
  simp only [Nat.reducePow, Nat.reduceSub, UInt8.reduceOfNat] at h1 h2 h3
  simp only [assemble₃Unchecked, UInt32.toNat_or, UInt32.toNat_shiftLeft, UInt8.toNat_toUInt32, h1, h2, h3, UInt32.reduceToNat,
    Nat.reduceMod, Nat.reducePow]
  have lw : w.toNat % 16 < 16 := by omega
  have lx : x.toNat % 64 < 64 := by omega
  have ly : y.toNat % 64 < 64 := by omega
  generalize w.toNat % 16 = p at *; generalize x.toNat % 64 = q at *; generalize y.toNat % 64 = r at *
  simp only [Nat.shiftLeft_eq, Nat.reducePow]
  have m1 : p * 4096 % 4294967296 = p * 4096 := Nat.mod_eq_of_lt (by omega)
  have m2 : q * 64 % 4294967296 = q * 64 := Nat.mod_eq_of_lt (by omega)
  rw [m1, m2, Nat.or_assoc]
  have e1 : q * 64 ||| r = q * 64 + r := join 6 (by omega)
  have e2 : p * 4096 ||| (q * 64 + r) = p * 4096 + (q * 64 + r) := join 12 (by omega)
  rw [e1, e2]; omega

theorem toNat_assemble₄ (w x y z : UInt8) :
    (assemble₄Unchecked w x y z).toNat = w.toNat % 8 * 262144 + x.toNat % 64 * 4096 + y.toNat % 64 * 64 + z.toNat % 64 := by
  have h1 := and_mod w 3 (by decide)
  have h2 := and_mod x 6 (by decide)
  have h3 := and_mod y 6 (by decide)
  have h4 := and_mod z 6 (by decide)
  simp only [Nat.reducePow, Nat.reduceSub, UInt8.reduceOfNat] at h1 h2 h3 h4
  simp only [assemble₄Unchecked, UInt32.toNat_or, UInt32.toNat_shiftLeft, UInt8.toNat_toUInt32, h1, h2, h3, h4,
    UInt32.reduceToNat, Nat.reduceMod, Nat.reducePow]
  have lw : w.toNat % 8 < 8 := by omega
  have lx : x.toNat % 64 < 64 := by omega
  have ly : y.toNat % 64 < 64 := by omega
  have lz : z.toNat % 64 < 64 := by omega
  generalize w.toNat % 8 = p at *; generalize x.toNat % 64 = q at *
  generalize y.toNat % 64 = r at *; generalize z.toNat % 64 = t at *
  simp only [Nat.shiftLeft_eq, Nat.reducePow]
  have m1 : p * 262144 % 4294967296 = p * 262144 := Nat.mod_eq_of_lt (by omega)
  have m2 : q * 4096 % 4294967296 = q * 4096 := Nat.mod_eq_of_lt (by omega)
  have m3 : r * 64 % 4294967296 = r * 64 := Nat.mod_eq_of_lt (by omega)
  rw [m1, m2, m3, Nat.or_assoc, Nat.or_assoc]
  have e1 : r * 64 ||| t = r * 64 + t := join 6 (by omega)
  have e2 : q * 4096 ||| (r * 64 + t) = q * 4096 + (r * 64 + t) := join 12 (by omega)
  have e3 : p * 262144 ||| (q * 4096 + (r * 64 + t)) = p * 262144 + (q * 4096 + (r * 64 + t)) := join 18 (by omega)
  rw [e1, e2, e3]; omega

/-- 続きのバイトの範囲。 -/
theorem isCont (x : UInt8) : (x &&& 0xc0 == 0x80) = x.isUTF8ContinuationByte := rfl

theorem isCont_iff (x : UInt8) : x.isUTF8ContinuationByte = true ↔ 0x80 ≤ x.toNat ∧ x.toNat < 0xc0 := by
  rw [UInt8.isUTF8ContinuationByte_iff_le_and_lt, UInt8.le_iff_toNat_le, UInt8.lt_iff_toNat_lt]; rfl

theorem byteSize (c : UInt8) (h : c.IsUTF8FirstByte) :
    c.utf8ByteSize h = if c.toNat < 0x80 then 1 else if c.toNat < 0xe0 then 2 else if c.toNat < 0xf0 then 3 else 4 := by
  have key : ∀ n < 256, let c := UInt8.ofNat n
      c.IsUTF8FirstByte → (if c &&& 0x80 = 0 then 1 else if c &&& 0xe0 = 0xc0 then 2 else if c &&& 0xf0 = 0xe0 then 3 else 4)
        = if c.toNat < 0x80 then 1 else if c.toNat < 0xe0 then 2 else if c.toNat < 0xf0 then 3 else 4 := by decide +kernel
  have := key c.toNat (by have := c.toNat_lt; omega)
  simp only [UInt8.ofNat_toNat] at this
  exact this h

theorem verify₂_eq {w x : UInt8} (h : 0xc0 ≤ w.toNat ∧ w.toNat < 0xe0) :
    verify₂ w x = true ↔ (0x80 ≤ x.toNat ∧ x.toNat < 0xc0) ∧ 0xc2 ≤ w.toNat := by
  have := toNat_assemble₂ w x
  simp only [verify₂, ← isCont_iff]
  cases hx : x.isUTF8ContinuationByte <;> simp [UInt32.le_iff_toNat_le, this]
  have := (isCont_iff x).1 hx; omega

theorem verify₃_eq {w x y : UInt8} (h : 0xe0 ≤ w.toNat ∧ w.toNat < 0xf0) :
    verify₃ w x y = true ↔ (0x80 ≤ x.toNat ∧ x.toNat < 0xc0) ∧ (0x80 ≤ y.toNat ∧ y.toNat < 0xc0) ∧
      ¬(w.toNat = 0xe0 ∧ x.toNat < 0xa0) ∧ ¬(w.toNat = 0xed ∧ 0xa0 ≤ x.toNat) := by
  have := toNat_assemble₃ w x y
  simp only [verify₃, ← isCont_iff]
  cases hx : x.isUTF8ContinuationByte <;> cases hy : y.isUTF8ContinuationByte <;>
    simp [UInt32.le_iff_toNat_le, UInt32.lt_iff_toNat_lt, this]
  have := (isCont_iff x).1 hx; have := (isCont_iff y).1 hy; omega

theorem verify₄_eq {w x y z : UInt8} (h : 0xf0 ≤ w.toNat ∧ w.toNat < 0xf8) :
    verify₄ w x y z = true ↔ (0x80 ≤ x.toNat ∧ x.toNat < 0xc0) ∧ (0x80 ≤ y.toNat ∧ y.toNat < 0xc0) ∧
      (0x80 ≤ z.toNat ∧ z.toNat < 0xc0) ∧
      w.toNat < 0xf5 ∧ ¬(w.toNat = 0xf0 ∧ x.toNat < 0x90) ∧ ¬(w.toNat = 0xf4 ∧ 0x90 ≤ x.toNat) := by
  have := toNat_assemble₄ w x y z
  simp only [verify₄, ← isCont_iff]
  cases hx : x.isUTF8ContinuationByte <;> cases hy : y.isUTF8ContinuationByte <;> cases hz : z.isUTF8ContinuationByte <;>
    simp [UInt32.le_iff_toNat_le, this]
  have := (isCont_iff x).1 hx; have := (isCont_iff y).1 hy; have := (isCont_iff z).1 hz; omega

/-- 1 文字ぶんの検査は、Lean 本体の検査と同じ答えを返す。 -/
theorem next_eq (b : ByteArray) (i : Nat) (hi : i < b.size) :
    next b b.size (Nat.le_refl _) i hi =
      if h : validateUTF8At b i then some (b[i].utf8ByteSize (isUTF8FirstByte_of_validateUTF8At h)) else none := by
  have hc := byte_cases b[i]
  simp only [byteSize]
  have lt (x y : UInt8) : (x < y) = (x.toNat < y.toNat) := by simp [UInt8.lt_iff_toNat_lt]
  have le (x y : UInt8) : (x ≤ y) = (x.toNat ≤ y.toNat) := by simp [UInt8.le_iff_toNat_le]
  have le32 (x y : UInt32) : (x ≤ y) = (x.toNat ≤ y.toNat) := by simp [UInt32.le_iff_toNat_le]
  have lt32 (x y : UInt32) : (x < y) = (x.toNat < y.toNat) := by simp [UInt32.lt_iff_toNat_lt]
  have eq (x y : UInt8) : (x == y) = decide (x.toNat = y.toNat) := by
    rw [Bool.eq_iff_iff]; simp [UInt8.toNat_inj]
  have cc (x : UInt8) : (x &&& 0xc0 == 0x80) = decide (0x80 ≤ x.toNat ∧ x.toNat < 0xc0) := by
    rw [isCont, Bool.eq_iff_iff, isCont_iff]; simp
  have cc' (x : UInt8) : x.isUTF8ContinuationByte = decide (0x80 ≤ x.toNat ∧ x.toNat < 0xc0) := by
    rw [Bool.eq_iff_iff, isCont_iff]; simp
  unfold next cont
  simp only [cc]
  simp only [eq, lt, ge_iff_le, le, UInt8.reduceToNat]
  obtain ⟨v, hv⟩ : ∃ v, v = validateUTF8At b i := ⟨_, rfl⟩
  rw [← hv]
  unfold validateUTF8At at hv
  simp only [hi, ↓reduceDIte] at hv
  rcases hc with ⟨h, h'⟩ | ⟨h, h'⟩ | ⟨h, h'⟩ | ⟨h, h'⟩ | ⟨h, h'⟩ <;> split at hv <;> rename_i heq <;>
    first | (rw [h] at heq; cases heq) | skip
  · simp only [verify₁] at hv
    simp [hv, h']
  · have h0 : ¬ b[i].toNat < 0x80 := by omega
    have h1 : b[i].toNat < 0xc2 ∨ ¬ b[i].toNat < 0xf5 := by omega
    simp only [hv, Bool.false_eq_true, ↓reduceDIte, h0]
    rcases h1 with h1 | h1
    · simp [h1]
    · simp [h1, show ¬ b[i].toNat < 0xc2 by omega, show ¬ b[i].toNat < 0xe0 by omega, show ¬ b[i].toNat < 0xf0 by omega]
  · split at hv
    · have hv' := verify₂_eq (x := b[i + 1]) h'; rw [← hv] at hv'
      grind
    · grind
  · split at hv
    · have hv' := verify₃_eq (x := b[i + 1]) (y := b[i + 2]) h'; rw [← hv] at hv'
      grind
    · grind
  · split at hv
    · have hv' := verify₄_eq (x := b[i + 1]) (y := b[i + 2]) (z := b[i + 3]) h'; rw [← hv] at hv'
      grind
    · grind

/-- 配列の先頭 `len` バイトだけを見る検査は、先頭 `len` バイトを切り出したものの検査と同じ。 -/
theorem next_extract (b : ByteArray) (len : Nat) (h : len ≤ b.size) (i : Nat) (hi : i < len) :
    next b len h i hi = next (b.extract 0 len) (b.extract 0 len).size (Nat.le_refl _) i (by simp; omega) := by
  have hs : (b.extract 0 len).size = len := by simp; omega
  have hc (k : Nat) : cont b k len h = cont (b.extract 0 len) k (b.extract 0 len).size (Nat.le_refl _) := by
    unfold cont; simp only [hs]
    split <;> simp [ByteArray.getElem_extract]
  unfold next
  simp only [← hc]
  simp [ByteArray.getElem_extract]

theorem isValid_go (b : ByteArray) (i : Nat) (hi : i ≤ b.size) :
    isValid b b.size (Nat.le_refl _) i = validateUTF8.go b i hi := by
  induction k : b.size - i using Nat.strongRecOn generalizing i with
  | ind k ih =>
  unfold isValid validateUTF8.go
  split
  · rename_i h
    have e := next_eq b i h
    split <;> rename_i e' <;> split <;> rename_i h' <;> simp only [e', h', Bool.false_eq_true, ↓reduceDIte, reduceCtorEq,
      Option.some.injEq] at e
    · rfl
    · subst e
      have := b[i].utf8ByteSize_pos (isUTF8FirstByte_of_validateUTF8At h')
      exact ih _ (by omega) _ _ rfl
  · rfl

theorem isValid_extract (b : ByteArray) (len : Nat) (h : len ≤ b.size) (i : Nat) :
    isValid b len h i = isValid (b.extract 0 len) (b.extract 0 len).size (Nat.le_refl _) i := by
  have hs : (b.extract 0 len).size = len := by simp; omega
  induction k : len - i using Nat.strongRecOn generalizing i with
  | ind k ih =>
  unfold isValid
  by_cases hi : i < len
  · have hi' : i < (b.extract 0 len).size := by omega
    have e := next_extract b len h i hi
    simp only [hi, hi', ↓reduceDIte]
    split <;> rename_i e1 <;> split <;> rename_i e2 <;> rw [e1, e2] at e <;> simp only [reduceCtorEq, Option.some.injEq] at e
    · subst e
      have := next_pos e1
      exact ih _ (by omega) _ rfl
  · have hi' : ¬ i < (b.extract 0 len).size := by omega
    simp only [hi, hi', ↓reduceDIte]

/-- **検査を通るのは、Unicode の文字の並びを UTF-8 にしたものだけで、そのすべてが通る。** -/
theorem isValid_iff (b : ByteArray) (len : Nat) (h : len ≤ b.size) :
    isValid b len h = true ↔ (b.extract 0 len).IsValidUTF8 := by
  rw [isValid_extract, isValid_go _ _ (Nat.zero_le _), ← validateUTF8_eq_true_iff]; rfl

end Solfege.Utf8
