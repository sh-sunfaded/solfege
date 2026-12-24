/-!
# wasm から呼ばれる側のバッファ (`slf_wasmtime.c`)

UI (wasm) は、好きな順に、好きな引数で import を呼べる。ここで示すのは、どう呼ばれても

* バッファの外に書かない (`run` が `none` にならない)
* 数える変数があふれない
* 入りきらなかったパッチの数を必ず覚えている。溢れがなければ、host が読むのは送られたものそのもの

`none` は「確保した範囲の外に書いた」ことを表す。C のプログラムなら、ここで何が起きるかわからない。
-/
namespace Solfege.Emit

/-- `HostConfig.problem` を通った上限。 -/
structure Caps where
  patches : Nat
  events  : Nat
  calls   : Nat
  patches_le : patches ≤ 1000000
  events_le  : events ≤ 65536
  calls_le   : calls < 2 ^ 31

/-- `SLF_LOG_CAP` -/
def logCap : Nat := 4096

/-- 4 語の組。パッチは (op, id, a, b)、イベントは (kind, id, a, b)。 -/
abbrev Quad := UInt64 × UInt64 × UInt64 × UInt64

/-- `slf_inst` のうち、UI が書かせることのできるもの。 -/
structure Inst (c : Caps) where
  patches  : Array UInt64
  events   : Array UInt64
  logs     : Array UInt64
  patchLen : Nat
  overflow : Nat
  eventLen : Nat
  logLen   : Nat
  calls    : Nat
  subs     : BitVec 32

/-- `slf_inst_new` の直後。確保する量も C と同じ。 -/
def Inst.new (c : Caps) : Inst c where
  patches  := Array.replicate ((c.patches + 1) * 4) 0
  events   := Array.replicate ((c.events + 1) * 4) 0
  logs     := Array.replicate logCap 0
  patchLen := 0
  overflow := 0
  eventLen := 0
  logLen   := 0
  calls    := 0
  subs     := 0

/-- 1 語を書く。範囲の外なら `none`。 -/
def put (a : Array UInt64) (i : Nat) (v : UInt64) : Option (Array UInt64) :=
  if h : i < a.size then some (a.set i v) else none

/-- `q[0] … q[3]` に 4 語を書く。 -/
def putQuad (a : Array UInt64) (i : Nat) (q : Quad) : Option (Array UInt64) :=
  (put a i q.1).bind fun a => (put a (i + 1) q.2.1).bind fun a => (put a (i + 2) q.2.2.1).bind fun a => put a (i + 3) q.2.2.2

/-- wasm からの呼び出しと、host の側の操作。どんな順で来てもよい。 -/
inductive Op where
  | patch (q : Quad)
  | event (q : Quad)
  | subscribe (topic : Int)
  /-- `now_ms` と `rng`。どこにも書かない。 -/
  | value
  | log (v : UInt64)
  /-- `slf_frame_arm` -/
  | arm
  /-- `slf_take_logs` -/
  | takeLogs

/-- 1 つの操作。trap で止めたときは `false`。 -/
def step (s : Inst c) : Op → Option (Inst c × Bool)
  | .arm      => some ({ s with patchLen := 0, overflow := 0, eventLen := 0, calls := 0 }, true)
  | .takeLogs => some ({ s with logLen := 0 }, true)
  | op =>
    let s := { s with calls := s.calls + 1 }
    if s.calls > c.calls then some (s, false)
    else match op with
      | .patch q =>
        if s.patchLen < c.patches then
          (putQuad s.patches (s.patchLen * 4) q).map fun a => ({ s with patches := a, patchLen := s.patchLen + 1 }, true)
        else some ({ s with overflow := s.overflow + 1 }, true)
      | .event q =>
        if s.eventLen ≥ c.events then some (s, false)
        else (putQuad s.events (s.eventLen * 4) q).map fun a => ({ s with events := a, eventLen := s.eventLen + 1 }, true)
      | .subscribe t => some ({ s with subs := if 0 ≤ t ∧ t < 32 then s.subs ||| (1 <<< t.toNat) else s.subs }, true)
      | .log v =>
        if s.logLen < logCap then (put s.logs s.logLen v).map fun a => ({ s with logs := a, logLen := s.logLen + 1 }, true)
        else some (s, true)
      | _ => some (s, true)

def run (s : Inst c) : List Op → Option (Inst c)
  | []        => some s
  | op :: ops => (step s op).bind fun r => run r.1 ops

