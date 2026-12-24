import Solfege.Skyline
/-!
# 描く図形の組み立て (`Scene`)

何をどれだけ描くかは UI が決める。仕上げた表は C の `slf_gfx_draw` に渡り、そのまま描画命令になる。示すのは、どんな図形をどんな順に
描こうとしても

* 図形の数・描画命令の数・塗る量は上限まで (塗る量は、面 1 枚ぶんまで行き過ぎる)
* 配列の外に触らない (`none` にならない)
* 描画命令が使う図形の範囲は、送った図形の中。切り抜く矩形は、画面の中の、空でない矩形

座標は 1/4 px を 1 とする整数で表す。実装は 32 ビットの小数なので、塗る量は丸めの分だけずれる (結論には効かない)。
-/
namespace Solfege.Scene

/-- `Scene.Lookback` -/
abbrev lookback : Nat := 16
/-- `Scene.CellH` -/
abbrev cellH : Nat := 8
/-- `Scene.MinSurface` -/
def minSurface : Nat := 1048576

structure Limits where
  shapes : Nat
  draws  : Nat
  cover  : Nat

/-- 整数の矩形 (px) -/
structure Clip where
  x0 : Int
  y0 : Int
  x1 : Int
  y1 : Int
deriving DecidableEq

/-- 左上と右下 (1/4 px) -/
structure Rect where
  x0 : Int
  y0 : Int
  x1 : Int
  y1 : Int

structure Shape where
  owner : Nat
  rect  : Rect
  /-- 色など、置き場所に関わらないもの -/
  rest  : UInt64

structure Batch where
  kind    : Nat
  texture : Int
  count   : Nat
  clip    : Clip

structure State where
  lim      : Limits
  width    : Nat
  height   : Nat
  shapes   : Array Shape
  batches  : Array Batch
  grid     : Array UInt64
  gridRows : Nat
  clip     : Clip
  stack    : List Clip
  /-- 塗った量 (1/16 px²) -/
  covered  : Nat
  room     : Nat
  cut      : Bool

def State.new (lim : Limits) : State where
  lim := lim
  width := 1
  height := 1
  shapes := #[]
  batches := #[]
  grid := #[]
  gridRows := 1
  clip := ⟨0, 0, 1, 1⟩
  stack := []
  covered := 0
  room := 0
  cut := false

namespace State

def begin (s : State) (w h : Nat) : State :=
  let w := max 1 w
  let h := max 1 h
  let rows := (h + cellH - 1) / cellH
  { s with
    width := w, height := h, shapes := #[], batches := #[], stack := [], clip := ⟨0, 0, w, h⟩, gridRows := rows
    grid := if s.grid.size < lookback * rows then Array.replicate (lookback * rows) 0 else s.grid
    covered := 0, room := s.lim.cover * max (w * h) minSurface * 16, cut := false }

/-- `math.round`: いちばん近い整数。ちょうど間なら上。 -/
def rounded (x : Int) : Int := (x + 2) / 4

def pushClip (s : State) (r : Rect) : State :=
  { s with
    stack := s.clip :: s.stack
    clip := ⟨max s.clip.x0 (rounded r.x0), max s.clip.y0 (rounded r.y0), min s.clip.x1 (rounded r.x1), min s.clip.y1 (rounded r.y1)⟩ }

def popClip (s : State) : Option State :=
  match s.stack with
  | [] => none
  | c :: rest => some { s with stack := rest, clip := c }

def visible (s : State) (r : Rect) : Bool :=
  s.clip.x0 < s.clip.x1 && s.clip.y0 < s.clip.y1 &&
    r.x1 > 4 * s.clip.x0 && r.y1 > 4 * s.clip.y0 && r.x0 < 4 * s.clip.x1 && r.y0 < 4 * s.clip.y1

/-- 横のマスの番号。実装と同じ小数の計算をする。証明に使うのは、63 までに収めることだけ。 -/
def column (s : State) (x : Int) : Nat :=
  min 63 (max 0 (Float32.ofInt x / (Float32.ofNat s.width / 64)).toInt32.toInt).toNat

/-- `open` が、バッチを探すのに使うもの。 -/
structure Query where
  kind    : Nat
  texture : Int
  /-- 画素の途中にかかる縁まで含めた範囲 -/
  box     : Clip
  inside  : Bool
  mask    : UInt64
  /-- 縦のマスの、始まりと数 -/
  row     : Nat
  rows    : Nat

def query (s : State) (kind : Nat) (texture : Int) (r : Rect) : Query :=
  let b : Clip := ⟨r.x0 / 4, r.y0 / 4, -(-r.x1 / 4), -(-r.y1 / 4)⟩
  let c := s.clip
  let gx0 := s.column (max b.x0 c.x0)
  let gx1 := s.column (min b.x1 c.x1 - 1)
  let gy0 := min (s.gridRows - 1) (max b.y0 c.y0 / cellH).toNat
  let gy1 := min (s.gridRows - 1) (max gy0 ((min b.y1 c.y1 - 1) / cellH).toNat)
  { kind, texture, box := b
    inside := b.x0 ≥ c.x0 && b.y0 ≥ c.y0 && b.x1 ≤ c.x1 && b.y1 ≤ c.y1
    mask := (0xffffffffffffffff >>> UInt64.ofNat (63 - (gx1 - gx0))) <<< UInt64.ofNat gx0
    row := gy0, rows := gy1 + 1 - gy0 }

