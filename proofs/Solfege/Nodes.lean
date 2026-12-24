import Solfege.Node
/-!
# 要素の表と、木の形

host は要素を配列 (番号 → 要素) に置き、親と子を互いに指させる。ここでは指し先を番号で表す。

* `Shape`: 表がいつでも満たしているべき形。親と子が食い違わず、深さは上限以下で、輪はない
* `walk`: 再帰で部分木をたどる。`none` は、上限の深さでは足りないか、いない要素を指していることを表す

部分木をたどる処理 (外す・数える・深さをずらす・キーを集める) は、どれも `walk` の結果を順に使う形で書く。
-/
namespace Solfege

/-- `Id.index`: 下の 32 bit。32 bit 目が立っていると、Scala では負の数、ここでは 2 ^ 31 以上になり、どちらも範囲の検査で落ちる。 -/
def ix (id : UInt64) : Nat := id.toNat % 2 ^ 32
/-- `Id.instanceGen` -/
def genOf (id : UInt64) : Nat := id.toNat / 2 ^ 48
/-- `Id.layer` -/
def layerId (gen l : Nat) : UInt64 := UInt64.ofNat (gen * 2 ^ 48 + l)

/-- `TreeNode`。親と子は番号で表す。 -/
structure Node where
  id     : UInt64
  kind   : Nat
  /-- 根は自分自身を指す。 -/
  parent : Nat
  depth  : Nat
  kids   : List Nat
  data   : Data
  text   : ByteArray
  label  : ByteArray

def Node.new (id : UInt64) (kind parent depth : Nat) : Node := ⟨id, kind, parent, depth, [], Data.new, ByteArray.empty, ByteArray.empty⟩

/-- `isLayerRoot` -/
def Node.isRoot (n : Node) : Bool := n.parent == ix n.id

/-- 文字列のバイト数 -/
def Node.bytes (n : Node) : Nat := n.text.size + n.label.size

abbrev Table := Array (Option Node)

namespace Table

/-- 表を引く。範囲の外と空きは、どちらも番兵 (`none`)。 -/
def get (t : Table) (i : Nat) : Option Node := (t[i]?).join

/-- 表に書く。範囲の外なら `none`。 -/
def put (t : Table) (i : Nat) (o : Option Node) : Option Table := if h : i < t.size then some (t.set i o h) else none

theorem get_lt {t : Table} {i : Nat} {n : Node} (h : t.get i = some n) : i < t.size := by
  unfold get at h
  cases e : t[i]? with
  | none => simp [e] at h
  | some o => exact (Array.getElem?_eq_some_iff.1 e).1

theorem put_some {t : Table} {i : Nat} (h : i < t.size) (o : Option Node) :
    ∃ t', t.put i o = some t' ∧ t'.size = t.size ∧ (∀ j, t'.get j = if j = i then o else t.get j) := by
  refine ⟨t.set i o h, by simp [put, h], by simp, fun j => ?_⟩
  unfold get
  rw [Array.getElem?_set]
  by_cases e : i = j
  · simp [e]
  · simp [e, Ne.symm e]

/-- 生きている要素についての合計。 -/
def total (w : Node → Nat) (t : Table) : Nat := (t.toList.map fun o => o.elim 0 w).sum

theorem sum_set (l : List Nat) (i v : Nat) (h : i < l.length) : (l.set i v).sum + l[i] = l.sum + v := by
  induction l generalizing i with
  | nil => simp at h
  | cons a l ih =>
    cases i with
    | zero => simp; omega
    | succ i => simp at h ⊢; have := ih i h; omega

theorem total_put {w : Node → Nat} {t t' : Table} {i : Nat} {o : Option Node} (e : t.put i o = some t') :
    t'.total w + (t.get i).elim 0 w = t.total w + o.elim 0 w := by
  unfold put at e
  split at e
  · rename_i h
    cases e
    have := sum_set (t.toList.map fun o => o.elim 0 w) i (o.elim 0 w) (by simpa using h)
    simp only [total, Array.toList_set, List.map_set]
    simpa [get, h] using this
  · cases e

end Table

/-! ## 部分木 -/

/-- 順に呼んで、結果をつなぐ。1 つでも `none` なら `none`。 -/
def each (f : Nat → Option (List α)) : List Nat → Option (List α)
  | [] => some []
  | c :: cs => do
    let l ← f c
    let r ← each f cs
    some (l ++ r)

