import Solfege.Decoder
/-!
# 1 つの要素が持つ値 (`TreeNode` の値の列・上書き・移り変わり)

`none` は、配列の外を読み書きしたことを表す。
-/
namespace Solfege

/-- `TreeNode` のうち、木の形に関わらないもの。 -/
structure Data where
  values   : Array UInt64
  explicit : UInt64
  over     : Array UInt64
  overMask : BitVec 32
  trans    : Array Nat
  layout   : Bool
  scrollX  : UInt32
  scrollY  : UInt32

/-- `TreeNode` を作った直後。値はすべて既定値。 -/
def Data.new : Data where
  values   := (slotProps.map fun p => (row p).dflt).toArray
  explicit := 0
  over     := #[]
  overMask := 0
  trans    := #[]
  layout   := false
  scrollX  := 0
  scrollY  := 0

/-- 配列に書く。範囲の外 (負の番号を含む) なら `none`。 -/
def store (a : Array α) (i : Int) (v : α) : Option (Array α) :=
  if h : 0 ≤ i ∧ i < a.size then some (a.set i.toNat v (by omega)) else none

/-- 上書きの表での場所 (`column * paintCount + paint`)。 -/
def overAt (prop state : Nat) : Int := column state * paintCount + (row prop).paint

namespace Data

/-- `RetainedTree.set` の、値を書くところ。 -/
def set (d : Data) (prop state : Nat) (raw : UInt64) : Option Data :=
  if state = 0 then do
    let s := (row prop).slot
    let vs ← store d.values s raw
    some { d with values := vs, explicit := d.explicit ||| ((1 : UInt64) <<< UInt64.ofNat s.toNat) }
  else do
    let ov := if d.over.size = 0 then Array.replicate (4 * paintCount) 0 else d.over
    let ov ← store ov (overAt prop state) raw
    some { d with over := ov, overMask := d.overMask ||| ((1 : BitVec 32) <<< (overAt prop state).toNat) }

/-- `RetainedTree.unset` の、値を戻すところ (文字列を除く)。 -/
def unset (d : Data) (prop state : Nat) : Option Data :=
  if state = 0 then do
    let s := (row prop).slot
    let vs ← store d.values s (row prop).dflt
    some { d with values := vs, explicit := d.explicit &&& ~~~((1 : UInt64) <<< UInt64.ofNat s.toNat) }
  else if d.overMask &&& ((1 : BitVec 32) <<< (overAt prop state).toNat) ≠ 0 then do
    let ov ← store d.over (overAt prop state) 0
    some { d with over := ov, overMask := d.overMask &&& ~~~((1 : BitVec 32) <<< (overAt prop state).toNat) }
  else some d

/-- `RetainedTree.transition` の、値を書くところ。 -/
def transition (d : Data) (prop ms easing : Nat) : Option Data :=
  let tr := if d.trans.size = 0 ∧ ms > 0 then Array.replicate paintCount 0 else d.trans
  if tr.size ≠ 0 then do
    let tr ← store tr (row prop).paint (if ms = 0 then 0 else ms * 256 + easing)
    some { d with trans := tr }
  else some d

