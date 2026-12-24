import Solfege.Tree
/-!
# 子の並びの配列 (`TreeNode.insertKid`・`removeKid`)

木のモデル (`Tree`) は、要素の子の並びをリストで表す (`insertAt`・`pull`)。実装は、配列と子の数で持つ。後ろをずらして空けたり
詰めたりし、いっぱいになれば倍に広げ、4 分の 1 まで減れば半分に縮める。ここでは、その配列の使い方について、次のことを示す。

* 配列の外は読み書きしない (`none` にならない)。並びは、リストに入れたり抜いたりしたものと同じ
* 配列の大きさは、いつも子の数の 4 倍 + 4 まで。子を次々に別の要素へ渡し歩いても、子の抜けた要素が大きな配列を抱えたままにはならない
* 広げたり縮めたりするために写す量は、ならすと 1 回の操作につき 6 個まで

レイアウトの側 (`slf_layout.cpp` の `take`) も同じやり方でずらし、同じところで縮める。
-/
namespace Solfege

/-- 配列と、そのうち使っている数。残りは、持ち主自身への参照で埋めてある。 -/
structure Kids (α : Type) where
  a : Array α
  n : Nat

namespace Kids

variable {α : Type}

/-- `System.arraycopy`。同じ配列の中で `k` 個を写す (重なっていてもよい)。どちらかがはみ出していれば `none` -/
def shift (a : Array α) (src dst k : Nat) : Option (Array α) :=
  if h : src + k ≤ a.size ∧ dst + k ≤ a.size then
    some (Array.ofFn fun j : Fin a.size => if hj : dst ≤ j.val ∧ j.val < dst + k then a[src + (j.val - dst)]'(by omega) else a[j])
  else none

/-- 1 つ書く。配列の外なら `none` -/
def put (a : Array α) (i : Nat) (x : α) : Option (Array α) := if h : i < a.size then some (a.set i x) else none

/-- `removeKid` の繰り返し。手前へ 1 つずらすのを、128 個 (`ShiftStep`) ずつに分ける。`m` は抜いた後の子の数 -/
def slide (m : Nat) (a : Array α) (i : Nat) : Option (Array α) :=
  if i < m then (shift a (i + 1) i (min 128 (m - i))).bind fun a => slide m a (i + min 128 (m - i)) else some a
termination_by m - i
decreasing_by omega

/-- いっぱいなら倍に広げる。答えの 2 つ目は、そのために埋めたり写したりした数 -/
def grow (me : α) (k : Kids α) : Kids α × Nat :=
  if k.n = k.a.size then
    (⟨k.a ++ Array.replicate (max 4 (k.a.size * 2) - k.a.size) me, k.n⟩, max 4 (k.a.size * 2) + k.n)
  else (k, 0)

/-- `insertKid` -/
def insert (me : α) (k : Kids α) (i : Nat) (x : α) : Option (Kids α × Nat) :=
  if i ≤ k.n then
    (shift (grow me k).1.a i (i + 1) (k.n - i)).bind fun a => (put a i x).map fun a => (⟨a, k.n + 1⟩, (grow me k).2)
  else none

/-- `removeKid`。空いた場所は、持ち主自身で埋める -/
def remove (me : α) (k : Kids α) (i : Nat) : Option (Kids α × Nat) :=
  if i < k.n then
    (slide (k.n - 1) k.a i).bind fun a => (put a (k.n - 1) me).map fun a =>
      if a.size > 4 ∧ k.n - 1 ≤ a.size / 4 then (⟨a.extract 0 (a.size / 2), k.n - 1⟩, a.size / 2) else (⟨a, k.n - 1⟩, 0)
  else none

/-- 使っている分だけの並び -/
def items (k : Kids α) : List α := k.a.toList.take k.n

structure Ok (k : Kids α) : Prop where
  fits : k.n ≤ k.a.size
  tight : k.a.size ≤ 4 ∨ k.a.size < 4 * k.n

/-- 伸び縮みの手間をならすための貯え。広げた直後と縮めた直後に少なく、次の伸び縮みに近づくほど多い。 -/
def saved (k : Kids α) : Nat := if k.a.size ≤ 2 * k.n then 3 * (2 * k.n - k.a.size) else k.a.size - 2 * k.n

theorem shift_ok {a : Array α} {src dst k : Nat} (hs : src + k ≤ a.size) (hd : dst + k ≤ a.size) :
    ∃ b, shift a src dst k = some b ∧ b.size = a.size ∧ ∀ j, b[j]? = if dst ≤ j ∧ j < dst + k then a[src + (j - dst)]? else a[j]? := by
  refine ⟨_, dite_eq_left ⟨hs, hd⟩, by simp, fun j => ?_⟩
  by_cases hj : j < a.size
  · rw [Array.getElem?_ofFn, dite_eq_left hj]
    by_cases h : dst ≤ j ∧ j < dst + k
    · rw [ite_eq_left h, dite_eq_left h, Array.getElem?_eq_getElem]
    · rw [ite_eq_right h, dite_eq_right h, Array.getElem?_eq_getElem hj]; rfl
  · rw [Array.getElem?_eq_none (by simpa using hj), ite_eq_right (by omega), Array.getElem?_eq_none (by omega)]

theorem put_ok {a : Array α} {i : Nat} (x : α) (h : i < a.size) :
    ∃ b, put a i x = some b ∧ b.size = a.size ∧ ∀ j, b[j]? = if j = i then some x else a[j]? := by
  refine ⟨_, dite_eq_left h, by simp, fun j => ?_⟩
  rw [Array.getElem?_set]
  by_cases hj : i = j
  · rw [ite_eq_left hj, ite_eq_left hj.symm]
  · rw [ite_eq_right hj, ite_eq_right (Ne.symm hj)]

theorem slide_ok (m : Nat) (a : Array α) (i : Nat) (hm : m < a.size) :
    ∃ b, slide m a i = some b ∧ b.size = a.size ∧ ∀ j, b[j]? = if i ≤ j ∧ j < m then a[j + 1]? else a[j]? := by
  rw [slide]
  by_cases h : i < m
  · obtain ⟨b, e1, s1, g1⟩ := shift_ok (a := a) (src := i + 1) (dst := i) (k := min 128 (m - i)) (by omega) (by omega)
    obtain ⟨c, e2, s2, g2⟩ := slide_ok m b (i + min 128 (m - i)) (by omega)
    refine ⟨c, by rw [ite_eq_left h, e1, Option.bind_some, e2], by omega, fun j => ?_⟩
    rw [g2, g1, g1]
    by_cases h1 : i + min 128 (m - i) ≤ j ∧ j < m
    · rw [ite_eq_left h1, ite_eq_right (by omega), ite_eq_left (by omega)]
    · rw [ite_eq_right h1]
      by_cases h2 : i ≤ j ∧ j < i + min 128 (m - i)
      · rw [ite_eq_left h2, ite_eq_left (by omega)]; congr 1; omega
      · rw [ite_eq_right h2, ite_eq_right (by omega)]
  · exact ⟨a, ite_eq_right h, rfl, fun j => (ite_eq_right (by omega)).symm⟩
termination_by m - i
decreasing_by omega

theorem grow_ok (me : α) {k : Kids α} (h : k.Ok) :
    (grow me k).1.n = k.n ∧ k.n < (grow me k).1.a.size ∧ (∀ j, j < k.n → (grow me k).1.a[j]? = k.a[j]?) ∧
      ((grow me k).1.a.size ≤ 4 ∨ (grow me k).1.a.size < 4 * (k.n + 1)) ∧
      (grow me k).2 + saved ⟨(grow me k).1.a, k.n + 1⟩ ≤ saved k + 6 := by
  have hf := h.fits
  have ht := h.tight
  unfold grow
  by_cases e : k.n = k.a.size
  · rw [ite_eq_left e]
    have hs : (k.a ++ Array.replicate (max 4 (k.a.size * 2) - k.a.size) me).size = max 4 (k.a.size * 2) := by
      rw [Array.size_append, Array.size_replicate]; omega
    refine ⟨rfl, by rw [hs]; omega, fun j hj => ?_, by rw [hs]; omega, ?_⟩
    · exact Array.getElem?_append_left (by omega)
    · simp only [saved]; rw [hs]; split <;> split <;> omega
  · rw [ite_eq_right e]
    refine ⟨rfl, show k.n < k.a.size by omega, fun _ _ => rfl, show k.a.size ≤ 4 ∨ k.a.size < 4 * (k.n + 1) by omega, ?_⟩
    show 0 + saved ⟨k.a, k.n + 1⟩ ≤ saved k + 6
    simp only [saved]; split <;> split <;> omega

theorem items_get (k : Kids α) (j : Nat) : k.items[j]? = if j < k.n then k.a[j]? else none := by
  rw [items, List.getElem?_take, Array.getElem?_toList]

theorem items_length {k : Kids α} (h : k.Ok) : k.items.length = k.n := by
  rw [items, List.length_take, Array.length_toList]; exact Nat.min_eq_left h.fits

/-- **`insertKid` は、並びに 1 つ入れるのと同じ。** -/
theorem insert_ok (me : α) {k : Kids α} (h : k.Ok) {i : Nat} (hi : i ≤ k.n) (x : α) :
    ∃ k' c, insert me k i x = some (k', c) ∧ k'.Ok ∧ k'.items = k.items.insertIdx i x ∧ c + k'.saved ≤ k.saved + 6 := by
  obtain ⟨_, g2, g3, g4, g5⟩ := grow_ok me h
  obtain ⟨b, e1, s1, h1⟩ := shift_ok (a := (grow me k).1.a) (src := i) (dst := i + 1) (k := k.n - i) (by omega) (by omega)
  obtain ⟨d, e2, s2, h2⟩ := put_ok (a := b) (i := i) x (by omega)
  refine ⟨⟨d, k.n + 1⟩, _, by rw [insert, ite_eq_left hi, e1, Option.bind_some, e2, Option.map_some], ⟨by simp only; omega, by simp only; omega⟩, ?_, ?_⟩
  · refine List.ext_getElem? fun j => ?_
    rw [items_get, List.getElem?_insertIdx, items_get, items_get, items_length h]
    simp only [h2, h1]
    rcases Nat.lt_trichotomy j i with hj | hj | hj
    · have a1 : j < k.n := by omega
      have a2 : j < k.n + 1 := by omega
      have a3 : ¬ j = i := by omega
      have a4 : ¬ i + 1 ≤ j := by omega
      simp only [hj, a1, a2, a3, a4, false_and, ↓reduceIte, g3 j a1]
    · subst hj
      have a1 : j < k.n + 1 := by omega
      simp only [a1, hi, Nat.lt_irrefl, ↓reduceIte]
    · have a1 : ¬ j < i := by omega
      have a2 : ¬ j = i := by omega
      by_cases hn : j < k.n + 1
      · have a3 : i + 1 ≤ j ∧ j < i + 1 + (k.n - i) := by omega
        have a4 : j - 1 < k.n := by omega
        simp only [hn, a1, a2, a3, a4, and_self, ↓reduceIte, show i + (j - (i + 1)) = j - 1 from by omega, g3 (j - 1) a4]
      · have a3 : ¬ j - 1 < k.n := by omega
        simp only [hn, a1, a2, a3, ↓reduceIte]
  · have : saved ⟨d, k.n + 1⟩ = saved ⟨(grow me k).1.a, k.n + 1⟩ := by simp only [saved, s2, s1]
    omega