/-- 部分木を、親から子へ順にたどる。`f` は残りの再帰の深さ。`step` は、上から持って降りる値の決め方。 -/
def walk (g : Nat → Option Node) (step : σ → Node → σ) : Nat → σ → Nat → Option (List (Nat × σ))
  | 0, _, _ => none
  | f + 1, s, i => do
    let n ← g i
    let r ← each (walk g step f (step s n)) n.kids
    some ((i, step s n) :: r)

/-- `i` は `a` 自身か、`a` の子孫。親をさかのぼって調べる。`hole` からは上に行かない。 -/
inductive Under (g : Nat → Option Node) (hole a : Nat) : Nat → Prop where
  | refl : Under g hole a a
  | child {i : Nat} {n : Node} : 3 ≤ i → i ≠ hole → g i = some n → Under g hole a n.parent → Under g hole a i

theorem Under.trans {g : Nat → Option Node} (u : Under g hole a b) (v : Under g hole b c) : Under g hole a c := by
  induction v with
  | refl => exact u
  | child h3 hh hn _ ih => exact .child h3 hh hn ih

/-- 子孫は、すべて生きている。 -/
theorem under_live {g : Nat → Option Node} {a i : Nat} {na : Node} (ha : g a = some na) (u : Under g hole a i) : ∃ n, g i = some n := by
  cases u with
  | refl => exact ⟨na, ha⟩
  | child _ _ hn _ => exact ⟨_, hn⟩

/-- 根の下にいるのは、根の番号でなければ 3 以上。 -/
theorem under_low {g : Nat → Option Node} {a i : Nat} (u : Under g hole a i) : i = a ∨ 3 ≤ i := by
  cases u with
  | refl => exact .inl rfl
  | child h _ _ _ => exact .inr h

/-- 要素 1 つが満たすべき形。`hole` は、組み替えの途中で親から外れている要素 (なければ 0)。 -/
structure Fit (lim : Limits) (gen : Nat) (g : Nat → Option Node) (hole i : Nat) (n : Node) : Prop where
  id    : ix n.id = i ∧ genOf n.id = gen
  depth : n.depth ≤ lim.maxDepth
  kids  : ∀ c ∈ n.kids, 3 ≤ c ∧ c ≠ hole ∧ ∃ m, g c = some m ∧ m.parent = i
  nodup : n.kids.Nodup
  leaf  : n.kind ≠ 1 → n.kids = []
  root  : i < 3 → n.parent = i ∧ n.depth = 0 ∧ n.kind = 1
  up    : 3 ≤ i → i ≠ hole → ∃ p, g n.parent = some p ∧ n.depth = p.depth + 1 ∧ i ∈ p.kids
  data  : n.data.Ok

/-- 表全体が満たすべき形。 -/
structure Shape (lim : Limits) (gen : Nat) (g : Nat → Option Node) (hole : Nat) : Prop where
  roots : ∀ i < 3, ∃ n, g i = some n
  fit   : ∀ i n, g i = some n → Fit lim gen g hole i n

namespace Shape
variable {lim : Limits} {gen hole : Nat} {g : Nat → Option Node}

/-- 子は、1 つだけ深い。 -/
theorem kid (h : Shape lim gen g hole) {i c : Nat} {n : Node} (hi : g i = some n) (hc : c ∈ n.kids) :
    ∃ m, g c = some m ∧ m.parent = i ∧ m.depth = n.depth + 1 ∧ 3 ≤ c ∧ c ≠ hole := by
  obtain ⟨h1, h2, m, h3, h4⟩ := (h.fit i n hi).kids c hc
  obtain ⟨p, e1, e2, _⟩ := (h.fit c m h3).up h1 h2
  rw [h4, hi] at e1; cases e1
  exact ⟨m, h3, h4, e2, h1, h2⟩

/-- 子孫は、もとの要素より深い。 -/
theorem under_depth (h : Shape lim gen g hole) {a i : Nat} {na ni : Node} (ha : g a = some na) (hi : g i = some ni)
    (u : Under g hole a i) : i = a ∨ na.depth < ni.depth := by
  induction u generalizing ni with
  | refl => exact .inl rfl
  | child h3 hh hn u ih =>
    rw [hn] at hi; cases hi
    obtain ⟨p, e1, e2, _⟩ := (h.fit _ _ hn).up h3 hh
    rcases ih e1 with e | e
    · rw [e, ha] at e1; cases e1; exact .inr (by omega)
    · exact .inr (by omega)

