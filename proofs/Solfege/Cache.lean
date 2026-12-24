/-!
# 忘れてもよいものの表 (`Cache`)

キーのもと (字の大きさ・文字列など) は UI が決めるので、1 か所に集まるものばかりを選べる。示すのは

* 配列の外を見ない (`none` にならない)
* 1 回に見る場所は `reach` 個まで。置き場は most 個まで
* 返すのは、入れたことのあるものだけ

`most` は 256 × 2 のべき。置き場の数はいつも 256 × 2 のべきで、`shift` はその対数。
-/
namespace Solfege

/-- `Cache.Reach` -/
def reach : Nat := 64

structure Cache (α : Type) where
  keys   : Array UInt64
  /-- `none` は空き。 -/
  values : Array (Option α)
  n      : Nat
  /-- 置き場の数は 2 の shift 乗。 -/
  shift  : Nat

namespace Cache
variable {α : Type}

def blank (shift : Nat) : Cache α := ⟨Array.replicate (2 ^ shift) 0, Array.replicate (2 ^ shift) none, 0, shift⟩

/-- 最初に見る場所。 -/
def first (c : Cache α) (key : UInt64) : Nat := (key * 0x9e3779b97f4a7c15).toNat / 2 ^ (64 - c.shift)

/-- `find` のループ。残り left 個までの中で見つかった場所。すべてふさがっていれば start。外を見たら `none`。 -/
def walk (c : Cache α) (key : UInt64) (start : Nat) : Nat → Nat → Option Nat
  | 0, _ => some start
  | left + 1, i => do
    let v ← c.values[i]?
    let k ← c.keys[i]?
    if v.isNone ∨ k = key then some i else walk c key start left ((i + 1) % 2 ^ c.shift)

def find (c : Cache α) (key : UInt64) : Option Nat := walk c key (c.first key) reach (c.first key)

def get (c : Cache α) (key : UInt64) : Option (Option α) := do
  let i ← c.find key
  let k ← c.keys[i]?
  if k = key then c.values[i]? else some none

/-- 広げずに入れる。 -/
def store (c : Cache α) (key : UInt64) (v : α) : Option (Cache α) := do
  let i ← c.find key
  let old ← c.values[i]?
  if h : i < c.keys.size ∧ i < c.values.size then
    some { c with keys := c.keys.set i key h.1, values := c.values.set i (some v) h.2, n := if old.isNone then c.n + 1 else c.n }
  else none

/-- `rebuild` の中身: 残すものを、新しい置き場に入れ直す。 -/
def refill (p : α → Bool) : List (UInt64 × Option α) → Cache α → Option (Cache α)
  | [], c => some c
  | (_, none) :: rest, c => refill p rest c
  | (k, some v) :: rest, c => if p v then (c.store k v).bind (refill p rest) else refill p rest c

def rebuild (c : Cache α) (shift : Nat) (p : α → Bool) : Option (Cache α) :=
  refill p (c.keys.toList.zip c.values.toList) (blank shift)

/-- `update`。most は 2 の top 乗。 -/
def put (c : Cache α) (top : Nat) (key : UInt64) (v : α) : Option (Cache α) := do
  let c ← if (c.n + 1) * 2 > 2 ^ c.shift ∧ c.shift < top then c.rebuild (c.shift + 1) fun _ => true else some c
  c.store key v

def retain (c : Cache α) (p : α → Bool) : Option (Cache α) := c.rebuild c.shift p

/-- いつでも成り立っていること。`P` は、入れたものについて言えること。 -/
structure Ok (P : α → Prop) (top : Nat) (c : Cache α) : Prop where
  keys   : c.keys.size = 2 ^ c.shift
  values : c.values.size = 2 ^ c.shift
  shift  : c.shift ≤ top
  most   : top ≤ 64
  count  : c.values.countP Option.isSome = c.n
  /-- 広げられるうちは、半分より多くは詰めない。 -/
  half   : c.shift < top → c.n * 2 ≤ 2 ^ c.shift
  good   : ∀ v, some v ∈ c.values → P v

theorem Ok.n_le {P : α → Prop} {top : Nat} {c : Cache α} (h : c.Ok P top) : c.n ≤ 2 ^ top := by
  have h1 := h.count
  have h2 := Array.countP_le_size (p := Option.isSome) (xs := c.values)
  have h3 := Nat.pow_le_pow_right (n := 2) (by decide) h.shift
  rw [h.values] at h2; omega

