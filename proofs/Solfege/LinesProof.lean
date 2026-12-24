import Solfege.Lines
/-!
# 行分けの証明

`compose_ok` が結論。前提は、字形に直した文字列の形 (`Shaped.Ok`) だけで、長さの計算については何も仮定しない。
-/
namespace Solfege.Lines
variable {F : Type}

/-- 字形の番号と印。範囲の外なら 0 (印なし)。 -/
def code (codes : Array UInt32) (i : Nat) : UInt32 := codes[i]?.getD 0

theorem code_eq {codes : Array UInt32} (h : i < codes.size) : codes[i]? = some (code codes i) := by
  simp [code, Array.getElem?_eq_getElem h]

/-- `Shaper` が作るものの形 -/
structure Shaped.Ok (s : Shaped F) : Prop where
  advances : s.advances.size = s.codes.size
  shifts   : s.shifts.size = 0 ∨ s.shifts.size = s.codes.size * 2
  /-- 段落の終わりは順に並び、字形の数を超えない。 -/
  ends     : s.ends.toList.Pairwise (· ≤ ·)
  within   : ∀ e ∈ s.ends, e ≤ s.codes.size
  /-- 行を分けてよいのは、まとまりの先頭だけ。 -/
  breaks   : ∀ i, isBreak (code s.codes i) → isStart (code s.codes i)

/-! ## ループ -/

