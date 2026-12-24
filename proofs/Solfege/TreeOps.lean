import Solfege.Tree
/-!
# 木の操作の証明 (1): 足す・外す・移す・書き換える

どの命令も、`none` (あってはならないこと) にならず、木の形・数・文字の量・手間の上限を守る。
-/
namespace Solfege

/-- 要素の表の大きさの上限 -/
def Limits.cap (lim : Limits) : Nat := max 256 (lim.maxNodes + 3)

/-- 上限に届く直前の 1 回だけ、手間はこの分まで行き過ぎてよい。 -/
def Limits.burst (lim : Limits) : Nat := 4 * (lim.maxNodes + 3) + lim.maxDepth + 8

/-- 前の木に求めること。根の子の列は、組み立て直すときに空にするので、子については何も言わない。 -/
def OldOk (lim : Limits) (g : Nat → Option Node) : Prop :=
  ∀ i n, g i = some n → n.data.Ok ∧ n.depth ≤ lim.maxDepth ∧ (n.isRoot = true ∨ ∃ p, g n.parent = some p ∧ n.depth = p.depth + 1)

namespace Tree

/-- 命令の合間に、いつでも成り立っていること。 -/
structure Inv (lim : Limits) (t : Tree) : Prop where
  shape   : Shape lim t.gen t.nodes.get 0
  low     : 256 ≤ t.nodes.size
  high    : t.nodes.size ≤ lim.cap
  count   : (t.nodes.total fun _ => 1) = t.count + 3
  nodes   : t.count ≤ lim.maxNodes
  text    : t.nodes.total Node.bytes = t.textBytes
  bytes   : t.textBytes ≤ lim.maxTextBytes
  gens    : (1 ≤ t.gen ∧ t.gen < 2 ^ 16) ∧ 1 ≤ t.nextGen ∧ t.nextGen < 2 ^ 16
  old     : OldOk lim t.old.get
  oldSize : t.old.size ≤ lim.cap
  keys    : t.keys.keys.size = t.keys.vals.size ∧ 0 < t.keys.vals.size ∧ t.keys.vals.size ≤ 4 * (lim.maxNodes + 3)
  seen    : t.inSnapshot = true → t.headerSeen = true

/-- 表を広げるために、この先でかかりうる手間 -/
def growPot (lim : Limits) (size : Nat) : Nat := 3 * (lim.cap - size) + if size < lim.cap then 2 * lim.cap else 0

/-- 手間に数えていない繰り返しの、この先の見込み。足した要素を外す手間と、1 フレームに 1 度きりの仕事。 -/
def pot (lim : Limits) (t : Tree) : Nat :=
  t.count + growPot lim t.nodes.size + (if t.headerSeen then 0 else 2 * lim.cap) +
    (if t.headerSeen ∧ ¬ t.inSnapshot then 0 else 8 * lim.cap)

/-- 命令を 1 つ当てた後に言えること。 -/
structure Next (lim : Limits) (t t' : Tree) : Prop where
  inv   : t'.Inv lim
  lower : t.work ≤ t'.work
  upper : t'.work ≤ max t.work (lim.maxTreeWork + lim.burst)
  /-- 実際に回った数は、数えた手間の 128 倍と、命令 1 つあたりの決まった数で抑えられる。 -/
  cost  : t'.steps + t'.pot lim ≤ t.steps + t.pot lim + 128 * (t'.work - t.work) + lim.maxDepth + 2
  reqs  : t'.requests ≤ t.requests + 1

end Tree

theorem Next.stay {lim : Limits} {t : Tree} (h : t.Inv lim) : Tree.Next lim t t := ⟨h, by omega, by omega, by omega, by omega⟩

/-- 命令の結果が、あってはならないことにならず、守るべきことをすべて守っている。 -/
def Safe (lim : Limits) (t : Tree) (r : Option (Tree × Nat)) : Prop := ∃ t' e, r = some (t', e) ∧ Tree.Next lim t t'

namespace Safe
variable {lim : Limits} {t : Tree} {r x y : Option (Tree × Nat)}

theorem stay (h : t.Inv lim) {e : Nat} : Safe lim t (some (t, e)) := ⟨t, e, rfl, Next.stay h⟩

theorem ite {c : Prop} [Decidable c] (hx : c → Safe lim t x) (hy : ¬ c → Safe lim t y) : Safe lim t (if c then x else y) := by
  by_cases h : c
  · rw [ite_eq_left h]; exact hx h
  · rw [ite_eq_right h]; exact hy h

end Safe

/-! ### 部品 -/

namespace Shape
variable {lim : Limits} {gen hole : Nat} {g : Nat → Option Node}

theorem isRoot_iff (h : Shape lim gen g hole) {i : Nat} {n : Node} (hi : g i = some n) (hh : i ≠ hole) : n.isRoot = true ↔ i < 3 := by
  have f := h.fit i n hi
  unfold Node.isRoot
  rw [f.id.1, beq_iff_eq]
  constructor
  · intro e
    apply Nat.lt_of_not_le; intro h3
    obtain ⟨p, e1, e2, _⟩ := f.up h3 hh
    rw [e, hi] at e1; cases e1; omega
  · intro h; exact (f.root h).1

theorem family_spec (h : Shape lim gen g hole) {i : Nat} {n : Node} (hi : g i = some n) :
    ∃ l, family lim g i = some l ∧ l.Nodup ∧ ∀ j, j ∈ l ↔ Under g hole i j := by
  obtain ⟨l, e, nd, m⟩ := h.walk_spec (fun _ _ => ()) (lim.maxDepth + 1) () hi (by omega)
  exact ⟨_, by unfold family; rw [e]; rfl, nd, m⟩

/-- 親をさかのぼるのは、深さの分だけで終わる。 -/
theorem within_spec (h : Shape lim gen g 0) (b f : Nat) {i : Nat} {n : Node} (hi : g i = some n) (hf : n.depth < f) :
    ∃ r, within g b f i = some r ∧ (r = true ↔ Under g 0 b i) := by
  induction f generalizing i n with
  | zero => omega
  | succ f ih =>
    unfold within
    by_cases e : i = b
    · exact ⟨true, by simp [e], by simp [e, Under.refl]⟩
    · simp only [e, ↓reduceIte, hi, Option.bind_eq_bind, Option.bind_some]
      by_cases hr : n.isRoot
      · refine ⟨false, by simp [hr], ⟨by simp, fun u => ?_⟩⟩
        cases u with
        | refl => exact absurd rfl e
        | child h3 hh _ _ => have := (h.isRoot_iff hi hh).1 hr; omega
      · have h3 : 3 ≤ i := by
          apply Nat.le_of_not_lt; intro hl
          by_cases h0 : i = 0
          · subst h0; have := (h.fit 0 n hi).root (by omega); have := (h.fit 0 n hi).id
            simp [Node.isRoot, *] at hr
          · exact hr ((h.isRoot_iff hi h0).2 hl)
        obtain ⟨p, e1, e2, _⟩ := (h.fit i n hi).up h3 (by omega)
        obtain ⟨r, r1, r2⟩ := ih e1 (by omega)
        refine ⟨r, by simp [hr, r1], r2.trans ⟨fun u => .child h3 (by omega) hi u, fun u => ?_⟩⟩
        cases u with
        | refl => exact absurd rfl e
        | child _ _ hn u => rw [hi] at hn; cases hn; exact u

end Shape

theorem find_some {t : Table} {id : UInt64} {n : Node} (h : find t id = some n) : t.get (ix id) = some n ∧ n.id = id := by
  unfold find at h
  split at h
  · split at h
    · cases h; rename_i e1 e2; exact ⟨e1, e2⟩
    · cases h
  · cases h

theorem insertAt_some {ks : List Nat} {k i : Nat} (h : k ≤ ks.length) (hi : i ∉ ks) (hd : ks.Nodup) :
    ∃ ks', insertAt ks k i = some ks' ∧ ks'.Nodup ∧ (∀ c, c ∈ ks' ↔ c = i ∨ c ∈ ks) ∧ ks'.length = ks.length + 1 := by
  have p := List.perm_insertIdx i ks h
  refine ⟨_, by simp only [insertAt, h, ↓reduceIte]; rfl, ?_, fun c => ?_, ?_⟩
  · rw [p.nodup_iff, List.nodup_cons]; exact ⟨hi, hd⟩
  · rw [p.mem_iff, List.mem_cons]
  · rw [p.length_eq, List.length_cons]

