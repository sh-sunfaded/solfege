import Answers.Gen
import Solfege.UiLog
import Solfege.NodeSet
import Solfege.Input
import Solfege.Topics
import Solfege.Sha
import Solfege.Shim
/-!
# 突き合わせ: 小さい部品

* `UiLogDecoder` (`solfege-ir` の `UiLogProofTest`)
* `NodeSet` と `InputQueue` (`solfege-game` の `PartsProofTest`)
* `StateWriter` と `Topics` (`solfege-host` の `TopicsProofTest`)
* `slf_sha256`・`set_msg`・`slf_call` (`proofs/c/shim.c`)
-/
namespace Solfege.Answers.Parts

def bits (x : Float32) : UInt64 := (if x.isNaN then 0x7fc00000 else x.toBits).toUInt64
def float (x : UInt64) : Float32 := Float32.ofBits x.toUInt32
def fail (what : String) : IO α := throw (IO.userError s!"none at {what}")

/-! ### UI のログ -/

/-- 1 行の始まり。"SLOG" と、文の長さ -/
def head (n : UInt64) : UInt64 := (0x534c4f47 : UInt64) <<< 32 ||| n

def word (b : ByteArray) (i : Nat) : UInt64 :=
  (List.range 8).foldl (fun w k => w ||| (if h : i * 8 + k < b.size then b[i * 8 + k] else 0).toUInt64 <<< UInt64.ofNat (k * 8)) 0

/-- UI が送る語の並び。たいていは正しい 1 行で、ときどき 1 語だけ壊れる。 -/
def logWords : Gen (List UInt64) := do
  if ← chance 15 then
    let n ← below 5
    let mut l := []
    for _ in [0:n] do
      let w ← next
      let k ← below 4
      l := l ++ [if k = 0 then head (w % 1030) else if k = 1 then head (w >>> 32) else w]
    return l
  let long ← chance 3
  let extra ← below 30
  let short ← below 40
  let n := if long then 1000 + extra else short
  let mut s := ""
  for _ in [0:n] do
    let k ← below 12
    s := s.push (if k = 0 then 'あ' else if k = 1 then '🎮' else if k = 2 then 'é' else Char.ofNat (0x61 + k))
  let b := s.toUTF8
  let mut l := [head (UInt64.ofNat b.size)]
  for i in [0:(b.size + 7) / 8] do
    let bad ← chance 1
    let x ← next
    l := l ++ [if bad then word b i ^^^ x else word b i]
  return l

