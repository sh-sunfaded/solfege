import Solfege.Nodes
/-!
# 木の組み替え

組み替えはどれも、次の部品をつないだもの。部品ごとに、木の形 (`Shape`) が保たれることを示す。

* `detach`: 親の子の列から外す (外れている間は `hole`)
* `drop`: 外した要素を、子孫ごと消す
* `shift`: 外した要素と子孫の深さをずらす
* `attach`: 別の親につなぐ
* `fresh`: 新しい要素を置く
-/
namespace Solfege.Shape
variable {lim : Limits} {gen hole : Nat} {g g' : Nat → Option Node}

/-- 親子の関係に触らずに、1 つの要素の値を書き換える。 -/
theorem edit (h : Shape lim gen g hole) {i : Nat} {n n' : Node} (hi : g i = some n)
    (same : n'.id = n.id ∧ n'.kind = n.kind ∧ n'.parent = n.parent ∧ n'.depth = n.depth ∧ n'.kids = n.kids) (hd : n'.data.Ok)
    (hg : ∀ j, g' j = if j = i then some n' else g j) : Shape lim gen g' hole := by
  obtain ⟨s1, s2, s3, s4, s5⟩ := same
  have look : ∀ {j m}, g j = some m → ∃ m', g' j = some m' ∧ m'.parent = m.parent ∧ m'.depth = m.depth ∧ m'.kids = m.kids := by
    intro j m e
    rw [hg]
    by_cases hj : j = i
    · subst hj; rw [hi] at e; cases e; exact ⟨n', by simp, s3, s4, s5⟩
    · exact ⟨m, by simp [hj, e], rfl, rfl, rfl⟩
  have fit' : ∀ {j m m'}, g j = some m → m'.id = m.id → m'.kind = m.kind → m'.parent = m.parent → m'.depth = m.depth →
      m'.kids = m.kids → m'.data.Ok → Fit lim gen g' hole j m' := by
    intro j m m' e a1 a2 a3 a4 a5 a6
    have f := h.fit j m e
    refine ⟨a1 ▸ f.id, a4 ▸ f.depth, ?_, a5 ▸ f.nodup, by rw [a2, a5]; exact f.leaf, by rw [a2, a3, a4]; exact f.root, ?_, a6⟩
    · intro c hc
      obtain ⟨b1, b2, mc, b3, b4⟩ := f.kids c (a5 ▸ hc)
      obtain ⟨mc', c1, c2, _⟩ := look b3
      exact ⟨b1, b2, mc', c1, by omega⟩
    · intro h3 hh
      obtain ⟨p, b1, b2, b3⟩ := f.up h3 hh
      obtain ⟨p', c1, _, c3, c4⟩ := look b1
      exact ⟨p', by rw [a3]; exact c1, by omega, by rw [c4]; exact b3⟩
  constructor
  · intro j hj
    obtain ⟨m, e⟩ := h.roots j hj
    obtain ⟨m', e', _⟩ := look e
    exact ⟨m', e'⟩
  · intro j m' e
    rw [hg] at e
    by_cases hj : j = i
    · subst hj; simp at e; subst e; exact fit' hi s1 s2 s3 s4 s5 hd
    · simp [hj] at e; exact fit' e rfl rfl rfl rfl rfl (h.fit j m' e).data