theorem blank_ok (P : α → Prop) {shift top : Nat} (h : shift ≤ top) (ht : top ≤ 64) : (blank shift : Cache α).Ok P top := by
  refine ⟨by simp [blank], by simp [blank], h, ht, ?_, fun _ => by simp [blank], ?_⟩
  · simp [blank, Array.countP_replicate]
  · intro v hv; simp [blank, Array.mem_replicate] at hv

theorem first_lt {P : α → Prop} {top : Nat} {c : Cache α} (h : c.Ok P top) (key : UInt64) : c.first key < 2 ^ c.shift := by
  unfold first
  rw [Nat.div_lt_iff_lt_mul (Nat.two_pow_pos _), ← Nat.pow_add, show c.shift + (64 - c.shift) = 64 by have := h.shift; have := h.most; omega]
  exact (key * 0x9e3779b97f4a7c15).toNat_lt

theorem walk_ok {P : α → Prop} {top : Nat} {c : Cache α} (h : c.Ok P top) (key : UInt64) {start : Nat} (hs : start < 2 ^ c.shift)
    (left : Nat) {i : Nat} (hi : i < 2 ^ c.shift) : ∃ j, walk c key start left i = some j ∧ j < 2 ^ c.shift := by
  induction left generalizing i with
  | zero => exact ⟨start, rfl, hs⟩
  | succ left ih =>
    have h1 : i < c.values.size := h.values ▸ hi
    have h2 : i < c.keys.size := h.keys ▸ hi
    simp only [walk, Array.getElem?_eq_getElem h1, Array.getElem?_eq_getElem h2, Option.bind_eq_bind, Option.bind_some]
    split
    · exact ⟨i, rfl, hi⟩
    · exact ih (Nat.mod_lt _ (Nat.two_pow_pos _))

theorem find_ok {P : α → Prop} {top : Nat} {c : Cache α} (h : c.Ok P top) (key : UInt64) : ∃ i, c.find key = some i ∧ i < 2 ^ c.shift :=
  walk_ok h key (first_lt h key) reach (first_lt h key)

/-- **引いても配列の外を見ない。返すのは入れたものだけ。** -/
theorem get_ok {P : α → Prop} {top : Nat} {c : Cache α} (h : c.Ok P top) (key : UInt64) :
    ∃ r, c.get key = some r ∧ ∀ v, r = some v → P v := by
  obtain ⟨i, e, hi⟩ := find_ok h key
  have h1 : i < c.values.size := h.values ▸ hi
  have h2 : i < c.keys.size := h.keys ▸ hi
  simp only [get, e, Array.getElem?_eq_getElem h1, Array.getElem?_eq_getElem h2, Option.bind_eq_bind, Option.bind_some]
  split
  · exact ⟨_, rfl, fun v hv => h.good v (hv ▸ Array.getElem_mem h1)⟩
  · exact ⟨_, rfl, fun v hv => by cases hv⟩

theorem store_ok {P : α → Prop} {top : Nat} {c : Cache α} (h : c.Ok P top) (key : UInt64) {v : α} (hv : P v)
    (hn : c.shift < top → (c.n + 1) * 2 ≤ 2 ^ c.shift) :
    ∃ c', c.store key v = some c' ∧ c'.Ok P top ∧ c'.shift = c.shift ∧ c'.n ≤ c.n + 1 := by
  obtain ⟨i, e, hi⟩ := find_ok h key
  have h1 : i < c.values.size := h.values ▸ hi
  have h2 : i < c.keys.size := h.keys ▸ hi
  simp only [store, e, Array.getElem?_eq_getElem h1, Option.bind_eq_bind, Option.bind_some]
  rw [dite_eq_left ⟨h2, h1⟩]
  refine ⟨_, rfl, ⟨by simp [h.keys], by simp [h.values], h.shift, h.most, ?_, ?_, ?_⟩, rfl, by simp only; split <;> omega⟩
  · have hc := h.count
    have := Array.countP_le_size (p := Option.isSome) (xs := c.values)
    simp only [Array.countP_set, hc]
    cases hold : c.values[i] with
    | none => simp
    | some w =>
      have : 0 < c.values.countP Option.isSome := Array.countP_pos_iff.2 ⟨_, Array.getElem_mem h1, by simp [hold]⟩
      simp; omega
  · intro ht
    have := hn ht
    simp only; split <;> omega
  · intro w hw
    rcases Array.mem_or_eq_of_mem_set (w := h1) hw with hw | hw
    · exact h.good w hw
    · cases hw; exact hv

