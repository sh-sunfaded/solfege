import Solfege.Host
/-!
# UI の寿命と、フレームの調停の証明

UI が何を返し、何を送り、いつ止まっても、ゲームの関数がどこで何を呼び、例外を投げても、時計が何を答えても、してはならないこと
(`bad`) は起きないことを示す。
-/
namespace Solfege.Host

/-! ## 規則 -/

/-- `m` を `s` から始めると、してはならないことはせず、戻れば `Q`、ゲームの例外が抜けてくれば `E` が成り立つ。 -/
def Safe (m : M α) (s : State) (Q : α → State → Prop) (E : State → Prop) : Prop :=
  match m s with
  | .ok a t => Q a t
  | .raised t => E t
  | .bad => False

section rules
variable {m : M α} {f : α → M β} {s : State} {Q Q' : α → State → Prop} {R : β → State → Prop} {E E' : State → Prop}

theorem Safe.mono (h : Safe m s Q E) (hq : ∀ a t, Q a t → Q' a t) (he : ∀ t, E t → E' t) : Safe m s Q' E' := by
  unfold Safe at *
  cases e : m s <;> simp only [e] at h ⊢
  · exact hq _ _ h
  · exact he _ h

theorem Safe.pure {a : α} (h : Q a s) : Safe (pure a : M α) s Q E := h

theorem Safe.bind (h : Safe m s (fun a t => Safe (f a) t R E) E) : Safe (m >>= f) s R E := by
  unfold Safe at h ⊢
  show match (match m s with | .ok a t => f a t | .raised t => .raised t | .bad => .bad) with | .ok a t => R a t | .raised t => E t | .bad => False
  cases e : m s <;> simp only [e] at h ⊢ <;> exact h

/-- 前半の仕様を使って、続きに進む。 -/
theorem Safe.seq (h : Safe m s Q E') (hq : ∀ a t, Q a t → Safe (f a) t R E) (he : ∀ t, E' t → E t) : Safe (m >>= f) s R E :=
  .bind (h.mono hq he)

theorem Safe.both {last : M β} {Q : α × β → State → Prop}
    (h : Safe m s (fun a t => Safe last t (fun b u => Q (a, b) u) E) (fun t => Safe last t (fun _ u => E u) E)) : Safe (both m last) s Q E := by
  unfold Safe at h ⊢
  unfold Host.both
  cases e : m s <;> simp only [e] at h ⊢
  · rename_i t; cases g : last t <;> simp only [g] at h ⊢ <;> exact h
  · rename_i t; cases g : last t <;> simp only [g] at h ⊢ <;> exact h

theorem Safe.always {last : M Unit} (h : Safe m s (fun a t => Safe last t (fun _ u => Q a u) E) (fun t => Safe last t (fun _ u => E u) E)) :
    Safe (always m last) s Q E := .seq (Q := fun p u => Q p.1 u) (.both h) (fun _ _ g => .pure g) fun _ => id

theorem Safe.look {f : State → M β} (h : Safe (f s) s R E) : Safe (look >>= f) s R E := .bind h
theorem Safe.core {g : Core → Core} {f : Unit → M β} (h : Safe (f ()) { s with core := g s.core } R E) : Safe (core g >>= f) s R E := .bind h
theorem Safe.soft {g : Soft → Soft} {f : Unit → M β} (h : Safe (f ()) { s with soft := g s.soft } R E) : Safe (soft g >>= f) s R E := .bind h
theorem Safe.raise (h : E s) : Safe (raise : M α) s Q E := h
theorem Safe.ite {c : Prop} [Decidable c] {m₁ m₂ : M α} (h₁ : c → Safe m₁ s Q E) (h₂ : ¬c → Safe m₂ s Q E) : Safe (if c then m₁ else m₂) s Q E := by
  split
  · exact h₁ ‹_›
  · exact h₂ ‹_›

end rules

/-! ## 時の流れ -/

/-- 時計が戻らない。 -/
def World.Steady (w : World) : Prop := (∀ n, 0 ≤ w.jump n) ∧ ∀ n what, 0 ≤ (w.answer n what).spent

/-- `s` の後に `t` になりうる (時計が戻らないなら)。 -/
def Later (w : World) (s t : State) : Prop := w.Steady → s.soft.now ≤ t.soft.now

theorem Later.refl {w : World} {s : State} : Later w s s := fun _ => Int.le_refl _
theorem Later.trans {w : World} {s t u : State} (h : Later w s t) (g : Later w t u) : Later w s u := fun x => Int.le_trans (h x) (g x)

/-- 途中の処理が頼りにするものは変わらず、時だけが過ぎた。 -/
structure Same (w : World) (s t : State) : Prop where
  core  : t.core = s.core
  later : Later w s t

theorem Same.refl {w : World} {s : State} : Same w s s := ⟨rfl, .refl⟩
theorem Same.trans {w : World} {s t u : State} (h : Same w s t) (g : Same w t u) : Same w s u := ⟨g.core.trans h.core, h.later.trans g.later⟩

variable {w : World} {cfg : Config} {inner : Op → M Unit}

theorem ask_safe {what : Nat} {s : State} : Safe (ask w what) s (fun a t => a = w.answer s.soft.asked what ∧ Same w s t) (fun _ => False) :=
  ⟨rfl, rfl, fun h => by have := h.2 s.soft.asked what; show s.soft.now ≤ s.soft.now + _; omega⟩

theorem note_safe {what : Nat} {s : State} : Safe (note what) s (fun _ t => Same w s t) (fun _ => False) :=
  ⟨rfl, fun _ => Int.le_refl _⟩

theorem clock_safe {s : State} : Safe (clock w) s (fun x t => x = t.soft.now ∧ Same w s t) (fun _ => False) :=
  ⟨rfl, rfl, fun h => by have := h.1 s.soft.reads; show s.soft.now ≤ s.soft.now + _; omega⟩

/-! ## ゲームの関数の中 -/

/-- ゲームの関数の中から呼んだ API は、途中の処理が頼りにするものを変えず、時計も読まず、例外も投げない。 -/
def Calm (inner : Op → M Unit) : Prop :=
  ∀ op s, s.core.phase = .delivering → s.core.closed = false → Safe (inner op) s (fun _ t => t.core = s.core ∧ t.soft.now = s.soft.now) (fun _ => False)

theorem calm_nothing : Calm fun _ => pure () := fun _ _ _ _ => ⟨rfl, rfl⟩

/-- どの API も、ゲームの関数の中から呼ばれたときは、すぐに戻る。 -/
theorem step1_calm : Calm (step1 w cfg inner) := by
  intro op s hp hc
  cases op
  case resize good other => cases good <;> simp [step1, resize, look, bind, pure, hp, result, note, soft, Safe]
  all_goals simp [step1, init, shutdown, leave, recycle, beginFrame, event, endFrame, draw, put, use, look, bind, pure, hp, hc, result, note, soft, Safe, Except.map]

theorem step_calm : ∀ d, Calm (step w cfg d)
  | 0 => step1_calm
  | _ + 1 => step1_calm

theorem acts_safe (hi : Calm inner) : ∀ (ops : List Op) (s : State), s.core.phase = .delivering → s.core.closed = false →
    Safe (acts inner ops) s (fun _ t => Same w s t) (fun _ => False)
  | [], _, _, _ => .pure .refl
  | op :: ops, s, hp, hc => .seq (hi op s hp hc) (fun _ t ⟨h, n⟩ => (acts_safe hi ops t (h ▸ hp) (h ▸ hc)).mono
      (fun _ _ g => .trans ⟨h, fun _ => Int.le_of_eq n.symm⟩ g) fun _ => id) fun _ => id

/-- ゲームの関数を呼んでも、途中の処理が頼りにするものは変わらない。例外は抜けてくることがある。 -/
theorem tell_safe (hi : Calm inner) {what : Nat} {s : State} (hc : s.core.closed = false) :
    Safe (tell w inner what) s (fun _ t => Same w s t) (Same w s) := by
  unfold tell
  refine .look (.core (.always ?_))
  unfold act
  refine .seq (Q := fun _ t => Same w { s with core := { s.core with phase := .delivering } } t) (ask_safe.mono (fun _ _ h => h.2) fun _ => id)
    (fun a t h => ?_) fun _ h => h.elim
  refine .seq (acts_safe (w := w) hi a.acts t (h.core ▸ rfl) (h.core ▸ hc)) (fun _ u g => ?_) fun _ h => h.elim
  have k := h.trans g
  have back : Same w s { u with core := { u.core with phase := s.core.phase } } := ⟨by rw [k.core], k.later⟩
  exact .ite (fun _ => .raise back) fun _ => .pure back

/-! ## インスタンス -/

/-- `o` が持っているインスタンスは、生きているものである。 -/
def Owns (o : Option Nat) (live : Option Live) : Prop := match o with
  | none => live = none
  | some u => ∃ l, live = some l ∧ l.serial = u

theorem alive_safe {u : Nat} {l : Live} {s : State} (h : s.core.live = some l) (hu : l.serial = u) :
    Safe (alive u) s (fun a t => a = l ∧ t = s) (fun _ => False) := by simp [Safe, alive, h, hu]

theorem lines_safe (hi : Calm inner) {u : Nat} : ∀ (n : Nat) {s : State}, Owns (some u) s.core.live → s.core.closed = false →
    Safe (lines w inner u n) s (fun _ t => Same w s t) (Same w s)
  | 0, _, _, _ => .pure .refl
  | n + 1, s, ⟨l, hl, hu⟩, hc => by
    refine .seq (alive_safe hl hu) (fun _ t ⟨_, e⟩ => ?_) fun _ h => h.elim
    subst e
    exact .seq (tell_safe hi hc) (fun _ u h => (lines_safe hi n ⟨l, h.core ▸ hl, hu⟩ (h.core ▸ hc)).mono (fun _ _ g => h.trans g) fun _ g => h.trans g) fun _ => id

theorem logs_safe (hi : Calm inner) {u : Nat} {s : State} (hl : Owns (some u) s.core.live) (hc : s.core.closed = false) :
    Safe (logs w inner u) s (fun _ t => Same w s t) (Same w s) := by
  obtain ⟨l, hl, hu⟩ := hl
  refine .seq (alive_safe hl hu) (fun _ t ⟨_, e⟩ => ?_) fun _ h => h.elim
  subst e
  exact .seq (ask_safe.mono (fun _ _ h => h.2) fun _ => id)
    (fun a u h => (lines_safe hi a.count ⟨l, h.core ▸ hl, hu⟩ (h.core ▸ hc)).mono (fun _ _ g => h.trans g) fun _ g => h.trans g) fun _ h => h.elim

theorem close_safe {u : Nat} {s : State} (hl : Owns (some u) s.core.live) :
    Safe (close u) s (fun _ t => t.core = { s.core with live := none } ∧ Later w s t) (fun _ => False) := by
  obtain ⟨l, hl, hu⟩ := hl
  refine .seq (alive_safe hl hu) (fun _ t ⟨_, e⟩ => ?_) fun _ h => h.elim
  subst e
  exact .seq (note_safe (w := w)) (fun _ u h => ⟨congrArg (fun c : Core => { c with live := none }) h.core, h.later⟩) fun _ h => h.elim

/-- 例外が抜けても、インスタンスは残らない。 -/
theorem disposeOld_safe (hi : Calm inner) {o : Option Nat} {s : State} (hl : Owns o s.core.live) (hc : s.core.closed = false) :
    Safe (disposeOld w inner o) s (fun _ t => t.core = { s.core with live := none } ∧ Later w s t) (fun t => t.core = { s.core with live := none } ∧ Later w s t) := by
  match o, hl with
  | none, h => exact .pure ⟨by rw [← (h : s.core.live = none)], .refl⟩
  | some u, h =>
    have next : ∀ t, Same w s t → Safe (close u) t (fun _ v => v.core = { s.core with live := none } ∧ Later w s v) (fun v => v.core = { s.core with live := none } ∧ Later w s v) :=
      fun t g => (close_safe (w := w) (g.core ▸ h)).mono (fun _ _ k => ⟨g.core ▸ k.1, g.later.trans k.2⟩) fun _ k => k.elim
    exact .always ((logs_safe hi h hc).mono (fun _ t g => next t g) fun t g => next t g)

theorem instantiate_safe {s : State} (hc : s.core.closed = false) (hl : s.core.live = none) :
    Safe (instantiate w) s (fun r t => Later w s t ∧ t.core = { s.core with
      made := s.core.made + 1, live := match r with | .ok u => some { serial := u } | .error _ => none }) (fun _ => False) := by
  unfold instantiate
  refine .look ?_
  simp only [hc, hl, Option.isSome_none, Bool.or_self, Bool.false_eq_true, ↓reduceIte]
  refine .seq (ask_safe.mono (fun _ _ h => h.2) fun _ => id) (fun a t h => .core (.pure ⟨h.later, ?_⟩)) fun _ h => h.elim
  cases a.ok <;> simp [h.core, hc]

/-- wasm の関数を呼べる -/
structure Ready (u : Nat) (l : Live) (c : Core) : Prop where
  live   : c.live = some l
  serial : l.serial = u
  failed : l.failed = false
  armed  : l.armed = true

