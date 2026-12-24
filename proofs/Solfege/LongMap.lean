/-!
# 安定キーの表 (`LongMap`)

キーは UI が選ぶので、わざと 1 か所に集めることができる。ここで示すのは

* 決めた数までなら、探索は必ず終わり、配列の外を見ない (`none` にならない)
* 1 回の探索で読み飛ばす場所の数は、表の大きさ以下。host はこれを手間に数える
-/
namespace Solfege

/-- `LongMap.mix` (splitmix64 の仕上げ) -/
def mix (x : UInt64) : UInt64 :=
  let z := x + 0x9e3779b97f4a7c15
  let z := (z ^^^ (z >>> 30)) * 0xbf58476d1ce4e5b9
  let z := (z ^^^ (z >>> 27)) * 0x94d049bb133111eb
  z ^^^ (z >>> 31)

structure LongMap where
  keys    : Array UInt64
  /-- -1 は空き。 -/
  vals    : Array Int
  n       : Nat
  skipped : Nat

namespace LongMap

def new : LongMap := ⟨Array.replicate 8 0, Array.replicate 8 (-1), 0, 0⟩

/-- `room` 個を入れるときに確保する大きさ (2 のべき)。 -/
def capacity (room : Nat) : Nat := 2 ^ (Nat.log2 (room * 2 - 1) + 1)

def reset (m : LongMap) (room : Nat) : LongMap :=
  if m.vals.size < room * 2 then
    { m with keys := Array.replicate (capacity room) 0, vals := Array.replicate (capacity room) (-1), n := 0 }
  else { m with vals := Array.replicate m.vals.size (-1), n := 0 }

/-- `place` の繰り返し。`none` は、配列の外を見たか、回っても終わらないことを表す。 -/
def probe (m : LongMap) (k : UInt64) : Nat → Nat → Option Nat
  | 0, _ => none
  | f + 1, i => do
    let v ← m.vals[i]?
    if v < 0 then some i
    else
      let k' ← m.keys[i]?
      if k' = k then some i else probe m k f ((i + 1) % m.vals.size)

def first (m : LongMap) (k : UInt64) : Nat := (mix k).toNat % m.vals.size

/-- `place`: 場所と、読み飛ばした数を足した表。 -/
def place (m : LongMap) (k : UInt64) : Option (Nat × LongMap) := do
  let i ← probe m k m.vals.size (m.first k)
  some (i, { m with skipped := m.skipped + (i + m.vals.size - m.first k) % m.vals.size })

def get (m : LongMap) (k : UInt64) : Option (Int × LongMap) := do
  let (i, m) ← m.place k
  let v ← m.vals[i]?
  some (v, m)

def add (m : LongMap) (k : UInt64) (v : Nat) : Option LongMap := do
  let (i, m) ← m.place k
  let old ← m.vals[i]?
  if old < 0 then
    if h : i < m.keys.size ∧ i < m.vals.size then
      some { m with keys := m.keys.set i k h.1, vals := m.vals.set i v h.2, n := m.n + 1 }
    else none
  else some m

/-- いつでも成り立っていること。`P` は、入れた値について言えること。 -/
structure Ok (P : Nat → Prop) (m : LongMap) : Prop where
  size  : m.keys.size = m.vals.size
  pos   : 0 < m.vals.size
  count : m.vals.countP (0 ≤ ·) = m.n
  vals  : ∀ (i v : Nat), m.vals[i]? = some (v : Int) → P v

theorem capacity_ge {room : Nat} (h : 0 < room) : room * 2 ≤ capacity room := by
  have := Nat.lt_log2_self (n := room * 2 - 1)
  unfold capacity; omega

theorem capacity_le {room : Nat} (h : 0 < room) : capacity room ≤ 4 * room := by
  have := Nat.log2_self_le (n := room * 2 - 1) (by omega)
  unfold capacity; rw [Nat.pow_succ]; omega

theorem reset_ok {P : Nat → Prop} (m : LongMap) (hk : m.keys.size = m.vals.size) (hp : 0 < m.vals.size) {room : Nat} (h : 0 < room) :
    (m.reset room).Ok P ∧ (m.reset room).n = 0 ∧ room * 2 ≤ (m.reset room).vals.size ∧
      (m.reset room).vals.size ≤ max m.vals.size (4 * room) ∧ (m.reset room).skipped = m.skipped := by
  have h1 := capacity_ge h
  have h2 := capacity_le h
  unfold reset
  split
  · refine ⟨⟨by simp, by simp; omega, by simp, ?_⟩, rfl, by simp; omega, by simp; omega, rfl⟩
    intro i v; simp [Array.getElem?_replicate]
  · refine ⟨⟨by simp [hk], by simp; omega, by simp, ?_⟩, rfl, by simp; omega, by simp; omega, rfl⟩
    intro i v; simp [Array.getElem?_replicate]

/-- 見つからないまま f 回まわったなら、見た f か所はどれも埋まっている。 -/
theorem filled_of_none {m : LongMap} (hk : m.keys.size = m.vals.size) (k : UInt64) (f s : Nat) (hs : s < m.vals.size)
    (e : probe m k f s = none) : ∀ d < f, ∃ v, m.vals[(s + d) % m.vals.size]? = some v ∧ 0 ≤ v := by
  induction f generalizing s with
  | zero => intro d hd; omega
  | succ f ih =>
    simp only [probe, Array.getElem?_eq_getElem hs, Array.getElem?_eq_getElem (hk ▸ hs : s < m.keys.size), Option.bind_eq_bind,
      Option.bind_some] at e
    split at e
    · cases e
    split at e
    · cases e
    rename_i hv _
    intro d hd
    cases d with
    | zero => exact ⟨m.vals[s], by simp [Nat.mod_eq_of_lt hs], by omega⟩
    | succ d =>
      have := ih _ (Nat.mod_lt _ (by omega)) e d (by omega)
      rwa [Nat.mod_add_mod, Nat.add_assoc, Nat.add_comm 1 d] at this

