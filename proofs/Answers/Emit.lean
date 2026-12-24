import Answers.Gen
import Solfege.Emit
/-!
# 突き合わせ: wasm から呼ばれる側のバッファ (`slf_wasmtime.c`)

同じことを `proofs/c/emit.c` が実物の関数に対して行う。
-/
namespace Solfege.Answers
open Solfege.Emit

def caps (seed : Nat) : Caps :=
  match seed % 4 with
  | 0 => ⟨16, 0, 100, by decide, by decide, by decide⟩
  | 1 => ⟨40, 3, 60, by decide, by decide, by decide⟩
  | 2 => ⟨20, 8, 1000000, by decide, by decide, by decide⟩
  | _ => ⟨1000, 65, 5000, by decide, by decide, by decide⟩

def quad : Gen Quad := do
  let k ← next
  let id ← next
  let a ← next
  let b ← next
  -- op と種類は i32 なので、符号を広げて i64 にしたものがバッファに入る
  return ((k.toUInt32.toInt32.toInt64.toUInt64), id, a, b)

/-- `keep` なら、ログを取り出さない (バッファがいっぱいになるまで溜める)。 -/
def operation (keep : Bool) : Gen Op := do
  let k ← below 1000
  if k < 600 then return .patch (← quad)
  if k < 650 then return .event (← quad)
  if k < 700 then return .subscribe ((← next).toUInt32.toInt32.toInt)
  if k < 750 then return .subscribe (Int.ofNat (← below 40) - 4)
  if k < 800 then return .value
  if k < 980 then return .log (← next)
  if k < 995 || keep then return .arm
  return .takeLogs

def emitRun (seed : Nat) : IO (Nat × UInt64) := do
  let c := caps seed
  let mut s := Inst.new c
  let mut r := seeded (3000 + seed)
  let mut h : UInt64 := 0
  let mut stopped := 0
  for _ in [0:30000] do
    let (op, r') := (operation (seed % 8 ≥ 4)).run r
    r := r'
    match step s op with
    | none => throw (IO.userError "none at emit")
    | some (t, ok) =>
      s := t
      if !ok then stopped := stopped + 1
      h := add h (if ok then 1 else 0)
      h := add h (UInt64.ofNat (s.patchLen + s.overflow * 2 ^ 20))
      h := add h (UInt64.ofNat (s.eventLen + s.logLen * 2 ^ 20))
      h := add h (UInt64.ofNat s.subs.toNat)
      h := add h (UInt64.ofNat s.calls)
  for v in s.patches.extract 0 (s.patchLen * 4) do h := add h v
  for v in s.events.extract 0 (s.eventLen * 4) do h := add h v
  for v in s.logs.extract 0 s.logLen do h := add h v
  return (stopped, h)

end Solfege.Answers