theorem loop_ok {step : σ → Option (Step σ ρ)} (I : σ → Prop) (Post : ρ → Prop) (m : σ → Nat)
    (h : ∀ s, I s → ∃ x, step s = some x ∧ match x with | .go t => I t ∧ m t < m s | .done r => Post r) :
    ∀ fuel s, I s → m s < fuel → ∃ r, loop step fuel s = some r ∧ Post r
  | 0, _, _, hf => absurd hf (Nat.not_lt_zero _)
  | fuel + 1, s, hi, hf => by
    obtain ⟨x, e, hx⟩ := h s hi
    cases x with
    | done r => exact ⟨r, by simp [loop, e], hx⟩
    | go t =>
      obtain ⟨r, e', hr⟩ := loop_ok I Post m h fuel t hx.1 (by have := hx.2; omega)
      exact ⟨r, by simp [loop, e, e'], hr⟩

theorem skip_ok {codes : Array UInt32} (h : stop ≤ codes.size) (hj : j ≤ stop) :
    ∃ k, skip codes stop j = some k ∧ j ≤ k ∧ k ≤ stop ∧ (k < stop → isStart (code codes k)) ∧
      ∀ p, j ≤ p → p < k → isStart (code codes p) = false := by
  rw [skip]
  by_cases h1 : j < stop
  · rw [ite_eq_left h1, code_eq (show j < codes.size by omega)]
    simp only [Option.bind_eq_bind, Option.bind_some]
    cases h2 : isStart (code codes j)
    · obtain ⟨k, e, h3, h4, h5, h6⟩ := skip_ok h (show j + 1 ≤ stop by omega)
      refine ⟨k, by simp [e], by omega, h4, h5, fun p hp hk => ?_⟩
      by_cases hpj : p = j
      · rw [hpj]; exact h2
      · exact h6 p (by omega) hk
    · exact ⟨j, by simp, by omega, by omega, fun _ => h2, fun p _ _ => by omega⟩
  · rw [ite_eq_right h1]
    exact ⟨j, rfl, by omega, by omega, fun _ => by omega, fun p _ _ => by omega⟩
termination_by stop - j

/-- i から始まるまとまりの長さ。段落の終わりでは 0。 -/
def len (codes : Array UInt32) (stop i : Nat) : Nat := if i < stop then (skip codes stop (i + 1)).getD (i + 1) - i else 0

theorem len_le {codes : Array UInt32} (h : stop ≤ codes.size) : len codes stop i ≤ stop - i := by
  unfold len
  by_cases h1 : i < stop
  · obtain ⟨k, e, h3, h4, -⟩ := skip_ok h (show i + 1 ≤ stop by omega)
    rw [ite_eq_left h1, e]; simp only [Option.getD_some]; omega
  · rw [ite_eq_right h1]; omega

/-! ## 並んだ行 -/

/-- 行の範囲は、lo から hi までの中で、前から順に並び、重ならない。 -/
def Chain : List (Line F) → Nat → Nat → Prop
  | [], lo, hi => lo ≤ hi
  | l :: ls, lo, hi => lo ≤ l.first ∧ l.first ≤ l.stop ∧ Chain ls l.stop hi

theorem Chain.le : ∀ {ls : List (Line F)} {lo hi : Nat}, Chain ls lo hi → lo ≤ hi
  | [], _, _, h => h
  | _ :: _, _, _, h => by have := Chain.le h.2.2; have := h.1; have := h.2.1; omega

theorem Chain.wider : ∀ {ls : List (Line F)} {lo hi lo' hi' : Nat}, Chain ls lo hi → lo' ≤ lo → hi ≤ hi' → Chain ls lo' hi'
  | [], _, _, _, _, h, h1, h2 => by unfold Chain at *; omega
  | _ :: _, _, _, _, _, h, h1, h2 => ⟨Nat.le_trans h1 h.1, h.2.1, h.2.2.wider (Nat.le_refl _) h2⟩

theorem Chain.push : ∀ {ls : List (Line F)} {lo : Nat} {l : Line F} {hi : Nat}, Chain ls lo l.first → l.first ≤ l.stop → l.stop ≤ hi → Chain (ls ++ [l]) lo hi
  | [], _, _, _, h, h1, h2 => ⟨h, h1, h2⟩
  | _ :: _, _, _, _, h, h1, h2 => ⟨h.1, h.2.1, h.2.2.push h1 h2⟩

theorem Chain.get : ∀ {ls : List (Line F)} {lo hi : Nat}, Chain ls lo hi → ∀ {l : Nat} (h : l < ls.length), ls[l].first ≤ ls[l].stop ∧ ls[l].stop ≤ hi
  | _ :: _, _, _, c, 0, _ => ⟨c.2.1, c.2.2.le⟩
  | _ :: _, _, _, c, l + 1, h => c.2.2.get (by simpa using h)

theorem Chain.set : ∀ {ls : List (Line F)} {lo hi : Nat}, Chain ls lo hi → ∀ {l : Nat} (h : l < ls.length) {x : Line F},
    x.first = ls[l].first → x.first ≤ x.stop → x.stop ≤ ls[l].stop → Chain (ls.set l x) lo hi
  | _ :: _, _, _, c, 0, _, _, h1, h2, h3 => by
    simp only [List.getElem_cons_zero] at h1 h3
    exact ⟨h1 ▸ c.1, h2, c.2.2.wider h3 (Nat.le_refl _)⟩
  | _ :: ls, _, _, c, l + 1, h, _, h1, h2, h3 => by
    simp only [List.getElem_cons_succ] at h1 h3
    exact ⟨c.1, c.2.1, c.2.2.set (by simpa using h) h1 h2 h3⟩

/-- 行に入った字形の数 -/
def span : List (Line F) → Nat
  | [] => 0
  | l :: ls => (l.stop - l.first) + span ls

theorem Chain.span_le : ∀ {ls : List (Line F)} {lo hi : Nat}, Chain ls lo hi → span ls + lo ≤ hi
  | [], _, _, h => by unfold Chain at h; simp only [span]; omega
  | _ :: _, _, _, h => by have := h.2.2.span_le; have := h.1; have := h.2.1; simp only [span]; omega

/-! ## 段落を行に分ける -/

variable [Length F]

theorem advance_ok {advances : Array F} (h : stop ≤ advances.size) (g : Nat) (w : F) : ∃ r, advance advances stop g w = some r := by
  rw [advance]
  by_cases h1 : g < stop
  · rw [ite_eq_left h1, Array.getElem?_eq_getElem (show g < advances.size by omega)]
    exact advance_ok h (g + 1) _
  · exact ⟨w, ite_eq_right h1⟩
termination_by stop - g

/-- `paragraph` の途中で成り立っていること。

far はこれまでに見た、いちばん後ろの所。b までには、今の行を分けてよい所がない (後戻りしたら、そこまでは分けられない)。
`work` の式が貯金: まだ見ていない字形に 5、後戻りして見直しているか、見直すかもしれない字形に 2。 -/
structure Walking (codes : Array UInt32) (first stop most : Nat) (o0 : Out F) (w : Walk F) (o : Out F) (far b : Nat) : Prop where
  low   : first ≤ w.start
  start : w.start ≤ w.i
  i     : w.i ≤ far
  «end» : far ≤ stop
  bs    : w.start ≤ b
  bt    : b ≤ far
  back  : w.i < far → b = far
  vt    : first < far → far < stop → isStart (code codes far)
  clear : ∀ p, w.start < p → p ≤ b → p < stop → isBreak (code codes p) = false
  br    : w.br = 0 ∨ (w.start < w.br ∧ w.br < w.i ∧ isBreak (code codes w.br) ∧ w.start ≤ w.brEnd ∧ w.brEnd ≤ w.br)
  last  : ∀ p, w.start < p → w.br < p → p < w.i → isBreak (code codes p) = false
  ink   : w.start ≤ w.stop
  ink'  : w.stop ≤ w.i
  lines : Chain o.lines.toList 0 w.start
  few   : o.lines.size < most
  count : o.lines.size + first ≤ o0.lines.size + w.start
  work  : o.work + 5 * (stop - far) + 2 * (far - w.i) + 2 * (far - b) ≤
            o0.work + 5 * (stop - first) + (if b = far then len codes stop far else 0) + (if w.i = w.start then len codes stop w.i else 0)

/-- 段落を分け終えたときに成り立つこと -/
structure Walked (first stop most : Nat) (o0 : Out F) (r : Out F × Bool) : Prop where
  lines : Chain r.1.lines.toList 0 stop
  few   : r.1.lines.size ≤ most
  some  : 0 < r.1.lines.size
  count : r.1.lines.size ≤ o0.lines.size + (stop - first) + 1
  work  : r.1.work ≤ o0.work + 5 * (stop - first)

omit [Length F] in
theorem Walking.work_le {codes : Array UInt32} (hc : stop ≤ codes.size) {o0 o : Out F} {w : Walk F}
    (h : Walking codes first stop most o0 w o far b) : o.work + 3 * (stop - far) + (far - w.i) ≤ o0.work + 5 * (stop - first) := by
  have h1 := h.work
  have h2 := len_le hc (i := far)
  have h3 := len_le hc (i := w.i)
  have h4 := h.«end»
  have h5 := h.i
  split at h1 <;> split at h1 <;> omega

omit [Length F] in
/-- 分けてよい所を覚えた後 -/
theorem mark_ok {codes : Array UInt32} {o0 o : Out F} {w : Walk F} (h : Walking codes first stop most o0 w o far b) :
    ∃ br brInk brEnd, w.mark (code codes w.i) = { w with br, brInk, brEnd } ∧
      (br = 0 ∨ (w.start < br ∧ br ≤ w.i ∧ isBreak (code codes br) ∧ w.start ≤ brEnd ∧ brEnd ≤ br)) ∧
      ∀ p, w.start < p → br < p → p ≤ w.i → isBreak (code codes p) = false := by
  unfold Walk.mark
  by_cases c : isBreak (code codes w.i) = true ∧ w.i > w.start
  · rw [ite_eq_left c]
    exact ⟨w.i, w.ink, w.stop, rfl, .inr ⟨c.2, Nat.le_refl _, c.1, h.ink, h.ink'⟩, fun p _ _ _ => by omega⟩
  · rw [ite_eq_right c]
    refine ⟨w.br, w.brInk, w.brEnd, rfl, h.br.imp id fun g => ⟨g.1, by omega, g.2.2⟩, fun p h1 h2 h3 => ?_⟩
    by_cases e : p = w.i
    · subst e
      cases g : isBreak (code codes w.i)
      · rfl
      · exact absurd ⟨g, h1⟩ c
    · exact h.last p h1 h2 (by omega)

theorem walkStep_ok {s : Shaped F} (hs : s.Ok) {style : Style F} {limit : F} (hc : stop ≤ s.codes.size) {o0 o : Out F} {w : Walk F}
    (h : Walking s.codes first stop most o0 w o far b) :
    ∃ x, walkStep s style limit most stop (w, o) = some x ∧ match x with
      | .go t => (∃ far b, Walking s.codes first stop most o0 t.1 t.2 far b) ∧ o.work < t.2.work
      | .done r => Walked first stop most o0 r := by
  unfold walkStep
  simp only
  by_cases hi : w.i < stop
  case neg =>
    rw [ite_eq_right hi]
    have a := h.start; have b := h.i; have c := h.«end»; have d := h.few; have e := h.count; have f := h.low
    have g := h.work_le hc
    refine ⟨_, rfl, ?_, ?_, ?_, ?_, ?_⟩
    · simp only [Out.push, Array.toList_push]
      exact h.lines.push h.ink (Nat.le_trans h.ink' (by omega))
    all_goals simp only [Out.push, Array.size_push]; omega
  rw [ite_eq_left hi, code_eq (show w.i < s.codes.size by omega)]
  obtain ⟨k, ek, k1, k2, k3, k4⟩ := skip_ok hc (show w.i + 1 ≤ stop by omega)
  obtain ⟨a, ea⟩ := advance_ok (F := F) (show k ≤ s.advances.size by have := hs.advances; omega) w.i Length.zero
  have ln : len s.codes stop w.i = k - w.i := by simp [len, hi, ek]
  simp only [Option.bind_eq_bind, Option.bind_some, ek, ea]
  obtain ⟨br, brInk, brEnd, em, m1, m2⟩ := mark_ok h
  rw [em]
  simp only
  by_cases ho : (!isSpace (code s.codes w.i)) = true ∧ w.i > w.start ∧ over (add w.pen (mul a style.size)) limit = true
  · rw [ite_eq_left ho]
    have hw := h.work
    have hsi : w.i ≠ w.start := by omega
    rw [ite_eq_right hsi] at hw
    have hil := h.i; have hbt := h.bt; have hbs := h.bs; have hlow := h.low; have hfar := h.«end»; have hcount := h.count; have hfew := h.few
    -- 次の行の先頭 n と、切った行の終わり e
    have key : ∃ n e ink, Walk.cut { w with br, brInk, brEnd } { o with work := o.work + (k - w.i) } =
        ({ w with start := n, i := n, pen := zero, ink := zero, stop := n, br := 0, brInk, brEnd },
          { lines := o.lines.push { first := w.start, stop := e, width := Length.max zero ink }, broken := true, work := o.work + (k - w.i) }) ∧
        w.start < n ∧ n ≤ w.i ∧ w.start ≤ e ∧ e ≤ n ∧ (∀ p, n < p → p ≤ far → p < stop → isBreak (code s.codes p) = false) ∧
        (n = w.i ∨ (w.i = far ∧ b < n)) := by
      unfold Walk.cut
      by_cases g : br > w.start
      · simp only [g, ite_true, Out.push]
        obtain g0 | ⟨g1, g2, g3, g4, g5⟩ := m1
        · omega
        have b1 : b < br := by
          rcases Nat.lt_or_ge b br with q | q
          · exact q
          · have := h.clear br g1 q (by omega); rw [g3] at this; cases this
        have b2 : w.i = far := by
          rcases Nat.lt_or_ge w.i far with q | q
          · have := h.back q; omega
          · omega
        exact ⟨br, brEnd, brInk, rfl, g1, g2, g4, g5, fun p p1 p2 p3 => m2 p (by omega) p1 (by omega), .inr ⟨b2, b1⟩⟩
      · simp only [g, ite_false, Out.push]
        refine ⟨w.i, w.stop, w.ink, rfl, ho.2.1, Nat.le_refl _, h.ink, h.ink', fun p p1 p2 p3 => ?_, .inl rfl⟩
        have := h.back (by omega)
        exact h.clear p (by omega) (by omega) p3
    obtain ⟨n, e, ink, ec, n1, n2, n3, n4, n5, n6⟩ := key
    rw [ec]
    have chain : Chain (o.lines.push { first := w.start, stop := e, width := Length.max zero ink }).toList 0 n := by
      rw [Array.toList_push]; exact h.lines.push n3 n4
    have pay : o.work + (k - w.i) + 5 * (stop - far) + 2 * (far - n) + 2 * (far - far) ≤
        o0.work + 5 * (stop - first) + (if far = far then len s.codes stop far else 0) + (if n = n then len s.codes stop n else 0) := by
      rw [ite_eq_left rfl, ite_eq_left rfl]
      rcases n6 with n6 | ⟨n6, n7⟩
      · rw [n6, ln]; split at hw <;> omega
      · rw [ite_eq_right (by omega)] at hw; rw [n6] at ln; omega
    have next : Walking s.codes first stop (most + 1) o0 { w with start := n, i := n, pen := zero, ink := zero, stop := n, br := 0, brInk, brEnd }
        { lines := o.lines.push { first := w.start, stop := e, width := Length.max zero ink }, broken := true, work := o.work + (k - w.i) } far far :=
      { low := by simp only; omega
        start := Nat.le_refl _
        i := by simp only; omega
        «end» := hfar
        bs := by simp only; omega
        bt := Nat.le_refl _
        back := fun _ => rfl
        vt := h.vt
        clear := n5
        br := .inl rfl
        last := fun p p1 _ p2 => by simp only at p1 p2; omega
        ink := Nat.le_refl _
        ink' := Nat.le_refl _
        lines := chain
        few := by simp only [Array.size_push]; omega
        count := by simp only [Array.size_push]; omega
        work := pay }
    by_cases hm : (o.lines.push { first := w.start, stop := e, width := Length.max zero ink }).size < most
    · simp only [hm, ite_true]
      exact ⟨_, rfl, ⟨far, far, { next with few := hm }⟩, by simp only; omega⟩
    · simp only [hm, ite_false]
      have q := next.work_le hc
      simp only at q
      refine ⟨_, rfl, chain.wider (Nat.le_refl _) (by omega), ?_, ?_, ?_, ?_⟩
      all_goals simp only [Array.size_push]; omega
  · rw [ite_eq_right ho]
    have hw := h.work
    have hil := h.i; have hst := h.start; have hbt := h.bt; have hbs := h.bs; have hlow := h.low; have hend := h.«end»; have hcount := h.count
    generalize hp : add w.pen (mul a style.size) = pen
    have on : ∃ ink e, Walk.on { w with br, brInk, brEnd } (code s.codes w.i) k pen style.spacing =
        { w with i := k, pen := add pen style.spacing, ink, stop := e, br, brInk, brEnd } ∧ w.start ≤ e ∧ e ≤ k := by
      unfold Walk.on
      by_cases g : isSpace (code s.codes w.i) = true
      · rw [ite_eq_left g]; exact ⟨w.ink, w.stop, rfl, h.ink, by have := h.ink'; omega⟩
      · rw [ite_eq_right g]; exact ⟨pen, k, rfl, by omega, Nat.le_refl _⟩
    obtain ⟨ink, e, eo, e1, e2⟩ := on
    rw [eo]
    -- 後戻りしている間は、前に見た所を飛び越さない
    have back : w.i < far → b = far ∧ k ≤ far := fun q => by
      refine ⟨h.back q, ?_⟩
      rcases Nat.lt_or_ge far k with q' | q'
      · have := h.vt (by omega) (by omega); rw [k4 far (by omega) q'] at this; cases this
      · exact q'
    refine ⟨_, rfl, ⟨max far k, b, ?_⟩, by simp only; omega⟩
    exact {
      low := hlow
      start := by simp only; omega
      i := by simp only; omega
      «end» := by omega
      bs := hbs
      bt := by omega
      back := fun q => by simp only at q; have := back (by omega); omega
      vt := fun q1 q2 => by
        rcases Nat.lt_or_ge far k with q | q
        · rw [Nat.max_eq_right (by omega)] at q2 ⊢; exact k3 q2
        · rw [Nat.max_eq_left q] at q1 q2 ⊢; exact h.vt q1 q2
      clear := h.clear
      br := m1.imp id fun g => ⟨g.1, by simp only; omega, g.2.2⟩
      last := fun p p1 p2 p3 => by
        simp only at p1 p2 p3
        rcases Nat.lt_or_ge w.i p with q | q
        · cases g : isBreak (code s.codes p)
          · rfl
          · have := hs.breaks p g; rw [k4 p q p3] at this; cases this
        · exact m2 p p1 p2 q
      ink := e1
      ink' := e2
      lines := h.lines
      few := h.few
      count := hcount
      work := by
        simp only
        rw [ite_eq_right (show ¬(k = w.start) by omega)]
        rcases Nat.lt_or_ge w.i far with q | q
        · obtain ⟨q1, q2⟩ := back q
          rw [Nat.max_eq_left q2, ite_eq_left q1]
          rw [ite_eq_left q1] at hw
          split at hw <;> omega
        · have q3 : w.i = far := by omega
          rw [Nat.max_eq_right (by omega), ite_eq_right (by omega)]
          rw [← q3] at hw
          split at hw <;> split at hw <;> omega }

/-- **段落を行に分ける。** 見る字形は、のべで段落の長さの 5 倍まで。 -/
theorem paragraph_ok {s : Shaped F} (hs : s.Ok) (style : Style F) (limit : F) {first stop most : Nat} (hf : first ≤ stop) (hc : stop ≤ s.codes.size)
    {o : Out F} (hl : Chain o.lines.toList 0 first) (hm : o.lines.size < most) :
    ∃ r, paragraph s style limit most first stop o = some r ∧ Walked first stop most o r := by
  unfold paragraph
  refine loop_ok (fun t => ∃ far b, Walking s.codes first stop most o t.1 t.2 far b) (Walked first stop most o)
    (fun t => o.work + 5 * (stop - first) - t.2.work) ?_ _ _ ⟨first, first, ?_⟩ ?_
  · rintro ⟨w, o'⟩ ⟨far, b, h⟩
    obtain ⟨x, e, hx⟩ := walkStep_ok hs hc h
    refine ⟨x, e, ?_⟩
    cases x with
    | done r => exact hx
    | go t =>
      obtain ⟨⟨far', b', h'⟩, lt⟩ := hx
      have lt : o'.work < t.2.work := lt
      have := h'.work_le hc
      exact ⟨⟨far', b', h'⟩, by simp only; omega⟩
  · exact {
      low := Nat.le_refl _, start := Nat.le_refl _, i := Nat.le_refl _, «end» := hf, bs := Nat.le_refl _, bt := Nat.le_refl _, back := fun _ => rfl
      vt := fun h => absurd h (Nat.lt_irrefl _), clear := fun p h1 h2 => by simp only at h1; omega
      br := .inl rfl, last := fun p h1 _ h2 => by simp only at h1 h2; omega
      ink := Nat.le_refl _, ink' := Nat.le_refl _, lines := hl, few := hm, count := by simp only; omega, work := by simp only; omega }
  · simp only; omega

/-- 段落をすべて分けたときに成り立つこと。r.2 (入りきらなかった) なら、行は 1 つはある。 -/
structure Divided (first : Nat) (ends : Nat) (size most : Nat) (o0 : Out F) (r : Out F × Bool) : Prop where
  lines : Chain r.1.lines.toList 0 size
  few   : r.1.lines.size ≤ most
  some  : r.2 = true → 0 < r.1.lines.size
  count : r.1.lines.size + first ≤ o0.lines.size + size + ends
  work  : r.1.work + 5 * first ≤ o0.work + 5 * size

theorem paragraphs_ok {s : Shaped F} (hs : s.Ok) (style : Style F) (limit : F) {most : Nat} (h0 : 0 < most) :
    ∀ (ends : List Nat) (first : Nat) (o : Out F), (first :: ends).Pairwise (· ≤ ·) → (∀ e ∈ first :: ends, e ≤ s.codes.size) →
      Chain o.lines.toList 0 first → o.lines.size ≤ most →
      ∃ r, paragraphs s style limit most ends first o = some r ∧ Divided first ends.length s.codes.size most o r
  | [], first, o, _, hw, hl, hm => by
    have := hw first (by simp)
    exact ⟨_, rfl, hl.wider (Nat.le_refl _) this, hm, fun h => (nomatch h), by simp only [List.length_nil]; omega, by simp only; omega⟩
  | e :: ends, first, o, hp, hw, hl, hm => by
    have h1 := hw first (by simp)
    rw [paragraphs]
    by_cases hn : o.lines.size = most
    · rw [ite_eq_left hn]
      exact ⟨_, rfl, hl.wider (Nat.le_refl _) h1, hm, fun _ => by simp only; omega, by simp only [List.length_cons]; omega, by simp only; omega⟩
    · rw [ite_eq_right hn]
      have h2 := hw e (by simp)
      have h3 : first ≤ e := (List.pairwise_cons.1 hp).1 e (by simp)
      obtain ⟨r, er, hr⟩ := paragraph_ok hs style limit h3 h2 hl (show o.lines.size < most by omega)
      have a := hr.count; have b := hr.work
      simp only [er, Option.bind_eq_bind, Option.bind_some]
      by_cases hr2 : r.2 = true
      · rw [ite_eq_left hr2]
        obtain ⟨q, eq, hq⟩ := paragraphs_ok hs style limit h0 ends e r.1 (List.pairwise_cons.1 hp).2 (fun x hx => hw x (List.mem_cons_of_mem _ hx)) hr.lines hr.few
        have c := hq.count; have d := hq.work
        exact ⟨q, eq, hq.lines, hq.few, hq.some, by simp only [List.length_cons]; omega, by omega⟩
      · rw [ite_eq_right hr2]
        exact ⟨_, rfl, hr.lines.wider (Nat.le_refl _) h2, hr.few, fun _ => hr.some, by simp only [List.length_cons]; omega, by simp only; omega⟩

/-! ## 「…」を付けて切り詰める -/

theorem trimWalk_ok {s : Shaped F} (hs : s.Ok) (style : Style F) (limit tail : F) {first stop : Nat} (hf : first ≤ stop) (hc : stop ≤ s.codes.size) :
    ∃ r, loop (trimStep s style limit tail stop) (stop - first + 1) ⟨first, zero, zero, first, 0⟩ = some r ∧
      first ≤ r.1.last ∧ r.1.last ≤ stop ∧ r.1.work ≤ stop - first := by
  refine loop_ok (fun t : Trim F => first ≤ t.last ∧ t.last ≤ t.i ∧ t.i ≤ stop ∧ t.work + first = t.i) (fun r : Trim F × Bool => first ≤ r.1.last ∧ r.1.last ≤ stop ∧ r.1.work ≤ stop - first)
    (fun t => stop - t.i) ?_ _ _ ⟨Nat.le_refl _, Nat.le_refl _, hf, by simp only; omega⟩ (by simp only; omega)
  rintro t ⟨h1, h2, h3, h4⟩
  unfold trimStep
  by_cases hi : t.i < stop
  case neg => rw [ite_eq_right hi]; exact ⟨_, rfl, h1, by simp only; omega, by simp only; omega⟩
  rw [ite_eq_left hi]
  obtain ⟨k, ek, k1, k2, -, -⟩ := skip_ok hc (show t.i + 1 ≤ stop by omega)
  obtain ⟨a, ea⟩ := advance_ok (F := F) (show k ≤ s.advances.size by have := hs.advances; omega) t.i Length.zero
  simp only [Option.bind_eq_bind, Option.bind_some, ek, ea, code_eq (show t.i < s.codes.size by omega)]
  by_cases c1 : isSpace (code s.codes t.i) = true
  · rw [ite_eq_left c1]
    exact ⟨_, rfl, ⟨h1, by simp only; omega, k2, by simp only; omega⟩, by simp only; omega⟩
  · rw [ite_eq_right c1]
    by_cases c2 : over (add (add (add t.pen (mul a style.size)) style.spacing) tail) limit = true
    · rw [ite_eq_left c2]
      exact ⟨_, rfl, h1, by simp only; omega, by simp only; omega⟩
    · rw [ite_eq_right c2]
      exact ⟨_, rfl, ⟨by simp only; omega, Nat.le_refl _, k2, by simp only; omega⟩, by simp only; omega⟩

/-- 切り詰めても、行は並んだまま。変わるのは行 l だけ。 -/
theorem trim_ok {s dots : Shaped F} (hs : s.Ok) (hd : dots.Ok) (style : Style F) (limit : F) {l size : Nat} {o : Out F} (hl : l < o.lines.size)
    (hc : Chain o.lines.toList 0 size) (hz : size ≤ s.codes.size) :
    ∃ r x, trim s dots style limit l o = some r ∧ r.lines.toList = o.lines.toList.set l x ∧ Chain r.lines.toList 0 size ∧
      r.work ≤ o.work + (o.lines[l].stop - o.lines[l].first) + dots.codes.size := by
  have g := hc.get (l := l) (by simpa using hl)
  simp only [Array.getElem_toList] at g
  obtain ⟨a, ea⟩ := advance_ok (F := F) (show dots.codes.size ≤ dots.advances.size by rw [hd.advances]; exact Nat.le_refl _) 0 Length.zero
  obtain ⟨r, er, h1, h2, h3⟩ := trimWalk_ok hs style limit (mul a style.size) g.1 (show o.lines[l].stop ≤ s.codes.size by omega)
  unfold trim
  rw [dite_eq_left hl]
  simp only [ea, er, Option.bind_eq_bind, Option.bind_some]
  refine ⟨_, _, rfl, Array.toList_set _ _ _ hl, ?_, by simp only; omega⟩
  rw [Array.toList_set]
  exact hc.set (by simpa using hl) (by simp) h1 (by simpa using h2)

theorem trimAll_ok {s dots : Shaped F} (hs : s.Ok) (hd : dots.Ok) (style : Style F) (limit : F) {size : Nat} (hz : size ≤ s.codes.size) :
    ∀ (n l : Nat) (o : Out F), l + n = o.lines.size → Chain o.lines.toList 0 size →
      ∃ r, trimAll s dots style limit n l o = some r ∧ Chain r.lines.toList 0 size ∧ r.lines.size = o.lines.size ∧
        r.work ≤ o.work + span (o.lines.toList.drop l) + n * dots.codes.size
  | 0, l, o, _, hc => ⟨o, rfl, hc, rfl, by omega⟩
  | n + 1, l, o, hn, hc => by
    have hl : l < o.lines.size := by omega
    have hd1 : o.lines.toList.drop l = o.lines[l] :: o.lines.toList.drop (l + 1) := by
      rw [List.drop_eq_getElem_cons (by simpa using hl)]; simp
    rw [trimAll, Array.getElem?_eq_getElem hl, hd1]
    simp only [Option.bind_eq_bind, Option.bind_some, span, Nat.succ_mul]
    by_cases c : over o.lines[l].width limit = true
    · rw [ite_eq_left c]
      obtain ⟨r, x, er, h1, h2, h3⟩ := trim_ok hs hd style limit hl hc hz
      have hsz : r.lines.size = o.lines.size := by have := congrArg List.length h1; simpa using this
      obtain ⟨q, eq, h4, h5, h6⟩ := trimAll_ok hs hd style limit hz n (l + 1) r (by omega) h2
      rw [h1, List.drop_set_of_lt (by omega)] at h6
      exact ⟨q, by simp only [er, Option.bind_some, eq], h4, by omega, by omega⟩
    · rw [ite_eq_right c]
      obtain ⟨q, eq, h4, h5, h6⟩ := trimAll_ok hs hd style limit hz n (l + 1) o (by omega) hc
      exact ⟨q, eq, h4, h5, by omega⟩

/-! ## 字形の位置を決める -/

omit [Length F] in
theorem put_ok {α : Type} {a : Array α} {i : Nat} (h : i < a.size) (v : α) : ∃ b, put a i v = some b ∧ b.size = a.size :=
  ⟨a.set i v h, by simp [put, h], by simp⟩

theorem shift_ok {t : Shaped F} (ht : t.Ok) {g k : Nat} (hg : g < t.codes.size) (hk : k < 2) : ∃ v, shift t g k = some v := by
  unfold shift
  by_cases h : t.shifts.size = 0
  · exact ⟨_, ite_eq_left h⟩
  · have := ht.shifts
    rw [ite_eq_right h, Array.getElem?_eq_getElem (show g * 2 + k < t.shifts.size by omega)]
    exact ⟨_, rfl⟩

/-- 書く先の大きさ。`shared` なら字形の並びは写さない。 -/
structure Sheet.Ok (shared : Bool) (n : Nat) (h : Sheet F) : Prop where
  codes : shared = false → h.codes.size = n
  xs    : h.xs.size = n
  rises : h.rises.size = 0 ∨ h.rises.size = n

/-- 大きさは変わらず、位置と見た数だけが進む。 -/
structure Moved (shared : Bool) (n k : Nat) (h r : Sheet F) : Prop where
  ok    : r.Ok shared n
  codes : r.codes.size = h.codes.size
  rises : r.rises.size = h.rises.size
  i     : r.i = h.i + k
  work  : r.work = h.work + k

omit [Length F] in
theorem putCode_ok {shared : Bool} {n : Nat} {codes : Array UInt32} (ho : shared = false → codes.size = n) {i : Nat} (h : i < n) (c : UInt32) :
    ∃ r, putCode shared codes i c = some r ∧ r.size = codes.size := by
  cases hs : shared
  · obtain ⟨r, e, hr⟩ := put_ok (show i < codes.size by rw [ho hs]; exact h) c
    exact ⟨r, by simp [putCode, e], hr⟩
  · exact ⟨codes, by simp [putCode], rfl⟩

theorem putRise_ok {t : Shaped F} (ht : t.Ok) (style : Style F) {g n : Nat} (hg : g < t.codes.size) {rises : Array Int32}
    (ho : rises.size = 0 ∨ rises.size = n) {i : Nat} (h : i < n) : ∃ r, putRise t style g rises i = some r ∧ r.size = rises.size := by
  unfold putRise
  by_cases hr : rises.size = 0
  · exact ⟨rises, ite_eq_left hr, rfl⟩
  · obtain ⟨dy, ey⟩ := shift_ok ht hg (show 1 < 2 by omega)
    obtain ⟨r, e, hr'⟩ := put_ok (show i < rises.size by omega) (rounded (mul dy style.size))
    exact ⟨r, by rw [ite_eq_right hr, ey]; exact e, hr'⟩

theorem append_ok {t : Shaped F} (ht : t.Ok) (style : Style F) {shared : Bool} {n first stop : Nat} (hs : stop ≤ t.codes.size) (g : Nat) {h : Sheet F}
    (ho : h.Ok shared n) (room : h.i + (stop - g) ≤ n) : ∃ r, append t style shared first stop g h = some r ∧ Moved shared n (stop - g) h r := by
  rw [append]
  by_cases hg : g < stop
  case neg => exact ⟨h, ite_eq_right hg, ho, rfl, rfl, by omega, by omega⟩
  have hc : g < t.codes.size := by omega
  have ha : g < t.advances.size := by rw [ht.advances]; exact hc
  have hi : h.i < n := by omega
  obtain ⟨dx, ex⟩ := shift_ok ht hc (show 0 < 2 by omega)
  obtain ⟨codes, ec, hcodes⟩ := putCode_ok ho.codes hi t.codes[g]
  obtain ⟨rises, er, hrises⟩ := putRise_ok ht style hc ho.rises hi
  rw [ite_eq_left hg, Array.getElem?_eq_getElem hc, Array.getElem?_eq_getElem ha]
  simp only [Option.bind_eq_bind, Option.bind_some, ec, ex, er]
  generalize (if g > first ∧ isStart t.codes[g] = true then add h.pen style.spacing else h.pen) = x
  obtain ⟨xs, exs, hxs⟩ := put_ok (show h.i < h.xs.size by rw [ho.xs]; exact hi) (add x (mul dx style.size))
  simp only [exs, Option.bind_some]
  obtain ⟨r, e, hr⟩ := append_ok ht style (shared := shared) (n := n) (first := first) hs (g + 1)
    (h := ⟨codes, xs, rises, h.i + 1, add x (mul t.advances[g] style.size), h.work + 1⟩)
    ⟨fun q => by rw [hcodes]; exact ho.codes q, by rw [hxs]; exact ho.xs, by rw [hrises]; exact ho.rises⟩ (by simp only; omega)
  have a := hr.i; have b := hr.work
  simp only at a b
  exact ⟨r, e, hr.ok, hr.codes.trans hcodes, hr.rises.trans hrises, by omega, by omega⟩
termination_by stop - g

/-- 行 1 つに置く字形の数。d は「…」の字形の数。 -/
def Line.count (l : Line F) (d : Nat) : Nat := (l.stop - l.first) + if l.dotted then d else 0

theorem appendDots_ok {dots : Shaped F} (hd : dots.Ok) (style : Style F) {shared : Bool} {n : Nat} (line : Line F) (first : Nat) {h : Sheet F}
    (ho : h.Ok shared n) (room : h.i + (if line.dotted then dots.codes.size else 0) ≤ n) :
    ∃ r, appendDots dots style shared line first h = some r ∧ Moved shared n (if line.dotted then dots.codes.size else 0) h r := by
  unfold appendDots
  cases hdot : line.dotted
  · exact ⟨h, by simp, ho, rfl, rfl, by simp, by simp⟩
  · simp only [hdot, ite_true] at room ⊢
    have g : ∃ pen, (if h.i > first then { h with pen := add h.pen style.spacing } else h) = { h with pen } := by
      split
      · exact ⟨_, rfl⟩
      · exact ⟨h.pen, rfl⟩
    obtain ⟨pen, e⟩ := g
    obtain ⟨r, er, hr⟩ := append_ok hd style (shared := shared) (n := n) (first := 0) (Nat.le_refl _) 0 (h := { h with pen }) ⟨ho.codes, ho.xs, ho.rises⟩ room
    exact ⟨r, by rw [e]; exact er, hr.ok, hr.codes, hr.rises, hr.i, hr.work⟩

theorem placeLine_ok {s dots : Shaped F} (hs : s.Ok) (hd : dots.Ok) (style : Style F) {shared : Bool} (base : Nat → Int32) (l : Nat) {n : Nat}
    {line : Line F} (hc : line.stop ≤ s.codes.size) {h : Sheet F} (ho : h.Ok shared n)
    (room : (if shared then line.first else h.i) + line.count dots.codes.size ≤ n) :
    ∃ r, placeLine s dots style shared base l line h = some r ∧ r.1.first ≤ r.1.stop ∧ r.1.stop ≤ n ∧
      Moved shared n (line.count dots.codes.size) { h with i := if shared then line.first else h.i } r.2 := by
  unfold placeLine
  unfold Line.count at room ⊢
  generalize (if shared = true then line.first else h.i) = i at room ⊢
  obtain ⟨q, eq, hq⟩ := append_ok hs style (shared := shared) (n := n) (first := line.first) hc line.first (h := { h with i := i, pen := zero })
    ⟨ho.codes, ho.xs, ho.rises⟩ (by simp only; omega)
  have a := hq.i; have b := hq.work
  simp only at a b
  obtain ⟨r, er, hr⟩ := appendDots_ok hd style line i hq.ok (by omega)
  have a' := hr.i; have b' := hr.work
  simp only [eq, er, Option.bind_eq_bind, Option.bind_some]
  exact ⟨_, rfl, by simp only; omega, by simp only; omega, hr.ok, hr.codes.trans hq.codes, hr.rises.trans hq.rises, by simp only; omega, by simp only; omega⟩

/-- 並べる字形の数 -/
def total (lines : List (Line F)) (d : Nat) : Nat := (lines.map (·.count d)).sum

omit [Length F] in
/-- 並べる字形の数は、行の中の字形の数と、「…」の数。 -/
theorem total_eq (d : Nat) : ∀ lines : List (Line F), total lines d = span lines + dottedCount lines * d
  | [] => by simp [total, span, dottedCount]
  | l :: ls => by
    have h := total_eq d ls
    simp only [total, dottedCount, Line.count] at h
    simp only [total, dottedCount, List.map_cons, List.sum_cons, h, span, Line.count, List.countP_cons]
    cases l.dotted
    · simp; omega
    · simp only [ite_true, Nat.succ_mul]; omega

omit [Length F] in
theorem dotted_le (lines : List (Line F)) : dottedCount lines ≤ lines.length := List.countP_le_length

/-- 仕上がった行 1 つ。配列の中を指す。 -/
def Placed.Ok (n : Nat) (p : Placed F) : Prop := p.first ≤ p.stop ∧ p.stop ≤ n

theorem placeAll_ok {s dots : Shaped F} (hs : s.Ok) (hd : dots.Ok) (style : Style F) {shared : Bool} (base : Nat → Int32) {n size : Nat} (hz : size ≤ s.codes.size)
    (hsh : shared = true → size ≤ n) :
    ∀ (lines : List (Line F)) (l lo : Nat) (out : Array (Placed F)) (h : Sheet F), Chain lines lo size → h.Ok shared n → (∀ p ∈ out, p.Ok n) →
      (shared = true → dottedCount lines * dots.codes.size = 0) → (shared = false → h.i + total lines dots.codes.size ≤ n) →
      ∃ r, placeAll s dots style shared base lines l out h = some r ∧ r.2.Ok shared n ∧ (∀ p ∈ r.1, p.Ok n) ∧ r.1.size = out.size + lines.length ∧
        r.2.codes.size = h.codes.size ∧ r.2.rises.size = h.rises.size ∧ r.2.work = h.work + total lines dots.codes.size
  | [], _, _, out, h, _, ho, hp, _, _ => ⟨(out, h), rfl, ho, hp, rfl, rfl, rfl, rfl⟩
  | line :: rest, l, lo, out, h, hc, ho, hp, hq, room => by
    have c1 := hc.2.1
    have c2 := hc.2.2.le
    have fits : (if shared then line.first else h.i) + line.count dots.codes.size ≤ n := by
      cases e : shared
      · have := room e; simp only [total, List.map_cons, List.sum_cons] at this
        simp only [Bool.false_eq_true, ite_false]; omega
      · have a := hq e; have b := hsh e
        simp only [dottedCount, List.countP_cons] at a
        have : line.count dots.codes.size = line.stop - line.first := by
          unfold Line.count
          cases f : line.dotted
          · simp
          · simp only [f, ite_true] at a ⊢
            have : dots.codes.size = 0 := by
              rcases Nat.mul_eq_zero.1 a with a | a
              · omega
              · exact a
            omega
        simp only [ite_true]; omega
    obtain ⟨r, er, h1, h2, h3⟩ := placeLine_ok hs hd style (shared := shared) base l (by omega) ho fits
    have hi : shared = false → r.2.i = h.i + line.count dots.codes.size := fun e => by have := h3.i; simp only [e, Bool.false_eq_true, ite_false] at this; exact this
    obtain ⟨q, eq, q1, q2, q3, q4, q5, q6⟩ := placeAll_ok hs hd style base hz hsh rest (l + 1) line.stop (out.push r.1) r.2 hc.2.2 h3.ok
      (fun p hp' => by
        rcases Array.mem_push.1 hp' with hp' | hp'
        · exact hp p hp'
        · rw [hp']; exact ⟨h1, h2⟩)
      (fun e => by
        have a := hq e
        simp only [dottedCount, List.countP_cons, Nat.add_mul] at a ⊢
        omega)
      (fun e => by have a := room e; have b := hi e; simp only [total, List.map_cons, List.sum_cons] at a ⊢; omega)
    have w := h3.work
    simp only at w
    refine ⟨q, ?_, q1, q2, ?_, q4.trans h3.codes, q5.trans h3.rises, ?_⟩
    · rw [placeAll, er]; exact eq
    · rw [q3, Array.size_push]; simp only [List.length_cons]; omega
    · rw [q6, w]; simp only [total, List.map_cons, List.sum_cons]; omega

/-- 組み終えた文字列。どの行も配列の中を指し、配列の大きさはそろっている。 -/
structure Block.Ok (b : Block F) : Prop where
  lines : ∀ p ∈ b.lines, p.first ≤ p.stop ∧ p.stop ≤ b.xs.size
  codes : b.codes.size = b.xs.size
  rises : b.rises.size = 0 ∨ b.rises.size = b.xs.size

theorem place_ok {s dots : Shaped F} (hs : s.Ok) (hd : dots.Ok) (style : Style F) (m : Metrics F) (limit need : F) {o : Out F}
    (hc : Chain o.lines.toList 0 s.codes.size) :
    ∃ b, place s dots style m limit need o = some b ∧ b.Ok ∧ b.lines.size = o.lines.size ∧ b.xs.size ≤ s.codes.size + o.lines.size * dots.codes.size ∧
      b.work ≤ o.work + s.codes.size + o.lines.size * dots.codes.size + o.lines.size := by
  have t := total_eq dots.codes.size o.lines.toList
  have c := hc.span_le
  have d := Nat.mul_le_mul_right dots.codes.size (dotted_le o.lines.toList)
  rw [Array.length_toList] at d
  unfold place
  simp only
  generalize hx : dottedCount o.lines.toList * dots.codes.size = extra at t d ⊢
  generalize hn : (if (extra == 0) = true then s.codes.size else s.codes.size + extra) = n
  generalize hco : (if (extra == 0) = true then s.codes else Array.replicate n 0) = codes
  generalize hri : (if s.shifts.size + dots.shifts.size = 0 then #[] else Array.replicate n (0 : Int32)) = rises
  have k0 : codes.size = n := by
    rw [← hco, ← hn]; split <;> simp
  have k1 : rises.size = 0 ∨ rises.size = n := by
    rw [← hri]; split <;> simp
  have k2 : (extra == 0) = true → extra = 0 := by simp
  have k3 : (extra == 0) = false → n = s.codes.size + extra := fun e => by rw [← hn, e]; rfl
  have k4 : s.codes.size ≤ n := by rw [← hn]; split <;> omega
  have k5 : n ≤ s.codes.size + extra := by rw [← hn]; split <;> omega
  obtain ⟨r, er, r1, r2, r3, r4, r5, r6⟩ := placeAll_ok hs hd style (shared := extra == 0) (n := n)
    (fun l => rounded (add (mul (ofInt (.ofNat l)) (if gt style.lineHeight zero = true then style.lineHeight else
      ofInt (rounded (mul m.ascent style.size) + rounded (mul m.descent style.size) + rounded (mul m.gap style.size))))
      (half (sub (sub (if gt style.lineHeight zero = true then style.lineHeight else
        ofInt (rounded (mul m.ascent style.size) + rounded (mul m.descent style.size) + rounded (mul m.gap style.size))) (ofInt (rounded (mul m.ascent style.size))))
        (ofInt (rounded (mul m.descent style.size)))))) + rounded (mul m.ascent style.size))
    (Nat.le_refl _) (fun _ => k4) o.lines.toList 0 0 #[] ⟨codes, Array.replicate n zero, rises, 0, zero, 0⟩ hc
    ⟨fun _ => k0, by simp, k1⟩ (by simp) (fun e => by rw [hx]; exact k2 e) (fun e => by simp only; rw [t]; have := k3 e; omega)
  rw [er]
  refine ⟨_, rfl, ⟨?_, ?_, ?_⟩, ?_, ?_, ?_⟩
  · simp only; rw [r1.xs]; exact r2
  · simp only; rw [r1.xs, r4]; exact k0
  · simp only; rw [r1.xs]; exact r1.rises
  · simp only [r3, Array.length_toList]; simp
  · simp only; rw [r1.xs]; omega
  · simp only [r6]; omega

theorem trimLast_ok {s dots : Shaped F} (hs : s.Ok) (hd : dots.Ok) (style : Style F) (limit : F) {o : Out F} {rest : Bool}
    (hc : Chain o.lines.toList 0 s.codes.size) (h0 : rest = true → 0 < o.lines.size) :
    ∃ r, trimLast s dots style limit o rest = some r ∧ Chain r.1.lines.toList 0 s.codes.size ∧ r.1.lines.size = o.lines.size ∧
      r.1.work ≤ o.work + s.codes.size + dots.codes.size := by
  unfold trimLast
  cases hr : rest
  · exact ⟨(o, zero), rfl, hc, rfl, by simp only; omega⟩
  have hl : o.lines.size - 1 < o.lines.size := by have := h0 hr; omega
  obtain ⟨r, x, er, h1, h2, h3⟩ := trim_ok hs hd style limit hl hc (Nat.le_refl _)
  have g := hc.get (l := o.lines.size - 1) (by simpa using hl)
  simp only [Array.getElem_toList] at g
  simp only [ite_true, Array.getElem?_eq_getElem hl, er, Option.bind_eq_bind, Option.bind_some]
  exact ⟨_, rfl, h2, by have := congrArg List.length h1; simpa using this, by simp only; omega⟩

theorem dot_ok {s dots : Shaped F} (hs : s.Ok) (hd : dots.Ok) (style : Style F) (limit : F) {o : Out F} {rest : Bool} (hc : Chain o.lines.toList 0 s.codes.size)
    (h0 : rest = true → 0 < o.lines.size) :
    ∃ r, dot s dots style limit o rest = some r ∧ Chain r.1.lines.toList 0 s.codes.size ∧ r.1.lines.size = o.lines.size ∧
      r.1.work ≤ o.work + 2 * s.codes.size + (o.lines.size + 1) * dots.codes.size := by
  obtain ⟨r, er, r1, r2, r3⟩ := trimLast_ok hs hd style limit hc h0
  unfold dot
  have e2 : (o.lines.size + 1) * dots.codes.size = o.lines.size * dots.codes.size + dots.codes.size := Nat.succ_mul _ _
  rw [e2]
  by_cases he : style.ellipsis = true
  case neg => rw [ite_eq_right he]; exact ⟨_, rfl, hc, rfl, by simp only; omega⟩
  rw [ite_eq_left he, er]
  simp only [Option.bind_eq_bind, Option.bind_some]
  by_cases hw : style.wrap = true
  · rw [ite_eq_left hw]; exact ⟨r, rfl, r1, r2, by omega⟩
  · rw [ite_eq_right hw]
    obtain ⟨q, eq, q1, q2, q3⟩ := trimAll_ok hs hd style limit (Nat.le_refl _) r.1.lines.size 0 r.1 (by omega) r1
    have := r1.span_le
    simp only [List.drop_zero] at q3
    rw [r2] at q3
    rw [eq]
    exact ⟨_, rfl, q1, q2.trans r2, by simp only; omega⟩

/-- 行数の上限 -/
def Style.most (style : Style F) : Nat := if style.maxLines > 0 then style.maxLines else noLimit

/-- **組む。** どんな文字列・大きさ・幅でも、長さの計算がどんな答えを返しても、配列の外に触らずに終わる。
行の数は字形の数と段落の数の和まで (`maxLines` があればそれまで)。見る字形の数は、字形の数と行の数に比例する。 -/
theorem compose_ok {s dots : Shaped F} (hs : s.Ok) (hd : dots.Ok) (style : Style F) (m : Metrics F) (limit : F) :
    ∃ b, compose s style m limit dots = some b ∧ b.Ok ∧ b.lines.size ≤ style.most ∧ b.lines.size ≤ s.codes.size + s.ends.size ∧
      b.xs.size ≤ s.codes.size + b.lines.size * dots.codes.size ∧
      b.work ≤ 8 * s.codes.size + (2 * b.lines.size + 1) * dots.codes.size + b.lines.size := by
  obtain ⟨r, er, hr⟩ := paragraphs_ok hs style (if style.wrap then limit else inf) (most := style.most) (by unfold Style.most noLimit; split <;> omega)
    s.ends.toList 0 {} (List.pairwise_cons.2 ⟨fun _ _ => Nat.zero_le _, hs.ends⟩)
    (fun e he => by
      rcases List.mem_cons.1 he with he | he
      · omega
      · exact hs.within e (by simpa using he)) (Nat.le_refl 0) (Nat.zero_le _)
  have c := hr.count; have w := hr.work
  simp only [Array.length_toList, List.size_toArray, List.length_nil] at c w
  obtain ⟨q, eq, q1, q2, q3⟩ := dot_ok hs hd style limit hr.lines hr.some
  obtain ⟨b, eb, b1, b2, b3, b4⟩ := place_ok hs hd style m limit q.2 q1
  refine ⟨b, ?_, b1, by rw [b2, q2]; exact hr.few, by omega, by rw [b2]; exact b3, ?_⟩
  · unfold compose
    unfold Style.most at er
    simp only [er, eq, eb, Option.bind_eq_bind, Option.bind_some]
  · have : (2 * b.lines.size + 1) * dots.codes.size = b.lines.size * dots.codes.size + (b.lines.size + 1) * dots.codes.size := by
      rw [← Nat.add_mul]; congr 1; omega
    rw [this, b2]
    rw [q2] at b4 ⊢
    omega