theorem probe_lt {m : LongMap} {k : UInt64} {f s i : Nat} (hs : s < m.vals.size) (e : probe m k f s = some i) :
    i < m.vals.size := by
  induction f generalizing s with
  | zero => cases e
  | succ f ih =>
    simp only [probe, Array.getElem?_eq_getElem hs, Option.bind_eq_bind, Option.bind_some] at e
    split at e
    · cases e; exact hs
    cases hk : m.keys[s]? <;> simp only [hk, Option.bind_none, Option.bind_some] at e
    · cases e
    split at e
    · cases e; exact hs
    · exact ih (Nat.mod_lt _ (by omega)) e

/-- **空きが 1 つでもあれば、探索は表を 1 周する前に終わる。** -/
theorem probe_some {P : Nat → Prop} {m : LongMap} (h : m.Ok P) (hn : m.n < m.vals.size) (k : UInt64) {s : Nat} (hs : s < m.vals.size) :
    ∃ i, probe m k m.vals.size s = some i ∧ i < m.vals.size := by
  cases e : probe m k m.vals.size s with
  | some i => exact ⟨i, rfl, probe_lt hs e⟩
  | none =>
    exfalso
    have hf := filled_of_none h.size k _ s hs e
    have : m.vals.countP (0 ≤ ·) = m.vals.size := by
      rw [Array.countP_eq_size]
      intro a ha
      obtain ⟨i, hi, rfl⟩ := Array.mem_iff_getElem.1 ha
      obtain ⟨v, e1, e2⟩ := hf ((i + m.vals.size - s) % m.vals.size) (Nat.mod_lt _ (by omega))
      have : (s + (i + m.vals.size - s) % m.vals.size) % m.vals.size = i := by
        rw [Nat.add_mod_mod, show s + (i + m.vals.size - s) = i + m.vals.size by omega, Nat.add_mod_right, Nat.mod_eq_of_lt hi]
      rw [this, Array.getElem?_eq_getElem hi] at e1
      cases e1; simpa using e2
    have := h.count; omega

theorem place_ok {P : Nat → Prop} {m : LongMap} (h : m.Ok P) (hn : m.n < m.vals.size) (k : UInt64) :
    ∃ i m', m.place k = some (i, m') ∧ i < m.vals.size ∧ m'.Ok P ∧ m'.n = m.n ∧ m'.keys = m.keys ∧ m'.vals = m.vals ∧
      m'.skipped < m.skipped + m.vals.size := by
  obtain ⟨i, e, hi⟩ := probe_some h hn k (s := m.first k) (Nat.mod_lt _ h.pos)
  unfold place
  rw [e]
  exact ⟨i, _, rfl, hi, ⟨h.size, h.pos, h.count, h.vals⟩, rfl, rfl, rfl, Nat.add_lt_add_left (Nat.mod_lt _ h.pos) _⟩

theorem get_ok {P : Nat → Prop} {m : LongMap} (h : m.Ok P) (hn : m.n < m.vals.size) (k : UInt64) :
    ∃ v m', m.get k = some (v, m') ∧ m'.Ok P ∧ m'.n = m.n ∧ m'.vals.size = m.vals.size ∧
      m'.skipped < m.skipped + m.vals.size ∧ (0 ≤ v → P v.toNat) := by
  obtain ⟨i, m', e, hi, h', h1, h2, h3, h4⟩ := place_ok h hn k
  have hi' : i < m'.vals.size := h3 ▸ hi
  refine ⟨m'.vals[i], m', by simp [get, e, Array.getElem?_eq_getElem hi'], h', h1, by rw [h3], h4, ?_⟩
  intro hv
  exact h'.vals i _ (by rw [Array.getElem?_eq_getElem hi']; simp; omega)

theorem add_ok {P : Nat → Prop} {m : LongMap} (h : m.Ok P) (hn : m.n < m.vals.size) (k : UInt64) {v : Nat} (hv : P v) :
    ∃ m', m.add k v = some m' ∧ m'.Ok P ∧ m'.n ≤ m.n + 1 ∧ m'.vals.size = m.vals.size ∧
      m'.skipped < m.skipped + m.vals.size := by
  obtain ⟨i, m', e, hi, h', h1, h2, h3, h4⟩ := place_ok h hn k
  have hi' : i < m'.vals.size := h3 ▸ hi
  have hk' : i < m'.keys.size := h'.size ▸ hi'
  unfold add
  simp only [e, Array.getElem?_eq_getElem hi', Option.bind_eq_bind, Option.bind_some]
  by_cases hv0 : m'.vals[i] < 0
  · rw [ite_eq_left hv0, dite_eq_left ⟨hk', hi'⟩]
    refine ⟨_, rfl, ⟨by simp [h'.size], by simp [h'.pos], ?_, ?_⟩, by simp [h1], by simp [h3], h4⟩
    · have := h'.count
      simp only [Array.countP_set, this, show ¬ 0 ≤ m'.vals[i] by omega]
      simp
    · intro j w hw
      simp only [Array.getElem?_set] at hw
      split at hw
      · simp only [Option.some.injEq] at hw
        have : v = w := by omega
        exact this ▸ hv
      · exact h'.vals j w hw
  · rw [ite_eq_right hv0]
    exact ⟨m', rfl, h', by omega, by rw [h3], h4⟩

end LongMap
end Solfege
