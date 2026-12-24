/-!
# 入力の置き場 (`InputQueue`)

フレームの外で届いた入力は、次のフレームまで溜めておく。いっぱいになったら、続けて届いた移動とホイールだけをまとめて場所を空ける。
示すのは、どんな入力がどんな順に、いくつ届いても

* 溜まるのは上限まで
* ボタンとキーは、1 つも消えず、順も変わらない (消えると、押しっぱなしになる)。どのボタンも、押したときのポインタの位置が変わらない
* 受け取った数 = 取り出した数 + まだ溜まっている数 + まとめて消えた数
* 溜めた入力は、どれも 1 つずつ、届いた順に結果が返る。画面の要素を調べ直す (`route`) のは、移動以外の数 × 2 + 1 回まで
  (位置として読めない移動の分だけ増える)
-/
namespace Solfege.Input

structure Wheel (F : Type) where
  x    : F
  y    : F
  dx   : F
  dy   : F
  /-- `WheelUnit` -/
  unit : Nat
  mods : Nat

/-- 位置と修飾キー -/
abbrev Move (F : Type) := F × F × Nat

/-- 入力。ボタン・キー・ウィンドウの出入りは、まとめないので区別しない。 -/
inductive Item (F : Type) where
  | move (m : Move F)
  | wheel (w : Wheel F)
  | key (k : Nat)

variable {F : Type}

/-! ### まとめる -/

/-- `compact` の途中 -/
structure Gather (F : Type) where
  out    : Array (Item F) := #[]
  wheels : Array (Wheel F) := #[]
  move   : Option (Move F) := none

/-- まだ出していない移動とホイール -/
def Gather.held (g : Gather F) : List (Item F) := g.wheels.toList.map .wheel ++ (g.move.map Item.move).toList

def Gather.flush (g : Gather F) : Gather F := { out := g.out ++ g.wheels.map .wheel ++ (g.move.map Item.move).toArray }

/-- 同じ単位と修飾キーのものがあれば足し、なければ後ろに置く。 -/
def merge (add : F → F → F) (wheels : Array (Wheel F)) (w : Wheel F) : Array (Wheel F) :=
  match wheels.findFinIdx? fun v => v.unit == w.unit && v.mods == w.mods with
  | some i => wheels.set i { w with dx := add wheels[i].dx w.dx, dy := add wheels[i].dy w.dy }
  | none => wheels.push w

def Gather.take (add : F → F → F) (g : Gather F) : Item F → Gather F
  | .move m => { g with move := some m }
  | .wheel w => { g with wheels := merge add g.wheels w }
  | .key k => { g.flush with out := g.flush.out.push (.key k) }

/-- `compact` -/
def compact (add : F → F → F) (q : Array (Item F)) : Array (Item F) := (q.foldl (Gather.take add) {}).flush.out

/-! ### 置き場 -/

structure Queue (F : Type) where
  items  : Array (Item F) := #[]
  merged : Nat := 0

def Queue.compact (add : F → F → F) (q : Queue F) : Queue F :=
  let out := Input.compact add q.items
  { items := out, merged := q.merged + (q.items.size - out.size) }

/-- `push`。受け取れなければ `false` -/
def Queue.push (add : F → F → F) (cap : Nat) (q : Queue F) (e : Item F) : Queue F × Bool :=
  let q := if q.items.size ≥ cap then q.compact add else q
  if q.items.size ≥ cap then (q, false) else ({ q with items := q.items.push e }, true)

/-- `pop` -/
def Queue.pop (q : Queue F) : Option (Item F) × Queue F := (q.items[0]?, { q with items := q.items.extract 1 })

/-! ### 溜めた入力の処理 -/

/-- x が移動で、すぐ後にも移動が届いているか。位置として読めない移動は、前の位置を消さない。 -/
def superseded (ok : F → Bool) : Item F → Option (Item F) → Bool
  | .move _, some (.move (x, y, _)) => ok x && ok y
  | _, _ => false

structure Drain (σ F : Type) where
  st      : σ
  handled : Array (Item F × Bool) := #[]
  /-- まだ結果の決まっていない移動の始まり -/
  start   : Nat := 0
  /-- 画面の要素を調べ直した回数 -/
  routed  : Nat := 0

