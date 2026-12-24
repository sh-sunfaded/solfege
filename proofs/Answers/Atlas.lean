import Answers.Gen
import Solfege.Atlas
/-!
# 突き合わせ: 画像の置き場 (`AtlasPool`)

同じ入力を `solfege-gfx` の `AtlasProofTest` が実装に当てる。
-/
namespace Solfege.Answers.Images
open Solfege.Atlas Solfege.Answers

structure Run where
  pool : Pool := {}
  hash : UInt64 := 0
  /-- 受け取られた・受け取られなかった・降ろした・上限を超えた画面・後回しにした画像の数 -/
  seen : Array Nat := Array.replicate 5 0

/-- 32 ビットの、端の値 -/
def edges : Array Int32 := #[0, -1, 1, 4, 65536, 1073741824, 2147483647, -2147483648]

def int (n : Nat) : Int32 := Int32.ofNat n

/-- 画像 1 枚の幅か高さ -/
def side : Gen Int32 := do
  if ← chance 95 then return int (1 + (← below 12)) else pick edges

/-- 画素の配列の長さ。ほとんどは、32 ビットで掛けた答えどおりにする (本当の大きさと違っていても)。 -/
def length (w h : Int32) : Gen Int32 := do
  let n := w * h * 4
  let n := if 0 ≤ n ∧ n ≤ 4000 then n else 0
  if ← chance 95 then return n
  let d ← pick #[-4, -1, 1, 4]
  return if n + d < 0 then 0 else n + d

/-- 画像の番号。ほとんどは、使っている範囲の中から選ぶ。 -/
def numbers (percent images : Nat) (others : Array Int32) : Gen Int32 := do
  if ← chance percent then return int (← below images) else pick others

def op (images : Nat) (first : Option Nat) : Gen Op := do
  if ← if first.isSome then pure true else chance 10 then
    let a ← if let some i := first then pure (int i) else numbers 90 images #[-1, 255, 256, 2147483647, -2147483648]
    let w ← side
    let h ← side
    return .register a w h (← length w h)
  let mut scene := []
  for _ in [0:← below (if ← chance 80 then 12 else 300)] do
    let kind ← below 10
    let t ← numbers 95 images #[-1, -5, 256, 1000, 2147483647, -2147483648]
    scene := (if kind = 0 then 1 else 0, t) :: scene
  return .prepare scene.reverse

def call : Call → UInt64
  | .load i n ok => UInt64.ofNat (i + n * 2 ^ 16 + (if ok then 2 ^ 48 else 0) + 2 ^ 56)
  | .unload i => UInt64.ofNat i

/-- 後回しにした画像の数: 使うのに GPU になく、試してもいないが、場所はあるもの -/
def postponed (budget : Nat) (scene : List (Int32 × Int32)) (p : Pool) (new : Array Call) : Nat :=
  let tried i := new.any fun | .load j .. => i == j | .unload _ => false
  (List.range slots).countP fun i =>
    let s := p.slots[i]!
    scene.any (textureOf · == some i) && s.size > 0 && !s.resident && !tried i && p.used + s.size ≤ budget

def step (budget : Nat) (gpu : Nat → Bool) (t : Run) (o : Op) : IO Run := do
  let n := t.pool.calls.size
  let (p, answer, over, later) ← match o with
    | .register a w h len =>
      let some (p, ok) := t.pool.register budget a w h len | throw (IO.userError "none at register")
      pure (p, if ok then 1 else 0, 0, 0)
    | .prepare scene =>
      let some (p, e) := t.pool.prepare budget gpu scene | throw (IO.userError "none at prepare")
      let answer := match e with
        | none => 2
        | some (.over i) => 1000 + i
        | some (.gpu i) => 2000 + i
      pure (p, answer, if e matches some (.over _) then 1 else 0, postponed budget scene p (p.calls.extract n))
  let new := p.calls.extract n
  let mut h := add t.hash (UInt64.ofNat answer)
  for c in new do h := add h (call c)
  h := add h (UInt64.ofNat p.used)
  for k in [0:4] do
    h := add h ((List.range 64).foldl (fun w i => if p.slots[k * 64 + i]!.resident then w ||| (1 <<< UInt64.ofNat i) else w) 0)
  let count f := new.countP f
  let seen := #[count (· matches .load _ _ true), count (· matches .load _ _ false), count (· matches .unload _), over, later]
  return ⟨p, h, t.seen.zipWith (· + ·) seen⟩

def atlasRun (seed : Nat) (say : String → IO Unit) : IO Run := do
  let images := #[6, 40, 256][seed % 3]!
  let budget := #[400, 900, 4000, 20000][seed / 3 % 4]!
  let refuse := #[0, 3, 30, 100][seed / 12 % 4]!
  let gpu (k : Nat) : Bool := (mix (UInt64.ofNat (seed * 1000003 + k)) >>> 1).toNat % 100 ≥ refuse
  let mut t : Run := {}
  let mut r := seeded (21000 + seed)
  for k in [0:images + 200] do
    let (o, r') := (op images (if k < images then some k else none)).run r
    r := r'
    t ← step budget gpu t o
    say s!"{k}: GPU の {t.pool.used} バイト、数 {t.seen}, 要約 {hex t.hash}"
  return t

end Solfege.Answers.Images
