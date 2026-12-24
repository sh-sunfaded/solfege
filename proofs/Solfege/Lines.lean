/-!
# 行分け (`Typesetter`)

文字列は UI が決める。字形に直したもの (`Shaped`) を行に分けて、字形ごとの位置を決める。示すのは、どんな文字列・大きさ・幅でも

* 配列の外に触らない (`none` にならない)
* 見る字形の数 (のべ) は、字形の数に比例する。行の終わりまで入らずに後戻りしても、2 乗にはならない
* できた行は、どれも字形の配列の中を指す。行の数は `maxLines` まで

長さの計算は、どんな答えを返してもよいとする。32 ビットの小数の丸め・非数・無限大を、まとめて含む。
行の表の広げ方 (いっぱいになったら倍にしてから書く) は写していない。
-/
namespace Solfege.Lines

/-- 長さの計算。実装は 32 ビットの小数。 -/
class Length (F : Type) where
  zero  : F
  inf   : F
  add   : F → F → F
  sub   : F → F → F
  mul   : F → F → F
  half  : F → F
  max   : F → F → F
  /-- `a > b` -/
  gt    : F → F → Bool
  /-- `Typesetter.Slack` -/
  slack : F
  ofInt : Int32 → F
  toInt : F → Int32
  /-- `== 0f` -/
  isZero : F → Bool

export Length (zero inf add sub mul half gt slack ofInt toInt isZero)

section
variable {F : Type} [Length F]

/-- `rounded`: 四捨五入 -/
def rounded (v : F) : Int32 :=
  let t := add v (half (ofInt 1))
  let i := toInt t
  if gt (ofInt i) t then i - 1 else i

/-- `a > limit + Slack` -/
def over (a limit : F) : Bool := gt a (add limit slack)
end

/-- `Shaped.Start`: 文字のまとまりの先頭 -/
def isStart (c : UInt32) : Bool := c &&& 0x20000000 != 0
/-- `Shaped.Break`: この前で行を分けてよい -/
def isBreak (c : UInt32) : Bool := c &&& 0x40000000 != 0
/-- `Shaped.Space` -/
def isSpace (c : UInt32) : Bool := c &&& 0x80000000 != 0

/-- 字形に直した文字列 -/
structure Shaped (F : Type) where
  codes    : Array UInt32
  advances : Array F
  /-- 字形ごとの (横, 縦) のずれ。1 つもずれていなければ空。 -/
  shifts   : Array F
  /-- 段落ごとの、終わりの字形の番号 -/
  ends     : Array Nat

structure Style (F : Type) where
  size       : F
  lineHeight : F
  wrap       : Bool
  /-- 0 は制限なし -/
  maxLines   : Nat
  ellipsis   : Bool
  spacing    : F

structure Metrics (F : Type) where
  ascent  : F
  descent : F
  gap     : F

/-- 1 行。`Shaped` の中での字形の範囲 (末尾の空白は除く)・幅・「…」を付けるか。 -/
structure Line (F : Type) where
  first  : Nat
  stop   : Nat
  width  : F
  dotted : Bool := false

/-- 組んでいる途中の結果 -/
structure Out (F : Type) where
  lines  : Array (Line F) := #[]
  /-- 幅のせいで行を分けたか、切り詰めたか -/
  broken : Bool := false
  /-- 見た字形の数 (のべ) -/
  work   : Nat := 0

/-! ## ループ -/

/-- ループの 1 回ぶんの結果 -/
inductive Step (σ ρ : Type) where
  | go   (s : σ)
  | done (r : ρ)

/-- `while`。fuel 回で終わらなければ `none`。 -/
def loop (step : σ → Option (Step σ ρ)) : Nat → σ → Option ρ
  | 0, _ => none
  | fuel + 1, s => match step s with
    | none => none
    | some (.done r) => some r
    | some (.go t) => loop step fuel t

section
variable {F : Type} [Length F]

/-- `next` のループ: j から先の、まとまりの先頭。なければ stop。 -/
def skip (codes : Array UInt32) (stop j : Nat) : Option Nat :=
  if j < stop then do
    let c ← codes[j]?
    if isStart c then some j else skip codes stop (j + 1)
  else some j
termination_by stop - j

