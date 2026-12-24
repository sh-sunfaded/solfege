import Solfege.Skyline
import Solfege.Cache
/-!
# 字形の絵の置き場 (`GlyphStore`)

どの字をどの大きさで描くかは UI が決める。描いた絵は C の関数が板に写し、書く場所を確かめない。示すのは、どんな字をどんな順に
頼まれても

* 絵を写すのは、ある板の中だけ。配列の外も見ない (`none` にならない)
* 1 回の描画で用意する絵の量は、上限と絵 1 つぶんまで。絵の数は 1024 個まで
* 別のスレッドに頼んである絵は 1024 個まで
* 板は 16 枚まで

絵の大きさ (`Image`) や、頼めたかどうかは、フォントを扱う側 (FreeType) の答えで、何が来てもよいものとする。ただし絵の大きさは、
その側が言ったとおりだとする。`none` は、あってはならないことが起きたことを表す。
-/
namespace Solfege.Glyphs
open Solfege

/-- `GlyphPages.Size` -/
abbrev side : Nat := 1024
/-- `GlyphPages.Max` -/
abbrev maxPages : Nat := 16
/-- `FontEngine.Slots` -/
abbrev slots : Nat := 257
/-- 字形の番号は 16 ビット。 -/
abbrev maxGlyphs : Nat := 65536
abbrev maxArrivals : Nat := 64
def maxInFlight : Nat := 1024
/-- `MaxCells` = 2 の cellBits 乗 -/
abbrev cellBits : Nat := 18
abbrev imageWork : Nat := 1024
def maxWork : Nat := 1024 * 1024
abbrev wipeWork : Nat := 4096

inductive Cell where
  /-- 板に置いた絵: 板, x, y, 幅, 高さ, 距離の絵か -/
  | pic (page x y w h : Nat) (sdf : Bool)
  /-- 絵のない字 -/
  | blank
  /-- 置けなかった字 (`Cell.none`) -/
  | absent
  | unknown
  | pending
  | poor
deriving DecidableEq, Repr

/-- 板 p に絵があるか。幅が 0 の絵は、どこにもない。 -/
def Cell.onPage (p : Nat) : Cell → Bool
  | .pic q _ _ w _ _ => 0 < w && q == p
  | _ => false

/-! ### 番号で引く表 (`GlyphTable`) -/

abbrev Rows := Array (Array Cell)

def look (r : Rows) (font glyph : Nat) : Option Cell := do
  let row ← r[font]?
  some (row[glyph]?.getD .unknown)

/-- 広げた後の大きさ。 -/
def grown (glyph : Nat) : Nat := if glyph = 0 then 256 else max 256 (2 ^ (Nat.log2 glyph + 1))

def widen (row : Array Cell) (glyph : Nat) : Array Cell :=
  if row.size ≤ glyph then row ++ Array.replicate (grown glyph - row.size) .unknown else row

def write (r : Rows) (font glyph : Nat) (c : Cell) : Option Rows := do
  let row ← r[font]?
  let row := widen row glyph
  if h : font < r.size ∧ glyph < row.size then some (r.set font (row.set glyph c h.2) h.1) else none

def forget (r : Rows) (page : Nat) : Rows := r.map fun row => row.map fun c => if c.onPage page then .unknown else c

def capacity (r : Rows) : Nat := (r.toList.map Array.size).sum

/-! ### 置き場 -/

structure Store where
  coverage : Cache Cell
  distance : Rows
  packers  : Array (List Skyline.Seg)
  used     : Array Nat
  /-- 板の数 (`GlyphPages.count`) -/
  pages    : Nat
  paint    : Nat
  work     : Nat
  evictions : Nat
  arrivals : Nat
  inFlight : Nat
  missing  : Nat
  waiting  : Bool
  behind   : Bool
  /-- 今の描画で描いた、濃さの絵の数。以下は証明のためだけの記録で、実装にはない。 -/
  drawn    : Nat
  /-- 頼んである (`pending` の) 字 -/
  wanted   : List (Nat × Nat)
  /-- 別のスレッドがまだ持っている仕事の数 -/
  jobs     : Nat
  /-- `clear` の回数 -/
  clears   : Nat

def Store.new : Store where
  coverage := Cache.blank 8
  distance := Array.replicate slots #[]
  packers  := Array.replicate maxPages Skyline.empty
  used     := Array.replicate maxPages 0
  pages    := 0
  paint    := 0
  work     := 0
  evictions := 0
  arrivals := 0
  inFlight := 0
  missing  := 0
  waiting  := false
  behind   := false
  drawn    := 0
  wanted   := []
  jobs     := 0
  clears   := 0

/-- 絵の大きさ -/
structure Image where
  w : Nat
  h : Nat

namespace Store