/-- 子孫の関係は、親の指し先だけで決まる。 -/
theorem under_congr (hg : ∀ j, (g' j).map Node.parent = (g j).map Node.parent) {a j : Nat} :
    Under g' hole a j ↔ Under g hole a j := by
  have one : ∀ {g g' : Nat → Option Node}, (∀ j, (g' j).map Node.parent = (g j).map Node.parent) →
      Under g' hole a j → Under g hole a j := by
    intro g g' hg u
    induction u with
    | refl => exact .refl
    | @child j m h3 hh hm _ ih =>
      have := hg j; rw [hm] at this
      cases e : g j with
      | none => simp [e] at this
      | some m' => simp [e] at this; exact .child h3 hh e (this ▸ ih)
  exact ⟨one hg, one fun j => (hg j).symm⟩

theorem detach (h : Shape lim gen g 0) {i : Nat} {n p : Node} (h3 : 3 ≤ i) (hi : g i = some n) (hp : g n.parent = some p)
    (hg : ∀ j, g' j = if j = n.parent then some { p with kids := p.kids.erase i } else g j) :
    Shape lim gen g' i ∧ ∀ j, Under g' i i j ↔ Under g 0 i j := by
  have look : ∀ {j m}, g j = some m → ∃ m', g' j = some m' ∧ m'.parent = m.parent ∧ m'.depth = m.depth ∧
      ∀ c, c ∈ m'.kids ↔ c ∈ m.kids ∧ c ≠ i := by
    intro j m e
    rw [hg]
    by_cases hj : j = n.parent
    · subst hj; rw [hp] at e; cases e
      refine ⟨{ p with kids := p.kids.erase i }, by simp, rfl, rfl, fun c => ?_⟩
      rw [(h.fit _ p hp).nodup.mem_erase_iff]; exact and_comm
    · refine ⟨m, by simp [hj, e], rfl, rfl, fun c => ⟨fun hc => ⟨hc, ?_⟩, fun hc => hc.1⟩⟩
      rintro rfl
      obtain ⟨m', e1, e2, _⟩ := h.kid e hc
      rw [hi] at e1; cases e1; exact hj e2.symm
  have fit' : ∀ {j m m'}, g j = some m → m'.id = m.id → m'.kind = m.kind → m'.parent = m.parent → m'.depth = m.depth →
      m'.data = m.data → m'.kids.Nodup → (∀ c, c ∈ m'.kids ↔ c ∈ m.kids ∧ c ≠ i) → Fit lim gen g' i j m' := by
    intro j m m' e a1 a2 a3 a4 a5 a6 a7
    have f := h.fit j m e
    refine ⟨a1 ▸ f.id, a4 ▸ f.depth, ?_, a6, ?_, by rw [a2, a3, a4]; exact f.root, ?_, a5 ▸ f.data⟩
    · intro c hc
      have hc := (a7 c).1 hc
      obtain ⟨b1, _, mc, b3, b4⟩ := f.kids c hc.1
      obtain ⟨mc', c1, c2, _⟩ := look b3
      exact ⟨b1, hc.2, mc', c1, by omega⟩
    · intro hk
      have := f.leaf (a2 ▸ hk)
      cases e : m'.kids with
      | nil => rfl
      | cons c cs => have := (a7 c).1 (by simp [e]); simp_all
    · intro h3 hh
      obtain ⟨p, b1, b2, b3⟩ := f.up h3 (by omega)
      obtain ⟨p', c1, _, c3, c4⟩ := look b1
      exact ⟨p', by rw [a3]; exact c1, by omega, (c4 j).2 ⟨b3, hh⟩⟩
  constructor
  · constructor
    · intro j hj
      obtain ⟨m, e⟩ := h.roots j hj
      obtain ⟨m', e', _⟩ := look e
      exact ⟨m', e'⟩
    · intro j m' e'
      cases e : g j with
      | none =>
        rw [hg] at e'
        by_cases hj : j = n.parent
        · subst hj; rw [hp] at e; cases e
        · simp [hj, e] at e'
      | some m =>
        obtain ⟨m'', c1, c2, c3, c4⟩ := look e
        rw [e'] at c1; cases c1
        rw [hg] at e'
        by_cases hj : j = n.parent
        · subst hj; rw [hp] at e; cases e
          simp at e'; subst e'
          exact fit' hp rfl rfl rfl rfl rfl ((h.fit _ p hp).nodup.erase i) c4
        · simp [hj, e] at e'; subst e'
          exact fit' e rfl rfl rfl rfl rfl (h.fit _ _ e).nodup c4
  · intro j
    constructor
    · intro u
      induction u with
      | refl => exact .refl
      | @child j m h3 hh hm _ ih =>
        rw [hg] at hm
        by_cases hj : j = n.parent
        · subst hj; simp at hm; subst hm; exact .child h3 (by omega) hp ih
        · simp [hj] at hm; exact .child h3 (by omega) hm ih
    · intro u
      induction u with
      | refl => exact .refl
      | @child j m h3 hh hm v ih =>
        obtain ⟨m', c1, c2, _⟩ := look hm
        refine .child h3 ?_ c1 (c2 ▸ ih)
        rintro rfl
        obtain ⟨q, e1, e2, _⟩ := (h.fit _ _ hm).up h3 hh
        rcases h.under_depth hm e1 v with e | e
        · rw [e, hm] at e1; cases e1; omega
        · omega

theorem drop (h : Shape lim gen g i) (h3 : 3 ≤ i) (hin : ∀ j, Under g i i j → g' j = none)
    (hout : ∀ j, ¬ Under g i i j → g' j = g j) : Shape lim gen g' 0 := by
  constructor
  · intro j hj
    obtain ⟨m, e⟩ := h.roots j hj
    have nu : ¬ Under g i i j := fun u => by rcases under_low u with e | e <;> omega
    exact ⟨m, by rw [hout j nu]; exact e⟩
  · intro j m e
    have nu : ¬ Under g i i j := fun u => by rw [hin j u] at e; cases e
    rw [hout j nu] at e
    have f := h.fit j m e
    refine ⟨f.id, f.depth, ?_, f.nodup, f.leaf, f.root, ?_, f.data⟩
    · intro c hc
      obtain ⟨b1, b2, mc, b3, b4⟩ := f.kids c hc
      have nc : ¬ Under g i i c := fun u => by
        cases u with
        | refl => exact b2 rfl
        | child _ _ hm v => rw [b3] at hm; cases hm; exact nu (b4 ▸ v)
      exact ⟨b1, by omega, mc, by rw [hout c nc]; exact b3, b4⟩
    · intro h3' _
      have hji : j ≠ i := by rintro rfl; exact nu .refl
      obtain ⟨p, b1, b2, b3⟩ := f.up h3' hji
      exact ⟨p, by rw [hout _ fun u => nu (.child h3' hji e u)]; exact b1, b2, b3⟩

theorem shift (h : Shape lim gen g i) (h3 : 3 ≤ i) {n : Node} (hi : g i = some n) {u : Nat}
    (hin : ∀ j m, Under g i i j → g j = some m → g' j = some { m with depth := m.depth + u - n.depth } ∧ m.depth + u - n.depth ≤ lim.maxDepth)
    (hout : ∀ j, ¬ Under g i i j → g' j = g j) : Shape lim gen g' i := by
  constructor
  · intro j hj
    obtain ⟨m, e⟩ := h.roots j hj
    have nu : ¬ Under g i i j := fun u => by rcases under_low u with e | e <;> omega
    exact ⟨m, by rw [hout j nu]; exact e⟩
  · intro j m' e'
    by_cases hu : Under g i i j
    · obtain ⟨m, e⟩ := under_live hi hu
      obtain ⟨c1, c2⟩ := hin j m hu e
      rw [c1] at e'; cases e'
      have f := h.fit j m e
      refine ⟨f.id, c2, ?_, f.nodup, f.leaf, ?_, ?_, f.data⟩
      · intro c hc
        obtain ⟨b1, b2, mc, b3, b4⟩ := f.kids c hc
        have := hin c mc (.child b1 b2 b3 (b4 ▸ hu)) b3
        exact ⟨b1, b2, _, this.1, b4⟩
      · intro hj; rcases under_low hu with e | e <;> omega
      · intro h3' hh
        obtain ⟨p, b1, b2, b3⟩ := f.up h3' hh
        have hup : Under g i i m.parent := by
          cases hu with
          | refl => exact absurd rfl hh
          | child _ _ hm v => rw [e] at hm; cases hm; exact v
        refine ⟨_, (hin _ p hup b1).1, ?_, b3⟩
        have : n.depth ≤ p.depth := by
          rcases h.under_depth hi b1 hup with e | e
          · rw [e, hi] at b1; cases b1; omega
          · omega
        show m.depth + u - n.depth = p.depth + u - n.depth + 1
        omega
    · rw [hout j hu] at e'
      have f := h.fit j m' e'
      refine ⟨f.id, f.depth, ?_, f.nodup, f.leaf, f.root, ?_, f.data⟩
      · intro c hc
        obtain ⟨b1, b2, mc, b3, b4⟩ := f.kids c hc
        have nc : ¬ Under g i i c := fun u => by
          cases u with
          | refl => exact b2 rfl
          | child _ _ hm v => rw [b3] at hm; cases hm; exact hu (b4 ▸ v)
        exact ⟨b1, b2, mc, by rw [hout c nc]; exact b3, b4⟩
      · intro h3' hh
        obtain ⟨p, b1, b2, b3⟩ := f.up h3' hh
        exact ⟨p, by rw [hout _ fun v => hu (.child h3' hh e' v)]; exact b1, b2, b3⟩

theorem attach (h : Shape lim gen g i) (h3 : 3 ≤ i) {p : Nat} {n pn : Node} (hi : g i = some n) (hp : g p = some pn)
    (hk : pn.kind = 1) (hu : ¬ Under g i i p) (hd : n.depth = pn.depth + 1) {ks : List Nat} (hks : ks.Nodup)
    (hmem : ∀ c, c ∈ ks ↔ c = i ∨ c ∈ pn.kids)
    (hg : ∀ j, g' j = if j = i then some { n with parent := p } else if j = p then some { pn with kids := ks } else g j) :
    Shape lim gen g' 0 := by
  have hpi : p ≠ i := by rintro rfl; exact hu .refl
  have look : ∀ {j m}, g j = some m → ∃ m', g' j = some m' ∧ (j ≠ i → m'.parent = m.parent) ∧ m'.depth = m.depth ∧
      ∀ c, c ∈ m.kids → c ∈ m'.kids := by
    intro j m e
    rw [hg]
    by_cases hj : j = i
    · subst hj; rw [hi] at e; cases e
      exact ⟨{ n with parent := p }, by simp, fun h => absurd rfl h, rfl, fun _ hc => hc⟩
    · by_cases hj' : j = p
      · subst hj'; rw [hp] at e; cases e
        exact ⟨{ pn with kids := ks }, by simp [hj], fun _ => rfl, rfl, fun c hc => (hmem c).2 (.inr hc)⟩
      · exact ⟨m, by simp [hj, hj', e], fun _ => rfl, rfl, fun _ hc => hc⟩
  have kids' : ∀ {j m}, g j = some m → ∀ c ∈ m.kids, 3 ≤ c ∧ c ≠ 0 ∧ ∃ m', g' c = some m' ∧ m'.parent = j := by
    intro j m e c hc
    obtain ⟨b1, b2, mc, b3, b4⟩ := (h.fit j m e).kids c hc
    obtain ⟨mc', c1, c2, _⟩ := look b3
    exact ⟨b1, by omega, mc', c1, by rw [c2 b2]; exact b4⟩
  have up' : ∀ {j m}, g j = some m → 3 ≤ j → j ≠ i → ∃ q, g' m.parent = some q ∧ m.depth = q.depth + 1 ∧ j ∈ q.kids := by
    intro j m e h3 hh
    obtain ⟨q, b1, b2, b3⟩ := (h.fit j m e).up h3 hh
    obtain ⟨q', c1, _, c3, c4⟩ := look b1
    exact ⟨q', c1, by omega, c4 _ b3⟩
  constructor
  · intro j hj
    obtain ⟨m, e⟩ := h.roots j hj
    obtain ⟨m', e', _⟩ := look e
    exact ⟨m', e'⟩
  · intro j m' e'
    rw [hg] at e'
    by_cases hj : j = i
    · subst hj; simp at e'; subst e'
      have f := h.fit _ n hi
      have k := kids' hi
      refine ⟨f.id, f.depth, k, f.nodup, f.leaf, fun h => by omega, fun _ _ => ?_, f.data⟩
      exact ⟨{ pn with kids := ks }, by rw [hg]; simp [hpi], hd, (hmem _).2 (.inl rfl)⟩
    · by_cases hj' : j = p
      · subst hj'; simp [hj] at e'; subst e'
        have f := h.fit _ pn hp
        have u := up' hp
        refine ⟨f.id, f.depth, fun c hc => ?_, hks, fun h => absurd hk h, f.root, fun h3 _ => u h3 hj, f.data⟩
        rcases (hmem c).1 hc with rfl | hc
        · exact ⟨h3, by omega, { n with parent := j }, by rw [hg]; simp, rfl⟩
        · exact kids' hp c hc
      · simp [hj, hj'] at e'
        have f := h.fit _ m' e'
        exact ⟨f.id, f.depth, kids' e', f.nodup, f.leaf, f.root, fun h3 _ => up' e' h3 hj, f.data⟩

theorem fresh (h : Shape lim gen g 0) (h3 : 3 ≤ i) (hi : g i = none) {n : Node} (hid : ix n.id = i ∧ genOf n.id = gen)
    (hdep : n.depth ≤ lim.maxDepth) (hk : n.kids = []) (hd : n.data.Ok) (hg : ∀ j, g' j = if j = i then some n else g j) :
    Shape lim gen g' i ∧ ∀ j, Under g' i i j → j = i := by
  have look : ∀ {j m}, g j = some m → g' j = some m ∧ j ≠ i := by
    intro j m e
    have : j ≠ i := by rintro rfl; rw [hi] at e; cases e
    exact ⟨by rw [hg]; simp [this, e], this⟩
  have back : ∀ {j m}, g' j = some m → j ≠ i → g j = some m := by intro j m e hj; rw [hg] at e; simpa [hj] using e
  refine ⟨⟨fun j hj => ?_, fun j m e => ?_⟩, fun j u => ?_⟩
  · obtain ⟨m, e⟩ := h.roots j hj
    exact ⟨m, (look e).1⟩
  · by_cases hj : j = i
    · subst hj; rw [hg] at e; simp at e; subst e
      exact ⟨hid, hdep, by simp [hk], by simp [hk], fun _ => hk, fun h => by omega, fun _ h => absurd rfl h, hd⟩
    · have e := back e hj
      have f := h.fit j m e
      refine ⟨f.id, f.depth, fun c hc => ?_, f.nodup, f.leaf, f.root, fun h3 _ => ?_, f.data⟩
      · obtain ⟨b1, _, mc, b3, b4⟩ := f.kids c hc
        exact ⟨b1, (look b3).2, mc, (look b3).1, b4⟩
      · obtain ⟨p, b1, b2, b3⟩ := f.up h3 (by omega)
        exact ⟨p, (look b1).1, b2, b3⟩
  · induction u with
    | refl => rfl
    | @child j m h3 hh hm _ ih =>
      obtain ⟨p, b1, _⟩ := (h.fit j m (back hm hh)).up h3 (by omega)
      rw [ih, hi] at b1; cases b1

end Solfege.Shape
