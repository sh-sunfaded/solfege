import Answers.Gen
import Solfege.Host
/-!
# 突き合わせ: UI の寿命とフレームの流れ (`SolfegeHost` と、それを包む `Solfege`)

外の世界 (UI・レイアウト・ゲームの関数・時計) の答えを、何番目に何を聞かれたかで決まる乱数で作る。
`solfege-game` の `HostProofTest` が、同じ答えを返す偽物をつないで実装を動かし、起きたことの順と API の答えを比べる。
-/
namespace Solfege.Answers.Life
open Solfege.Host Solfege.Answers

def ms : Int := 1000000

/-- topic の値の長さ (8 バイトの語)。3 語だけは 1 回の呼び出しで渡る。 -/
def words (t : Nat) : Nat := #[3, 1, 4, 5, 3, 8, 9, 2][t % 8]!

def config (seed : Nat) : Config :=
  let bytes := fun t => 8 * words t
  match seed % 5 with
  | 0 => ⟨60000 * ms, 3, #[0, 1000 * ms, 5000 * ms], 18, bytes, by decide, by decide⟩
  | 1 => ⟨2000 * ms, 1, #[0], 18, bytes, by decide, by decide⟩
  | 2 => ⟨10000 * ms, 0, #[100 * ms], 18, bytes, by decide, by decide⟩
  | 3 => ⟨500 * ms, 5, #[0, 0, 200 * ms, 1000 * ms], 18, bytes, by decide, by decide⟩
  | _ => ⟨30000 * ms, 40, #[20 * ms, 0], 18, bytes, by decide, by decide⟩

/-- ゲームが呼ぶもの 1 つ -/
def operation : Gen Op := do
  let k ← below 14
  let t ← below 32
  let good ← chance 80
  let other ← chance 50
  return match k with
    | 0 => .init
    | 1 => .shutdown
    | 2 => .recycle
    | 3 => .beginFrame
    | 4 | 5 => .event
    | 6 => .endFrame
    | 7 => .draw
    | 8 | 9 => .resize good other
    | 10 => .resync
    | _ => .put t

def operations : Nat → Gen (List Op)
  | 0 => return []
  | n + 1 => do
    let op ← operation
    let ops ← operations n
    return op :: ops

/-- 外の世界の答え。`what` によって、起こりやすいことを変える。 -/
def reply (seed what : Nat) : Gen Answer := do
  let rough := #[1, 4, 12][seed % 3]!
  let k ← below 1000
  let again ← chance 85
  let v ← below 1000
  let x ← below 4
  let usual ← chance 85
  let a ← next
  let b ← next
  let s ← below 100
  let lost ← chance 3
  let many ← chance 25
  let n ← below 4
  let busy ← chance 40
  let m ← below 3
  let acts ← operations (if busy then m + 1 else 0)
  let raises ← chance 6
  let t ← below 100
  let d ← below 1000000
  let risk := if what = 10 then 30 else if what = 11 then 1 else if what = 12 then 20 else 5
  let value :=
    if what = 11 then (if v < rough then 2 + x % 2 else if v < 200 then 1 else 0)
    else if what = 12 then (if v < 10 * rough then x + 1 else 0)
    else if v < 400 then x
    else 0
  let usually : UInt32 := #[0, 0x7, 0xffff, 0xffffffff, 0x80000101][seed % 5]!
  let sent : Sent := if s < 84 then .asked else if s < 88 then .heavy else if s < 92 then .nothing else if s < 95 then .snapshot else if s < 98 then .delta else .broken
  -- 20 ミリ秒・3 秒・60 秒まで
  let spent : Int := if t < 70 then 0 else if t < 90 then 20 * d else if t < 98 then 3000 * d else 60000 * d
  return {
    ok := decide (rough * risk ≤ k), again, value, subs := if usual then usually else (a &&& b).toUInt32,
    sent, lost, count := if many then n + 1 else 0, acts, raises, spent }

def world (seed : Nat) (base : UInt64) : World where
  answer i what := ((reply seed what).run (mix (base + UInt64.ofNat i * 0x9e3779b97f4a7c15))).1
  jump _ := 0
  tooMuch _ heavy := heavy

/-- 次に呼ぶもの。ふだんは正しい順に呼び、ときどき外れる。 -/
def choose (p : Phase) : Gen Op := do
  let odd ← chance 12
  let any ← operation
  let k ← below 10
  if odd then return any
  match p with
  | .uninit => return .init
  | .idle => return .beginFrame
  | .inFrame => return if k < 5 then .endFrame else if k < 8 then .event else any
  | _ => return any

def status (c : Core) : Nat :=
  c.phase.ctorIdx + 8 * c.health.ctorIdx + (if c.attached then 32 else 0) + 64 * c.gen

def opName : Op → String
  | .init => "init" | .shutdown => "shutdown" | .recycle => "recycle" | .beginFrame => "beginFrame" | .event => "event" | .endFrame => "endFrame"
  | .draw => "draw" | .resize good other => s!"resize {good} {other}" | .resync => "resync" | .put t => s!"put {t}"

structure Run where
  hash   : UInt64 := 0
  asked  : Nat := 0
  made   : Nat := 0
  arms   : Nat := 0

/-- 作ってから片付けるまでを、種ごとに 12 回 -/
def lifeRun (seed : Nat) (say : String → IO Unit) : IO Run := do
  let cfg := config seed
  let mut r := seeded (7000 + seed)
  let mut run : Run := {}
  for k in [0:12] do
    let (base, r1) := next.run r
    r := r1
    let w := world seed base
    let mut s : State := {}
    for i in [0:60] do
      let (op, r2) := (choose s.core.phase).run r
      r := r2
      let some t := play w cfg 1 [op] s | throw (IO.userError s!"種 {seed} の {k} 回目の {i} で、してはならないことをした")
      s := t
      run := { run with hash := add (add run.hash s.soft.trace) (UInt64.ofNat (status s.core)) }
      say s!"{k}.{i} {opName op}: {status s.core}, 聞いた数 {s.soft.asked}, 作った数 {s.core.made}, 区切り {s.core.arms}, 時刻 {s.soft.now}, 要約 {hex s.soft.trace}"
    run := { run with asked := run.asked + s.soft.asked, made := run.made + s.core.made, arms := run.arms + s.core.arms }
  return run

end Solfege.Answers.Life
