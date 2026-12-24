import Solfege.Lines
/-!
# 要素の集まり (`NodeSet`)

動いているスクロールや、いちばん手前の層を探すときの印など、画面の要素を溜めておく所。どの要素を何度入れるかは UI が決められる。
示すのは、足す・外す・絞る・空にするを、どんな順で何回繰り返しても

* 配列の外を読み書きしない (`none` にならない)
* 1 つの番号には 1 つしか入らない。だから、入っている数は木の置き場の大きさを超えない
* 中身は、足したものから外したものを除いたもの、そのもの
-/
namespace Solfege.NodeSet
open Solfege.Lines (put)

/-- 要素。index は木の中の番号。tag は、同じ番号の別の要素を区別する (実装では参照の比較)。 -/
structure Item where
  index : Nat
  tag   : Nat
deriving DecidableEq, Repr

structure Nodes where
  items : Array Item := #[]
  /-- 番号 → `items` の中の位置 + 1。0 なら、いない -/
  place : Array Nat := Array.replicate 64 0

/-- `placeOf` -/
def Nodes.at (s : Nodes) (i : Nat) : Nat := if h : i < s.place.size then s.place[i] else 0

/-- `has` -/
def Nodes.has (s : Nodes) (n : Item) : Option Bool :=
  if s.at n.index > 0 then (s.items[s.at n.index - 1]?).map (· == n) else some false

/-- 番号 i が入る大きさまで広げる。 -/
def widen (place : Array Nat) (i : Nat) : Array Nat :=
  if i ≥ place.size then place ++ Array.replicate (max (i + 1) (place.size * 2) - place.size) 0 else place

/-- `add` -/
def Nodes.add (s : Nodes) (n : Item) : Option Nodes :=
  let place := widen s.place n.index
  (place[n.index]?).bind fun p =>
    if p > 0 then (put s.items (p - 1) n).map fun items => { items, place }
    else (put place n.index (s.items.size + 1)).map fun place => { items := s.items.push n, place }

/-- `remove`。空いた所には、いちばん後ろのものが入る。 -/
def Nodes.remove (s : Nodes) (n : Item) : Option Nodes :=
  (s.has n).bind fun h =>
    if h then
      s.items.back?.bind fun last =>
      (put s.place n.index 0).bind fun place =>
        if last = n then some { items := s.items.pop, place }
        else
          (put s.items.pop (s.at n.index - 1) last).bind fun items =>
          (put place last.index (s.at n.index)).map fun place => { items, place }
    else some s

/-- `retain` の 1 つぶん。i は見る位置、kept は残した数。 -/
def Nodes.retainFrom (p : Item → Bool) : Nat → Nat → Nat → Nodes → Option (Nodes × Nat)
  | 0, _, kept, s => some (s, kept)
  | n + 1, i, kept, s =>
    (s.items[i]?).bind fun x =>
    (put s.place x.index 0).bind fun place =>
      if p x then
        (put s.items kept x).bind fun items =>
        (put place x.index (kept + 1)).bind fun place => retainFrom p n (i + 1) (kept + 1) { items, place }
      else retainFrom p n (i + 1) kept { s with place }

/-- `retain` -/
def Nodes.retain (p : Item → Bool) (s : Nodes) : Option Nodes :=
  (s.retainFrom p s.items.size 0 0).map fun r => { r.1 with items := r.1.items.take r.2 }

/-- `clear` の 1 つぶん。 -/
def forget : List Item → Array Nat → Option (Array Nat)
  | [], place => some place
  | x :: xs, place => (put place x.index 0).bind (forget xs)

