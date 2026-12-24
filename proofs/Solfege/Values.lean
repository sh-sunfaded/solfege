import Solfege.Table
/-!
# 届いた値の検査 (`F32`, `PropTable.check`)

UI は、プロパティの値を 64 bit のまま送ってくる。ここで示すのは、検査を通った値が

* 小数なら、非数や無限大ではなく、絶対値は 1,000,000 以下
* 整数や列挙なら、そのプロパティの範囲の中 (列挙の表を引いてもはみ出さない)

であること。小数は 2⁻¹⁴⁹ を単位とする整数として正確に扱い、丸めの入る計算はしない。
-/
namespace Solfege

/-- i64 として読んだ値。 -/
def sgn (x : UInt64) : Int := if x.toNat < 2 ^ 63 then x.toNat else (x.toNat : Int) - 2 ^ 64

/-- 下位 32 bit。 -/
def lo32 (x : UInt64) : UInt32 := x.toUInt32
/-- 上位 32 bit。 -/
def hi32 (x : UInt64) : UInt32 := (x >>> 32).toUInt32

namespace F32

/-- 指数部 -/
def expo (b : UInt32) : Nat := b.toNat / 2 ^ 23 % 256
/-- 仮数部 -/
def frac (b : UInt32) : Nat := b.toNat % 2 ^ 23
def isNaN (b : UInt32) : Bool := expo b == 255 && frac b != 0
def isFinite (b : UInt32) : Bool := expo b != 255

/-- 絶対値。2⁻¹⁴⁹ を単位とする。無限大は、どの有限の値よりも大きい数になる。 -/
def mag (b : UInt32) : Nat := if expo b = 0 then frac b else (2 ^ 23 + frac b) * 2 ^ (expo b - 1)

def val (b : UInt32) : Int := if b.toNat < 2 ^ 31 then (mag b : Int) else -(mag b : Int)

/-- `a <= b`。どちらかが非数なら偽。 -/
def le (a b : UInt32) : Bool := !isNaN a && !isNaN b && decide (val a ≤ val b)

/-- `v >= lo && v <= hi` -/
def within (lo hi v : UInt32) : Bool := le lo v && le v hi

/-- 整数にする (端数は 0 の側へ捨てる)。 -/
def trunc (b : UInt32) : Int := (val b).tdiv (2 ^ 149)

/-- 1,000,000 (`Limits.MaxAbsFloat`) -/
def maxAbs : UInt32 := 0x49742400
def minAbs : UInt32 := 0xc9742400

/-- `F32.ok` -/
def ok (v : UInt32) : Bool := within minAbs maxAbs v

/-- 無限大の絶対値。 -/
def inf : Nat := 2 ^ 23 * 2 ^ 254

theorem mag_lt {b : UInt32} (h : isFinite b) : mag b < inf := by
  have h1 : expo b < 256 := Nat.mod_lt _ (by decide)
  have h2 : frac b < 2 ^ 23 := Nat.mod_lt _ (by decide)
  simp only [isFinite, bne_iff_ne] at h
  unfold mag
  split
  · exact Nat.lt_of_lt_of_le h2 (Nat.le_mul_of_pos_right _ (Nat.two_pow_pos _))
  · calc (2 ^ 23 + frac b) * 2 ^ (expo b - 1)
        < 2 ^ 24 * 2 ^ (expo b - 1) := Nat.mul_lt_mul_of_pos_right (by omega) (Nat.two_pow_pos _)
      _ ≤ 2 ^ 24 * 2 ^ 253 := Nat.mul_le_mul_left _ (Nat.pow_le_pow_right (by decide) (by omega))
      _ = inf := by decide +kernel