theorem grow_spec (lim : Limits) (t : Table) (i : Nat) (h : i < lim.maxNodes + 3) (hl : 256 ≤ t.size) (hh : t.size ≤ lim.cap) :
    i < (grow lim t i).size ∧ (grow lim t i).get = t.get ∧ (∀ w, (grow lim t i).total w = t.total w) ∧
      t.size ≤ (grow lim t i).size ∧ (grow lim t i).size ≤ lim.cap ∧
      (if i ≥ t.size then (grow lim t i).size + t.size else 0) + Tree.growPot lim (grow lim t i).size ≤ Tree.growPot lim t.size := by
  unfold grow Tree.growPot Limits.cap at *
  split
  · refine ⟨by simp; omega, ?_, ?_, by simp, by simp; omega, by simp only [Array.size_append, Array.size_replicate]; split <;> split <;> omega⟩
    · funext j
      unfold Table.get
      rw [Array.getElem?_append]
      split
      · rfl
      · rename_i hj
        have e : t[j]? = none := Array.getElem?_eq_none (by omega)
        rw [e, Array.getElem?_replicate]
        split <;> rfl
    · intro w
      simp [Table.total, Array.toList_append]
  · exact ⟨by omega, rfl, fun _ => rfl, by omega, hh, by omega⟩

