import Solfege.Glyphs
/-!
# 字形の絵の置き場が、どんな使い方でも守られること

いちばん下の `history_ok` が結論。
-/
namespace Solfege.Glyphs
open Solfege

/-- 板 pages 枚の中に収まっている絵か、絵のない印。 -/
def Good (pages : Nat) : Cell → Prop
  | .pic p x y w h _ => p < pages ∧ x + w ≤ side ∧ y + h ≤ side
  | _ => True

theorem Good.mono {n m : Nat} (h : n ≤ m) {c : Cell} (hc : Good n c) : Good m c := by
  cases c <;> simp only [Good] at *
  omega

/-! ### 番号で引く表 -/

structure RowsOk (pages : Nat) (r : Rows) : Prop where
  size : r.size = slots
  row  : ∀ (f : Nat) (row : Array Cell), r[f]? = some row → row.size ≤ maxGlyphs ∧ ∀ (g : Nat) (c : Cell), row[g]? = some c → Good pages c

theorem RowsOk.mono {n m : Nat} (h : n ≤ m) {r : Rows} (hr : RowsOk n r) : RowsOk m r :=
  ⟨hr.size, fun f row e => ⟨(hr.row f row e).1, fun g c e' => ((hr.row f row e).2 g c e').mono h⟩⟩