/-- `advance` -/
def advance (advances : Array F) (stop g : Nat) (w : F) : Option F :=
  if g < stop then do
    let a ← advances[g]?
    advance advances stop (g + 1) (add w a)
  else some w
termination_by stop - g

/-! ## 段落を行に分ける -/

/-- `paragraph` の途中の値 -/
structure Walk (F : Type) where
  /-- 行の先頭 -/
  start : Nat
  i     : Nat
  /-- 次の字の位置 -/
  pen   : F
  /-- 末尾の空白と字間を除いた幅と、その終わり -/
  ink   : F
  stop  : Nat
  /-- 行を分けてよい、いちばん後ろの位置。0 はない (実装では -1)。 -/
  br    : Nat := 0
  brInk : F
  brEnd : Nat

/-- `add` -/
def Out.push (o : Out F) (a b : Nat) (w : F) : Out F := { o with lines := o.lines.push { first := a, stop := b, width := Length.max zero w } }

/-- 分けてよい所を覚える。 -/
def Walk.mark (w : Walk F) (c : UInt32) : Walk F :=
  if isBreak c ∧ w.i > w.start then { w with br := w.i, brInk := w.ink, brEnd := w.stop } else w

/-- 幅に入らなかったので、行を切る。i は次に見る所。 -/
def Walk.cut (w : Walk F) (o : Out F) : Walk F × Out F :=
  let o := { o with broken := true }
  if w.br > w.start then ({ w with start := w.br, i := w.br, pen := zero, ink := zero, stop := w.br, br := 0 }, o.push w.start w.brEnd w.brInk)
  else ({ w with start := w.i, pen := zero, ink := zero, stop := w.i, br := 0 }, o.push w.start w.stop w.ink)

/-- 次のまとまりへ進む。pen は、このまとまりの右端。 -/
def Walk.on (w : Walk F) (c : UInt32) (j : Nat) (pen spacing : F) : Walk F :=
  if isSpace c then { w with i := j, pen := add pen spacing } else { w with i := j, pen := add pen spacing, ink := pen, stop := j }

/-- `paragraph` のループの 1 回ぶん。結果は、行と、最後まで入ったか。 -/
def walkStep (s : Shaped F) (style : Style F) (limit : F) (most stop : Nat) : Walk F × Out F → Option (Step (Walk F × Out F) (Out F × Bool)) := fun (w, o) =>
  if w.i < stop then do
    let c ← s.codes[w.i]?
    let j ← skip s.codes stop (w.i + 1)
    let a ← advance s.advances j w.i zero
    let o := { o with work := o.work + (j - w.i) }
    let w := w.mark c
    let pen := add w.pen (mul a style.size)
    if !isSpace c ∧ w.i > w.start ∧ over pen limit then
      let r := w.cut o
      if r.2.lines.size < most then some (.go r) else some (.done (r.2, false))
    else some (.go (w.on c j pen style.spacing, o))
  else some (.done (o.push w.start w.stop w.ink, true))

/-- 段落 [first, stop) を行に分ける。 -/
def paragraph (s : Shaped F) (style : Style F) (limit : F) (most first stop : Nat) (o : Out F) : Option (Out F × Bool) :=
  loop (walkStep s style limit most stop) (5 * (stop - first) + 1)
    ({ start := first, i := first, pen := zero, ink := zero, stop := first, brInk := zero, brEnd := first }, o)

/-- 段落を順に。結果の 2 つめは、行数の上限で入りきらなかったか。 -/
def paragraphs (s : Shaped F) (style : Style F) (limit : F) (most : Nat) : List Nat → Nat → Out F → Option (Out F × Bool)
  | [], _, o => some (o, false)
  | e :: ends, first, o =>
    if o.lines.size = most then some (o, true)
    else do
      let r ← paragraph s style limit most first e o
      if r.2 then paragraphs s style limit most ends e r.1 else some (r.1, true)

/-! ## 「…」を付けて切り詰める -/

/-- `trim` の途中の値 -/
structure Trim (F : Type) where
  i    : Nat
  pen  : F
  ink  : F
  last : Nat
  work : Nat