/-- start から後ろの n 個を、使ったことにする。 -/
def mark : Nat → Nat → Array (Item F × Bool) → Option (Array (Item F × Bool))
  | 0, _, h => some h
  | n + 1, i, h => if hi : i < h.size then mark n (i + 1) (h.set i (h[i].1, true)) else none

/-- `drain` -/
def drain {σ : Type} (ok : F → Bool) (route : σ → Item F → σ × Bool) : List (Item F) → Drain σ F → Option (Drain σ F)
  | [], d => some d
  | x :: rest, d =>
    let handled := d.handled.push (x, false)
    if superseded ok x rest.head? then drain ok route rest { d with handled }
    else
      let r := route d.st x
      (if r.2 then mark (handled.size - d.start) d.start handled else some handled).bind fun handled =>
        drain ok route rest { st := r.1, handled, start := handled.size, routed := d.routed + 1 }

/-! ## 証明 -/

def Item.isKey : Item F → Bool
  | .key _ => true
  | _ => false

/-- 見終わったときのポインタの位置 -/
def last (p : Option (Move F)) : List (Item F) → Option (Move F)
  | [] => p
  | .move m :: l => last (some m) l
  | .wheel _ :: l => last p l
  | .key _ :: l => last p l

/-- ボタンとキーを、そのときのポインタの位置と一緒に、届いた順に並べたもの -/
def keys (p : Option (Move F)) : List (Item F) → List (Option (Move F) × Nat)
  | [] => []
  | .move m :: l => keys (some m) l
  | .wheel _ :: l => keys p l
  | .key k :: l => (p, k) :: keys p l

theorem last_append (p : Option (Move F)) (a b : List (Item F)) : last p (a ++ b) = last (last p a) b := by
  induction a generalizing p with
  | nil => rfl
  | cons x a ih => cases x <;> simp [last, ih]

theorem keys_append (p : Option (Move F)) (a b : List (Item F)) : keys p (a ++ b) = keys p a ++ keys (last p a) b := by
  induction a generalizing p with
  | nil => rfl
  | cons x a ih => cases x <;> simp [last, keys, ih]

theorem last_wheels (p : Option (Move F)) (ws : List (Wheel F)) : last p (ws.map .wheel) = p := by
  induction ws with
  | nil => rfl
  | cons w ws ih => simpa [last] using ih

theorem keys_wheels (p : Option (Move F)) (ws : List (Wheel F)) : keys p (ws.map .wheel) = [] := by
  induction ws with
  | nil => rfl
  | cons w ws ih => simpa [keys] using ih

theorem last_held (p : Option (Move F)) (g : Gather F) : last p g.held = g.move.or p := by
  unfold Gather.held
  rw [last_append, last_wheels]
  cases g.move <;> rfl

theorem keys_held (p : Option (Move F)) (g : Gather F) : keys p g.held = [] := by
  unfold Gather.held
  rw [keys_append, keys_wheels]
  cases g.move <;> rfl

theorem flush_out (g : Gather F) : g.flush.out.toList = g.out.toList ++ g.held := by
  cases h : g.move <;> simp [Gather.flush, Gather.held, h]

theorem merge_size (add : F → F → F) (ws : Array (Wheel F)) (w : Wheel F) : (merge add ws w).size ≤ ws.size + 1 := by
  unfold merge
  split <;> simp

/-- まとめている途中で成り立っていること。l はもう見たもの。 -/
structure Gather.Ok (g : Gather F) (l : List (Item F)) : Prop where
  size : g.out.size + g.wheels.size + g.move.toList.length ≤ l.length
  keys : ∀ p, Input.keys p g.out.toList = Input.keys p l
  last : ∀ p, g.move.or (Input.last p g.out.toList) = Input.last p l