/-- 同じ深さの 2 つの要素が、同じ子孫を持つことはない。 -/
theorem under_same (h : Shape lim gen g hole) {a b i : Nat} {na nb : Node} (ha : g a = some na) (hb : g b = some nb)
    (e : na.depth = nb.depth) (u : Under g hole a i) (v : Under g hole b i) : a = b := by
  induction u with
  | refl => rcases h.under_depth hb ha v with e | e <;> omega
  | child h3 hh hn u ih =>
    cases v with
    | refl => rcases h.under_depth ha hb (.child h3 hh hn u) with e | e <;> omega
    | child _ _ hn' v => rw [hn] at hn'; cases hn'; exact ih v

theorem under_iff (h : Shape lim gen g hole) {i j : Nat} {n : Node} (hi : g i = some n) :
    Under g hole i j ↔ j = i ∨ ∃ c ∈ n.kids, Under g hole c j := by
  constructor
  · intro u
    induction u with
    | refl => exact .inl rfl
    | @child j m h3 hh hm _ ih =>
      right
      rcases ih with e | ⟨c, hc, u⟩
      · obtain ⟨p, e1, _, e3⟩ := (h.fit _ _ hm).up h3 hh
        rw [e, hi] at e1; cases e1
        exact ⟨j, e3, .refl⟩
      · exact ⟨c, hc, .child h3 hh hm u⟩
  · rintro (rfl | ⟨c, hc, u⟩)
    · exact .refl
    · obtain ⟨m, e1, e2, _, h3, hh⟩ := h.kid hi hc
      exact (Under.child h3 hh e1 (e2 ▸ .refl)).trans u