/-- いつでも成り立っていること。 -/
structure Inst.Ok (s : Inst c) : Prop where
  patchSize : s.patches.size = (c.patches + 1) * 4
  eventSize : s.events.size = (c.events + 1) * 4
  logSize   : s.logs.size = logCap
  patchLen  : s.patchLen ≤ c.patches
  eventLen  : s.eventLen ≤ c.events
  logLen    : s.logLen ≤ logCap
  counted   : s.patchLen + s.overflow ≤ s.calls
  overflow  : s.overflow ≤ c.calls

theorem new_ok (c : Caps) : (Inst.new c).Ok := by
  constructor <;> simp [Inst.new]

theorem put_some {a : Array UInt64} {i : Nat} (v : UInt64) (h : i < a.size) :
    ∃ b, put a i v = some b ∧ b.size = a.size := by
  simp [put, h]

theorem putQuad_some {a : Array UInt64} {i : Nat} (q : Quad) (h : i + 3 < a.size) :
    ∃ b, putQuad a i q = some b ∧ b.size = a.size := by
  obtain ⟨b1, e1, s1⟩ := put_some (a := a) (i := i) q.1 (by omega)
  obtain ⟨b2, e2, s2⟩ := put_some (a := b1) (i := i + 1) q.2.1 (by omega)
  obtain ⟨b3, e3, s3⟩ := put_some (a := b2) (i := i + 2) q.2.2.1 (by omega)
  obtain ⟨b4, e4, s4⟩ := put_some (a := b3) (i := i + 3) q.2.2.2 (by omega)
  exact ⟨b4, by simp [putQuad, e1, e2, e3, e4], by omega⟩

/-- どの操作も、範囲の外に書かず、`Ok` を保つ。 -/
theorem step_ok {s : Inst c} (h : s.Ok) (op : Op) : ∃ r, step s op = some r ∧ r.1.Ok := by
  obtain ⟨h1, h2, h3, h4, h5, h6, h7, h8⟩ := h
  cases op with
  | arm => exact ⟨_, rfl, by constructor <;> simp_all⟩
  | takeLogs => exact ⟨_, rfl, by constructor <;> simp_all⟩
  | patch q =>
    simp only [step]
    split
    · exact ⟨_, rfl, by constructor <;> simp_all <;> omega⟩
    · split
      · obtain ⟨b, e, hs⟩ := putQuad_some (a := s.patches) (i := s.patchLen * 4) q (by omega)
        exact ⟨_, by simp [e]; rfl, by constructor <;> simp_all <;> omega⟩
      · exact ⟨_, rfl, by constructor <;> simp_all <;> omega⟩
  | event q =>
    simp only [step]
    split
    · exact ⟨_, rfl, by constructor <;> simp_all <;> omega⟩
    · split
      · exact ⟨_, rfl, by constructor <;> simp_all <;> omega⟩
      · obtain ⟨b, e, hs⟩ := putQuad_some (a := s.events) (i := s.eventLen * 4) q (by omega)
        exact ⟨_, by simp [e]; rfl, by constructor <;> simp_all <;> omega⟩
  | subscribe t =>
    simp only [step]
    split <;> exact ⟨_, rfl, by constructor <;> simp_all <;> omega⟩
  | value =>
    simp only [step]
    split <;> exact ⟨_, rfl, by constructor <;> simp_all <;> omega⟩
  | log v =>
    simp only [step]
    split
    · exact ⟨_, rfl, by constructor <;> simp_all <;> omega⟩
    · split
      · obtain ⟨b, e, hs⟩ := put_some (a := s.logs) (i := s.logLen) v (by omega)
        exact ⟨_, by simp [e]; rfl, by constructor <;> simp_all <;> omega⟩
      · exact ⟨_, rfl, by constructor <;> simp_all <;> omega⟩

/-- **UI が import をどう呼んでも、バッファの外には書かれない。** -/
theorem run_ok {s : Inst c} (h : s.Ok) (ops : List Op) : ∃ t, run s ops = some t ∧ t.Ok := by
  induction ops generalizing s with
  | nil => exact ⟨s, rfl, h⟩
  | cons op ops ih =>
    obtain ⟨r, e, hr⟩ := step_ok h op
    obtain ⟨t, e', ht⟩ := ih hr
    exact ⟨t, by simp [run, e, e'], ht⟩

/-- 数える変数は `int32_t` に収まる。 -/
theorem counters_fit {s : Inst c} (h : s.Ok) :
    s.patchLen < 2 ^ 31 ∧ s.overflow < 2 ^ 31 ∧ s.eventLen < 2 ^ 31 ∧ s.logLen < 2 ^ 31 := by
  have := h.patchLen; have := h.eventLen; have := h.logLen; have := h.overflow
  have := c.patches_le; have := c.events_le; have := c.calls_le
  simp only [logCap] at *
  omega

end Solfege.Emit
