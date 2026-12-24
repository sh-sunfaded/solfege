import Answers.Gen
import Solfege.Decoder
/-!
# 突き合わせ: 値の検査・UTF-8・安定キーの表
-/
namespace Solfege.Answers

/-! ### 値の検査 -/

/-- 小数の境目。それぞれの前後も試す。 -/
def edges : Array UInt32 :=
  #[0x00000000, 0x00000001, 0x007fffff, 0x00800000, 0x3f800000, 0x40000000, 0x40400000, 0x40a00000, 0x41000000, 0x42c80000, 0x437f0000,
    0x43fa0000, 0x44000000, 0x447a0000, 0x45800000, 0x461c4000, 0x46800000, 0x49742400, 0x4b000000, 0x4effffff, 0x4f000000, 0x7f7fffff,
    0x7f800000, 0x7fc00000, 0x7fffffff]

def rawValue : Gen UInt64 := do
  let v : UInt64 ← match ← below 4 with
    | 0 => next
    | 1 => do
      let e ← pick edges
      let d ← below 3
      let sign ← below 2
      pure ((e + UInt32.ofNat d - (1 : UInt32)) ||| (UInt32.ofNat sign <<< 31)).toUInt64
    | 2 => do pure (UInt64.ofNat (← below 300) - 20)
    | _ => do
      let hi ← pick edges
      let lo ← pick edges
      pure ((hi.toUInt64 <<< 32) ||| lo.toUInt64)
  let unit ← below 8
  -- 上の 32 bit を単位にする
  return if unit < 4 then (v &&& (0xffffffff : UInt64)) ||| (UInt64.ofNat unit <<< 32) else v

/-- 1 つのプロパティに 2,000 個の値を試し、受け付けた数と要約を返す。 -/
def valueRun (p : Nat) : Nat × UInt64 := Id.run do
  let mut h : UInt64 := 0
  let mut good := 0
  let mut r := seeded (1000 + p)
  for _ in [0:2000] do
    let (v, r') := rawValue.run r
    r := r'
    let e := check (row p) v
    if e = Err.ok then good := good + 1
    h := add h (UInt64.ofNat e)
  return (good, h)

/-! ### UTF-8 -/

/-- 1 つの列を調べる。 -/
def validBytes (l : List UInt8) : Bool :=
  let b := ByteArray.mk l.toArray
  Utf8.isValid b b.size (Nat.le_refl _)

/-- 4 バイト目までの境目になる値 -/
def leads : Array UInt8 :=
  #[0x00, 0x41, 0x7f, 0x80, 0x8f, 0x90, 0x9f, 0xa0, 0xbf, 0xc0, 0xc1, 0xc2, 0xdf, 0xe0, 0xe1, 0xec, 0xed, 0xee, 0xef, 0xf0, 0xf1, 0xf3, 0xf4, 0xf5, 0xff]

/-- 長さ 1〜3 の列すべてと、境目の値を並べた長さ 4 と 5 の列。正しいものの数と、要約。 -/
def utf8Run (_ : Unit) : List (String × Nat × UInt64) := Id.run do
  let mut out := []
  let mut h : UInt64 := 0
  let mut n := 0
  for a in [0:256] do
    let ok := validBytes [UInt8.ofNat a]
    h := add h (if ok then 1 else 0)
    if ok then n := n + 1
  out := [("1", n, h)]
  h := 0; n := 0
  for a in [0:256] do
    for b in [0:256] do
      let ok := validBytes [UInt8.ofNat a, UInt8.ofNat b]
      h := add h (if ok then 1 else 0)
      if ok then n := n + 1
  out := out ++ [("2", n, h)]
  h := 0; n := 0
  for a in [0:256] do
    for b in [0:256] do
      -- 3 バイト目は 64 個まとめて 1 語にする
      for c in [0:4] do
        let mut w : UInt64 := 0
        for d in [0:64] do
          if validBytes [UInt8.ofNat a, UInt8.ofNat b, UInt8.ofNat (c * 64 + d)] then
            w := w ||| ((1 : UInt64) <<< UInt64.ofNat d)
            n := n + 1
        h := add h w
  out := out ++ [("3", n, h)]
  h := 0; n := 0
  for a in leads do
    for b in leads do
      for c in leads do
        for d in leads do
          let ok := validBytes [a, b, c, d]
          h := add h (if ok then 1 else 0)
          if ok then n := n + 1
  out := out ++ [("4", n, h)]
  h := 0; n := 0
  for a in leads do
    for b in leads do
      for c in leads do
        for d in leads do
          let ok := validBytes [0xe3, a, b, c, d]
          h := add h (if ok then 1 else 0)
          if ok then n := n + 1
  return out ++ [("5", n, h)]

/-! ### 安定キーの表 -/

/-- 入れ直し・引く・入れるを、でたらめな順に行う。 -/
def mapRun (seed : Nat) : IO (Nat × UInt64) := do
  let mut m := LongMap.new
  let mut r := seeded (2000 + seed)
  let mut h : UInt64 := 0
  for _ in [0:60] do
    let ((room, wide), r1) := (do return (1 + (← below 70), ← chance 30) : Gen (Nat × Bool)).run r
    r := r1
    m := m.reset room
    h := add h (UInt64.ofNat m.vals.size)
    for k in [0:room] do
      -- 狭い範囲から選んで、同じキーと、近い場所に並ぶキーを作る
      let ((key, other), r2) := (do
        let a ← if wide then next else return ((← below 90) |> UInt64.ofNat, UInt64.ofNat (← below 90))
        return (a, ← next) : Gen (UInt64 × UInt64)).run r
      r := r2
      match m.add key k with
      | none => throw (IO.userError "none at add")
      | some u => m := u
      match m.get other with
      | none => throw (IO.userError "none at get")
      | some (v, u) =>
        m := u
        h := add h (UInt64.ofInt v)
      h := add h (UInt64.ofNat m.n)
      h := add h (UInt64.ofNat m.skipped)
  return (m.skipped, h)

end Solfege.Answers