/-- `Key` の値 -/
def key (d : Data) : Option UInt64 :=
  let s := (row keyProp).slot
  if h : 0 ≤ s ∧ s < d.values.size then some (d.values[s.toNat]'(by omega)) else none

/-- いつでも成り立っていること。値はどれも検査を通ったもので、表の大きさは決まっている。 -/
structure Ok (d : Data) : Prop where
  size  : d.values.size = slotCount
  good  : ∀ p, 0 ≤ (row p).slot → ∀ v, d.values[(row p).slot.toNat]? = some v → Good (row p) v
  over  : d.over.size = 0 ∨ d.over.size = 4 * paintCount
  mask  : d.overMask ≠ 0 → d.over.size = 4 * paintCount
  trans : d.trans.size = 0 ∨ d.trans.size = paintCount

/-- 値の列の番号は、プロパティごとに違う。 -/
theorem slot_inj {p q : Nat} (h : 0 ≤ (row p).slot) (e : (row p).slot = (row q).slot) : p = q := by
  have key : ∀ p < maxId, 0 ≤ (row p).slot → slotProps[(row p).slot.toNat]? = some p := by decide +kernel
  have lt {p : Nat} (h : 0 ≤ (row p).slot) : p < maxId := by
    apply Decidable.byContradiction; intro hp; rw [row_out hp] at h; exact absurd h (by decide)
  have h1 := key p (lt h) h
  have h2 := key q (lt (e ▸ h)) (e ▸ h)
  rw [e, h2] at h1; exact (Option.some.inj h1).symm

theorem check_of_good {p : Nat} (h : 0 ≤ (row p).slot) : Good (row p) (row p).dflt := check_good (default_ok p h)

theorem new_ok : Data.new.Ok := by
  refine ⟨by decide +kernel, ?_, .inl rfl, by simp [Data.new], .inl rfl⟩
  intro p hp v hv
  have key : ∀ p < maxId, 0 ≤ (row p).slot → Data.new.values[(row p).slot.toNat]? = some (row p).dflt := by decide +kernel
  have lt : p < maxId := by
    apply Decidable.byContradiction; intro hq; rw [row_out hq] at hp; exact absurd hp (by decide)
  rw [key p lt hp] at hv
  cases hv; exact check_of_good hp

theorem store_some {a : Array α} {i : Int} (v : α) (h : 0 ≤ i ∧ i < a.size) :
    store a i v = some (a.set i.toNat v (by omega)) := by simp [store, h]

theorem overAt_lt {p s : Nat} (hp : 0 ≤ (row p).paint) (hs : 0 ≤ column s) :
    0 ≤ overAt p s ∧ overAt p s < 4 * paintCount := by
  have := (slots_ok p).2.1
  have h3 : column s ≤ 3 := by unfold column; split <;> decide
  unfold overAt; simp only [paintCount] at *; omega

/-- 正しい値を 1 つ書いても、値はどれも正しい。 -/
theorem good_store {d : Data} (h : d.Ok) {p : Nat} {raw : UInt64} (hg : Good (row p) raw) (hs : 0 ≤ (row p).slot) :
    ∃ vs, store d.values (row p).slot raw = some vs ∧ vs.size = slotCount ∧
      ∀ q, 0 ≤ (row q).slot → ∀ v, vs[(row q).slot.toNat]? = some v → Good (row q) v := by
  have hr : 0 ≤ (row p).slot ∧ (row p).slot < d.values.size := by have := (slots_ok p).1; have := h.size; omega
  refine ⟨_, store_some raw hr, by simp [h.size], ?_⟩
  intro q hq v hv
  rw [Array.getElem?_set] at hv
  split at hv
  · rename_i e
    have : p = q := slot_inj hs (by omega)
    cases hv; exact this ▸ hg
  · exact h.good q hq v hv

theorem set_ok {d : Data} (h : d.Ok) {p s : Nat} {raw : UInt64} (hg : Good (row p) raw) (hs : 0 ≤ (row p).slot)
    (hst : StateOk p s) : ∃ d', d.set p s raw = some d' ∧ d'.Ok := by
  unfold set
  split
  · obtain ⟨vs, e, h1, h2⟩ := good_store h hg hs
    dsimp only; rw [e]
    exact ⟨_, rfl, ⟨h1, h2, h.over, h.mask, h.trans⟩⟩
  · rename_i h0
    have ⟨c, q⟩ := hst.resolve_left h0
    have hr := overAt_lt q c
    generalize hov : (if d.over.size = 0 then Array.replicate (4 * paintCount) 0 else d.over) = ov
    have hz : ov.size = 4 * paintCount := by
      subst hov; split
      · simp
      · have := h.over; omega
    dsimp only
    rw [store_some (a := ov) raw (by omega)]
    exact ⟨_, rfl, ⟨h.size, h.good, .inr (by simp [hz]), fun _ => by simp [hz], h.trans⟩⟩

theorem unset_ok {d : Data} (h : d.Ok) {p s : Nat} (hs : 0 ≤ (row p).slot) (hst : StateOk p s) :
    ∃ d', d.unset p s = some d' ∧ d'.Ok := by
  unfold unset
  split
  · obtain ⟨vs, e, h1, h2⟩ := good_store h (check_of_good hs) hs
    dsimp only; rw [e]
    exact ⟨_, rfl, ⟨h1, h2, h.over, h.mask, h.trans⟩⟩
  · rename_i h0
    have ⟨c, q⟩ := hst.resolve_left h0
    have hr := overAt_lt q c
    split
    · rename_i hm
      have hz : d.over.size = 4 * paintCount := h.mask (by rintro e; simp [e] at hm)
      rw [store_some (a := d.over) 0 (by omega)]
      exact ⟨_, rfl, ⟨h.size, h.good, .inr (by simp [hz]), fun _ => by simp [hz], h.trans⟩⟩
    · exact ⟨_, rfl, h⟩

theorem transition_ok {d : Data} (h : d.Ok) {p ms easing : Nat} (hp : 0 ≤ (row p).paint) :
    ∃ d', d.transition p ms easing = some d' ∧ d'.Ok := by
  have hl := (slots_ok p).2.1
  unfold transition
  dsimp only
  generalize htr : (if d.trans.size = 0 ∧ ms > 0 then Array.replicate paintCount 0 else d.trans) = tr
  have hz : tr.size = 0 ∨ tr.size = paintCount := by
    subst htr; split
    · simp
    · exact h.trans
  split
  · rw [store_some (a := tr) _ (show 0 ≤ (row p).paint ∧ (row p).paint < tr.size by omega)]
    exact ⟨_, rfl, ⟨h.size, h.good, h.over, h.mask, .inr (by simp; omega)⟩⟩
  · exact ⟨_, rfl, h⟩

theorem key_some {d : Data} (h : d.Ok) : ∃ k, d.key = some k := by
  have : 0 ≤ (row keyProp).slot ∧ (row keyProp).slot < d.values.size := by rw [h.size]; decide
  exact ⟨_, by simp only [key, this, and_self, ↓reduceDIte]; rfl⟩

end Data
end Solfege