def trimStep (s : Shaped F) (style : Style F) (limit tail : F) (stop : Nat) (t : Trim F) : Option (Step (Trim F) (Trim F × Bool)) :=
  if t.i < stop then do
    let j ← skip s.codes stop (t.i + 1)
    let a ← advance s.advances j t.i zero
    let pen := add t.pen (mul a style.size)
    let t := { t with work := t.work + (j - t.i) }
    let c ← s.codes[t.i]?
    if isSpace c then some (.go { t with i := j, pen := add pen style.spacing })
    else if over (add (add pen style.spacing) tail) limit then some (.done (t, true))
    else some (.go { t with i := j, pen := add pen style.spacing, ink := pen, last := j })
  else some (.done (t, false))

/-- 行 l を、後ろに「…」を付けて limit に収まるところまで削る。 -/
def trim (s dots : Shaped F) (style : Style F) (limit : F) (l : Nat) (o : Out F) : Option (Out F) :=
  if h : l < o.lines.size then do
    let line := o.lines[l]
    let d ← advance dots.advances dots.codes.size 0 zero
    let tail := mul d style.size
    let r ← loop (trimStep s style limit tail line.stop) (line.stop - line.first + 1) ⟨line.first, zero, zero, line.first, 0⟩
    let width := if r.1.last > line.first then add (add r.1.ink style.spacing) tail else tail
    some { lines := o.lines.set l { first := line.first, stop := r.1.last, width, dotted := true }, broken := o.broken || r.2,
           work := o.work + r.1.work + dots.codes.size }
  else none

/-- 折り返さないとき、はみ出す行をどれも切り詰める。 -/
def trimAll (s dots : Shaped F) (style : Style F) (limit : F) : Nat → Nat → Out F → Option (Out F)
  | 0, _, o => some o
  | n + 1, l, o => do
    let line ← o.lines[l]?
    if over line.width limit then do
      let o ← trim s dots style limit l o
      trimAll s dots style limit n (l + 1) o
    else trimAll s dots style limit n (l + 1) o

/-! ## 字形の位置を決める -/

def put (a : Array α) (i : Nat) (v : α) : Option (Array α) := if h : i < a.size then some (a.set i v h) else none

/-- 仕上げの途中の値 -/
structure Sheet (F : Type) where
  codes : Array UInt32
  xs    : Array F
  rises : Array Int32
  i     : Nat
  pen   : F
  work  : Nat

/-- `Shaped.dx` と `Shaped.dy`。k は 0 か 1。 -/
def shift (t : Shaped F) (g k : Nat) : Option F := if t.shifts.size = 0 then some zero else t.shifts[g * 2 + k]?

/-- 字形の番号を書く。`shared` なら、字形の並びは `Shaped` と同じ配列なので書かない。 -/
def putCode (shared : Bool) (codes : Array UInt32) (i : Nat) (c : UInt32) : Option (Array UInt32) :=
  if shared then some codes else put codes i c

/-- 縦のずれを書く。1 つもずれていなければ、配列は空。 -/
def putRise (t : Shaped F) (style : Style F) (g : Nat) (rises : Array Int32) (i : Nat) : Option (Array Int32) :=
  if rises.size = 0 then some rises else do
    let dy ← shift t g 1
    put rises i (rounded (mul dy style.size))

/-- `append`: t の字形 g から stop の手前までを並べる。 -/
def append (t : Shaped F) (style : Style F) (shared : Bool) (first stop g : Nat) (h : Sheet F) : Option (Sheet F) :=
  if g < stop then do
    let c ← t.codes[g]?
    let x := if g > first ∧ isStart c then add h.pen style.spacing else h.pen
    let codes ← putCode shared h.codes h.i c
    let dx ← shift t g 0
    let xs ← put h.xs h.i (add x (mul dx style.size))
    let rises ← putRise t style g h.rises h.i
    let a ← t.advances[g]?
    append t style shared first stop (g + 1) ⟨codes, xs, rises, h.i + 1, add x (mul a style.size), h.work + 1⟩
  else some h
termination_by stop - g

/-- 仕上がった行。first と stop は `Block` の中での字形の位置。 -/
structure Placed (F : Type) where
  first : Nat
  stop  : Nat
  width : F
  /-- 上端からベースラインまで -/
  base  : Int32

/-- 行の後ろに「…」を並べる。first は行の先頭。 -/
def appendDots (dots : Shaped F) (style : Style F) (shared : Bool) (line : Line F) (first : Nat) (h : Sheet F) : Option (Sheet F) :=
  if line.dotted then append dots style shared 0 dots.codes.size 0 (if h.i > first then { h with pen := add h.pen style.spacing } else h) else some h

