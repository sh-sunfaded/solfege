import Solfege.Scene
/-!
# 描く図形の組み立ての証明
-/
namespace Solfege.Scene
open State

/-- 画面 (w × h) の中にあること。 -/
def Within (w h : Nat) (c : Clip) : Prop := 0 ≤ c.x0 ∧ 0 ≤ c.y0 ∧ c.x1 ≤ w ∧ c.y1 ≤ h
/-- 空でないこと。 -/
def Open (c : Clip) : Prop := c.x0 < c.x1 ∧ c.y0 < c.y1

/-- 描いている間、いつでも成り立っていること。 -/
structure Ok (s : State) : Prop where
  width   : 0 < s.width
  height  : 0 < s.height
  rows    : 0 < s.gridRows
  grid    : lookback * s.gridRows ≤ s.grid.size
  shapes  : s.shapes.size ≤ s.lim.shapes
  draws   : s.batches.size ≤ s.lim.draws
  clip    : Within s.width s.height s.clip
  stack   : ∀ c ∈ s.stack, Within s.width s.height c
  batch   : ∀ (b : Nat) x, s.batches[b]? = some x → Within s.width s.height x.clip ∧ Open x.clip
  owner   : ∀ p ∈ s.shapes.toList, p.owner < s.batches.size
  count   : ∀ (b : Nat) x, s.batches[b]? = some x → x.count = (s.shapes.toList.map Shape.owner).count b
  total   : (s.batches.toList.map Batch.count).sum = s.shapes.size
  covered : s.covered ≤ s.room + 16 * (s.width * s.height)

/-- 図形を足しても変わらないもの。 -/
structure Same (s t : State) : Prop where
  lim    : t.lim = s.lim
  width  : t.width = s.width
  height : t.height = s.height
  clip   : t.clip = s.clip
  stack  : t.stack = s.stack
  room   : t.room = s.room

theorem Same.rfl {s : State} : Same s s := ⟨Eq.refl _, Eq.refl _, Eq.refl _, Eq.refl _, Eq.refl _, Eq.refl _⟩
theorem Same.trans {a b c : State} (h : Same a b) (g : Same b c) : Same a c :=
  ⟨g.lim.trans h.lim, g.width.trans h.width, g.height.trans h.height, g.clip.trans h.clip, g.stack.trans h.stack, g.room.trans h.room⟩

/-! ### 重なりの表 -/

theorem touches_ok (grid : Array UInt64) (mask : UInt64) (k i : Nat) (h : i + k ≤ grid.size) : ∃ t, touches grid mask k i = some t := by
  induction k generalizing i with
  | zero => exact ⟨_, rfl⟩
  | succ k ih =>
    have hi : i < grid.size := by omega
    simp only [touches, Array.getElem?_eq_getElem hi, Option.bind_eq_bind, Option.bind_some]
    split
    · exact ⟨_, rfl⟩
    · exact ih (i + 1) (by omega)

theorem stamp_ok (f : UInt64 → UInt64) (k i : Nat) (grid : Array UInt64) (h : i + k ≤ grid.size) :
    ∃ g, stamp f k i grid = some g ∧ g.size = grid.size := by
  induction k generalizing i grid with
  | zero => exact ⟨_, rfl, rfl⟩
  | succ k ih =>
    have hi : i < grid.size := by omega
    simp only [stamp, dite_eq_left hi]
    obtain ⟨g, e, l⟩ := ih (i + 1) (grid.set i (f grid[i])) (by simp; omega)
    exact ⟨g, e, by simpa using l⟩

/-- どのバッチの、どの行も、表の中にある。 -/
theorem gridOf_le {s : State} (h : Ok s) (b : Nat) {row rows : Nat} (hr : row + rows ≤ s.gridRows) : s.gridOf b + row + rows ≤ s.grid.size := by
  have h1 : b % lookback + 1 ≤ lookback := Nat.mod_lt _ (by decide)
  have h2 := Nat.mul_le_mul_right s.gridRows h1
  have h3 := h.grid
  rw [Nat.add_mul, Nat.one_mul] at h2
  unfold gridOf
  omega