/-- **`removeKid` は、並びから 1 つ抜くのと同じ。** -/
theorem remove_ok (me : α) {k : Kids α} (h : k.Ok) {i : Nat} (hi : i < k.n) :
    ∃ k' c, remove me k i = some (k', c) ∧ k'.Ok ∧ k'.items = k.items.eraseIdx i ∧ c + k'.saved ≤ k.saved + 6 := by
  have hf := h.fits
  have ht := h.tight
  obtain ⟨b, e1, s1, h1⟩ := slide_ok (k.n - 1) k.a i (by omega)
  obtain ⟨d, e2, s2, h2⟩ := put_ok (a := b) (i := k.n - 1) me (by omega)
  have same : ∀ a : Array α, (∀ j, j < k.n - 1 → a[j]? = d[j]?) → items ⟨a, k.n - 1⟩ = k.items.eraseIdx i := fun a ha => by
    refine List.ext_getElem? fun j => ?_
    rw [items_get, List.getElem?_eraseIdx, items_get, items_get]
    by_cases hj : j < k.n - 1
    · rw [ite_eq_left hj, ha j hj, h2, ite_eq_right (by omega), h1]
      by_cases hi' : j < i
      · rw [ite_eq_right (by omega), ite_eq_left hi', ite_eq_left (by omega)]
      · rw [ite_eq_left (by omega), ite_eq_right hi', ite_eq_left (by omega)]
    · rw [ite_eq_right hj]
      by_cases hi' : j < i
      · omega
      · rw [ite_eq_right hi', ite_eq_right (by omega)]
  have hd : d.size = k.a.size := by omega
  by_cases hc : d.size > 4 ∧ k.n - 1 ≤ d.size / 4
  · refine ⟨⟨d.extract 0 (d.size / 2), k.n - 1⟩, d.size / 2, by rw [remove, ite_eq_left hi, e1, Option.bind_some, e2, Option.map_some, ite_eq_left hc], ?_, ?_, ?_⟩
    · have : (d.extract 0 (d.size / 2)).size = d.size / 2 := by rw [Array.size_extract]; omega
      exact ⟨by simp only [this]; omega, by simp only [this]; omega⟩
    · exact same _ fun j hj => by rw [Array.getElem?_extract, ite_eq_left (by omega), Nat.zero_add]
    · have : (d.extract 0 (d.size / 2)).size = d.size / 2 := by rw [Array.size_extract]; omega
      simp only [saved, this]; split <;> split <;> omega
  · exact ⟨⟨d, k.n - 1⟩, 0, by rw [remove, ite_eq_left hi, e1, Option.bind_some, e2, Option.map_some, ite_eq_right hc], ⟨by simp only; omega, by simp only; omega⟩,
      same _ fun _ _ => rfl, by simp only [saved, hd]; split <;> split <;> omega⟩

/-- **配列の大きさは、子の数の 4 倍 + 4 まで。** すべての要素で足しても、要素の数の 8 倍までに収まる (子は、どれか 1 つの要素の子なので)。 -/
theorem Ok.size_le {k : Kids α} (h : k.Ok) : k.a.size ≤ 4 * k.n + 4 := by
  have := h.tight; omega

inductive Op (α : Type) where
  | insert (i : Nat) (x : α)
  | remove (i : Nat)

/-- リストでの操作。場所が合っていなければ `none` -/
def spec (l : List α) : List (Op α) → Option (List α)
  | [] => some l
  | .insert i x :: ops => if i ≤ l.length then spec (l.insertIdx i x) ops else none
  | .remove i :: ops => if i < l.length then spec (l.eraseIdx i) ops else none

/-- 配列での操作を続ける。答えの 2 つ目は、伸び縮みのために写した数の合計 -/
def run (me : α) (k : Kids α) : List (Op α) → Option (Kids α × Nat)
  | [] => some (k, 0)
  | .insert i x :: ops => (insert me k i x).bind fun (k, c) => (run me k ops).map fun (k, d) => (k, c + d)
  | .remove i :: ops => (remove me k i).bind fun (k, c) => (run me k ops).map fun (k, d) => (k, c + d)

theorem run_from (me : α) : ∀ (ops : List (Op α)) (k : Kids α) (l : List α), k.Ok → spec k.items ops = some l →
    ∃ k' c, run me k ops = some (k', c) ∧ k'.Ok ∧ k'.items = l ∧ c + k'.saved ≤ k.saved + 6 * ops.length
  | [], k, l, h, e => ⟨k, 0, rfl, h, Option.some.inj e, by simp⟩
  | .insert i x :: ops, k, l, h, e => by
    rw [spec, items_length h] at e
    by_cases hi : i ≤ k.n
    · rw [ite_eq_left hi] at e
      obtain ⟨k1, c1, e1, o1, i1, s1⟩ := insert_ok me h hi x
      obtain ⟨k2, c2, e2, o2, i2, s2⟩ := run_from me ops k1 l o1 (i1 ▸ e)
      exact ⟨k2, c1 + c2, by simp only [run, e1, Option.bind_some, e2, Option.map_some], o2, i2, by rw [List.length_cons]; omega⟩
    · rw [ite_eq_right hi] at e; cases e
  | .remove i :: ops, k, l, h, e => by
    rw [spec, items_length h] at e
    by_cases hi : i < k.n
    · rw [ite_eq_left hi] at e
      obtain ⟨k1, c1, e1, o1, i1, s1⟩ := remove_ok me h hi
      obtain ⟨k2, c2, e2, o2, i2, s2⟩ := run_from me ops k1 l o1 (i1 ▸ e)
      exact ⟨k2, c1 + c2, by simp only [run, e1, Option.bind_some, e2, Option.map_some], o2, i2, by rw [List.length_cons]; omega⟩
    · rw [ite_eq_right hi] at e; cases e

/-- **子のいない要素から始めて、どんな順に何回入れたり抜いたりしても、配列の外には出ず、並びは正しく、配列は子の数の 4 倍 + 4 より大きくならず、
伸び縮みのために写す数は操作の数の 6 倍まで。** -/
theorem run_ok (me : α) (ops : List (Op α)) {l : List α} (e : spec [] ops = some l) :
    ∃ k c, run me ⟨#[], 0⟩ ops = some (k, c) ∧ k.items = l ∧ k.a.size ≤ 4 * l.length + 4 ∧ c ≤ 6 * ops.length := by
  obtain ⟨k, c, e1, o, i, s⟩ := run_from me ops ⟨#[], 0⟩ l ⟨Nat.le_refl 0, .inl (Nat.zero_le 4)⟩ e
  have hl : l.length = k.n := i ▸ items_length o
  have : saved (⟨#[], 0⟩ : Kids α) = 0 := rfl
  exact ⟨k, c, e1, i, hl ▸ o.size_le, by omega⟩

/-- **木のモデルの `insertAt` は、配列での `insertKid` と同じ。** -/
theorem insertAt_eq (me : Nat) {k : Kids Nat} (h : k.Ok) (i x : Nat) : insertAt k.items i x = (insert me k i x).map fun r => r.1.items := by
  unfold insertAt
  by_cases hi : i ≤ k.n
  · obtain ⟨k', c, e, _, e', _⟩ := insert_ok me h hi x
    rw [items_length h, ite_eq_left hi, e, Option.map_some, e']
  · rw [items_length h, ite_eq_right hi, insert, ite_eq_right hi]; rfl

/-- **木のモデルの `pull` は、先頭から探して (`indexInParent`)、見つかった場所で `removeKid` を呼ぶのと同じ。** -/
theorem pull_eq (me : Nat) {k : Kids Nat} (h : k.Ok) (x : Nat) :
    pull k.items x = (k.items.idxOf? x).bind fun i => (remove me k i).map fun r => r.1.items := by
  unfold pull
  rw [List.erase_eq_eraseIdx]
  cases e : k.items.idxOf? x with
  | none => rw [ite_eq_right (List.idxOf?_eq_none_iff.1 e)]; rfl
  | some i =>
    have hx : x ∈ k.items := Decidable.not_not.1 fun hn => by rw [List.idxOf?_eq_none_iff.2 hn] at e; cases e
    have hi : i < k.n := by
      rw [← items_length h]
      exact (List.idxOf?_eq_some_iff.1 e).1
    obtain ⟨k', c, e1, _, e2, _⟩ := remove_ok me h hi
    rw [ite_eq_left hx, Option.bind_some, e1, Option.map_some, e2]

end Kids
end Solfege