/-- `place` の、1 行ぶん -/
def placeLine (s dots : Shaped F) (style : Style F) (shared : Bool) (base : Nat → Int32) (l : Nat) (line : Line F) (h : Sheet F) :
    Option (Placed F × Sheet F) := do
  let first := if shared then line.first else h.i
  let h ← append s style shared line.first line.stop line.first { h with i := first, pen := zero }
  let h ← appendDots dots style shared line first h
  some (⟨first, h.i, line.width, base l⟩, h)

def placeAll (s dots : Shaped F) (style : Style F) (shared : Bool) (base : Nat → Int32) :
    List (Line F) → Nat → Array (Placed F) → Sheet F → Option (Array (Placed F) × Sheet F)
  | [], _, out, h => some (out, h)
  | line :: rest, l, out, h => do
    let r ← placeLine s dots style shared base l line h
    placeAll s dots style shared base rest (l + 1) (out.push r.1) r.2

/-- ある幅に組んだ文字列 (`TextBlock`) -/
structure Block (F : Type) where
  lines  : Array (Placed F)
  codes  : Array UInt32
  xs     : Array F
  rises  : Array Int32
  width  : F
  height : F
  widest : F
  work   : Nat

/-- 「…」を付ける行の数 -/
def dottedCount (lines : List (Line F)) : Nat := lines.countP Line.dotted

def place (s dots : Shaped F) (style : Style F) (m : Metrics F) (limit need : F) (o : Out F) : Option (Block F) := do
  let ascent := rounded (mul m.ascent style.size)
  let descent := rounded (mul m.descent style.size)
  let height := if gt style.lineHeight zero then style.lineHeight else ofInt (ascent + descent + rounded (mul m.gap style.size))
  let extra := dottedCount o.lines.toList * dots.codes.size
  let shared := extra == 0
  let size := if shared then s.codes.size else s.codes.size + extra
  let codes := if shared then s.codes else Array.replicate size 0
  let rises := if s.shifts.size + dots.shifts.size = 0 then #[] else Array.replicate size 0
  let base := fun l => rounded (add (mul (ofInt (.ofNat l)) height) (half (sub (sub height (ofInt ascent)) (ofInt descent)))) + ascent
  let r ← placeAll s dots style shared base o.lines.toList 0 #[] ⟨codes, Array.replicate size zero, rises, 0, zero, 0⟩
  some {
    lines := r.1, codes := r.2.codes, xs := r.2.xs, rises := r.2.rises
    width := o.lines.foldl (fun w l => Length.max w l.width) need
    height := mul (ofInt (.ofNat o.lines.size)) height
    widest := if o.broken then limit else inf
    work := o.work + r.2.work + o.lines.size }

/-! ## 全体 -/

/-- `Int.MaxValue` -/
def noLimit : Nat := 2147483647

/-- 行数の上限で入りきらなかったとき (`rest`)、最後の行を切り詰める。結果の 2 つめは、行の区切りを変えないために要る幅。 -/
def trimLast (s dots : Shaped F) (style : Style F) (limit : F) (o : Out F) (rest : Bool) : Option (Out F × F) :=
  if rest then do
    let last ← o.lines[o.lines.size - 1]?
    let o ← trim s dots style limit (o.lines.size - 1) o
    some (o, if style.wrap then last.width else zero)
  else some (o, zero)

/-- 「…」を付けるところ -/
def dot (s dots : Shaped F) (style : Style F) (limit : F) (o : Out F) (rest : Bool) : Option (Out F × F) :=
  if style.ellipsis then do
    let r ← trimLast s dots style limit o rest
    if style.wrap then some r else do
      let o ← trimAll s dots style limit r.1.lines.size 0 r.1
      some (o, r.2)
  else some (o, zero)

/-- `compose`。dots は「…」を字形に直したもの。 -/
def compose (s : Shaped F) (style : Style F) (m : Metrics F) (limit : F) (dots : Shaped F) : Option (Block F) := do
  let most := if style.maxLines > 0 then style.maxLines else noLimit
  let r ← paragraphs s style (if style.wrap then limit else inf) most s.ends.toList 0 {}
  let q ← dot s dots style limit r.1 r.2
  place s dots style m limit q.2 q.1

end
end Solfege.Lines
