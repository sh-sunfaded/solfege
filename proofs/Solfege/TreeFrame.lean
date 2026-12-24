import Solfege.TreeSnap
/-!
# 木の操作の証明 (3): 1 フレームぶんのパッチ

ここまでをまとめて、UI が何を何回送ってきても言えることを示す (`Reach.inv`・`apply_ok`)。
-/
namespace Solfege.Tree
variable {lim : Limits} {t : Tree}

theorem exec_ok (h : t.Inv lim) (asks : List UInt64) {c : Cmd} (hc : c.Ok lim) : Safe lim t (t.exec lim asks c) := by
  cases c with
  | add id parent index kind => exact add_ok h id parent index kind
  | remove id => exact remove_ok h id
  | move id parent index => exact move_ok h id parent index
  | set id p s raw => exact set_ok h id hc
  | unset id p s => exact unset_ok h id hc
  | string id p bytes len => exact string_ok h id p _
  | scroll id x y a => exact request_ok h id
  | focus id => exact .ite (fun _ => ask_ok h) fun _ => request_ok h id
  | capture id on => exact request_ok h id
  | transition id p ms easing => exact transition_ok h id hc.1
  | subscribe id on => exact subscribe_ok h id on
  | snapshotBegin frame n => exact snapshotBegin_ok h frame n
  | snapshotEnd frame => exact snapshotEnd_ok h frame asks
  | deltaBegin frame => exact deltaBegin_ok h frame

/-- パッチの列を当てた後に言えること。`n` はパッチの数。 -/
structure Ran (lim : Limits) (t t' : Tree) (n : Nat) : Prop where
  inv   : t'.Inv lim
  lower : t.work ≤ t'.work
  upper : t'.work ≤ max t.work (lim.maxTreeWork + lim.burst)
  cost  : t'.steps + t'.pot lim ≤ t.steps + t.pot lim + 128 * (t'.work - t.work) + n * (lim.maxDepth + 2)
  reqs  : t'.requests ≤ t.requests + n

theorem Ran.zero (h : t.Inv lim) (n : Nat) : Ran lim t t n := by
  refine ⟨h, by omega, by omega, ?_, by omega⟩
  have := Nat.zero_le (n * (lim.maxDepth + 2)); omega

theorem Ran.cons {t t1 t' : Tree} {n : Nat} (a : Next lim t t1) (b : Ran lim t1 t' n) : Ran lim t t' (n + 1) := by
  obtain ⟨a1, a2, a3, a4, a5⟩ := a
  obtain ⟨b1, b2, b3, b4, b5⟩ := b
  have := Nat.add_mul n 1 (lim.maxDepth + 2)
  exact ⟨b1, by omega, by omega, by omega, by omega⟩

theorem run_ok (asks : List UInt64) (qs : List Quad) (i : Nat) (d : Dec lim) {t : Tree} (h : t.Inv lim) :
    ∃ t' e k, run lim asks qs i d t = some (t', e, k) ∧ Ran lim t t' qs.length := by
  induction qs generalizing i d t with
  | nil => exact ⟨t, _, _, rfl, Ran.zero h _⟩
  | cons q qs ih =>
    unfold run
    cases hs : d.step q with
    | error e => exact ⟨t, _, _, rfl, Ran.zero h _⟩
    | ok r =>
      obtain ⟨d', c⟩ := r
      cases c with
      | none =>
        obtain ⟨t', e, k, h1, h2⟩ := ih (i + 1) d' h
        exact ⟨t', e, k, h1, Ran.cons (Next.stay h) h2⟩
      | some c =>
        obtain ⟨t1, e1, h1, n1⟩ := exec_ok h asks (step_ok hs)
        simp only [h1, Option.bind_eq_bind, Option.bind_some]
        by_cases he : e1 = Err.ok
        · obtain ⟨t', e, k, h2, h3⟩ := ih (i + 1) d' n1.inv
          exact ⟨t', e, k, by rw [ite_eq_left he]; exact h2, Ran.cons n1 h3⟩
        · exact ⟨t1, e1, i, by rw [ite_eq_right he], Ran.cons n1 (Ran.zero n1.inv _)⟩

/-- フレームの合間に言えること。前の木は残っていない。 -/
structure Rest (lim : Limits) (t : Tree) : Prop where
  inv  : t.Inv lim
  idle : t.inSnapshot = false
  old  : t.old.size = 0

/-- 1 回の `apply` で実際に回る繰り返しの上限。`n` はパッチの数。 -/
def bound (lim : Limits) (n : Nat) : Nat :=
  128 * (lim.maxTreeWork + lim.burst) + n * (lim.maxDepth + 2) + 16 * lim.cap

theorem start_ok (h : t.Inv lim) (qs : List Quad) (asks : List UInt64) :
    ∃ t' e k, t.start lim qs asks = some (t', e, k) ∧ Ran lim t t' qs.length := by
  unfold start
  cases qs with
  | nil => exact ⟨t, _, _, rfl, Ran.zero h _⟩
  | cons q qs =>
    by_cases hq : q.op ≠ Op.deltaBegin ∧ q.op ≠ Op.snapshotBegin
    · exact ⟨t, _, _, by dsimp only; rw [ite_eq_left hq], Ran.zero h _⟩
    · obtain ⟨t', e, k, h1, h2⟩ := run_ok asks (q :: qs) 0 (Dec.new lim) h
      exact ⟨t', e, k, by dsimp only; rw [ite_eq_right hq]; exact h1, h2⟩

