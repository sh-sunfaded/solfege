import Answers.Gen
import Solfege.Memo
/-!
# 突き合わせ: 文字の分類 (`Chars`)・字形に直す前の分割 (`Shaper`)・覚えておく表・行分け (`Typesetter`)

同じ入力を `solfege-text` の `TextProofTest` が実装に当てる。フォントは、番号と文字から決まるでたらめなもので、まとまりを前の字に
付けたり、字を落としたり、2 つに増やしたり、順を入れ替えたりする。幅には、非数・無限大・負の数も混ぜる。
-/
namespace Solfege.Answers.Letters
open Solfege.Shaping Solfege.Lines

/-- 32 ビットの小数。JVM の `Float` と同じ計算になる。 -/
instance : Length Float32 where
  zero := 0
  inf := Float32.inf
  add := (· + ·)
  sub := (· - ·)
  mul := (· * ·)
  half x := x / 2
  max := Float32.maximum
  gt a b := b < a
  slack := 0.015625
  ofInt := Int32.toFloat32
  toInt := Float32.toInt32
  isZero x := x == 0

/-- 非数のビット列は 1 つにそろえる (`floatToIntBits`)。 -/
def bits (x : Float32) : UInt64 := (if x.isNaN then 0x7fc00000 else x.toBits).toUInt64

/-! ### 文字の分類 -/

/-- 分類と、「あ」や自分自身との間で行を分けてよいか。 -/
def classOf (c : UInt32) : UInt64 :=
  let bit (b : Bool) (k : UInt64) : UInt64 := if b then 1 <<< k else 0
  bit (Chars.isControl c) 0 ||| bit (Chars.isSpace c) 1 ||| bit (Chars.isAttached c) 2 ||| bit (Chars.isIgnorable c) 3 ||| bit (Chars.isWide c) 4 |||
    bit (Chars.isSkipped c) 5 ||| bit (Chars.canBreak 0x3042 c) 6 ||| bit (Chars.canBreak c 0x3042) 7 ||| bit (Chars.canBreak c c) 8

/-- 上位 5 ビットが plane の文字すべて。UTF-8 から取り出したときの番号と長さも見る。 -/
def planeRun (plane : Nat) : UInt64 := Id.run do
  let mut h : UInt64 := 0
  for i in [0:65536] do
    let c := plane * 65536 + i
    h := add h (classOf (UInt32.ofNat c))
    if v : c.isValidChar then
      let b := (String.singleton (Char.ofNatAux c v)).toUTF8
      h := add h ((Chars.chr b 0).toUInt64 ||| UInt64.ofNat (Chars.size b 0) <<< 32)
  return h

/-! ### でたらめなフォント -/

/-- s はフォントごとの値 -/
def coversBy (s : UInt64) (cp : UInt32) : Bool :=
  match (s % 5).toNat with
  | 0 => cp ≥ 0x20
  | 1 => cp ≥ 0x20 && cp < 0x7f
  | 2 => mix (s ^^^ (cp >>> 8).toUInt64) % 2 == 0
  | 3 => mix (s ^^^ cp.toUInt64) % 10 < 7
  | _ => cp ≥ 0x20 && cp < 0x3000 && cp != 0x41

def scripts : Array UInt32 := #[common, common, inherited, unknown, latin, latin, han, hiragana, katakana, 0x48616e67, 0x41726162, common]

def scriptBy (salt : UInt64) (cp : UInt32) : UInt32 := scripts[(mix (salt ^^^ (cp >>> 5).toUInt64) % 12).toNat]!

/-- 幅。たいていは 1/16 em の倍数。 -/
def advanceBy (r : UInt64) : Float32 :=
  let a := (r >>> 32) % 2048
  if a = 0 then Float32.nan
  else if a = 1 then Float32.inf
  else if a = 2 then -Float32.inf
  else if a = 3 then Float32.ofBits 0x7149f2ca -- 1e30
  else if a = 4 then -1.5
  else if a = 5 then Float32.ofBits 0x80000000 -- 負の 0
  else if a < 64 then a.toUInt32.toFloat32 / 3
  else (a % 33).toUInt32.toFloat32 / 16

def glyphBy (shifted : Bool) (r : UInt64) (cluster : Nat) : Glyph Float32 :=
  let d := if shifted then (r >>> 44) % 64 else 63
  { id := ((r >>> 8) &&& 0xffffff).toUInt32, cluster, advance := advanceBy r
    dx := if d = 0 || d = 2 then 0.25 else if d = 3 then Float32.ofBits 0x80000000 else 0
    dy := if d = 1 || d = 2 then -0.3 else 0 }