/-- 入れ直しは必ずやり遂げられる。 -/
theorem refill_ok {P : α → Prop} {top : Nat} (p : α → Bool) (items : List (UInt64 × Option α)) {c : Cache α} (h : c.Ok P top)
    (hp : ∀ k v, (k, some v) ∈ items → P v)
    (hn : c.shift < top → (c.n + items.countP fun x => x.2.isSome) * 2 ≤ 2 ^ c.shift) :
    ∃ c', refill p items c = some c' ∧ c'.Ok P top ∧ c'.shift = c.shift ∧ c'.n ≤ c.n + items.countP fun x => x.2.isSome := by
  induction items generalizing c with
  | nil => exact ⟨c, rfl, h, rfl, by simp⟩
  | cons a rest ih =>
    obtain ⟨k, v⟩ := a
    have hp' : ∀ k v, (k, some v) ∈ rest → P v := fun k v hm => hp k v (List.mem_cons_of_mem _ hm)
    cases v with
    | none =>
      simp only [refill]
      simpa using ih h hp' (by simpa using hn)
    | some v =>
      simp only [refill]
      simp only [List.countP_cons, Option.isSome_some, ite_true] at hn ⊢
      split
      · obtain ⟨c1, e1, o1, s1, n1⟩ := store_ok h k (hp k v (List.mem_cons_self ..)) (fun ht => by have := hn ht; omega)
        obtain ⟨c2, e2, o2, s2, n2⟩ := ih o1 hp' (fun ht => by rw [s1] at ht ⊢; have := hn ht; omega)
        exact ⟨c2, by simp only [e1, Option.bind_some, e2], o2, by rw [s2, s1], by omega⟩
      · obtain ⟨c2, e2, o2, s2, n2⟩ := ih h hp' (fun ht => by have := hn ht; omega)
        exact ⟨c2, e2, o2, s2, by omega⟩

theorem zip_count (ks : List UInt64) (vs : List (Option α)) (h : ks.length = vs.length) :
    (ks.zip vs).countP (fun x => x.2.isSome) = vs.countP Option.isSome := by
  induction ks generalizing vs with
  | nil => cases vs with
    | nil => rfl
    | cons _ _ => cases h
  | cons k ks ih => cases vs with
    | nil => cases h
    | cons v vs => simp only [List.zip_cons_cons, List.countP_cons, ih vs (by simpa using h)]

theorem rebuild_ok {P : α → Prop} {top : Nat} {c : Cache α} (h : c.Ok P top) (p : α → Bool) {shift : Nat} (hs : shift ≤ top)
    (hn : shift < top → c.n * 2 ≤ 2 ^ shift) :
    ∃ c', c.rebuild shift p = some c' ∧ c'.Ok P top ∧ c'.shift = shift ∧ c'.n ≤ c.n := by
  have hz : (c.keys.toList.zip c.values.toList).countP (fun x => x.2.isSome) = c.n := by
    rw [zip_count _ _ (by simp [h.keys, h.values]), ← h.count, ← Array.countP_toList]
  obtain ⟨c', e, o, s, n⟩ := refill_ok p (c.keys.toList.zip c.values.toList) (blank_ok P hs h.most)
    (fun k v hm => h.good v (by simpa using (List.of_mem_zip hm).2)) (fun ht => by rw [hz]; simpa [blank] using hn ht)
  rw [hz] at n
  exact ⟨c', e, o, s, by simpa [blank] using n⟩

/-- **何を入れても、置き場は上限までしか増えない。** -/
theorem put_ok {P : α → Prop} {top : Nat} {c : Cache α} (h : c.Ok P top) (key : UInt64) {v : α} (hv : P v) :
    ∃ c', c.put top key v = some c' ∧ c'.Ok P top ∧ c.shift ≤ c'.shift := by
  have hp := Nat.two_pow_pos c.shift
  have hd : 2 ^ (c.shift + 1) = 2 * 2 ^ c.shift := by rw [Nat.pow_succ, Nat.mul_comm]
  simp only [put]
  by_cases hg : (c.n + 1) * 2 > 2 ^ c.shift ∧ c.shift < top
  · rw [ite_eq_left hg]
    have hh := h.half hg.2
    obtain ⟨c1, e1, o1, s1, n1⟩ := rebuild_ok h (fun _ => true) (shift := c.shift + 1) hg.2 (fun _ => by omega)
    obtain ⟨c2, e2, o2, s2, _⟩ := store_ok o1 key hv (fun _ => by rw [s1]; omega)
    exact ⟨c2, Option.bind_eq_some_iff.2 ⟨c1, e1, e2⟩, o2, by omega⟩
  · rw [ite_eq_right hg]
    obtain ⟨c2, e2, o2, s2, _⟩ := store_ok h key hv (fun ht => by omega)
    exact ⟨c2, Option.bind_eq_some_iff.2 ⟨c, rfl, e2⟩, o2, by omega⟩