/-- **1 フレームぶんのパッチを当てる処理は、どんなパッチの列に対しても、あってはならない状態 (`none`) にならず、木の形と上限を守り、
決まった回数の繰り返しで終わる。** 失敗したときは、次の組み立て直しまで差分を受け付けない。 -/
theorem apply_ok (h : Rest lim t) (qs : List Quad) (frame : UInt64) (asks : List UInt64) :
    ∃ t' e k, t.apply lim qs frame asks = some (t', e, k) ∧ Rest lim t' ∧ t'.work ≤ lim.maxTreeWork + lim.burst ∧
      t'.steps ≤ t.steps + bound lim qs.length ∧ t'.requests ≤ t.requests + qs.length ∧ (e ≠ Err.ok → t'.needSnapshot = true) := by
  have i := h.inv
  have h0 : Inv lim { t with work := 0, frame := frame, snapshotDone := false, headerSeen := false } :=
    ⟨i.shape, i.low, i.high, i.count, i.nodes, i.text, i.bytes, i.gens, i.old, i.oldSize, i.keys,
      fun e => by have := h.idle; dsimp only at e; rw [this] at e; cases e⟩
  have p0 : pot lim { t with work := 0, frame := frame, snapshotDone := false, headerSeen := false } ≤ 16 * lim.cap := by
    have := i.nodes; have := i.low; have := i.high
    have : lim.maxNodes + 3 ≤ lim.cap := by unfold Limits.cap; omega
    unfold pot growPot; simp only [Bool.false_eq_true, ↓reduceIte, false_and]; split <;> omega
  obtain ⟨t1, e, k, h1, r⟩ := start_ok h0 qs asks
  refine ⟨_, _, _, by simp only [apply, h1, Option.bind_eq_bind, Option.bind_some]; rfl, ?_⟩
  have j := r.inv
  have w := r.upper; have c := r.cost; have q := r.reqs
  dsimp only at w c q
  have noOld : OldOk lim (Table.get #[]) := by intro i n e; simp [Table.get] at e
  unfold settle
  by_cases hz : t1.verdict e ≠ Err.ok
  · rw [ite_eq_left hz]
    refine ⟨⟨⟨j.shape, j.low, j.high, j.count, j.nodes, j.text, j.bytes, j.gens, noOld, Nat.zero_le _, j.keys, nofun⟩, rfl, rfl⟩,
      by show t1.work ≤ _; omega, ?_, Nat.zero_le _, fun _ => rfl⟩
    show t1.steps ≤ _; unfold bound; omega
  · rw [ite_eq_right hz]
    have hs : t1.inSnapshot = false := by
      cases e2 : t1.inSnapshot with
      | false => rfl
      | true =>
        exfalso; apply hz
        unfold verdict; rw [e2]
        by_cases e3 : e = Err.ok
        · rw [ite_eq_left ⟨e3, rfl⟩]; decide
        · rw [ite_eq_right fun x => e3 x.1]; exact e3
    refine ⟨⟨⟨j.shape, j.low, j.high, j.count, j.nodes, j.text, j.bytes, j.gens, noOld, Nat.zero_le _, j.keys, j.seen⟩, hs, rfl⟩,
      by show t1.work ≤ _; omega, ?_, by show t1.requests ≤ _; omega, fun e => absurd e hz⟩
    show t1.steps ≤ _; unfold bound; omega

/-! ### 作る・待つ・空にする -/

theorem new_ok : ∃ t, new = some t ∧ Rest lim t := by
  obtain ⟨ns, e1, e2, e3, e4, e5⟩ := blank_ok lim (size := 256) (gen := 1) (by omega) (by omega)
  have := lim.nodes_ok
  refine ⟨_, by unfold new; simp only [e1, Option.bind_eq_bind, Option.bind_some]; rfl, ⟨?_, rfl, rfl⟩⟩
  exact ⟨e3, by show 256 ≤ ns.size; omega, by show ns.size ≤ _; unfold Limits.cap; omega, by show (ns.total fun _ => 1) = 0 + 3; omega,
    Nat.zero_le _, e5, Nat.zero_le _, ⟨⟨Nat.le_refl 1, by show 1 < 2 ^ 16; omega⟩, Nat.le_refl 1, by show 1 < 2 ^ 16; omega⟩, by intro i n e; simp [Table.get] at e, Nat.zero_le _,
    ⟨rfl, by show 0 < 8; omega, by show 8 ≤ _; omega⟩, nofun⟩

theorem expect_ok (h : Rest lim t) {gen : Nat} (hg : 1 ≤ gen ∧ gen < 2 ^ 16) : Rest lim (t.expect gen) :=
  let i := h.inv
  ⟨⟨i.shape, i.low, i.high, i.count, i.nodes, i.text, i.bytes, ⟨i.gens.1, hg⟩, i.old, i.oldSize, i.keys, i.seen⟩, h.idle, h.old⟩

theorem clearDirty_ok (h : Rest lim t) : Rest lim t.clearDirty :=
  let i := h.inv
  ⟨⟨i.shape, i.low, i.high, i.count, i.nodes, i.text, i.bytes, i.gens, i.old, i.oldSize, i.keys, i.seen⟩, h.idle, h.old⟩

/-- host がスクロール位置を書く (`Scroller`)。いない要素なら何もしない。 -/
def scrollTo (t : Tree) (id : UInt64) (x y : UInt32) : Option Tree :=
  match find t.nodes id with
  | none => some t
  | some n => t.swap (ix id) { n with data := { n.data with scrollX := x, scrollY := y } }

theorem scrollTo_ok (h : Rest lim t) (id : UInt64) (x y : UInt32) : ∃ t', t.scrollTo id x y = some t' ∧ Rest lim t' := by
  unfold scrollTo
  cases e : find t.nodes id with
  | none => exact ⟨t, rfl, h⟩
  | some n =>
    obtain ⟨hn, _⟩ := find_some e
    have d := (h.inv.shape.fit _ n hn).data
    obtain ⟨ns, e1, _, e2⟩ := swap_ok h.inv hn (n' := { n with data := { n.data with scrollX := x, scrollY := y } }) ⟨rfl, rfl, rfl, rfl, rfl⟩
      ⟨d.size, d.good, d.over, d.mask, d.trans⟩
    exact ⟨_, e1, (e2 t.textBytes rfl h.inv.bytes).inv, h.idle, h.old⟩

/-- 根 `l` の子を、後ろから 1 つずつ外す (`clear` の中の繰り返し)。`f` 回で終わらなければ `none`。 -/
def clearRoot (lim : Limits) (l : Nat) : Nat → Tree → Option Tree
  | 0, _ => none
  | f + 1, t => do
    let r ← t.nodes.get l
    match r.kids.getLast? with
    | none => some t
    | some c => do
      let t ← t.detach lim c
      clearRoot lim l f t

/-- `RetainedTree.clear` -/
def clear (lim : Limits) (t : Tree) : Option Tree := do
  let t ← clearRoot lim 0 (lim.maxNodes + 1) t
  let t ← clearRoot lim 1 (lim.maxNodes + 1) t
  let t ← clearRoot lim 2 (lim.maxNodes + 1) t
  some { t with requests := 0, needSnapshot := true }

theorem clearRoot_ok {l : Nat} (hl : l < 3) (f : Nat) {t : Tree} (h : Rest lim t) (hf : t.count < f) :
    ∃ t', clearRoot lim l f t = some t' ∧ Rest lim t' := by
  induction f generalizing t with
  | zero => omega
  | succ f ih =>
    obtain ⟨r, hr⟩ := h.inv.shape.roots l hl
    unfold clearRoot
    simp only [hr, Option.bind_eq_bind, Option.bind_some]
    cases hk : r.kids.getLast? with
    | none => exact ⟨t, rfl, h⟩
    | some c =>
      obtain ⟨m, e1, e2, _, e4, _⟩ := h.inv.shape.kid hr (List.mem_of_getLast? hk)
      obtain ⟨t', d1, d2, _, _, _, d3, _, d4, d5⟩ := detach_ok h.inv e1 e4 (by rw [e2]; exact hr)
      obtain ⟨t2, f1, f2⟩ := ih (t := t') ⟨d2, by rw [d3]; exact h.idle, by rw [d5]; exact h.old⟩ (by omega)
      exact ⟨t2, by simp only [d1, Option.bind_some]; exact f1, f2⟩

theorem clear_ok (h : Rest lim t) : ∃ t', t.clear lim = some t' ∧ Rest lim t' := by
  obtain ⟨t1, a1, a2⟩ := clearRoot_ok (l := 0) (by omega) (lim.maxNodes + 1) h (by have := h.inv.nodes; omega)
  obtain ⟨t2, b1, b2⟩ := clearRoot_ok (l := 1) (by omega) (lim.maxNodes + 1) a2 (by have := a2.inv.nodes; omega)
  obtain ⟨t3, c1, c2⟩ := clearRoot_ok (l := 2) (by omega) (lim.maxNodes + 1) b2 (by have := b2.inv.nodes; omega)
  let i := c2.inv
  refine ⟨{ t3 with requests := 0, needSnapshot := true }, by simp only [clear, a1, b1, c1, Option.bind_eq_bind, Option.bind_some], ?_, c2.idle, c2.old⟩
  exact ⟨i.shape, i.low, i.high, i.count, i.nodes, i.text, i.bytes, i.gens, i.old, i.oldSize, i.keys, i.seen⟩

/-! ### まとめ -/

/-- host が木に対して行えること。UI が選べるのは、パッチの列と、それを当てる間に部品が引く Id。 -/
inductive Act where
  | apply (qs : List Quad) (frame : UInt64) (asks : List UInt64)
  | expect (gen : Nat) (ok : 1 ≤ gen ∧ gen < 2 ^ 16)
  | clearDirty
  | clear
  | scrollTo (id : UInt64) (x y : UInt32)

def act (lim : Limits) (t : Tree) : Act → Option Tree
  | .apply qs frame asks => (t.apply lim qs frame asks).map Prod.fst
  | .expect gen _ => some (t.expect gen)
  | .clearDirty => some t.clearDirty
  | .clear => t.clear lim
  | .scrollTo id x y => t.scrollTo id x y

/-- **作ってから何を何回行っても、木はあってはならない状態にならず、要素の数・深さ・文字の量は上限を超えない。** -/
theorem history_ok (lim : Limits) (l : List Act) :
    ∃ t, (new.bind fun t => l.foldlM (act lim) t) = some t ∧ Rest lim t := by
  obtain ⟨t0, e0, r0⟩ := new_ok (lim := lim)
  suffices ∀ t, Rest lim t → ∃ t', l.foldlM (act lim) t = some t' ∧ Rest lim t' by
    obtain ⟨t', e, r⟩ := this t0 r0
    exact ⟨t', by rw [e0]; exact e, r⟩
  clear e0 r0 t0
  induction l with
  | nil => exact fun t h => ⟨t, rfl, h⟩
  | cons a l ih =>
    intro t h
    have one : ∃ t', act lim t a = some t' ∧ Rest lim t' := by
      cases a with
      | apply qs frame asks =>
        obtain ⟨t', e, k, h1, h2, _⟩ := apply_ok h qs frame asks
        exact ⟨t', by simp [act, h1], h2⟩
      | expect gen ok => exact ⟨_, rfl, expect_ok h ok⟩
      | clearDirty => exact ⟨_, rfl, clearDirty_ok h⟩
      | clear => exact clear_ok h
      | scrollTo id x y => exact scrollTo_ok h id x y
    obtain ⟨t1, e1, r1⟩ := one
    obtain ⟨t2, e2, r2⟩ := ih t1 r1
    exact ⟨t2, by simp only [List.foldlM_cons, e1, Option.bind_eq_bind, Option.bind_some, e2], r2⟩

end Solfege.Tree