/-- s はフォントごとの値。範囲の先頭の字は、ほかと違う形になる (区切った場所が答えに出るように)。 -/
def shapeBy (s : UInt64) (script : UInt32) (b : ByteArray) (start stop : Nat) (ligatures : Bool) : Array (Glyph Float32) := Id.run do
  let t := mix (s ^^^ script.toUInt64 ^^^ (if ligatures then 0x100000000 else 0))
  let shifted := (s >>> 40) % 2 = 0
  let mut out := #[]
  let mut i := start
  let mut cluster := start
  while i < stop do
    let n := Chars.size b i
    let r := mix (t ^^^ ((Chars.chr b i).toUInt64 * 0x10001) ^^^ (if i = start then 0x5a5a5a5a5a else 0))
    let k := r % 32
    let mut next := i + n
    if k = 0 && i > start then out := out.push (glyphBy shifted r cluster)
    else if k ≠ 1 then
      cluster := i
      out := out.push (glyphBy shifted r i)
      if k = 2 then out := out.push (glyphBy shifted (mix r) i)
      else if k = 3 && out.size ≥ 2 then out := out.swapIfInBounds (out.size - 2) (out.size - 1)
      else if k = 4 && ligatures && next < stop then next := next + Chars.size b next
    i := next
  return out

/-- faces は、フォントの番号ごとの値。 -/
def engineOf (salt : UInt64) (faces : Array UInt64) : Engine Float32 where
  covers font cp := if font = 256 then cp ≥ 0x20 && cp < 0x7f else coversBy faces[font]! cp
  script := scriptBy salt
  shape font script b start stop ligatures := shapeBy faces[font]! script b start stop ligatures

/-- `Fonts.coversAscii` -/
def coversAscii (e : Engine Float32) (font : Nat) : Bool := (Array.range 95).all fun i => e.covers font (UInt32.ofNat (i + 32))

/-! ### 入力 -/

/-- `Fnv.bytes` -/
def fnv (b : ByteArray) : UInt64 := b.foldl (fun h x => (h ^^^ x.toUInt64) * 0x100000001b3) 0xcbf29ce484222325

/-- 分け方の決まりがある文字 -/
def marks : Array UInt64 :=
  #[0x3001, 0x3002, 0x300c, 0x300d, 0xff08, 0xff09, 0x2026, 0x2025, 0x2014, 0x2015, 0x30fc, 0x3063, 0x21, 0x3f, 0x28, 0x29, 0x5b, 0x7b, 0x2c, 0x2e, 0x25]
/-- 前の字に付いて働く字、飛ばされる字、前後で分けない字 -/
def oddities : Array UInt64 :=
  #[0xad, 0x200c, 0x200d, 0x200e, 0x202a, 0x2060, 0xfe0f, 0xfeff, 0x180b, 0xe0100, 0x34f, 0x61c, 0x17b4, 0x180f, 0x200b, 0xfff0, 0x1d173, 0xe0001, 0xa0, 0x202f, 0x2007, 13]
def repeats : Array UInt64 := #[1, 2, 3, 3, 62, 63, 64, 65, 66, 130]