/-- `clear` -/
def Nodes.clear (s : Nodes) : Option Nodes := (forget s.items.toList s.place).map fun place => { items := #[], place }

/-- いつでも成り立っていること: 番号の表と、並びとが、互いを指している。 -/
structure Nodes.Ok (s : Nodes) : Prop where
  /-- 並びの中のものは、表から引ける。 -/
  there : ∀ i x, s.items[i]? = some x → s.place[x.index]? = some (i + 1)
  /-- 表が指す所には、その番号のものがいる。 -/
  back  : ∀ k q, s.place[k]? = some (q + 1) → ∃ x, s.items[q]? = some x ∧ x.index = k

theorem put_eq {a : Array α} {i : Nat} (v : α) (h : i < a.size) : put a i v = some (a.set i v h) := by simp [put, h]

theorem new_ok : ({} : Nodes).Ok := by
  constructor
  · intro i x h; simp at h
  · intro k q h
    simp only [Array.getElem?_replicate] at h
    split at h <;> simp at h

/-- 同じ番号のものは 1 つしかない。 -/
theorem Nodes.Ok.unique {s : Nodes} (h : s.Ok) {i j : Nat} {x y : Item} (hi : s.items[i]? = some x) (hj : s.items[j]? = some y) (e : x.index = y.index) :
    i = j := by
  have a := h.there i x hi
  have b := h.there j y hj
  rw [e, b] at a
  simpa using a.symm

theorem Nodes.Ok.lt {s : Nodes} (h : s.Ok) {i : Nat} {x : Item} (hi : s.items[i]? = some x) : x.index < s.place.size :=
  (Array.getElem?_eq_some_iff.1 (h.there i x hi)).1

theorem at_eq (s : Nodes) (i p : Nat) (h : s.place[i]? = some p) : s.at i = p := by
  obtain ⟨hi, e⟩ := Array.getElem?_eq_some_iff.1 h
  simp [Nodes.at, hi, e]

theorem at_pos (s : Nodes) (i : Nat) (h : s.at i > 0) : s.place[i]? = some (s.at i) := by
  unfold Nodes.at at h ⊢
  split at h
  · rename_i hi; simp [hi]
  · simp at h

/-- `has` は、いるかどうかを正しく答える。 -/
theorem has_ok {s : Nodes} (h : s.Ok) (n : Item) : ∃ b, s.has n = some b ∧ (b = true ↔ n ∈ s.items) := by
  unfold Nodes.has
  by_cases h0 : s.at n.index > 0
  · rw [ite_eq_left h0]
    have hp := at_pos s n.index h0
    obtain ⟨q, hq⟩ : ∃ q, s.at n.index = q + 1 := ⟨s.at n.index - 1, by omega⟩
    rw [hq] at hp ⊢
    obtain ⟨x, hx, ex⟩ := h.back _ _ hp
    refine ⟨x == n, by simp [hx], ?_⟩
    constructor
    · intro e
      have : x = n := by simpa using e
      subst this
      exact Array.mem_of_getElem? hx
    · intro m
      obtain ⟨j, hj⟩ := Array.getElem?_of_mem m
      have := h.unique hx hj ex
      subst this
      rw [hx] at hj
      simpa using hj
  · rw [ite_eq_right h0]
    refine ⟨false, rfl, by simp, ?_⟩
    intro m
    obtain ⟨j, hj⟩ := Array.getElem?_of_mem m
    have := at_eq s _ _ (h.there j n hj)
    omega

theorem widen_get (place : Array Nat) (i k : Nat) (p : Nat) (h : (widen place i)[k]? = some p) (h0 : p > 0) : place[k]? = some p := by
  unfold widen at h
  split at h
  · rw [Array.getElem?_append] at h
    split at h
    · exact h
    · simp only [Array.getElem?_replicate] at h
      split at h <;> simp at h; omega
  · exact h

theorem widen_keep (place : Array Nat) (i k : Nat) (p : Nat) (h : place[k]? = some p) : (widen place i)[k]? = some p := by
  unfold widen
  split
  · rw [Array.getElem?_append, ite_eq_left (Array.getElem?_eq_some_iff.1 h).1]
    exact h
  · exact h

theorem widen_lt (place : Array Nat) (i : Nat) : i < (widen place i).size := by
  unfold widen
  split
  · simp only [Array.size_append, Array.size_replicate]; omega
  · omega

/-- **足す。** 同じ番号のものがいれば入れ替わり、ほかはそのまま。 -/
theorem add_ok {s : Nodes} (h : s.Ok) (n : Item) :
    ∃ s', s.add n = some s' ∧ s'.Ok ∧ ∀ m, m ∈ s'.items ↔ m = n ∨ (m ∈ s.items ∧ m.index ≠ n.index) := by
  unfold Nodes.add
  have hw := widen_lt s.place n.index
  generalize hpl : widen s.place n.index = place at hw
  have get := fun k p => widen_get s.place n.index k p
  have keep := fun k p => widen_keep s.place n.index k p
  rw [hpl] at get keep
  simp only [Array.getElem?_eq_getElem hw, Option.bind_some]
  by_cases h0 : place[n.index] > 0
  · rw [ite_eq_left h0]
    obtain ⟨q, hq⟩ : ∃ q, place[n.index] = q + 1 := ⟨place[n.index] - 1, by omega⟩
    have hp : place[n.index]? = some (q + 1) := by rw [Array.getElem?_eq_getElem hw, hq]
    obtain ⟨x, hx, ex⟩ := h.back _ _ (get _ _ hp (by omega))
    have hlt := (Array.getElem?_eq_some_iff.1 hx).1
    rw [hq, Nat.add_sub_cancel, put_eq n hlt]
    refine ⟨_, rfl, ⟨?_, ?_⟩, ?_⟩
    · intro i y hy
      simp only [Array.getElem?_set] at hy
      split at hy
      · rename_i e; subst e; simp at hy; subst hy; exact hp
      · exact keep _ _ (h.there i y hy)
    · intro k q' hk
      obtain ⟨y, hy, ey⟩ := h.back k q' (get _ _ hk (by omega))
      simp only [Array.getElem?_set]
      by_cases e : q = q'
      · subst e
        rw [hx] at hy
        simp only [Option.some.injEq] at hy
        subst hy
        exact ⟨n, by simp, by omega⟩
      · exact ⟨y, by simp [e, hy], ey⟩
    · intro m
      constructor
      · intro hm
        obtain ⟨j, hj⟩ := Array.getElem?_of_mem hm
        simp only [Array.getElem?_set] at hj
        split at hj
        · simp at hj; exact .inl hj.symm
        · rename_i ne
          refine .inr ⟨Array.mem_of_getElem? hj, fun e => ne ?_⟩
          exact h.unique hx hj (by omega)
      · intro hm
        rcases hm with rfl | ⟨hm, ne⟩
        · exact Array.mem_of_getElem? (i := q) (by simp)
        · obtain ⟨j, hj⟩ := Array.getElem?_of_mem hm
          refine Array.mem_of_getElem? (i := j) ?_
          simp only [Array.getElem?_set]
          split
          · rename_i e; subst e; rw [hx] at hj; simp at hj; subst hj; exact absurd ex ne
          · exact hj
  · rw [ite_eq_right h0, put_eq _ hw]
    have none : ∀ (i : Nat) (y : Item), s.items[i]? = some y → y.index ≠ n.index := by
      intro i y hy e
      have := keep _ _ (h.there i y hy)
      rw [e, Array.getElem?_eq_getElem hw] at this
      simp at this
      omega
    refine ⟨_, rfl, ⟨?_, ?_⟩, ?_⟩
    · intro i y hy
      simp only [Array.getElem?_push] at hy
      simp only [Array.getElem?_set]
      split at hy
      · rename_i e; simp at hy; subst hy; subst e; simp
      · have := none i y hy
        simp only [Ne.symm this, ite_false]
        exact keep _ _ (h.there i y hy)
    · intro k q hk
      simp only [Array.getElem?_set] at hk
      simp only [Array.getElem?_push]
      split at hk
      · rename_i e
        simp at hk
        exact ⟨n, by simp [← hk], e⟩
      · obtain ⟨y, hy, ey⟩ := h.back k q (get _ _ hk (by omega))
        have := (Array.getElem?_eq_some_iff.1 hy).1
        exact ⟨y, by simp [hy]; omega, ey⟩
    · intro m
      simp only [Array.mem_push]
      constructor
      · rintro (hm | rfl)
        · obtain ⟨j, hj⟩ := Array.getElem?_of_mem hm
          exact .inr ⟨hm, none j m hj⟩
        · exact .inl rfl
      · rintro (rfl | ⟨hm, _⟩)
        · exact .inr rfl
        · exact .inl hm

/-- **外す。** ほかはそのまま。 -/
theorem remove_ok {s : Nodes} (h : s.Ok) (n : Item) : ∃ s', s.remove n = some s' ∧ s'.Ok ∧ ∀ m, m ∈ s'.items ↔ m ∈ s.items ∧ m ≠ n := by
  unfold Nodes.remove
  obtain ⟨b, e, hb⟩ := has_ok h n
  rw [e, Option.bind_some]
  cases b with
  | false =>
    refine ⟨s, rfl, h, fun m => ⟨fun hm => ⟨hm, ?_⟩, fun hm => hm.1⟩⟩
    rintro rfl
    exact absurd (hb.2 hm) (by simp)
  | true =>
    have hm := hb.1 rfl
    obtain ⟨i, hi⟩ := Array.getElem?_of_mem hm
    have hat := at_eq s _ _ (h.there i n hi)
    have hil := (Array.getElem?_eq_some_iff.1 hi).1
    have hnl := h.lt hi
    simp only [ite_true, hat, Nat.add_sub_cancel]
    have hlast : s.items.back? = some s.items[s.items.size - 1] := by
      rw [Array.back?_eq_getElem?, Array.getElem?_eq_getElem]
    rw [hlast, Option.bind_some, put_eq 0 hnl, Option.bind_some]
    have hl : s.items[s.items.size - 1]? = some s.items[s.items.size - 1] := Array.getElem?_eq_getElem _
    generalize s.items[s.items.size - 1] = last at hl
    by_cases h1 : last = n
    · rw [ite_eq_left h1]
      subst h1
      have hie := h.unique hi hl rfl
      refine ⟨_, rfl, ⟨?_, ?_⟩, ?_⟩
      · intro j y hy
        simp only [Array.getElem?_pop] at hy
        split at hy
        · rename_i hj
          simp only [Array.getElem?_set]
          split
          · rename_i e'
            have := h.unique hi hy e'
            omega
          · exact h.there j y hy
        · simp at hy
      · intro k q hk
        simp only [Array.getElem?_set] at hk
        split at hk
        · simp at hk
        · rename_i ne
          obtain ⟨y, hy, ey⟩ := h.back k q hk
          have hql := (Array.getElem?_eq_some_iff.1 hy).1
          have : q ≠ i := by rintro rfl; rw [hi] at hy; simp at hy; subst hy; exact ne ey
          exact ⟨y, by simp only [Array.getElem?_pop]; rw [ite_eq_left (by omega)]; exact hy, ey⟩
      · intro m
        constructor
        · intro hm'
          obtain ⟨j, hj⟩ := Array.getElem?_of_mem hm'
          simp only [Array.getElem?_pop] at hj
          split at hj
          · refine ⟨Array.mem_of_getElem? hj, ?_⟩
            rintro rfl
            have := h.unique hi hj rfl
            omega
          · simp at hj
        · rintro ⟨hm', ne⟩
          obtain ⟨j, hj⟩ := Array.getElem?_of_mem hm'
          have hjl := (Array.getElem?_eq_some_iff.1 hj).1
          refine Array.mem_of_getElem? (i := j) ?_
          simp only [Array.getElem?_pop]
          rw [ite_eq_left ?_]
          · exact hj
          · have : j ≠ i := by rintro rfl; rw [hi] at hj; simp at hj; exact ne hj.symm
            omega
    · rw [ite_eq_right h1]
      have hie : i ≠ s.items.size - 1 := by rintro rfl; rw [hi] at hl; simp at hl; exact h1 hl.symm
      have hli := h.lt hl
      have hne : n.index ≠ last.index := fun e' => hie (h.unique hi hl e')
      rw [put_eq last (by simp; omega), Option.bind_some, put_eq _ (by simp; omega)]
      refine ⟨_, rfl, ⟨?_, ?_⟩, ?_⟩
      · intro j y hy
        simp only [Array.getElem?_set, Array.getElem?_pop] at hy ⊢
        split at hy
        · rename_i e'; subst e'; simp at hy; subst hy; simp
        · rename_i ne
          split at hy
          · rename_i hj
            have h2 : last.index ≠ y.index := fun e' => by have := h.unique hl hy e'; omega
            have h3 : n.index ≠ y.index := fun e' => ne (h.unique hi hy e')
            simp only [h2, h3, ite_false]
            exact h.there j y hy
          · simp at hy
      · intro k q hk
        simp only [Array.getElem?_set, Array.getElem?_pop] at hk ⊢
        split at hk
        · rename_i e'
          simp at hk
          exact ⟨last, by simp [← hk], e'⟩
        · rename_i ne
          split at hk
          · simp at hk
          · rename_i ne'
            obtain ⟨y, hy, ey⟩ := h.back k q hk
            have hql := (Array.getElem?_eq_some_iff.1 hy).1
            have h2 : i ≠ q := by rintro rfl; rw [hi] at hy; simp at hy; subst hy; exact ne' ey
            have h3 : q ≠ s.items.size - 1 := by rintro rfl; rw [hl] at hy; simp at hy; subst hy; exact ne ey
            refine ⟨y, ?_, ey⟩
            rw [ite_eq_right h2, ite_eq_left (by omega)]
            exact hy
      · intro m
        constructor
        · intro hm'
          obtain ⟨j, hj⟩ := Array.getElem?_of_mem hm'
          simp only [Array.getElem?_set, Array.getElem?_pop] at hj
          split at hj
          · simp at hj; subst hj; exact ⟨Array.mem_of_getElem? hl, h1⟩
          · rename_i ne
            split at hj
            · refine ⟨Array.mem_of_getElem? hj, ?_⟩
              rintro rfl
              exact ne (h.unique hi hj rfl)
            · simp at hj
        · rintro ⟨hm', ne⟩
          obtain ⟨j, hj⟩ := Array.getElem?_of_mem hm'
          have hjl := (Array.getElem?_eq_some_iff.1 hj).1
          have hji : i ≠ j := by rintro rfl; rw [hi] at hj; simp at hj; exact ne hj.symm
          by_cases hj1 : j = s.items.size - 1
          · subst hj1
            rw [hl] at hj
            simp at hj
            subst hj
            exact Array.mem_of_getElem? (i := i) (by simp only [Array.getElem?_set]; simp)
          · refine Array.mem_of_getElem? (i := j) ?_
            simp only [Array.getElem?_set, Array.getElem?_pop]
            rw [ite_eq_right hji, ite_eq_left (by omega)]
            exact hj