theorem take_ok (add : F → F → F) {g : Gather F} {l : List (Item F)} (h : g.Ok l) (x : Item F) : (g.take add x).Ok (l ++ [x]) := by
  cases x with
  | move m =>
    refine ⟨?_, fun p => ?_, fun p => ?_⟩
    · have := h.size
      simp only [Gather.take, Option.toList_some, List.length_cons, List.length_nil, List.length_append] at this ⊢
      omega
    · rw [keys_append, ← h.keys]; simp [Gather.take, Input.keys]
    · rw [last_append]; simp [Gather.take, Input.last]
  | wheel w =>
    refine ⟨?_, fun p => ?_, fun p => ?_⟩
    · have := h.size
      have := merge_size add g.wheels w
      simp only [Gather.take, List.length_append, List.length_cons, List.length_nil] at this ⊢
      omega
    · rw [keys_append, ← h.keys]; simp [Gather.take, Input.keys]
    · rw [last_append, ← h.last]; simp [Gather.take, Input.last]
  | key k =>
    have ho : (g.take add (.key k)).out.toList = g.out.toList ++ g.held ++ [.key k] := by simp [Gather.take, flush_out]
    refine ⟨?_, fun p => ?_, fun p => ?_⟩
    · have := h.size
      have e : (g.take add (.key k)).out.size = g.out.size + (g.wheels.size + g.move.toList.length) + 1 := by
        rw [← Array.length_toList, ho]
        cases hm : g.move <;> simp [Gather.held, hm] <;> omega
      rw [e]
      simp only [Gather.take, Gather.flush, List.length_append, List.length_cons, List.length_nil, List.size_toArray, Option.toList_none]
      omega
    · rw [ho, keys_append, keys_append, keys_held, List.append_nil, keys_append, h.keys, last_append, last_held, h.last]
    · rw [ho, last_append, last_append, last_held, h.last, last_append]
      rfl

theorem gather_ok (add : F → F → F) : ∀ (xs l : List (Item F)) {g : Gather F}, g.Ok l → (xs.foldl (Gather.take add) g).Ok (l ++ xs)
  | [], l, g, h => by simpa using h
  | x :: xs, l, g, h => by
    have := gather_ok add xs (l ++ [x]) (take_ok add h x)
    simpa using this

/-- **まとめても、数は増えず、ボタンとキーは 1 つも消えず、順も、そのときのポインタの位置も変わらない。** -/
theorem compact_ok (add : F → F → F) (q : Array (Item F)) :
    (compact add q).size ≤ q.size ∧ (∀ p, keys p (compact add q).toList = keys p q.toList) ∧ ∀ p, last p (compact add q).toList = last p q.toList := by
  have h : (q.toList.foldl (Gather.take add) {}).Ok ([] ++ q.toList) := gather_ok add q.toList [] ⟨by simp, fun _ => rfl, fun _ => rfl⟩
  rw [List.nil_append, Array.foldl_toList] at h
  unfold compact
  refine ⟨?_, fun p => ?_, fun p => ?_⟩
  · have := h.size
    rw [← Array.length_toList, flush_out]
    generalize q.foldl (Gather.take add) {} = g at this ⊢
    cases hm : g.move <;> simp [Gather.held, hm] at this ⊢ <;> omega
  · rw [flush_out, keys_append, keys_held, List.append_nil, h.keys]
  · rw [flush_out, last_append, last_held, h.last]

/-! ### 使い方の全体 -/

inductive Op (F : Type) where
  | push (e : Item F)
  | pop
  /-- `takeMerged` -/
  | settle

/-- 外から見た様子: 受け取ったもの、取り出したもの、まとめて消えたと知らせた数 -/
structure Seen (F : Type) where
  taken  : List (Item F) := []
  popped : List (Item F) := []
  told   : Nat := 0

def step (add : F → F → F) (cap : Nat) (s : Queue F × Seen F) : Op F → Queue F × Seen F
  | .push e =>
    let r := s.1.push add cap e
    (r.1, if r.2 then { s.2 with taken := s.2.taken ++ [e] } else s.2)
  | .pop => (s.1.pop.2, { s.2 with popped := s.2.popped ++ s.1.pop.1.toList })
  | .settle => ({ s.1 with merged := 0 }, { s.2 with told := s.2.told + s.1.merged })

def run (add : F → F → F) (cap : Nat) (ops : List (Op F)) : Queue F × Seen F := ops.foldl (step add cap) ({}, {})