def begin (t : Store) : Store := { t with paint := t.paint + 1, missing := 0, work := 0, behind := false, drawn := 0 }

/-- 板 p を今の描画で使う。 -/
def mark (t : Store) (p : Nat) : Option Store :=
  if h : p < t.used.size then some { t with used := t.used.set p t.paint } else none

def touch (t : Store) (c : Cell) : Option Store :=
  match c with
  | .pic p _ _ w _ _ => if 0 < w then t.mark p else some t
  | _ => some t

/-- いちばん長く使っていない板。 -/
def oldest (used : Array Nat) : Nat → Nat → Option Nat
  | 0, best => some best
  | k + 1, best => do
    let i := used.size - (k + 1)
    let a ← used[i]?
    let b ← used[best]?
    oldest used k (if a < b then i else best)

/-- 空の板を用意する (`freePage`)。用意できなければ、番号は `none`。 -/
def freePage (t : Store) : Option (Option Nat × Store) :=
  if t.pages < maxPages then some (some t.pages, { t with pages := t.pages + 1 })
  else do
    let p ← oldest t.used (t.used.size - 1) 0
    let last ← t.used[p]?
    if last ≥ t.paint then some (none, t)
    else if h : p < t.packers.size then
      let coverage ← t.coverage.retain fun c => !c.onPage p
      let distance := forget t.distance p
      some (some p, { t with
        packers := t.packers.set p Skyline.empty, coverage := coverage, distance := distance,
        work := t.work + wipeWork + (2 ^ coverage.shift + capacity distance) / 4, evictions := t.evictions + 1 })
    else none

/-- 板 p に w × h を置いてみる。置けたら左上の角。 -/
def placeOn (t : Store) (p w h : Nat) (charge : Bool) : Option (Option (Nat × Nat) × Store) := do
  let s ← t.packers[p]?
  let r := Skyline.place (side - 1) s w h
  if h : p < t.packers.size then
    some (r.1, { t with packers := t.packers.set p r.2.1, work := if charge then t.work + r.2.2 / 16 else t.work })
  else none

/-- ある板を順に試す。置けたら、板と左上の角。 -/
def seek (t : Store) (w h : Nat) : Nat → Nat → Option (Option (Nat × Nat × Nat) × Store)
  | 0, _ => some (none, t)
  | k + 1, p => do
    let r ← t.placeOn p w h true
    match r.1 with
    | some (x, y) => some (some (p, x, y), r.2)
    | none => seek r.2 w h k (p + 1)

/-- 置く場所を決める。 -/
def room (t : Store) (w h : Nat) : Option (Option (Nat × Nat × Nat) × Store) :=
  if w < side ∧ h < side then do
    let r ← t.seek w h t.pages 0
    match r.1 with
    | some at' => some (some at', r.2)
    | none =>
      let f ← r.2.freePage
      match f.1 with
      | none => some (none, f.2)
      | some p =>
        let q ← f.2.placeOn p w h false
        some (q.1.map fun (x, y) => (p, x, y), q.2)
  else some (none, t)

/-- C の `slf_text_copy` が書く、いちばん後ろの場所の次。 -/
def copyEnd (x y : Nat) (i : Image) : Nat := y * side + x + (i.h - 1) * side + i.w

/-- 絵を板に写す (`put`)。写す先が板の外なら `none`。 -/
def put (t : Store) (i : Image) (sdf : Bool) : Option (Cell × Store) := do
  let r ← t.room (i.w + 1) (i.h + 1)
  match r.1 with
  | none => some (.absent, r.2)
  | some (p, x, y) =>
    if p < r.2.pages ∧ copyEnd (x + 1) (y + 1) i ≤ side * side then do
      let c := .pic p (x + 1) (y + 1) i.w i.h sdf
      let t ← r.2.touch c
      some (c, t)
    else none

/-- 描きたい字。`s` は大きさ (1/64 px)、`small` は濃さの絵だけで描く大きさか。 -/
structure Ask where
  font  : Nat
  glyph : Nat
  s     : Nat
  small : Bool
  phase : Nat

def Ask.key (a : Ask) : UInt64 := UInt64.ofNat (((a.s * 4 + a.phase) * 512 + a.font) * 2 ^ 32 + a.glyph)

/-- 覚えた絵を足す。 -/
def remember (t : Store) (a : Ask) (c : Cell) : Option (Cell × Store) := do
  let coverage ← t.coverage.put cellBits a.key c
  some (c, { t with coverage := coverage })

/-- 絵を 1 つ描いた手間を足す。 -/
def charge (t : Store) (i : Image) : Store :=
  { t with work := t.work + imageWork + i.w * i.h / 64, drawn := t.drawn + 1 }