/-- **入っている数は、木の置き場の大きさまで。** 番号がどれも cap より小さければ、入っているのは cap 個まで。 -/
theorem Nodes.Ok.size_le {s : Nodes} (h : s.Ok) (cap : Nat) (hc : ∀ x ∈ s.items, x.index < cap) : s.items.size ≤ cap := by
  have hn : (s.items.toList.map Item.index).Nodup := by
    rw [List.nodup_iff_eq_of_getElem_eq]
    intro i j hi hj e
    simp only [List.length_map, Array.length_toList] at hi hj
    simp only [List.getElem_map, Array.getElem_toList] at e
    exact h.unique (Array.getElem?_eq_getElem hi) (Array.getElem?_eq_getElem hj) e
  have hs : s.items.toList.map Item.index ⊆ List.range cap := by
    intro k hk
    obtain ⟨x, hx, rfl⟩ := List.mem_map.1 hk
    exact List.mem_range.2 (hc x (Array.mem_toList_iff.1 hx))
  have := hn.length_le_of_subset hs
  simpa using this

/-- 絞っている途中で成り立っていること。xs は初めの並び。i の手前までを見て、kept 個を残した。 -/
structure Half (p : Item → Bool) (xs : Array Item) (i kept : Nat) (s : Nodes) : Prop where
  size  : s.items.size = xs.size
  le    : kept ≤ i ∧ i ≤ xs.size
  front : s.items.toList.take kept = (xs.toList.take i).filter p
  rest  : ∀ j, i ≤ j → s.items[j]? = xs[j]?
  there : ∀ j x, s.items[j]? = some x → (j < kept ∨ i ≤ j) → s.place[x.index]? = some (j + 1)
  back  : ∀ k q, s.place[k]? = some (q + 1) → (q < kept ∨ i ≤ q) ∧ ∃ x, s.items[q]? = some x ∧ x.index = k