/-- いつでも成り立っていること -/
structure Ok (cap : Nat) (s : Queue F × Seen F) : Prop where
  size  : s.1.items.size ≤ cap
  /-- 受け取った数 = 取り出した数 + 溜まっている数 + まとめて消えた数 -/
  count : s.2.taken.length = s.2.popped.length + s.1.items.size + s.1.merged + s.2.told
  /-- ボタンとキーは、取り出したものと溜まっているものを合わせると、受け取ったものと同じ -/
  keys  : ∀ p, Input.keys p (s.2.popped ++ s.1.items.toList) = Input.keys p s.2.taken
  last  : ∀ p, Input.last p (s.2.popped ++ s.1.items.toList) = Input.last p s.2.taken

theorem compacted {cap : Nat} (add : F → F → F) {q : Queue F} {o : Seen F} (h : Ok cap (q, o)) : Ok cap (q.compact add, o) := by
  obtain ⟨a, b, c⟩ := compact_ok add q.items
  refine ⟨Nat.le_trans a h.size, ?_, fun p => ?_, fun p => ?_⟩
  · have := h.count
    simp only [Queue.compact] at this ⊢
    omega
  · rw [← h.keys, keys_append, keys_append]; simp only [Queue.compact, b]
  · rw [← h.last, last_append, last_append]; simp only [Queue.compact, c]

theorem step_ok {cap : Nat} (add : F → F → F) {s : Queue F × Seen F} (h : Ok cap s) (op : Op F) : Ok cap (step add cap s op) := by
  obtain ⟨q, o⟩ := s
  cases op with
  | push e =>
    have h1 : Ok cap ((if q.items.size ≥ cap then q.compact add else q), o) := by
      split
      · exact compacted add h
      · exact h
    simp only [step, Queue.push]
    generalize (if q.items.size ≥ cap then q.compact add else q) = q1 at h1
    by_cases hc : q1.items.size ≥ cap
    · simp only [hc, ite_true]
      exact h1
    · simp only [hc, ite_false, ite_true]
      refine ⟨by simp only [Array.size_push]; omega, ?_, fun p => ?_, fun p => ?_⟩
      · have := h1.count
        simp only [Array.size_push, List.length_append, List.length_cons, List.length_nil] at this ⊢
        omega
      · have hk := h1.keys p
        have hl := h1.last p
        simp only at hk hl
        rw [Array.toList_push, ← List.append_assoc, keys_append, hk, hl, ← keys_append]
      · have hl := h1.last p
        simp only at hl
        rw [Array.toList_push, ← List.append_assoc, last_append, hl, ← last_append]
  | pop =>
    have e : (q.items[0]?).toList ++ (q.items.extract 1).toList = q.items.toList := by
      rw [← Array.getElem?_toList]
      cases hq : q.items.toList with
      | nil => simp [hq]
      | cons x xs =>
        have : q.items.size = xs.length + 1 := by rw [← Array.length_toList, hq]; simp
        simp [hq, this]
    have hs : (q.items[0]?).toList.length + (q.items.extract 1).size = q.items.size := by
      have := congrArg List.length e
      simpa using this
    refine ⟨?_, ?_, fun p => ?_, fun p => ?_⟩
    · have := h.size
      simp only [step, Queue.pop] at this ⊢
      omega
    · have := h.count
      simp only [step, Queue.pop, List.length_append] at this ⊢
      omega
    · simp only [step, Queue.pop]
      rw [List.append_assoc, e]
      exact h.keys p
    · simp only [step, Queue.pop]
      rw [List.append_assoc, e]
      exact h.last p
  | settle =>
    refine ⟨h.size, ?_, h.keys, h.last⟩
    have := h.count
    simp only [step] at this ⊢
    omega

/-- **どんな入力がどんな順に届いても、溜まるのは cap 個までで、ボタンとキーは 1 つも消えない。** -/
theorem run_ok (add : F → F → F) (cap : Nat) (ops : List (Op F)) : Ok cap (run add cap ops) := by
  have go : ∀ (ops : List (Op F)) (s : Queue F × Seen F), Ok cap s → Ok cap (ops.foldl (step add cap) s) := by
    intro ops
    induction ops with
    | nil => intro s h; exact h
    | cons op ops ih => intro s h; exact ih _ (step_ok add h op)
  exact go ops _ ⟨Nat.zero_le _, rfl, fun _ => rfl, fun _ => rfl⟩

/-! ### 溜めた入力の処理 -/