/-- 行の数、読めなかった行の数、要約 -/
def logRun (seed : Nat) : IO (Nat × Nat × UInt64) := do
  let mut r := seeded (13000 + seed)
  let mut d : UiLog.Decoder := {}
  let mut h : UInt64 := 0
  let mut lines := 0
  let mut broken := 0
  for _ in [0:300] do
    let (ws, r1) := logWords.run r
    r := r1
    for w in ws do
      let some (d', l) := d.push w | fail "log"
      d := d'
      match l with
      | .more => h := add h 0
      | .broken => h := add h 1; broken := broken + 1
      | .text b => h := b.foldl (fun h x => add h x.toUInt64) (add h (UInt64.ofNat (b.size + 2))); lines := lines + 1
  return (lines, broken, h)

/-! ### 要素の集まり -/

def nodeRun (seed : Nat) : IO (Nat × UInt64) := do
  let mut r := seeded (14000 + seed)
  let mut s : NodeSet.Nodes := {}
  let mut h : UInt64 := 0
  let mut most := 0
  let slots := 1 + seed % 40
  for _ in [0:600] do
    let ((k, i, g), r1) := (do return (← below 100, ← below slots, ← below 2) : Gen (Nat × Nat × Nat)).run r
    r := r1
    let n : NodeSet.Item := ⟨3 + i * 40, g⟩
    let some s' := (if k < 60 then s.add n else if k < 92 then s.remove n else if k < 98 then s.retain (fun x => x.index % 3 ≠ i % 3) else s.clear) | fail "nodes"
    s := s'
    let some b := s.has n | fail "has"
    most := max most s.items.size
    h := s.items.foldl (fun h x => add h (UInt64.ofNat (x.index * 2 + x.tag))) (add h (UInt64.ofNat (s.items.size * 2 + (if b then 1 else 0))))
  return (most, h)

/-! ### 入力の置き場 -/

def spots : Array UInt64 := #[0, 0x3f800000, 0x40200000, 0xc0400000, 0x49742400, 0xc9742400, 0x49742410, 0x7fc00000, 0x7f800000, 0x40a00000, 0x40c00000, 0x40e00000]
def amounts : Array UInt64 := #[0, 0x3f800000, 0xbf800000, 0x3dcccccd, 0x3e4ccccd, 0xbe99999a, 0x7f7fffff, 0x7fc00000, 0x80000000]

/-- 移動・ホイール・その他 (7 種類) -/
def item : Gen (Input.Item Float32) := do
  let k ← below 100
  let x ← pick spots
  let y ← pick spots
  let dx ← pick amounts
  let dy ← pick amounts
  let unit ← below 3
  let mods ← below 2
  return if k < 45 then .move (float x, float y, mods) else if k < 75 then .wheel ⟨float x, float y, float dx, float dy, unit, mods⟩ else .key (k % 7)

def sum : Input.Item Float32 → UInt64
  | .move (x, y, m) => add (add (add 1 (bits x)) (bits y)) (UInt64.ofNat m)
  | .wheel w => add (add (add (add (add (add 2 (bits w.x)) (bits w.y)) (bits w.dx)) (bits w.dy)) (UInt64.ofNat w.unit)) (UInt64.ofNat w.mods)
  | .key k => add 3 (UInt64.ofNat k)

def usable (x : Float32) : Bool := x ≥ -1000000 && x ≤ 1000000

/-- まとめて消えた数、調べ直した回数、要約 -/
def queueRun (seed : Nat) : IO (Nat × Nat × UInt64) := do
  let mut r := seeded (15000 + seed)
  let cap := #[1, 2, 5, 16, 64][seed % 5]!
  let mut q : Input.Queue Float32 := {}
  let mut h : UInt64 := 0
  let mut merged := 0
  let mut routed := 0
  for _ in [0:1500] do
    let ((k, e), r1) := (do return (← below 100, ← item) : Gen (Nat × Input.Item Float32)).run r
    r := r1
    if k < 85 then
      let (q', ok) := q.push (· + ·) cap e
      q := q'
      h := add h (if ok then 1 else 0)
    else if k < 92 then
      let (x, q') := q.pop
      q := q'
      h := add h (match x with | some x => sum x | none => 0)
    else if k < 96 then
      h := add h (UInt64.ofNat q.merged)
      merged := merged + q.merged
      q := { q with merged := 0 }
    else
      -- 使ったかどうかは、それまでに見た入力で決まる
      let route := fun (st : UInt64) (x : Input.Item Float32) => let st := add st (sum x); (st, st % 3 == 0)
      let some d := Input.drain usable route q.items.toList { st := h } | fail "drain"
      q := { q with items := #[] }
      routed := routed + d.routed
      h := d.handled.foldl (fun h x => add h (sum x.1 + (if x.2 then 1 else 0))) (add d.st (UInt64.ofNat d.routed))
    h := add h (UInt64.ofNat q.items.size)
  return (merged, routed, h)

/-! ### 状態の受け渡し -/

/-- 値。前と同じもの、ちょうど 24 バイトのもの、上限の前後のものを混ぜる。 -/
def value (max : Nat) : Gen Topics.Value := do
  let k ← below 100
  if k < 65 then
    let near ← below 5
    let any ← below 70
    let n := if k < 15 then 24 else if k < 25 then max - 2 + near else any
    let mut v := []
    for _ in [0:n] do
      let x ← below 260
      v := (if x < 256 then x.toUInt8 else 0) :: v
    return .bytes v
  else
    let near ← below 2
    let any ← below 9
    -- `NumTopic` は 512 語まで
    let size := min 512 (if k < 75 then 3 else if k < 80 then max / 8 + near else 1 + any)
    let short ← chance 5
    let mut data := #[]
    for _ in [0:if short then size - 1 else size + size % 3] do data := data.push (← next)
    return .nums size data

/-- 終わりだけを短くしたもの。残りの所は前と同じなので、長さを見ないと変わったことに気づかない。 -/
def shorter : Topics.Value → Topics.Value
  | .bytes v => .bytes (v.take (v.length - 1))
  | .nums size data => .nums (max 1 (size - 1)) data

/-- 渡した回数、断った回数、要約 -/
def topicRun (seed : Nat) : IO (Nat × Nat × UInt64) := do
  let mut r := seeded (16000 + seed)
  let max := #[32, 100, 512, 4096][seed % 4]!
  let mut slots : Array Topics.Slot := Array.replicate 32 {}
  let mut waiting := Array.replicate 32 false
  let mut last : Array Topics.Value := Array.replicate 32 (.bytes [])
  let mut h : UInt64 := 0
  let mut sent := 0
  let mut refused := 0
  for _ in [0:400] do
    let ((k, t, v, subs), r1) := (do return (← below 100, ← below 8, ← value max, ← next) : Gen (Nat × Nat × Topics.Value × UInt64)).run r
    r := r1
    let t := #[0, 1, 2, 3, 15, 16, 30, 31][t]!
    if k < 75 then
      let v := if k < 10 then last[t]! else if k < 20 then shorter last[t]! else v
      last := last.set! t v
      let some (s, ok) := slots[t]!.set max v | fail "topic"
      if s.version ≠ slots[t]!.version then waiting := waiting.set! t true
      slots := slots.set! t s
      if !ok then refused := refused + 1
      h := add h (if ok then 1 else 0)
    else if k < 95 then
      for t in [0:32] do
        if waiting[t]! && (subs >>> UInt64.ofNat t) % 2 = 1 then
          waiting := waiting.set! t false
          sent := sent + 1
          let some l := slots[t]!.send | fail "send"
          for m in l do
            h := match m with
              | .push v a b c => add (add (add (add (add h 1) (UInt64.ofNat t)) v.toUInt64) a) (add b c)
              | .start v n => add (add (add (add h 2) (UInt64.ofNat t)) v.toUInt64) (UInt64.ofNat n)
              | .chunk a b c d => add (add (add h a) b) (add c d)
              | .commit => add h 4
    else waiting := slots.map (·.stored)
    h := add h (waiting.foldl (fun n w => n * 2 + (if w then 1 else 0)) 0)
  return (sent, refused, h)

/-! ### C の残り -/

def randomBytes (n : Nat) : Gen (Array UInt8) := do
  let mut a := Array.mkEmpty n
  for _ in [0:n] do a := a.push (← next).toUInt8
  return a

/-- 長さ n のでたらめなバイト列の SHA-256 -/
def shaRun (n : Nat) : IO String := do
  let some s := Sha.digest ((randomBytes n).run' (seeded (17000 + n))).run | fail "sha"
  return String.join (s.bytes.map fun x => ((hex x.toUInt64).drop 14).toString)

def messageRun (seed : Nat) : IO UInt64 := do
  let mut r := seeded (18000 + seed)
  let mut h : UInt64 := 0
  for _ in [0:300] do
    let ((cap, src), r1) := (do
      let big ← chance 10
      let cap ← below 20
      let long ← chance 10
      let n ← below 30
      let cap := if big then 512 else cap
      let n := if long then 500 + n else n
      return (cap, ← randomBytes n) : Gen (Nat × Array UInt8)).run r
    r := r1
    let some d := Shim.setMsg (Array.replicate cap 0xaa) src src.size | fail "message"
    h := d.foldl (fun h x => add h x.toUInt64) (add h (UInt64.ofNat cap))
  return h

/-- 引数の数と、並べ直したものの要約 -/
def callRun (idx : Nat) : IO (Nat × UInt64) := do
  let mut r := seeded (19000 + idx)
  let mut h : UInt64 := 0
  let n := Shim.params[idx]!.length
  for _ in [0:100] do
    let (args, r1) := (do return #[← next, ← next, ← next, ← next, ← next, ← next, ← next, ← next] : Gen (Array UInt64)).run r
    r := r1
    let some raw := Shim.call args idx | fail "call"
    h := (raw.extract 0 (max n 1)).foldl add h
  return (n, h)

end Solfege.Answers.Parts