theorem mag_inf {b : UInt32} (h : isFinite b = false) (h' : isNaN b = false) : mag b = inf := by
  simp only [isFinite, bne_eq_false_iff_eq] at h
  simp only [isNaN, h, BEq.rfl, Bool.true_and, bne_eq_false_iff_eq] at h'
  simp only [mag, h, h']; decide +kernel

/-- 有限の範囲に入っている値は、有限。 -/
theorem finite_of_within {lo hi v : UInt32} (hl : isFinite lo) (hh : isFinite hi) (h : within lo hi v) :
    isFinite v ∧ val lo ≤ val v ∧ val v ≤ val hi := by
  simp only [within, le, Bool.and_eq_true, Bool.not_eq_true', decide_eq_true_eq] at h
  refine ⟨?_, h.1.2, h.2.2⟩
  cases hf : isFinite v with
  | true => rfl
  | false =>
    have e := mag_inf hf h.1.1.2
    have h1 := mag_lt hl
    have h2 := mag_lt hh
    have h3 := h.1.2
    have h4 := h.2.2
    simp only [val, e] at h3 h4
    generalize inf = m at *
    split at h3 <;> split at h4 <;> split at h3 <;> omega

end F32

/-! ## プロパティの値 -/

namespace Err
def ok : Nat := 0
def unknownOp : Nat := 1
def unknownProp : Nat := 2
def badValue : Nat := 3
def badState : Nat := 4
def wrongInstance : Nat := 5
def unknownId : Nat := 6
def duplicateId : Nat := 7
def badParent : Nat := 8
def badIndex : Nat := 9
def cycle : Nat := 10
def tooDeep : Nat := 11
def tooManyNodes : Nat := 12
def badKind : Nat := 13
def stringProtocol : Nat := 14
def stringTooLong : Nat := 15
def invalidUtf8 : Nat := 16
def snapshotOrder : Nat := 17
def frameMismatch : Nat := 18
def fixedRoot : Nat := 19
def wrongKind : Nat := 20
def truncated : Nat := 21
def tooMuchText : Nat := 22
def tooMuchWork : Nat := 23
end Err

/-- `Dim.auto` -/
def autoRaw : UInt64 := 0x200000000

def allowsUnit (r : Row) (unit : UInt32) : Bool := unit ≤ 2 && r.units / 2 ^ unit.toNat % 2 == 1

/-- `PropTable.check` が受け入れるか。 -/
def accepts (r : Row) (raw : UInt64) : Bool :=
  match r.vtype with
  | 1 => hi32 raw == 0 && F32.within r.lo r.hi (lo32 raw)
  | 2 => allowsUnit r (hi32 raw) && if hi32 raw == 2 then raw == autoRaw else F32.within r.lo r.hi (lo32 raw)
  | 3 => hi32 raw == 0
  | 4 | 5 => decide (-2 ^ 31 ≤ sgn raw ∧ sgn raw < 2 ^ 31 ∧ F32.trunc r.lo ≤ sgn raw ∧ sgn raw ≤ F32.trunc r.hi)
  | 6 => true
  | 7 => F32.within r.lo r.hi (lo32 raw) && F32.within r.lo r.hi (hi32 raw)
  | _ => false

/-- `PropTable.check` -/
def check (r : Row) (raw : UInt64) : Nat :=
  if accepts r raw then Err.ok else if 1 ≤ r.vtype ∧ r.vtype ≤ 8 then Err.badValue else Err.unknownProp

/-- `v` は有限で、絶対値が 1,000,000 以下。 -/
def Bounded (v : UInt32) : Prop := F32.isFinite v ∧ (F32.val v).natAbs ≤ 1000000 * 2 ^ 149

/-- 検査を通った値について、あとの処理が頼りにしてよいこと。 -/
def Good (r : Row) (raw : UInt64) : Prop :=
  match r.vtype with
  | 1 => hi32 raw = 0 ∧ Bounded (lo32 raw)
  | 2 => raw = autoRaw ∨ (hi32 raw ≤ 1 ∧ Bounded (lo32 raw))
  | 3 => hi32 raw = 0
  | 4 | 5 => F32.trunc r.lo ≤ sgn raw ∧ sgn raw ≤ F32.trunc r.hi
  | 6 => True
  | 7 => Bounded (lo32 raw) ∧ Bounded (hi32 raw)
  | _ => False

/-- 表の範囲は、どれも有限で 1,000,000 以下 (列挙と整数の上限を除く)。 -/
def tableOk (r : Row) : Bool :=
  F32.isFinite r.lo && F32.isFinite r.hi &&
    (r.vtype == 4 || ((F32.val r.lo).natAbs ≤ 1000000 * 2 ^ 149 && (F32.val r.hi).natAbs ≤ 1000000 * 2 ^ 149))

theorem row_out {p : Nat} (h : ¬ p < maxId) : row p = ⟨0, 0, 0, 0, 0, 0, -1, -1, 0⟩ := by
  unfold row; split <;> first | (exact absurd (by decide) h) | rfl

theorem table_ok (p : Nat) : tableOk (row p) := by
  by_cases h : p < maxId
  · have : ∀ p < maxId, tableOk (row p) := by decide +kernel
    exact this p h
  · rw [row_out h]; decide

theorem ok_bounded {v : UInt32} (h : F32.ok v) : Bounded v := by
  have ⟨h1, h2, h3⟩ := F32.finite_of_within (by decide) (by decide) h
  refine ⟨h1, ?_⟩
  have e1 : F32.val F32.minAbs = -((1000000 * 2 ^ 149 : Nat) : Int) := by decide +kernel
  have e2 : F32.val F32.maxAbs = ((1000000 * 2 ^ 149 : Nat) : Int) := by decide +kernel
  rw [e1] at h2; rw [e2] at h3
  generalize 1000000 * 2 ^ 149 = m at *
  omega

theorem within_bounded {r : Row} {v : UInt32} (ht : tableOk r) (hv : r.vtype ≠ 4) (h : F32.within r.lo r.hi v) : Bounded v := by
  simp only [tableOk, Bool.and_eq_true, Bool.or_eq_true, beq_iff_eq, decide_eq_true_eq, hv, false_or] at ht
  obtain ⟨⟨t1, t2⟩, t3, t4⟩ := ht
  have ⟨h1, h2, h3⟩ := F32.finite_of_within t1 t2 h
  refine ⟨h1, ?_⟩
  generalize 1000000 * 2 ^ 149 = m at *
  omega

/-- **検査を通った値は、あとの処理が頼りにしてよい。** -/
theorem check_good {p : Nat} {raw : UInt64} (h : check (row p) raw = Err.ok) : Good (row p) raw := by
  have ht := table_ok p
  generalize row p = r at *
  have ha : accepts r raw := by
    unfold check at h
    split at h
    · assumption
    · split at h <;> cases h
  unfold accepts at ha
  unfold Good
  split <;> rename_i e <;> simp only [e] at ha
  · simp only [Bool.and_eq_true, beq_iff_eq] at ha
    exact ⟨ha.1, within_bounded ht (by omega) ha.2⟩
  · simp only [Bool.and_eq_true, allowsUnit, decide_eq_true_eq] at ha
    split at ha
    · exact .inl (by simpa using ha.2)
    · refine .inr ⟨?_, within_bounded ht (by omega) ha.2⟩
      have := ha.1.1
      simp_all [UInt32.le_iff_toNat_le, ← UInt32.toNat_inj]
      omega
  · simpa using ha
  · simp only [decide_eq_true_eq] at ha; exact ha.2.2
  · simp only [decide_eq_true_eq] at ha; exact ha.2.2
  · trivial
  · simp only [Bool.and_eq_true] at ha
    exact ⟨within_bounded ht (by omega) ha.1, within_bounded ht (by omega) ha.2⟩
  · simp at ha

/-- 既定の値も検査を通る。要素の値の列は、はじめから正しい。 -/
theorem default_ok (p : Nat) (h : 0 ≤ (row p).slot) : check (row p) (row p).dflt = Err.ok := by
  by_cases hp : p < maxId
  · have : ∀ p < maxId, 0 ≤ (row p).slot → check (row p) (row p).dflt = Err.ok := by decide +kernel
    exact this p hp h
  · rw [row_out hp] at h; exact absurd h (by decide)

/-- 表に載っている番号は、値の列と上書きの列をはみ出さない。 -/
theorem slots_ok (p : Nat) : (row p).slot < slotCount ∧ (row p).paint < paintCount ∧ (row p).vtype ≤ 8 ∧
    (1 ≤ (row p).vtype → (row p).vtype < 8 → 0 ≤ (row p).slot) ∧ (0 ≤ (row p).paint → 0 ≤ (row p).slot) := by
  by_cases hp : p < maxId
  · have : ∀ p < maxId, (row p).slot < slotCount ∧ (row p).paint < paintCount ∧ (row p).vtype ≤ 8 ∧
      (1 ≤ (row p).vtype → (row p).vtype < 8 → 0 ≤ (row p).slot) ∧ (0 ≤ (row p).paint → 0 ≤ (row p).slot) := by decide +kernel
    exact this p hp
  · rw [row_out hp]; decide

end Solfege