section
variable {σ : Type} (ok : F → Bool) (route : σ → Item F → σ × Bool)

/-- 溜めた入力に返す結果。すぐ後の移動に置き換えられた移動は、その移動と同じ結果になる。 -/
def results : σ → List (Item F) → List (Item F × Bool)
  | _, [] => []
  | st, x :: rest =>
    if superseded ok x rest.head? then
      let r := results st rest
      (x, (r.head?.map Prod.snd).getD false) :: r
    else (x, (route st x).2) :: results (route st x).1 rest

/-- 調べ直す回数 -/
def visits : List (Item F) → Nat
  | [] => 0
  | x :: rest => (if superseded ok x rest.head? then 0 else 1) + visits rest

/-- 移動でないもの -/
def Item.still : Item F → Bool
  | .move _ => false
  | _ => true

/-- 位置として読めない移動 -/
def Item.broken : Item F → Bool
  | .move (x, y, _) => !(ok x && ok y)
  | _ => false

theorem results_fst : ∀ (l : List (Item F)) (st : σ), (results ok route st l).map Prod.fst = l
  | [], _ => rfl
  | x :: rest, st => by
    unfold results
    split <;> simp [results_fst rest]

/-- 並びの先頭が、位置として読める移動か。 -/
def leads : List (Item F) → Nat
  | .move (x, y, _) :: _ => if ok x && ok y then 1 else 0
  | _ => 0

theorem leads_le (l : List (Item F)) : leads ok l ≤ 1 := by
  unfold leads
  split
  · split <;> omega
  · omega

theorem superseded_leads (x : Item F) (rest : List (Item F)) (h : superseded ok x rest.head? = true) : x.still = false ∧ leads ok rest = 1 := by
  cases x with
  | move m =>
    refine ⟨rfl, ?_⟩
    cases rest with
    | nil => simp [superseded] at h
    | cons y rest =>
      cases y with
      | move n => simpa [superseded, leads] using h
      | wheel w => simp [superseded] at h
      | key k => simp [superseded] at h
  | wheel w => simp [superseded] at h
  | key k => simp [superseded] at h

theorem not_superseded_leads (m : Move F) (rest : List (Item F)) (h : superseded ok (.move m) rest.head? = false) : leads ok rest = 0 := by
  cases rest with
  | nil => rfl
  | cons y rest =>
    cases y with
    | move n => simpa [superseded, leads] using h
    | wheel w => rfl
    | key k => rfl

theorem visits_leads : ∀ l : List (Item F), visits ok l ≤ 2 * l.countP Item.still + l.countP (Item.broken ok) + leads ok l
  | [] => Nat.zero_le _
  | x :: rest => by
    have ih := visits_leads rest
    have l1 := leads_le ok rest
    unfold visits
    rw [List.countP_cons, List.countP_cons]
    cases hs : superseded ok x rest.head? with
    | true =>
      obtain ⟨h1, h2⟩ := superseded_leads ok x rest hs
      cases x with
      | move m => by_cases hg : ok m.1 && ok m.2.1 <;> simp [Item.still, Item.broken, leads, hg] <;> omega
      | wheel w => simp [Item.still] at h1
      | key k => simp [Item.still] at h1
    | false =>
      cases x with
      | move m =>
        have := not_superseded_leads ok m rest hs
        by_cases hg : ok m.1 && ok m.2.1 <;> simp [Item.still, Item.broken, leads, hg] <;> omega
      | wheel w => simp [Item.still, Item.broken, leads]; omega
      | key k => simp [Item.still, Item.broken, leads]; omega

/-- **調べ直す回数は、移動以外の数 × 2 + 1 まで** (位置として読めない移動の分だけ増える)。 -/
theorem visits_le (l : List (Item F)) : visits ok l ≤ 2 * l.countP Item.still + 1 + l.countP (Item.broken ok) := by
  have := visits_leads ok l
  have := leads_le ok l
  omega