theorem rows_new (n : Nat) : RowsOk n (Array.replicate slots #[]) := by
  refine ⟨by simp, fun f row e => ?_⟩
  simp only [Array.getElem?_replicate] at e
  split at e
  · cases e; exact ⟨by simp, fun g c e => by simp at e⟩
  · cases e

theorem look_new (f g : Nat) (hf : f < slots) : look (Array.replicate slots #[]) f g = some .unknown := by
  simp [look, hf]

theorem look_ok {n : Nat} {r : Rows} (hr : RowsOk n r) {f : Nat} (hf : f < slots) (g : Nat) : ∃ c, look r f g = some c ∧ Good n c := by
  have hf : f < r.size := hr.size ▸ hf
  simp only [look, Array.getElem?_eq_getElem hf, Option.bind_eq_bind, Option.bind_some]
  refine ⟨_, rfl, ?_⟩
  cases e : r[f][g]? with
  | none => trivial
  | some c => exact (hr.row f _ (Array.getElem?_eq_getElem hf)).2 g c e

theorem grown_ok {g : Nat} (hg : g < maxGlyphs) : g < grown g ∧ grown g ≤ maxGlyphs := by
  unfold grown
  split
  · simp only [maxGlyphs]; omega
  · rename_i h0
    have h1 := Nat.lt_log2_self (n := g)
    have h2 : Nat.log2 g < 16 := (Nat.log2_lt h0).2 hg
    have h3 : 2 ^ (Nat.log2 g + 1) ≤ 2 ^ 16 := Nat.pow_le_pow_right (by decide) (by omega)
    generalize 2 ^ (Nat.log2 g + 1) = p at *
    simp only [maxGlyphs] at *; omega

theorem widen_ok (row : Array Cell) {g : Nat} (hg : g < maxGlyphs) (hs : row.size ≤ maxGlyphs) :
    g < (widen row g).size ∧ (widen row g).size ≤ maxGlyphs ∧
      (∀ (i : Nat) (c : Cell), (widen row g)[i]? = some c → row[i]? = some c ∨ c = Cell.unknown) ∧
      ∀ i : Nat, (widen row g)[i]?.getD Cell.unknown = row[i]?.getD Cell.unknown := by
  obtain ⟨g1, g2⟩ := grown_ok hg
  unfold widen
  split
  · refine ⟨by simp; omega, by simp; omega, fun i c e => ?_, fun i => ?_⟩
    · rw [Array.getElem?_append] at e
      split at e
      · exact .inl e
      · rw [Array.getElem?_replicate] at e
        split at e
        · cases e; exact .inr rfl
        · cases e
    · rw [Array.getElem?_append]
      split
      · rfl
      · rename_i hi
        rw [Array.getElem?_replicate, Array.getElem?_eq_none (xs := row) (by omega)]
        split <;> rfl
  · exact ⟨by omega, hs, fun i c e => .inl e, fun _ => rfl⟩

theorem write_ok {n : Nat} {r : Rows} (hr : RowsOk n r) {f g : Nat} (hf : f < slots) (hg : g < maxGlyphs) {c : Cell} (hc : Good n c) :
    ∃ r', write r f g c = some r' ∧ RowsOk n r' ∧
      ∀ f' g', f' < slots → look r' f' g' = if f' = f ∧ g' = g then some c else look r f' g' := by
  have hf' : f < r.size := hr.size ▸ hf
  obtain ⟨h1, h2⟩ := hr.row f _ (Array.getElem?_eq_getElem hf')
  obtain ⟨w1, w2, w3, w4⟩ := widen_ok r[f] hg h1
  simp only [write, Array.getElem?_eq_getElem hf', Option.bind_eq_bind, Option.bind_some]
  rw [dite_eq_left ⟨hf', w1⟩]
  refine ⟨_, rfl, ⟨by simp [hr.size], fun f' row e => ?_⟩, fun f' g' hf2 => ?_⟩
  · rw [Array.getElem?_set] at e
    split at e
    · cases e
      refine ⟨by simpa using w2, fun i d e => ?_⟩
      rw [Array.getElem?_set] at e
      split at e
      · cases e; exact hc
      · rcases w3 i d e with e | rfl
        · exact h2 i d e
        · trivial
    · exact hr.row f' row e
  · have hf2' : f' < r.size := hr.size ▸ hf2
    simp only [look, Array.getElem?_set]
    by_cases h : f = f'
    · subst h
      simp only [ite_true, Option.bind_eq_bind, Option.bind_some, Array.getElem?_set, true_and, Array.getElem?_eq_getElem hf']
      by_cases h' : g = g'
      · subst h'; simp
      · rw [ite_eq_right h', ite_eq_right (fun e => h' e.symm), w4]
    · rw [ite_eq_right h, ite_eq_right (fun e => h e.1.symm)]

theorem forget_ok {n : Nat} {r : Rows} (hr : RowsOk n r) (p : Nat) :
    RowsOk n (forget r p) ∧ ∀ f g, look (forget r p) f g = some .pending ↔ look r f g = some .pending := by
  refine ⟨⟨by simp [forget, hr.size], fun f row e => ?_⟩, fun f g => ?_⟩
  · simp only [forget, Array.getElem?_map, Option.map_eq_some_iff] at e
    obtain ⟨row', e, rfl⟩ := e
    obtain ⟨h1, h2⟩ := hr.row f row' e
    refine ⟨by simpa using h1, fun g c e' => ?_⟩
    simp only [Array.getElem?_map, Option.map_eq_some_iff] at e'
    obtain ⟨c', e', rfl⟩ := e'
    split
    · trivial
    · exact h2 g c' e'
  · simp only [look, forget, Array.getElem?_map]
    cases r[f]? with
    | none => simp
    | some row =>
      simp only [Option.map_some, Option.bind_eq_bind, Option.bind_some, Array.getElem?_map]
      cases row[g]? with
      | none => simp
      | some c => cases c <;> simp [Cell.onPage] <;> split <;> simp

theorem sum_le (l : List (Array Cell)) (m : Nat) (h : ∀ row ∈ l, row.size ≤ m) : (l.map Array.size).sum ≤ l.length * m := by
  induction l with
  | nil => simp
  | cons a l ih =>
    have h1 := h a (List.mem_cons_self ..)
    have h2 := ih fun row hr => h row (List.mem_cons_of_mem _ hr)
    simp only [List.map_cons, List.sum_cons, List.length_cons, Nat.add_mul, Nat.one_mul]; omega

theorem capacity_le {n : Nat} {r : Rows} (hr : RowsOk n r) : capacity r ≤ slots * maxGlyphs := by
  have := sum_le r.toList maxGlyphs fun row h => by
    obtain ⟨i, hi, e⟩ := List.mem_iff_getElem.1 h
    exact (hr.row i row (by rw [← Array.getElem?_toList, List.getElem?_eq_getElem hi, e])).1
  simpa [capacity, hr.size] using this

/-! ### いつでも成り立っていること -/

/-- 1 枚の板で場所を探す手間の上限 -/
@[irreducible] def pageMax : Nat := side * side / 16
/-- 板を 1 枚空にする手間の上限 -/
@[irreducible] def wipeMax : Nat := wipeWork + (2 ^ cellBits + slots * maxGlyphs) / 4
/-- 絵を 1 つ置く手間の上限。板 16 枚を探し、1 枚を空にする。 -/
@[irreducible] def putMax : Nat := maxPages * pageMax + wipeMax

/-- 板と表について、いつでも成り立っていること。 -/
structure Frame (t : Store) : Prop where
  packers  : t.packers.size = maxPages
  packer   : ∀ (p : Nat) s, t.packers[p]? = some s → Skyline.Ok (side - 1) s
  used     : t.used.size = maxPages
  pages    : t.pages ≤ maxPages
  coverage : t.coverage.Ok (Good t.pages) cellBits
  rows     : RowsOk t.pages t.distance

/-- 頼んである字について、いつでも成り立っていること。 -/
structure Wants (t : Store) : Prop where
  wanted   : ∀ f g, f < slots → (look t.distance f g = some .pending ↔ (f, g) ∈ t.wanted)
  nodup    : t.wanted.Nodup
  inFlight : t.inFlight = t.wanted.length
  flight   : t.inFlight ≤ maxInFlight
  jobs     : t.jobs ≤ t.clears * maxInFlight + t.inFlight

/-- 絵を置くときに変わらないもの。 -/
structure Same (t t' : Store) : Prop where
  drawn    : t'.drawn = t.drawn
  wanted   : t'.wanted = t.wanted
  inFlight : t'.inFlight = t.inFlight
  jobs     : t'.jobs = t.jobs
  clears   : t'.clears = t.clears
  pending  : ∀ f g, look t'.distance f g = some .pending ↔ look t.distance f g = some .pending
  pages    : t.pages ≤ t'.pages
  work     : t.work ≤ t'.work

theorem Same.rfl {t : Store} : Same t t :=
  ⟨Eq.refl _, Eq.refl _, Eq.refl _, Eq.refl _, Eq.refl _, fun _ _ => Iff.rfl, Nat.le_refl _, Nat.le_refl _⟩

theorem Same.trans {a b c : Store} (h : Same a b) (g : Same b c) : Same a c :=
  ⟨g.drawn.trans h.drawn, g.wanted.trans h.wanted, g.inFlight.trans h.inFlight, g.jobs.trans h.jobs, g.clears.trans h.clears,
    fun f x => (g.pending f x).trans (h.pending f x), Nat.le_trans h.pages g.pages, Nat.le_trans h.work g.work⟩

theorem Wants.same {t t' : Store} (h : Wants t) (s : Same t t') : Wants t' :=
  ⟨fun f g hf => by rw [s.pending, s.wanted]; exact h.wanted f g hf, by rw [s.wanted]; exact h.nodup,
    by rw [s.wanted, s.inFlight]; exact h.inFlight, by rw [s.inFlight]; exact h.flight, by rw [s.jobs, s.clears, s.inFlight]; exact h.jobs⟩

theorem cache_mono {n m : Nat} (h : n ≤ m) {c : Cache Cell} (hc : c.Ok (Good n) cellBits) : c.Ok (Good m) cellBits :=
  ⟨hc.keys, hc.values, hc.shift, hc.most, hc.count, hc.half, fun v hv => (hc.good v hv).mono h⟩

theorem new_frame : Frame Store.new where
  packers  := by simp [Store.new]
  packer   := by
    intro p s e
    simp only [Store.new, Array.getElem?_replicate] at e
    split at e
    · cases e; exact Skyline.empty_ok (by decide)
    · cases e
  used     := by simp [Store.new]
  pages    := by simp [Store.new]
  coverage := Cache.blank_ok _ (by decide) (by decide)
  rows     := rows_new _

theorem new_wants : Wants Store.new where
  wanted   := by
    intro f g hf
    have : Store.new.distance = Array.replicate slots #[] := rfl
    rw [this, look_new f g hf]
    simp [Store.new]
  nodup    := List.nodup_nil
  inFlight := rfl
  flight   := Nat.zero_le _
  jobs     := Nat.zero_le _

theorem mark_ok {t : Store} (h : Frame t) {p : Nat} (hp : p < maxPages) :
    ∃ t', t.mark p = some t' ∧ Frame t' ∧ Same t t' ∧ t'.pages = t.pages ∧ t'.work = t.work := by
  have hp' : p < t.used.size := h.used ▸ hp
  unfold Store.mark
  rw [dite_eq_left hp']
  exact ⟨_, rfl, ⟨h.packers, h.packer, by simp [h.used], h.pages, h.coverage, h.rows⟩,
    ⟨rfl, rfl, rfl, rfl, rfl, fun _ _ => Iff.rfl, Nat.le_refl _, Nat.le_refl _⟩, rfl, rfl⟩

theorem touch_ok {t : Store} (h : Frame t) {c : Cell} (hc : Good t.pages c) :
    ∃ t', t.touch c = some t' ∧ Frame t' ∧ Same t t' ∧ t'.pages = t.pages ∧ t'.work = t.work := by
  cases c with
  | pic p x y w g s =>
    simp only [Store.touch]
    split
    · exact mark_ok h (Nat.lt_of_lt_of_le hc.1 h.pages)
    · exact ⟨t, rfl, h, Same.rfl, rfl, rfl⟩
  | _ => exact ⟨t, rfl, h, Same.rfl, rfl, rfl⟩

theorem oldest_ok (used : Array Nat) (k best : Nat) (hb : best < used.size) (hk : k < used.size) :
    ∃ p, Store.oldest used k best = some p ∧ p < used.size := by
  induction k generalizing best with
  | zero => exact ⟨best, rfl, hb⟩
  | succ k ih =>
    have hi : used.size - (k + 1) < used.size := by omega
    simp only [Store.oldest, Array.getElem?_eq_getElem hi, Array.getElem?_eq_getElem hb, Option.bind_eq_bind, Option.bind_some]
    split
    · exact ih _ hi (by omega)
    · exact ih _ hb (by omega)

theorem wipe_le {n : Nat} {r : Rows} (hr : RowsOk n r) {shift : Nat} (hs : shift ≤ cellBits) :
    wipeWork + (2 ^ shift + capacity r) / 4 ≤ wipeMax := by
  have c1 := capacity_le hr
  have c2 : 2 ^ shift ≤ 2 ^ cellBits := Nat.pow_le_pow_right (by decide) hs
  unfold wipeMax
  exact Nat.add_le_add_left (Nat.div_le_div_right (Nat.add_le_add c2 c1)) _

theorem freePage_ok {t : Store} (h : Frame t) :
    ∃ p t', t.freePage = some (p, t') ∧ Frame t' ∧ Same t t' ∧ (∀ q, p = some q → q < t'.pages) ∧ t'.work ≤ t.work + wipeMax := by
  unfold Store.freePage
  by_cases hn : t.pages < maxPages
  · rw [ite_eq_left hn]
    have hle : t.pages ≤ t.pages + 1 := Nat.le_succ _
    exact ⟨_, _, rfl, ⟨h.packers, h.packer, h.used, hn, cache_mono hle h.coverage, h.rows.mono hle⟩,
      ⟨rfl, rfl, rfl, rfl, rfl, fun _ _ => Iff.rfl, hle, Nat.le_refl _⟩, fun q e => (by cases e; exact Nat.lt_succ_self _), Nat.le_add_right _ _⟩
  · rw [ite_eq_right hn]
    have hu := h.used
    obtain ⟨p, e, hp⟩ := oldest_ok t.used (t.used.size - 1) 0 (by rw [hu]; decide) (by rw [hu]; decide)
    have hp' : p < t.packers.size := by rw [h.packers, ← hu]; exact hp
    obtain ⟨cov, e2, o2, s2, _⟩ := Cache.retain_ok h.coverage fun c => !c.onPage p
    simp only [e, Array.getElem?_eq_getElem hp, Option.bind_eq_bind, Option.bind_some]
    by_cases hl : t.used[p] ≥ t.paint
    · rw [ite_eq_left hl]
      exact ⟨_, _, rfl, h, Same.rfl, fun q e => (by cases e), Nat.le_add_right _ _⟩
    · rw [ite_eq_right hl, dite_eq_left hp', e2]
      obtain ⟨f1, f2⟩ := forget_ok h.rows p
      have hw := wipe_le f1 o2.shift
      refine ⟨_, _, rfl, ⟨by simp [h.packers], ?_, h.used, h.pages, o2, f1⟩, ⟨rfl, rfl, rfl, rfl, rfl, f2, Nat.le_refl _, ?_⟩, ?_, ?_⟩
      · intro q s e
        simp only [Array.getElem?_set] at e
        split at e
        · cases e; exact Skyline.empty_ok (by decide)
        · exact h.packer q s e
      · exact Nat.le_trans (Nat.le_add_right _ _) (Nat.le_add_right _ _)
      · intro q e; cases e
        have := h.pages
        simp only; rw [h.packers] at hp'; omega
      · simp only [Nat.add_assoc]; exact Nat.add_le_add_left hw _

theorem placeOn_ok {t : Store} (h : Frame t) {p w g : Nat} (hp : p < maxPages) (hw : 0 < w) (hw' : w < side) (charge : Bool) :
    ∃ r t', t.placeOn p w g charge = some (r, t') ∧ Frame t' ∧ Same t t' ∧ t'.pages = t.pages ∧ t'.work ≤ t.work + pageMax ∧
      (charge = false → t'.work = t.work) ∧ ∀ x y, r = some (x, y) → x + w ≤ side - 1 ∧ y + g ≤ side - 1 := by
  have hp' : p < t.packers.size := h.packers ▸ hp
  have hs := h.packer p _ (Array.getElem?_eq_getElem hp')
  obtain ⟨k1, _, k3, _, k5⟩ := Skyline.place_ok (h := g) hs hw
  simp only [Store.placeOn, Array.getElem?_eq_getElem hp', Option.bind_eq_bind, Option.bind_some]
  rw [dite_eq_left hp']
  generalize Skyline.place (side - 1) t.packers[p] w g = r at *
  have k3 : r.2.2 / 16 ≤ pageMax := by
    unfold pageMax
    exact Nat.div_le_div_right (Nat.le_trans k3 (Nat.mul_le_mul (Nat.sub_le _ _) (Nat.le_of_lt hw')))
  refine ⟨_, _, rfl, ⟨by simp [h.packers], ?_, h.used, h.pages, h.coverage, h.rows⟩,
    ⟨rfl, rfl, rfl, rfl, rfl, fun _ _ => Iff.rfl, Nat.le_refl _, ?_⟩, rfl, ?_, ?_, fun x y e => ⟨(k5 x y e).1, (k5 x y e).2.1⟩⟩
  · intro q s e
    simp only [Array.getElem?_set] at e
    split at e
    · cases e; exact k1
    · exact h.packer q s e
  · cases charge
    · exact Nat.le_refl _
    · exact Nat.le_add_right _ _
  · cases charge
    · exact Nat.le_add_right _ _
    · exact Nat.add_le_add_left k3 _
  · intro hc; rw [hc]; rfl

theorem seek_ok {t : Store} (h : Frame t) {w g : Nat} (hw : 0 < w) (hw' : w < side) (k p : Nat) (hk : p + k ≤ t.pages) :
    ∃ r t', t.seek w g k p = some (r, t') ∧ Frame t' ∧ Same t t' ∧ t'.work ≤ t.work + k * pageMax ∧
      ∀ q x y, r = some (q, x, y) → q < t'.pages ∧ x + w ≤ side - 1 ∧ y + g ≤ side - 1 := by
  induction k generalizing t p with
  | zero => exact ⟨_, _, rfl, h, Same.rfl, Nat.le_add_right _ _, fun q x y e => by cases e⟩
  | succ k ih =>
    obtain ⟨r, t1, e1, i1, s1, n1, w1, _, b1⟩ := placeOn_ok h (g := g) (p := p) (by have := h.pages; omega) hw hw' true
    simp only [Store.seek, e1, Option.bind_eq_bind, Option.bind_some, Nat.add_mul, Nat.one_mul]
    cases r with
    | some at' =>
      obtain ⟨x, y⟩ := at'
      refine ⟨_, _, rfl, i1, s1, ?_, fun q x' y' e => ?_⟩
      · exact Nat.le_trans w1 (Nat.add_le_add_left (Nat.le_add_left _ _) _)
      · cases e; exact ⟨by omega, b1 _ _ rfl⟩
    | none =>
      obtain ⟨r, t2, e2, i2, s2, w2, b2⟩ := ih i1 (p + 1) (by omega)
      refine ⟨r, t2, e2, i2, s1.trans s2, ?_, b2⟩
      omega

theorem room_ok {t : Store} (h : Frame t) {w g : Nat} (hw : 0 < w) :
    ∃ r t', t.room w g = some (r, t') ∧ Frame t' ∧ Same t t' ∧ t'.work ≤ t.work + putMax ∧
      ∀ q x y, r = some (q, x, y) → q < t'.pages ∧ x + w ≤ side - 1 ∧ y + g ≤ side - 1 := by
  unfold Store.room
  by_cases hs : w < side ∧ g < side
  · rw [ite_eq_left hs]
    obtain ⟨r, t1, e1, i1, s1, w1, b1⟩ := seek_ok h (g := g) hw hs.1 t.pages 0 (by omega)
    have hw1 : t.pages * pageMax ≤ maxPages * pageMax := Nat.mul_le_mul_right _ h.pages
    have hpm : putMax = maxPages * pageMax + wipeMax := by unfold putMax; rfl
    simp only [e1, Option.bind_eq_bind, Option.bind_some]
    cases r with
    | some at' => exact ⟨_, _, rfl, i1, s1, by omega, b1⟩
    | none =>
      obtain ⟨p, t2, e2, i2, s2, b2, w2⟩ := freePage_ok i1
      simp only [e2, Option.bind_some]
      cases p with
      | none => exact ⟨_, _, rfl, i2, s1.trans s2, by omega, fun q x y e => by cases e⟩
      | some p =>
        have hp := b2 p rfl
        obtain ⟨r, t3, e3, i3, s3, n3, _, w3, b3⟩ := placeOn_ok i2 (g := g) (p := p) (by have := i2.pages; omega) hw hs.1 false
        have w3 := w3 rfl
        simp only [e3, Option.bind_some]
        refine ⟨_, _, rfl, i3, (s1.trans s2).trans s3, by omega, fun q x y e => ?_⟩
        cases r with
        | none => cases e
        | some at' =>
          cases e
          exact ⟨by omega, b3 _ _ rfl⟩
  · rw [ite_eq_right hs]
    exact ⟨_, _, rfl, h, Same.rfl, Nat.le_add_right _ _, fun q x y e => by cases e⟩

/-- 板の中に収まる絵の、最後の 1 バイトも板の中にある。 -/
theorem copyEnd_le {x y : Nat} {i : Image} (hx : x + i.w ≤ side - 1) (hy : y + i.h ≤ side - 1) : Store.copyEnd x y i ≤ side * side := by
  simp only [Store.copyEnd, side] at *; omega

/-- **絵を写す先は、必ず板の中。** -/
theorem put_ok {t : Store} (h : Frame t) (i : Image) (sdf : Bool) :
    ∃ c t', t.put i sdf = some (c, t') ∧ Frame t' ∧ Same t t' ∧ t'.work ≤ t.work + putMax ∧ Good t'.pages c ∧
      (c = .absent ∨ ∃ p x y, c = .pic p x y i.w i.h sdf) := by
  obtain ⟨r, t1, e1, i1, s1, w1, b1⟩ := room_ok h (w := i.w + 1) (g := i.h + 1) (Nat.succ_pos _)
  simp only [Store.put, e1, Option.bind_eq_bind, Option.bind_some]
  cases r with
  | none => exact ⟨_, _, rfl, i1, s1, w1, trivial, .inl rfl⟩
  | some at' =>
    obtain ⟨p, x, y⟩ := at'
    obtain ⟨b1, b2, b3⟩ := b1 p x y rfl
    have hx : x + 1 + i.w ≤ side - 1 := by omega
    have hy : y + 1 + i.h ≤ side - 1 := by omega
    have gc : Good t1.pages (.pic p (x + 1) (y + 1) i.w i.h sdf) := ⟨b1, by omega, by omega⟩
    obtain ⟨t2, e2, i2, s2, n2, w2⟩ := touch_ok i1 gc
    simp only
    rw [ite_eq_left ⟨b1, copyEnd_le hx hy⟩, e2]
    exact ⟨_, _, rfl, i2, s1.trans s2, by rw [w2]; exact w1, by rw [n2]; exact gc, .inr ⟨_, _, _, rfl⟩⟩

/-! ### 1 つの字 -/

/-- `flat` が 1 度に足す手間の上限。A は絵の画素の数の上限。 -/
def over (A : Nat) : Nat := imageWork + A / 64 + putMax

/-- 1 回の描画の間、いつでも成り立っていること。 -/
structure Busy (A : Nat) (t : Store) : Prop where
  work  : t.work ≤ maxWork + over A
  /-- 描いた数は、手間より多くない。 -/
  drawn : t.drawn * imageWork ≤ t.work
  most  : t.drawn ≤ 1024

theorem Busy.same {A : Nat} {t t' : Store} (h : Busy A t) (s : Same t t') (hw : t'.work = t.work) : Busy A t' :=
  ⟨by rw [hw]; exact h.work, by rw [hw, s.drawn]; exact h.drawn, by rw [s.drawn]; exact h.most⟩

theorem remember_ok {t : Store} (h : Frame t) (a : Store.Ask) {c : Cell} (hc : Good t.pages c) :
    ∃ t', t.remember a c = some (c, t') ∧ Frame t' ∧ Same t t' ∧ t'.pages = t.pages ∧ t'.work = t.work := by
  obtain ⟨cov, e, o, _⟩ := Cache.put_ok h.coverage a.key hc
  simp only [Store.remember, e, Option.bind_eq_bind, Option.bind_some]
  exact ⟨_, rfl, ⟨h.packers, h.packer, h.used, h.pages, o, h.rows⟩,
    ⟨rfl, rfl, rfl, rfl, rfl, fun _ _ => Iff.rfl, Nat.le_refl _, Nat.le_refl _⟩, rfl, rfl⟩

theorem charge_ok {A : Nat} {t : Store} (h : Frame t) (b : Busy A t) {i : Image} (hi : i.w * i.h ≤ A) (hw : t.work < maxWork) :
    Frame (t.charge i) ∧ ∀ t' : Store, Same (t.charge i) t' → t'.work ≤ (t.charge i).work + putMax → Busy A t' := by
  refine ⟨⟨h.packers, h.packer, h.used, h.pages, h.coverage, h.rows⟩, fun t' s hw' => ?_⟩
  -- 描く前の手間は上限より少なく、1 つ描くと imageWork 以上増える
  have hA : i.w * i.h / 64 ≤ A / 64 := Nat.div_le_div_right hi
  have wc : (t.charge i).work = t.work + imageWork + i.w * i.h / 64 := rfl
  have dc : t'.drawn = t.drawn + 1 := s.drawn
  have b1 := b.drawn
  have := s.work
  rw [wc] at hw' this
  generalize i.w * i.h / 64 = area at *
  refine ⟨by unfold over; omega, ?_, ?_⟩ <;> rw [dc]
  · rw [Nat.add_mul, Nat.one_mul]
    exact Nat.le_trans (Nat.add_le_add_right b1 _) (Nat.le_trans (Nat.le_add_right _ _) this)
  · simp only [imageWork, maxWork] at *; omega

/-- 距離の絵の表の印と、頼んである字は変わらない。 -/
structure Kept (t t' : Store) : Prop where
  wants : Wants t → Wants t'
  pending : ∀ f g, look t'.distance f g = some .pending ↔ look t.distance f g = some .pending

theorem Same.kept {t t' : Store} (s : Same t t') : Kept t t' := ⟨fun h => h.same s, s.pending⟩

theorem flat_ok {A : Nat} {t : Store} (h : Frame t) (b : Busy A t) (a : Store.Ask) {i : Image} (hi : i.w * i.h ≤ A) (hinted : Bool) :
    ∃ c t', t.flat a i hinted = some (c, t') ∧ Frame t' ∧ Busy A t' ∧ Good t'.pages c ∧ Kept t t' := by
  obtain ⟨r, e, hr⟩ := Cache.get_ok h.coverage a.key
  simp only [Store.flat, e, Option.bind_eq_bind, Option.bind_some]
  cases r with
  | some c =>
    obtain ⟨t1, e1, i1, s1, n1, w1⟩ := touch_ok h (hr c rfl)
    simp only [e1, Option.bind_some]
    exact ⟨_, _, rfl, i1, b.same s1 w1, by rw [n1]; exact hr c rfl, s1.kept⟩
  | none =>
    simp only
    by_cases hw : t.work ≥ maxWork
    · rw [ite_eq_left hw]
      exact ⟨_, _, rfl, ⟨h.packers, h.packer, h.used, h.pages, h.coverage, h.rows⟩, ⟨b.work, b.drawn, b.most⟩, trivial,
        fun w => ⟨w.wanted, w.nodup, w.inFlight, w.flight, w.jobs⟩, fun _ _ => Iff.rfl⟩
    · rw [ite_eq_right hw]
      obtain ⟨ic, busy⟩ := charge_ok h b hi (Nat.lt_of_not_ge hw)
      have kc : Kept t (t.charge i) := ⟨fun w => ⟨w.wanted, w.nodup, w.inFlight, w.flight, w.jobs⟩, fun _ _ => Iff.rfl⟩
      have chain : ∀ {t' : Store}, Same (t.charge i) t' → Kept t t' := fun s =>
        ⟨fun w => (kc.wants w).same s, fun f g => (s.pending f g).trans (kc.pending f g)⟩
      by_cases hz : i.w = 0 ∨ i.h = 0
      · rw [ite_eq_left hz]
        obtain ⟨t1, e1, i1, s1, n1, w1⟩ := remember_ok ic a (c := .blank) trivial
        exact ⟨_, _, e1, i1, busy t1 s1 (by rw [w1]; exact Nat.le_add_right _ _), trivial, chain s1⟩
      · rw [ite_eq_right hz]
        obtain ⟨c, t1, e1, i1, s1, w1, g1, _⟩ := put_ok ic i false
        simp only [e1, Option.bind_some]
        have b1 := busy t1 s1 w1
        have k1 := chain s1
        by_cases hc : c = .absent
        · rw [ite_eq_left hc]
          cases hinted
          · exact ⟨_, _, rfl, i1, b1, trivial, k1⟩
          · exact ⟨_, _, rfl, ⟨i1.packers, i1.packer, i1.used, i1.pages, i1.coverage, i1.rows⟩, ⟨b1.work, b1.drawn, b1.most⟩, trivial,
              fun w => have w := k1.wants w; ⟨w.wanted, w.nodup, w.inFlight, w.flight, w.jobs⟩, k1.pending⟩
        · rw [ite_eq_right hc]
          obtain ⟨t2, e2, i2, s2, n2, w2⟩ := remember_ok i1 a g1
          exact ⟨_, _, e2, i2, b1.same s2 w2, by rw [n2]; exact g1, chain (s1.trans s2)⟩

theorem request_ok {A : Nat} {t : Store} (h : Frame t) (hw : Wants t) (b : Busy A t) {a : Store.Ask} (hf : a.font < slots) (hg : a.glyph < maxGlyphs)
    {d : Cell} (hd : d = .unknown → look t.distance a.font a.glyph ≠ some .pending) (c : Cell) (accept : Bool) :
    ∃ t', t.request a d c accept = some t' ∧ Frame t' ∧ Wants t' ∧ Busy A t' ∧ t'.pages = t.pages := by
  unfold Store.request
  by_cases h1 : d = .unknown
  · rw [ite_eq_left h1]
    have hd := hd h1
    by_cases h2 : c = .blank
    · rw [ite_eq_left h2]
      obtain ⟨r, e, o, l⟩ := write_ok h.rows hf hg (c := c) (by rw [h2]; trivial)
      rw [e]
      refine ⟨_, rfl, ⟨h.packers, h.packer, h.used, h.pages, h.coverage, o⟩, ⟨?_, hw.nodup, hw.inFlight, hw.flight, hw.jobs⟩, ⟨b.work, b.drawn, b.most⟩, rfl⟩
      intro f g hf'
      simp only
      rw [l f g hf', ← hw.wanted f g hf']
      split
      · rename_i hh
        rw [hh.1, hh.2, h2]
        simp [hd]
      · rfl
    · rw [ite_eq_right h2]
      by_cases h3 : t.inFlight < maxInFlight ∧ accept
      · rw [ite_eq_left h3]
        obtain ⟨r, e, o, l⟩ := write_ok h.rows hf hg (c := .pending) trivial
        rw [e]
        refine ⟨_, rfl, ⟨h.packers, h.packer, h.used, h.pages, h.coverage, o⟩, ⟨?_, ?_, ?_, h3.1, ?_⟩, ⟨b.work, b.drawn, b.most⟩, rfl⟩
        · intro f g hf'
          simp only
          rw [l f g hf', List.mem_cons, ← hw.wanted f g hf', Prod.mk.injEq]
          split
          · rename_i hh; simp [hh]
          · rename_i hh; simp [hh]
        · exact List.nodup_cons.2 ⟨fun hm => hd ((hw.wanted _ _ hf).2 hm), hw.nodup⟩
        · simp only [List.length_cons]; rw [hw.inFlight]
        · have := hw.jobs; simp only; omega
      · rw [ite_eq_right h3]
        exact ⟨t, rfl, h, hw, b, rfl⟩
  · rw [ite_eq_right h1]
    exact ⟨t, rfl, h, hw, b, rfl⟩

theorem order_ok {A : Nat} {t : Store} (h : Frame t) (hw : Wants t) (b : Busy A t) {a : Store.Ask} (hf : a.font < slots) (hg : a.glyph < maxGlyphs)
    {d : Cell} (hd : d = .unknown → look t.distance a.font a.glyph ≠ some .pending) (c : Cell) (accept : Bool) :
    ∃ t', t.order a d c accept = some t' ∧ Frame t' ∧ Wants t' ∧ Busy A t' ∧ t'.pages = t.pages := by
  obtain ⟨t1, e, i, w, b, n⟩ := request_ok h hw b hf hg hd c accept
  unfold Store.order
  rw [e]
  exact ⟨_, rfl, ⟨i.packers, i.packer, i.used, i.pages, i.coverage, i.rows⟩, ⟨w.wanted, w.nodup, w.inFlight, w.flight, w.jobs⟩,
    ⟨b.work, b.drawn, b.most⟩, n⟩

/-- **どんな字を頼まれても、板の外に書かず、手間も上限に収まる。** -/
theorem cell_ok {A : Nat} {t : Store} (h : Frame t) (hw : Wants t) (b : Busy A t) {a : Store.Ask} (hf : a.font < slots) (hg : a.glyph < maxGlyphs)
    {i : Image} (hi : i.w * i.h ≤ A) (accept : Bool) :
    ∃ c t', t.cell a i accept = some (c, t') ∧ Frame t' ∧ Wants t' ∧ Busy A t' ∧ Good t'.pages c := by
  suffices find_ok : ∀ t : Store, Frame t → Wants t → Busy A t →
      ∃ c t', t.find a i accept = some (c, t') ∧ Frame t' ∧ Wants t' ∧ Busy A t' ∧ Good t'.pages c from
    find_ok { t with waiting := false } ⟨h.packers, h.packer, h.used, h.pages, h.coverage, h.rows⟩
      ⟨hw.wanted, hw.nodup, hw.inFlight, hw.flight, hw.jobs⟩ ⟨b.work, b.drawn, b.most⟩
  clear h hw b t
  intro t h hw b
  simp only [Store.find]
  split
  · obtain ⟨c, t1, e1, i1, b1, g1, k1⟩ := flat_ok h b a hi true
    exact ⟨c, t1, e1, i1, k1.wants hw, b1, g1⟩
  · obtain ⟨d, e, hd⟩ := look_ok h.rows hf a.glyph
    have rest : (∃ c t', (t.flat a i false).bind (fun r => if r.2.waiting = true then some r
        else (r.2.order a d r.1 accept).bind fun t => some (r.1, t)) = some (c, t') ∧ Frame t' ∧ Wants t' ∧ Busy A t' ∧ Good t'.pages c) := by
      obtain ⟨c, t1, e1, i1, b1, g1, k1⟩ := flat_ok h b a hi false
      rw [e1]
      simp only [Option.bind_some]
      split
      · exact ⟨_, _, rfl, i1, k1.wants hw, b1, g1⟩
      · obtain ⟨t2, e2, i2, w2, b2, n2⟩ := order_ok i1 (k1.wants hw) b1 hf hg (d := d) (by
          intro hu
          rw [ne_eq, k1.pending, e, hu]
          simp) c accept
        rw [e2]
        exact ⟨_, _, rfl, i2, w2, b2, by rw [n2]; exact g1⟩
    simp only [e, Option.bind_eq_bind, Option.bind_some]
    split
    · obtain ⟨t1, e1, i1, s1, n1, w1⟩ := touch_ok h hd
      rw [e1]
      exact ⟨_, _, rfl, i1, hw.same s1, b.same s1 w1, by rw [n1]; exact hd⟩
    · exact ⟨_, _, rfl, h, hw, b, trivial⟩
    · exact rest

/-! ### 届いた距離の絵 -/

/-- 1 つ減らした後、その字に新しいものを書けば、印と頼んである字がまた合う。 -/
theorem assign_ok {t t1 : Store} (hw : Wants t) {r : Store.Arrival} (hf : r.font < slots) (hg : r.glyph < maxGlyphs)
    (hm : (r.font, r.glyph) ∈ t.wanted) (i1 : Frame t1) (s1 : Same (t.settle r) t1) {c : Cell} (hc : c ≠ .pending) (gc : Good t1.pages c) :
    ∃ t', t1.assign r.font r.glyph c = some t' ∧ Frame t' ∧ Wants t' ∧ t'.work = t1.work ∧ t'.drawn = t.drawn := by
  obtain ⟨rows, e, o, l⟩ := write_ok i1.rows hf hg gc
  have hlen := List.length_erase_of_mem hm
  have hpos := List.length_pos_of_mem hm
  have ew : t1.wanted = t.wanted.erase (r.font, r.glyph) := s1.wanted
  have ei : t1.inFlight = t.inFlight - 1 := s1.inFlight
  have ej : t1.jobs = t.jobs - 1 := s1.jobs
  have ec : t1.clears = t.clears := s1.clears
  have h1 := hw.inFlight
  have h2 := hw.flight
  have h3 := hw.jobs
  unfold Store.assign
  rw [e]
  refine ⟨_, rfl, ⟨i1.packers, i1.packer, i1.used, i1.pages, i1.coverage, o⟩, ⟨?_, ?_, ?_, ?_, ?_⟩, rfl, s1.drawn⟩
  · intro f g hf'
    simp only
    rw [l f g hf', ew, hw.nodup.mem_erase_iff, ne_eq, Prod.mk.injEq, ← hw.wanted f g hf']
    split
    · rename_i hh; simp [hh, hc]
    · rename_i hh; simp only [hh, not_false_iff, true_and]; exact s1.pending f g
  · simp only; rw [ew]; exact hw.nodup.erase _
  · simp only; rw [ew, ei, hlen, h1]
  · simp only; omega
  · simp only; rw [ec]; omega

theorem receive_ok {t : Store} (h : Frame t) (hw : Wants t) {r : Store.Arrival} (hf : r.font < slots) (hg : r.glyph < maxGlyphs) :
    ∃ t', t.receive r = some t' ∧ Frame t' ∧ Wants t' ∧ t.work ≤ t'.work ∧ t'.work ≤ t.work + putMax ∧ t'.drawn = t.drawn := by
  obtain ⟨d, e, hd⟩ := look_ok h.rows hf r.glyph
  have hj := hw.jobs
  simp only [Store.receive, e, Option.bind_eq_bind, Option.bind_some]
  by_cases h1 : d ≠ .pending
  · rw [ite_eq_left h1]
    exact ⟨_, rfl, ⟨h.packers, h.packer, h.used, h.pages, h.coverage, h.rows⟩, ⟨hw.wanted, hw.nodup, hw.inFlight, hw.flight, by simp only; omega⟩,
      Nat.le_refl _, Nat.le_add_right _ _, rfl⟩
  · rw [ite_eq_right h1]
    have h1 : d = .pending := Classical.not_not.1 h1
    have hm : (r.font, r.glyph) ∈ t.wanted := (hw.wanted _ _ hf).1 (by rw [e, h1])
    have hs : Frame (t.settle r) := ⟨h.packers, h.packer, h.used, h.pages, h.coverage, h.rows⟩
    by_cases h2 : (!r.usable && !Store.tooLarge r.image) = true
    · rw [ite_eq_left h2]
      obtain ⟨t', e2, i2, w2, k2, d2⟩ := assign_ok hw hf hg hm hs Same.rfl (c := .poor) (by simp) trivial
      exact ⟨t', e2, i2, w2, by rw [k2]; exact Nat.le_refl _, by rw [k2]; exact Nat.le_add_right _ _, d2⟩
    · rw [ite_eq_right h2]
      obtain ⟨c, t1, e1, i1, s1, w1, g1, k1⟩ := put_ok hs r.image true
      rw [e1]
      obtain ⟨t', e2, i2, w2, k2, d2⟩ := assign_ok hw hf hg hm i1 s1 (c := if c = .absent then .unknown else c)
        (by rcases k1 with rfl | ⟨p, x, y, rfl⟩ <;> simp) (by split; trivial; exact g1)
      exact ⟨t', e2, i2, w2, by rw [k2]; exact s1.work, by rw [k2]; exact w1, d2⟩

theorem gather_ok (left : Nat) (ready : List Store.Arrival) {t : Store} (h : Frame t) (hw : Wants t)
    (hr : ∀ r ∈ ready, r.font < slots ∧ r.glyph < maxGlyphs) (hd : t.drawn = 0) (hk : t.work ≤ maxWork + putMax) :
    ∃ t', t.gather left ready = some t' ∧ Frame t' ∧ Wants t' ∧ t'.work ≤ maxWork + putMax ∧ t'.drawn = 0 := by
  induction left generalizing t ready with
  | zero => exact ⟨t, rfl, h, hw, hk, hd⟩
  | succ left ih =>
    cases ready with
    | nil => exact ⟨t, rfl, h, hw, hk, hd⟩
    | cons r rest =>
      simp only [Store.gather]
      split
      · rename_i hlt
        obtain ⟨h1, h2⟩ := hr r (List.mem_cons_self ..)
        obtain ⟨t1, e1, i1, w1, _, k1, d1⟩ := receive_ok h hw h1 h2
        rw [e1]
        exact ih rest i1 w1 (fun q hq => hr q (List.mem_cons_of_mem _ hq)) (d1.trans hd) (by omega)
      · exact ⟨t, rfl, h, hw, hk, hd⟩

theorem collect_ok {A : Nat} {t : Store} (h : Frame t) (hw : Wants t) {ready : List Store.Arrival}
    (hr : ∀ r ∈ ready, r.font < slots ∧ r.glyph < maxGlyphs) :
    ∃ better t', t.collect ready = some (better, t') ∧ Frame t' ∧ Wants t' ∧ Busy A t' := by
  obtain ⟨t1, e, i, w, k, d⟩ := gather_ok maxArrivals ready (t := { t with work := 0, drawn := 0 })
    ⟨h.packers, h.packer, h.used, h.pages, h.coverage, h.rows⟩ ⟨hw.wanted, hw.nodup, hw.inFlight, hw.flight, hw.jobs⟩ hr rfl (Nat.zero_le _)
  have b : Busy A t1 := ⟨by unfold over; omega, by rw [d, Nat.zero_mul]; exact Nat.zero_le _, by rw [d]; exact Nat.zero_le _⟩
  simp only [Store.collect, Option.bind_eq_bind, e, Option.bind_some]
  split
  · exact ⟨_, _, rfl, ⟨i.packers, i.packer, i.used, i.pages, i.coverage, i.rows⟩, ⟨w.wanted, w.nodup, w.inFlight, w.flight, w.jobs⟩, ⟨b.work, b.drawn, b.most⟩⟩
  · exact ⟨_, _, rfl, i, w, b⟩

theorem clear_ok {A : Nat} {t : Store} (h : Frame t) (hw : Wants t) (b : Busy A t) : Frame t.clear ∧ Wants t.clear ∧ Busy A t.clear := by
  refine ⟨⟨by simp [Store.clear, h.packers], ?_, h.used, h.pages, Cache.blank_ok _ (by decide) (by decide), rows_new _⟩, ⟨?_, List.nodup_nil, rfl, Nat.zero_le _, ?_⟩,
    ⟨b.work, b.drawn, b.most⟩⟩
  · intro p s e
    simp only [Store.clear, Array.getElem?_mapIdx, Option.map_eq_some_iff] at e
    obtain ⟨s', e, rfl⟩ := e
    split
    · exact Skyline.empty_ok (by decide)
    · exact h.packer p s' e
  · intro f g hf
    have : t.clear.distance = Array.replicate slots #[] := rfl
    rw [this, look_new f g hf]
    simp [Store.clear]
  · have h1 := hw.jobs
    have h2 := hw.flight
    simp only [Store.clear, Nat.add_mul, Nat.one_mul]; omega

/-! ### 結論 -/

/-- 外からできること。 -/
inductive Act where
  /-- 画面を描き始める -/
  | begin
  /-- 前に描いたときの板を、また使う -/
  | use (page : Nat)
  /-- 字を 1 つ描く。`image` は、フォントを扱う側が描いてみた大きさ -/
  | cell (a : Store.Ask) (image : Image) (accept : Bool)
  /-- できあがった距離の絵を受け取る -/
  | collect (ready : List Store.Arrival)
  /-- フォントを読み直した -/
  | clear

def act (t : Store) : Act → Option Store
  | .begin => some t.begin
  | .use p => t.mark p
  | .cell a i accept => (t.cell a i accept).map (·.2)
  | .collect ready => (t.collect ready).map (·.2)
  | .clear => some t.clear

/-- フォントを扱う側との約束: フォントは 257 個、字形の番号は 16 ビット、絵の画素の数は A 以下。 -/
def Fair (A : Nat) : Act → Prop
  | .use p => p < maxPages
  | .cell a i _ => a.font < slots ∧ a.glyph < maxGlyphs ∧ i.w * i.h ≤ A
  | .collect ready => ∀ r ∈ ready, r.font < slots ∧ r.glyph < maxGlyphs
  | _ => True

def run (t : Store) : List Act → Option Store
  | [] => some t
  | a :: rest => (act t a).bind fun t => run t rest

/-- **何をどの順で頼まれても: 板と配列の外に触らない。1 回の描画で描く絵は 1024 個まで、手間は上限と絵 1 つぶんまで。
別のスレッドに頼んである絵は、フォントを読み直した回数 + 1 につき 1024 個まで。覚えておく絵は 262,144 個まで。** -/
theorem history_ok {A : Nat} (acts : List Act) (ha : ∀ a ∈ acts, Fair A a) :
    ∃ t, run Store.new acts = some t ∧ t.pages ≤ maxPages ∧ t.drawn ≤ 1024 ∧ t.work ≤ maxWork + over A ∧
      t.inFlight ≤ maxInFlight ∧ t.jobs ≤ (t.clears + 1) * maxInFlight ∧ t.coverage.n ≤ 2 ^ cellBits ∧ capacity t.distance ≤ slots * maxGlyphs := by
  suffices h : ∀ (t : Store), Frame t → Wants t → Busy A t → ∃ t', run t acts = some t' ∧ Frame t' ∧ Wants t' ∧ Busy A t' by
    obtain ⟨t, e, i, w, b⟩ := h Store.new new_frame new_wants ⟨Nat.zero_le _, by simp [Store.new], Nat.zero_le _⟩
    refine ⟨t, e, i.pages, b.most, b.work, w.flight, ?_, i.coverage.n_le, capacity_le i.rows⟩
    have h1 := w.jobs
    have h2 := w.flight
    rw [Nat.add_mul, Nat.one_mul]; omega
  induction acts with
  | nil => exact fun t h w b => ⟨t, rfl, h, w, b⟩
  | cons a rest ih =>
    intro t h w b
    have ih := ih fun a h => ha a (List.mem_cons_of_mem _ h)
    have hf := ha a (List.mem_cons_self ..)
    have step : ∃ t1, act t a = some t1 ∧ Frame t1 ∧ Wants t1 ∧ Busy A t1 := by
      cases a with
      | begin =>
        exact ⟨_, rfl, ⟨h.packers, h.packer, h.used, h.pages, h.coverage, h.rows⟩, ⟨w.wanted, w.nodup, w.inFlight, w.flight, w.jobs⟩,
          Nat.zero_le _, by simp [Store.begin], Nat.zero_le _⟩
      | use p =>
        obtain ⟨t1, e, i, s, n, k⟩ := mark_ok h hf
        exact ⟨t1, e, i, w.same s, b.same s k⟩
      | cell a i accept =>
        obtain ⟨c, t1, e, i, w, b, _⟩ := cell_ok h w b hf.1 hf.2.1 hf.2.2 accept
        exact ⟨t1, by simp only [act, e, Option.map_some], i, w, b⟩
      | collect ready =>
        obtain ⟨c, t1, e, i, w, b⟩ := collect_ok (A := A) h w hf
        exact ⟨t1, by simp only [act, e, Option.map_some], i, w, b⟩
      | clear =>
        obtain ⟨i, w, b⟩ := clear_ok h w b
        exact ⟨_, rfl, i, w, b⟩
    obtain ⟨t1, e1, i1, w1, b1⟩ := step
    obtain ⟨t2, e2, r⟩ := ih t1 i1 w1 b1
    exact ⟨t2, by simp only [run, e1, Option.bind_some, e2], r⟩

end Solfege.Glyphs
