import Solfege.Atlas
/-!
# 画像の置き場の証明

言いたいことは `Atlas.lean` の始めに書いた。ここにあるのはその証明で、いちばん外側は `run_ok` と `prepare_ok`。
-/
namespace Solfege.Atlas
open Solfege.Lines (put)

theorem put_eq {a : Array α} {i : Nat} (v : α) (h : i < a.size) : put a i v = some (a.set i v h) := by simp [put, h]

/-! ## 合計 -/

/-- 番号ごとの値 w の合計 -/
def total (w : Slot → Nat) (a : Array Slot) : Nat := (a.toList.map w).sum

theorem total_set (w : Slot → Nat) {a : Array Slot} {i : Nat} {s : Slot} (hs : a[i]? = some s) (s' : Slot) (h : i < a.size) :
    total w (a.set i s' h) + w s = total w a + w s' := by
  simp only [total, Array.toList_set]
  replace hs : a.toList[i]? = some s := by simpa using hs
  clear h
  generalize a.toList = l at hs ⊢
  induction l generalizing i with
  | nil => simp at hs
  | cons x l ih =>
    cases i with
    | zero => simp at hs; subst hs; simp; omega
    | succ i => have := ih (by simpa using hs); simp only [List.set_cons_succ, List.map_cons, List.sum_cons]; omega

/-- どの番号でも w ≤ w' で、番号 i では差が d 以上なら、合計の差も d 以上。 -/
theorem total_le {w w' : Slot → Nat} {a : Array Slot} (h : ∀ (i : Nat) (s : Slot), a[i]? = some s → w s ≤ w' s) :
    total w a ≤ total w' a ∧ ∀ (i : Nat) (s : Slot) (d : Nat), a[i]? = some s → w s + d ≤ w' s → total w a + d ≤ total w' a := by
  simp only [total]
  have h : ∀ (i : Nat) (s : Slot), a.toList[i]? = some s → w s ≤ w' s := fun i s e => h i s (by simpa using e)
  suffices ∀ l : List Slot, (∀ (i : Nat) (s : Slot), l[i]? = some s → w s ≤ w' s) → (l.map w).sum ≤ (l.map w').sum ∧
      ∀ (i : Nat) (s : Slot) (d : Nat), l[i]? = some s → w s + d ≤ w' s → (l.map w).sum + d ≤ (l.map w').sum by
    refine ⟨(this _ h).1, fun i s d e hd => (this _ h).2 i s d (by simpa using e) hd⟩
  intro l
  induction l with
  | nil => intro _; exact ⟨by simp, by simp⟩
  | cons x l ih =>
    intro h
    have h0 := h 0 x (by simp)
    have ih := ih fun i s e => h (i + 1) s (by simpa using e)
    refine ⟨by simp; omega, ?_⟩
    intro i s d e hd
    cases i with
    | zero => simp at e; subst e; simp; omega
    | succ i => have := ih.2 i s d (by simpa using e) hd; simp; omega

theorem le_total (w : Slot → Nat) {a : Array Slot} {i : Nat} {s : Slot} (hs : a[i]? = some s) : w s ≤ total w a := by
  have := (total_le (w := fun _ => 0) (w' := w) (a := a) fun _ _ _ => Nat.zero_le _).2 i s (w s) hs (by simp)
  omega

/-- 数えるだけなら、番号の数まで。 -/
theorem count_le (c : Slot → Bool) (a : Array Slot) : total (fun s => if c s then 1 else 0) a ≤ a.size := by
  simp only [total, ← Array.length_toList]
  induction a.toList with
  | nil => simp
  | cons x l ih => simp; split <;> omega

/-- 番号ごとに w の値が同じなら、合計も同じ。 -/
theorem total_congr {w w' : Slot → Nat} {a b : Array Slot} (hz : a.size = b.size)
    (h : ∀ (i : Nat) (s : Slot), a[i]? = some s → ∃ t : Slot, b[i]? = some t ∧ w' t = w s) : total w' b = total w a := by
  simp only [total]
  congr 1
  apply List.ext_getElem?
  intro i
  simp only [List.getElem?_map, Array.getElem?_toList]
  cases e : a[i]? with
  | none => rw [Array.getElem?_eq_none_iff] at e; rw [Array.getElem?_eq_none (by omega)]; rfl
  | some s => obtain ⟨t, e', hw⟩ := h i s e; simp [e', hw]

theorem some_of_size {a b : Array Slot} (hz : a.size = b.size) {i : Nat} {s : Slot} (h : a[i]? = some s) : ∃ t, b[i]? = some t :=
  ⟨_, Array.getElem?_eq_getElem (hz ▸ (Array.getElem?_eq_some_iff.1 h).1)⟩

/-! ## 探す -/

/-- `oldest` の答えの意味。始めの m 個について。 -/
def Found (at_ : Slot → Nat) (want : Slot → Bool) (a : Array Slot) (m : Nat) : Option Nat → Prop
  | none => ∀ (j : Nat) (t : Slot), j < m → a[j]? = some t → want t = false
  | some b => ∃ s : Slot, b < m ∧ a[b]? = some s ∧ want s = true ∧ ∀ (j : Nat) (t : Slot), j < m → a[j]? = some t → want t = true → at_ s ≤ at_ t

theorem scan_ok (at_ : Slot → Nat) (want : Slot → Bool) (a : Array Slot) :
    ∀ n i best, i + n ≤ a.size → Found at_ want a i best → ∃ r, scan at_ want a n i best = some r ∧ Found at_ want a (i + n) r := by
  intro n
  induction n with
  | zero => intro i best _ h; exact ⟨best, rfl, h⟩
  | succ n ih =>
    intro i best hi h
    have hlt : i < a.size := by omega
    have hs : a[i]? = some a[i] := Array.getElem?_eq_getElem hlt
    generalize a[i] = s at hs
    unfold scan
    rw [hs, Option.bind_some]
    rw [show i + (n + 1) = i + 1 + n by omega]
    -- 新しく見たものまで含めて、答えが正しければよい
    have last : ∀ (j : Nat) (t : Slot), j < i + 1 → a[j]? = some t → j < i ∨ t = s := by
      intro j t hj e
      by_cases c : j = i
      · subst c; rw [hs] at e; exact .inr (by simpa using e.symm)
      · exact .inl (by omega)
    by_cases hw : want s = true
    · rw [ite_eq_left hw]
      cases best with
      | none =>
        refine ih _ _ (by omega) ⟨s, by omega, hs, hw, ?_⟩
        intro j t hj e ht
        rcases last j t hj e with c | c
        · have := h j t c e; simp_all
        · subst c; exact Nat.le_refl _
      | some b =>
        obtain ⟨u, hb, eb, hu, hm⟩ := h
        simp only [eb, Option.bind_some]
        by_cases hlt' : at_ s < at_ u
        · rw [ite_eq_left hlt']
          refine ih _ _ (by omega) ⟨s, by omega, hs, hw, ?_⟩
          intro j t hj e ht
          rcases last j t hj e with c | c
          · have := hm j t c e ht; omega
          · subst c; exact Nat.le_refl _
        · rw [ite_eq_right hlt']
          refine ih _ _ (by omega) ⟨u, by omega, eb, hu, ?_⟩
          intro j t hj e ht
          rcases last j t hj e with c | c
          · exact hm j t c e ht
          · subst c; omega
    · rw [ite_eq_right hw]
      refine ih _ _ (by omega) ?_
      cases best with
      | none =>
        intro j t hj e
        rcases last j t hj e with c | c
        · exact h j t c e
        · subst c; simpa using hw
      | some b =>
        obtain ⟨u, hb, eb, hu, hm⟩ := h
        refine ⟨u, by omega, eb, hu, ?_⟩
        intro j t hj e ht
        rcases last j t hj e with c | c
        · exact hm j t c e ht
        · subst c; exact absurd ht hw

/-- **いちばん古いものを、配列の中だけを見て、正しく選ぶ。** -/
theorem oldest_ok (at_ : Slot → Nat) (want : Slot → Bool) {a : Array Slot} (h : a.size = slots) :
    ∃ r, oldest at_ want a = some r ∧ Found at_ want a slots r := by
  obtain ⟨r, e, hr⟩ := scan_ok at_ want a slots 0 none (by omega) (by intro j t hj; omega)
  exact ⟨r, e, by simpa using hr⟩

/-! ## GPU の側 -/

/-- GPU に置いてあるもの。置いてあるものをまた送ったり、置いていないものを降ろしたりすると `none`。 -/
def replay : List Call → List Nat → Option (List Nat)
  | [], h => some h
  | .load i _ ok :: cs, h => if i ∈ h then none else replay cs (if ok then i :: h else h)
  | .unload i :: cs, h => if i ∈ h then replay cs (h.filter (· != i)) else none

theorem replay_append (cs ds : List Call) (h : List Nat) : replay (cs ++ ds) h = (replay cs h).bind (replay ds) := by
  induction cs generalizing h with
  | nil => rfl
  | cons c cs ih => cases c <;> simp only [List.cons_append, replay] <;> split <;> simp [ih]

/-- GPU に置いてあるものと、こちらの印とが、同じ。 -/
def Agrees (calls : List Call) (a : Array Slot) : Prop :=
  ∃ h, replay calls [] = some h ∧ ∀ i, i ∈ h ↔ ∃ s : Slot, a[i]? = some s ∧ s.resident = true

section
variable {calls : List Call} {a : Array Slot} {i : Nat} {s s' : Slot} (h : Agrees calls a) (hs : a[i]? = some s) (hi : i < a.size)
include h hs

theorem Agrees.same (e : s'.resident = s.resident) : Agrees calls (a.set i s' hi) := by
  obtain ⟨l, e1, e2⟩ := h
  refine ⟨l, e1, fun j => (e2 j).trans ?_⟩
  simp only [Array.getElem?_set]
  split
  · rename_i c; subst c; simp [hs, e]
  · rfl

theorem Agrees.load (r : s.resident = false) (n : Nat) (ok : Bool) (e : s'.resident = ok) : Agrees (calls ++ [.load i n ok]) (a.set i s' hi) := by
  obtain ⟨l, e1, e2⟩ := h
  have hn : i ∉ l := by rw [e2]; simp [hs, r]
  refine ⟨if ok then i :: l else l, by simp [replay_append, e1, replay, hn], fun j => ?_⟩
  simp only [Array.getElem?_set]
  by_cases c : i = j
  · subst c; cases ok <;> simp [e, hn]
  · rw [ite_eq_right c, ← e2 j]; cases ok <;> simp [Ne.symm c]

theorem Agrees.unload (r : s.resident = true) (e : s'.resident = false) : Agrees (calls ++ [.unload i]) (a.set i s' hi) := by
  obtain ⟨l, e1, e2⟩ := h
  have hn : i ∈ l := by rw [e2]; exact ⟨s, hs, r⟩
  refine ⟨l.filter (· != i), by simp [replay_append, e1, replay, hn], fun j => ?_⟩
  simp only [Array.getElem?_set]
  by_cases c : i = j
  · subst c; simp [e]
  · rw [ite_eq_right c, ← e2 j]; simp [Ne.symm c]
end

/-! ## いつでも成り立っていること -/

/-- 置いてある量 -/
def Slot.weight (s : Slot) : Nat := if s.resident then s.size else 0

structure Pool.Ok (budget : Nat) (p : Pool) : Prop where
  size  : p.slots.size = Atlas.slots
  /-- 置いてある量を、数え間違えていない。 -/
  used  : p.used = total Slot.weight p.slots
  /-- 上限まで。 -/
  most  : p.used ≤ budget
  fit   : ∀ (i : Nat) (s : Slot), p.slots[i]? = some s → s.size ≤ budget
  late  : ∀ (i : Nat) (s : Slot), p.slots[i]? = some s → s.lastUse ≤ p.clock ∧ s.seen ≤ p.clock ∧ s.failed ≤ p.clock
  /-- GPU の側と食い違わない。 -/
  gpu   : Agrees p.calls.toList p.slots

theorem new_ok (budget : Nat) : ({} : Pool).Ok budget := by
  have all : ∀ (i : Nat) (s : Slot), ({} : Pool).slots[i]? = some s → s = {} := by
    intro i s h
    simp only [Array.getElem?_replicate] at h
    split at h <;> simp at h
    exact h.symm
  refine ⟨by simp, ?_, Nat.zero_le _, ?_, ?_, ⟨[], rfl, ?_⟩⟩
  · simp only [total, Array.toList_replicate, List.map_replicate]
    simp [Slot.weight]
  · intro i s h; simp [all i s h]
  · intro i s h; rw [all i s h]; simp
  · intro i
    simp only [List.not_mem_nil, false_iff, not_exists, not_and]
    intro s h; simp [all i s h]

theorem Pool.Ok.lt (_ : Pool.Ok budget p) {i : Nat} {s : Slot} (hs : p.slots[i]? = some s) : i < p.slots.size :=
  (Array.getElem?_eq_some_iff.1 hs).1

/-- 番号 1 つを書き換えたとき。 -/
theorem Pool.Ok.set (h : Pool.Ok budget p) {i : Nat} {s : Slot} (hs : p.slots[i]? = some s) (s' : Slot) (hi : i < p.slots.size)
    {used : Nat} {calls : Array Call} (hu : used + s.weight = p.used + s'.weight) (hm : used ≤ budget) (hf : s'.size ≤ budget)
    (hl : s'.lastUse ≤ p.clock ∧ s'.seen ≤ p.clock ∧ s'.failed ≤ p.clock) (hg : Agrees calls.toList (p.slots.set i s' hi)) :
    Pool.Ok budget { p with slots := p.slots.set i s' hi, used, calls } := by
  refine ⟨by simp [h.size], ?_, hm, ?_, ?_, hg⟩
  · have := total_set Slot.weight hs s' hi
    have := h.used
    simp only
    omega
  · intro j t e
    simp only [Array.getElem?_set] at e
    split at e
    · simp at e; subst e; exact hf
    · exact h.fit j t e
  · intro j t e
    simp only [Array.getElem?_set] at e
    split at e
    · simp at e; subst e; exact hl
    · exact h.late j t e

theorem drop_eq (h : Pool.Ok budget p) {i : Nat} {s : Slot} (hs : p.slots[i]? = some s) (r : s.resident = true) :
    p.drop i = some { p with
      slots := p.slots.set i { s with resident := false } (h.lt hs), used := p.used - s.size, calls := p.calls.push (.unload i) } := by
  unfold Pool.drop
  rw [hs, Option.bind_some, ite_eq_left r, put_eq _ (h.lt hs), Option.map_some]

/-- 降ろす。置いてなければ何も変わらない。 -/
theorem drop_ok (h : Pool.Ok budget p) {i : Nat} {s : Slot} (hs : p.slots[i]? = some s) :
    ∃ p', p.drop i = some p' ∧ p'.Ok budget ∧ p'.clock = p.clock ∧
      p'.calls.toList = p.calls.toList ++ (if s.resident then [.unload i] else []) ∧
      ∀ (j : Nat) (t : Slot), p.slots[j]? = some t → p'.slots[j]? = some (if j = i then { t with resident := false } else t) := by
  by_cases r : s.resident = true
  · have hi := h.lt hs
    rw [drop_eq h hs r]
    have hw : s.weight = s.size := by simp [Slot.weight, r]
    have := le_total Slot.weight hs
    have := h.used
    have := h.most
    refine ⟨_, rfl, ?_, rfl, by simp [r], ?_⟩
    · refine h.set hs _ hi ?_ (by omega) (h.fit i s hs) (h.late i s hs) ?_
      · simp only [Slot.weight, r]; simp; omega
      · simpa using h.gpu.unload hs hi r rfl
    · intro j t e
      simp only [Array.getElem?_set]
      by_cases c : i = j
      · subst c; rw [hs] at e; simp at e; subst e; simp
      · simp [c, Ne.symm c, e]
  · refine ⟨p, by simp [Pool.drop, hs, r], h, rfl, by simp [r], ?_⟩
    intro j t e
    split
    · rename_i c; subst c; rw [hs] at e; simp at e; subst e
      rw [hs]; cases s; simp_all
    · exact e

/-! ## 場所を空ける -/

/-- ds を降ろした後 -/
structure Cleared (budget n : Nat) (p p' : Pool) (ds : List Nat) : Prop where
  ok     : p'.Ok budget
  clock  : p'.clock = p.clock
  calls  : p'.calls.toList = p.calls.toList ++ ds.map .unload
  once   : ds.Nodup
  idle   : ∀ i ∈ ds, ∃ s : Slot, p.slots[i]? = some s ∧ s.idle p.clock = true
  slot   : ∀ (i : Nat) (s : Slot), p.slots[i]? = some s → p'.slots[i]? = some (if i ∈ ds then { s with resident := false } else s)
  /-- 空いたか、降ろせるものがもうないか。 -/
  enough : p'.used + n ≤ budget ∨ ∀ (i : Nat) (s : Slot), p'.slots[i]? = some s → s.idle p.clock = false

/-- 降ろせるものの数 -/
def idles (p : Pool) : Nat := total (fun s => if s.idle p.clock then 1 else 0) p.slots

theorem room_ok (n : Nat) : ∀ (fuel : Nat) {p : Pool}, p.Ok budget → idles p < fuel → ∃ p' ds, Pool.room budget n fuel p = some p' ∧ Cleared budget n p p' ds := by
  intro fuel
  induction fuel with
  | zero => intro p _ h; omega
  | succ fuel ih =>
    intro p h hf
    unfold Pool.room
    by_cases c : p.used + n > budget
    · rw [ite_eq_left c]
      obtain ⟨r, e, hr⟩ := oldest_ok (·.lastUse) (·.idle p.clock) h.size
      rw [e, Option.bind_some]
      cases r with
      | none =>
        exact ⟨p, [], rfl, h, rfl, by simp, by simp, by simp, by simp, .inr fun i s hs => hr i s (h.size ▸ h.lt hs) hs⟩
      | some i =>
        obtain ⟨s, _, hs, hw, _⟩ := hr
        have hres : s.resident = true := by simp [Slot.idle] at hw; exact hw.1
        obtain ⟨p₁, e₁, ok₁, c₁, k₁, s₁⟩ := drop_ok h hs
        have hs₁ := s₁ i s hs
        rw [ite_eq_left rfl] at hs₁
        -- 降ろせるものが 1 つ減る
        have less : idles p₁ + 1 = idles p := by
          have e₂ := drop_eq h hs hres
          rw [e₁] at e₂
          cases e₂
          have := total_set (fun s => if s.idle p.clock then 1 else 0) hs { s with resident := false } (h.lt hs)
          rw [show s.idle p.clock = true from hw, show ({ s with resident := false } : Slot).idle p.clock = false from rfl] at this
          simpa [idles] using this
        obtain ⟨p', ds, e', q⟩ := ih ok₁ (by omega)
        have hi : i ∉ ds := by
          intro m
          obtain ⟨t, ht, hw'⟩ := q.idle i m
          rw [hs₁] at ht
          simp at ht
          subst ht
          simp [Slot.idle] at hw'
        refine ⟨p', i :: ds, by simp only [e₁, Option.bind_some, e'], q.ok, by rw [q.clock, c₁], ?_, List.nodup_cons.2 ⟨hi, q.once⟩, ?_, ?_, ?_⟩
        · rw [q.calls, k₁]; simp [hres]
        · intro j hj
          rcases List.mem_cons.1 hj with rfl | hj
          · exact ⟨s, hs, hw⟩
          · obtain ⟨t, ht, hw'⟩ := q.idle j hj
            have hlt : j < p.slots.size := by have := ok₁.lt ht; have := h.size; have := ok₁.size; omega
            have ej := s₁ j _ (Array.getElem?_eq_getElem hlt)
            have : j ≠ i := fun c => hi (c ▸ hj)
            rw [ite_eq_right this, ht] at ej
            simp at ej
            exact ⟨t, by rw [Array.getElem?_eq_getElem hlt, ej], by rw [← c₁]; exact hw'⟩
        · intro j t ht
          have := q.slot j _ (s₁ j t ht)
          rw [this]
          by_cases c : j = i
          · subst c; simp [hi]
          · simp [c]
        · have := q.enough
          rwa [c₁] at this
    · rw [ite_eq_right c]
      exact ⟨p, [], rfl, h, rfl, by simp, by simp, by simp, by simp, .inl (by omega)⟩

/-! ## 送る -/

/-- 送ったものの、番号と大きさ (GPU が受け取らなかったものも含む) -/
def loads (cs : List Call) : List (Nat × Nat) := cs.filterMap fun
  | .load i n _ => some (i, n)
  | .unload _ => none
/-- 降ろしたものの番号 -/
def unloads (cs : List Call) : List Nat := cs.filterMap fun
  | .load .. => none
  | .unload i => some i

theorem loads_append (a b : List Call) : loads (a ++ b) = loads a ++ loads b := by simp [loads]
theorem unloads_append (a b : List Call) : unloads (a ++ b) = unloads a ++ unloads b := by simp [unloads]
theorem loads_drop (ds : List Nat) : loads (ds.map .unload) = [] := by simp [loads, List.filterMap_map]
theorem unloads_drop (ds : List Nat) : unloads (ds.map .unload) = ds := by simp [unloads, List.filterMap_map, Function.comp_def]

/-- いまの画面 (番号 clock) が使うものの大きさ -/
def Slot.needs (clock : Nat) (s : Slot) : Nat := if s.lastUse = clock then s.size else 0
/-- そのうち、もう番の来たもの -/
def Slot.done (clock : Nat) (s : Slot) : Nat := if s.lastUse = clock ∧ s.seen = clock then s.size else 0

/-- 1 つの画面のために送っている途中。p₀ は始める前 (使う印は付けた後)、new はこれまでに頼んだこと。 -/
structure Fill (budget : Nat) (p₀ : Pool) (f : Filling) (new : List Call) : Prop where
  ok      : f.pool.Ok budget
  clock   : f.pool.clock = p₀.clock
  size    : p₀.slots.size = Atlas.slots
  calls   : f.pool.calls.toList = p₀.calls.toList ++ new
  same    : ∀ (i : Nat) (s₀ : Slot), p₀.slots[i]? = some s₀ → ∃ s : Slot, f.pool.slots[i]? = some s ∧ s.size = s₀.size ∧ s.lastUse = s₀.lastUse ∧
              (s₀.lastUse = p₀.clock → s₀.resident = true → s.resident = true)
  loaded  : ∀ i ∈ (loads new).map (·.1), ∃ s : Slot, f.pool.slots[i]? = some s ∧ s.lastUse = p₀.clock ∧ s.seen = p₀.clock
  once    : ((loads new).map (·.1)).Nodup
  sent    : ((loads new).map (·.2)).sum = f.sent
  most    : f.sent ≤ budget
  done    : f.sent ≤ total (·.done p₀.clock) f.pool.slots
  dropped : ∀ i ∈ unloads new, ∃ s : Slot, f.pool.slots[i]? = some s ∧ s.resident = false ∧ s.lastUse < p₀.clock
  gone    : (unloads new).Nodup

/-- 画面の画像が上限に収まるとき、番の来たものについて言えること。 -/
structure Every (gpu : Nat → Bool) (clock : Nat) (f : Filling) (new : List Call) : Prop where
  tried : ∀ (i : Nat) (s : Slot), f.pool.slots[i]? = some s → s.lastUse = clock → s.seen = clock → i ∈ (loads new).map (·.1)
  all   : (∀ k, gpu k = true) → f.failure = none ∧
            ∀ (i : Nat) (s : Slot), f.pool.slots[i]? = some s → s.lastUse = clock → s.seen = clock → s.resident = true

/-- まだ番の来ていないものの数 -/
def rest (p : Pool) : Nat := total (fun s => if s.seen < p.clock then 1 else 0) p.slots

theorem Fill.needs (q : Fill budget p₀ f new) : total (·.needs p₀.clock) f.pool.slots = total (·.needs p₀.clock) p₀.slots := by
  refine total_congr (by rw [q.size, q.ok.size]) fun i s₀ e => ?_
  obtain ⟨s, e', h1, h2, _⟩ := q.same i s₀ e
  exact ⟨s, e', by simp [Slot.needs, h1, h2]⟩

/-- 番の来たものに印を付けて、場所を空けたところまで。 -/
theorem mark_ok (q : Fill budget p₀ f new) {t : Nat} {s : Slot} (hs : f.pool.slots[t]? = some s) (hw : s.waiting f.pool.clock = true) :
    ∃ (h : t < f.pool.slots.size) (p : Pool) (ds : List Nat),
      Pool.room budget s.size (slots + 1) { f.pool with slots := f.pool.slots.set t { s with seen := f.pool.clock } h } = some p ∧
      Fill budget p₀ { f with pool := p } (new ++ ds.map .unload) ∧
      p.slots[t]? = some { s with seen := p₀.clock } ∧ rest p + 1 = rest f.pool ∧
      f.sent + s.size ≤ total (·.done p₀.clock) p.slots ∧
      (∀ (i : Nat) (u : Slot), p.slots[i]? = some u → i ≠ t → u.lastUse = p₀.clock → f.pool.slots[i]? = some u) ∧
      (p.used + s.size ≤ budget ∨ ∀ (i : Nat) (u : Slot), p.slots[i]? = some u → u.idle p₀.clock = false) := by
  have hi := q.ok.lt hs
  have hc := q.clock
  simp only [Slot.waiting, Bool.and_eq_true, beq_iff_eq, decide_eq_true_eq, Bool.not_eq_true'] at hw
  obtain ⟨⟨⟨w1, w2⟩, w3⟩, w4⟩ := hw
  have ok₁ : Pool.Ok budget { f.pool with slots := f.pool.slots.set t { s with seen := f.pool.clock } hi } :=
    q.ok.set hs _ hi (by simp [Slot.weight]) q.ok.most (q.ok.fit t s hs) ⟨(q.ok.late t s hs).1, Nat.le_refl _, (q.ok.late t s hs).2.2⟩
      (q.ok.gpu.same hs hi rfl)
  obtain ⟨p, ds, e, r⟩ := room_ok s.size (slots + 1) ok₁ (by
    have := count_le (·.idle f.pool.clock) (f.pool.slots.set t { s with seen := f.pool.clock } hi)
    have := ok₁.size
    simp only [idles] at *
    omega)
  -- 場所を空けた後の、番号 j
  have slot : ∀ (j : Nat) (u : Slot), f.pool.slots[j]? = some u →
      p.slots[j]? = some (if j ∈ ds then { (if j = t then { s with seen := f.pool.clock } else u) with resident := false }
        else if j = t then { s with seen := f.pool.clock } else u) := by
    intro j u hu
    refine r.slot j _ ?_
    simp only [Array.getElem?_set]
    by_cases c : t = j
    · simp [c]
    · simp [c, Ne.symm c, hu]
  have idle : ∀ j ∈ ds, ∃ u : Slot, f.pool.slots[j]? = some u ∧ u.resident = true ∧ u.lastUse < p₀.clock := by
    intro j hj
    obtain ⟨u, hu, hd⟩ := r.idle j hj
    simp only [Array.getElem?_set] at hu
    simp only [Slot.idle, Bool.and_eq_true, decide_eq_true_eq] at hd
    split at hu
    · simp at hu; subst hu; simp [w3] at hd
    · exact ⟨u, hu, hd.1, hc ▸ hd.2⟩
  have ht : t ∉ ds := by
    intro m
    obtain ⟨u, hu, hd, _⟩ := idle t m
    rw [hs] at hu; simp at hu; subst hu
    simp [w3] at hd
  have hp : p.clock = p₀.clock := by rw [r.clock]; exact hc
  -- 場所を空けても、使う印と番の来た印は変わらない
  have keep : ∀ (w : Slot → Nat), (∀ u : Slot, w { u with resident := false } = w u) →
      total w p.slots + w s = total w f.pool.slots + w { s with seen := f.pool.clock } := by
    intro w hw
    rw [← total_set w hs _ hi]
    congr 1
    refine total_congr (by rw [ok₁.size, r.ok.size]) fun j u hu => ⟨_, r.slot j u hu, ?_⟩
    split
    · exact hw u
    · rfl
  have more : f.sent + s.size ≤ total (·.done p₀.clock) p.slots := by
    have := keep (·.done p₀.clock) fun _ => rfl
    have := q.done
    rw [hc] at w1 w2
    simp only [Slot.done, w1, hc, true_and, ite_true, ite_eq_right (show ¬ s.seen = p₀.clock by omega)] at *
    omega
  refine ⟨hi, p, ds, e, ?_, ?_, ?_, ?_, ?_, ?_⟩
  · refine ⟨r.ok, hp, q.size, ?_, ?_, ?_, ?_, ?_, q.most, ?_, ?_, ?_⟩
    · rw [r.calls]; simp [q.calls]
    · intro j s₀ e₀
      obtain ⟨u, hu, h1, h2, h3⟩ := q.same j s₀ e₀
      refine ⟨_, slot j u hu, ?_⟩
      by_cases c : j = t
      · subst c
        rw [hs] at hu; simp at hu; subst hu
        simp only [ite_eq_right ht, ite_true]
        exact ⟨h1, h2, h3⟩
      · simp only [ite_eq_right c]
        by_cases m : j ∈ ds
        · rw [ite_eq_left m]
          obtain ⟨u', hu', _, hl⟩ := idle j m
          rw [hu] at hu'; simp at hu'; subst hu'
          exact ⟨h1, h2, fun h => by omega⟩
        · rw [ite_eq_right m]; exact ⟨h1, h2, h3⟩
    · rw [loads_append, loads_drop, List.append_nil]
      intro j hj
      obtain ⟨u, hu, h1, h2⟩ := q.loaded j hj
      refine ⟨_, slot j u hu, ?_⟩
      by_cases c : j = t
      · subst c; simp only [ite_eq_right ht, ite_true]; exact ⟨by rw [w1, hc], hc⟩
      · simp only [ite_eq_right c]
        split <;> exact ⟨h1, h2⟩
    · rw [loads_append, loads_drop, List.append_nil]; exact q.once
    · rw [loads_append, loads_drop, List.append_nil]; exact q.sent
    · simp only; omega
    · intro j hj
      rw [unloads_append, unloads_drop, List.mem_append] at hj
      have ⟨u, hu, hl⟩ : ∃ u : Slot, f.pool.slots[j]? = some u ∧ u.lastUse < p₀.clock ∧ (j ∈ ds ∨ u.resident = false) := by
        rcases hj with hj | hj
        · obtain ⟨u, hu, h1, h2⟩ := q.dropped j hj; exact ⟨u, hu, h2, .inr h1⟩
        · obtain ⟨u, hu, h1, h2⟩ := idle j hj; exact ⟨u, hu, h2, .inl hj⟩
      have c : j ≠ t := by rintro rfl; rw [hs] at hu; simp at hu; subst hu; omega
      refine ⟨_, slot j u hu, ?_⟩
      simp only [ite_eq_right c]
      split
      · exact ⟨rfl, hl.1⟩
      · rename_i m; exact ⟨hl.2.resolve_left m, hl.1⟩
    · rw [unloads_append, unloads_drop, List.nodup_append]
      refine ⟨q.gone, r.once, fun i h1 j h2 e => ?_⟩
      subst e
      obtain ⟨u, hu, h3, _⟩ := q.dropped i h1
      obtain ⟨u', hu', h4, _⟩ := idle i h2
      rw [hu] at hu'; simp at hu'; subst hu'
      simp [h3] at h4
  · have := slot t s hs
    simpa only [ite_eq_right ht, ite_true, hc] using this
  · have := keep (fun u => if u.seen < f.pool.clock then 1 else 0) fun _ => rfl
    have e₁ : p.clock = f.pool.clock := r.clock
    simp only [rest, e₁, ite_eq_left w2, Nat.lt_irrefl, ite_false] at this ⊢
    omega
  · exact more
  · intro i u hu c hl
    obtain ⟨v, hv⟩ := some_of_size (b := f.pool.slots) (by rw [r.ok.size, q.ok.size]) hu
    have := slot i v hv
    simp only [ite_eq_right c, hu] at this
    split at this
    · rename_i m
      obtain ⟨v', hv', _, h2⟩ := idle i m
      rw [hv] at hv'; simp at hv' this; subst hv' this
      simp only at hl; omega
    · simp at this; subst this; exact hv
  · rcases r.enough with h | h
    · exact .inl h
    · exact .inr (by rw [← hc]; exact h)

/-- 場所の空いた後で、1 枚を送る。 -/
theorem send_ok (q : Fill budget p₀ f new) {t : Nat} {s : Slot} (hs : f.pool.slots[t]? = some s)
    (w1 : s.lastUse = p₀.clock) (w2 : s.seen = p₀.clock) (w3 : s.resident = false) (hn : t ∉ (loads new).map (·.1))
    (hu : f.pool.used + s.size ≤ budget) (hb : f.sent + s.size ≤ budget) (hd : f.sent + s.size ≤ total (·.done p₀.clock) f.pool.slots)
    (ok : Bool) (s' : Slot) (e : s' = if ok then { s with resident := true } else { s with failed := f.pool.clock })
    (used : Nat) (e' : used = if ok then f.pool.used + s.size else f.pool.used) (failure : Option Err) (hi : t < f.pool.slots.size) :
    Fill budget p₀
      { pool := { f.pool with slots := f.pool.slots.set t s' hi, used, calls := f.pool.calls.push (.load t s.size ok) }, sent := f.sent + s.size, failure }
      (new ++ [.load t s.size ok]) := by
  have hz : s'.size = s.size := by subst e; cases ok <;> rfl
  have h1 : s'.lastUse = s.lastUse := by subst e; cases ok <;> rfl
  have h2 : s'.seen = s.seen := by subst e; cases ok <;> rfl
  have hr : s'.resident = ok := by subst e; cases ok <;> simp [w3]
  have hl := q.ok.late t s hs
  -- 番号 j は、t なら s' に変わり、ほかは同じ
  have slot : ∀ (j : Nat) (u : Slot), f.pool.slots[j]? = some u → (f.pool.slots.set t s' hi)[j]? = some (if j = t then s' else u) := by
    intro j u hu
    simp only [Array.getElem?_set]
    by_cases c : t = j
    · simp [c]
    · simp [c, Ne.symm c, hu]
  have hload : loads (new ++ [Call.load t s.size ok]) = loads new ++ [(t, s.size)] := by simp [loads]
  have hun : unloads (new ++ [Call.load t s.size ok]) = unloads new := by simp [unloads]
  refine ⟨?_, q.clock, q.size, ?_, ?_, ?_, ?_, ?_, hb, ?_, ?_, ?_⟩
  · refine q.ok.set hs s' hi ?_ ?_ (hz ▸ q.ok.fit t s hs) ⟨by omega, by omega, ?_⟩ ?_
    · subst e e'; cases ok <;> simp [Slot.weight, w3]
    · subst e'; cases ok
      · exact q.ok.most
      · exact hu
    · subst e; cases ok
      · exact Nat.le_refl _
      · exact hl.2.2
    · simpa using q.ok.gpu.load hs hi w3 s.size ok hr
  · simp [q.calls]
  · intro j s₀ e₀
    obtain ⟨u, hu', a1, a2, a3⟩ := q.same j s₀ e₀
    refine ⟨_, slot j u hu', ?_⟩
    by_cases c : j = t
    · subst c
      rw [hs] at hu'; simp at hu'; subst hu'
      simp only [ite_true]
      exact ⟨by omega, by omega, fun b1 b2 => by have := a3 b1 b2; simp [w3] at this⟩
    · rw [ite_eq_right c]; exact ⟨a1, a2, a3⟩
  · intro j hj
    rw [hload] at hj
    simp only [List.map_append, List.map_cons, List.map_nil, List.mem_append, List.mem_singleton] at hj
    by_cases c : j = t
    · subst c; exact ⟨_, slot j s hs, by simp [h1, w1], by simp [h2, w2]⟩
    · obtain ⟨u, hu', a1, a2⟩ := q.loaded j (hj.resolve_right c)
      exact ⟨_, slot j u hu', by simp [c, a1], by simp [c, a2]⟩
  · rw [hload]
    simp only [List.map_append, List.map_cons, List.map_nil, List.nodup_append]
    refine ⟨q.once, by simp, fun i h1 j h2 e => ?_⟩
    simp at h2
    exact hn (h2 ▸ e ▸ h1)
  · rw [hload]; simp [q.sent]
  · have := total_set (·.done p₀.clock) hs s' hi
    simp only [Slot.done, hz, h1, h2] at this
    simp only [Slot.done] at hd ⊢
    omega
  · intro j hj
    rw [hun] at hj
    obtain ⟨u, hu', a1, a2⟩ := q.dropped j hj
    have c : j ≠ t := by rintro rfl; rw [hs] at hu'; simp at hu'; subst hu'; omega
    exact ⟨_, slot j u hu', by simp [c, a1], by simp [c, a2]⟩
  · rw [hun]; exact q.gone

theorem Fill.failed (q : Fill budget p₀ f new) (e : Option Err) : Fill budget p₀ { f with failure := e } new :=
  ⟨q.ok, q.clock, q.size, q.calls, q.same, q.loaded, q.once, q.sent, q.most, q.done, q.dropped, q.gone⟩

/-- 1 枚ぶん。番の来ていないものが 1 つ減る。 -/
theorem place_ok (q : Fill budget p₀ f new) (gpu : Nat → Bool) {t : Nat} {s : Slot} (hs : f.pool.slots[t]? = some s)
    (hw : s.waiting f.pool.clock = true) :
    ∃ f' new', f.place budget gpu t = some f' ∧ Fill budget p₀ f' new' ∧ rest f'.pool + 1 = rest f.pool ∧
      (total (·.needs p₀.clock) p₀.slots ≤ budget → Every gpu p₀.clock f new → Every gpu p₀.clock f' new') := by
  obtain ⟨hi, p, ds, e, m, ht, hrest, more, others, enough⟩ := mark_ok q hs hw
  have hc := q.clock
  simp only [Slot.waiting, Bool.and_eq_true, beq_iff_eq, decide_eq_true_eq, Bool.not_eq_true'] at hw
  obtain ⟨⟨⟨w1, w2⟩, w3⟩, w4⟩ := hw
  have hp : p.clock = p₀.clock := m.clock
  have hn : t ∉ (loads (new ++ ds.map .unload)).map (·.1) := by
    rw [loads_append, loads_drop, List.append_nil]
    intro h
    obtain ⟨u, hu, _, h2⟩ := q.loaded t h
    rw [hs] at hu; simp at hu; subst hu; omega
  -- 画面の画像が上限に収まるなら、場所は空き、後回しにもならない
  have room : total (·.needs p₀.clock) p₀.slots ≤ budget → p.used + s.size ≤ budget ∧ f.sent + s.size ≤ budget := by
    intro hd
    have hn := m.needs
    constructor
    · rcases enough with h | h
      · exact h
      · -- 降ろせるものがないなら、置いてあるのは、どれもこの画面が使うもの
        have := (total_le (w := Slot.weight) (w' := (·.needs p₀.clock)) (a := p.slots) fun i u hu => by
          have h1 := h i u hu
          have h2 := (m.ok.late i u hu).1
          simp only [Slot.idle, Bool.and_eq_false_iff, decide_eq_false_iff_not] at h1
          simp only [Slot.weight, Slot.needs]
          split
          · rename_i r
            rw [ite_eq_left (by simp [r] at h1; simp only at h2; omega)]
            exact Nat.le_refl _
          · exact Nat.zero_le _).2 t _ s.size ht (by simp [Slot.weight, Slot.needs, w3, w1, hc])
        have := m.ok.used
        simp only at *
        omega
    · have := (total_le (w := (·.done p₀.clock)) (w' := (·.needs p₀.clock)) (a := p.slots) fun i u _ => by
        simp only [Slot.done, Slot.needs]; split <;> split <;> simp_all).1
      simp only at hn
      omega
  have hp' : t < p.slots.size := m.ok.lt ht
  simp only [Filling.place, hs, Option.bind_some, put_eq _ hi, e]
  by_cases h1 : p.used + s.size > budget
  · rw [ite_eq_left h1]
    exact ⟨_, _, rfl, m.failed _, hrest, fun hd => absurd (room hd).1 (by omega)⟩
  · rw [ite_eq_right h1]
    by_cases h2 : f.sent + s.size ≤ budget
    · rw [ite_eq_left h2, ht, Option.bind_some, put_eq _ hp', put_eq _ hp']
      have sent := fun ok s' e used e' failure => send_ok m ht (by rw [← hc]; exact w1) rfl w3 hn (by simp only; omega) h2 more ok s' e used e' failure hp'
      have same : ∀ s' : Slot, s'.seen = p₀.clock → total (fun s => if s.seen < p.clock then 1 else 0) (p.slots.set t s' hp') + 1 = rest f.pool := by
        intro s' h
        have := total_set (fun s => if s.seen < p.clock then 1 else 0) ht s' hp'
        simp only [h] at this
        simp only [rest] at hrest ⊢
        omega
      have every : ∀ (s' : Slot) (c : Call) (failure : Option Err) (used : Nat) (calls : Array Call), loads [c] = [(t, s.size)] →
          ((∀ k, gpu k = true) → failure = f.failure ∧ s'.resident = true) → Every gpu p₀.clock f new →
          Every gpu p₀.clock { pool := { p with slots := p.slots.set t s' hp', used, calls }, sent := f.sent + s.size, failure }
            (new ++ ds.map .unload ++ [c]) := by
        intro s' c failure used calls hl hg q'
        constructor
        · intro i u hu b1 b2
          rw [loads_append, loads_append, loads_drop, hl]
          simp only [Array.getElem?_set] at hu
          by_cases c : t = i
          · simp [c]
          · rw [ite_eq_right c] at hu
            have := q'.tried i u (others i u hu (Ne.symm c) b1) b1 b2
            simp only [List.append_nil, List.map_append, List.mem_append]
            exact .inl this
        · intro g
          obtain ⟨a1, a2⟩ := q'.all g
          refine ⟨(hg g).1.trans a1, fun i u hu b1 b2 => ?_⟩
          simp only [Array.getElem?_set] at hu
          by_cases c : t = i
          · simp [c] at hu; subst hu; exact (hg g).2
          · rw [ite_eq_right c] at hu
            exact a2 i u (others i u hu (Ne.symm c) b1) b1 b2
      cases g : gpu p.calls.size with
      | true =>
        exact ⟨_, _, rfl, sent true _ rfl _ rfl _, same _ rfl, fun _ => every _ _ _ _ _ (by simp [loads]) fun _ => ⟨rfl, rfl⟩⟩
      | false =>
        exact ⟨_, _, rfl, sent false _ rfl _ rfl _, same _ rfl, fun _ => every _ _ _ _ _ (by simp [loads]) fun h => by simp [h] at g⟩
    · rw [ite_eq_right h2]
      exact ⟨_, _, rfl, m, hrest, fun hd => absurd (room hd).2 h2⟩

/-- 繰り返しは、番の来ていないものの数だけで終わる。終わったときには、待っているものがない。 -/
theorem loop_ok (gpu : Nat → Bool) : ∀ (fuel : Nat) {f : Filling} {new : List Call}, Fill budget p₀ f new → rest f.pool < fuel →
    ∃ f' new', f.loop budget gpu fuel = some f' ∧ Fill budget p₀ f' new' ∧
      (∀ (i : Nat) (s : Slot), f'.pool.slots[i]? = some s → s.waiting p₀.clock = false) ∧
      (total (·.needs p₀.clock) p₀.slots ≤ budget → Every gpu p₀.clock f new → Every gpu p₀.clock f' new') := by
  intro fuel
  induction fuel with
  | zero => intro f new _ h; omega
  | succ fuel ih =>
    intro f new q hf
    unfold Filling.loop
    obtain ⟨r, e, hr⟩ := oldest_ok (·.failed) (·.waiting f.pool.clock) q.ok.size
    rw [e, Option.bind_some]
    cases r with
    | none => exact ⟨f, new, rfl, q, fun i s hs => q.clock ▸ hr i s (q.ok.size ▸ q.ok.lt hs) hs, fun _ h => h⟩
    | some t =>
      obtain ⟨s, _, hs, hw, _⟩ := hr
      obtain ⟨f₁, new₁, e₁, q₁, h₁, a₁⟩ := place_ok q gpu hs hw
      obtain ⟨f', new', e', q', h', a'⟩ := ih q₁ (by omega)
      exact ⟨f', new', by simp only [e₁, Option.bind_some, e'], q', h', fun hd h => a' hd (a₁ hd h)⟩

/-! ## 画面 1 つ -/

/-- 画面が使う番号 -/
def uses (scene : List (Int32 × Int32)) : List Nat := scene.filterMap textureOf

theorem textureOf_lt {b : Int32 × Int32} (h : textureOf b = some t) : t < slots := by
  unfold textureOf at h
  split at h
  · rename_i c
    have h1 : b.2.toInt < 256 := by simpa [Int32.lt_iff_toInt_lt] using c.2.1
    have h2 : 0 ≤ b.2.toInt := by simpa [Int32.le_iff_toInt_le] using c.2.2
    have h := Option.some.inj h
    show t < 256
    omega
  · simp at h

/-- 使う印は、画面が使う番号にだけ付く。 -/
theorem touch_ok (clock : Nat) : ∀ (scene : List (Int32 × Int32)) (a : Array Slot) (missing : Bool), a.size = slots →
    ∃ a' missing', touch clock scene a missing = some (a', missing') ∧ a'.size = slots ∧
      (∀ (i : Nat) (s : Slot), a[i]? = some s → a'[i]? = some (if i ∈ uses scene then { s with lastUse := clock } else s)) ∧
      (missing' = false → missing = false ∧ ∀ i ∈ uses scene, ∃ s : Slot, a[i]? = some s ∧ s.resident = true) := by
  intro scene
  induction scene with
  | nil => intro a missing h; exact ⟨a, missing, rfl, h, by simp [uses], fun e => ⟨e, by simp [uses]⟩⟩
  | cons b scene ih =>
    intro a missing h
    unfold touch
    cases e : textureOf b with
    | none =>
      have : uses (b :: scene) = uses scene := by simp [uses, e]
      rw [this]
      exact ih a missing h
    | some t =>
      have hu : uses (b :: scene) = t :: uses scene := by simp [uses, e]
      have hi : t < a.size := h ▸ textureOf_lt e
      have hs : a[t]? = some a[t] := Array.getElem?_eq_getElem hi
      generalize a[t] = s at hs
      simp only [hs, Option.bind_some, put_eq _ hi]
      obtain ⟨a', missing', e', h1, h2, h3⟩ := ih (a.set t { s with lastUse := clock } hi) (missing || !s.resident) (by simp [h])
      refine ⟨a', missing', e', h1, ?_, ?_⟩
      · intro i u hu'
        rw [hu]
        by_cases c : t = i
        · subst c
          rw [hs] at hu'; simp at hu'; subst hu'
          have := h2 t { s with lastUse := clock } (by simp)
          rw [this]; simp
        · have := h2 i u (by simp [c, hu'])
          rw [this]; simp [Ne.symm c]
      · intro m
        obtain ⟨m1, m2⟩ := h3 m
        simp only [Bool.or_eq_false_iff, Bool.not_eq_false'] at m1
        refine ⟨m1.1, fun i hi' => ?_⟩
        rw [hu] at hi'
        by_cases c : t = i
        · subst c; exact ⟨s, hs, m1.2⟩
        · obtain ⟨u, hu', hr⟩ := m2 i ((List.mem_cons.1 hi').resolve_left (Ne.symm c))
          simp only [Array.getElem?_set, ite_eq_right c] at hu'
          exact ⟨u, hu', hr⟩

/-- 番号 i の画像が、GPU に置いてある。 -/
def Pool.Resident (p : Pool) (i : Nat) : Prop := ∃ s : Slot, p.slots[i]? = some s ∧ s.resident = true
/-- 番号 i の画像が、登録されている。 -/
def Pool.Registered (p : Pool) (i : Nat) : Prop := ∃ s : Slot, p.slots[i]? = some s ∧ 0 < s.size
/-- 画面が使う画像の、大きさの合計 -/
def Pool.demand (p : Pool) (used : List Nat) : Nat :=
  ((List.range Atlas.slots).map fun i => if i ∈ used then (p.slots[i]?.map Slot.size).getD 0 else 0).sum

/-- 1 つの画面のためにしたこと。new が GPU に頼んだこと、p' がその後、e が知らせること。 -/
structure Done (budget : Nat) (gpu : Nat → Bool) (used : List Nat) (p p' : Pool) (e : Option Err) (new : List Call) : Prop where
  ok      : p'.Ok budget
  calls   : p'.calls.toList = p.calls.toList ++ new
  /-- 送るのは、1 枚につき 1 度まで。 -/
  once    : ((loads new).map (·.1)).Nodup
  /-- 合わせて上限まで。GPU が受け取らなかった分も含む。 -/
  most    : ((loads new).map (·.2)).sum ≤ budget
  /-- 送るのは、この画面が使うものだけ。 -/
  needed  : ∀ i ∈ (loads new).map (·.1), i ∈ used
  /-- 降ろすのは、この画面が使わないものだけ。 -/
  spared  : ∀ i ∈ unloads new, i ∉ used
  /-- 頼む回数の上限 -/
  few     : new.length ≤ 2 * slots
  /-- 使うものは、置いたままにする。 -/
  kept    : ∀ i ∈ used, p.Resident i → p'.Resident i
  /-- 画面の画像が上限に収まるなら、GPU が何と答えても、置いていないものは必ず試す。 -/
  tried   : p.demand used ≤ budget → ∀ i ∈ used, p.Registered i → p'.Resident i ∨ i ∈ (loads new).map (·.1)
  /-- そのうえ GPU が受け取るなら、すべて置かれて、何も知らせない。 -/
  all     : p.demand used ≤ budget → (∀ k, gpu k = true) → e = none ∧ ∀ i ∈ used, p.Registered i → p'.Resident i

theorem length_calls (cs : List Call) : cs.length = (loads cs).length + (unloads cs).length := by
  induction cs with
  | nil => rfl
  | cons c cs ih => cases c <;> simp [loads, unloads] at ih ⊢ <;> omega

theorem few_of_nodup {l : List Nat} (h : l.Nodup) (hl : ∀ i ∈ l, i < slots) : l.length ≤ slots := by
  have := h.length_le_of_subset (l₂ := List.range slots) fun i hi => List.mem_range.2 (hl i hi)
  simpa using this

/-- 使う印を付けた後の合計は、画面が使う画像の大きさの合計。 -/
theorem needs_eq {p : Pool} (h : p.Ok budget) {a : Array Slot} (hz : a.size = slots) (used : List Nat)
    (slot : ∀ (i : Nat) (s : Slot), p.slots[i]? = some s → a[i]? = some (if i ∈ used then { s with lastUse := p.clock + 1 } else s)) :
    total (·.needs (p.clock + 1)) a = p.demand used := by
  simp only [total, Pool.demand]
  congr 1
  apply List.ext_getElem?
  intro i
  simp only [List.getElem?_map, Array.getElem?_toList]
  by_cases hi : i < slots
  · have e : p.slots[i]? = some (p.slots[i]'(h.size ▸ hi)) := Array.getElem?_eq_getElem (h.size ▸ hi)
    generalize p.slots[i]'(h.size ▸ hi) = s at e
    have := h.late i s e
    rw [slot i s e, List.getElem?_range hi]
    simp only [Option.map_some, e, Option.getD_some, Slot.needs]
    congr 1
    split
    · simp
    · rw [ite_eq_right (by omega)]
  · rw [Array.getElem?_eq_none (by omega), List.getElem?_eq_none (by simp; omega)]; rfl

/-- **画面 1 つ。** -/
theorem prepare_ok {p : Pool} (h : p.Ok budget) (gpu : Nat → Bool) (scene : List (Int32 × Int32)) :
    ∃ p' e new, p.prepare budget gpu scene = some (p', e) ∧ Done budget gpu (uses scene) p p' e new := by
  obtain ⟨a, missing, e, hz, slot, hm⟩ := touch_ok (p.clock + 1) scene p.slots false h.size
  -- 印を付けても、置いてあるものと大きさは変わらない
  have back : ∀ (i : Nat) (u : Slot), a[i]? = some u → ∃ s : Slot, p.slots[i]? = some s ∧ u.size = s.size ∧ u.resident = s.resident ∧
      u.seen = s.seen ∧ u.failed = s.failed ∧ u.lastUse = if i ∈ uses scene then p.clock + 1 else s.lastUse := by
    intro i u hu
    obtain ⟨s, hs⟩ := some_of_size (b := p.slots) (by rw [hz, h.size]) hu
    refine ⟨s, hs, ?_⟩
    rw [slot i s hs] at hu
    simp at hu
    subst hu
    split <;> simp
  have ok₀ : Pool.Ok budget { p with slots := a, clock := p.clock + 1 } := by
    refine ⟨hz, ?_, h.most, ?_, ?_, ?_⟩
    · refine h.used.trans (total_congr (by rw [h.size, hz]) fun i s hs => ⟨_, slot i s hs, ?_⟩).symm
      split <;> rfl
    · intro i u hu
      obtain ⟨s, hs, h1, _⟩ := back i u hu
      exact h1 ▸ h.fit i s hs
    · intro i u hu
      obtain ⟨s, hs, _, _, h3, h4, h5⟩ := back i u hu
      have := h.late i s hs
      simp only
      split at h5 <;> omega
    · obtain ⟨l, e1, e2⟩ := h.gpu
      refine ⟨l, e1, fun i => (e2 i).trans ⟨?_, ?_⟩⟩
      · rintro ⟨s, hs, hr⟩
        exact ⟨_, slot i s hs, by split <;> exact hr⟩
      · rintro ⟨u, hu, hr⟩
        obtain ⟨s, hs, _, h2, _⟩ := back i u hu
        exact ⟨s, hs, h2 ▸ hr⟩
  simp only [Pool.prepare, e, Option.bind_some]
  cases missing with
  | false =>
    -- 使うものは、もうすべて置いてある
    have there := (hm rfl).2
    have there' : ∀ i ∈ uses scene, Pool.Resident { p with slots := a, clock := p.clock + 1 } i := by
      intro i hi
      obtain ⟨s, hs, hr⟩ := there i hi
      exact ⟨_, slot i s hs, by simp [hi, hr]⟩
    exact ⟨_, _, [], rfl, ok₀, by simp, by simp [loads], by simp [loads], by simp [loads], by simp [unloads], by simp,
      fun i hi _ => there' i hi, fun _ i hi _ => .inl (there' i hi), fun _ _ => ⟨rfl, fun i hi _ => there' i hi⟩⟩
  | true =>
    have start : Fill budget { p with slots := a, clock := p.clock + 1 } { pool := { p with slots := a, clock := p.clock + 1 } } [] :=
      ⟨ok₀, rfl, hz, by simp, fun i s₀ e₀ => ⟨s₀, e₀, rfl, rfl, fun _ hr => hr⟩, by simp [loads], by simp [loads], by simp [loads],
        Nat.zero_le _, Nat.zero_le _, by simp [unloads], by simp [unloads]⟩
    have fresh : ∀ (i : Nat) (u : Slot), a[i]? = some u → u.seen ≠ p.clock + 1 := by
      intro i u hu
      obtain ⟨s, hs, _, _, h3, _⟩ := back i u hu
      have := h.late i s hs
      omega
    obtain ⟨f, new, e', q, idle, ev⟩ := loop_ok gpu (slots + 1) start (by
      have := count_le (fun s => decide (s.seen < p.clock + 1)) a
      simp only [rest, decide_eq_true_eq] at *
      omega)
    simp only [ite_true, e', Option.map_some]
    -- 番号 i の、終わったときの様子
    have after : ∀ i, i < slots → ∃ s u : Slot, p.slots[i]? = some s ∧ f.pool.slots[i]? = some u ∧ u.size = s.size ∧
        (i ∈ uses scene → u.lastUse = p.clock + 1 ∧ (s.resident = true → u.resident = true)) ∧ (i ∉ uses scene → u.lastUse ≤ p.clock) := by
      intro i hi
      have hs : p.slots[i]? = some (p.slots[i]'(h.size ▸ hi)) := Array.getElem?_eq_getElem (h.size ▸ hi)
      generalize p.slots[i]'(h.size ▸ hi) = s at hs
      obtain ⟨u, hu, h1, h2, h3⟩ := q.same i _ (slot i s hs)
      refine ⟨s, u, hs, hu, by rw [h1]; split <;> rfl, fun m => ?_, fun m => ?_⟩
      · simp only [m, ite_true] at h2 h3
        exact ⟨h2, h3 trivial⟩
      · simp only [m, ite_false] at h2
        have := h.late i s hs
        omega
    have needed : ∀ i ∈ (loads new).map (·.1), i ∈ uses scene ∧ i < slots := by
      intro i hi
      obtain ⟨u, hu, h1, _⟩ := q.loaded i hi
      have hlt : i < slots := q.ok.size ▸ q.ok.lt hu
      obtain ⟨_, u', _, hu', _, _, h3⟩ := after i hlt
      rw [hu] at hu'; simp at hu'; subst hu'
      refine ⟨Decidable.byContradiction fun m => ?_, hlt⟩
      have := h3 m
      simp only at h1; omega
    have spared : ∀ i ∈ unloads new, i ∉ uses scene ∧ i < slots := by
      intro i hi
      obtain ⟨u, hu, _, h1⟩ := q.dropped i hi
      have hlt : i < slots := q.ok.size ▸ q.ok.lt hu
      obtain ⟨_, u', _, hu', _, h3, _⟩ := after i hlt
      rw [hu] at hu'; simp at hu'; subst hu'
      refine ⟨fun m => ?_, hlt⟩
      have := (h3 m).1
      simp only at h1; omega
    have ev : p.demand (uses scene) ≤ budget → Every gpu (p.clock + 1) f new := by
      intro hd
      refine ev (by simp only [needs_eq h hz _ slot]; exact hd) ⟨?_, fun _ => ⟨rfl, ?_⟩⟩
      · intro i u hu _ hs; exact absurd hs (fresh i u hu)
      · intro i u hu _ hs; exact absurd hs (fresh i u hu)
    -- 使うもので登録されているものは、置いてあるか、番が来たか
    have turn : ∀ i ∈ uses scene, p.Registered i → ∃ u : Slot, f.pool.slots[i]? = some u ∧ u.lastUse = p.clock + 1 ∧ (u.resident = true ∨ u.seen = p.clock + 1) := by
      intro i hi hr
      obtain ⟨s', hs', hr⟩ := hr
      obtain ⟨s, u, hs, hu, h1, h2, _⟩ := after i (h.size ▸ h.lt hs')
      rw [hs] at hs'; simp at hs'; subst hs'
      refine ⟨u, hu, (h2 hi).1, ?_⟩
      have w := idle i u hu
      have l := q.ok.late i u hu
      have c := q.clock
      simp only at w c
      rw [c] at l
      cases r : u.resident with
      | true => exact .inl rfl
      | false =>
        right
        simp [Slot.waiting, (h2 hi).1, r] at w
        omega
    refine ⟨_, _, new, rfl, q.ok, q.calls, q.once, by rw [q.sent]; exact q.most, fun i hi => (needed i hi).1, fun i hi => (spared i hi).1, ?_, ?_, ?_, ?_⟩
    · have h1 := few_of_nodup q.once fun i hi => (needed i hi).2
      have h2 := few_of_nodup q.gone fun i hi => (spared i hi).2
      rw [length_calls]
      simp only [List.length_map] at h1
      omega
    · rintro i hi ⟨s', hs', hr⟩
      obtain ⟨s, u, hs, hu, _, h2, _⟩ := after i (h.size ▸ h.lt hs')
      rw [hs] at hs'; simp at hs'; subst hs'
      exact ⟨u, hu, (h2 hi).2 hr⟩
    · intro hd i hi hr
      obtain ⟨u, hu, h1, h2⟩ := turn i hi hr
      rcases h2 with h2 | h2
      · exact .inl ⟨u, hu, h2⟩
      · exact .inr ((ev hd).tried i u hu h1 h2)
    · intro hd g
      obtain ⟨h1, h2⟩ := (ev hd).all g
      refine ⟨h1, fun i hi hr => ?_⟩
      obtain ⟨u, hu, h3, h4⟩ := turn i hi hr
      rcases h4 with h4 | h4
      · exact ⟨u, hu, h4⟩
      · exact ⟨u, hu, h2 i u hu h3 h4⟩

/-! ## 登録 -/

/-- **受け付けた画像の配列の長さは、本当に 幅 × 高さ × 4 バイト。** 64 ビットで掛けるので、あふれた答えと一致してしまうことがない。 -/
theorem bytes_ok {w h len : Int32} (hw : 1 ≤ w) (hh : 1 ≤ h) (hl : 0 ≤ len) (e : len.toInt64 = bytes w h) :
    (bytes w h).toInt = w.toInt * h.toInt * 4 ∧ len.toInt = w.toInt * h.toInt * 4 ∧ 0 < w.toInt * h.toInt := by
  have hw : 1 ≤ w.toInt := by simpa [Int32.le_iff_toInt_le] using hw
  have hh : 1 ≤ h.toInt := by simpa [Int32.le_iff_toInt_le] using hh
  have hl : 0 ≤ len.toInt := by simpa [Int32.le_iff_toInt_le] using hl
  have hw' : w.toInt < 2 ^ 31 := w.toInt_lt
  have hh' : h.toInt < 2 ^ 31 := h.toInt_lt
  have lo : 1 * 1 ≤ w.toInt * h.toInt := Int.mul_le_mul hw hh (by omega) (by omega)
  have hi : w.toInt * h.toInt ≤ (2 ^ 31 - 1) * (2 ^ 31 - 1) := Int.mul_le_mul (by omega) (by omega) (by omega) (by omega)
  have e' := congrArg Int64.toInt e
  simp only [bytes, Int64.toInt_mul, Int32.toInt_toInt64] at e' ⊢
  generalize w.toInt * h.toInt = x at *
  have four : (4 : Int64).toInt = 4 := by decide
  rw [four] at e' ⊢
  have h1 : x.bmod (2 ^ 64) = x := Int.bmod_eq_of_le (by omega) (by omega)
  rw [h1, Int.bmod_def] at e' ⊢
  split at e' <;> split <;> omega

/-- 登録できたら、その番号には、頼まれた大きさの、まだ GPU に置いていない画像が入る。断ったら何も変わらない。 -/
theorem register_ok {p : Pool} (q : p.Ok budget) (atlas w h len : Int32) (hl : 0 ≤ len) :
    ∃ p' b, p.register budget atlas w h len = some (p', b) ∧ p'.Ok budget ∧ (b = false → p' = p) ∧
      (b = true → len.toInt = w.toInt * h.toInt * 4 ∧
        ∃ s : Slot, p'.slots[atlas.toInt.toNat]? = some s ∧ (s.size : Int) = w.toInt * h.toInt * 4 ∧ 0 < s.size ∧ s.resident = false) := by
  unfold Pool.register
  by_cases c1 : atlas < 0 ∨ atlas ≥ 256
  · rw [ite_eq_left c1]; exact ⟨p, false, rfl, q, fun _ => rfl, by simp⟩
  rw [ite_eq_right c1]
  by_cases c2 : w < 1 ∨ h < 1 ∨ len.toInt64 ≠ bytes w h
  · rw [ite_eq_left c2]; exact ⟨p, false, rfl, q, fun _ => rfl, by simp⟩
  rw [ite_eq_right c2]
  by_cases c3 : (bytes w h).toInt > budget
  · rw [ite_eq_left c3]; exact ⟨p, false, rfl, q, fun _ => rfl, by simp⟩
  rw [ite_eq_right c3]
  simp only [not_or, Int32.not_lt, Decidable.not_not] at c2
  obtain ⟨b1, b2, b3⟩ := bytes_ok c2.1 c2.2.1 hl c2.2.2
  have hi : atlas.toInt.toNat < p.slots.size := by
    simp only [not_or, ge_iff_le, Int32.le_iff_toInt_le, Int32.lt_iff_toInt_lt] at c1
    have h1 : 0 ≤ atlas.toInt := by simpa using c1.1
    have h2 : atlas.toInt < 256 := by simpa using c1.2
    rw [q.size]
    show atlas.toInt.toNat < 256
    omega
  generalize atlas.toInt.toNat = i at hi
  have hs : p.slots[i]? = some p.slots[i] := Array.getElem?_eq_getElem hi
  generalize p.slots[i] = s at hs
  obtain ⟨p₁, e₁, q₁, _, _, s₁⟩ := drop_ok q hs
  have hs₁ := s₁ i s hs
  rw [ite_eq_left rfl] at hs₁
  have hi₁ := q₁.lt hs₁
  have hn : ((bytes w h).toInt.toNat : Int) = w.toInt * h.toInt * 4 ∧ (bytes w h).toInt.toNat ≤ budget := by omega
  simp only [e₁, hs₁, Option.bind_some, put_eq _ hi₁, Option.map_some]
  generalize (bytes w h).toInt.toNat = n at hn
  have late := q₁.late i _ hs₁
  exact ⟨_, true, rfl, q₁.set hs₁ { s with resident := false, size := n } hi₁ (by simp [Slot.weight]) q₁.most hn.2 late (q₁.gpu.same hs₁ hi₁ rfl),
    by simp, fun _ => ⟨b2, { s with resident := false, size := n }, by simp, hn.1, by simp only; omega, rfl⟩⟩

/-! ## 登録と画面の列 -/

/-- 配列の長さは 0 以上 -/
def Op.Real : Op → Prop
  | .register _ _ _ len => 0 ≤ len
  | .prepare _ => True

/-- **登録と画面とが、どんな順で何回来て、GPU が何と答えても、置き場は壊れない。** -/
theorem run_ok (budget : Nat) (gpu : Nat → Bool) (ops : List Op) (h : ∀ op ∈ ops, op.Real) :
    ∃ p, ({} : Pool).run budget gpu ops = some p ∧ p.Ok budget := by
  suffices ∀ p : Pool, p.Ok budget → ∃ p', p.run budget gpu ops = some p' ∧ p'.Ok budget from this {} (new_ok budget)
  induction ops with
  | nil => intro p q; exact ⟨p, rfl, q⟩
  | cons op ops ih =>
    intro p q
    have ⟨p₁, e₁, q₁⟩ : ∃ p₁, p.step budget gpu op = some p₁ ∧ p₁.Ok budget := by
      cases op with
      | register atlas w hh len =>
        obtain ⟨p₁, b, e, q₁, _⟩ := register_ok q atlas w hh len (show (Op.register atlas w hh len).Real from h _ (by simp))
        exact ⟨p₁, by simp [Pool.step, e], q₁⟩
      | prepare scene =>
        obtain ⟨p₁, b, new, e, d⟩ := prepare_ok q gpu scene
        exact ⟨p₁, by simp [Pool.step, e], d.ok⟩
    obtain ⟨p', e', q'⟩ := ih (fun op m => h op (by simp [m])) p₁ q₁
    exact ⟨p', by simp only [Pool.run, e₁, Option.bind_some, e'], q'⟩

end Solfege.Atlas