theorem mark_ok : ∀ (b a : List (Item F × Bool)) (h : Array (Item F × Bool)), h.toList = a ++ b →
    ∃ h', mark b.length a.length h = some h' ∧ h'.toList = a ++ b.map fun x => (x.1, true)
  | [], a, h, e => ⟨h, rfl, by simpa using e⟩
  | x :: b, a, h, e => by
    have hs : h.size = a.length + (b.length + 1) := by rw [← Array.length_toList, e]; simp
    have hi : a.length < h.size := by omega
    have hx : h[a.length] = x := by
      have : h.toList[a.length]? = some x := by rw [e]; simp
      rw [Array.getElem?_toList, Array.getElem?_eq_getElem hi] at this
      simpa using this
    obtain ⟨h', e1, e2⟩ := mark_ok b (a ++ [(x.1, true)]) (h.set a.length (x.1, true) hi) (by
      rw [Array.toList_set, e, List.set_append_right _ _ (Nat.le_refl _)]; simp)
    refine ⟨h', ?_, by rw [e2]; simp⟩
    simp only [List.length_cons, mark]
    rw [dite_eq_left hi, hx]
    simpa using e1

/-- **溜めた入力には、どれも 1 つずつ、届いた順に結果が返る。** done は決まった結果、pend は次の移動を待っている移動。 -/
theorem drain_ok : ∀ (l : List (Item F)) (d : Drain σ F) (done : List (Item F × Bool)) (pend : List (Item F)),
    d.handled.toList = done ++ pend.map (·, false) → d.start = done.length →
    ∃ d', drain ok route l d = some d' ∧ d'.routed = d.routed + visits ok l ∧
      d'.handled.toList = done ++ pend.map (·, ((results ok route d.st l).head?.map Prod.snd).getD false) ++ results ok route d.st l
  | [], d, done, pend, h, _ => ⟨d, rfl, rfl, by simpa [results] using h⟩
  | x :: rest, d, done, pend, h, hs => by
    unfold drain results visits
    by_cases hx : superseded ok x rest.head? = true
    · simp only [hx, ite_true]
      obtain ⟨d', e, hr, hh⟩ := drain_ok rest { d with handled := d.handled.push (x, false) } done (pend ++ [x]) (by simp [h]) hs
      exact ⟨d', e, by simp only at hr; omega, by rw [hh]; simp⟩
    · simp only [hx, Bool.false_eq_true, ite_false]
      have hp : (d.handled.push (x, false)).toList = done ++ (pend ++ [x]).map (·, false) := by simp [h]
      have hz : (d.handled.push (x, false)).size - d.start = ((pend ++ [x]).map (·, false)).length := by
        rw [← Array.length_toList, hp, hs]; simp
      have : ∃ h', (if (route d.st x).2 then mark ((d.handled.push (x, false)).size - d.start) d.start (d.handled.push (x, false))
          else some (d.handled.push (x, false))) = some h' ∧ h'.toList = done ++ (pend ++ [x]).map (·, (route d.st x).2) := by
        cases hu : (route d.st x).2 with
        | true =>
          obtain ⟨h', e1, e2⟩ := mark_ok _ _ _ hp
          refine ⟨h', by rw [ite_eq_left rfl, hz, hs]; exact e1, by rw [e2]; simp⟩
        | false => exact ⟨_, by simp, hp⟩
      obtain ⟨h', e1, e2⟩ := this
      rw [e1, Option.bind_some]
      obtain ⟨d', e, hr, hh⟩ := drain_ok rest { st := (route d.st x).1, handled := h', start := h'.size, routed := d.routed + 1 } h'.toList [] (by simp) (by simp)
      refine ⟨d', e, by simp only at hr; omega, ?_⟩
      rw [hh, e2]
      simp

/-- フレームの始めに溜まっていた入力を処理したとき。 -/
theorem drained (st : σ) (l : List (Item F)) :
    ∃ d, drain ok route l { st } = some d ∧ d.handled.toList = results ok route st l ∧ d.handled.toList.map Prod.fst = l ∧
      d.routed ≤ 2 * l.countP Item.still + 1 + l.countP (Item.broken ok) := by
  obtain ⟨d, e, hr, hh⟩ := drain_ok ok route l { st } [] [] rfl rfl
  have hh : d.handled.toList = results ok route st l := by simpa using hh
  refine ⟨d, e, hh, by rw [hh, results_fst], ?_⟩
  have := visits_le ok l
  simp only at hr
  omega

end

end Solfege.Input