/-- 図形をこのバッチに入れてよいか。 -/
def joins (s : State) (b : Batch) (q : Query) : Bool :=
  b.kind == q.kind && (b.texture == q.texture || (q.kind == 0 && (q.texture < 0 || b.texture < 0))) &&
    (if q.inside then b.clip.x0 ≤ q.box.x0 && b.clip.y0 ≤ q.box.y0 && b.clip.x1 ≥ q.box.x1 && b.clip.y1 ≥ q.box.y1
     else decide (b.clip = s.clip))

/-- バッチ b の、重なりの表の始まり。 -/
def gridOf (s : State) (b : Nat) : Nat := b % lookback * s.gridRows

/-- 表の i から k 個のどこかに、mask と重なるものがあるか。 -/
def touches (grid : Array UInt64) (mask : UInt64) : Nat → Nat → Option Bool
  | 0, _ => some false
  | k + 1, i => do
    let w ← grid[i]?
    if w &&& mask != 0 then some true else touches grid mask k (i + 1)

/-- 表の i から k 個を書き換える。 -/
def stamp (f : UInt64 → UInt64) : Nat → Nat → Array UInt64 → Option (Array UInt64)
  | 0, _, grid => some grid
  | k + 1, i, grid => if h : i < grid.size then stamp f k (i + 1) (grid.set i (f grid[i])) else none

/-- 新しいほうから順に、入れてよいバッチを探す。b は、次に見るバッチの番号 + 1。 -/
def seek (s : State) (q : Query) : Nat → Nat → Option (Option Nat)
  | 0, _ => some none
  | _ + 1, 0 => some none
  | left + 1, b + 1 => do
    let x ← s.batches[b]?
    if s.joins x q then some (some b)
    else
      let t ← touches s.grid q.mask q.rows (s.gridOf b + q.row)
      if t then some none else s.seek q left b

def full (s : State) : Bool := s.shapes.size ≥ s.lim.shapes || s.covered > s.room

def newBatch (s : State) (q : Query) : Option State := do
  let grid ← stamp (fun _ => 0) s.gridRows (s.gridOf s.batches.size) s.grid
  some { s with
    grid := grid
    batches := s.batches.push ⟨q.kind, q.texture, 0, if q.inside then ⟨0, 0, s.width, s.height⟩ else s.clip⟩ }

/-- 画像を使わない図形だけだったバッチに、画像を足す。 -/
def lend (s : State) (b : Nat) (texture : Int) : Option State :=
  if h : b < s.batches.size then
    let x := s.batches[b]
    some { s with batches := s.batches.set b (if x.texture < 0 then { x with texture := texture } else x) }
  else none

/-- `open`。戻り値の番号は、もう描き足せなければ `none`。 -/
def openBatch (s : State) (kind : Nat) (texture : Int) (r : Rect) : Option (Option Nat × State) := do
  let q := s.query kind texture r
  let found ← s.seek q lookback s.batches.size
  match found with
  | some b =>
    let t ← s.lend b texture
    let grid ← stamp (· ||| q.mask) q.rows (t.gridOf b + q.row) t.grid
    some (some b, { t with grid := grid })
  | none =>
    if s.batches.size ≥ s.lim.draws || s.full then some (none, { s with cut := true })
    else do
      let t ← s.newBatch q
      let grid ← stamp (· ||| q.mask) q.rows (t.gridOf s.batches.size + q.row) t.grid
      some (some s.batches.size, { t with grid := grid })

/-- 見える部分の広さ (1/16 px²) -/
def area (c : Clip) (r : Rect) : Nat :=
  (min r.x1 (4 * c.x1) - max r.x0 (4 * c.x0)).toNat * (min r.y1 (4 * c.y1) - max r.y0 (4 * c.y0)).toNat

def put (s : State) (b : Option Nat) (r : Rect) (rest : UInt64) : Option State :=
  match b with
  | none => some { s with cut := true }
  | some b =>
    if s.full then some { s with cut := true }
    else if h : b < s.batches.size then
      let x := s.batches[b]
      some { s with
        covered := s.covered + area s.clip r
        shapes := s.shapes.push ⟨b, r, rest⟩
        batches := s.batches.set b { x with count := x.count + 1 } }
    else none

def puts (s : State) (b : Option Nat) : List (Rect × UInt64) → Option State
  | [] => some s
  | p :: rest => do
    let t ← s.put b p.1 p.2
    t.puts b rest

/-! ### 仕上げ -/

/-- C に渡す表の 1 行 -/
structure Row where
  kind    : Nat
  texture : Int
  first   : Nat
  count   : Nat
  x       : Int
  y       : Int
  w       : Int
  h       : Int

def table : Nat → List Batch → List Row
  | _, [] => []
  | first, b :: rest =>
    ⟨b.kind, b.texture, first, b.count, b.clip.x0, b.clip.y0, b.clip.x1 - b.clip.x0, b.clip.y1 - b.clip.y0⟩ :: table (first + b.count) rest

/-- 図形を、バッチごとの場所に写す。`starts` は、バッチごとの次に書く番号。 -/
def scatter : List Shape → Array Nat → Array (Option Shape) → Option (Array (Option Shape))
  | [], _, out => some out
  | p :: rest, starts, out =>
    if h : p.owner < starts.size then
      if h' : starts[p.owner] < out.size then scatter rest (starts.set p.owner (starts[p.owner] + 1)) (out.set starts[p.owner] (some p))
      else none
    else none

def finish (s : State) : Option (List Row × Array (Option Shape)) := do
  let rows := table 0 s.batches.toList
  let out ← scatter s.shapes.toList (rows.map Row.first).toArray (Array.replicate s.shapes.size none)
  some (rows, out)

end State
end Solfege.Scene
