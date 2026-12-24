import Solfege.Utf8
import Solfege.Values
/-!
# パッチの読み取り (`PatchDecoder`)

UI は 1 フレームに、4 語 (op, id, a, b) の組を好きなだけ、好きな値で送ってこられる。ここで示すのは、どんな列でも

* 文字列を組み立てるバッファの外に書かない (`ByteArray.set` は、範囲内だという証明がないと書けない)
* 木に渡す命令は、番号・種類・値・文字列の形がすべて正しい (`Cmd.Ok`)

であること。
-/
namespace Solfege

/-- `Limits` のうち、host が見るもの。`HostConfig.problem` の範囲に収まっている。 -/
structure Limits where
  maxNodes       : Nat
  maxDepth       : Nat
  maxStringBytes : Nat
  maxTextBytes   : Nat
  maxTreeWork    : Nat
  nodes_ok  : 1 ≤ maxNodes ∧ maxNodes ≤ 1000000
  depth_ok  : 1 ≤ maxDepth ∧ maxDepth ≤ 256
  string_ok : 16 ≤ maxStringBytes ∧ maxStringBytes ≤ 65536
  text_ok   : maxTextBytes ≤ 2 ^ 30
  work_ok   : 1 ≤ maxTreeWork ∧ maxTreeWork < 2 ^ 31

/-- 1 つのパッチ。 -/
structure Quad where
  op : UInt32
  id : UInt64
  a  : UInt64
  b  : UInt64

namespace Op
def add : UInt32 := 0x01000001
def remove : UInt32 := 0x01000002
def move : UInt32 := 0x01000003
def strBegin : UInt32 := 0x03000001
def strChunk : UInt32 := 0x03000002
def setScroll : UInt32 := 0x04000001
def setFocus : UInt32 := 0x04000002
def capture : UInt32 := 0x04000003
def setTransition : UInt32 := 0x04000004
def subscribeLayout : UInt32 := 0x04000005
def snapshotBegin : UInt32 := 0x7f000001
def snapshotEnd : UInt32 := 0x7f000002
def deltaBegin : UInt32 := 0x7f000003
/-- `opClass` -/
def cls (op : UInt32) : Nat := op.toNat / 2 ^ 24
/-- `propOf` -/
def prop (op : UInt32) : Nat := op.toNat % 2 ^ 16
/-- `stateOf` -/
def state (op : UInt32) : Nat := op.toNat / 2 ^ 16 % 256
end Op

/-- `StyleState.column` -/
def column : Nat → Int
  | 1 => 0 | 2 => 1 | 4 => 2 | 8 => 3 | _ => -1

/-- 木への命令 (`PatchVisitor` の呼び出し)。 -/
inductive Cmd where
  | add (id parent : UInt64) (index : Nat) (kind : Nat)
  | remove (id : UInt64)
  | move (id parent : UInt64) (index : Nat)
  | set (id : UInt64) (prop state : Nat) (raw : UInt64)
  | unset (id : UInt64) (prop state : Nat)
  | string (id : UInt64) (prop : Nat) (bytes : ByteArray) (len : Nat)
  | scroll (id : UInt64) (x y : UInt32) (animated : Bool)
  | focus (id : UInt64)
  | capture (id : UInt64) (on : Bool)
  | transition (id : UInt64) (prop ms easing : Nat)
  | subscribe (id : UInt64) (on : Bool)
  | snapshotBegin (frame : UInt64) (n : Nat)
  | snapshotEnd (frame : UInt64)
  | deltaBegin (frame : UInt64)

/-- 状態の指定が、上書きの表の中を指している。 -/
def StateOk (prop state : Nat) : Prop := state = 0 ∨ (0 ≤ column state ∧ 0 ≤ (row prop).paint)