theorem sum_one (t : Table) (l : List Nat) (hl : ∀ j ∈ l, ∃ n, t.get j = some n) :
    (l.map fun j => (t.get j).elim 0 fun _ => 1).sum = l.length := by
  have : (l.map fun j => (t.get j).elim 0 fun _ => 1) = l.map fun _ => 1 :=
    List.map_congr_left fun j hj => by obtain ⟨n, e⟩ := hl j hj; simp [e]
  rw [this, List.map_const', List.sum_replicate_nat, Nat.mul_one]

theorem sum_none (t : Table) (l : List Nat) (w : Node → Nat) : (l.map fun j => ((t.get j).bind fun _ => none).elim 0 w).sum = 0 := by
  have : (l.map fun j => ((t.get j).bind fun _ => none).elim 0 w) = l.map fun _ => 0 :=
    List.map_congr_left fun j _ => by cases t.get j <;> rfl
  rw [this, List.map_const', List.sum_replicate_nat, Nat.mul_zero]

namespace Tree
variable {lim : Limits} {t : Tree}

/-- 根は 3 つとも、いつも生きている。 -/
theorem three_le {ns : Table} {gen : Nat} (h : Shape lim gen ns.get 0) : 3 ≤ ns.total fun _ => 1 :=
  Table.length_le_total ns [0, 1, 2] (by decide) fun j hj => h.roots j (by simp at hj; omega)

theorem kids_le (h : t.Inv lim) {p : Nat} {n : Node} (hp : t.nodes.get p = some n) : n.kids.length ≤ lim.maxNodes + 3 := by
  have := Table.length_le_total t.nodes n.kids (h.shape.fit p n hp).nodup fun c hc => by
    obtain ⟨m, e, _⟩ := h.shape.kid hp hc; exact ⟨m, e⟩
  have := h.count; have := h.nodes; omega

theorem pot_same {t t' : Tree} (h1 : t'.headerSeen = t.headerSeen) (h2 : t'.inSnapshot = t.inSnapshot) :
    t'.pot lim + t.count + growPot lim t.nodes.size = t.pot lim + t'.count + growPot lim t'.nodes.size := by
  unfold pot; rw [h1, h2]; omega

theorem missing_ne (t : Tree) (id : UInt64) : t.missing id ≠ Err.ok := by
  unfold missing; split <;> decide

theorem add_ok (h : t.Inv lim) (id parent : UInt64) (index kind : Nat) : Safe lim t (t.add lim id parent index kind) := by
  have stay : ∀ {e}, Safe lim t (some (t, e)) := Safe.stay h
  unfold add
  refine .ite (fun _ => stay) fun hgen => .ite (fun _ => stay) fun h3 => .ite (fun _ => stay) fun hmax =>
    .ite (fun _ => stay) fun hcount => .ite (fun _ => stay) fun hdup => ?_
  cases hf : find t.nodes parent with
  | none => exact stay
  | some p =>
    refine .ite (fun _ => stay) fun hkind => .ite (fun _ => stay) fun hindex => .ite (fun _ => stay) fun hdepth =>
      .ite (fun _ => stay) fun hwork => ?_
    obtain ⟨hp, hpid⟩ := find_some hf
    have hi : t.nodes.get (ix id) = none := by simpa using hdup
    obtain ⟨g1, g2, g3, g4, g5, g6⟩ := grow_spec lim t.nodes (ix id) (by omega) h.low h.high
    generalize grow lim t.nodes (ix id) = t0 at *
    obtain ⟨t1, e1, s1, l1⟩ := Table.put_some g1 (some (Node.new id kind (ix parent) (p.depth + 1)))
    have hne : ix parent ≠ ix id := by intro e; rw [e, hi] at hp; cases hp
    have hp1 : t1.get (ix parent) = some p := by rw [l1, g2]; simp [hne, hp]
    obtain ⟨ks, e2, nd, mem, len⟩ := insertAt_some (ks := p.kids) (k := index) (i := ix id) (by omega)
      (fun hc => by obtain ⟨m, e, _⟩ := h.shape.kid hp hc; rw [hi] at e; cases e) (h.shape.fit _ _ hp).nodup
    obtain ⟨t2, e3, s2, l2⟩ := Table.put_some (Table.get_lt hp1) (some { p with kids := ks })
    refine ⟨_, _, by simp only [e1, e2, e3, Option.bind_eq_bind, Option.bind_some]; rfl, ?_⟩
    have w1 := fun w => Table.total_put (w := w) e1
    have w2 := fun w => Table.total_put (w := w) e3
    simp only [g2, g3, hi, hp1, Option.elim_none, Option.elim_some] at w1 w2
    have i1 := h.count; have i2 := h.text; have i3 := h.nodes; have i4 := h.bytes
    have c1 := w1 fun _ => 1; have c2 := w2 fun _ => 1
    have b1 := w1 Node.bytes; have b2 := w2 Node.bytes
    have hb : (Node.new id kind (ix parent) (p.depth + 1)).bytes = 0 := rfl
    have hb' : ({ p with kids := ks } : Node).bytes = p.bytes := rfl
    have kl := kids_le h hp
    have lo := h.low; have hi' := h.high
    refine ⟨⟨?_, by show 256 ≤ t2.size; omega, by show t2.size ≤ _; omega, by show (t2.total fun _ => 1) = t.count + 1 + 3; omega,
      by show t.count + 1 ≤ _; omega, by show t2.total Node.bytes = t.textBytes; omega, h.bytes, h.gens, h.old, h.oldSize, h.keys, h.seen⟩, ?_, ?_, ?_, ?_⟩
    · obtain ⟨f1, f2⟩ := h.shape.fresh (g' := t1.get) (by omega) hi (n := Node.new id kind (ix parent) (p.depth + 1))
        ⟨rfl, Decidable.not_not.1 hgen⟩ (show p.depth + 1 ≤ _ by omega) rfl Data.new_ok (fun j => by rw [l1, g2])
      exact f1.attach (by omega) (n := Node.new id kind (ix parent) (p.depth + 1)) (by rw [l1]; simp) hp1 (by simpa using hkind)
        (fun u => hne (f2 _ u)) rfl nd mem
        (fun j => by rw [l2, l1, g2]; by_cases a : j = ix id <;> by_cases b : j = ix parent <;> simp_all [Node.new])
    · show t.work ≤ t.work + shuffling _; omega
    · show t.work + shuffling _ ≤ _
      unfold exhausted at hwork; unfold shuffling Limits.burst; omega
    · have pt := pot_same (lim := lim) (t := t) (t' := { t with nodes := t2, count := t.count + 1 }) rfl rfl
      change t.steps + (p.kids.length - index) + (if ix id ≥ t.nodes.size then t2.size + t.nodes.size else 0) + 1 +
        pot lim { t with nodes := t2, count := t.count + 1 } ≤
        t.steps + t.pot lim + 128 * (t.work + shuffling (p.kids.length - index) - t.work) + lim.maxDepth + 2
      dsimp only at pt
      rw [s2, s1] at pt ⊢; unfold shuffling; omega
    · show t.requests ≤ _; omega

/-- 親のほうが浅いので、自分の親にはならない。 -/
theorem parent_ne (h : t.Inv lim) {i : Nat} {n : Node} (hi : t.nodes.get i = some n) (h3 : 3 ≤ i) :
    ∃ p, t.nodes.get n.parent = some p ∧ n.depth = p.depth + 1 ∧ i ∈ p.kids ∧ n.parent ≠ i := by
  obtain ⟨p, e1, e2, e3⟩ := (h.shape.fit i n hi).up h3 (by omega)
  exact ⟨p, e1, e2, e3, fun e => by rw [e, hi] at e1; cases e1; omega⟩

theorem detach_ok (h : t.Inv lim) {i : Nat} {n p : Node} (hi : t.nodes.get i = some n) (h3 : 3 ≤ i)
    (hp : t.nodes.get n.parent = some p) :
    ∃ t', t.detach lim i = some t' ∧ t'.Inv lim ∧ t'.work = t.work ∧ t'.requests = t.requests ∧
      t'.headerSeen = t.headerSeen ∧ t'.inSnapshot = t.inSnapshot ∧ t'.steps + t'.pot lim ≤ t.steps + t.pot lim + p.kids.length ∧
      t'.count < t.count ∧ t'.old = t.old := by
  obtain ⟨p', e1, e2, e3, e4⟩ := parent_ne h hi h3
  rw [hp] at e1; cases e1
  obtain ⟨ns, a1, a2, a3⟩ := Table.put_some (Table.get_lt hp) (some { p with kids := p.kids.erase i })
  obtain ⟨s1, u1⟩ := h.shape.detach h3 hi hp a3
  have hi' : ns.get i = some n := by rw [a3]; simp [Ne.symm e4, hi]
  obtain ⟨l, b1, b2, b3⟩ := s1.family_spec hi'
  have live : ∀ j ∈ l, ∃ n, ns.get j = some n := fun j hj => under_live hi' ((b3 j).1 hj)
  obtain ⟨ns', c1, c2, c3, c4⟩ := Table.update_spec (fun _ => none) l ns b2 live
  have s2 : Shape lim t.gen ns'.get 0 := s1.drop h3
    (fun j u => by rw [c3, ite_eq_left ((b3 j).2 u)]; cases ns.get j <;> rfl) (fun j u => by rw [c3, ite_eq_right fun hj => u ((b3 j).1 hj)])
  have w1 := Table.total_put (w := fun _ => 1) a1
  have w2 := Table.total_put (w := Node.bytes) a1
  have w3 := c4 fun _ => 1
  have w4 := c4 Node.bytes
  rw [sum_one ns l live, sum_none] at w3
  rw [sum_none] at w4
  simp only [hp, Option.elim_some] at w1 w2
  have hb : ({ p with kids := p.kids.erase i } : Node).bytes = p.bytes := rfl
  have r3 := three_le s2
  have i1 := h.count; have i2 := h.text; have i3 := h.nodes; have i4 := h.bytes; have lo := h.low; have hi'' := h.high
  generalize hsum : (l.map fun j => (ns.get j).elim 0 Node.bytes).sum = sum at w4
  refine ⟨{ t with nodes := ns', count := t.count - l.length, textBytes := t.textBytes - sum, steps := t.steps + p.kids.length + l.length },
    ?_, ⟨s2, by show 256 ≤ ns'.size; omega, by show ns'.size ≤ _; omega, by show (ns'.total fun _ => 1) = t.count - l.length + 3; omega,
      by show t.count - l.length ≤ _; omega, by show ns'.total Node.bytes = t.textBytes - sum; omega,
      by show t.textBytes - sum ≤ _; omega, h.gens, h.old, h.oldSize, h.keys, h.seen⟩, rfl, rfl, rfl, rfl, ?_,
      by have := List.length_pos_of_mem ((b3 i).2 .refl); show t.count - l.length < t.count; omega, rfl⟩
  · simp only [detach, hi, hp, pull, e3, ↓reduceIte, a1, b1, c1, hsum, Option.bind_eq_bind, Option.bind_some]
  · have pt := pot_same (lim := lim) (t := t)
      (t' := { t with nodes := ns', count := t.count - l.length, textBytes := t.textBytes - sum, steps := t.steps + p.kids.length + l.length }) rfl rfl
    dsimp only at pt ⊢
    rw [c2, a2] at pt; omega

/-- 根でなければ、番号は 3 以上。 -/
theorem not_root (h : t.Inv lim) {i : Nat} {n : Node} (hi : t.nodes.get i = some n) (hr : ¬ n.isRoot = true) : 3 ≤ i := by
  apply Nat.le_of_not_lt; intro hl
  have f := h.shape.fit i n hi
  exact hr (by simp [Node.isRoot, (f.root hl).1, f.id.1])

theorem remove_ok (h : t.Inv lim) (id : UInt64) : Safe lim t (t.remove lim id) := by
  have stay : ∀ {e}, Safe lim t (some (t, e)) := Safe.stay h
  unfold remove
  cases hf : find t.nodes id with
  | none => exact stay
  | some n =>
    refine .ite (fun _ => stay) fun hr => .ite (fun _ => stay) fun hw => ?_
    obtain ⟨hi, _⟩ := find_some hf
    have h3 := not_root h hi hr
    obtain ⟨p, hp, _⟩ := parent_ne h hi h3
    have h' : Inv lim { t with work := t.work + shuffling p.kids.length } :=
      ⟨h.shape, h.low, h.high, h.count, h.nodes, h.text, h.bytes, h.gens, h.old, h.oldSize, h.keys, h.seen⟩
    obtain ⟨t', e1, e2, e3, e4, e5, e6, e7, _⟩ := detach_ok h' hi h3 hp
    have kl := kids_le h hp
    refine ⟨t', _, by simp only [hp, Option.bind_eq_bind, Option.bind_some, e1]; rfl, e2, ?_, ?_, ?_, ?_⟩
    · rw [e3]; show t.work ≤ t.work + _; omega
    · rw [e3]; show t.work + shuffling _ ≤ _
      unfold exhausted at hw; unfold shuffling Limits.burst; omega
    · have : t'.steps + t'.pot lim ≤ t.steps + t.pot lim + p.kids.length := e7
      rw [e3]; show _ ≤ t.steps + t.pot lim + 128 * (t.work + shuffling _ - t.work) + _ + _
      unfold shuffling; omega
    · rw [e4]; show t.requests ≤ _; omega

/-! ### 移す -/

theorem sum_same {t : Table} {l : List Nat} {w : Node → Nat} {f : Node → Option Node} (h : ∀ n, (f n).elim 0 w = w n) :
    (l.map fun j => ((t.get j).bind f).elim 0 w).sum = (l.map fun j => (t.get j).elim 0 w).sum := by
  congr 1
  exact List.map_congr_left fun j _ => by cases t.get j <;> simp [h]

theorem relink_ok {gen : Nat} {ns : Table} (h : Shape lim gen ns.get 0) {i p index : Nat} {n a b : Node} (h3 : 3 ≤ i)
    (hi : ns.get i = some n) (ha : ns.get n.parent = some a) (hb : ns.get p = some b) (hk : b.kind = 1)
    (hu : ¬ Under ns.get 0 i p) {l : List Nat} (nd : l.Nodup) (hl : ∀ j, j ∈ l ↔ Under ns.get 0 i j)
    (hx : index ≤ if n.parent = p then b.kids.length - 1 else b.kids.length)
    (hd : ∀ j ∈ l, ∀ m, ns.get j = some m → m.depth + (b.depth + 1) ≤ lim.maxDepth + n.depth) :
    ∃ ns', relink ns l i p index = some ns' ∧ Shape lim gen ns'.get 0 ∧ ns'.size = ns.size ∧
      (ns'.total fun _ => 1) = (ns.total fun _ => 1) ∧ ns'.total Node.bytes = ns.total Node.bytes := by
  obtain ⟨a', e1, e2, e3⟩ := (h.fit i n hi).up h3 (by omega)
  rw [ha] at e1; cases e1
  have e4 : n.parent ≠ i := fun e => by rw [e, hi] at ha; cases ha; omega
  have hpi : p ≠ i := by rintro rfl; exact hu .refl
  obtain ⟨ns1, a1, a2, a3⟩ := Table.put_some (Table.get_lt ha) (some { a with kids := a.kids.erase i })
  obtain ⟨s1, u1⟩ := h.detach h3 hi ha a3
  have hi1 : ns1.get i = some n := by rw [a3]; simp [Ne.symm e4, hi]
  -- 移る先。もとの親と同じこともある
  obtain ⟨b1, hb1, k1, k2, k3, k4⟩ : ∃ b1, ns1.get p = some b1 ∧ b1.kind = 1 ∧ b1.depth = b.depth ∧ b1.bytes = b.bytes ∧
      index ≤ b1.kids.length := by
    rw [a3]
    by_cases e : p = n.parent
    · subst e; rw [ha] at hb; cases hb
      refine ⟨{ a with kids := a.kids.erase i }, by simp, hk, rfl, rfl, ?_⟩
      show index ≤ (a.kids.erase i).length
      rw [List.length_erase_of_mem e3]; simpa using hx
    · exact ⟨b, by simp [e, hb], hk, rfl, rfl, by rw [ite_eq_right (Ne.symm e)] at hx; exact hx⟩
  obtain ⟨ks, c1, c2, c3, _⟩ := insertAt_some (ks := b1.kids) (k := index) (i := i) k4
    (fun hc => ((s1.fit p b1 hb1).kids i hc).2.1 rfl) (s1.fit p b1 hb1).nodup
  obtain ⟨ns2, d1, d2, d3⟩ := Table.put_some (Table.get_lt hb1) (some { b1 with kids := ks })
  have hi2 : ns2.get i = some n := by rw [d3]; simp [Ne.symm hpi, hi1]
  obtain ⟨ns3, f1, f2, f3⟩ := Table.put_some (Table.get_lt hi2) (some { n with parent := p })
  -- 深さをずらした、つなぐ直前の姿
  let gs : Nat → Option Node := fun j => if j ∈ l then (ns1.get j).bind (deeper (b1.depth + 1) n.depth) else ns1.get j
  have hil : i ∈ l := (hl i).2 .refl
  have hpl : p ∉ l := fun e => hu ((hl p).1 e)
  have hl1 : ∀ j, j ∈ l ↔ Under ns1.get i i j := fun j => (hl j).trans (u1 j).symm
  have s2 : Shape lim gen gs i := by
    refine s1.shift h3 hi1 (u := b1.depth + 1) (fun j m u e => ⟨by simp [gs, (hl1 j).2 u, e, deeper], ?_⟩) fun j u => by
      simp only [gs]; rw [ite_eq_right fun hj => u ((hl1 j).1 hj)]
    have hj := (hl1 j).2 u
    rw [a3] at e
    by_cases e' : j = n.parent
    · subst e'; simp at e; subst e
      have := hd _ hj a ha
      show a.depth + _ - _ ≤ _; omega
    · simp [e'] at e; have := hd j hj m e; omega
  have g1 : gs i = some { n with depth := n.depth + (b1.depth + 1) - n.depth } := by simp [gs, hil, hi1, deeper]
  have g2 : gs p = some b1 := by simp [gs, hpl, hb1]
  have nu : ¬ Under gs i i p := by
    rw [Shape.under_congr (g := ns1.get) fun j => ?_]
    · exact fun u => hu ((u1 p).1 u)
    · simp only [gs]; split
      · cases ns1.get j <;> rfl
      · rfl
  have fin : ∀ g' : Nat → Option Node, (∀ j, g' j = if j ∈ l then (ns3.get j).bind (deeper (b1.depth + 1) n.depth) else ns3.get j) →
      Shape lim gen g' 0 := by
    intro g' hg
    refine s2.attach h3 g1 g2 k1 nu (by show n.depth + (b1.depth + 1) - n.depth = _; omega) c2 c3 fun j => ?_
    rw [hg, f3, d3]
    by_cases x : j = i
    · subst x; simp [hil, deeper]
    · by_cases y : j = p
      · subst y; simp [hpl, x]
      · simp [x, y, gs]
  have w1 := fun w => Table.total_put (w := w) a1
  have w2 := fun w => Table.total_put (w := w) d1
  have w3 := fun w => Table.total_put (w := w) f1
  simp only [ha, hb1, hi2, Option.elim_some] at w1 w2 w3
  have o1 := w1 fun _ => 1; have o2 := w2 fun _ => 1; have o3 := w3 fun _ => 1
  have t1 := w1 Node.bytes; have t2 := w2 Node.bytes; have t3 := w3 Node.bytes
  have q1 : ({ a with kids := a.kids.erase i } : Node).bytes = a.bytes := rfl
  have q2 : ({ b1 with kids := ks } : Node).bytes = b1.bytes := rfl
  have q3 : ({ n with parent := p } : Node).bytes = n.bytes := rfl
  by_cases hz : b1.depth + 1 = n.depth
  · refine ⟨ns3, by simp only [relink, hi, ha, pull, e3, ↓reduceIte, a1, hb1, c1, d1, f1, hz, Option.bind_eq_bind, Option.bind_some],
      fin _ fun j => ?_, by omega, by omega, by omega⟩
    split
    · cases ns3.get j with
      | none => rfl
      | some m => show some m = some { m with depth := m.depth + (b1.depth + 1) - n.depth }; rw [hz, Nat.add_sub_cancel]
    · rfl
  · have live : ∀ j ∈ l, ∃ m, ns3.get j = some m := by
      intro j hj
      obtain ⟨m, e⟩ := under_live hi1 ((hl1 j).1 hj)
      rw [f3, d3]
      by_cases x : j = i
      · exact ⟨{ n with parent := p }, by rw [ite_eq_left x]⟩
      · by_cases y : j = p
        · exact absurd (y ▸ hj) hpl
        · exact ⟨m, by simp [x, y, e]⟩
    obtain ⟨ns4, r1, r2, r3, r4⟩ := Table.update_spec (deeper (b1.depth + 1) n.depth) l ns3 nd live
    have o4 := r4 fun _ => 1; have t4 := r4 Node.bytes
    rw [sum_same fun _ => rfl] at o4 t4
    exact ⟨ns4, by simp only [relink, hi, ha, pull, e3, ↓reduceIte, a1, hb1, c1, d1, f1, hz, r1, Option.bind_eq_bind, Option.bind_some],
      fin _ r3, by omega, by omega, by omega⟩

theorem le_foldl_max (l : List Nat) (b : Nat) : b ≤ l.foldl max b ∧ ∀ a ∈ l, a ≤ l.foldl max b := by
  induction l generalizing b with
  | nil => simp
  | cons x l ih =>
    have := ih (max b x)
    simp only [List.foldl_cons, List.mem_cons, forall_eq_or_imp]
    exact ⟨by omega, by omega, this.2⟩

/-- 木に触らず、回った数だけ増やす。 -/
theorem Next.tick (h : t.Inv lim) {k : Nat} (hk : k ≤ lim.maxDepth + 2) : Next lim t { t with steps := t.steps + k } := by
  refine ⟨⟨h.shape, h.low, h.high, h.count, h.nodes, h.text, h.bytes, h.gens, h.old, h.oldSize, h.keys, h.seen⟩, by show t.work ≤ t.work; omega,
    by show t.work ≤ _; omega, ?_, by show t.requests ≤ _; omega⟩
  show t.steps + k + t.pot lim ≤ t.steps + t.pot lim + 128 * (t.work - t.work) + _ + _
  omega

theorem move_ok (h : t.Inv lim) (id parent : UInt64) (index : Nat) : Safe lim t (t.move lim id parent index) := by
  have stay : ∀ {e}, Safe lim t (some (t, e)) := Safe.stay h
  have tick : ∀ {e}, Safe lim t (some ({ t with steps := t.steps + (lim.maxDepth + 1) }, e)) := ⟨_, _, rfl, Next.tick h (by omega)⟩
  unfold move
  cases hf : find t.nodes id with
  | none => exact stay
  | some n =>
    refine .ite (fun _ => stay) fun hr => ?_
    cases hg : find t.nodes parent with
    | none => exact stay
    | some p =>
      refine .ite (fun _ => stay) fun hkind => ?_
      obtain ⟨hi, _⟩ := find_some hf
      obtain ⟨hp, _⟩ := find_some hg
      have h3 := not_root h hi hr
      obtain ⟨a, ha, a1, a2, a3⟩ := parent_ne h hi h3
      have fp := (h.shape.fit _ p hp).depth
      obtain ⟨r, r1, r2⟩ := h.shape.within_spec (ix id) (lim.maxDepth + 1) hp (by omega)
      simp only [r1, ha, Option.bind_eq_bind, Option.bind_some]
      refine .ite (fun _ => tick) fun hin => ?_
      refine .ite (fun _ => tick) fun hindex => .ite (fun _ => tick) fun hwork => ?_
      obtain ⟨l, l1, l2, l3⟩ := h.shape.family_spec hi
      have live : ∀ j ∈ l, ∃ n, t.nodes.get j = some n := fun j hj => under_live hi ((l3 j).1 hj)
      have len := Table.length_le_total t.nodes l l2 live
      have i1 := h.count; have i2 := h.nodes
      have ka := kids_le h ha; have kp := kids_le h hp
      simp only [l1, Option.bind_some]
      generalize hroom : (if n.parent = ix parent then p.kids.length - 1 else p.kids.length) = room at *
      have hroom' : room ≤ p.kids.length := by rw [← hroom]; split <;> omega
      -- 木に触る前に言えること
      have key : ∀ ns : Table, Shape lim t.gen ns.get 0 → ns.size = t.nodes.size → (ns.total fun _ => 1) = (t.nodes.total fun _ => 1) →
          ns.total Node.bytes = t.nodes.total Node.bytes → Next lim t { t with
            nodes := ns, work := t.work + l.length + shuffling (a.kids.length + room - index),
            steps := t.steps + lim.maxDepth + 1 + 2 * l.length + a.kids.length + (room - index) } := by
        intro ns s1 s2 s3 s4
        have pt := pot_same (lim := lim) (t := t) (t' := { t with nodes := ns }) rfl rfl
        dsimp only at pt; rw [s2] at pt
        refine ⟨⟨s1, by show 256 ≤ ns.size; rw [s2]; exact h.low, by show ns.size ≤ _; rw [s2]; exact h.high,
          by show (ns.total fun _ => 1) = _; rw [s3]; exact h.count, h.nodes, by show ns.total Node.bytes = _; rw [s4]; exact h.text,
          h.bytes, h.gens, h.old, h.oldSize, h.keys, h.seen⟩, ?_, ?_, ?_, by show t.requests ≤ _; omega⟩
        · show t.work ≤ t.work + _ + _; omega
        · show t.work + _ + shuffling _ ≤ _
          unfold exhausted at hwork; unfold shuffling Limits.burst; omega
        · show t.steps + lim.maxDepth + 1 + 2 * l.length + a.kids.length + (room - index) + pot lim { t with nodes := ns } ≤
            t.steps + t.pot lim + 128 * (t.work + l.length + shuffling (a.kids.length + room - index) - t.work) + _ + _
          unfold shuffling; omega
      refine .ite (fun _ => ⟨_, _, rfl, key t.nodes h.shape rfl rfl rfl⟩) fun hdeep => ?_
      obtain ⟨ns, n1, n2, n3, n4, n5⟩ := relink_ok (lim := lim) (index := index) h.shape h3 hi ha hp (by simpa using hkind)
        (fun u => hin (r2.2 u)) l2 l3 (by rw [hroom]; omega) fun j hj m hm => by
          have := (le_foldl_max (l.map fun j => (t.nodes.get j).elim 0 Node.depth) 0).2 _ (List.mem_map_of_mem hj)
          simp only [hm, Option.elim_some] at this
          omega
      exact ⟨_, _, by simp only [n1, Option.bind_some]; rfl, key ns n2 n3 n4 n5⟩

/-! ### 値を書き換える -/

/-- 親子の関係に触らない差し替え -/
def Alike (n n' : Node) : Prop := n'.id = n.id ∧ n'.kind = n.kind ∧ n'.parent = n.parent ∧ n'.depth = n.depth ∧ n'.kids = n.kids

/-- 1 つの要素を差し替え、文字の量を `b` にしても、守るべきことは保たれる。 -/
theorem swap_ok (h : t.Inv lim) {i : Nat} {n n' : Node} (hi : t.nodes.get i = some n) (same : Alike n n') (hd : n'.data.Ok) :
    ∃ ns, t.swap i n' = some { t with nodes := ns, steps := t.steps + 1 } ∧ (∀ j, ns.get j = if j = i then some n' else t.nodes.get j) ∧
      ∀ b, b + n.bytes = t.textBytes + n'.bytes → b ≤ lim.maxTextBytes →
        Next lim t { t with nodes := ns, steps := t.steps + 1, textBytes := b } := by
  obtain ⟨ns, a1, a2, a3⟩ := Table.put_some (Table.get_lt hi) (some n')
  have w1 := Table.total_put (w := fun _ => 1) a1
  have w2 := Table.total_put (w := Node.bytes) a1
  simp only [hi, Option.elim_some] at w1 w2
  have i1 := h.count; have i2 := h.text
  refine ⟨ns, by simp only [swap, a1, Option.bind_eq_bind, Option.bind_some], a3, fun b hb hb' => ?_⟩
  have pt := pot_same (lim := lim) (t := t) (t' := { t with nodes := ns }) rfl rfl
  dsimp only at pt; rw [a2] at pt
  refine ⟨⟨h.shape.edit hi same hd a3, by show 256 ≤ ns.size; rw [a2]; exact h.low, by show ns.size ≤ _; rw [a2]; exact h.high,
    by show (ns.total fun _ => 1) = t.count + 3; omega, h.nodes, by show ns.total Node.bytes = b; omega,
    hb', h.gens, h.old, h.oldSize, h.keys, h.seen⟩, by show t.work ≤ t.work; omega, by show t.work ≤ _; omega, ?_, by show t.requests ≤ _; omega⟩
  show t.steps + 1 + pot lim { t with nodes := ns } ≤ t.steps + t.pot lim + 128 * (t.work - t.work) + _ + _
  omega

theorem onNode_ok (h : t.Inv lim) (id : UInt64) (prop : Nat) {f : Node → Option (Tree × Nat)}
    (hf : ∀ n, t.nodes.get (ix id) = some n → Safe lim t (f n)) : Safe lim t (t.onNode id prop f) := by
  have stay : ∀ {e}, Safe lim t (some (t, e)) := Safe.stay h
  unfold onNode
  cases e : find t.nodes id with
  | none => exact stay
  | some n => exact .ite (fun _ => stay) fun _ => .ite (fun _ => stay) fun _ => hf n (find_some e).1

/-- 値だけを差し替えて終わる命令 -/
theorem data_ok (h : t.Inv lim) {i : Nat} {n : Node} (hi : t.nodes.get i = some n) {r : Option Data} (hr : ∃ d, r = some d ∧ d.Ok) :
    Safe lim t (r.bind fun d => (t.swap i { n with data := d }).bind fun t => some (t, Err.ok)) := by
  obtain ⟨d, rfl, hd⟩ := hr
  obtain ⟨ns, e1, _, e2⟩ := swap_ok h hi (n' := { n with data := d }) ⟨rfl, rfl, rfl, rfl, rfl⟩ hd
  exact ⟨_, _, by simp only [Option.bind_some, e1]; rfl, e2 t.textBytes rfl h.bytes⟩

theorem set_ok (h : t.Inv lim) (id : UInt64) {prop state : Nat} {raw : UInt64} (hc : Good (row prop) raw ∧ 0 ≤ (row prop).slot ∧ StateOk prop state) :
    Safe lim t (t.set id prop state raw) :=
  onNode_ok h id prop fun n hi => data_ok h hi (Data.set_ok (h.shape.fit _ n hi).data hc.1 hc.2.1 hc.2.2)

theorem setText_ok (h : t.Inv lim) (id : UInt64) (prop : Nat) {n : Node} (hi : t.nodes.get (ix id) = some n) (s : ByteArray) :
    Safe lim t (t.setText lim id prop n s) := by
  have d := (h.shape.fit _ n hi).data
  -- 差し替えられる文字列は、合計の中に入っている
  have hle : n.bytes ≤ t.textBytes := by
    obtain ⟨ns, a1, _, _⟩ := Table.put_some (Table.get_lt hi) none
    have w := Table.total_put (w := Node.bytes) a1
    simp only [hi, Option.elim_some, Option.elim_none] at w
    have := h.text; omega
  unfold setText
  refine .ite (fun _ => Safe.stay h) fun hb => ?_
  by_cases hp : prop = textContent
  · simp only [hp, ↓reduceIte] at hb ⊢
    obtain ⟨ns, e1, _, e2⟩ := swap_ok h hi (n' := { n with text := s }) ⟨rfl, rfl, rfl, rfl, rfl⟩ d
    refine ⟨_, _, by simp only [e1, Option.bind_eq_bind, Option.bind_some]; rfl, e2 _ ?_ (by omega)⟩
    show _ + (n.text.size + n.label.size) = _ + (s.size + n.label.size)
    unfold Node.bytes at hle; omega
  · simp only [hp, ↓reduceIte] at hb ⊢
    obtain ⟨ns, e1, _, e2⟩ := swap_ok h hi (n' := { n with label := s }) ⟨rfl, rfl, rfl, rfl, rfl⟩ d
    refine ⟨_, _, by simp only [e1, Option.bind_eq_bind, Option.bind_some]; rfl, e2 _ ?_ (by omega)⟩
    show _ + (n.text.size + n.label.size) = _ + (n.text.size + s.size)
    unfold Node.bytes at hle; omega

theorem string_ok (h : t.Inv lim) (id : UInt64) (prop : Nat) (s : ByteArray) : Safe lim t (t.string lim id prop s) :=
  onNode_ok h id prop fun _ hi => setText_ok h id prop hi s

theorem unset_ok (h : t.Inv lim) (id : UInt64) {prop state : Nat} (hc : (0 ≤ (row prop).slot ∨ (row prop).vtype = 8) ∧ StateOk prop state) :
    Safe lim t (t.unset lim id prop state) := by
  refine onNode_ok h id prop fun n hi => .ite (fun _ => setText_ok h id prop hi _) fun hs => ?_
  have hslot : 0 ≤ (row prop).slot := by
    rcases hc.1 with e | e
    · exact e
    · have hp : 0 ≤ (row prop).paint := by
        rcases hc.2 with e' | e'
        · exact absurd ⟨e', e⟩ hs
        · exact e'.2
      exact (slots_ok prop).2.2.2.2 hp
  exact data_ok h hi (Data.unset_ok (h.shape.fit _ n hi).data hslot hc.2)

theorem transition_ok (h : t.Inv lim) (id : UInt64) {prop ms easing : Nat} (hc : 0 ≤ (row prop).paint) :
    Safe lim t (t.transition id prop ms easing) :=
  onNode_ok h id prop fun n hi => data_ok h hi (Data.transition_ok (h.shape.fit _ n hi).data hc)

theorem subscribe_ok (h : t.Inv lim) (id : UInt64) (on : Bool) : Safe lim t (t.subscribe id on) := by
  unfold subscribe
  cases e : find t.nodes id with
  | none => exact Safe.stay h
  | some n =>
    obtain ⟨hi, _⟩ := find_some e
    have d := (h.shape.fit _ n hi).data
    exact data_ok h hi (r := some { n.data with layout := on }) ⟨_, rfl, ⟨d.size, d.good, d.over, d.mask, d.trans⟩⟩

theorem ask_ok (h : t.Inv lim) {e : Nat} : Safe lim t (some ({ t with requests := t.requests + 1 }, e)) := by
  refine ⟨_, _, rfl, ⟨h.shape, h.low, h.high, h.count, h.nodes, h.text, h.bytes, h.gens, h.old, h.oldSize, h.keys, h.seen⟩,
    by show t.work ≤ t.work; omega, by show t.work ≤ _; omega, ?_, by show t.requests + 1 ≤ _; omega⟩
  show t.steps + t.pot lim ≤ t.steps + t.pot lim + 128 * (t.work - t.work) + _ + _
  omega

theorem request_ok (h : t.Inv lim) (id : UInt64) : Safe lim t (t.request id) :=
  .ite (fun _ => ask_ok h) fun _ => Safe.stay h

theorem deltaBegin_ok (h : t.Inv lim) (frame : UInt64) : Safe lim t (t.deltaBegin frame) := by
  refine .ite (fun _ => Safe.stay h) fun hs => .ite (fun _ => Safe.stay h) fun _ => ?_
  refine ⟨_, _, rfl, ⟨h.shape, h.low, h.high, h.count, h.nodes, h.text, h.bytes, h.gens, h.old, h.oldSize, h.keys, fun _ => rfl⟩,
    by show t.work ≤ t.work; omega, by show t.work ≤ _; omega, ?_, by show t.requests ≤ _; omega⟩
  have : pot lim { t with headerSeen := true } ≤ t.pot lim := by unfold pot; dsimp only; split <;> split <;> simp_all <;> omega
  show t.steps + pot lim { t with headerSeen := true } ≤ t.steps + t.pot lim + 128 * (t.work - t.work) + _ + _
  omega

end Tree
end Solfege