/-- wasm の関数をいくつか呼んだ後。`ok` は、どれも成功したか。 -/
structure Called (w : World) (u : Nat) (l : Live) (s : State) (ok : Bool) (l' : Live) (t : State) : Prop where
  later  : Later w s t
  core   : t.core = { s.core with live := some l' }
  serial : l'.serial = u
  armed  : l'.armed = true
  long   : l'.long = l.long
  failed : l'.failed = !ok

theorem Called.ready {u : Nat} {l l' : Live} {s t : State} (h : Called w u l s true l' t) : Ready u l' t.core :=
  ⟨by rw [h.core], h.serial, h.failed, h.armed⟩

theorem Called.trans {u : Nat} {l l' l'' : Live} {s t v : State} {ok : Bool} (h : Called w u l s true l' t) (g : Called w u l' t ok l'' v) : Called w u l s ok l'' v :=
  ⟨h.later.trans g.later, by rw [g.core, h.core], g.serial, g.armed, g.long.trans h.long, g.failed⟩

theorem call_safe {u what : Nat} {l : Live} {s : State} (h : Ready u l s.core) :
    Safe (call w u what) s (fun ok t => ∃ l', Called w u l s ok l' t) (fun _ => False) := by
  unfold call
  refine .seq (alive_safe h.live h.serial) (fun a t ⟨ea, e⟩ => ?_) fun _ h => h.elim
  subst e ea
  simp only [h.failed, h.armed, Bool.not_true, Bool.or_self, Bool.false_eq_true, ↓reduceIte]
  refine .seq (ask_safe.mono (fun _ _ h => h.2) fun _ => id) (fun b v g => .core (.pure ⟨{ a with
    failed := !b.ok, armed := true, err := if b.again then .fault else .init, value := b.value, subs := b.subs, sent := b.sent, lost := b.lost, count := b.count },
    g.later, by rw [g.core], h.serial, rfl, rfl, rfl⟩)) fun _ h => h.elim

theorem configure_safe {u : Nat} : ∀ (n : Nat) {l : Live} {s : State}, Ready u l s.core →
    Safe (configure w u n) s (fun r t => ∃ ok l', Called w u l s ok l' t ∧ (r = none → ok = true)) (fun _ => False)
  | 0, l, s, h => .pure ⟨true, l, ⟨.refl, by rw [← h.live], h.serial, h.armed, rfl, h.failed⟩, fun _ => rfl⟩
  | n + 1, l, s, h => by
    refine .seq (call_safe h) (fun ok t ⟨l', g⟩ => ?_) fun _ h => h.elim
    refine .seq (alive_safe (by rw [g.core]) g.serial) (fun a t' ⟨ea, e⟩ => ?_) fun _ h => h.elim
    subst e ea
    cases ok
    · exact .pure ⟨false, a, g, nofun⟩
    · refine .ite (fun x => by simp at x) fun _ => .ite (fun _ => ?_) fun _ => .pure ⟨true, a, g, nofun⟩
      exact (configure_safe n g.ready).mono (fun r v ⟨ok, l'', k, e⟩ => ⟨ok, l'', g.trans k, e⟩) fun _ => id

/-! ## 作る -/

/-- 新しいインスタンスが動き出したところ -/
structure Started (w : World) (s t : State) (gen made : Nat) : Prop where
  later : Later w s t
  core  : ∃ l wn rt, t.core = { s.core with
    health := .running, retryAt := rt, gen := gen, round := 0, wantsNext := wn, opened := false, settled := false, treeNext := gen, treeWaits := true
    ui := some l.serial, live := some l, made := made } ∧ l.failed = false ∧ l.long = 0

/-- 新しいインスタンスが動き出せなかった。作りかけのものが残っていれば、呼んだ側が捨てる。 -/
structure Failed (w : World) (s t : State) (gen made : Nat) : Prop where
  later : Later w s t
  core  : ∃ o v rt, t.core = { s.core with health := .restarting, retryAt := rt, gen := gen, ui := o, live := v, made := made } ∧ Owns o v

def nextGen (g : Nat) : Nat := if g ≥ 0xffff then 1 else g + 1

theorem started_safe {l : Live} {s : State} (h : s.core.live = some l) : Safe started s (fun _ t => Later w s t ∧ t.core = { s.core with
    health := .running, round := 0, wantsNext := false, opened := false, settled := false, treeNext := s.core.gen, treeWaits := true
    live := some { l with armed := false } }) (fun _ => False) := by
  unfold started
  refine .core ⟨fun _ => Int.le_refl _, ?_⟩
  simp [h]

theorem boot_safe (hi : Calm inner) {u : Nat} {l : Live} {s : State} (h : Ready u l s.core) (hc : s.core.closed = false) (h0 : l.long = 0) :
    let Q := fun t => ∃ l', Later w s t ∧ l'.serial = u ∧ l'.failed = false ∧ l'.long = 0 ∧ t.core = { s.core with
      health := .running, round := 0, wantsNext := false, opened := false, settled := false, treeNext := s.core.gen, treeWaits := true, live := some l' }
    Safe (boot w inner u) s (fun r t => (r = none → Q t) ∧ (r ≠ none → ∃ l', Later w s t ∧ l'.serial = u ∧ t.core = { s.core with live := some l' })) Q := by
  intro Q
  unfold boot
  refine .seq (call_safe h) (fun ok t ⟨l', g⟩ => ?_) fun _ h => h.elim
  refine .seq (alive_safe (by rw [g.core]) g.serial) (fun a t' ⟨ea, e⟩ => ?_) fun _ h => h.elim
  subst e ea
  refine .ite (fun _ => .pure ⟨nofun, fun _ => ⟨a, g.later, g.serial, g.core⟩⟩) fun hok => .ite (fun _ => .pure ⟨nofun, fun _ => ⟨a, g.later, g.serial, g.core⟩⟩) fun _ => ?_
  have hok : ok = true := by simpa using hok
  subst hok
  have hl : t'.core.live = some a := by rw [g.core]
  refine .seq (started_safe (w := w) hl) (fun _ v ⟨k, e⟩ => ?_) fun _ h => h.elim
  have ow : Owns (some u) v.core.live := ⟨{ a with armed := false }, by rw [e], g.serial⟩
  have good : ∀ x, Same w v x → Q x := fun x m => ⟨{ a with armed := false }, g.later.trans (k.trans m.later), g.serial, g.failed, g.long.trans h0, by
    rw [m.core, e, g.core]⟩
  exact .seq (logs_safe hi ow (by rw [e, g.core]; exact hc)) (fun _ x m => .pure ⟨fun _ => good x m, fun h => absurd rfl h⟩) good

theorem create_safe (hi : Calm inner) {t0 : Int} {s : State} (hc : s.core.closed = false) (hu : s.core.ui = none) (hl : s.core.live = none) :
    let Q := fun t => Started w s t (nextGen s.core.gen) (s.core.made + 1)
    Safe (create w cfg inner t0) s (fun r t => (r = none → Q t) ∧ (r ≠ none → Failed w s t (nextGen s.core.gen) (s.core.made + 1))) Q := by
  intro Q
  unfold create
  refine .core (.seq (instantiate_safe hc hl) (fun r t ⟨k, e⟩ => ?_) fun _ h => h.elim)
  match r with
  | .error x => exact .pure ⟨nofun, fun _ => ⟨k, none, none, t0, by simp [e, nextGen, hu], rfl⟩⟩
  | .ok u =>
    refine .core ?_
    have hr : Ready u { serial := u } { t.core with ui := some u } := ⟨by simp [e], rfl, rfl, rfl⟩
    refine .seq (configure_safe cfg.entries hr) (fun r v ⟨ok, l, g, n⟩ => ?_) fun _ h => h.elim
    have gc := g.core
    simp only [e] at gc
    match r with
    | some x => exact .pure ⟨nofun, fun _ => ⟨k.trans g.later, some u, some l, t0, by simp [gc, nextGen], l, rfl, g.serial⟩⟩
    | none =>
      obtain rfl := n rfl
      refine (boot_safe hi g.ready (by rw [gc]; exact hc) g.long).mono (fun r x ⟨h1, h2⟩ => ⟨fun h => ?_, fun h => ?_⟩) fun x h => ?_
      · obtain ⟨l', m, hs, hf, hg, ec⟩ := h1 h
        exact ⟨k.trans (g.later.trans m), l', false, t0, by simp [ec, gc, nextGen, hs], hf, hg⟩
      · obtain ⟨l', m, hs, ec⟩ := h2 h
        exact ⟨k.trans (g.later.trans m), some u, some l', t0, by simp [ec, gc, nextGen], l', rfl, hs⟩
      · obtain ⟨l', m, hs, hf, hg, ec⟩ := h
        exact ⟨k.trans (g.later.trans m), l', false, t0, by simp [ec, gc, nextGen, hs], hf, hg⟩

/-! ## 止まった記録 -/

/-- 止まった時刻 (新しい順) のうち、最後に止まったときに数えたもの -/
def recentOf (window : Int) : List Int → List Int
  | [] => []
  | t :: ts => (t :: recentOf window ts).filter fun x => t - x < window

/-- UI が止まった記録。いつ止まったときも、数えたものは `maxRestarts + 1` 回まで。 -/
structure Ledger (cfg : Config) (c : Core) : Prop where
  recent : c.recent = recentOf cfg.window c.faults
  few    : ∀ n, (recentOf cfg.window (c.faults.drop n)).length ≤ cfg.maxRestarts + 1

/-- 止まった時刻は新しい順に並び、どれも過去のもの。 -/
def Past (w : World) (s : State) : Prop := w.Steady → s.core.faults.Pairwise (fun a b => b ≤ a) ∧ ∀ x ∈ s.core.faults, x ≤ s.soft.now

/-- 片付ける前の、いつでも成り立つこと -/
structure Alive (w : World) (cfg : Config) (s : State) : Prop where
  open_  : s.core.closed = false
  owns   : Owns s.core.ui s.core.live
  ledger : Ledger cfg s.core
  past   : Past w s
  gen    : s.core.gen ≤ 0xffff

/-- UI が動いている。 -/
structure Up (c : Core) : Prop where
  health : c.health = .running
  live   : ∃ u l, c.ui = some u ∧ c.live = some l ∧ l.serial = u ∧ l.failed = false ∧ (c.opened = true → l.armed = true) ∧ l.long ≤ 2 ∧ l.long ≤ c.round

/-- UI がない。待ってから作り直すか、諦めた。 -/
structure Down (c : Core) : Prop where
  health : c.health ≠ .running
  ui     : c.ui = none
  opened : c.opened = false

/-- UI を起こせるのは、ゲームに頼まれたときか、止まった後の 1 回だけ。`pending` は、まだ起こしていないぶん。 -/
def Paid (c : Core) (pending : Nat) : Prop := c.made + pending ≤ c.faults.length + c.wanted

/-- `init` してから `shutdown` するまでの、API の呼び出しの境目で成り立つこと -/
structure Good (w : World) (cfg : Config) (s : State) : Prop extends Alive w cfg s where
  state : Up s.core ∨ Down s.core
  few   : s.core.health ≠ .stopped → s.core.recent.length ≤ cfg.maxRestarts
  paid  : Paid s.core (if s.core.health = .restarting then 1 else 0)

/-- 動いている UI を止める前の様子 -/
structure Ending (w : World) (cfg : Config) (s : State) : Prop extends Alive w cfg s where
  few  : s.core.recent.length ≤ cfg.maxRestarts
  paid : Paid s.core 0



theorem recentOf_cons_le (window : Int) (t : Int) (ts : List Int) : (recentOf window (t :: ts)).length ≤ (recentOf window ts).length + 1 := by
  show ((t :: recentOf window ts).filter _).length ≤ _
  exact Nat.le_trans (List.length_filter_le _ _) (by simp)

theorem Ledger.cons {c d : Core} (h : Ledger cfg c) (few : c.recent.length ≤ cfg.maxRestarts) {t : Int}
    (hr : d.recent = (t :: c.recent).filter fun x => t - x < cfg.window) (hf : d.faults = t :: c.faults) : Ledger cfg d := by
  refine ⟨by rw [hr, hf, h.recent]; rfl, fun n => ?_⟩
  rw [hf]
  cases n with
  | zero => have := recentOf_cons_le cfg.window t c.faults; rw [← h.recent] at this; simp only [List.drop_zero]; omega
  | succ n => exact h.few n

/-- `x` は、これまでに止まったどの時刻よりも後で、今より前 -/
def Now (w : World) (x : Int) (s : State) : Prop := w.Steady → (∀ y ∈ s.core.faults, y ≤ x) ∧ x ≤ s.soft.now

theorem Now.later {x : Int} {s t : State} (h : Now w x s) (l : Later w s t) (hf : t.core.faults = s.core.faults) : Now w x t :=
  fun k => ⟨by rw [hf]; exact (h k).1, Int.le_trans (h k).2 (l k)⟩

theorem Past.cons {s t : State} (h : Past w s) {x : Int} (hx : Now w x s) (l : Later w s t) (hf : t.core.faults = x :: s.core.faults) : Past w t := by
  intro k
  obtain ⟨h1, _⟩ := h k
  obtain ⟨g1, g2⟩ := hx k
  rw [hf]
  refine ⟨List.pairwise_cons.2 ⟨g1, h1⟩, fun y m => ?_⟩
  rcases List.mem_cons.1 m with e | m
  · exact e ▸ Int.le_trans g2 (l k)
  · exact Int.le_trans (g1 y m) (Int.le_trans g2 (l k))

theorem Past.later {s t : State} (h : Past w s) (l : Later w s t) (hf : t.core.faults = s.core.faults) : Past w t := by
  intro k
  rw [hf]
  exact ⟨(h k).1, fun y m => Int.le_trans ((h k).2 y m) (l k)⟩

/-- 時計を読む。 -/
theorem clock_now {s : State} (h : Past w s) : Safe (clock w) s (fun x t => Now w x t ∧ Same w s t) (fun _ => False) :=
  clock_safe.mono (fun x t ⟨e, g⟩ => ⟨fun k => ⟨fun y m => e ▸ ((h.later g.later (by rw [g.core])) k).2 y (g.core ▸ m), by omega⟩, g⟩) fun _ => id

/-! ## 止める -/

/-- UI を止めたところ。`again` は、続けて作り直してよいか。 -/
structure Stopped (w : World) (cfg : Config) (t0 : Int) (s t : State) (again : Bool) : Prop where
  later : Later w s t
  core  : ∃ h r x, t.core = { s.core with
    ui := none, live := none, opened := false, broken := true, health := h, retryAt := r, treeWaits := x, faults := t0 :: s.core.faults
    recent := (t0 :: s.core.recent).filter fun t => t0 - t < cfg.window } ∧
    (h = .stopped ∧ again = false ∨ h = .restarting ∧ t.core.recent.length ≤ cfg.maxRestarts)

theorem stop_safe (hi : Calm inner) {e : Err} {t0 : Int} {s : State} (hc : s.core.closed = false) (ho : Owns s.core.ui s.core.live) :
    Safe (stop w cfg inner e t0) s (fun b t => Stopped w cfg t0 s t b) (fun t => Stopped w cfg t0 s t false) := by
  unfold stop
  refine .look ?_
  have hp : ((t0 :: s.core.recent).filter fun t => decide (t0 - t < cfg.window)).length ≠ 0 := by
    have := cfg.window_pos
    simp only [ne_eq, List.length_eq_zero_iff]
    intro h
    have : t0 ∈ (t0 :: s.core.recent).filter fun t => decide (t0 - t < cfg.window) := List.mem_filter.2 ⟨by simp, by simp; omega⟩
    simp [h] at this
  simp only [hp, ↓reduceDIte]
  refine .core (.soft (.ite (fun _ => .core ?_) fun hn => .core ?_))
  · refine .seq (disposeOld_safe hi ho hc) (fun _ t ⟨h, l⟩ => ?_) fun t ⟨h, l⟩ => ⟨l, _, _, _, h, .inl ⟨rfl, rfl⟩⟩
    exact .seq (tell_safe hi (by rw [h]; exact hc)) (fun _ v m => .pure ⟨l.trans m.later, _, _, _, m.core.trans h, .inl ⟨rfl, rfl⟩⟩)
      fun v m => ⟨l.trans m.later, _, _, _, m.core.trans h, .inl ⟨rfl, rfl⟩⟩
  · have few : ((t0 :: s.core.recent).filter fun t => decide (t0 - t < cfg.window)).length ≤ cfg.maxRestarts := by
      simp only [Bool.or_eq_true, decide_eq_true_eq, not_or] at hn
      omega
    refine .seq (disposeOld_safe hi ho hc) (fun _ t ⟨h, l⟩ => ?_) fun t ⟨h, l⟩ => ⟨l, _, _, _, h, .inr ⟨rfl, by rw [h]; exact few⟩⟩
    exact .seq (tell_safe hi (by rw [h]; exact hc)) (fun _ v m => .pure ⟨l.trans m.later, _, _, _, m.core.trans h, .inr ⟨rfl, by rw [m.core, h]; exact few⟩⟩)
      fun v m => ⟨l.trans m.later, _, _, _, m.core.trans h, .inr ⟨rfl, by rw [m.core, h]; exact few⟩⟩

/-- UI のないところから始める。`create` の前の様子 -/
structure Vacant (w : World) (cfg : Config) (s : State) : Prop extends Alive w cfg s where
  ui   : s.core.ui = none
  few  : s.core.recent.length ≤ cfg.maxRestarts
  paid : Paid s.core 1

/-- インスタンスを `made` 回まで作ろうとした。制限時間を設定してはいない。 -/
structure Made (made : Nat) (a b : Core) : Prop where
  phase  : b.phase = a.phase
  wanted : b.wanted = a.wanted
  arms   : b.arms = a.arms
  made   : b.made ≤ a.made + made

theorem Made.trans {m n : Nat} {a b c : Core} (h : Made m a b) (g : Made n b c) : Made (m + n) a c :=
  ⟨g.phase.trans h.phase, g.wanted.trans h.wanted, g.arms.trans h.arms, by have := h.made; have := g.made; omega⟩

theorem Made.after {n : Nat} {a b c : Core} (h : Made 0 a b) (g : Made n b c) : Made n a c :=
  ⟨g.phase.trans h.phase, g.wanted.trans h.wanted, g.arms.trans h.arms, by have := h.made; have := g.made; omega⟩

theorem detached {c : Core} (h : c.ui = none ∨ c.settled = false) : c.attached = false := by
  rcases h with h | h <;> simp [Core.attached, h]

theorem nextGen_le {g : Nat} (h : g ≤ 0xffff) : nextGen g ≤ 0xffff := by unfold nextGen; split <;> omega

theorem Started.good {s t : State} (h : Vacant w cfg s) (g : Started w s t (nextGen s.core.gen) (s.core.made + 1)) :
    Good w cfg t ∧ Made 1 s.core t.core ∧ Later w s t ∧ t.core.attached = false := by
  obtain ⟨l, ⟨x, _, _, e, hf, hl⟩⟩ := g
  have ef : t.core.faults = s.core.faults := by rw [e]
  refine ⟨⟨⟨by rw [e]; exact h.open_, by rw [e]; exact ⟨x, rfl, rfl⟩, ⟨by rw [e]; exact h.ledger.recent, by rw [ef]; exact h.ledger.few⟩, h.past.later l ef, by rw [e]; exact nextGen_le h.gen⟩,
    .inl ⟨by rw [e], x.serial, x, by rw [e], by rw [e], rfl, hf, by rw [e]; exact nofun, by omega, by omega⟩, fun _ => by rw [e]; exact h.few, ?_⟩,
    ⟨by rw [e], by rw [e], by rw [e], by rw [e]; exact Nat.le_refl _⟩, l, detached (.inr (by rw [e]))⟩
  have := h.paid
  rw [e]
  simp only [Paid] at this ⊢
  simpa using this

theorem Failed.ending {s t : State} (h : Vacant w cfg s) (g : Failed w s t (nextGen s.core.gen) (s.core.made + 1)) :
    Ending w cfg t ∧ Made 1 s.core t.core ∧ Later w s t ∧ t.core.faults = s.core.faults := by
  obtain ⟨l, ⟨o, v, r, e, ho⟩⟩ := g
  have ef : t.core.faults = s.core.faults := by rw [e]
  refine ⟨⟨⟨by rw [e]; exact h.open_, by rw [e]; exact ho, ⟨by rw [e]; exact h.ledger.recent, by rw [ef]; exact h.ledger.few⟩, h.past.later l ef, by rw [e]; exact nextGen_le h.gen⟩,
    by rw [e]; exact h.few, ?_⟩, ⟨by rw [e], by rw [e], by rw [e], by rw [e]; exact Nat.le_refl _⟩, l, ef⟩
  have := h.paid
  rw [e]
  simpa [Paid] using this

theorem Stopped.good {s t : State} {t0 : Int} {b : Bool} (h : Ending w cfg s) (n : Now w t0 s) (g : Stopped w cfg t0 s t b) :
    Good w cfg t ∧ Down t.core ∧ Made 0 s.core t.core ∧ Later w s t ∧ (b = true → t.core.health = .restarting) := by
  obtain ⟨l, ⟨k, r, x, e, hk⟩⟩ := g
  have ef : t.core.faults = t0 :: s.core.faults := by rw [e]
  have dn : Down t.core := ⟨by rw [e]; rcases hk with ⟨rfl, _⟩ | ⟨rfl, _⟩ <;> simp, by rw [e], by rw [e]⟩
  refine ⟨⟨⟨by rw [e]; exact h.open_, by rw [e]; rfl, h.ledger.cons h.few (by rw [e]) ef, h.past.cons n l ef, by rw [e]; exact h.gen⟩, .inr dn, fun q => ?_, ?_⟩,
    dn, ⟨by rw [e], by rw [e], by rw [e], by rw [e]; exact Nat.le_refl _⟩, l, fun q => ?_⟩
  · rcases hk with ⟨rfl, _⟩ | ⟨_, k⟩
    · exact absurd (by rw [e]) q
    · exact k
  · have := h.paid
    simp only [Paid] at this ⊢
    rw [ef]
    simp only [e, List.length_cons]
    split <;> omega
  · rcases hk with ⟨_, k⟩ | ⟨rfl, _⟩
    · exact absurd (q.symm.trans k) nofun
    · rw [e]

/-- 作る。動き出せなければ、呼んだ側が止める。 -/
theorem create_good (hi : Calm inner) {t0 : Int} {s : State} (h : Vacant w cfg s) :
    let Q := fun t => Good w cfg t ∧ Made 1 s.core t.core ∧ Later w s t ∧ t.core.attached = false
    Safe (create w cfg inner t0) s (fun r t => (r = none → Q t) ∧ (r ≠ none → Ending w cfg t ∧ Made 1 s.core t.core ∧ Later w s t ∧ t.core.faults = s.core.faults)) Q := by
  intro Q
  have hl : s.core.live = none := by have := h.owns; rwa [h.ui] at this
  exact (create_safe hi h.open_ h.ui hl).mono (fun r t ⟨h1, h2⟩ => ⟨fun e => (h1 e).good h, fun e => (h2 e).ending h⟩) fun t g => g.good h

/-- 止めた後か、作り直した後 -/
structure Remade (w : World) (cfg : Config) (made : Nat) (s t : State) : Prop where
  good     : Good w cfg t
  made     : Made made s.core t.core
  later    : Later w s t
  detached : t.core.attached = false

theorem restart_safe (hi : Calm inner) {t0 : Int} {s : State} (h : Vacant w cfg s) :
    Safe (restart w cfg inner t0) s (fun _ t => Remade w cfg 1 s t) (Remade w cfg 1 s) := by
  unfold restart
  refine .seq (create_good hi h) (fun r t ⟨h1, h2⟩ => ?_) fun t ⟨g, m, l, d⟩ => ⟨g, m, l, d⟩
  match r with
  | none => obtain ⟨g, m, l, d⟩ := h1 rfl; exact .pure ⟨g, m, l, d⟩
  | some e =>
    obtain ⟨g, m, l, _⟩ := h2 nofun
    refine .seq (clock_now g.past) (fun x v ⟨n, k⟩ => ?_) fun _ h => h.elim
    have gv : Ending w cfg v := ⟨⟨k.core ▸ g.open_, k.core ▸ g.owns, k.core ▸ g.ledger, g.past.later k.later (by rw [k.core]), k.core ▸ g.gen⟩, k.core ▸ g.few, k.core ▸ g.paid⟩
    have done : ∀ b z, Stopped w cfg x v z b → Remade w cfg 1 s z := fun b z q => by
      obtain ⟨a, d, c, f, _⟩ := q.good gv n
      exact ⟨a, m.trans (k.core ▸ c), l.trans (k.later.trans f), Host.detached (.inl d.ui)⟩
    exact .seq (stop_safe hi gv.open_ gv.owns) (fun b z q => .pure (done b z q)) fun z q => done false z q

theorem stopped_safe (hi : Calm inner) {e : Err} {t0 : Int} {s : State} (h : Ending w cfg s) (n : Now w t0 s) :
    Safe (stopped w cfg inner e t0) s (fun _ t => Remade w cfg 1 s t) (Remade w cfg 1 s) := by
  unfold stopped
  have one : ∀ b t, Stopped w cfg t0 s t b → Remade w cfg 1 s t := fun b t q => by
    obtain ⟨a, d, c, f, _⟩ := q.good h n
    exact ⟨a, ⟨c.phase, c.wanted, c.arms, Nat.le_succ_of_le c.made⟩, f, detached (.inl d.ui)⟩
  refine .seq (stop_safe hi h.open_ h.owns) (fun b t q => .ite (fun hb => ?_) fun _ => .pure (one b t q)) (one false)
  obtain ⟨a, d, c, f, r⟩ := q.good h n
  have r := r hb
  have v : Vacant w cfg t := ⟨a.toAlive, d.ui, a.few (by rw [r]; nofun), by have := a.paid; simpa [r] using this⟩
  exact (restart_safe hi v).mono (fun _ _ g => ⟨g.good, c.after g.made, f.trans g.later, g.detached⟩)
    fun _ g => ⟨g.good, c.after g.made, f.trans g.later, g.detached⟩

/-! ## 1 巡 -/

/-- `a` から始めた API の呼び出しの中で、まだ UI を作り直してはいない。`ok` は、これまでの wasm の呼び出しがどれも成功したか。 -/
structure During (w : World) (cfg : Config) (u arms : Nat) (ok : Bool) (a t : State) : Prop where
  ending : Ending w cfg t
  later  : Later w a t
  health : t.core.health = .running
  ui     : t.core.ui = some u
  live   : ∃ l, t.core.live = some l ∧ l.serial = u ∧ l.failed = !ok ∧ (ok = true → t.core.opened = true → l.armed = true) ∧ l.long ≤ 2 ∧ l.long ≤ t.core.round
  phase  : t.core.phase = a.core.phase
  wanted : t.core.wanted = a.core.wanted
  arms   : t.core.arms ≤ a.core.arms + arms
  made   : t.core.made = a.core.made

/-- `a` から始めた API の呼び出しの終わり。UI を作り直すのは 1 回までで、作り直した後は、画面はまだその UI のものではない。 -/
structure Done (w : World) (cfg : Config) (arms : Nat) (a t : State) : Prop where
  good   : Good w cfg t
  later  : Later w a t
  phase  : t.core.phase = a.core.phase
  wanted : t.core.wanted = a.core.wanted
  arms   : t.core.arms ≤ a.core.arms + arms
  made   : t.core.made ≤ a.core.made ∨ t.core.made ≤ a.core.made + 1 ∧ t.core.attached = false

/-- ここまでに挙げた性質が見ているところは同じ -/
structure Like (a b : Core) : Prop where
  phase  : b.phase = a.phase
  health : b.health = a.health
  ui     : b.ui = a.ui
  gen    : b.gen = a.gen
  round  : b.round = a.round
  opened : b.opened = a.opened
  recent : b.recent = a.recent
  live   : b.live = a.live
  closed : b.closed = a.closed
  made   : b.made = a.made
  wanted : b.wanted = a.wanted
  arms   : b.arms = a.arms
  faults : b.faults = a.faults

theorem Like.refl {a : Core} : Like a a := by constructor <;> rfl

theorem Ending.like {s t : State} (h : Ending w cfg s) (e : Like s.core t.core) (l : Later w s t) : Ending w cfg t :=
  ⟨⟨e.closed.trans h.open_, by rw [e.ui, e.live]; exact h.owns, ⟨by rw [e.recent, e.faults]; exact h.ledger.recent, by rw [e.faults]; exact h.ledger.few⟩,
    h.past.later l e.faults, e.gen ▸ h.gen⟩, e.recent ▸ h.few, by have := h.paid; simp only [Paid] at this ⊢; rw [e.made, e.faults, e.wanted]; exact this⟩

section round
variable {u k : Nat} {ok : Bool} {a s t : State}

theorem During.like (h : During w cfg u k ok a s) (e : Like s.core t.core) (l : Later w s t) : During w cfg u k ok a t :=
  ⟨h.ending.like e l, h.later.trans l, e.health.trans h.health, e.ui.trans h.ui, by rw [e.live, e.opened, e.round]; exact h.live,
    e.phase.trans h.phase, e.wanted.trans h.wanted, e.arms ▸ h.arms, e.made.trans h.made⟩

theorem During.same (h : During w cfg u k ok a s) (e : Same w s t) : During w cfg u k ok a t := h.like (e.core ▸ .refl) e.later

theorem During.more (h : During w cfg u k ok a s) : During w cfg u (k + 1) ok a s := { h with arms := Nat.le_succ_of_le h.arms }

theorem During.owns (h : During w cfg u k ok a s) : Owns (some u) s.core.live := h.ui ▸ h.ending.owns

theorem During.done (h : During w cfg u k true a s) : Done w cfg k a s := by
  obtain ⟨l, h1, h2, h3, h4, h5, h6⟩ := h.live
  exact ⟨⟨h.ending.toAlive, .inl ⟨h.health, u, l, h.ui, h1, h2, h3, h4 rfl, h5, h6⟩, fun _ => h.ending.few, by rw [h.health]; exact h.ending.paid⟩,
    h.later, h.phase, h.wanted, h.arms, .inl (Nat.le_of_eq h.made)⟩

theorem Good.during {s : State} (h : Good w cfg s) (hu : s.core.ui = some u) : During w cfg u 0 true s s := by
  rcases h.state with ⟨p, u', l, h0, h1, h2, h3, h4, h5, h6⟩ | d
  · have hh : s.core.health ≠ .stopped := by rw [p]; nofun
    have e : u' = u := by rw [h0] at hu; exact Option.some.inj hu
    exact ⟨⟨h.toAlive, h.few hh, by have := h.paid; simpa [p] using this⟩, .refl, p, hu, ⟨l, h1, e ▸ h2, h3, fun _ => h4, h5, h6⟩, rfl, rfl, Nat.le_refl _, rfl⟩
  · rw [d.ui] at hu; exact absurd hu nofun

theorem Remade.done (h : During w cfg u k ok a s) (g : Remade w cfg 1 s t) : Done w cfg k a t :=
  ⟨g.good, h.later.trans g.later, g.made.phase.trans h.phase, g.made.wanted.trans h.wanted, g.made.arms ▸ h.arms, .inr ⟨h.made ▸ g.made.made, g.detached⟩⟩

/-- 理由を読まずに止める。 -/
theorem halt_safe (hi : Calm inner) {e : Err} (h : During w cfg u k ok a s) {f : Unit → M β} {Q : β → State → Prop} (hq : ∀ t, Done w cfg k a t → Safe (f ()) t Q (Done w cfg k a)) :
    Safe (clock w >>= fun t => stopped w cfg inner e t >>= f) s Q (Done w cfg k a) := by
  refine .seq (clock_now h.ending.past) (fun x t ⟨n, m⟩ => ?_) fun _ h => h.elim
  have ht := h.same m
  exact .seq (stopped_safe hi ht.ending n) (fun _ v g => hq v (g.done ht)) fun v g => g.done ht

theorem failed_safe (hi : Calm inner) (h : During w cfg u k ok a s) : Safe (failed w cfg inner u) s (fun _ t => Done w cfg k a t) (Done w cfg k a) := by
  unfold failed
  obtain ⟨l, hl, hu⟩ := h.owns
  refine .seq (alive_safe hl hu) (fun a t ⟨ea, e⟩ => ?_) fun _ h => h.elim
  subst e
  exact halt_safe hi h fun _ g => .pure g

theorem Called.during {l l' : Live} (h : During w cfg u k true a s) (hl : s.core.live = some l) (g : Called w u l s ok l' t) :
    During w cfg u k ok a t := by
  obtain ⟨l0, h1, h2, h3, h4, h5, h6⟩ := h.live
  obtain rfl : l0 = l := by rw [h1] at hl; exact Option.some.inj hl
  have e := g.core
  have o := h.ending
  exact ⟨⟨⟨by rw [e]; exact o.open_, by rw [e]; show Owns s.core.ui _; rw [h.ui]; exact ⟨l', rfl, g.serial⟩, ⟨by rw [e]; exact o.ledger.recent, by rw [e]; exact o.ledger.few⟩,
      o.past.later g.later (by rw [e]), by rw [e]; exact o.gen⟩, by rw [e]; exact o.few, by rw [e]; exact o.paid⟩,
    h.later.trans g.later, by rw [e]; exact h.health, by rw [e]; exact h.ui, ⟨l', by rw [e], g.serial, g.failed, fun _ _ => g.armed, g.long ▸ h5, by rw [e, g.long]; exact h6⟩,
    by rw [e]; exact h.phase, by rw [e]; exact h.wanted, by rw [e]; exact h.arms, by rw [e]; exact h.made⟩

/-- 始めた 1 巡の途中。`ok` なら、制限時間は設定してあり、wasm を呼べる。 -/
def Round (w : World) (cfg : Config) (u k : Nat) (a : State) (ok : Bool) (t : State) : Prop :=
  During w cfg u k ok a t ∧ (ok = true → t.core.opened = true)

theorem Round.call {what : Nat} (h : Round w cfg u k a true s) : Safe (call w u what) s (Round w cfg u k a) (fun _ => False) := by
  obtain ⟨l, h1, h2, h3, h4, _, _⟩ := h.1.live
  have o := h.2 rfl
  exact (call_safe ⟨h1, h2, h3, h4 rfl o⟩).mono (fun ok t ⟨l', g⟩ => ⟨g.during h.1 h1, fun _ => by rw [g.core]; exact o⟩) fun _ => id

theorem Round.like (h : Round w cfg u k a ok s) (e : Like s.core t.core) (l : Later w s t) : Round w cfg u k a ok t := ⟨h.1.like e l, fun x => e.opened.trans (h.2 x)⟩

theorem Round.next {m : M Bool} (h : Round w cfg u k a ok s) (hm : Round w cfg u k a true s → Safe m s (Round w cfg u k a) (fun _ => False)) :
    Safe (next ok m) s (Round w cfg u k a) (fun _ => False) := by
  unfold Host.next
  cases ok
  · exact .pure h
  · exact hm h

/-- 組み立て用の長い制限時間は、画面が決まるまでの、はじめの 2 巡だけ -/
theorem long_le {long round : Nat} {settled : Bool} (h1 : long ≤ 2) (h2 : long ≤ round) :
    (if !settled && decide (round < 2) then long + 1 else long) ≤ 2 ∧ (if !settled && decide (round < 2) then long + 1 else long) ≤ round + 1 := by
  by_cases h : round < 2
  · cases settled <;> simp [h] <;> omega
  · simp [h]; omega

theorem openFrame_safe (h : During w cfg u k true a s) : Safe (openFrame w u) s (Round w cfg u (k + 1) a) (fun _ => False) := by
  unfold openFrame
  obtain ⟨l, h1, h2, h3, h4, h5, h6⟩ := h.live
  refine .look (.ite (fun o => .pure ⟨h.more, fun _ => o⟩) fun o => ?_)
  -- 制限時間を設定する
  have harm : Safe (arm u (!s.core.settled && decide (s.core.round < 2))) s (fun _ t => ∃ l', Later w s t ∧ t.core = { s.core with arms := s.core.arms + 1, live := some l' } ∧
      l'.serial = u ∧ l'.failed = false ∧ l'.armed = true ∧ l'.long ≤ 2 ∧ l'.long ≤ s.core.round + 1) (fun _ => False) := by
    unfold arm
    refine .seq (alive_safe h1 h2) (fun b t ⟨eb, e⟩ => ?_) fun _ h => h.elim
    subst e eb
    refine .ite (fun x => by simp [h3] at x) fun _ => ?_
    refine .seq (note_safe (w := w)) (fun _ v m => ⟨{ b with armed := true, long := if !t.core.settled && decide (t.core.round < 2) then b.long + 1 else b.long },
      m.later, by rw [← m.core], h2, h3, rfl, long_le h5 h6⟩) fun _ h => h.elim
  refine .seq harm (fun _ t ⟨l', lt, e, g2, g3, g4, g5, g6⟩ => .core ?_) fun _ h => h.elim
  refine .seq (call_safe (l := l') ⟨by rw [e], g2, g3, g4⟩) (fun ok v ⟨l'', g⟩ => .core (.pure ⟨?_, fun o => o⟩)) fun _ h => h.elim
  have ev := g.core
  simp only [e] at ev
  have lv : Later w s v := lt.trans g.later
  have q := h.ending
  exact ⟨⟨⟨by rw [ev]; exact q.open_, by rw [ev]; show Owns s.core.ui _; rw [h.ui]; exact ⟨l'', rfl, g.serial⟩, ⟨by rw [ev]; exact q.ledger.recent, by rw [ev]; exact q.ledger.few⟩,
      q.past.later lv (by rw [ev]), by rw [ev]; exact q.gen⟩, by rw [ev]; exact q.few, by rw [ev]; exact q.paid⟩,
    h.later.trans lv, by rw [ev]; exact h.health, by rw [ev]; exact h.ui,
    ⟨l'', by rw [ev], g.serial, g.failed, fun _ _ => g.armed, g.long ▸ g5, by rw [ev, g.long]; exact g6⟩,
    by rw [ev]; exact h.phase, by rw [ev]; exact h.wanted, by rw [ev]; exact Nat.succ_le_succ h.arms, by rw [ev]; exact h.made⟩

theorem fitted_safe (h : Round w cfg u k a true s) : Safe (fitted w u) s (Round w cfg u k a) (fun _ => False) := by
  unfold fitted
  exact .look (.ite (fun _ => .soft (Round.call (h.like .refl fun _ => Int.le_refl _))) fun _ => .pure h)

theorem chunks_safe : ∀ (n : Nat) {s : State}, Round w cfg u k a true s → Safe (chunks w u n) s (Round w cfg u k a) (fun _ => False)
  | 0, _, h => h.call
  | n + 1, _, h => .seq h.call (fun _ _ g => g.next (chunks_safe n)) fun _ => id

theorem send_safe {t : Nat} (h : Round w cfg u k a true s) : Safe (send w cfg u t) s (Round w cfg u k a) (fun _ => False) := by
  unfold send
  refine .ite (fun _ => h.call) fun _ => .seq h.call (fun ok v g => ?_) fun _ => id
  obtain ⟨l, h1, h2, _⟩ := g.1.live
  refine .seq (alive_safe h1 h2) (fun b x ⟨_, e⟩ => ?_) fun _ h => h.elim
  subst e
  refine .ite (fun q => ?_) fun _ => .pure g
  simp only [Bool.and_eq_true] at q
  obtain rfl := q.1
  exact chunks_safe _ g

theorem flush_safe {rest : UInt32} : ∀ (n : Nat) {s : State}, Round w cfg u k a true s → Safe (flush w cfg u rest n) s (Round w cfg u k a) (fun _ => False)
  | 0, _, h => .pure h
  | n + 1, _, h => by
    unfold flush
    refine .ite (fun _ => flush_safe n h) fun _ => .seq (send_safe h) (fun ok v g => ?_) fun _ => id
    cases ok
    · exact .pure g
    · exact .soft (flush_safe n (g.like .refl fun _ => Int.le_refl _))

theorem flushAll_safe (h : Round w cfg u k a true s) : Safe (flushAll w cfg u) s (Round w cfg u k a) (fun _ => False) := by
  obtain ⟨l, h1, h2, _⟩ := h.1.live
  refine .seq (alive_safe h1 h2) (fun b x ⟨_, e⟩ => ?_) fun _ h => h.elim
  subst e
  exact .look (flush_safe 32 h)

/-- wasm を呼び終えた。もう 1 度呼ぶには、制限時間を設定し直すことになる。 -/
def Between (w : World) (cfg : Config) (u k : Nat) (a : State) (ok : Bool) (t : State) : Prop := During w cfg u k ok a t ∧ t.core.opened = false

theorem ask1_safe (h : During w cfg u k true a s) : Safe (ask1 w cfg u) s (Between w cfg u (k + 1) a) (fun _ => False) := by
  unfold ask1
  refine .seq (openFrame_safe h) (fun _ _ g => ?_) fun _ => id
  refine .seq (g.next fitted_safe) (fun _ _ g => ?_) fun _ => id
  refine .seq (g.next flushAll_safe) (fun _ _ g => ?_) fun _ => id
  refine .seq (g.next Round.call) (fun _ t g => .core (.pure ⟨?_, rfl⟩)) fun _ => id
  obtain ⟨h, _⟩ := g
  obtain ⟨l, h1, h2, h3, _, h5, h6⟩ := h.live
  have q := h.ending
  refine ⟨⟨⟨q.open_, ?_, ⟨q.ledger.recent, q.ledger.few⟩, q.past, q.gen⟩, q.few, q.paid⟩, h.later, h.health, h.ui, ⟨{ l with armed := false }, ?_, h2, h3, fun _ => nofun, h5, h6⟩,
    h.phase, h.wanted, h.arms, h.made⟩
  · show Owns t.core.ui _
    rw [h.ui, h1]; exact ⟨_, rfl, h2⟩
  · show t.core.live.map _ = _
    rw [h1]; rfl

theorem notices_safe (hi : Calm inner) : ∀ (n i : Nat) {s : State}, Owns (some u) s.core.live → s.core.closed = false →
    Safe (notices w inner u i n) s (fun _ t => Same w s t) (Same w s)
  | 0, _, _, _, _ => .pure .refl
  | n + 1, i, s, ⟨l, hl, hu⟩, hc => by
    refine .seq (alive_safe hl hu) (fun _ t ⟨_, e⟩ => ?_) fun _ h => h.elim
    subst e
    exact .seq (tell_safe hi hc) (fun _ u h => (notices_safe hi n (i + 1) ⟨l, h.core ▸ hl, hu⟩ (h.core ▸ hc)).mono (fun _ _ g => h.trans g) fun _ g => h.trans g) fun _ => id

theorem deliver_safe (hi : Calm inner) (hl : Owns (some u) s.core.live) (hc : s.core.closed = false) :
    Safe (deliver w inner u) s (fun _ t => Same w s t) (Same w s) := by
  unfold deliver
  refine .seq (logs_safe hi hl hc) (fun _ t h => ?_) fun _ => id
  have ow : Owns (some u) t.core.live := h.core ▸ hl
  obtain ⟨l, gl, gu⟩ := ow
  refine .seq (alive_safe gl gu) (fun _ v ⟨_, e⟩ => ?_) fun _ h => h.elim
  subst e
  exact (notices_safe hi _ 0 ⟨l, gl, gu⟩ (h.core ▸ hc)).mono (fun _ _ g => h.trans g) fun _ g => h.trans g

/-- 木に当てても、UI の寿命に関わるものは変わらない。 -/
theorem applyTree_safe {full : Bool} {sent : Sent} : Safe (applyTree full sent) s (fun _ t => Like s.core t.core ∧ t.core.opened = s.core.opened ∧ Later w s t) (fun _ => False) := by
  unfold applyTree
  refine .look ?_
  cases sent <;> cases full <;> cases s.core.treeWaits <;>
    simp [Safe, core, soft, bind, pure] <;> exact ⟨by constructor <;> rfl, fun _ => Int.le_refl _⟩

/-- 1 巡の終わり。もう 1 巡するか、フレームが終わったか -/
def Turned (w : World) (cfg : Config) (u k : Nat) (a : State) : Except Err (Bool × Info) → State → Prop
  | .ok (true, _), t => Between w cfg u k a true t
  | _, t => Done w cfg k a t

theorem deliver_during (hi : Calm inner) (h : During w cfg u k true a s) (ho : s.core.opened = false) :
    Safe (deliver w inner u) s (fun _ t => Between w cfg u k a true t) (Done w cfg k a) :=
  (deliver_safe hi h.owns h.ending.open_).mono (fun _ _ g => ⟨h.same g, g.core ▸ ho⟩) fun _ g => (h.same g).done

theorem take_safe (hi : Calm inner) {second : Bool} (h : Between w cfg u k a true s) :
    Safe (take w cfg inner u second) s (Turned w cfg u k a) (Done w cfg k a) := by
  obtain ⟨h, ho⟩ := h
  obtain ⟨l, h1, h2, _⟩ := h.live
  unfold take
  refine .seq (alive_safe h1 h2) (fun b x ⟨_, e⟩ => ?_) fun _ h => h.elim
  subst e
  refine .look (.ite (fun _ => .ite (fun _ => ?_) fun _ => .soft (.core ?_)) fun _ => ?_)
  · exact halt_safe hi h fun _ g => .pure g
  · refine .seq (deliver_during hi (h.like (by constructor <;> rfl) fun _ => Int.le_refl _) ho) (fun _ v g => .pure ?_) fun _ => id
    exact g.1.done
  · refine .seq (applyTree_safe (w := w)) (fun ok v ⟨e, o, lv⟩ => ?_) fun _ h => h.elim
    have hv := h.like e lv
    refine .ite (fun _ => halt_safe hi hv fun _ g => .pure g) fun _ => .soft (.core ?_)
    refine .seq (deliver_during hi (hv.like (by constructor <;> rfl) fun _ => Int.le_refl _) (o.trans ho)) (fun _ v g => ?_) fun _ => id
    refine .ite (fun _ => .pure g) fun _ => .core (.pure ?_)
    show Done w cfg k a _
    refine During.done (u := u) ?_
    exact g.1.like (by constructor <;> rfl) fun _ => Int.le_refl _

theorem turn_safe (hi : Calm inner) {second : Bool} (h : During w cfg u k true a s) :
    Safe (turn w cfg inner u second) s (Turned w cfg u (k + 1) a) (Done w cfg (k + 1) a) := by
  unfold turn
  refine .seq (ask1_safe h) (fun ok v g => ?_) fun _ h => h.elim
  cases ok
  · exact .seq (failed_safe hi g.1) (fun _ _ q => .pure q) fun _ => id
  · exact take_safe hi g

theorem run_safe (hi : Calm inner) (h : During w cfg u k true a s) :
    Safe (run w cfg inner u) s (fun _ t => Done w cfg (k + 2) a t) (Done w cfg (k + 2) a) := by
  have up : ∀ {t}, Done w cfg (k + 1) a t → Done w cfg (k + 2) a t := fun g => { g with arms := Nat.le_succ_of_le g.arms }
  unfold run
  refine .seq (turn_safe hi h) (fun r v g => ?_) fun _ => up
  match r, g with
  | .error _, g => exact .pure (up g)
  | .ok (false, _), g => exact .pure (up g)
  | .ok (true, _), g =>
    refine .seq (turn_safe hi g.1) (fun r v g => ?_) fun _ => id
    match r, g with
    | .error _, g => exact .pure g
    | .ok (false, _), g => exact .pure g
    | .ok (true, _), g => exact .pure g.1.done

end round

/-! ## API -/

/-- `init` する前 -/
structure Fresh (w : World) (cfg : Config) (s : State) : Prop extends Alive w cfg s where
  ui     : s.core.ui = none
  health : s.core.health = .running
  few    : s.core.recent.length ≤ cfg.maxRestarts
  paid   : Paid s.core 0

/-- 片付けた後 -/
structure Gone (w : World) (cfg : Config) (s : State) : Prop where
  closed : s.core.closed = true
  ui     : s.core.ui = none
  live   : s.core.live = none
  ledger : Ledger cfg s.core
  past   : Past w s
  paid   : Paid s.core 0

/-- API の呼び出しの境目で、いつも成り立つこと -/
def Inv (w : World) (cfg : Config) (s : State) : Prop := match s.core.phase with
  | .uninit => Fresh w cfg s
  | .idle => Good w cfg s
  | .inFrame => Good w cfg s
  | .delivering => False
  | .shutdown => Gone w cfg s

/-- API の 1 回の呼び出しで変わるもの。`made` は起こしてよい UI の数、`arms` は制限時間を設定してよい回数 (= wasm を続けて動かしてよい区間の数) -/
structure Moved (w : World) (cfg : Config) (made arms : Nat) (s t : State) : Prop where
  inv   : Inv w cfg t
  later : Later w s t
  made  : t.core.made ≤ s.core.made + made
  arms  : t.core.arms ≤ s.core.arms + arms

section api
variable {s t : State} {m k : Nat}

theorem Moved.stay (h : Inv w cfg s) : Moved w cfg m k s s := ⟨h, .refl, Nat.le_add_right _ _, Nat.le_add_right _ _⟩

theorem Inv.good (h : Inv w cfg s) (hp : s.core.phase = .idle ∨ s.core.phase = .inFrame) : Good w cfg s := by
  unfold Inv at h
  rcases hp with e | e <;> rw [e] at h <;> exact h

theorem Good.inv (h : Good w cfg s) (hp : s.core.phase = .idle ∨ s.core.phase = .inFrame) : Inv w cfg s := by
  unfold Inv
  rcases hp with e | e <;> rw [e] <;> exact h

/-- フレームの段階だけを変える。 -/
theorem Good.phase (h : Good w cfg s) (p : Phase) : Good w cfg { s with core := { s.core with phase := p } } := by
  have o := h.ledger
  refine ⟨⟨h.open_, h.owns, ⟨o.recent, o.few⟩, h.past, h.gen⟩, ?_, h.few, h.paid⟩
  rcases h.state with u | d
  · exact .inl ⟨u.health, u.live⟩
  · exact .inr ⟨d.health, d.ui, d.opened⟩

theorem init_safe (hi : Calm inner) (h : Inv w cfg s) : Safe (init w cfg inner) s (fun _ t => Moved w cfg 2 0 s t) (Moved w cfg 2 0 s) := by
  unfold init
  refine .look (.ite (fun _ => .pure (.stay h)) fun hp => .core ?_)
  have hp : s.core.phase = .uninit := by simpa using hp
  have f : Fresh w cfg s := by unfold Inv at h; rw [hp] at h; exact h
  have o := f.ledger
  have v : Vacant w cfg { s with core := { s.core with phase := .idle, wanted := s.core.wanted + 1 } } :=
    ⟨⟨f.open_, f.owns, ⟨o.recent, o.few⟩, f.past, f.gen⟩, f.ui, f.few, by have := f.paid; simp only [Paid] at this ⊢; omega⟩
  refine .seq (clock_safe (w := w)) (fun t0 s1 ⟨_, c⟩ => ?_) fun _ h => h.elim
  have v1 : Vacant w cfg s1 := ⟨⟨c.core ▸ v.open_, c.core ▸ v.owns, c.core ▸ v.ledger, v.past.later c.later (by rw [c.core]), c.core ▸ v.gen⟩, c.core ▸ v.ui, c.core ▸ v.few, c.core ▸ v.paid⟩
  have e1 := c.core
  have l1 : Later w s s1 := c.later
  have fin : ∀ {n x}, n ≤ 2 → Good w cfg x → Made n s1.core x.core → Later w s1 x → Moved w cfg 2 0 s x := fun {n x} hn g d l =>
    ⟨g.inv (.inl (d.phase.trans (by rw [e1]))), l1.trans l, by have := d.made; rw [e1] at this; exact Nat.le_trans this (Nat.add_le_add_left hn _), by rw [d.arms, e1]; exact Nat.le_refl _⟩
  refine .seq (create_good hi v1) (fun r x ⟨h1, h2⟩ => ?_) fun x ⟨g, d, l, _⟩ => fin (by omega) g d l
  match r with
  | none => obtain ⟨g, d, l, _⟩ := h1 rfl; exact .pure (fin (by omega) g d l)
  | some e =>
    obtain ⟨g, d, l, _⟩ := h2 nofun
    refine .ite (fun _ => ?_) fun _ => ?_
    · refine .seq (clock_now g.past) (fun t1 y ⟨n, c⟩ => ?_) fun _ h => h.elim
      have gy : Ending w cfg y := g.like (c.core ▸ .refl) c.later
      have fin2 : ∀ z, Remade w cfg 1 y z → Moved w cfg 2 0 s z := fun z q => fin (by omega) q.good (d.trans (c.core ▸ q.made)) (l.trans (c.later.trans q.later))
      exact .seq (stopped_safe hi gy n) (fun _ z q => .look (.pure (fin2 z q))) fin2
    · refine .look (.core ?_)
      have fin3 : ∀ z, z.core = { { x.core with ui := none, phase := .uninit, health := .running } with live := none } ∧ Later w x z → Moved w cfg 2 0 s z := fun z ⟨ez, lz⟩ => by
        have o := g.ledger
        refine ⟨?_, l1.trans (l.trans lz), ?_, ?_⟩
        · unfold Inv
          rw [ez]
          exact ⟨⟨by rw [ez]; exact g.open_, by rw [ez]; rfl, ⟨by rw [ez]; exact o.recent, by rw [ez]; exact o.few⟩, g.past.later lz (by rw [ez]), by rw [ez]; exact g.gen⟩,
            by rw [ez], by rw [ez], by rw [ez]; exact g.few, by rw [ez]; exact g.paid⟩
        · rw [ez]; have := d.made; rw [e1] at this; exact Nat.le_succ_of_le this
        · rw [ez]; show x.core.arms ≤ _; rw [d.arms, e1]; exact Nat.le_refl _
      exact .seq (disposeOld_safe hi (s := { x with core := { x.core with ui := none, phase := .uninit, health := .running } }) g.owns g.open_)
        (fun _ z q => .pure (fin3 z q)) fin3

/-- 動いている UI に別れを告げて閉じる。ここでもう 1 度だけ wasm を呼ぶ。 -/
theorem farewell_safe (ho : Owns s.core.ui s.core.live) (hf : ∀ l, s.core.live = some l → l.failed = false) :
    Safe (farewell w s.core.ui) s (fun _ t => Later w s t ∧ ∃ n, n ≤ s.core.arms + 1 ∧ t.core = { s.core with live := none, arms := n }) (fun _ => False) := by
  unfold farewell
  match hu : s.core.ui, ho with
  | none, ho => exact .pure ⟨.refl, s.core.arms, Nat.le_succ _, by rw [← (ho : s.core.live = none)]⟩
  | some u, ⟨l, hl, hs⟩ =>
    refine .seq (Q := fun _ t => ∃ l', Later w s t ∧ t.core = { s.core with arms := s.core.arms + 1, live := some l' } ∧ l'.serial = u ∧ l'.failed = false ∧ l'.armed = true) ?_
      (fun _ x ⟨l', lx, e, e1, e2, e3⟩ => ?_) fun _ h => h
    · unfold arm
      refine .seq (alive_safe hl hs) (fun b t ⟨eb, e⟩ => ?_) fun _ h => h.elim
      subst e eb
      refine .ite (fun x => by simp [hf b hl] at x) fun _ => ?_
      exact .seq (note_safe (w := w)) (fun _ v m => ⟨{ b with armed := true, long := if false then b.long + 1 else b.long }, m.later, by rw [← m.core], hs, hf b hl, rfl⟩) fun _ h => h.elim
    · refine .seq (call_safe (l := l') ⟨by rw [e], e1, e2, e3⟩) (fun ok v ⟨l'', g⟩ => ?_) fun _ h => h.elim
      refine (close_safe (w := w) (u := u) ⟨l'', by rw [g.core], g.serial⟩).mono (fun _ y ⟨ey, ly⟩ => ⟨lx.trans (g.later.trans ly), s.core.arms + 1, Nat.le_refl _, ?_⟩) fun _ h => h
      rw [ey, g.core, e]

theorem Inv.alive (h : Inv w cfg s) (hp : s.core.phase ≠ .shutdown) : Alive w cfg s := by
  unfold Inv at h
  revert h hp
  cases s.core.phase <;> intro h hp
  · exact h.toAlive
  · exact h.toAlive
  · exact h.toAlive
  · exact h.elim
  · exact absurd rfl hp

/-- UI を起こした数は、ゲームに頼まれた数と、止まった数の和まで。 -/
theorem Inv.paid (h : Inv w cfg s) (hp : s.core.phase ≠ .shutdown) : Paid s.core 0 := by
  unfold Inv at h
  revert h hp
  cases s.core.phase <;> intro h hp
  · exact h.paid
  · exact Nat.le_trans (Nat.le_add_right _ _) h.paid
  · exact Nat.le_trans (Nat.le_add_right _ _) h.paid
  · exact h.elim
  · exact absurd rfl hp

/-- 動いている UI があれば、まだ失敗していない。 -/
theorem Inv.healthy (h : Inv w cfg s) : ∀ l, s.core.live = some l → l.failed = false := by
  have g : Good w cfg s → ∀ l, s.core.live = some l → l.failed = false := fun h l hl => by
    rcases h.state with ⟨_, u, l', _, h1, _, h3, _⟩ | d
    · rw [h1] at hl; exact Option.some.inj hl ▸ h3
    · have := h.owns; rw [d.ui] at this; rw [(this : _ = _)] at hl; cases hl
  unfold Inv at h
  revert h
  cases s.core.phase <;> intro h
  · intro l hl; have := h.owns; rw [h.ui] at this; rw [(this : _ = _)] at hl; cases hl
  · exact g h
  · exact g h
  · exact h.elim
  · intro l hl; rw [h.live] at hl; cases hl

theorem shutdown_safe (h : Inv w cfg s) : Safe (shutdown w) s (fun _ t => Moved w cfg 0 1 s t) (Moved w cfg 0 1 s) := by
  unfold shutdown leave
  refine .seq (Q := fun r t => (∀ e, r = .error e → t = s) ∧ (∀ n, r = .ok n → Later w s t ∧ t.core.closed = false ∧ Ledger cfg t.core ∧ Past w t ∧ t.core.phase = .shutdown ∧
      t.core.ui = none ∧ t.core.live = none ∧ t.core.made = s.core.made ∧ t.core.arms ≤ s.core.arms + 1 ∧ Paid t.core 0)) ?_ (fun r t ⟨h1, h2⟩ => ?_) fun _ h => h
  · refine .look ?_
    have go : s.core.phase ≠ .shutdown → Safe (do farewell w s.core.ui; core fun c => { c with ui := none, phase := .shutdown, treeWaits := true }; return .ok 0) s
        (fun (r : Except Err Nat) t => (∀ e, r = .error e → t = s) ∧ (∀ n, r = .ok n → Later w s t ∧ t.core.closed = false ∧ Ledger cfg t.core ∧ Past w t ∧ t.core.phase = .shutdown ∧
          t.core.ui = none ∧ t.core.live = none ∧ t.core.made = s.core.made ∧ t.core.arms ≤ s.core.arms + 1 ∧ Paid t.core 0)) (Moved w cfg 0 1 s) := fun hp => by
      have a := h.alive hp
      have o := a.ledger
      refine .seq (farewell_safe a.owns h.healthy) (fun _ t ⟨l, n, hn, e⟩ => .core (.pure ⟨nofun, fun _ _ => ⟨l, ?_, ?_, ?_, rfl, rfl, ?_, ?_, ?_, ?_⟩⟩)) fun _ h => h.elim
      · rw [e]; exact a.open_
      · rw [e]; exact ⟨o.recent, o.few⟩
      · exact (a.past.later l (by rw [e]))
      · rw [e]
      · rw [e]
      · rw [e]; exact hn
      · have p := h.paid hp
        simp only [Paid] at p ⊢
        rw [e]
        exact p
    cases hp : s.core.phase
    · exact go (by rw [hp]; nofun)
    · exact go (by rw [hp]; nofun)
    · exact .pure ⟨fun _ _ => rfl, nofun⟩
    · exact .pure ⟨fun _ _ => rfl, nofun⟩
    · exact .pure ⟨fun _ _ => rfl, nofun⟩
  · match r with
    | .error e => rw [h1 e rfl]; exact .pure (.stay h)
    | .ok n =>
      obtain ⟨l, hc, o, p, hp, hu, hl, hm, ha, pd⟩ := h2 n rfl
      refine .seq (Q := fun _ x => x = t) (by unfold use; refine .look (.ite (fun x => by simp [hc] at x) fun _ => .pure rfl)) (fun _ x e => ?_) fun _ h => h
      subst e
      refine .seq (note_safe (w := w)) (fun _ y m => .core (.pure ⟨?_, l.trans m.later, ?_, ?_⟩)) fun _ h => h.elim
      · unfold Inv
        show match y.core.phase with | .uninit => _ | .idle => _ | .inFrame => _ | .delivering => _ | .shutdown => _
        rw [m.core, hp]
        exact ⟨rfl, hu, hl, ⟨o.recent, o.few⟩, p.later m.later rfl, pd⟩
      · show y.core.made ≤ _; rw [m.core, hm]; exact Nat.le_refl _
      · show y.core.arms ≤ _; rw [m.core]; exact ha

/-- フレームの外で UI を作り直す仕事のあいだに変わるもの -/
structure Kept (w : World) (cfg : Config) (made : Nat) (s t : State) : Prop where
  good  : Good w cfg t
  later : Later w s t
  phase : t.core.phase = s.core.phase
  made  : t.core.made ≤ s.core.made + made
  arms  : t.core.arms = s.core.arms

theorem Kept.trans {m n : Nat} {a b c : State} (h : Kept w cfg m a b) (g : Kept w cfg n b c) : Kept w cfg (m + n) a c :=
  ⟨g.good, h.later.trans g.later, g.phase.trans h.phase, by have := h.made; have := g.made; omega, g.arms.trans h.arms⟩

theorem Good.like (h : Good w cfg s) (e : Like s.core t.core) (l : Later w s t) : Good w cfg t := by
  refine ⟨⟨e.closed.trans h.open_, by rw [e.ui, e.live]; exact h.owns, ⟨by rw [e.recent, e.faults]; exact h.ledger.recent, by rw [e.faults]; exact h.ledger.few⟩,
    h.past.later l e.faults, e.gen ▸ h.gen⟩, ?_, by rw [e.health, e.recent]; exact h.few, by have := h.paid; simp only [Paid] at this ⊢; rw [e.made, e.faults, e.wanted, e.health]; exact this⟩
  rcases h.state with u | d
  · exact .inl ⟨e.health.trans u.health, by rw [e.ui, e.live, e.opened, e.round]; exact u.live⟩
  · exact .inr ⟨by rw [e.health]; exact d.health, e.ui.trans d.ui, e.opened.trans d.opened⟩

theorem closeOld_safe (ho : Owns s.core.ui s.core.live) : Safe (closeOld s.core.ui) s (fun _ t => t.core = { s.core with live := none } ∧ Later w s t) (fun _ => False) := by
  match hu : s.core.ui, ho with
  | none, ho => exact .pure ⟨by rw [← (ho : s.core.live = none)], .refl⟩
  | some u, ho => exact close_safe ho

theorem recycleNow_safe (hi : Calm inner) (h : Good w cfg s) : Safe (recycleNow w cfg inner) s (fun _ t => Kept w cfg 2 s t) (Kept w cfg 2 s) := by
  unfold recycleNow
  refine .soft (.look ?_)
  have hs : Good w cfg { s with soft := { s.soft with recycleAsked := false } } := h.like .refl fun _ => Int.le_refl _
  refine .ite (fun _ => .pure ⟨hs, fun _ => Int.le_refl _, rfl, Nat.le_add_right _ _, rfl⟩) fun hr => ?_
  have hr : s.core.health = .running := by simpa using hr
  refine .seq (clock_now (w := w) hs.past) (fun t0 s1 ⟨n1, c1⟩ => ?_) fun _ h => h.elim
  have e1 : s1.core = s.core := c1.core
  have l1 : Later w s s1 := c1.later
  rw [show ({ s with soft := { s.soft with recycleAsked := false } } : State).core.ui = s1.core.ui by rw [e1]]
  refine .seq (closeOld_safe (w := w) (e1 ▸ h.owns)) (fun _ s2 ⟨e2, l2⟩ => .core ?_) fun _ h => h.elim
  rw [e1] at e2
  have o := h.ledger
  have v : Vacant w cfg { s2 with core := { s2.core with ui := none, wanted := s2.core.wanted + 1 } } := by
    rw [e2]
    refine ⟨⟨h.open_, rfl, ⟨o.recent, o.few⟩, h.past.later (l1.trans l2) rfl, h.gen⟩, rfl, h.few (by rw [hr]; nofun), ?_⟩
    have := h.paid
    simp only [Paid, hr] at this ⊢
    simp at this
    omega
  have fin : ∀ {n x}, n ≤ 2 → Good w cfg x → Made n { s2.core with ui := none, wanted := s2.core.wanted + 1 } x.core →
      Later w { s2 with core := { s2.core with ui := none, wanted := s2.core.wanted + 1 } } x → Kept w cfg 2 s x := fun {n x} hn g d l =>
    ⟨g, l1.trans (l2.trans l), by rw [d.phase, e2], by have := d.made; rw [e2] at this; exact Nat.le_trans this (Nat.add_le_add_left hn _), by rw [d.arms, e2]⟩
  refine .seq (create_good hi v) (fun r x ⟨h1, h2⟩ => ?_) fun x ⟨g, d, l, _⟩ => fin (by omega) g d l
  match r with
  | none => obtain ⟨g, d, l, _⟩ := h1 rfl; exact .pure (fin (by omega) g d l)
  | some e =>
    obtain ⟨g, d, l, f⟩ := h2 nofun
    have n2 : Now w t0 x := n1.later (l2.trans l) (by rw [f, e2, e1])
    have fin2 : ∀ z, Remade w cfg 1 x z → Kept w cfg 2 s z := fun z q => fin (by omega) q.good (d.trans q.made) (l.trans q.later)
    exact .seq (stopped_safe hi g n2) (fun _ z q => .pure (fin2 z q)) fin2

theorem Kept.moved {m : Nat} (h : Kept w cfg m s t) (hp : s.core.phase = .idle ∨ s.core.phase = .inFrame) : Moved w cfg m 0 s t :=
  ⟨h.good.inv (h.phase ▸ hp), h.later, h.made, Nat.le_of_eq h.arms⟩

theorem recycle_safe (hi : Calm inner) (h : Inv w cfg s) : Safe (recycle w cfg inner) s (fun _ t => Moved w cfg 2 0 s t) (Moved w cfg 2 0 s) := by
  unfold recycle
  refine .look ?_
  have hd : s.core.phase ≠ .delivering := fun e => by unfold Inv at h; rw [e] at h; exact h
  cases hp : s.core.phase
  · exact .pure (.stay h)
  · exact (recycleNow_safe hi (h.good (.inl hp))).mono (fun _ _ g => g.moved (.inl hp)) fun _ g => g.moved (.inl hp)
  · have g : Good w cfg { s with soft := { s.soft with recycleAsked := true } } := (h.good (.inr hp)).like .refl fun _ => Int.le_refl _
    exact .soft (.pure ⟨g.inv (.inr hp), fun _ => Int.le_refl _, Nat.le_add_right _ _, Nat.le_refl _⟩)
  · exact absurd hp hd
  · exact .pure (.stay h)

theorem Good.vacant (h : Good w cfg s) (hr : s.core.health = .restarting) : Vacant w cfg s := by
  have hu : s.core.ui = none := by
    rcases h.state with u | d
    · rw [u.health] at hr; cases hr
    · exact d.ui
  exact ⟨h.toAlive, hu, h.few (by rw [hr]; nofun), by have := h.paid; simpa [hr] using this⟩

theorem restartIfDue_safe (hi : Calm inner) (h : Good w cfg s) : Safe (restartIfDue w cfg inner) s (fun _ t => Kept w cfg 1 s t) (Kept w cfg 1 s) := by
  unfold restartIfDue
  refine .look (.ite (fun hr => ?_) fun _ => .pure ⟨h, .refl, rfl, Nat.le_add_right _ _, rfl⟩)
  refine .seq (clock_safe (w := w)) (fun t0 s1 ⟨_, c⟩ => ?_) fun _ h => h.elim
  have g1 : Good w cfg s1 := h.like (c.core ▸ .refl) c.later
  refine .ite (fun _ => ?_) fun _ => .pure ⟨g1, c.later, by rw [c.core], by rw [c.core]; exact Nat.le_add_right _ _, by rw [c.core]⟩
  refine .seq (clock_safe (w := w)) (fun t1 s2 ⟨_, d⟩ => ?_) fun _ h => h.elim
  have e2 : s2.core = s.core := d.core.trans c.core
  have g2 : Good w cfg s2 := g1.like (d.core ▸ .refl) d.later
  have fin : ∀ z, Remade w cfg 1 s2 z → Kept w cfg 1 s z := fun z q =>
    ⟨q.good, c.later.trans (d.later.trans q.later), by rw [q.made.phase, e2], by have := q.made.made; rwa [e2] at this, by rw [q.made.arms, e2]⟩
  exact (restart_safe hi (g2.vacant (by rw [e2]; exact hr))).mono (fun _ z q => fin z q) fin

theorem beginFrame_safe (hi : Calm inner) (h : Inv w cfg s) : Safe (beginFrame w cfg inner) s (fun _ t => Moved w cfg 3 0 s t) (Moved w cfg 3 0 s) := by
  unfold beginFrame
  refine .look ?_
  cases hp : s.core.phase
  · exact .pure (.stay h)
  · have g := h.good (.inl hp)
    have g0 : Good w cfg { s with core := { s.core with opened := false, broken := false } } := by
      have o := g.ledger
      refine ⟨⟨g.open_, g.owns, ⟨o.recent, o.few⟩, g.past, g.gen⟩, ?_, g.few, g.paid⟩
      rcases g.state with ⟨a, u, l, h1, h2, h3, h4, _, h6, h7⟩ | d
      · exact .inl ⟨a, u, l, h1, h2, h3, h4, nofun, h6, h7⟩
      · exact .inr ⟨d.health, d.ui, rfl⟩
    have back : ∀ {m x}, m ≤ 3 → Kept w cfg m { s with core := { s.core with opened := false, broken := false } } x → Moved w cfg 3 0 s x := fun {m x} hm k =>
      ⟨k.good.inv (.inl (k.phase.trans hp)), k.later, Nat.le_trans k.made (Nat.add_le_add_left hm _), Nat.le_of_eq k.arms⟩
    refine .core (.seq (Q := fun _ x => Kept w cfg 2 { s with core := { s.core with opened := false, broken := false } } x) ?_ (fun _ x k => ?_) fun x k => back (m := 2) (by omega) k)
    · unfold recycleIfAsked
      exact .look (.ite (fun _ => .seq (recycleNow_safe hi g0) (fun _ _ k => .pure k) fun _ => id) fun _ => .pure ⟨g0, .refl, rfl, Nat.le_add_right _ _, rfl⟩)
    · refine .seq (restartIfDue_safe hi k.good) (fun _ y q => .core (.pure ?_)) fun y q => back (Nat.le_refl 3) (k.trans q)
      have r := k.trans q
      exact ⟨(r.good.phase .inFrame).inv (.inr rfl), r.later, r.made, Nat.le_of_eq r.arms⟩
  all_goals exact .pure (.stay h)

theorem event_safe (hi : Calm inner) (h : Inv w cfg s) : Safe (event w cfg inner) s (fun _ t => Moved w cfg 1 1 s t) (Moved w cfg 1 1 s) := by
  unfold event
  refine .look ?_
  cases hp : s.core.phase
  case inFrame =>
    have g := h.good (.inr hp)
    have fin : ∀ x, Done w cfg 1 s x → Moved w cfg 1 1 s x := fun x d =>
      ⟨d.good.inv (.inr (d.phase.trans hp)), d.later, by rcases d.made with m | m <;> omega, d.arms⟩
    simp only
    cases hu : s.core.ui with
    | none => exact .pure (.stay h)
    | some u =>
      refine .ite (fun _ => .pure (.stay h)) fun _ => ?_
      refine .seq (openFrame_safe (g.during hu)) (fun _ _ r => ?_) fun _ h => h.elim
      refine .seq (r.next Round.call) (fun ok v r => ?_) fun _ h => h.elim
      cases ok
      · exact .seq (failed_safe hi r.1) (fun _ x d => .pure (fin x d)) fin
      · obtain ⟨l, h1, h2, _⟩ := r.1.live
        refine .seq (alive_safe h1 h2) (fun b x ⟨_, e⟩ => ?_) fun _ h => h.elim
        subst e
        exact .pure (fin x r.1.done)
  all_goals exact .pure (.stay h)

theorem finish_safe (hi : Calm inner) (h : Good w cfg s) : Safe (finish w cfg inner) s (fun _ t => Done w cfg 2 s t) (Done w cfg 2 s) := by
  have stay : Done w cfg 2 s s := ⟨h, .refl, rfl, rfl, Nat.le_add_right _ _, .inl (Nat.le_refl _)⟩
  unfold finish
  refine .look ?_
  cases hu : s.core.ui with
  | none => exact .pure stay
  | some u =>
    have d := h.during hu
    obtain ⟨l, h1, h2, _⟩ := d.live
    refine .seq (alive_safe h1 h2) (fun b x ⟨_, e⟩ => ?_) fun _ h => h.elim
    subst e
    exact .ite (fun _ => run_safe hi d) fun _ => .pure stay

theorem reject_safe (hi : Calm inner) {a : State} (h : Done w cfg k a s) : Safe (reject w cfg inner) s (fun _ t => Done w cfg k a t) (Done w cfg k a) := by
  unfold reject
  refine .look (.ite (fun q => ?_) fun _ => .pure h)
  simp only [Bool.and_eq_true] at q
  have hu : ∃ u, s.core.ui = some u := by
    have := q.2
    simp only [Core.attached, Bool.and_eq_true] at this
    exact Option.isSome_iff_exists.1 this.1.1
  obtain ⟨u, hu⟩ := hu
  have d := h.good.during hu
  refine .seq (clock_now d.ending.past) (fun t0 x ⟨n, c⟩ => ?_) fun _ h => h.elim
  have dx := d.same c
  have fin : ∀ y, Remade w cfg 1 x y → Done w cfg k a y := fun y r =>
    ⟨r.good, h.later.trans (c.later.trans r.later), by rw [r.made.phase, c.core, h.phase], by rw [r.made.wanted, c.core, h.wanted], by rw [r.made.arms, c.core]; exact h.arms, .inr ⟨(by
      rcases h.made with m | ⟨_, m⟩
      · have := r.made.made; rw [c.core] at this; omega
      · rw [q.2] at m; cases m), r.detached⟩⟩
  exact (stopped_safe hi dx.ending n).mono (fun _ y r => fin y r) fin

theorem judge_safe (hi : Calm inner) {a : State} {ok : Bool} (h : Done w cfg k a s) : Safe (judge w cfg inner ok) s (fun _ t => Done w cfg k a t) (Done w cfg k a) := by
  unfold judge
  exact .ite (fun _ => .pure h) fun _ => reject_safe hi h

theorem use_safe (hc : s.core.closed = false) : Safe use s (fun _ t => t = s) (fun _ => False) := by
  unfold use
  exact .look (.ite (fun x => by simp [hc] at x) fun _ => .pure rfl)

theorem Done.same {a : State} (h : Done w cfg k a s) (e : Same w s t) : Done w cfg k a t :=
  ⟨h.good.like (e.core ▸ .refl) e.later, h.later.trans e.later, by rw [e.core]; exact h.phase, by rw [e.core]; exact h.wanted, by rw [e.core]; exact h.arms, by rw [e.core]; exact h.made⟩

theorem picture_safe (hi : Calm inner) {a : State} (h : Done w cfg k a s) : Safe (picture w cfg inner) s (fun _ t => Done w cfg k a t) (Done w cfg k a) := by
  unfold picture
  refine .seq (use_safe h.good.open_) (fun _ x e => ?_) fun _ h => h.elim
  subst e
  refine .seq (note_safe (w := w)) (fun _ y c => .look ?_) fun _ h => h.elim
  exact .seq (judge_safe hi (h.same c)) (fun _ v hv => .pure hv) fun _ => id

theorem present_safe (hi : Calm inner) {a : State} (h : Done w cfg k a s) : Safe (present w cfg inner) s (fun _ t => Done w cfg k a t) (Done w cfg k a) := by
  unfold present
  refine .seq (use_safe h.good.open_) (fun _ x e => ?_) fun _ h => h.elim
  subst e
  refine .seq (ask_safe (w := w)) (fun b y ⟨_, c⟩ => ?_) fun _ h => h.elim
  refine .seq (Q := fun _ t => Done w cfg k a t) (.both ?_) (fun _ _ g => .pure g) fun _ => id
  exact (judge_safe hi (h.same c)).mono (fun _ _ g => picture_safe hi g) fun _ g => picture_safe hi g

theorem endFrame_safe (hi : Calm inner) (h : Inv w cfg s) : Safe (endFrame w cfg inner) s (fun _ t => Moved w cfg 1 2 s t) (Moved w cfg 1 2 s) := by
  unfold endFrame
  refine .look ?_
  cases hp : s.core.phase
  case inFrame =>
    have g := h.good (.inr hp)
    -- フレームを終えた (phase = idle) ところから見た、始めの様子
    have idle : ∀ x, Done w cfg 2 s x → Done w cfg 2 { s with core := { s.core with phase := .idle } } { x with core := { x.core with phase := .idle } } := fun x d =>
      ⟨d.good.phase .idle, d.later, rfl, d.wanted, d.arms, d.made⟩
    have fin : ∀ x, Done w cfg 2 { s with core := { s.core with phase := .idle } } x → Moved w cfg 1 2 s x := fun x d =>
      ⟨d.good.inv (.inl d.phase), d.later, by have := d.made; simp only at this; rcases this with m | m <;> omega, d.arms⟩
    let D : State → Prop := Done w cfg 2 { s with core := { s.core with phase := .idle } }
    refine .seq (Q := fun _ x => D x) (.both ?_) (fun r x d => ?_) fin
    · refine (Safe.always (Q := fun _ x => D x) (E := D) ?_).mono (fun _ _ d => present_safe hi d) fun _ d => present_safe hi d
      exact (finish_safe hi g).mono (fun _ x d => idle x d) fun x d => idle x d
    · cases r.1 <;> exact .pure (fin x d)
  all_goals exact .pure (.stay h)

theorem Inv.same (h : Inv w cfg s) (e : Same w s t) : Inv w cfg t := by
  have k : Like s.core t.core := e.core ▸ .refl
  unfold Inv at h ⊢
  rw [e.core]
  revert h
  cases s.core.phase <;> intro h
  · have o := h.ledger
    exact ⟨⟨k.closed.trans h.open_, e.core ▸ h.owns, e.core ▸ o, h.past.later e.later k.faults, k.gen ▸ h.gen⟩, k.ui.trans h.ui, k.health.trans h.health, k.recent ▸ h.few, e.core ▸ h.paid⟩
  · exact h.like k e.later
  · exact h.like k e.later
  · exact h
  · exact ⟨k.closed.trans h.closed, k.ui.trans h.ui, k.live.trans h.live, e.core ▸ h.ledger, h.past.later e.later k.faults, e.core ▸ h.paid⟩

theorem Moved.same {x : State} (h : Moved w cfg m k s t) (e : Same w t x) : Moved w cfg m k s x :=
  ⟨h.inv.same e, h.later.trans e.later, by rw [e.core]; exact h.made, by rw [e.core]; exact h.arms⟩

theorem result_safe {r : Except Err Nat} (h : Moved w cfg m k s t) : Safe (result r) t (fun _ x => Moved w cfg m k s x) (Moved w cfg m k s) := by
  cases r <;> exact (note_safe (w := w)).mono (fun _ _ e => h.same e) fun _ h => h.elim

/-- API を 1 回呼ぶ間に作ることのある UI の数 -/
def Op.made : Op → Nat
  | .init | .recycle => 2
  | .beginFrame => 3
  | .event | .endFrame => 1
  | _ => 0

/-- API を 1 回呼ぶ間に、wasm の制限時間を設定する回数 -/
def Op.arms : Op → Nat
  | .shutdown | .event => 1
  | .endFrame => 2
  | _ => 0

theorem draw_safe (h : Inv w cfg s) : Safe draw s (fun _ t => Moved w cfg 0 0 s t) (Moved w cfg 0 0 s) := by
  unfold draw
  refine .look (.ite (fun _ => .pure (.stay h)) fun hp => ?_)
  refine .seq (use_safe (h.alive hp).open_) (fun _ x e => .pure ?_) fun _ h => h.elim
  subst e
  exact .stay h

theorem resize_safe {good other : Bool} (h : Inv w cfg s) : Safe (resize good other) s (fun _ t => Moved w cfg 0 0 s t) (Moved w cfg 0 0 s) := by
  unfold resize
  refine .look (.ite (fun _ => .pure (.stay h)) fun _ => .ite (fun _ => .soft (.pure ?_)) fun _ => .pure (.stay h))
  exact Moved.same (.stay h) ⟨rfl, fun _ => Int.le_refl _⟩

theorem put_safe {n : Nat} (h : Inv w cfg s) : Safe (put n) s (fun _ t => Moved w cfg 0 0 s t) (Moved w cfg 0 0 s) := by
  unfold put
  exact .soft (.pure (Moved.same (.stay h) ⟨rfl, fun _ => Int.le_refl _⟩))

/-- API を 1 回呼んでも、してはならないことは起こらず、決まりは保たれる。ゲームの関数が例外を投げたときも同じ。 -/
theorem step1_safe (hi : Calm inner) (h : Inv w cfg s) : ∀ op, Safe (step1 w cfg inner op) s (fun _ t => Moved w cfg op.made op.arms s t) (Moved w cfg op.made op.arms s)
  | .init => .seq (init_safe hi h) (fun _ _ g => result_safe g) fun _ => id
  | .shutdown => .seq (shutdown_safe h) (fun _ _ g => result_safe g) fun _ => id
  | .recycle => .seq (recycle_safe hi h) (fun _ _ g => result_safe g) fun _ => id
  | .beginFrame => .seq (beginFrame_safe hi h) (fun _ _ g => result_safe g) fun _ => id
  | .event => .seq (event_safe hi h) (fun _ _ g => result_safe g) fun _ => id
  | .endFrame => .seq (endFrame_safe hi h) (fun _ _ g => result_safe g) fun _ => id
  | .draw => .seq (draw_safe h) (fun _ _ g => result_safe g) fun _ => id
  | .resize _ _ => .seq (resize_safe h) (fun _ _ g => result_safe g) fun _ => id
  | .resync => Moved.same (.stay h) ⟨rfl, fun _ => Int.le_refl _⟩
  | .put _ => .seq (put_safe h) (fun _ _ g => result_safe g) fun _ => id

/-- ゲームの関数の中から API がいくつ呼ばれても、その中でさらにゲームの関数が呼ばれても同じ。 -/
theorem step_safe (h : Inv w cfg s) (op : Op) : ∀ d, Safe (step w cfg d op) s (fun _ t => Moved w cfg op.made op.arms s t) (Moved w cfg op.made op.arms s)
  | 0 => step1_safe calm_nothing h op
  | d + 1 => step1_safe (step_calm d) h op

end api

/-! ## 諦めた後と、片付けた後 -/

/-- UI を諦めたか、片付けた。 -/
structure Over (s : State) : Prop where
  why  : s.core.health = .stopped ∧ (s.core.phase = .idle ∨ s.core.phase = .inFrame) ∨ s.core.phase = .shutdown
  ui   : s.core.ui = none
  live : s.core.live = none

/-- UI を起こさず、wasm も呼ばなかった。 -/
structure Silent (s t : State) : Prop where
  over : Over t
  made : t.core.made = s.core.made
  arms : t.core.arms = s.core.arms

section over
variable {s t : State}

theorem Inv.over (h : Inv w cfg s) (hs : s.core.health = .stopped ∨ s.core.phase = .shutdown) : Over s := by
  have g : Good w cfg s → s.core.health = .stopped → s.core.ui = none ∧ s.core.live = none := fun h e => by
    rcases h.state with u | d
    · rw [u.health] at e; cases e
    · have := h.owns; rw [d.ui] at this; exact ⟨d.ui, this⟩
  unfold Inv at h
  cases hp : s.core.phase <;> rw [hp] at h
  · rcases hs with e | e
    · rw [h.health] at e; cases e
    · rw [hp] at e; cases e
  · have e : s.core.health = .stopped := by rcases hs with e | e; exact e; rw [hp] at e; cases e
    exact ⟨.inl ⟨e, .inl hp⟩, (g h e).1, (g h e).2⟩
  · have e : s.core.health = .stopped := by rcases hs with e | e; exact e; rw [hp] at e; cases e
    exact ⟨.inl ⟨e, .inr hp⟩, (g h e).1, (g h e).2⟩
  · exact h.elim
  · exact ⟨.inr hp, h.ui, h.live⟩

theorem Silent.refl (h : Over s) : Silent s s := ⟨h, rfl, rfl⟩

theorem Silent.trans {x : State} (h : Silent s t) (g : Silent t x) : Silent s x := ⟨g.over, g.made.trans h.made, g.arms.trans h.arms⟩

theorem Silent.same {x : State} (h : Silent s t) (e : x.core = t.core) : Silent s x :=
  ⟨⟨by rw [e]; exact h.over.why, by rw [e]; exact h.over.ui, by rw [e]; exact h.over.live⟩, by rw [e]; exact h.made, by rw [e]; exact h.arms⟩

theorem result_silent {r : Except Err Nat} (h : Silent s t) : Safe (result r) t (fun _ x => Silent s x) (fun _ => False) := by
  cases r <;> exact (note_safe (w := ⟨fun _ _ => {}, fun _ => 0, fun _ _ => false⟩)).mono (fun _ _ e => h.same e.core) fun _ => id

theorem reject_silent (h : Over s) : reject w cfg inner s = .ok () s := by
  simp [reject, look, bind, pure, Core.attached, h.ui]

theorem judge_silent {ok : Bool} (h : Over s) : Safe (judge w cfg inner ok) s (fun _ t => t = s) (fun _ => False) := by
  unfold judge
  refine .ite (fun _ => .pure rfl) fun _ => ?_
  simp [Safe, reject_silent h]

theorem picture_silent (hc : s.core.closed = false) (h : Over s) : Safe (picture w cfg inner) s (fun _ t => Silent s t) (fun _ => False) := by
  unfold picture
  refine .seq (use_safe hc) (fun _ v e => ?_) fun _ h => h
  subst e
  refine .seq (note_safe (w := w)) (fun _ y c => .look ?_) fun _ h => h
  have o : Silent v y := (Silent.refl h).same c.core
  exact .seq (judge_silent o.over) (fun _ u e => .pure (e ▸ o)) fun _ h => h

theorem present_silent (hc : s.core.closed = false) (h : Over s) : Safe (present w cfg inner) s (fun _ t => Silent s t) (fun _ => False) := by
  unfold present
  refine .seq (use_safe hc) (fun _ x e => ?_) fun _ h => h
  subst e
  refine .seq (ask_safe (w := w)) (fun b y ⟨_, c⟩ => ?_) fun _ h => h.elim
  have oy : Silent x y := (Silent.refl h).same c.core
  have cy : y.core.closed = false := by rw [c.core]; exact hc
  refine .seq (Q := fun _ t => Silent x t) (.both ?_) (fun _ _ g => .pure g) fun _ h => h
  refine (judge_silent oy.over).mono (fun _ z e => ?_) fun _ h => h.elim
  subst e
  exact (picture_silent cy oy.over).mono (fun _ _ g => oy.trans g) fun _ h => h

/-- UI を諦めた後と片付けた後は、API をどう呼んでも、UI は起こさず、wasm は 1 度も動かさない。ゲームの関数も呼ばない (例外も抜けてこない)。 -/
theorem step1_silent (h : Inv w cfg s) (o : Over s) : ∀ op, Safe (step1 w cfg inner op) s (fun _ t => Silent s t) (fun _ => False) := by
  have hu := o.ui
  have hl := o.live
  -- 片付ける前なら、資源はまだある
  have hc : s.core.phase ≠ .shutdown → s.core.closed = false := fun hp => (h.alive hp).open_
  have ph : s.core.phase = .idle ∨ s.core.phase = .inFrame ∨ s.core.phase = .shutdown := by rcases o.why with ⟨_, e | e⟩ | e <;> simp [e]
  have st : s.core.phase ≠ .shutdown → s.core.health = .stopped := fun hp => by rcases o.why with ⟨e, _⟩ | e; exact e; exact absurd e hp
  intro op
  cases op with
  | init =>
    refine .seq (Q := fun _ t => Silent s t) ?_ (fun _ _ g => result_silent g) fun _ => id
    unfold init
    exact .look (.ite (fun _ => .pure (.refl o)) fun e => by rcases ph with p | p | p <;> simp [p] at e)
  | shutdown =>
    refine .seq (Q := fun _ t => Silent s t) ?_ (fun _ _ g => result_silent g) fun _ => id
    rcases ph with p | p | p
    · have c := hc (by rw [p]; nofun)
      simp [shutdown, leave, farewell, use, note, look, core, soft, bind, pure, p, hu, c, Safe]
      exact ⟨⟨.inr rfl, rfl, hl⟩, rfl, rfl⟩
    · simp [shutdown, leave, look, bind, pure, p, Safe]; exact .refl o
    · simp [shutdown, leave, look, bind, pure, p, Safe]; exact .refl o
  | recycle =>
    refine .seq (Q := fun _ t => Silent s t) ?_ (fun _ _ g => result_silent g) fun _ => id
    rcases ph with p | p | p
    · simp [recycle, recycleNow, look, soft, bind, pure, p, st (by rw [p]; nofun), Safe]; exact (Silent.refl o).same rfl
    · simp [recycle, look, soft, bind, pure, p, Safe]; exact (Silent.refl o).same rfl
    · simp [recycle, look, bind, pure, p, Safe]; exact .refl o
  | beginFrame =>
    refine .seq (Q := fun _ t => Silent s t) ?_ (fun _ _ g => result_silent g) fun _ => id
    rcases ph with p | p | p
    · have e := st (by rw [p]; nofun)
      cases hr : s.soft.recycleAsked <;>
        simp [beginFrame, recycleIfAsked, recycleNow, restartIfDue, look, soft, core, bind, pure, p, e, hr, Safe] <;>
        exact ⟨⟨.inl ⟨rfl, .inr rfl⟩, hu, hl⟩, rfl, rfl⟩
    · simp [beginFrame, look, bind, pure, p, Safe]; exact .refl o
    · simp [beginFrame, look, bind, pure, p, Safe]; exact .refl o
  | event =>
    refine .seq (Q := fun _ t => Silent s t) ?_ (fun _ _ g => result_silent g) fun _ => id
    rcases ph with p | p | p <;> simp [event, look, bind, pure, p, hu, Safe] <;> exact .refl o
  | endFrame =>
    refine .seq (Q := fun _ t => Silent s t) ?_ (fun _ _ g => result_silent g) fun _ => id
    rcases ph with p | p | p
    · simp [endFrame, look, bind, pure, p, Safe]; exact .refl o
    · have e := st (by rw [p]; nofun)
      unfold endFrame
      refine .look ?_
      rw [p]
      refine .seq (Q := fun _ y => Silent s y) (.both ?_) (fun r y g => ?_) fun _ h => h
      · refine (Safe.always (Q := fun _ x => x.core = { s.core with phase := .idle }) (E := fun _ => False) ?_).mono (fun r x e1 => ?_) fun _ h => h.elim
        · unfold finish
          refine .look ?_
          rw [hu]
          exact .pure rfl
        · have ox : Over x := by rw [show x = ⟨_, x.soft⟩ from congrArg (fun c => (⟨c, x.soft⟩ : State)) e1]; exact ⟨.inl ⟨e, .inl rfl⟩, hu, hl⟩
          refine (present_silent (by rw [e1]; exact hc (by rw [p]; nofun)) ox).mono (fun _ y g => ?_) fun _ h => h
          exact ⟨g.over, g.made.trans (by rw [e1]), g.arms.trans (by rw [e1])⟩
      · cases r.1 <;> exact .pure g
    · simp [endFrame, look, bind, pure, p, Safe]; exact .refl o
  | draw =>
    refine .seq (Q := fun _ t => Silent s t) ?_ (fun _ _ g => result_silent g) fun _ => id
    rcases ph with p | p | p
    · simp [draw, use, look, bind, pure, p, hc (by rw [p]; nofun), Safe]; exact .refl o
    · simp [draw, use, look, bind, pure, p, hc (by rw [p]; nofun), Safe]; exact .refl o
    · simp [draw, look, bind, pure, p, Safe]; exact .refl o
  | resize good other =>
    refine .seq (Q := fun _ t => Silent s t) ?_ (fun _ _ g => result_silent g) fun _ => id
    rcases ph with p | p | p <;> cases good <;> simp [resize, look, soft, bind, pure, p, Safe] <;> exact (Silent.refl o).same rfl
  | resync => exact (Silent.refl o).same rfl
  | put n =>
    refine .seq (Q := fun _ t => Silent s t) ?_ (fun _ _ g => result_silent g) fun _ => id
    exact .soft (.pure ((Silent.refl o).same rfl))

end over

/-! ## 止まる間隔 -/

/-- 新しい順に並んでいれば、数えたものは、最後の 1 つから `window` より前までのもの全部 -/
theorem recentOf_eq {window : Int} : ∀ {t : Int} {ts : List Int}, (t :: ts).Pairwise (fun a b => b ≤ a) → recentOf window (t :: ts) = (t :: ts).filter fun x => t - x < window
  | t, [], _ => rfl
  | t, s :: ts, h => by
    obtain ⟨h1, h2⟩ := List.pairwise_cons.1 h
    have e : (((s :: ts).filter fun x => decide (s - x < window)).filter fun x => decide (t - x < window)) = (s :: ts).filter fun x => decide (t - x < window) := by
      rw [List.filter_filter]
      refine List.filter_congr fun x _ => ?_
      have := h1 s (List.mem_cons_self ..)
      by_cases k : t - x < window
      · have : s - x < window := by omega
        simp [k, this]
      · simp [k]
    show (t :: recentOf window (s :: ts)).filter _ = _
    rw [recentOf_eq h2, List.filter_cons, e]
    exact (List.filter_cons (p := fun x => decide (t - x < window)) (x := t) (xs := s :: ts)).symm

theorem counted {window : Int} {ts : List Int} (h : ts.Pairwise (fun a b => b ≤ a)) {j : Nat} (hj : j < ts.length) (near : ts[0]'(by omega) - ts[j] < window) :
    j < (recentOf window ts).length := by
  match ts, h, hj, near with
  | t :: ts, h, hj, near =>
    rw [recentOf_eq h]
    have sub : ((t :: ts).take (j + 1)).filter (fun x => decide (t - x < window)) = (t :: ts).take (j + 1) := by
      refine List.filter_eq_self.2 fun x m => ?_
      obtain ⟨i, hi, e⟩ := List.mem_iff_getElem.1 m
      rw [List.getElem_take] at e
      rw [List.length_take] at hi
      have : (t :: ts)[j] ≤ (t :: ts)[i] := by
        by_cases k : i = j
        · subst k; exact Int.le_refl _
        · exact List.pairwise_iff_getElem.1 h i j (by omega) hj (by omega)
      simp only [List.getElem_cons_zero] at near
      simp only [decide_eq_true_eq]
      omega
    have le := ((List.take_sublist (j + 1) (t :: ts)).filter fun x => decide (t - x < window)).length_le
    rw [sub, List.length_take] at le
    omega

/-- 時計が戻らないなら、数える期間のどこをとっても、UI が止まるのは `maxRestarts + 1` 回まで。 -/
theorem Ledger.apart {s : State} (h : Ledger cfg s.core) (p : Past w s) (k : w.Steady) {i : Nat} (hi : i + cfg.maxRestarts + 1 < s.core.faults.length) :
    cfg.window ≤ s.core.faults[i] - s.core.faults[i + cfg.maxRestarts + 1] := by
  refine Int.not_lt.1 fun near => ?_
  have sorted := ((p k).1).drop (i := i)
  have := counted (window := cfg.window) sorted (j := cfg.maxRestarts + 1) (by rw [List.length_drop]; omega)
    (by simp only [List.getElem_drop, Nat.add_zero]; exact near)
  have := h.few i
  omega

/-! ## 最後の定理 -/

theorem begin_inv : Inv w cfg {} :=
  ⟨⟨rfl, rfl, ⟨rfl, fun n => by simp [recentOf]⟩, fun _ => ⟨.nil, nofun⟩, by decide⟩, rfl, rfl, Nat.zero_le _, Nat.le_refl _⟩

theorem Moved.trans {m n j k : Nat} {a b c : State} (h : Moved w cfg m j a b) (g : Moved w cfg n k b c) : Moved w cfg (m + n) (j + k) a c :=
  ⟨g.inv, h.later.trans g.later, by have := h.made; have := g.made; omega, by have := h.arms; have := g.arms; omega⟩

theorem play_safe (depth : Nat) : ∀ (ops : List Op) {s : State}, Inv w cfg s →
    ∃ t, play w cfg depth ops s = some t ∧ Moved w cfg (ops.map Op.made).sum (ops.map Op.arms).sum s t ∧ ((s.core.health = .stopped ∨ s.core.phase = .shutdown) → Silent s t)
  | [], s, h => ⟨s, rfl, .stay h, fun o => .refl (h.over o)⟩
  | op :: ops, s, h => by
    have q := step_safe h op depth
    have z : (s.core.health = .stopped ∨ s.core.phase = .shutdown) → Safe (step w cfg depth op) s (fun _ t => Silent s t) (fun _ => False) := fun o => by
      cases depth <;> exact step1_silent h (h.over o) op
    have go : ∀ t, Moved w cfg op.made op.arms s t → ((s.core.health = .stopped ∨ s.core.phase = .shutdown) → Silent s t) →
        ∃ x, play w cfg depth ops t = some x ∧ Moved w cfg ((op :: ops).map Op.made).sum ((op :: ops).map Op.arms).sum s x ∧ ((s.core.health = .stopped ∨ s.core.phase = .shutdown) → Silent s x) := fun t m z => by
      obtain ⟨x, e, g, y⟩ := play_safe depth ops m.inv
      refine ⟨x, e, by simpa using m.trans g, fun o => ?_⟩
      have a := z o
      refine a.trans (y ?_)
      rcases a.over.why with ⟨e, _⟩ | e
      · exact .inl e
      · exact .inr e
    unfold play
    unfold Safe at q z
    cases e : step w cfg depth op s <;> simp only [e] at q z ⊢
    · exact go _ q z
    · exact go _ (q.same ⟨rfl, fun _ => Int.le_refl _⟩) fun o => (z o).elim

/-- UI と描画の側がどう答え、ゲームが API をどんな順に呼んでも (ゲームの関数の中から呼んだり、例外を投げたりしても):
* してはならないこと (閉じた UI や解放した資源を使う、2 つ目の UI を起こす、失敗した UI や制限時間のない UI を動かす、など) は起こらない (`some`)
* 起こす UI の数と、wasm を動かしてよい時間の区切りの数は、API を呼んだ回数で決まる分まで
* 起こした UI の数は、ゲームに頼まれた数と、止まった数の和まで
* 時計が戻らないなら、数える期間のどこをとっても、UI が止まるのは `maxRestarts + 1` 回まで
* UI を諦めるか片付けると、そのあとは UI を起こさず、wasm を 1 度も動かさない -/
theorem play_ok (w : World) (cfg : Config) (depth : Nat) (ops : List Op) : ∃ t, play w cfg depth ops {} = some t ∧ Inv w cfg t ∧
    t.core.made ≤ (ops.map Op.made).sum ∧ t.core.arms ≤ (ops.map Op.arms).sum ∧ t.core.made ≤ t.core.faults.length + t.core.wanted ∧
    (w.Steady → ∀ i, (h : i + cfg.maxRestarts + 1 < t.core.faults.length) → cfg.window ≤ t.core.faults[i] - t.core.faults[i + cfg.maxRestarts + 1]) ∧
    ((t.core.health = .stopped ∨ t.core.phase = .shutdown) → ∀ more, ∃ x, play w cfg depth more t = some x ∧ x.core.live = none ∧ x.core.made = t.core.made ∧ x.core.arms = t.core.arms) := by
  obtain ⟨t, e, m, _⟩ := play_safe depth ops (begin_inv (w := w) (cfg := cfg))
  have lp : Ledger cfg t.core ∧ Past w t ∧ Paid t.core 0 := by
    by_cases hp : t.core.phase = .shutdown
    · have i := m.inv
      unfold Inv at i
      rw [hp] at i
      exact ⟨i.ledger, i.past, i.paid⟩
    · exact ⟨(m.inv.alive hp).ledger, (m.inv.alive hp).past, m.inv.paid hp⟩
  refine ⟨t, e, m.inv, by simpa using m.made, by simpa using m.arms, lp.2.2, fun k i h => lp.1.apart lp.2.1 k h, fun o more => ?_⟩
  obtain ⟨x, e, _, y⟩ := play_safe depth more m.inv
  exact ⟨x, e, (y o).over.live, (y o).made, (y o).arms⟩

end Solfege.Host
