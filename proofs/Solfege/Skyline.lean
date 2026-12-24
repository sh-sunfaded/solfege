/-!
# 板に四角を詰める (`Skyline`)

字形の絵を板に写すのは C の関数で、書く場所を確かめない。ここで決めた場所がはみ出していれば、そのままメモリを壊す。示すのは

* `place` が返す場所は、必ず板の中に収まる (`place_ok`)
* 返した場所は、前に置いたものと重ならない (`history_ok`)
* 覚えておく段の数は板の幅以下で、1 回に見る段の数は幅の 2 乗以下 (どんな順で詰めても、手間と使うメモリが限られる)

段の並びは、実装では配列の先頭 n 個、ここでは列で表す。
-/
namespace Solfege.Skyline

/-- 段の始まりの x と、高さ。次の段の始まり (最後は板の端) まで続く。 -/
abbrev Seg := Nat × Nat

/-- `place` の内側のループ: right の手前で始まる段を見て、いちばん高い所と、見た段の数を返す。 -/
def highest (right : Nat) : Nat → List Seg → Nat × Nat
  | y, [] => (y, 0)
  | y, (x', y') :: s =>
    if x' < right then
      let r := highest right (max y y') s
      (r.1, r.2 + 1)
    else (y, 0)

/-- いちばん低く置ける所。まだなければ `start` が `none` で、`y` は板の高さ。 -/
structure Best where
  start : Option Nat
  y     : Nat
  steps : Nat

/-- `place` の外側のループ。 -/
def search (size w h : Nat) : List Seg → Best → Best
  | [], b => b
  | (x, y) :: s, b =>
    if x + w ≤ size then
      let r := highest (x + w) y s
      let steps := b.steps + r.2 + 1
      search size w h s (if r.1 + h ≤ size ∧ r.1 < b.y then ⟨some x, r.1, steps⟩ else { b with steps := steps })
    else b

/-- `raise` の最初のループ: right の手前で始まる段を飛ばす。最後に飛ばした段の高さと、残り。 -/
def skip (right : Nat) : Nat → List Seg → Nat × List Seg
  | y, [] => (y, [])
  | y, (x', y') :: s => if x' < right then skip right y' s else (y, (x', y') :: s)

/-- 残りの段の始まり。なければ板の端。 -/
def next (size : Nat) : List Seg → Nat
  | [] => size
  | (x, _) :: _ => x

/-- x で始まる段から right までを、高さ top の 1 段にする。 -/
def raise (size x right top : Nat) : List Seg → List Seg
  | [] => []
  | (x', y') :: s =>
    if x' = x then
      let r := skip right y' s
      (x', top) :: (if right < next size r.2 then (right, r.1) :: r.2 else r.2)
    else (x', y') :: raise size x right top s

/-- 空の板。 -/
def empty : List Seg := [(0, 0)]

/-- w × h を置く。置いた左上の角 (入らなければ `none`) と、段の並び、見た段の数。 -/
def place (size : Nat) (s : List Seg) (w h : Nat) : Option (Nat × Nat) × List Seg × Nat :=
  let b := search size w h s ⟨none, size, 0⟩
  match b.start with
  | none => (none, s, b.steps)
  | some x => (some (x, b.y), raise size x (x + w) (b.y + h) s, b.steps)

/-- 段が lo 以上の所から左から順に並び、板の中にある。 -/
def Wf (size : Nat) : Nat → List Seg → Prop
  | _, [] => True
  | lo, (x, y) :: s => lo ≤ x ∧ x < size ∧ y ≤ size ∧ Wf size (x + 1) s

/-- いつでも成り立っていること。 -/
def Ok (size : Nat) (s : List Seg) : Prop := Wf size 0 s ∧ ∃ y t, s = (0, y) :: t

/-- 列 c の高さ。d は、どの段もまだ始まっていないときの値。 -/
def height (c : Nat) : Nat → List Seg → Nat
  | d, [] => d
  | d, (x, y) :: s => if x ≤ c then height c y s else d

theorem Wf.mono {size lo lo' : Nat} {s : List Seg} (h : Wf size lo s) (hl : lo' ≤ lo) : Wf size lo' s := by
  cases s with
  | nil => trivial
  | cons a s => exact ⟨Nat.le_trans hl h.1, h.2⟩

theorem Wf.length {size lo : Nat} {s : List Seg} (h : Wf size lo s) : s.length ≤ size - lo := by
  induction s generalizing lo with
  | nil => simp
  | cons a s ih =>
    obtain ⟨h1, h2, _, h4⟩ := h
    have := ih h4
    simp only [List.length_cons]; omega

/-- どの段もまだ始まっていない列。 -/
theorem height_low {size lo c d : Nat} {s : List Seg} (h : Wf size lo s) (hc : c < lo) : height c d s = d := by
  cases s with
  | nil => rfl
  | cons a s => simp only [height]; rw [ite_eq_right]; have := h.1; omega

theorem empty_ok {size : Nat} (h : 0 < size) : Ok size empty := by
  refine ⟨?_, _, _, rfl⟩
  simp [empty, Wf, h]

/-! ### 場所を探す -/

theorem highest_ge (right y : Nat) (s : List Seg) : y ≤ (highest right y s).1 := by
  induction s generalizing y with
  | nil => exact Nat.le_refl _
  | cons a s ih =>
    simp only [highest]
    split
    · exact Nat.le_trans (Nat.le_max_left _ _) (ih _)
    · exact Nat.le_refl _

/-- 見た範囲の、どの列よりも低くない。 -/
theorem highest_height {size lo right : Nat} {s : List Seg} (y : Nat) (h : Wf size lo s) {c : Nat} (hc : c < right) :
    height c y s ≤ (highest right y s).1 := by
  induction s generalizing y lo with
  | nil => exact Nat.le_refl _
  | cons a s ih =>
    obtain ⟨_, _, _, h4⟩ := h
    simp only [highest, height]
    by_cases hx : a.1 < right
    · rw [ite_eq_left hx]
      split
      · refine Nat.le_trans ?_ (ih (max y a.2) h4)
        -- 高さは、始めの値について単調
        have mono : ∀ (s : List Seg) {d d' : Nat}, d ≤ d' → height c d s ≤ height c d' s := by
          intro s
          induction s with
          | nil => intro d d' h; exact h
          | cons b s _ => intro d d' h; simp only [height]; split; exact Nat.le_refl _; exact h
        exact mono s (Nat.le_max_right _ _)
      · exact Nat.le_trans (Nat.le_max_left _ _) (highest_ge _ _ _)
    · rw [ite_eq_right hx, ite_eq_right (by omega)]
      exact Nat.le_refl _

/-- 幅の中にある段は、幅の数より多くない。 -/
theorem highest_steps {size lo right : Nat} {s : List Seg} (y : Nat) (h : Wf size lo s) : (highest right y s).2 ≤ right - lo := by
  induction s generalizing y lo with
  | nil => simp [highest]
  | cons a s ih =>
    obtain ⟨h1, _, _, h4⟩ := h
    simp only [highest]
    split
    · have := ih (max y a.2) h4
      simp only; omega
    · simp

/-- 見つけた場所の性質: どれかの段の始まりで、板に収まり、そこの列はどれも置く高さ以下。 -/
def Good (size w h : Nat) (s : List Seg) (d : Nat) (b : Best) : Prop :=
  ∀ x, b.start = some x →
    x + w ≤ size ∧ b.y + h ≤ size ∧ (∃ y, (x, y) ∈ s) ∧ ∀ c, x ≤ c → c < x + w → height c d s ≤ b.y

theorem search_ok {size w h lo : Nat} {s : List Seg} {b : Best} (hs : Wf size lo s) (hw : 0 < w) :
    let r := search size w h s b
    r.steps ≤ b.steps + s.length * w ∧ (r.start = b.start ∧ r.y = b.y ∨ ∀ d, Good size w h s d r) := by
  induction s generalizing b lo with
  | nil => simp [search]
  | cons a s ih =>
    obtain ⟨h1, h2, h3, h4⟩ := hs
    simp only [search]
    by_cases hx : a.1 + w ≤ size
    · rw [ite_eq_left hx]
      have hk := highest_steps (right := a.1 + w) a.2 h4
      have hk : (highest (a.1 + w) a.2 s).2 + 1 ≤ w := by omega
      have low : ∀ {x d : Nat} {y : Nat}, (x, y) ∈ s → ∀ c, x ≤ c → height c d (a :: s) = height c a.2 s := by
        intro x d y hm c hc
        have : ∀ {lo : Nat} {s : List Seg}, Wf size lo s → ∀ p ∈ s, lo ≤ p.1 := by
          intro lo s h p hp
          induction s generalizing lo with
          | nil => cases hp
          | cons q s ih =>
            obtain ⟨g1, _, _, g4⟩ := h
            cases hp with
            | head => exact g1
            | tail _ hp => have := ih g4 hp; omega
        have := this h4 _ hm
        simp only at this
        simp only [height]
        rw [ite_eq_left (by omega)]
      have key : ∀ b' : Best, b'.steps = b.steps + (highest (a.1 + w) a.2 s).2 + 1 →
          (search size w h s b').steps ≤ b.steps + (a :: s).length * w := by
        intro b' e
        have := (ih (b := b') h4).1
        simp only [List.length_cons, Nat.add_mul, Nat.one_mul]
        omega
      have found : ∀ b' : Best, (∀ d, Good size w h s d (search size w h s b')) → ∀ d, Good size w h (a :: s) d (search size w h s b') := by
        intro b' hg d x hx'
        obtain ⟨g1, g2, ⟨y, g3⟩, g4⟩ := hg a.2 x hx'
        exact ⟨g1, g2, ⟨y, List.mem_cons_of_mem _ g3⟩, fun c c1 c2 => by rw [low g3 c c1]; exact g4 c c1 c2⟩
      by_cases hb : (highest (a.1 + w) a.2 s).1 + h ≤ size ∧ (highest (a.1 + w) a.2 s).1 < b.y
      · rw [ite_eq_left hb]
        refine ⟨key _ rfl, .inr ?_⟩
        rcases (ih (b := ⟨some a.1, (highest (a.1 + w) a.2 s).1, b.steps + (highest (a.1 + w) a.2 s).2 + 1⟩) h4).2 with ⟨e1, e2⟩ | hg
        · intro d x hx'
          rw [e1] at hx'
          cases hx'
          rw [e2]
          refine ⟨hx, hb.1, ⟨a.2, List.mem_cons_self ..⟩, fun c c1 c2 => ?_⟩
          simp only [height]
          rw [ite_eq_left c1]
          exact highest_height _ h4 c2
        · exact found _ hg
      · rw [ite_eq_right hb]
        refine ⟨key _ rfl, ?_⟩
        rcases (ih (b := { b with steps := b.steps + (highest (a.1 + w) a.2 s).2 + 1 }) h4).2 with ⟨e1, e2⟩ | hg
        · exact .inl ⟨e1, e2⟩
        · exact .inr (found _ hg)
    · rw [ite_eq_right hx]
      exact ⟨Nat.le_add_right _ _, .inl ⟨rfl, rfl⟩⟩

/-! ### 段をならす -/

theorem skip_ok {size lo right y : Nat} {s : List Seg} (h : Wf size lo s) (hy : y ≤ size) (hr : lo ≤ right) :
    let r := skip right y s
    r.1 ≤ size ∧ Wf size right r.2 ∧ ∀ c, right ≤ c → height c y s = height c r.1 r.2 := by
  induction s generalizing y lo with
  | nil => exact ⟨hy, trivial, fun _ _ => rfl⟩
  | cons a s ih =>
    obtain ⟨h1, h2, h3, h4⟩ := h
    simp only [skip]
    by_cases hx : a.1 < right
    · rw [ite_eq_left hx]
      obtain ⟨g1, g2, g3⟩ := ih (y := a.2) h4 h3 (by omega)
      refine ⟨g1, g2, fun c hc => ?_⟩
      simp only [height]
      rw [ite_eq_left (by omega)]
      exact g3 c hc
    · rw [ite_eq_right hx]
      exact ⟨hy, ⟨by omega, h2, h3, h4⟩, fun _ _ => rfl⟩

theorem next_ok {size lo : Nat} {s : List Seg} (h : Wf size lo s) (hl : lo ≤ size) : lo ≤ next size s ∧ next size s ≤ size := by
  cases s with
  | nil => exact ⟨hl, Nat.le_refl _⟩
  | cons a s => exact ⟨h.1, Nat.le_of_lt h.2.1⟩

theorem raise_ok {size lo x right top : Nat} {s : List Seg} (h : Wf size lo s) (hx : x < right) (hr : right ≤ size) (ht : top ≤ size)
    (hm : ∃ y, (x, y) ∈ s) :
    Wf size lo (raise size x right top s) ∧
      (∀ c d, c < size → height c d (raise size x right top s) = if x ≤ c ∧ c < right then top else height c d s) ∧
      (∀ y t, s = (0, y) :: t → ∃ y' t', raise size x right top s = (0, y') :: t') := by
  induction s generalizing lo with
  | nil => obtain ⟨_, hm⟩ := hm; cases hm
  | cons a s ih =>
    obtain ⟨h1, h2, h3, h4⟩ := h
    simp only [raise]
    by_cases he : a.1 = x
    · rw [ite_eq_left he]
      obtain ⟨g1, g2, g3⟩ := skip_ok (right := right) h4 h3 (by omega)
      have hn := next_ok g2 hr
      generalize skip right a.2 s = r at *
      have rest : ∀ c d, right ≤ c → c < size →
          height c d (if right < next size r.2 then (right, r.1) :: r.2 else r.2) = height c r.1 r.2 := by
        intro c d hc hc'
        split
        · simp only [height]; rw [ite_eq_left hc]
        · rename_i hge
          cases hr2 : r.2 with
          | nil => rw [hr2] at hge; simp only [next] at hge; omega
          | cons b t =>
            rw [hr2] at hge; simp only [next] at hge
            simp only [height]
            rw [ite_eq_left (by omega), ite_eq_left (by omega)]
      have wf : Wf size right (if right < next size r.2 then (right, r.1) :: r.2 else r.2) := by
        split
        · refine ⟨Nat.le_refl _, by omega, g1, ?_⟩
          cases hr2 : r.2 with
          | nil => trivial
          | cons b t =>
            rename_i hlt
            rw [hr2] at hlt g2
            simp only [next] at hlt
            exact ⟨hlt, g2.2⟩
        · exact g2
      generalize (if right < next size r.2 then (right, r.1) :: r.2 else r.2) = tail at *
      refine ⟨⟨h1, h2, ht, wf.mono (by omega)⟩, ?_, ?_⟩
      · intro c d hc
        simp only [height]
        by_cases h5 : x ≤ c
        · have h7 : a.1 ≤ c := by omega
          by_cases h6 : c < right
          · rw [ite_eq_left h7, ite_eq_left (show x ≤ c ∧ c < right from ⟨h5, h6⟩)]
            exact height_low wf h6
          · rw [ite_eq_left h7, ite_eq_right (show ¬ (x ≤ c ∧ c < right) by omega), ite_eq_left h7, rest c _ (by omega) hc, g3 c (by omega)]
        · have h7 : ¬ a.1 ≤ c := by omega
          rw [ite_eq_right h7, ite_eq_right (show ¬ (x ≤ c ∧ c < right) by omega), ite_eq_right h7]
      · intro y t e
        cases e
        exact ⟨_, _, rfl⟩
    · rw [ite_eq_right he]
      have hm' : ∃ y, (x, y) ∈ s := by
        obtain ⟨y, hm⟩ := hm
        cases hm with
        | head => exact absurd rfl he
        | tail _ hm => exact ⟨y, hm⟩
      obtain ⟨g1, g2, _⟩ := ih h4 hm'
      refine ⟨⟨h1, h2, h3, g1⟩, ?_, ?_⟩
      · intro c d hc
        have : ∀ {lo : Nat} {s : List Seg}, Wf size lo s → ∀ p ∈ s, lo ≤ p.1 := by
          intro lo s h p hp
          induction s generalizing lo with
          | nil => cases hp
          | cons q s ih =>
            obtain ⟨g1, _, _, g4⟩ := h
            cases hp with
            | head => exact g1
            | tail _ hp => have := ih g4 hp; omega
        obtain ⟨y, hm'⟩ := hm'
        have hax := this h4 _ hm'
        simp only at hax
        simp only [height]
        by_cases hc' : a.1 ≤ c
        · rw [ite_eq_left hc', ite_eq_left hc', g2 c _ hc]
        · rw [ite_eq_right hc', ite_eq_right hc', ite_eq_right (by omega)]
      · intro y t e
        cases e
        exact ⟨_, _, rfl⟩

/-- **置く場所は必ず板の中で、そこにはまだ何もない。段の数と、見る段の数にも上限がある。** -/
theorem place_ok {size w h : Nat} {s : List Seg} (hs : Ok size s) (hw : 0 < w) :
    let r := place size s w h
    Ok size r.2.1 ∧ r.2.1.length ≤ size ∧ r.2.2 ≤ size * w ∧
      (r.1 = none → r.2.1 = s) ∧
      ∀ x y, r.1 = some (x, y) → x + w ≤ size ∧ y + h ≤ size ∧
        ∀ c, c < size → height c 0 r.2.1 = (if x ≤ c ∧ c < x + w then y + h else height c 0 s) ∧ (x ≤ c → c < x + w → height c 0 s ≤ y) := by
  obtain ⟨h1, h2⟩ := hs
  have hl := h1.length
  obtain ⟨g1, g2⟩ := search_ok (h := h) (b := ⟨none, size, 0⟩) h1 hw
  have hk : (search size w h s ⟨none, size, 0⟩).steps ≤ size * w :=
    Nat.le_trans g1 (by simp only [Nat.zero_add]; exact Nat.mul_le_mul_right _ (by omega))
  simp only [place]
  generalize search size w h s ⟨none, size, 0⟩ = b at *
  cases e : b.start with
  | none =>
    refine ⟨⟨h1, h2⟩, by simpa using hl, hk, fun _ => rfl, ?_⟩
    intro x y e'; cases e'
  | some x =>
    have hg : ∀ d, Good size w h s d b := by
      rcases g2 with ⟨e1, _⟩ | hg
      · rw [e] at e1; cases e1
      · exact hg
    obtain ⟨c1, c2, c3, _⟩ := hg 0 x e
    obtain ⟨r1, r2, r3⟩ := raise_ok (top := b.y + h) (right := x + w) h1 (by omega) c1 c2 c3
    obtain ⟨y0, t, h2⟩ := h2
    refine ⟨⟨r1, r3 _ _ h2⟩, ?_, hk, ?_, ?_⟩
    · have := r1.length; simp only; omega
    · intro e'; cases e'
    · intro x' y' e'
      cases e'
      exact ⟨c1, c2, fun c hc => ⟨r2 c 0 hc, fun a b => (hg 0 _ e).2.2.2 c a b⟩⟩

/-! ### 何度も置く -/

/-- 置いた四角: x, y, 幅, 高さ -/
abbrev Rect := Nat × Nat × Nat × Nat

/-- 重なっていない。 -/
def Apart (a b : Rect) : Prop :=
  a.1 + a.2.2.1 ≤ b.1 ∨ b.1 + b.2.2.1 ≤ a.1 ∨ a.2.1 + a.2.2.2 ≤ b.2.1 ∨ b.2.1 + b.2.2.2 ≤ a.2.1

/-- 空の板から、sizes の順に置いていく。置けたものの一覧 (新しい順) と、段の並び。 -/
def history (size : Nat) : List (Nat × Nat) → List Rect × List Seg
  | [] => ([], empty)
  | (w, h) :: rest =>
    let (done, s) := history size rest
    let r := place size s w h
    match r.1 with
    | none => (done, r.2.1)
    | some (x, y) => ((x, y, w, h) :: done, r.2.1)

/-- **何をどの順で置いても、置いたものは板の中にあり、互いに重ならない。** -/
theorem history_ok {size : Nat} (hs : 0 < size) (sizes : List (Nat × Nat)) (hw : ∀ p ∈ sizes, 0 < p.1) :
    let r := history size sizes
    Ok size r.2 ∧ (∀ a ∈ r.1, a.1 + a.2.2.1 ≤ size ∧ a.2.1 + a.2.2.2 ≤ size) ∧ r.1.Pairwise Apart := by
  suffices h : Ok size (history size sizes).2 ∧
      (∀ a ∈ (history size sizes).1, 0 < a.2.2.1 ∧ a.1 + a.2.2.1 ≤ size ∧ a.2.1 + a.2.2.2 ≤ size ∧
        ∀ c, a.1 ≤ c → c < a.1 + a.2.2.1 → a.2.1 + a.2.2.2 ≤ height c 0 (history size sizes).2) ∧
      (history size sizes).1.Pairwise Apart from
    ⟨h.1, fun a ha => ⟨(h.2.1 a ha).2.1, (h.2.1 a ha).2.2.1⟩, h.2.2⟩
  induction sizes with
  | nil => exact ⟨empty_ok hs, fun a ha => by simp [history] at ha, by simp [history]⟩
  | cons p rest ih =>
    obtain ⟨w, h⟩ := p
    obtain ⟨i1, i2, i3⟩ := ih fun q hq => hw q (List.mem_cons_of_mem _ hq)
    have hw : 0 < w := hw (w, h) (List.mem_cons_self ..)
    obtain ⟨p1, _, _, p4, p5⟩ := place_ok (h := h) i1 hw
    simp only [history]
    generalize history size rest = old at *
    generalize place size old.2 w h = r at *
    cases e : r.1 with
    | none => rw [p4 e]; exact ⟨i1, i2, i3⟩
    | some at' =>
      obtain ⟨x, y⟩ := at'
      obtain ⟨q1, q2, q3⟩ := p5 x y e
      refine ⟨p1, ?_, ?_⟩
      · intro a ha
        cases ha with
        | head => exact ⟨hw, q1, q2, fun c c1 c2 => by simp only at c1 c2; rw [(q3 c (by omega)).1, ite_eq_left ⟨c1, c2⟩]; exact Nat.le_refl _⟩
        | tail _ ha =>
          obtain ⟨a1, a2, a3, a4⟩ := i2 a ha
          refine ⟨a1, a2, a3, fun c c1 c2 => ?_⟩
          obtain ⟨q4, q5⟩ := q3 c (by omega)
          have := a4 c c1 c2
          rw [q4]
          split
          · rename_i hh; have := q5 hh.1 hh.2; omega
          · exact this
      · refine List.pairwise_cons.2 ⟨fun b hb => ?_, i3⟩
        obtain ⟨b1, b2, b3, b4⟩ := i2 b hb
        simp only [Apart]
        -- 横に重なっていれば、その列で上下に分かれている
        by_cases h1 : x + w ≤ b.1
        · exact .inl h1
        by_cases h2 : b.1 + b.2.2.1 ≤ x
        · exact .inr (.inl h2)
        refine .inr (.inr (.inr ?_))
        have k1 := b4 (max x b.1) (by omega) (by omega)
        have k2 := (q3 (max x b.1) (by omega)).2 (by omega) (by omega)
        omega

end Solfege.Skyline
