import Answers.Gen
import Solfege.Glyphs
/-!
# 突き合わせ: 忘れてもよいものの表 (`Cache`) と、字形の絵の置き場 (`GlyphStore`)

同じ入力を `solfege-text` の `GlyphProofTest` が実装に当てる。
-/
namespace Solfege.Answers
open Solfege.Glyphs

/-! ### 表 -/

/-- 表の掛け算の逆。これの倍数は、どれも同じ所から探し始める。 -/
def inverse : UInt64 :=
  let golden : UInt64 := 0x9e3779b97f4a7c15
  (List.range 6).foldl (fun x _ => x * (2 - golden * x)) golden

def cacheKey : Gen UInt64 := do
  let k ← below 10
  let r ← next
  let i := r >>> 1
  if k < 5 then return i % 3000 + 1
  if k < 8 then return (i % 200 + 1) * inverse
  if k < 9 then return (i % 40) <<< 41
  return r

/-- 置き場は最大 512 個。値は、入れた順の番号。 -/
def cacheRun (seed : Nat) : IO (Nat × UInt64) := do
  let mut c : Cache Nat := Cache.blank 8
  let mut r := seeded (5000 + seed)
  let mut h : UInt64 := 0
  let mut found := 0
  for k in [0:6000] do
    let (what, r1) := (below 1000).run r
    let (key, r2) := cacheKey.run r1
    r := r2
    if what < 500 then
      let some c' := c.put 9 key k | throw (IO.userError "none at put")
      c := c'
    else if what < 998 then
      let some v := c.get key | throw (IO.userError "none at get")
      if v.isSome then found := found + 1
      h := add h (match v with | some v => UInt64.ofNat (v + 1) | none => 0)
    else
      let some c' := c.retain fun v => v % 3 > 0 | throw (IO.userError "none at retain")
      c := c'
    h := add h (UInt64.ofNat (c.n + 2 ^ c.shift * 65536))
  return (found, h)

/-! ### 置き場 -/

def pickIn (x : UInt64) (lo hi : Nat) : Nat := lo + (x >>> 1).toNat % (hi - lo)

/-- 絵の大きさ。種ごとに、小さい字が多いもの・大きい字が多いものなど。 -/
def image (seed : Nat) : Gen Image := do
  let k ← below 20
  let a ← next
  let b ← next
  if k = 0 then return ⟨0, 0⟩
  if k = 1 then return ⟨pickIn a 0 3, pickIn b 0 3⟩
  let top := match seed % 4 with | 0 => 20 | 1 => 200 | 2 => 700 | _ => if k < 15 then 40 else 1100
  return ⟨pickIn a 1 top, pickIn b 1 top⟩

/-- フォントが多く、字形の番号も大きくて、番号で引く表がとても大きくなる種。届く絵も大きい。 -/
def manyFonts (seed : Nat) : Bool := seed % 8 = 7

def ask (seed : Nat) : Gen Store.Ask := do
  let f ← below (if manyFonts seed then 12 else 6)
  let g ← below 100
  let x ← next
  let i := (x >>> 1).toNat
  let glyph := if manyFonts seed && g < 50 then 65535 - i % 100 else if g = 0 then i % 65536 else if g < 40 then i % 60 else i % (if seed % 4 = 0 then 4000 else 700)
  let z ← below 10
  let s := if z < 6 then 64 * (8 + z) + 7 * z else if z < 8 then 2047 + z % 2 else 2048 + 64 * z
  let p ← below 4
  return ⟨if manyFonts seed then f else if f = 0 then 256 else f % 2, glyph, s, s < 2048, p⟩

def arrival (seed : Nat) (job : Nat × Nat) : Gen Store.Arrival := do
  let u ← below 5
  let k ← below 30
  let a ← next
  let b ← next
  let (lo, hi) := if manyFonts seed then (600, 1100) else if k = 0 then (0, 1100) else if k < 4 then (96, 104) else (0, 52)
  return ⟨job.1, job.2, u > 0, ⟨pickIn a lo hi, pickIn b lo hi⟩⟩

def code : Cell → UInt64
  | .pic p x y w h s => UInt64.ofNat (6 + (if s then 1 else 0) + 8 * (p + 16 * (x + 1024 * (y + 1024 * (w + 1024 * h)))))
  | .blank => 1
  | .absent => 2
  | .unknown => 3
  | .pending => 4
  | .poor => 5

/-- 外から見える数。 -/
def Store.sum (t : Store) (h : UInt64) : UInt64 :=
  let h := add h (UInt64.ofNat t.work)
  let h := add h (UInt64.ofNat (t.pages + 32 * t.drawn + 65536 * t.inFlight))
  let h := add h (UInt64.ofNat (t.evictions + 65536 * t.arrivals))
  let h := add h (UInt64.ofNat (t.missing * 4 + (if t.waiting then 1 else 0) + (if t.behind then 2 else 0)))
  add h (UInt64.ofNat t.coverage.n)

structure GlyphRun where
  store : Store
  jobs  : List (Nat × Nat)
  hash  : UInt64
  /-- 起きたことの回数: 置いた絵, 空白, 置けない, 手間切れ -/
  seen  : Array Nat

def glyphRun (seed : Nat) (say : String → IO Unit) : IO GlyphRun := do
  let mut t := Store.new
  let mut jobs : List (Nat × Nat) := []
  let mut r := seeded (7000 + seed)
  let mut h : UInt64 := 0
  let mut seen := Array.replicate 4 0
  for frame in [0:60] do
    let (c, r1) := (below 100).run r
    r := r1
    if c = 0 then t := t.clear
    -- できあがった距離の絵
    let (k, r1) := (below 100).run r
    let (ready, r2) := ((jobs.take k).mapM (arrival seed)).run r1
    r := r2
    let before := t.jobs  -- 前の状態を持ち続けると、書き換えのたびに配列が丸ごと写される
    let some (better, t1) := t.collect ready | throw (IO.userError "none at collect")
    jobs := jobs.drop (before - t1.jobs)
    t := t1
    h := Store.sum t (add h (if better then 1 else 0))
    t := t.begin
    let (u, r1) := (below 20).run r
    r := r1
    if u < t.pages then
      let some t1 := t.mark u | throw (IO.userError "none at mark")
      t := t1
    let (n, r1) := (below (if seed % 4 = 0 then 3000 else 150)).run r
    r := r1
    for _ in [0:n] do
      let (a, r1) := (ask seed).run r
      let (i, r2) := (image seed).run r1
      let (accept, r3) := (chance 90).run r2
      r := r3
      let before := t.jobs
      let some (cell, t1) := t.cell a i accept | throw (IO.userError "none at cell")
      if t1.jobs > before then jobs := jobs ++ [(a.font, a.glyph)]
      t := t1
      h := Store.sum t (add h (code cell))
      seen := match cell with
        | .pic .. => seen.modify 0 (· + 1)
        | .blank => seen.modify 1 (· + 1)
        | _ => if t.behind then seen.modify 3 (· + 1) else seen.modify 2 (· + 1)
    say s!"{frame}: 板 {t.pages}, 空にした {t.evictions}, 手間 {t.work}, 描いた {t.drawn}, 頼んである {t.inFlight}, 覚えた {t.coverage.n}, 要約 {hex h}"
  return ⟨t, jobs, h, seen⟩

end Solfege.Answers
