import Solfege.Lines
/-!
# wasmtime を呼ぶ側の小さな関数 (`slf_wasmtime.c` の `set_msg` と `slf_call`)

* `set_msg` … エラーの文を、決まった大きさのバッファに写す。文は wasmtime が作るが、UI の名前などが入ることがあるので、長さは決まらない
* `slf_call` … UI の関数を呼ぶ前に、引数を型の表に従って並べ直す

示すのは、どんな長さの文でも、どの関数を呼んでも、配列の外を読み書きしないこと。
-/
namespace Solfege.Shim
open Solfege.Lines (put)

/-- `memcpy(dst, src, n)` -/
def copy (src : Array UInt8) : Nat → Nat → Array UInt8 → Option (Array UInt8)
  | 0, _, dst => some dst
  | n + 1, i, dst => (src[i]?).bind fun x => (put dst i x).bind (copy src n (i + 1))

/-- `set_msg`。cap は dst の大きさ -/
def setMsg (dst src : Array UInt8) (n : Nat) : Option (Array UInt8) :=
  if dst.size = 0 then some dst
  else
    let n := if n ≥ dst.size then dst.size - 1 else n
    (copy src n 0 dst).bind fun d => put d n 0

/-- `EXPORT_PARAMS`。i は i32、I は i64 -/
def params : Array String := #["", "iI", "", "", "Ii", "iIII", "iii", "IIII", "", "iiIII", ""]

/-- 引数 1 つ。i32 は下の 32 ビットだけを使う。 -/
def cell (long : Bool) (x : UInt64) : UInt64 := if long then x else x &&& 0xffffffff

/-- `slf_call` の、引数を並べ直す所。i は引数の番号 -/
def pack (args : Array UInt64) : List Char → Nat → Array UInt64 → Option (Array UInt64)
  | [], _, raw => some raw
  | c :: cs, i, raw => (args[i]?).bind fun x => (put raw i (cell (c == 'I') x)).bind (pack args cs (i + 1))

/-- `slf_call` が wasmtime に渡すもの。`raw` は 8 つ分の配列で、引数がなくても、戻り値の置き場として先頭を使う。 -/
def call (args : Array UInt64) (idx : Nat) : Option (Array UInt64) := (params[idx]?).bind fun p => pack args p.toList 0 (Array.replicate 8 0)

/-! ## 証明 -/

theorem put_eq {a : Array α} {i : Nat} (v : α) (h : i < a.size) : put a i v = some (a.set i v h) := by simp [put, h]

theorem copy_ok (src : Array UInt8) : ∀ (n i : Nat) (dst : Array UInt8), i + n ≤ src.size → i + n ≤ dst.size →
    ∃ d, copy src n i dst = some d ∧ d.size = dst.size ∧ ∀ j, d[j]? = if i ≤ j ∧ j < i + n then src[j]? else dst[j]?
  | 0, _, dst, _, _ => ⟨dst, rfl, rfl, fun j => by rw [ite_eq_right (by omega)]⟩
  | n + 1, i, dst, h1, h2 => by
    have hs : i < src.size := by omega
    have hd : i < dst.size := by omega
    obtain ⟨d, e1, e2, e3⟩ := copy_ok src n (i + 1) (dst.set i src[i] hd) (by omega) (by simp; omega)
    refine ⟨d, by unfold copy; rw [Array.getElem?_eq_getElem hs, Option.bind_some, put_eq _ hd]; exact e1, by simpa using e2, fun j => ?_⟩
    rw [e3, Array.getElem?_set]
    by_cases hj : j = i
    · subst hj
      rw [ite_eq_right (by omega), ite_eq_left rfl, ite_eq_left (by omega), Array.getElem?_eq_getElem hs]
    · by_cases hr : i + 1 ≤ j ∧ j < i + 1 + n
      · rw [ite_eq_left hr, ite_eq_left (by omega)]
      · rw [ite_eq_right hr, ite_eq_right (Ne.symm hj), ite_eq_right (by omega)]

/-- **どんな長さの文でも、バッファの外に書かず、必ず 0 で終わる。** n は文の長さ。 -/
theorem setMsg_ok (dst src : Array UInt8) (n : Nat) (h : n ≤ src.size) :
    ∃ d, setMsg dst src n = some d ∧ d.size = dst.size ∧ (dst.size > 0 → d[min n (dst.size - 1)]? = some 0) := by
  unfold setMsg
  by_cases h0 : dst.size = 0
  · rw [ite_eq_left h0]; exact ⟨dst, rfl, rfl, by omega⟩
  · rw [ite_eq_right h0]
    have hm : (if n ≥ dst.size then dst.size - 1 else n) = min n (dst.size - 1) := by split <;> omega
    simp only [hm]
    obtain ⟨d, e1, e2, _⟩ := copy_ok src (min n (dst.size - 1)) 0 dst (by omega) (by omega)
    have hd : min n (dst.size - 1) < d.size := by omega
    exact ⟨_, by rw [e1, Option.bind_some, put_eq _ hd], by simpa using e2, fun _ => by simp⟩

/-- 引数は、どの関数でも 5 つまで。 -/
theorem params_le : ∀ p ∈ params, p.toList.length ≤ 5 := by decide

theorem pack_ok (args : Array UInt64) : ∀ (cs : List Char) (i : Nat) (raw : Array UInt64), i + cs.length ≤ args.size → i + cs.length ≤ raw.size →
    ∃ r, pack args cs i raw = some r ∧ r.size = raw.size
  | [], _, raw, _, _ => ⟨raw, rfl, rfl⟩
  | c :: cs, i, raw, h1, h2 => by
    simp only [List.length_cons] at h1 h2
    have ha : i < args.size := by omega
    have hr : i < raw.size := by omega
    obtain ⟨r, e, hs⟩ := pack_ok args cs (i + 1) (raw.set i (cell (c == 'I') args[i]) hr) (by omega) (by simp; omega)
    exact ⟨r, by unfold pack; rw [Array.getElem?_eq_getElem ha, Option.bind_some, put_eq _ hr]; exact e, by simpa using hs⟩

/-- **どの関数を呼んでも、引数の配列の外を読み書きしない。** 呼ぶ側が渡す配列は、5 つ以上なら足りる (実装は 8 つ)。 -/
theorem call_ok (args : Array UInt64) (h : 5 ≤ args.size) (idx : Nat) (hi : idx < 11) : ∃ r, call args idx = some r ∧ r.size = 8 := by
  have hp : params.size = 11 := by decide
  have hi' : idx < params.size := by omega
  have := params_le params[idx] (Array.getElem_mem hi')
  obtain ⟨r, e, hs⟩ := pack_ok args params[idx].toList 0 (Array.replicate 8 0) (by omega) (by simp only [Array.size_replicate]; omega)
  exact ⟨r, by unfold call; rw [Array.getElem?_eq_getElem hi']; exact e, by simpa using hs⟩

/-- 引数のない関数 (`abi_version` など) は、空の配列でも呼べる。 -/
theorem call_none (args : Array UInt64) (idx : Nat) (h : params[idx]? = some "") : call args idx = some (Array.replicate 8 0) := by
  unfold call
  rw [h]
  rfl

end Solfege.Shim