theorem retainFrom_ok (p : Item → Bool) (xs : Array Item) :
    ∀ (n i kept : Nat) (s : Nodes), n + i = xs.size → Half p xs i kept s → ∃ s' k, s.retainFrom p n i kept = some (s', k) ∧ Half p xs xs.size k s'
  | 0, i, kept, s, hn, h => ⟨s, kept, rfl, by have : i = xs.size := by omega
                                              subst this; exact h⟩
  | n + 1, i, kept, s, hn, h => by
    have hi : i < s.items.size := by have := h.size; omega
    have hx : s.items[i]? = some s.items[i] := Array.getElem?_eq_getElem hi
    have hxs : xs[i]? = some s.items[i] := by rw [← h.rest i (Nat.le_refl _)]; exact hx
    unfold Nodes.retainFrom
    rw [hx, Option.bind_some]
    generalize s.items[i] = x at hx hxs
    have hp := h.there i x hx (.inr (Nat.le_refl _))
    have hpl := (Array.getElem?_eq_some_iff.1 hp).1
    have ne : ∀ j y, s.items[j]? = some y → (j < kept ∨ i ≤ j) → j ≠ i → x.index ≠ y.index := by
      intro j y hy live hj e
      have := h.there j y hy live
      rw [← e, hp] at this
      simp at this
      omega
    have take : (xs.toList.take (i + 1)).filter p = (xs.toList.take i).filter p ++ if p x then [x] else [] := by
      rw [List.take_add_one, List.filter_append]
      simp only [Array.getElem?_toList, hxs, Option.toList_some]
      by_cases hpx : p x <;> simp [hpx]
    rw [put_eq 0 hpl, Option.bind_some]
    have le := h.le
    have hs := h.size
    by_cases hpx : p x
    · rw [ite_eq_left hpx, put_eq x (by omega), Option.bind_some, put_eq _ (by simp; exact hpl), Option.bind_some]
      refine retainFrom_ok p xs n (i + 1) (kept + 1) _ (by omega) ⟨?_, by omega, ?_, ?_, ?_, ?_⟩
      · simp only [Array.size_set]; exact hs
      · rw [take, ite_eq_left hpx, ← h.front]
        simp only [Array.toList_set]
        rw [List.take_add_one, List.take_set_of_le (Nat.le_refl _)]
        congr 1
        rw [List.getElem?_set_self (by simp; omega)]
        rfl
      · intro j hj
        simp only [Array.getElem?_set]
        rw [ite_eq_right (by omega)]
        exact h.rest j (by omega)
      · intro j y hy live
        simp only [Array.getElem?_set] at hy ⊢
        split at hy
        · rename_i e; subst e; simp at hy; subst hy; simp
        · rename_i hk
          have := ne j y hy (by omega) (by omega)
          simp only [this, ite_false]
          exact h.there j y hy (by omega)
      · intro k q hk
        simp only [Array.getElem?_set] at hk ⊢
        split at hk
        · rename_i e
          simp at hk
          subst hk
          exact ⟨.inl (by omega), x, by simp, e⟩
        · rename_i ne'
          obtain ⟨live, y, hy, ey⟩ := h.back k q hk
          have hqi : q ≠ i := by rintro rfl; rw [hx] at hy; simp at hy; subst hy; exact ne' ey
          exact ⟨by omega, y, by rw [ite_eq_right (by omega)]; exact hy, ey⟩
    · rw [ite_eq_right hpx]
      refine retainFrom_ok p xs n (i + 1) kept _ (by omega) ⟨hs, by omega, ?_, ?_, ?_, ?_⟩
      · rw [take, ite_eq_right hpx, List.append_nil]; exact h.front
      · intro j hj; exact h.rest j (by omega)
      · intro j y hy live
        have := ne j y hy (by omega) (by omega)
        simp only [Array.getElem?_set, this, ite_false]
        exact h.there j y hy (by omega)
      · intro k q hk
        simp only [Array.getElem?_set] at hk
        split at hk
        · simp at hk
        · rename_i ne'
          obtain ⟨live, y, hy, ey⟩ := h.back k q hk
          have hqi : q ≠ i := by rintro rfl; rw [hx] at hy; simp at hy; subst hy; exact ne' ey
          exact ⟨by omega, y, hy, ey⟩