/-- 濃さの絵 (`flat`)。`i` は、描いてみたときの大きさ。 -/
def flat (t : Store) (a : Ask) (i : Image) (hinted : Bool) : Option (Cell × Store) := do
  let c ← t.coverage.get a.key
  match c with
  | some c =>
    let t ← t.touch c
    some (c, t)
  | none =>
    if t.work ≥ maxWork then some (.absent, { t with waiting := true, behind := true })
    else if i.w = 0 ∨ i.h = 0 then (t.charge i).remember a .blank
    else do
      let r ← (t.charge i).put i false
      if r.1 = .absent then some (.absent, if hinted then { r.2 with missing := r.2.missing + 1 } else r.2)
      else r.2.remember a r.1

/-- まだ知らない字なら、距離の絵を頼む。`accept` は、頼めたか。 -/
def request (t : Store) (a : Ask) (d c : Cell) (accept : Bool) : Option Store :=
  if d = .unknown then
    if c = .blank then (write t.distance a.font a.glyph c).map fun rows => { t with distance := rows }
    else if t.inFlight < maxInFlight ∧ accept then
      (write t.distance a.font a.glyph .pending).map fun rows =>
        { t with distance := rows, inFlight := t.inFlight + 1, wanted := (a.font, a.glyph) :: t.wanted, jobs := t.jobs + 1 }
    else some t
  else some t

/-- 代用品を返すときの始末。 -/
def order (t : Store) (a : Ask) (d c : Cell) (accept : Bool) : Option Store :=
  (t.request a d c accept).map fun t =>
    let waiting := decide (c ≠ .blank ∧ d ≠ .poor)
    { t with waiting := waiting, missing := if c = .absent ∧ !waiting then t.missing + 1 else t.missing }

/-- `cell` の、`waiting` を下ろした後。 -/
def find (t : Store) (a : Ask) (i : Image) (accept : Bool) : Option (Cell × Store) :=
  if a.small then t.flat a i true
  else do
    let d ← look t.distance a.font a.glyph
    match d with
    | .pic _ _ _ _ _ true => do
      let t ← t.touch d
      some (d, t)
    | .blank => some (d, t)
    | _ => do
      let r ← t.flat a i false
      if r.2.waiting then some r
      else do
        let t ← r.2.order a d r.1 accept
        some (r.1, t)

def cell (t : Store) (a : Ask) (i : Image) (accept : Bool) : Option (Cell × Store) :=
  ({ t with waiting := false } : Store).find a i accept

/-- 別のスレッドから届いた距離の絵。 -/
structure Arrival where
  font   : Nat
  glyph  : Nat
  usable : Bool
  image  : Image

/-- 大きく描くと 1 枚の板に収まらない字か。 -/
def tooLarge (i : Image) : Bool := max i.w i.h ≥ 100

/-- 頼んである字を 1 つ減らす。 -/
def settle (t : Store) (r : Arrival) : Store :=
  { t with jobs := t.jobs - 1, inFlight := t.inFlight - 1, wanted := t.wanted.erase (r.font, r.glyph) }

/-- 字の、距離の絵を書き直す。 -/
def assign (t : Store) (font glyph : Nat) (c : Cell) : Option Store :=
  (write t.distance font glyph c).map fun rows => { t with distance := rows }

/-- 届いた絵を 1 つ片付ける。 -/
def receive (t : Store) (r : Arrival) : Option Store := do
  let d ← look t.distance r.font r.glyph
  if d ≠ .pending then some { t with jobs := t.jobs - 1 }
  else if !r.usable && !tooLarge r.image then (t.settle r).assign r.font r.glyph .poor
  else do
    let q ← (t.settle r).put r.image true
    q.2.assign r.font r.glyph (if q.1 = .absent then .unknown else q.1)

/-- `collect` のループ。`left` は、あと何個受け取れるか。 -/
def gather (t : Store) : Nat → List Arrival → Option Store
  | 0, _ => some t
  | _, [] => some t
  | left + 1, r :: rest => if t.work < maxWork then (t.receive r).bind fun t => gather t left rest else some t

/-- `collect`。戻り値は、描き直すと画面がよくなるか。 -/
def collect (t : Store) (ready : List Arrival) : Option (Bool × Store) := do
  let t := { t with work := 0, drawn := 0 }
  let r ← t.gather maxArrivals ready
  let better := decide (ready ≠ []) || t.behind
  some (better, if better then { r with arrivals := r.arrivals + 1 } else r)

/-- フォントが変わったので、すべて捨てる。 -/
def clear (t : Store) : Store :=
  { t with
    coverage := Cache.blank 8, distance := Array.replicate slots #[]
    packers := t.packers.mapIdx fun i s => if i < t.pages then Skyline.empty else s
    inFlight := 0, evictions := t.evictions + 1, wanted := [], clears := t.clears + 1 }

end Store
end Solfege.Glyphs