theorem retain_ok {P : α → Prop} {top : Nat} {c : Cache α} (h : c.Ok P top) (p : α → Bool) :
    ∃ c', c.retain p = some c' ∧ c'.Ok P top ∧ c'.shift = c.shift ∧ c'.n ≤ c.n :=
  rebuild_ok h p h.shift h.half

/-! ## 入っているものの大きさの和 -/

/-- `Cache.total` -/
def total (size : α → Nat) (c : Cache α) : Nat := (c.values.toList.map fun v => (v.map size).getD 0).sum

theorem total_blank (size : α → Nat) (shift : Nat) : (blank shift).total size = 0 := by simp [total, blank]

theorem sum_set_le (l : List Nat) (i a : Nat) : (l.set i a).sum ≤ l.sum + a := by
  induction l generalizing i with
  | nil => simp
  | cons x l ih =>
    cases i with
    | zero => simp; omega
    | succ i => have := ih i; simp; omega

/-- 1 つ入れて増える量は、高々その 1 つぶん。 -/
theorem store_total (size : α → Nat) {c c' : Cache α} (e : c.store key v = some c') : c'.total size ≤ c.total size + size v := by
  simp only [store, Option.bind_eq_bind, Option.bind_eq_some_iff] at e
  obtain ⟨i, _, old, _, e⟩ := e
  split at e
  · cases e
    have := sum_set_le (c.values.toList.map fun v => (v.map size).getD 0) i (size v)
    simpa [total, List.map_set] using this
  · cases e

/-- 入れ直しても増えない。 -/
theorem refill_total (size : α → Nat) (p : α → Bool) (items : List (UInt64 × Option α)) {c c' : Cache α} (e : refill p items c = some c') :
    c'.total size ≤ c.total size + (items.map fun x => (x.2.map size).getD 0).sum := by
  induction items generalizing c with
  | nil => cases e; simp
  | cons a rest ih =>
    obtain ⟨k, v⟩ := a
    cases v with
    | none => simpa using ih (by simpa only [refill] using e)
    | some v =>
      simp only [refill] at e
      simp only [List.map_cons, List.sum_cons, Option.map_some, Option.getD_some]
      split at e
      · obtain ⟨c1, e1, e⟩ := Option.bind_eq_some_iff.1 e
        have := ih e; have := store_total size e1; omega
      · have := ih e; omega

theorem rebuild_total (size : α → Nat) {P : α → Prop} {top s : Nat} {c c' : Cache α} (h : c.Ok P top) (e : c.rebuild s p = some c') :
    c'.total size ≤ c.total size := by
  have h1 := refill_total size p _ e
  have h2 : (c.keys.toList.zip c.values.toList).map (fun x => (x.2.map size).getD 0) = c.values.toList.map fun v => (v.map size).getD 0 := by
    rw [show (fun x : UInt64 × Option α => (x.2.map size).getD 0) = (fun v => (v.map size).getD 0) ∘ Prod.snd from rfl, ← List.map_map,
      List.map_snd_zip (by simp [h.keys, h.values])]
  rw [h2, total_blank, Nat.zero_add] at h1
  exact h1

/-- **`update` で増える量は、高々入れたぶん。** -/
theorem put_total (size : α → Nat) {P : α → Prop} {top : Nat} {c c' : Cache α} (h : c.Ok P top) (e : c.put top key v = some c') :
    c'.total size ≤ c.total size + size v := by
  simp only [put, Option.bind_eq_bind] at e
  split at e
  · obtain ⟨c1, e1, e2⟩ := Option.bind_eq_some_iff.1 e
    have := store_total size e2; have := rebuild_total size h e1; omega
  · obtain ⟨c1, e1, e2⟩ := Option.bind_eq_some_iff.1 e
    cases e1; exact store_total size e2

end Cache
end Solfege