/-- **絞る。** 条件に合うものだけが、並びを変えずに残る。 -/
theorem retain_ok {s : Nodes} (h : s.Ok) (p : Item → Bool) : ∃ s', s.retain p = some s' ∧ s'.Ok ∧ s'.items = s.items.filter p := by
  obtain ⟨s', k, e, hh⟩ := retainFrom_ok p s.items s.items.size 0 0 s (by omega)
    ⟨rfl, by omega, by simp, fun _ _ => rfl, fun j x hx _ => h.there j x hx, fun k q hk => ⟨.inr (Nat.zero_le _), h.back k q hk⟩⟩
  refine ⟨{ s' with items := s'.items.take k }, by unfold Nodes.retain; rw [e]; rfl, ⟨?_, ?_⟩, ?_⟩
  · intro j x hx
    simp only [Array.take_eq_extract, Array.getElem?_extract] at hx
    split at hx
    · rename_i hj
      exact hh.there j x (by simpa using hx) (.inl (by omega))
    · simp at hx
  · intro i q hq
    obtain ⟨live, x, hx, ex⟩ := hh.back i q hq
    have hql := (Array.getElem?_eq_some_iff.1 hx).1
    have hs := hh.size
    refine ⟨x, ?_, ex⟩
    simp only [Array.take_eq_extract, Array.getElem?_extract]
    rw [ite_eq_left (by omega)]
    simpa using hx
  · apply Array.ext'
    have := hh.front
    rw [List.take_of_length_le (l := s.items.toList) (by simp)] at this
    simpa [Array.take_eq_extract, Array.toList_extract, List.extract_eq_take_drop] using this