/-- 木が頼りにしてよいこと。 -/
def Cmd.Ok (lim : Limits) : Cmd → Prop
  | .add _ _ index kind => index < 2 ^ 31 ∧ 1 ≤ kind ∧ kind ≤ 3
  | .move _ _ index => index < 2 ^ 31
  | .set _ p s raw => Good (row p) raw ∧ 0 ≤ (row p).slot ∧ StateOk p s
  | .unset _ p s => (0 ≤ (row p).slot ∨ (row p).vtype = 8) ∧ StateOk p s
  | .string _ p bytes len => (row p).vtype = 8 ∧ len ≤ lim.maxStringBytes ∧ len ≤ bytes.size ∧ (bytes.extract 0 len).IsValidUTF8
  | .scroll _ x y _ => Bounded x ∧ Bounded y
  | .transition _ p ms easing => 0 ≤ (row p).paint ∧ ms ≤ 60000 ∧ easing ≤ 3
  | .snapshotBegin _ n => n ≤ lim.maxNodes
  | _ => True

/-- 読み取りの途中の状態。バッファの大きさについての証明を持ち歩く。 -/
structure Dec (lim : Limits) where
  buf   : ByteArray
  /-- 文字列の途中か (`strTotal >= 0`) -/
  busy  : Bool
  id    : UInt64
  prop  : Nat
  total : Nat
  len   : Nat
  ok    : busy → total ≤ buf.size ∧ total ≤ lim.maxStringBytes ∧ (row prop).vtype = 8

def Dec.new (lim : Limits) : Dec lim := ⟨ByteArray.mk (Array.replicate 256 0), false, 0, 0, 0, 0, by simp⟩

theorem size_set (b : ByteArray) (i : Nat) (v : UInt8) (h : i < b.size) : (b.set i v h).size = b.size := by
  simp only [ByteArray.size, ByteArray.data_set, Array.size_set]