/-- 兄弟の部分木をつないだ列には、重複がない。 -/
theorem each_spec (h : Shape lim gen g hole) {d : Nat} {F : Nat → Option (List (Nat × σ))} (ks : List Nat) (hd : ks.Nodup)
    (hk : ∀ c ∈ ks, ∃ m, g c = some m ∧ m.depth = d)
    (hF : ∀ c ∈ ks, ∃ l, F c = some l ∧ (l.map Prod.fst).Nodup ∧ ∀ j, j ∈ l.map Prod.fst ↔ Under g hole c j) :
    ∃ l, each F ks = some l ∧ (l.map Prod.fst).Nodup ∧ ∀ j, j ∈ l.map Prod.fst ↔ ∃ c ∈ ks, Under g hole c j := by
  induction ks with
  | nil => exact ⟨[], rfl, by simp, by simp⟩
  | cons c ks ih =>
    simp only [List.mem_cons, List.nodup_cons, forall_eq_or_imp] at hd hk hF
    obtain ⟨l, e1, n1, m1⟩ := hF.1
    obtain ⟨r, e2, n2, m2⟩ := ih hd.2 hk.2 hF.2
    refine ⟨l ++ r, by simp [each, e1, e2], ?_, fun j => ?_⟩
    · rw [List.map_append, List.nodup_append]
      refine ⟨n1, n2, fun a ha b hb e => ?_⟩
      subst e
      obtain ⟨c', hc', u⟩ := (m2 a).1 hb
      obtain ⟨m, g1, d1⟩ := hk.1
      obtain ⟨m', g2, d2⟩ := hk.2 c' hc'
      exact hd.1 (h.under_same g1 g2 (by omega) ((m1 a).1 ha) u ▸ hc')
    · rw [List.map_append, List.mem_append, m1, m2]
      simp

/-- **部分木をたどる再帰は、上限の深さまでで必ず終わり、子孫をちょうど 1 度ずつ通る。** -/
theorem walk_spec (h : Shape lim gen g hole) (step : σ → Node → σ) (f : Nat) (s : σ) {i : Nat} {n : Node} (hi : g i = some n)
    (hf : lim.maxDepth < n.depth + f) :
    ∃ l, walk g step f s i = some l ∧ (l.map Prod.fst).Nodup ∧ ∀ j, j ∈ l.map Prod.fst ↔ Under g hole i j := by
  induction f generalizing s i n with
  | zero => have := (h.fit i n hi).depth; omega
  | succ f ih =>
    obtain ⟨r, e, nd, m⟩ := h.each_spec (F := walk g step f (step s n)) (d := n.depth + 1) n.kids (h.fit i n hi).nodup
      (fun c hc => by obtain ⟨m, e1, _, e3, _⟩ := h.kid hi hc; exact ⟨m, e1, e3⟩)
      (fun c hc => by obtain ⟨m, e1, _, e3, _⟩ := h.kid hi hc; exact ih _ e1 (by omega))
    refine ⟨(i, step s n) :: r, by simp [walk, hi, e], ?_, fun j => ?_⟩
    · rw [List.map_cons, List.nodup_cons]
      refine ⟨fun hc => ?_, nd⟩
      obtain ⟨c, hc, u⟩ := (m i).1 hc
      obtain ⟨m, e1, _, e3, _⟩ := h.kid hi hc
      rcases h.under_depth e1 hi u with e | e
      · subst e; rw [hi] at e1; cases e1; omega
      · omega
    · rw [List.map_cons, List.mem_cons, m, h.under_iff hi]

end Shape

namespace Table

/-- `l` の要素を順に書き換える。いないものがあれば `none`。 -/
def update (f : Node → Option Node) : List Nat → Table → Option Table
  | [], t => some t
  | i :: l, t => do
    let n ← t.get i
    let t ← t.put i (f n)
    update f l t

theorem update_spec (f : Node → Option Node) (l : List Nat) (t : Table) (hd : l.Nodup) (hl : ∀ j ∈ l, ∃ n, t.get j = some n) :
    ∃ t', update f l t = some t' ∧ t'.size = t.size ∧ (∀ j, t'.get j = if j ∈ l then (t.get j).bind f else t.get j) ∧
      ∀ w, t'.total w + (l.map fun j => (t.get j).elim 0 w).sum = t.total w + (l.map fun j => ((t.get j).bind f).elim 0 w).sum := by
  induction l generalizing t with
  | nil => exact ⟨t, rfl, rfl, by simp, by simp⟩
  | cons i l ih =>
    simp only [List.mem_cons, List.nodup_cons, forall_eq_or_imp] at hd hl
    obtain ⟨n, hn⟩ := hl.1
    obtain ⟨t1, e1, s1, g1⟩ := put_some (get_lt hn) (f n)
    have hl' : ∀ j ∈ l, t1.get j = t.get j := fun j hj => by
      rw [g1, ite_eq_right (by rintro rfl; exact hd.1 hj)]
    obtain ⟨t2, e2, s2, g2, w2⟩ := ih t1 hd.2 (fun j hj => by rw [hl' j hj]; exact hl.2 j hj)
    refine ⟨t2, by simp [update, hn, e1, e2], by omega, fun j => ?_, fun w => ?_⟩
    · rw [g2, g1]
      by_cases hj : j = i
      · subst hj; simp [hd.1, hn]
      · simp [hj]
    · have h1 := total_put (w := w) e1
      have h2 := w2 w
      have c1 : (l.map fun j => (t1.get j).elim 0 w) = l.map fun j => (t.get j).elim 0 w :=
        List.map_congr_left fun j hj => by rw [hl' j hj]
      have c2 : (l.map fun j => ((t1.get j).bind f).elim 0 w) = l.map fun j => ((t.get j).bind f).elim 0 w :=
        List.map_congr_left fun j hj => by rw [hl' j hj]
      rw [c1, c2] at h2
      simp only [List.map_cons, List.sum_cons, hn, Option.bind_some, Option.elim_some] at h1 ⊢
      omega

/-- 重複のない、生きている番号の列は、生きている要素の数より長くない。 -/
theorem length_le_total (t : Table) (l : List Nat) (hd : l.Nodup) (hl : ∀ j ∈ l, ∃ n, t.get j = some n) :
    l.length ≤ t.total fun _ => 1 := by
  obtain ⟨t', _, _, _, w⟩ := update_spec (fun _ => none) l t hd hl
  have h := w fun _ => 1
  have c1 : (l.map fun j => (t.get j).elim 0 fun _ => 1) = l.map fun _ => 1 :=
    List.map_congr_left fun j hj => by obtain ⟨n, e⟩ := hl j hj; simp [e]
  have c2 : (l.map fun j => ((t.get j).bind fun _ => none).elim 0 fun _ : Node => 1) = l.map fun _ => 0 :=
    List.map_congr_left fun j hj => by simp
  rw [c1, c2] at h
  simp only [List.map_const', List.sum_replicate_nat] at h
  omega

end Table
end Solfege