theorem query_ok {s : State} (h : Ok s) (kind : Nat) (texture : Int) (r : Rect) :
    (s.query kind texture r).row + (s.query kind texture r).rows ≤ s.gridRows := by
  have := h.rows
  simp only [query]
  omega

theorem seek_ok {s : State} (h : Ok s) (q : Query) (hq : q.row + q.rows ≤ s.gridRows) (left b : Nat) (hb : b ≤ s.batches.size) :
    ∃ r, s.seek q left b = some r ∧ ∀ i, r = some i → i < s.batches.size := by
  induction left generalizing b with
  | zero => exact ⟨_, rfl, fun i e => by cases e⟩
  | succ left ih =>
    cases b with
    | zero => exact ⟨_, rfl, fun i e => by cases e⟩
    | succ b =>
      have hb' : b < s.batches.size := by omega
      obtain ⟨t, e⟩ := touches_ok s.grid q.mask q.rows (s.gridOf b + q.row) (gridOf_le h b hq)
      simp only [seek, Array.getElem?_eq_getElem hb', Option.bind_eq_bind, Option.bind_some, e]
      split
      · exact ⟨_, rfl, fun i e => by cases e; exact hb'⟩
      · split
        · exact ⟨_, rfl, fun i e => by cases e⟩
        · exact ih b (by omega)

/-! ### バッチ -/

theorem newBatch_ok {s : State} (h : Ok s) (q : Query) (ho : Open s.clip) (hd : s.batches.size < s.lim.draws) :
    ∃ t, s.newBatch q = some t ∧ Ok t ∧ Same s t ∧ t.batches.size = s.batches.size + 1 ∧ t.gridRows = s.gridRows := by
  obtain ⟨g, e, l⟩ := stamp_ok (fun _ => 0) s.gridRows (s.gridOf s.batches.size) s.grid
    (by have := gridOf_le h s.batches.size (row := 0) (rows := s.gridRows) (by omega); omega)
  simp only [newBatch, e, Option.bind_eq_bind, Option.bind_some]
  have hw := h.width
  have hh := h.height
  have old : ∀ p ∈ s.shapes.toList, p.owner ≠ s.batches.size := fun p hp => Nat.ne_of_lt (h.owner p hp)
  refine ⟨_, rfl, ⟨h.width, h.height, h.rows, by rw [l]; exact h.grid, h.shapes, by simp; omega, h.clip, h.stack, ?_, ?_, ?_, ?_, h.covered⟩,
    ⟨rfl, rfl, rfl, rfl, rfl, rfl⟩, by simp, rfl⟩
  · intro b x hx
    simp only [Array.getElem?_push] at hx
    split at hx
    · cases hx
      simp only
      split
      · exact ⟨⟨Int.le_refl _, Int.le_refl _, Int.le_refl _, Int.le_refl _⟩, by simp only [Open]; omega⟩
      · exact ⟨h.clip, ho⟩
    · exact h.batch b x hx
  · intro p hp
    have := h.owner p hp
    simp; omega
  · intro b x hx
    simp only [Array.getElem?_push] at hx
    split at hx
    · rename_i hb
      cases hx
      symm
      rw [List.count_eq_zero, hb]
      intro hm
      obtain ⟨p, hp, e⟩ := List.mem_map.1 hm
      exact old p hp e
    · exact h.count b x hx
  · simp [h.total]

theorem lend_ok {s : State} (h : Ok s) {b : Nat} (hb : b < s.batches.size) (texture : Int) :
    ∃ t, s.lend b texture = some t ∧ Ok t ∧ Same s t ∧ t.batches.size = s.batches.size ∧ t.gridRows = s.gridRows := by
  simp only [lend, dite_eq_left hb]
  generalize hy : (if s.batches[b].texture < 0 then { s.batches[b] with texture := texture } else s.batches[b]) = y
  have hc : y.count = s.batches[b].count := by rw [← hy]; split <;> rfl
  have hl : y.clip = s.batches[b].clip := by rw [← hy]; split <;> rfl
  have hx := Array.getElem?_eq_getElem hb
  refine ⟨_, rfl, ⟨h.width, h.height, h.rows, h.grid, h.shapes, by simpa using h.draws, h.clip, h.stack, ?_, by simpa using h.owner, ?_, ?_, h.covered⟩,
    ⟨rfl, rfl, rfl, rfl, rfl, rfl⟩, by simp, rfl⟩
  · intro i x e
    simp only [Array.getElem?_set] at e
    split at e
    · cases e; rw [hl]; exact h.batch b _ hx
    · exact h.batch i x e
  · intro i x e
    simp only [Array.getElem?_set] at e
    split at e
    · rename_i hi; cases e; rw [hc, ← hi]; exact h.count b _ hx
    · exact h.count i x e
  · rw [← h.total]
    simp only [Array.toList_set, List.map_set, hc]
    congr 1
    apply List.ext_getElem?
    intro i
    simp only [List.getElem?_set]
    split
    · rename_i hi
      subst hi
      simp [hb]
    · rfl

theorem grid_ok {s : State} (h : Ok s) (f : UInt64 → UInt64) (b : Nat) {q : Query} (hq : q.row + q.rows ≤ s.gridRows) :
    ∃ g, stamp f q.rows (s.gridOf b + q.row) s.grid = some g ∧ Ok { s with grid := g } := by
  obtain ⟨g, e, l⟩ := stamp_ok f q.rows (s.gridOf b + q.row) s.grid (gridOf_le h b hq)
  exact ⟨g, e, ⟨h.width, h.height, h.rows, by simp only; rw [l]; exact h.grid, h.shapes, h.draws, h.clip, h.stack, h.batch, h.owner, h.count, h.total, h.covered⟩⟩

theorem openBatch_ok {s : State} (h : Ok s) (ho : Open s.clip) (kind : Nat) (texture : Int) (r : Rect) :
    ∃ b t, s.openBatch kind texture r = some (b, t) ∧ Ok t ∧ Same s t ∧ ∀ i, b = some i → i < t.batches.size := by
  have hq := query_ok h kind texture r
  simp only [openBatch]
  generalize s.query kind texture r = q at *
  obtain ⟨found, e, hf⟩ := seek_ok h q hq lookback s.batches.size (Nat.le_refl _)
  simp only [e, Option.bind_eq_bind, Option.bind_some]
  cases found with
  | some b =>
    obtain ⟨t, e1, i1, s1, n1, r1⟩ := lend_ok h (hf b rfl) texture
    obtain ⟨g, e2, i2⟩ := grid_ok i1 (· ||| q.mask) b (q := q) (by rw [r1]; exact hq)
    simp only [e1, Option.bind_some, e2]
    exact ⟨_, _, rfl, i2, s1.trans ⟨rfl, rfl, rfl, rfl, rfl, rfl⟩, fun i e => by cases e; simp only; rw [n1]; exact hf b rfl⟩
  | none =>
    simp only
    split
    · exact ⟨_, _, rfl, ⟨h.width, h.height, h.rows, h.grid, h.shapes, h.draws, h.clip, h.stack, h.batch, h.owner, h.count, h.total, h.covered⟩,
        ⟨rfl, rfl, rfl, rfl, rfl, rfl⟩, fun i e => by cases e⟩
    · rename_i hn
      simp only [ge_iff_le, Bool.or_eq_true, decide_eq_true_eq, not_or, Nat.not_le] at hn
      obtain ⟨t, e1, i1, s1, n1, r1⟩ := newBatch_ok h q ho hn.1
      obtain ⟨g, e2, i2⟩ := grid_ok i1 (· ||| q.mask) s.batches.size (q := q) (by rw [r1]; exact hq)
      simp only [e1, Option.bind_some, e2]
      exact ⟨_, _, rfl, i2, s1.trans ⟨rfl, rfl, rfl, rfl, rfl, rfl⟩, fun i e => by cases e; simp only; rw [n1]; exact Nat.lt_succ_self _⟩

/-! ### 図形 -/

theorem area_le {w h : Nat} {c : Clip} (hc : Within w h c) (r : Rect) : area c r ≤ 16 * (w * h) := by
  obtain ⟨h1, h2, h3, h4⟩ := hc
  have a : (min r.x1 (4 * c.x1) - max r.x0 (4 * c.x0)).toNat ≤ 4 * w := by omega
  have b : (min r.y1 (4 * c.y1) - max r.y0 (4 * c.y0)).toNat ≤ 4 * h := by omega
  have := Nat.mul_le_mul a b
  have e : 4 * w * (4 * h) = 16 * (w * h) := by rw [Nat.mul_mul_mul_comm]
  unfold area
  omega

theorem sum_bump (l : List Batch) (b : Nat) (h : b < l.length) :
    ((l.set b { l[b] with count := l[b].count + 1 }).map Batch.count).sum = (l.map Batch.count).sum + 1 := by
  induction l generalizing b with
  | nil => exact absurd h (Nat.not_lt_zero _)
  | cons a rest ih =>
    cases b with
    | zero => simp only [List.set_cons_zero, List.getElem_cons_zero, List.map_cons, List.sum_cons]; omega
    | succ b =>
      have := ih b (by simpa using h)
      simp only [List.set_cons_succ, List.getElem_cons_succ, List.map_cons, List.sum_cons, this]; omega

theorem put_ok {s : State} (h : Ok s) {b : Option Nat} (hb : ∀ i, b = some i → i < s.batches.size) (r : Rect) (rest : UInt64) :
    ∃ t, s.put b r rest = some t ∧ Ok t ∧ Same s t ∧ t.batches.size = s.batches.size := by
  have cut : Ok { s with cut := true } :=
    ⟨h.width, h.height, h.rows, h.grid, h.shapes, h.draws, h.clip, h.stack, h.batch, h.owner, h.count, h.total, h.covered⟩
  cases b with
  | none => exact ⟨_, rfl, cut, ⟨rfl, rfl, rfl, rfl, rfl, rfl⟩, rfl⟩
  | some b =>
    have hb := hb b rfl
    simp only [put]
    split
    · exact ⟨_, rfl, cut, ⟨rfl, rfl, rfl, rfl, rfl, rfl⟩, rfl⟩
    · rename_i hf
      simp only [full, ge_iff_le, Bool.or_eq_true, decide_eq_true_eq, not_or, Nat.not_le, Nat.not_lt] at hf
      have hx := Array.getElem?_eq_getElem hb
      have ha := area_le h.clip r
      refine ⟨_, rfl, ⟨h.width, h.height, h.rows, h.grid, by simp; omega, by simpa using h.draws, h.clip, h.stack, ?_, ?_, ?_, ?_, ?_⟩,
        ⟨rfl, rfl, rfl, rfl, rfl, rfl⟩, by simp⟩
      · intro i x e
        simp only [Array.getElem?_set] at e
        split at e
        · cases e; have := h.batch b _ hx; exact this
        · exact h.batch i x e
      · intro p hp
        simp only [Array.toList_push, List.mem_append, List.mem_singleton] at hp
        simp only [Array.size_set]
        rcases hp with hp | rfl
        · exact h.owner p hp
        · exact hb
      · intro i x e
        simp only [Array.toList_push, List.map_append, List.map_cons, List.map_nil, List.count_append, List.count_singleton]
        simp only [Array.getElem?_set] at e
        split at e
        · rename_i hi
          cases e
          subst hi
          simp [h.count b _ hx]
        · rename_i hi
          simp [h.count i x e, hi]
      · simp only [Array.toList_set, Array.size_push]
        have := sum_bump s.batches.toList b (by simpa using hb)
        simp only [Array.getElem_toList] at this
        rw [this, h.total]
      · simp only
        omega

theorem puts_ok {s : State} (h : Ok s) {b : Option Nat} (hb : ∀ i, b = some i → i < s.batches.size) (parts : List (Rect × UInt64)) :
    ∃ t, s.puts b parts = some t ∧ Ok t ∧ Same s t := by
  induction parts generalizing s with
  | nil => exact ⟨_, rfl, h, Same.rfl⟩
  | cons p rest ih =>
    obtain ⟨t, e, i, m, n⟩ := put_ok h hb p.1 p.2
    obtain ⟨u, e2, i2, m2⟩ := ih i (fun k hk => by rw [n]; exact hb k hk)
    exact ⟨u, by simp only [puts, e, Option.bind_eq_bind, Option.bind_some, e2], i2, m.trans m2⟩

/-! ### クリップ -/

theorem begin_ok (s : State) (w h : Nat) : Ok (s.begin w h) := by
  have hr : 0 < (max 1 h + cellH - 1) / cellH := by simp only [cellH]; omega
  refine ⟨by simp only [begin]; omega, by simp only [begin]; omega, hr, ?_, Nat.zero_le _, Nat.zero_le _,
    ⟨Int.le_refl _, Int.le_refl _, Int.le_refl _, Int.le_refl _⟩, (fun c hc => by cases hc), (fun b x e => ?_), (fun p hp => ?_), (fun b x e => ?_), rfl, Nat.zero_le _⟩
  · simp only [begin]
    split
    · simp
    · omega
  · simp [begin] at e
  · simp [begin] at hp
  · simp [begin] at e

theorem pushClip_ok {s : State} (h : Ok s) (r : Rect) : Ok (s.pushClip r) := by
  obtain ⟨h1, h2, h3, h4⟩ := h.clip
  refine ⟨h.width, h.height, h.rows, h.grid, h.shapes, h.draws, ?_, ?_, h.batch, h.owner, h.count, h.total, h.covered⟩
  · simp only [pushClip, Within]; omega
  · intro c hc
    rcases List.mem_cons.1 hc with rfl | hc
    · exact h.clip
    · exact h.stack c hc

theorem popClip_ok {s : State} (h : Ok s) (hs : s.stack ≠ []) : ∃ t, s.popClip = some t ∧ Ok t ∧ t.stack = s.stack.tail ∧ t.lim = s.lim ∧
    t.width = s.width ∧ t.height = s.height ∧ t.room = s.room := by
  cases e : s.stack with
  | nil => exact absurd e hs
  | cons c rest =>
    simp only [popClip, e]
    refine ⟨_, rfl, ⟨h.width, h.height, h.rows, h.grid, h.shapes, h.draws, ?_, ?_, h.batch, h.owner, h.count, h.total, h.covered⟩, rfl, rfl, rfl, rfl, rfl⟩
    · exact h.stack c (by rw [e]; exact List.mem_cons_self ..)
    · exact fun x hx => h.stack x (by rw [e]; exact List.mem_cons_of_mem _ hx)

/-! ### 仕上げ -/

theorem table_ok (bs : List Batch) (first : Nat) :
    (table first bs).length = bs.length ∧
      ∀ (b : Nat) r, (table first bs)[b]? = some r → ∃ x, bs[b]? = some x ∧ r.count = x.count ∧ r.x = x.clip.x0 ∧ r.y = x.clip.y0 ∧
        r.w = x.clip.x1 - x.clip.x0 ∧ r.h = x.clip.y1 - x.clip.y0 ∧ r.first + r.count ≤ first + (bs.map Batch.count).sum := by
  induction bs generalizing first with
  | nil => exact ⟨rfl, fun b r e => by simp [table] at e⟩
  | cons a rest ih =>
    obtain ⟨l, f⟩ := ih (first + a.count)
    refine ⟨by simp [table, l], fun b r e => ?_⟩
    cases b with
    | zero =>
      simp only [table, List.getElem?_cons_zero, Option.some.injEq] at e
      subst e
      exact ⟨a, rfl, rfl, rfl, rfl, rfl, rfl, by simp only [List.map_cons, List.sum_cons]; omega⟩
    | succ b =>
      simp only [table, List.getElem?_cons_succ] at e
      obtain ⟨x, h1, h2, h3, h4, h5, h6, h7⟩ := f b r e
      exact ⟨x, h1, h2, h3, h4, h5, h6, by simp only [List.map_cons, List.sum_cons]; omega⟩

/-- 図形は、どれも自分のバッチの範囲に写される。書く場所は、図形の数より必ず前にある。 -/
theorem scatter_ok (ps : List Shape) (starts : Array Nat) (out : Array (Option Shape)) (ho : ∀ p ∈ ps, p.owner < starts.size)
    (hs : ∀ (b : Nat) x, starts[b]? = some x → x + (ps.map Shape.owner).count b ≤ out.size) :
    ∃ o, scatter ps starts out = some o ∧ o.size = out.size := by
  induction ps generalizing starts out with
  | nil => exact ⟨_, rfl, rfl⟩
  | cons p rest ih =>
    have h1 := ho p (List.mem_cons_self ..)
    have h2 := hs p.owner _ (Array.getElem?_eq_getElem h1)
    simp only [List.map_cons, List.count_cons_self] at h2
    have h3 : starts[p.owner] < out.size := by omega
    simp only [scatter, dite_eq_left h1, dite_eq_left h3]
    obtain ⟨o, e, l⟩ := ih (starts.set p.owner (starts[p.owner] + 1)) (out.set starts[p.owner] (some p))
      (fun q hq => by simp only [Array.size_set]; exact ho q (List.mem_cons_of_mem _ hq))
      (fun b x e => by
        simp only [Array.getElem?_set] at e
        simp only [Array.size_set]
        split at e
        · rename_i hb; cases e; subst hb; omega
        · rename_i hb
          have := hs b x e
          simp only [List.map_cons] at this
          rw [List.count_cons_of_ne hb] at this
          exact this)
    exact ⟨o, e, by simpa using l⟩

theorem finish_ok {s : State} (h : Ok s) : ∃ rows out, s.finish = some (rows, out) ∧ out.size = s.shapes.size ∧ rows.length = s.batches.size ∧
    ∀ r ∈ rows, r.first + r.count ≤ s.shapes.size ∧ 0 ≤ r.x ∧ 0 ≤ r.y ∧ 0 < r.w ∧ 0 < r.h ∧ r.x + r.w ≤ s.width ∧ r.y + r.h ≤ s.height := by
  obtain ⟨l, f⟩ := table_ok s.batches.toList 0
  obtain ⟨o, e, lo⟩ := scatter_ok s.shapes.toList ((table 0 s.batches.toList).map Row.first).toArray (Array.replicate s.shapes.size none)
    (fun p hp => by simpa [l] using h.owner p hp)
    (fun b x e => by
      simp only [List.getElem?_toArray, List.getElem?_map, Option.map_eq_some_iff] at e
      obtain ⟨r, e, rfl⟩ := e
      obtain ⟨y, h1, h2, _, _, _, _, h7⟩ := f b r e
      have hc := h.count b y (by rw [← Array.getElem?_toList]; exact h1)
      simp only [Array.size_replicate]
      rw [← hc, ← h2, ← h.total]
      omega)
  simp only [finish, Option.bind_eq_bind, e, Option.bind_some]
  refine ⟨_, _, rfl, by simpa using lo, by simpa using l, fun r hr => ?_⟩
  obtain ⟨b, e⟩ := List.mem_iff_getElem?.1 hr
  obtain ⟨y, h1, h2, h3, h4, h5, h6, h7⟩ := f b r e
  obtain ⟨⟨c1, c2, c3, c4⟩, o1, o2⟩ := h.batch b y (by rw [← Array.getElem?_toList]; exact h1)
  rw [h.total] at h7
  refine ⟨by omega, ?_, ?_, ?_, ?_, ?_, ?_⟩ <;> omega

/-! ### 結論 -/

/-- 描く側 (`Painter`・`TextEngine`) がすること。 -/
inductive Act where
  | push (r : Rect)
  | pop
  /-- 範囲 `r` が見えていれば、図形をまとめて描く。`parts` は、範囲から出ていてもよい。 -/
  | draw (kind : Nat) (texture : Int) (r : Rect) (parts : List (Rect × UInt64))

def act (s : State) : Act → Option State
  | .push r => some (s.pushClip r)
  | .pop => s.popClip
  | .draw kind texture r parts =>
    if s.visible r then (s.openBatch kind texture r).bind fun o => o.2.puts o.1 parts else some s

def run (s : State) : List Act → Option State
  | [] => some s
  | a :: rest => (act s a).bind fun s => run s rest

/-- `pushClip` より多く `popClip` を呼ばないこと。 -/
def Balanced : Nat → List Act → Prop
  | _, [] => True
  | n, .push _ :: rest => Balanced (n + 1) rest
  | n, .pop :: rest => 0 < n ∧ Balanced (n - 1) rest
  | n, .draw .. :: rest => Balanced n rest

theorem run_ok (acts : List Act) {s : State} (h : Ok s) (hb : Balanced s.stack.length acts) :
    ∃ t, run s acts = some t ∧ Ok t ∧ t.lim = s.lim ∧ t.width = s.width ∧ t.height = s.height ∧ t.room = s.room := by
  induction acts generalizing s with
  | nil => exact ⟨s, rfl, h, rfl, rfl, rfl, rfl⟩
  | cons a rest ih =>
    have next : ∀ t, act s a = some t → Ok t → Balanced t.stack.length rest → t.lim = s.lim → t.width = s.width → t.height = s.height → t.room = s.room →
        ∃ u, run s (a :: rest) = some u ∧ Ok u ∧ u.lim = s.lim ∧ u.width = s.width ∧ u.height = s.height ∧ u.room = s.room := by
      intro t e i b e1 e2 e3 e4
      obtain ⟨u, e', i', f1, f2, f3, f4⟩ := ih i b
      exact ⟨u, by simp only [run, e, Option.bind_some, e'], i', f1.trans e1, f2.trans e2, f3.trans e3, f4.trans e4⟩
    cases a with
    | push r => exact next _ rfl (pushClip_ok h r) hb rfl rfl rfl rfl
    | pop =>
      obtain ⟨t, e, i, s1, l1, w1, h1, r1⟩ := popClip_ok h (by intro e; rw [e] at hb; exact absurd hb.1 (Nat.lt_irrefl 0))
      exact next t e i (by rw [s1, List.length_tail]; exact hb.2) l1 w1 h1 r1
    | draw kind texture r parts =>
      by_cases hv : s.visible r = true
      · have ho : Open s.clip := by
          simp only [visible, Bool.and_eq_true, decide_eq_true_eq] at hv
          exact ⟨hv.1.1.1.1.1, hv.1.1.1.1.2⟩
        obtain ⟨b, t, e, i, m, hb'⟩ := openBatch_ok h ho kind texture r
        obtain ⟨u, e2, i2, m2⟩ := puts_ok i hb' parts
        have m := m.trans m2
        exact next u (by simp only [act, hv, ite_true, e, Option.bind_some, e2]) i2 (by rw [m.stack]; exact hb) m.lim m.width m.height m.room
      · exact next s (by simp only [act, hv]; rfl) h hb rfl rfl rfl rfl

/-- **何をどう描こうとしても: 配列の外に触らない。図形と描画命令の数、塗る量は上限まで。描画命令が使う図形の範囲は、送った図形の中。
切り抜く矩形は、画面の中の空でない矩形。** 前のフレームで何を描いていても (`s`) 同じ。 -/
theorem paint_ok (s : State) (w h : Nat) (acts : List Act) (hb : Balanced 0 acts) :
    ∃ t rows out, run (s.begin w h) acts = some t ∧ t.finish = some (rows, out) ∧ out.size = t.shapes.size ∧
      t.shapes.size ≤ s.lim.shapes ∧ rows.length ≤ s.lim.draws ∧
      t.covered ≤ s.lim.cover * max (max 1 w * max 1 h) minSurface * 16 + 16 * (max 1 w * max 1 h) ∧
      ∀ r ∈ rows, r.first + r.count ≤ t.shapes.size ∧ 0 ≤ r.x ∧ 0 ≤ r.y ∧ 0 < r.w ∧ 0 < r.h ∧ r.x + r.w ≤ (max 1 w : Nat) ∧ r.y + r.h ≤ (max 1 h : Nat) := by
  obtain ⟨t, e, i, l, w', h', r'⟩ := run_ok acts (begin_ok s w h) hb
  obtain ⟨rows, out, e2, s2, n2, f⟩ := finish_ok i
  have hc := i.covered
  rw [w', h'] at f
  rw [w', h', r'] at hc
  exact ⟨t, rows, out, e, e2, s2, by have := i.shapes; rw [l] at this; exact this, by rw [n2]; have := i.draws; rw [l] at this; exact this, hc, f⟩

end Solfege.Scene
