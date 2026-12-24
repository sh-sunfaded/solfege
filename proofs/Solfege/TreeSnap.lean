import Solfege.TreeOps
/-!
# 木の操作の証明 (2): 組み立て直し (full snapshot)

組み立て直しの終わりには、前の木からスクロール位置などを引き継ぐ。UI は、前の木も、新しい木も、安定キーも選べる。
-/
namespace Solfege

theorem ix_layer {gen l : Nat} (hg : gen < 2 ^ 16) (hl : l < 3) : ix (layerId gen l) = l ∧ genOf (layerId gen l) = gen := by
  unfold ix genOf layerId
  rw [UInt64.toNat_ofNat_of_lt' (by show _ < 2 ^ 64; omega)]
  omega

theorem blank_ok (lim : Limits) {size gen : Nat} (hs : 3 ≤ size) (hg : gen < 2 ^ 16) :
    ∃ ns, Tree.blank size gen = some ns ∧ ns.size = size ∧ Shape lim gen ns.get 0 ∧ (ns.total fun _ => 1) = 3 ∧
      ns.total Node.bytes = 0 := by
  obtain ⟨t1, a1, a2, a3⟩ := Table.put_some (t := Array.replicate size none) (i := 0) (by simp; omega) (some (Node.new (layerId gen 0) 1 0 0))
  obtain ⟨t2, b1, b2, b3⟩ := Table.put_some (t := t1) (i := 1) (by simp [a2]; omega) (some (Node.new (layerId gen 1) 1 1 0))
  obtain ⟨t3, c1, c2, c3⟩ := Table.put_some (t := t2) (i := 2) (by simp [a2, b2]; omega) (some (Node.new (layerId gen 2) 1 2 0))
  have h0 : ∀ j, Table.get (Array.replicate size none) j = none := by
    intro j; unfold Table.get; rw [Array.getElem?_replicate]; split <;> rfl
  have look : ∀ j, t3.get j = if j < 3 then some (Node.new (layerId gen j) 1 j 0) else none := by
    intro j; rw [c3, b3, a3, h0]
    by_cases x : j = 2
    · subst x; rfl
    · by_cases y : j = 1
      · subst y; rfl
      · by_cases z : j = 0
        · subst z; rfl
        · rw [ite_eq_right x, ite_eq_right y, ite_eq_right z, ite_eq_right (by omega)]
  have w1 := fun w => Table.total_put (w := w) a1
  have w2 := fun w => Table.total_put (w := w) b1
  have w3 := fun w => Table.total_put (w := w) c1
  have g1 : t1.get 1 = none := by rw [a3, h0]; rfl
  have g2 : t2.get 2 = none := by rw [b3, a3, h0]; rfl
  have w0 : ∀ w, Table.total w (Array.replicate size none) = 0 := by intro w; simp [Table.total]
  simp only [h0, g1, g2, w0, Option.elim_none, Option.elim_some] at w1 w2 w3
  refine ⟨t3, by simp only [Tree.blank, a1, b1, c1, Option.bind_eq_bind, Option.bind_some], by simp [a2, b2, c2], ⟨fun j hj => ?_, fun j m e => ?_⟩, ?_, ?_⟩
  · exact ⟨_, by rw [look, ite_eq_left hj]⟩
  · rw [look] at e
    by_cases hj : j < 3
    · rw [ite_eq_left hj] at e; cases e
      exact ⟨ix_layer hg hj, Nat.zero_le _, by simp [Node.new], by simp [Node.new], fun _ => rfl, fun _ => ⟨rfl, rfl, rfl⟩,
        fun h => by omega, Data.new_ok⟩
    · rw [ite_eq_right hj] at e; cases e
  · have := w1 fun _ => 1; have := w2 fun _ => 1; have := w3 fun _ => 1; omega
  · have x1 := w1 Node.bytes; have x2 := w2 Node.bytes; have x3 := w3 Node.bytes
    have z : ∀ id k p d, (Node.new id k p d).bytes = 0 := fun _ _ _ _ => rfl
    rw [z] at x1 x2 x3; omega

theorem Shape.oldOk {lim : Limits} {gen : Nat} {g : Nat → Option Node} (h : Shape lim gen g 0) : OldOk lim g := by
  intro i n hi
  have f := h.fit i n hi
  refine ⟨f.data, f.depth, ?_⟩
  by_cases h3 : i < 3
  · exact .inl (by simp [Node.isRoot, (f.root h3).1, f.id.1])
  · obtain ⟨p, e1, e2, _⟩ := f.up (by omega) (by omega)
    exact .inr ⟨p, e1, e2⟩

/-- 前の木をさかのぼる再帰は、深さの分だけで終わる。 -/
theorem chainOf_ok {lim : Limits} {g : Nat → Option Node} (h : OldOk lim g) (f : Nat) {i : Nat} {n : Node} (hi : g i = some n)
    (hf : n.depth < f) : ∃ s, Tree.chainOf g f i = some s := by
  induction f generalizing i n with
  | zero => omega
  | succ f ih =>
    obtain ⟨h1, h2, h3⟩ := h i n hi
    unfold Tree.chainOf
    simp only [hi, Option.bind_eq_bind, Option.bind_some]
    by_cases hr : n.isRoot
    · exact ⟨_, by rw [ite_eq_left hr]⟩
    · obtain ⟨p, e1, e2⟩ := h3.resolve_left hr
      obtain ⟨s, hs⟩ := ih e1 (by omega)
      obtain ⟨k, hk⟩ := Data.key_some h1
      exact ⟨_, by rw [ite_eq_right hr, hs, hk]; rfl⟩

namespace Tree
variable {lim : Limits} {t : Tree}

theorem snapshotBegin_ok (h : t.Inv lim) (frame : UInt64) (n : Nat) : Safe lim t (t.snapshotBegin frame n) := by
  refine .ite (fun _ => Safe.stay h) fun hs => .ite (fun _ => Safe.stay h) fun _ => ?_
  have lo := h.low; have hi := h.high
  obtain ⟨ns, e1, e2, e3, e4, e5⟩ := blank_ok lim (size := t.nodes.size) (gen := t.nextGen) (by omega) h.gens.2.2
  simp only [e1, Option.bind_eq_bind, Option.bind_some]
  refine ⟨_, _, rfl, ⟨e3, by show 256 ≤ ns.size; omega, by show ns.size ≤ _; omega,
    by show (ns.total fun _ => 1) = 0 + 3; omega, Nat.zero_le _, e5, Nat.zero_le _, ⟨h.gens.2, h.gens.2⟩, h.shape.oldOk, hi, h.keys, fun _ => rfl⟩,
    by show t.work ≤ t.work; omega, by show t.work ≤ _; omega, ?_, by show 0 ≤ _; omega⟩
  show t.steps + t.count + ns.size + (0 + growPot lim ns.size + 0 + (if True ∧ ¬ True then 0 else 8 * lim.cap)) ≤
    t.steps + (t.count + growPot lim t.nodes.size + (if t.headerSeen then 0 else 2 * lim.cap) + (if t.headerSeen ∧ ¬ t.inSnapshot then 0 else 8 * lim.cap)) +
      128 * (t.work - t.work) + _ + _
  rw [e2]; simp [hs]; omega

/-- キーの表には、いま生きている要素の番号だけが入っている。 -/
def Live (t : Tree) (v : Nat) : Prop := ∃ n, t.nodes.get v = some n

/-- 組み立て直しの終わりの処理の途中で言えること。`c` は、手間に数えていない繰り返しの数。 -/
structure Mid (lim : Limits) (t t' : Tree) (c : Nat) : Prop where
  inv   : t'.Inv lim
  keys  : t'.keys.Ok t'.Live ∧ t'.keys.n < t'.keys.vals.size
  lower : t.work ≤ t'.work
  upper : t'.work ≤ max t.work (lim.maxTreeWork + lim.burst)
  steps : t'.steps ≤ t.steps + 128 * (t'.work - t.work) + c
  same  : t'.count = t.count ∧ t'.nodes.size = t.nodes.size ∧ t'.headerSeen = t.headerSeen ∧ t'.inSnapshot = t.inSnapshot ∧
    t'.requests = t.requests ∧ t'.old = t.old

theorem Mid.trans {a b c : Tree} {m n : Nat} (h : Mid lim a b m) (k : Mid lim b c n) : Mid lim a c (m + n) := by
  obtain ⟨a1, a2, a3, a4, a5, a6, a7, a8, a9, a10, a11⟩ := h
  obtain ⟨b1, b2, b3, b4, b5, b6, b7, b8, b9, b10, b11⟩ := k
  exact ⟨b1, b2, by omega, by omega, by omega, by omega, by omega, b8.trans a8, b9.trans a9, by omega, b11.trans a11⟩

theorem Mid.rfl' (h : t.Inv lim) (hk : t.keys.Ok t.Live ∧ t.keys.n < t.keys.vals.size) (c : Nat) : Mid lim t t c :=
  ⟨h, hk, by omega, by omega, by omega, rfl, rfl, rfl, rfl, rfl, rfl⟩

/-- キーの表・手間・回った数だけを変える。 -/
theorem Mid.count (h : t.Inv lim) {m : LongMap} {w s c : Nat} (hk : m.Ok t.Live ∧ m.n < m.vals.size) (hv : m.vals.size = t.keys.vals.size)
    (h1 : t.work ≤ w) (h2 : w ≤ max t.work (lim.maxTreeWork + lim.burst)) (h3 : s ≤ t.steps + 128 * (w - t.work) + c) :
    Mid lim t { t with keys := m, work := w, steps := s } c :=
  ⟨⟨h.shape, h.low, h.high, h.count, h.nodes, h.text, h.bytes, h.gens, h.old, h.oldSize, ⟨hk.1.size, hv ▸ h.keys.2⟩, h.seen⟩,
    hk, h1, h2, h3, rfl, rfl, rfl, rfl, rfl, rfl⟩

theorem remap_ok (h : t.Inv lim) (hk : t.keys.Ok t.Live ∧ t.keys.n < t.keys.vals.size) (id : UInt64) :
    ∃ r t', t.remap lim id = some (r, t') ∧ Mid lim t t' 0 ∧ t'.nodes = t.nodes := by
  have stay : ∀ {r : UInt64}, ∃ r' t', some (r, t) = some (r', t') ∧ Mid lim t t' 0 ∧ t'.nodes = t.nodes := ⟨_, _, rfl, Mid.rfl' h hk 0, rfl⟩
  have ite : ∀ {c : Prop} [Decidable c] {x y : Option (UInt64 × Tree)},
      (c → ∃ r t', x = some (r, t') ∧ Mid lim t t' 0 ∧ t'.nodes = t.nodes) →
      (¬ c → ∃ r t', y = some (r, t') ∧ Mid lim t t' 0 ∧ t'.nodes = t.nodes) →
      ∃ r t', (if c then x else y) = some (r, t') ∧ Mid lim t t' 0 ∧ t'.nodes = t.nodes := by
    intro c _ x y hx hy
    by_cases h : c
    · rw [ite_eq_left h]; exact hx h
    · rw [ite_eq_right h]; exact hy h
  unfold remap
  refine ite (fun _ => stay) fun _ => ite (fun _ => stay) fun _ => ite (fun _ => stay) fun _ => ?_
  cases ho : t.old.get (ix id) with
  | none => exact stay
  | some o =>
    refine ite (fun _ => stay) fun _ => ?_
    obtain ⟨o1, o2, _⟩ := h.old _ o ho
    obtain ⟨k, hk'⟩ := Data.key_some o1
    simp only [hk', Option.bind_eq_bind, Option.bind_some]
    refine ite (fun _ => stay) fun hw => ?_
    obtain ⟨s, hs⟩ := chainOf_ok h.old (lim.maxDepth + 1) ho (by omega)
    obtain ⟨v, m, e, m1, m2, m3, m4, m5⟩ := LongMap.get_ok hk.1 hk.2 s
    have hx : ¬ t.work > lim.maxTreeWork := fun e => hw (.inr e)
    have mid := Mid.count h (m := m) (w := t.work + 1 + o.depth + (m.skipped - t.keys.skipped))
      (s := t.steps + 1 + o.depth + (m.skipped - t.keys.skipped)) (c := 0) ⟨m1, by omega⟩ m3 (by omega)
      (by have := h.keys.2.2; unfold Limits.burst; omega) (by omega)
    simp only [hs, e, Option.bind_some]
    by_cases hv : v < 0
    · exact ⟨_, _, by rw [ite_eq_left hv], mid, rfl⟩
    · obtain ⟨n, hn⟩ := m5 (by omega)
      have : t.nodes[v.toNat]? = some (some n) := by
        unfold Table.get at hn
        cases e : t.nodes[v.toNat]? with
        | none => simp [e] at hn
        | some x => simp [e] at hn; rw [hn]
      exact ⟨_, _, by rw [ite_eq_right hv, this]; rfl, mid, rfl⟩

theorem answer_ok (ids : List UInt64) {t : Tree} (h : t.Inv lim) (hk : t.keys.Ok t.Live ∧ t.keys.n < t.keys.vals.size) :
    ∃ t', answer lim ids t = some t' ∧ Mid lim t t' 0 := by
  induction ids generalizing t with
  | nil => exact ⟨t, rfl, Mid.rfl' h hk 0⟩
  | cons id ids ih =>
    obtain ⟨r, t1, e1, m1, _⟩ := remap_ok h hk id
    have m1' : Mid lim t { t1 with told := t1.told ++ [r] } 0 :=
      let i := m1.inv
      ⟨⟨i.shape, i.low, i.high, i.count, i.nodes, i.text, i.bytes, i.gens, i.old, i.oldSize, i.keys, i.seen⟩,
        ⟨⟨m1.keys.1.size, m1.keys.1.pos, m1.keys.1.count, m1.keys.1.vals⟩, m1.keys.2⟩, m1.lower, m1.upper, m1.steps, m1.same⟩
    obtain ⟨t2, e2, m2⟩ := ih m1'.inv m1'.keys
    exact ⟨t2, by simp only [answer, e1, e2, Option.bind_eq_bind, Option.bind_some], m1'.trans m2⟩

theorem carry_ok (l : List Nat) {t : Tree} (h : t.Inv lim) (hk : t.keys.Ok t.Live ∧ t.keys.n < t.keys.vals.size) :
    ∃ t', carry lim l t = some t' ∧ Mid lim t t' (2 * l.length) := by
  induction l generalizing t with
  | nil => exact ⟨t, rfl, Mid.rfl' h hk _⟩
  | cons i l ih =>
    unfold carry
    by_cases hw : t.exhausted lim
    · exact ⟨t, by rw [ite_eq_left hw], Mid.rfl' h hk _⟩
    rw [ite_eq_right hw]
    have m0 : Mid lim t { t with steps := t.steps + 1 } 1 :=
      Mid.count h (m := t.keys) (w := t.work) (s := t.steps + 1) hk rfl (by omega) (by omega) (by omega)
    have next : ∀ {t1 : Tree}, Mid lim { t with steps := t.steps + 1 } t1 1 → ∃ t', carry lim l t1 = some t' ∧ Mid lim t t' (2 * (i :: l).length) := by
      intro t1 m1
      obtain ⟨t2, e2, m2⟩ := ih m1.inv m1.keys
      have := (m0.trans m1).trans m2
      exact ⟨t2, e2, by rw [show 2 * (i :: l).length = 1 + 1 + 2 * l.length by simp; omega]; exact this⟩
    dsimp only
    cases ho : t.old.get i with
    | none => exact next (Mid.rfl' m0.inv m0.keys _)
    | some o =>
      dsimp only
      by_cases hs : still o.data.scrollX ∧ still o.data.scrollY
      · rw [ite_eq_left hs]; exact next (Mid.rfl' m0.inv m0.keys _)
      rw [ite_eq_right hs]
      obtain ⟨r, t1, e1, m1, _⟩ := remap_ok m0.inv m0.keys o.id
      simp only [e1, Option.bind_eq_bind, Option.bind_some]
      cases hf : find t1.nodes r with
      | none => exact next (by have := m1.trans (Mid.rfl' m1.inv m1.keys 1); simpa using this)
      | some n =>
        obtain ⟨hn, _⟩ := find_some hf
        have d := (m1.inv.shape.fit _ n hn).data
        obtain ⟨ns, e3, e4, e5⟩ := swap_ok m1.inv hn
          (n' := { n with data := { n.data with scrollX := o.data.scrollX, scrollY := o.data.scrollY } }) ⟨rfl, rfl, rfl, rfl, rfl⟩
          ⟨d.size, d.good, d.over, d.mask, d.trans⟩
        have nx := e5 t1.textBytes rfl m1.inv.bytes
        have live : ∀ v, Live t1 v → Live { t1 with nodes := ns, steps := t1.steps + 1, textBytes := t1.textBytes } v := by
          intro v ⟨m, hm⟩
          by_cases e : v = ix r
          · exact ⟨_, by show ns.get v = _; rw [e4, ite_eq_left e]⟩
          · exact ⟨m, by show ns.get v = _; rw [e4, ite_eq_right e]; exact hm⟩
        have m2 : Mid lim t1 { t1 with nodes := ns, steps := t1.steps + 1, textBytes := t1.textBytes } 1 := by
          have hsz : ns.size = t1.nodes.size := by
            obtain ⟨ns', a1, a2, _⟩ := Table.put_some (Table.get_lt hn) (some { n with data := { n.data with scrollX := o.data.scrollX, scrollY := o.data.scrollY } })
            simp only [swap, a1, Option.bind_eq_bind, Option.bind_some, Option.some.injEq, Tree.mk.injEq] at e3
            rw [← e3.1]; exact a2
          exact ⟨nx.inv, ⟨⟨m1.keys.1.size, m1.keys.1.pos, m1.keys.1.count, fun i v e => live v (m1.keys.1.vals i v e)⟩, m1.keys.2⟩,
            nx.lower, nx.upper, by show t1.steps + 1 ≤ _; omega, rfl, hsz, rfl, rfl, rfl, rfl⟩
        simp only [e3, Option.bind_some]
        exact next (by have := m1.trans m2; simpa using this)

theorem indexKeys_ok (l : List (Nat × UInt64 × Bool)) {t : Tree} (h : t.Inv lim) (hl : ∀ x ∈ l, Live t x.1)
    (hk : t.keys.Ok t.Live) (hn : t.keys.n + l.length < t.keys.vals.size) :
    ∃ t', indexKeys lim l t = some t' ∧ Mid lim t t' l.length := by
  induction l generalizing t with
  | nil => exact ⟨t, rfl, Mid.rfl' h ⟨hk, hn⟩ _⟩
  | cons x l ih =>
    obtain ⟨i, s, own⟩ := x
    simp only [List.mem_cons, forall_eq_or_imp, List.length_cons] at hl hn
    obtain ⟨⟨n, hi⟩, hl⟩ := hl
    obtain ⟨k, hk'⟩ := Data.key_some (h.shape.fit i n hi).data
    unfold indexKeys
    simp only [hi, hk', Option.bind_eq_bind, Option.bind_some]
    by_cases hw : own = true ∧ ¬ t.exhausted lim
    · rw [ite_eq_left hw]
      obtain ⟨m, e, m1, m2, m3, m4⟩ := LongMap.add_ok hk (by omega) s (v := i) ⟨n, hi⟩
      have hx : ¬ t.work > lim.maxTreeWork := hw.2
      have mid := Mid.count h (m := m) (w := t.work + 1 + (m.skipped - t.keys.skipped))
        (s := t.steps + 2 + (m.skipped - t.keys.skipped)) (c := 1) ⟨m1, by omega⟩ m3 (by omega)
        (by have := h.keys.2.2; unfold Limits.burst; omega) (by omega)
      obtain ⟨t2, e2, mid2⟩ := ih mid.inv hl m1 (by show m.n + l.length < m.vals.size; omega)
      exact ⟨t2, by simp only [e, Option.bind_some, e2], by rw [List.length_cons, Nat.add_comm]; exact mid.trans mid2⟩
    · rw [ite_eq_right hw]
      have mid := Mid.count h (m := t.keys) (w := t.work) (s := t.steps + 1) (c := 1) ⟨hk, by omega⟩ rfl (by omega) (by omega) (by omega)
      obtain ⟨t2, e2, mid2⟩ := ih mid.inv hl hk (by show t.keys.n + l.length < t.keys.vals.size; omega)
      exact ⟨t2, e2, by rw [List.length_cons, Nat.add_comm]; exact mid.trans mid2⟩

theorem snapshotEnd_ok (h : t.Inv lim) (frame : UInt64) (asks : List UInt64) : Safe lim t (t.snapshotEnd lim frame asks) := by
  refine .ite (fun _ => Safe.stay h) fun hs => .ite (fun _ => Safe.stay h) fun _ => .ite (fun _ => Safe.stay h) fun hw => ?_
  have hsnap : t.inSnapshot = true := by
    cases e : t.inSnapshot with
    | true => rfl
    | false => exact absurd (.inl (by simp [e])) hs
  have hseen := h.seen hsnap
  have i1 := h.nodes; have i2 := h.count
  obtain ⟨r1, r2, r3, r4, _⟩ := LongMap.reset_ok (P := t.Live) t.keys h.keys.1 h.keys.2.1 (room := t.count + 3) (by omega)
  have k3 := h.keys.2.2
  generalize t.keys.reset (t.count + 3) = m at r1 r2 r3 r4 ⊢
  have inv1 : Inv lim { t with inSnapshot := false, snapshotDone := true, needSnapshot := false, keys := m, told := [], steps := t.steps + m.vals.size } :=
    ⟨h.shape, h.low, h.high, h.count, h.nodes, h.text, h.bytes, h.gens, h.old, h.oldSize, ⟨r1.size, r1.pos, by show m.vals.size ≤ _; omega⟩, nofun⟩
  -- 3 つの根からたどった要素は、重ならず、すべて生きている
  obtain ⟨l, l1, l2, l3⟩ := h.shape.each_spec (F := fun r => walk t.nodes.get keyStep (lim.maxDepth + 1) (mix (UInt64.ofNat r), false) r)
    (d := 0) [0, 1, 2] (by decide)
    (fun c hc => by
      have hc : c < 3 := by simp at hc; omega
      obtain ⟨n, e⟩ := h.shape.roots c hc
      exact ⟨n, e, ((h.shape.fit c n e).root hc).2.1⟩)
    (fun c hc => by
      have hc : c < 3 := by simp at hc; omega
      obtain ⟨n, e⟩ := h.shape.roots c hc
      exact h.shape.walk_spec keyStep _ _ e (by omega))
  have live : ∀ j ∈ l.map Prod.fst, ∃ n, t.nodes.get j = some n := fun j hj => by
    obtain ⟨c, hc, u⟩ := (l3 j).1 hj
    obtain ⟨n, e⟩ := h.shape.roots c (by simp at hc; omega)
    exact under_live e u
  have len := Table.length_le_total t.nodes _ l2 live
  rw [List.length_map] at len
  obtain ⟨t2, e2, m2⟩ := indexKeys_ok l inv1 (fun x hx => live _ (List.mem_map_of_mem hx)) r1 (by show m.n + l.length < m.vals.size; omega)
  obtain ⟨t3, e3, m3⟩ := carry_ok (List.range' 3 (t2.old.size - 3)) m2.inv m2.keys
  obtain ⟨t4, e4, m4⟩ := answer_ok asks m3.inv m3.keys
  have hold : t2.old = t.old := m2.same.2.2.2.2.2
  have fin := (m2.trans m3).trans m4
  refine ⟨t4, _, by
    simp only [l1, e2, Option.bind_eq_bind, Option.bind_some]
    rw [e3, Option.bind_some, e4, Option.bind_some], fin.inv, fin.lower, fin.upper, ?_, ?_⟩
  · obtain ⟨s1, s2, s3, s4, _⟩ := fin.same
    have st := fin.steps
    dsimp only at s1 s2 s3 s4 st
    have hos := h.oldSize
    rw [hold, List.length_range'] at st
    have hcap : lim.maxNodes + 3 ≤ lim.cap := by unfold Limits.cap; omega
    unfold pot
    rw [s1, s2, s3, s4, hseen, hsnap]
    simp only [↓reduceIte, true_and, not_true_eq_false, Bool.false_eq_true, not_false_eq_true]
    omega
  · have := fin.same.2.2.2.2.1; dsimp only at this; omega

end Tree
end Solfege