theorem forget_ok : ∀ (xs : List Item) (place : Array Nat), (∀ x ∈ xs, x.index < place.size) →
    ∃ place', forget xs place = some place' ∧ ∀ k q, place'[k]? = some (q + 1) → place[k]? = some (q + 1) ∧ ∀ x ∈ xs, x.index ≠ k
  | [], place, _ => ⟨place, rfl, fun _ _ h => ⟨h, by simp⟩⟩
  | x :: xs, place, h => by
    have hx := h x (by simp)
    obtain ⟨place', e, he⟩ := forget_ok xs (place.set x.index 0 hx) (fun y hy => by simp; exact h y (by simp [hy]))
    refine ⟨place', by unfold forget; rw [put_eq 0 hx]; exact e, ?_⟩
    intro k q hk
    obtain ⟨h1, h2⟩ := he k q hk
    simp only [Array.getElem?_set] at h1
    split at h1
    · simp at h1
    · rename_i ne
      exact ⟨h1, by intro y hy; rcases List.mem_cons.1 hy with rfl | hy
                    · exact ne
                    · exact h2 y hy⟩

/-- **空にする。** -/
theorem clear_ok {s : Nodes} (h : s.Ok) : ∃ s', s.clear = some s' ∧ s'.Ok ∧ s'.items = #[] := by
  obtain ⟨place, e, he⟩ := forget_ok s.items.toList s.place (by
    intro x hx
    obtain ⟨i, hi⟩ := Array.getElem?_of_mem (Array.mem_toList_iff.1 hx)
    exact h.lt hi)
  refine ⟨{ items := #[], place }, by unfold Nodes.clear; rw [e]; rfl, ⟨by simp, ?_⟩, rfl⟩
  intro k q hk
  obtain ⟨h1, h2⟩ := he k q hk
  obtain ⟨x, hx, ex⟩ := h.back k q h1
  exact absurd ex (h2 x (Array.mem_toList_iff.2 (Array.mem_of_getElem? hx)))

inductive Op where
  | add (n : Item)
  | remove (n : Item)
  | retain (p : Item → Bool)
  | clear

def Nodes.apply (s : Nodes) : Op → Option Nodes
  | .add n => s.add n
  | .remove n => s.remove n
  | .retain p => s.retain p
  | .clear => s.clear

def Nodes.run (s : Nodes) : List Op → Option Nodes
  | [] => some s
  | op :: ops => (s.apply op).bind fun s => s.run ops

/-- どれだけ繰り返しても、入れたものの番号が cap より小さければ、入っているのは cap 個まで。 -/
theorem run_ok (cap : Nat) : ∀ (ops : List Op) {s : Nodes}, s.Ok → (∀ x ∈ s.items, x.index < cap) → (∀ n, .add n ∈ ops → n.index < cap) →
    ∃ s', s.run ops = some s' ∧ s'.Ok ∧ s'.items.size ≤ cap
  | [], s, h, hc, _ => ⟨s, rfl, h, h.size_le cap hc⟩
  | op :: ops, s, h, hc, ho => by
    have go : ∀ {s1 : Nodes}, s.apply op = some s1 → s1.Ok → (∀ x ∈ s1.items, x.index < cap) →
        ∃ s', s.run (op :: ops) = some s' ∧ s'.Ok ∧ s'.items.size ≤ cap := by
      intro s1 e h1 hc1
      obtain ⟨s2, e2, h2, l2⟩ := run_ok cap ops h1 hc1 (fun n hn => ho n (by simp [hn]))
      exact ⟨s2, by unfold Nodes.run; rw [e]; exact e2, h2, l2⟩
    cases op with
    | add n =>
      obtain ⟨s1, e, h1, m1⟩ := add_ok h n
      refine go e h1 fun x hx => ?_
      rcases (m1 x).1 hx with rfl | ⟨hx, _⟩
      · exact ho x (by simp)
      · exact hc x hx
    | remove n =>
      obtain ⟨s1, e, h1, m1⟩ := remove_ok h n
      exact go e h1 fun x hx => hc x ((m1 x).1 hx).1
    | retain p =>
      obtain ⟨s1, e, h1, m1⟩ := retain_ok h p
      refine go e h1 fun x hx => ?_
      rw [m1] at hx
      exact hc x (Array.mem_filter.1 hx).1
    | clear =>
      obtain ⟨s1, e, h1, m1⟩ := clear_ok h
      refine go e h1 fun x hx => ?_
      rw [m1] at hx
      simp at hx

end Solfege.NodeSet