/-- 文字列の 1 かけら。 -/
def piece (s : String) : Gen String := do
  let many (n : Nat) (c : UInt64) (s : String) : String := s.pushn (Char.ofNat c.toNat) n
  match ← below 12 with
  | 0 | 1 => do
    let n ← below 8
    let mut s := s
    for _ in [0:n + 1] do
      let c ← below 26
      s := s.push (Char.ofNat (0x61 + c))
    return s.push ' '
  | 2 | 3 => do
    let n ← below 6
    let mut s := s
    for _ in [0:n + 1] do
      let c ← below 4000
      s := s.push (Char.ofNat (if c < 160 then 0x3041 + c else 0x4e00 + c))
    return s
  | 4 | 5 => return many 1 (← pick marks) s
  | 6 => return many 1 10 s
  | 7 => return many ((← below 3) + 1) (← pick #[0x20, 0x3000, 0x2009, 9]) s
  | 8 => do
    let c ← pick oddities
    let n ← pick repeats
    return many n.toNat c s
  | 9 => return many 1 (← pick #[0x3099, 0x301, 0x309a]) s
  | 10 => return many 1 (0x1f300 + UInt64.ofNat (← below 512)) s
  | _ => do
    let c ← below 0x110000
    return many 1 (if c ≥ 0xd800 && c < 0xe000 then 0xfffd else UInt64.ofNat c) s

/-- ハッシュ (FNV-1a の 64 ビット) が同じになる、別々の文字列の組 -/
def twins : Array String :=
  #["8yn0iYCKYHlIj4-BwPqk", "GReLUrM4wMqfg9yzV3KQ", "gMPflVXtwGDXbIhP73TX", "LtHf1prlU1bCeYZEdqWf", "pFuM83THhM-Qw8FI5FKo", ".jPx7rOtTDteKAwvfOEo",
    "7mohtcOFVz", "c1E51sSEyx", "6a5x-VbtXk", "f_2k7GG-4v"]

def sentence : Gen String := do
  let n ← below 24
  let mut s := ""
  for _ in [0:n] do s ← piece s
  return s

def sizes : Array UInt64 := #[0x41800000, 0x41800000, 0x41480000, 0x3f800000, 0x42c80000, 0x45800000, 0, 0xc0400000, 0x7fc00000, 0x7f800000]
def heights : Array UInt64 := #[0, 0, 0, 0x41a00000, 0x3e99999a, 0xbf800000, 0x7fc00000, 0x4e6e6b28]
def gaps : Array UInt64 := #[0, 0, 0, 0x3f800000, 0xbf000000, 0x3e800000, 0x80000000, 0x7fc00000]
def limits : Array UInt64 := #[0, 0x7f800000, 0x7fc00000, 0xbf800000, 0x7149f2ca]

def float (x : UInt64) : Float32 := Float32.ofBits x.toUInt32

def style : Gen (Style Float32) := do
  let size ← pick sizes
  let lineHeight ← pick heights
  let wrap ← chance 70
  let limited ← chance 50
  let lines ← below 4
  let ellipsis ← chance 50
  let spacing ← pick gaps
  return { size := float size, lineHeight := float lineHeight, wrap, maxLines := if limited then lines + 1 else 0, ellipsis, spacing := float spacing }

/-- ときどき、字の幅の和よりわずかに小さくする (比べるときの遊びに収まるくらい)。 -/
def limit (size : Float32) : Gen Float32 := do
  let k ← below 10
  let w ← below 400
  let near ← chance 30
  let x ← pick limits
  return if k < 8 then (UInt32.ofNat w).toFloat32 / 16 * size - (if near then 0.0078125 else 0) else float x

def metrics : Gen (Metrics Float32) := do
  let a ← below 20
  let d ← below 8
  let g ← below 5
  let of (n : Nat) : Float32 := (UInt32.ofNat n).toFloat32 / 16
  return ⟨of a, of d, of g⟩

/-! ### 1 つの種 -/

structure Seen where
  hash   : UInt64 := 0
  lines  : Nat := 0
  /-- 「…」の付いたもの -/
  dotted : Nat := 0
  /-- 幅のせいで行を分けたもの -/
  broken : Nat := 0

def addFloats (h : UInt64) (xs : Array Float32) : UInt64 := xs.foldl (fun h x => add h (bits x)) (add h (UInt64.ofNat xs.size))

def addShaped (h : UInt64) (s : Shaped Float32) : UInt64 :=
  let h := s.codes.foldl (fun h c => add h c.toUInt64) (add h (UInt64.ofNat s.codes.size))
  s.ends.foldl (fun h e => add h (UInt64.ofNat e)) (addFloats (addFloats h s.advances) s.shifts)

def addBlock (h : UInt64) (r : Block Float32) : UInt64 := Id.run do
  let mut h := add h (UInt64.ofNat r.lines.size)
  for l in r.lines do
    h := add (add h (UInt64.ofNat (l.first * 65536 + l.stop))) ((bits l.width <<< 32) ||| l.base.toUInt32.toUInt64)
  h := r.codes.foldl (fun h c => add h c.toUInt64) (add h (UInt64.ofNat r.codes.size))
  h := r.rises.foldl (fun h x => add h x.toUInt32.toUInt64) (add (addFloats h r.xs) (UInt64.ofNat r.rises.size))
  return add (add (add h (bits r.width)) (bits r.height)) (bits r.widest)

def textRun (seed : Nat) (log : String → IO Unit) : IO (Seen × Desk Float32) := do
  let mut r := seeded (9000 + seed)
  let (salt, r0) := next.run r
  r := r0
  let mut faces := Array.replicate 257 salt
  let mut d : Desk Float32 := ⟨engineOf salt faces, Fonts.new true, {}⟩
  let mut seen : Seen := {}
  let mut pool : Array ByteArray := #["".toUTF8]
  for k in [0:160] do
    -- フォントを読み込む。はじめの何回かと、ときどき。256 番より上は使えない
    let (loads, r1) := (below 100).run r
    r := r1
    if loads < (if k < 4 then 60 else 3) then
      let ((font, face), r1) := (do return (← below 9, ← next) : Gen (Nat × UInt64)).run r
      r := r1
      let font := #[0, 1, 2, 3, 5, 100, 255, 256, 300][font]!
      if font < 256 then faces := faces.set! font face
      let e := engineOf salt faces
      let some d' := d.step fnv (.load e font (font < 256 && coversAscii e font)) | throw (IO.userError "none at load")
      d := d'
    let ((old, i, s), r2) := (do return (← chance 40, ← below pool.size, ← sentence) : Gen (Bool × Nat × String)).run r
    r := r2
    let b := if old then pool[i]! else s.toUTF8
    if !old then pool := pool.push b
    let ((font, ligatures), r3) := (do return (← below 257, ← chance 50) : Gen (Nat × Bool)).run r
    r := r3
    let font := if font < 200 then font % 6 else font
    let some f := d.fonts.resolve font | throw (IO.userError "none at resolve")
    let some (x, m) := d.memo.apply d.e d.fonts (fnv b) b f ligatures | throw (IO.userError "none at apply")
    d := { d with memo := m }
    seen := { seen with hash := addShaped (add (add seen.hash (UInt64.ofNat f)) (UInt64.ofNat (m.shaped * 65536 + m.recent.n))) x.shaped }
    log s!"{k} {b.size} {f} {ligatures} {m.shaped} {m.recent.n} {x.shaped.codes.size} {x.shaped.ends.size} {hex seen.hash}"
    for _ in [0:3] do
      let ((st, m, l), r4) := (do let st ← style; return (st, ← metrics, ← limit st.size) : Gen (Style Float32 × Metrics Float32 × Float32)).run r
      r := r4
      let some (t, d') := d.text fnv b font st m l | throw (IO.userError "none at text")
      d := d'
      seen := { hash := addBlock seen.hash t, lines := seen.lines + t.lines.size, dotted := seen.dotted + (if t.codes.size > x.shaped.codes.size then 1 else 0),
                broken := seen.broken + (if bits t.widest = bits l && bits l ≠ 0x7f800000 then 1 else 0) }
      log s!"  {st.size} {st.lineHeight} {st.wrap} {st.maxLines} {st.ellipsis} {st.spacing} {l} -> {t.lines.size} {t.codes.size} {t.width} {t.height} {t.widest} {hex seen.hash}"
  return (seen, d)

/-! ### 2 世代の表 -/

/-- 短い文字列をたくさんと、改行だけの長い文字列、ハッシュの同じ文字列の組。世代が、数でも大きさでも替わる。 -/
def memoRun (seed : Nat) : IO (Nat × Nat × UInt64) := do
  let mut r := seeded (11000 + seed)
  let e := engineOf 1 (Array.replicate 257 5)
  let fonts := Fonts.new true
  let mut m : Memo Float32 := {}
  let mut h : UInt64 := 0
  let mut most := 0
  for _ in [0:4000] do
    let ((k, n, l), r1) := (do return (← below 1000, ← below 3000, ← chance 50) : Gen (Nat × Nat × Bool)).run r
    r := r1
    let s := if k < 4 * (seed % 3) then "".pushn '\n' (20000 + n) else if k ≥ 980 then twins[n % twins.size]! else toString (if k < 500 then n % 300 else n)
    let b := s.toUTF8
    let some (x, m') := m.apply e fonts (fnv b) b 256 l | throw (IO.userError "none at apply")
    m := m'
    most := max most m.kept
    h := add (addShaped h x.shaped) (UInt64.ofNat (m.recent.n + m.shaped * 65536))
    if k % 16 = 0 then h := add h (UInt64.ofNat m.kept)
  return (m.shaped, most, h)

end Solfege.Answers.Letters