/-- `putWord`: 1 語の下のバイトから順に、`total` に届くまで書く。 -/
def putWord (total : Nat) : Nat → UInt64 → (b : ByteArray) → Nat → total ≤ b.size → { r : ByteArray × Nat // total ≤ r.1.size }
  | 0, _, b, len, h => ⟨(b, len), h⟩
  | k + 1, w, b, len, h =>
    if h' : len < total then putWord total k (w >>> 8) (b.set len w.toUInt8 (by omega)) (len + 1) (by rw [size_set]; exact h)
    else ⟨(b, len), h⟩

/-- `finishString` -/
def finish {lim : Limits} (s : Dec lim) (h : s.total ≤ s.buf.size) : Except Nat (Dec lim × Option Cmd) :=
  if Utf8.isValid s.buf s.total h then .ok ({ s with busy := false, ok := by simp }, some (.string s.id s.prop s.buf s.total))
  else .error Err.invalidUtf8

/-- `prop` -/
def propCmd (q : Quad) : Except Nat Cmd :=
  let p := Op.prop q.op
  let s := Op.state q.op
  if (row p).vtype = 0 then .error Err.unknownProp
  else if s ≠ 0 ∧ (column s < 0 ∨ (row p).paint < 0) then .error Err.badState
  else if q.b = 1 then if q.a ≠ 0 then .error Err.badValue else .ok (.unset q.id p s)
  else if q.b ≠ 0 then .error Err.badValue
  else if check (row p) q.a ≠ Err.ok then .error (check (row p) q.a)
  else .ok (.set q.id p s q.a)

/-- 文字列を運ばない命令。 -/
def plainCmd (lim : Limits) (q : Quad) : Except Nat (Option Cmd) :=
  if q.op = Op.add then
    if ¬(1 ≤ q.b.toNat % 256 ∧ q.b.toNat % 256 ≤ 3) then .error Err.badKind
    else if q.b.toNat / 256 > 2 ^ 31 - 1 then .error Err.badIndex
    else .ok (some (.add q.id q.a (q.b.toNat / 256) (q.b.toNat % 256)))
  else if q.op = Op.remove then .ok (some (.remove q.id))
  else if q.op = Op.move then
    if sgn q.b < 0 ∨ sgn q.b > 2 ^ 31 - 1 then .error Err.badIndex else .ok (some (.move q.id q.a (sgn q.b).toNat))
  else if q.op = Op.setScroll then
    if !F32.ok (lo32 q.a) || !F32.ok (hi32 q.a) || q.b.toNat > 1 then .error Err.badValue
    else .ok (some (.scroll q.id (lo32 q.a) (hi32 q.a) (q.b == 1)))
  else if q.op = Op.setFocus then .ok (some (.focus q.id))
  else if q.op = Op.capture then
    if q.a.toNat > 1 then .error Err.badValue else .ok (some (.capture q.id (q.a == 1)))
  else if q.op = Op.setTransition then
    if sgn q.a < 0 ∨ sgn q.a ≥ maxId ∨ (row (sgn q.a).toNat).paint < 0 then .error Err.unknownProp
    else if q.b.toNat / 256 > 60000 ∨ q.b.toNat % 256 > 3 then .error Err.badValue
    else .ok (some (.transition q.id (sgn q.a).toNat (q.b.toNat / 256) (q.b.toNat % 256)))
  else if q.op = Op.subscribeLayout then
    if q.a.toNat > 1 then .error Err.badValue else .ok (some (.subscribe q.id (q.a == 1)))
  else if q.op = Op.snapshotBegin then
    if sgn q.b < 0 ∨ sgn q.b > lim.maxNodes then .error Err.tooManyNodes
    else .ok (some (.snapshotBegin q.a (sgn q.b).toNat))
  else if q.op = Op.snapshotEnd then .ok (some (.snapshotEnd q.a))
  else if q.op = Op.deltaBegin then .ok (some (.deltaBegin q.a))
  else if Op.cls q.op ≥ 0x80 then .ok none
  else .error Err.unknownOp

/-- `PatchDecoder.step` のうち、木を呼ぶ前まで。 -/
def Dec.step {lim : Limits} (s : Dec lim) (q : Quad) : Except Nat (Dec lim × Option Cmd) :=
  if s.busy ∧ q.op ≠ Op.strChunk then .error Err.stringProtocol
  else if Op.cls q.op = 0x02 then (propCmd q).map fun c => (s, some c)
  else if q.op = Op.strChunk then
    if hb : s.busy then
      let ⟨(b1, n1), h1⟩ := putWord s.total 8 q.id s.buf s.len (s.ok hb).1
      let ⟨(b2, n2), h2⟩ := putWord s.total 8 q.a b1 n1 h1
      let ⟨(b3, n3), h3⟩ := putWord s.total 8 q.b b2 n2 h2
      let t : Dec lim := { s with buf := b3, len := n3, ok := fun _ => ⟨h3, (s.ok hb).2⟩ }
      if n3 ≥ s.total then finish t h3 else .ok (t, none)
    else .error Err.stringProtocol
  else if q.op = Op.strBegin then
    if hp : sgn q.a < 0 ∨ sgn q.a ≥ maxId ∨ (row (sgn q.a).toNat).vtype ≠ 8 then .error Err.unknownProp
    else if hb : sgn q.b < 0 then .error Err.stringProtocol
    else if hl : sgn q.b > lim.maxStringBytes then .error Err.stringTooLong
    else
      let total := (sgn q.b).toNat
      let buf := if s.buf.size < total then ByteArray.mk (Array.replicate lim.maxStringBytes 0) else s.buf
      have h : total ≤ buf.size := by
        simp only [buf, total]; split
        · simp [ByteArray.size]; omega
        · omega
      let t : Dec lim := ⟨buf, true, q.id, (sgn q.a).toNat, total, 0, fun _ => ⟨h, by omega, by simp at hp; exact hp.2.2⟩⟩
      if total = 0 then finish t h else .ok (t, none)
  else (plainCmd lim q).map fun c => (s, c)

/-! ## 証明 -/

theorem finish_ok {lim : Limits} {s t : Dec lim} {c : Cmd} {h : s.total ≤ s.buf.size} (hs : s.busy)
    (e : finish s h = .ok (t, some c)) : c.Ok lim := by
  unfold finish at e
  split at e
  · rename_i hv
    cases e
    have := s.ok hs
    exact ⟨this.2.2, this.2.1, h, (Utf8.isValid_iff _ _ h).1 hv⟩
  · cases e

theorem propCmd_ok {q : Quad} {c : Cmd} (e : propCmd q = .ok c) (lim : Limits) : c.Ok lim := by
  have hs := slots_ok (Op.prop q.op)
  have hg := @check_good (Op.prop q.op) q.a
  unfold propCmd at e
  dsimp only at e
  split at e
  · cases e
  split at e
  · cases e
  rename_i h0 h1
  have hst : StateOk (Op.prop q.op) (Op.state q.op) := by unfold StateOk; omega
  split at e
  · split at e <;> cases e
    exact ⟨by omega, hst⟩
  split at e
  · cases e
  split at e
  · cases e
  · rename_i hc
    cases e
    simp only [ne_eq, Decidable.not_not] at hc
    have := hg hc
    refine ⟨this, hs.2.2.2.1 (by omega) ?_, hst⟩
    unfold Good at this
    split at this <;> first | omega | exact this.elim

theorem plainCmd_ok {lim : Limits} {q : Quad} {c : Cmd} (e : plainCmd lim q = .ok (some c)) : c.Ok lim := by
  unfold plainCmd at e
  by_cases h : q.op = Op.add
  · rw [ite_eq_left h] at e
    split at e
    · cases e
    split at e
    · cases e
    · cases e; exact ⟨by omega, by omega⟩
  rw [ite_eq_right h] at e; clear h
  by_cases h : q.op = Op.remove
  · rw [ite_eq_left h] at e; cases e; trivial
  rw [ite_eq_right h] at e; clear h
  by_cases h : q.op = Op.move
  · rw [ite_eq_left h] at e
    split at e <;> cases e
    simp only [Cmd.Ok]; omega
  rw [ite_eq_right h] at e; clear h
  by_cases h : q.op = Op.setScroll
  · rw [ite_eq_left h] at e
    split at e
    · cases e
    · rename_i h; cases e
      simp only [Bool.or_eq_true, Bool.not_eq_true', decide_eq_true_eq, not_or, Bool.not_eq_false] at h
      exact ⟨ok_bounded h.1.1, ok_bounded h.1.2⟩
  rw [ite_eq_right h] at e; clear h
  by_cases h : q.op = Op.setFocus
  · rw [ite_eq_left h] at e; cases e; trivial
  rw [ite_eq_right h] at e; clear h
  by_cases h : q.op = Op.capture
  · rw [ite_eq_left h] at e
    split at e <;> cases e; trivial
  rw [ite_eq_right h] at e; clear h
  by_cases h : q.op = Op.setTransition
  · rw [ite_eq_left h] at e
    split at e
    · cases e
    split at e
    · cases e
    · cases e; simp only [Cmd.Ok]; omega
  rw [ite_eq_right h] at e; clear h
  by_cases h : q.op = Op.subscribeLayout
  · rw [ite_eq_left h] at e
    split at e <;> cases e; trivial
  rw [ite_eq_right h] at e; clear h
  by_cases h : q.op = Op.snapshotBegin
  · rw [ite_eq_left h] at e
    split at e <;> cases e
    simp only [Cmd.Ok]; omega
  rw [ite_eq_right h] at e; clear h
  by_cases h : q.op = Op.snapshotEnd
  · rw [ite_eq_left h] at e; cases e; trivial
  rw [ite_eq_right h] at e; clear h
  by_cases h : q.op = Op.deltaBegin
  · rw [ite_eq_left h] at e; cases e; trivial
  rw [ite_eq_right h] at e; clear h
  split at e <;> cases e

/-- **木に渡る命令は、どれも形が正しい。** -/
theorem step_ok {lim : Limits} {s t : Dec lim} {q : Quad} {c : Cmd} (e : s.step q = .ok (t, some c)) : c.Ok lim := by
  unfold Dec.step at e
  split at e
  · cases e
  split at e
  · cases hc : propCmd q <;> rw [hc] at e <;> cases e
    exact propCmd_ok hc lim
  split at e
  · split at e
    · rename_i hb
      dsimp only at e
      split at e
      · exact finish_ok (by exact hb) e
      · cases e
    · cases e
  split at e
  · split at e
    · cases e
    split at e
    · cases e
    split at e
    · cases e
    dsimp only at e
    split at e
    · exact finish_ok rfl e
    · cases e
  · cases hc : plainCmd lim q <;> rw [hc] at e <;> cases e
    exact plainCmd_ok hc

end Solfege
