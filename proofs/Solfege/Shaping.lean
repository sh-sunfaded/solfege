import Solfege.Chars
import Solfege.Lines
/-!
# 文字列を、フォントと用字系の同じ範囲に分ける (`Shaper`, `Fonts`)

文字列も、どのフォントを使うかも、UI が決める。字形に直すのは HarfBuzz (C のライブラリ) なので、渡す範囲を間違えると、そのまま
メモリの外を読まれる。示すのは、検査を通ったどんな文字列でも

* 文字列の外を読まない (`none` にならない)
* HarfBuzz に渡す範囲は、空でなく、文字の切れ目で始まって終わり、前から順に並んで重ならない。フォントは読み込み済みのもの
* 1 度に渡す範囲で、飛ばされる文字 (`Chars.isIgnorable`) は 64 個より続かない
* できたものは、行分け (`Lines.compose_ok`) の前提 `Lines.Shaped.Ok` を満たす
* 手間は、(フォントの数 + 定数) × 文字列の長さ + 定数 × 字形の数 まで

HarfBuzz については、まとまりの位置がどれも渡した範囲の中の文字の先頭だ、ということと、字形の数がバイト数の何倍か (`grow`) までだ、という
ことだけを仮定する (`Engine.Fair`)。どの順で、どんな幅で返してもよい。

実装は使い回す大きな配列に文字列を写すので、長さより後ろには前の文字列が残っている。模型の配列は文字列の長さちょうどで、後ろを
読めば `none` になる。配列の広げ方は写していない。
-/
namespace Solfege.Shaping

open Lines (Length Shaped Step loop put zero isZero)
open Chars

-- 用字系。ISO 15924 の 4 文字を整数にしたもの
def common    : UInt32 := 0x5a797979
def inherited : UInt32 := 0x5a696e68
def unknown   : UInt32 := 0x5a7a7a7a
def latin     : UInt32 := 0x4c61746e
def han       : UInt32 := 0x48616e69
def hiragana  : UInt32 := 0x48697261
def katakana  : UInt32 := 0x4b616e61
def undecided : UInt32 := 0

/-- 字形 1 つ (`GlyphBuffer.add`)。cluster は、もとの文字の位置 (バイト)。 -/
structure Glyph (F : Type) where
  id      : UInt32
  cluster : Nat
  advance : F
  dx      : F
  dy      : F

/-- `FontEngine`: HarfBuzz と FreeType。 -/
structure Engine (F : Type) where
  covers : Nat → UInt32 → Bool
  script : UInt32 → UInt32
  /-- フォント・用字系・文字列・範囲・合字にするか -/
  shape  : Nat → UInt32 → ByteArray → Nat → Nat → Bool → Array (Glyph F)

/-! ## フォント選び -/

/-- `FontEngine.Builtin` と `FontEngine.Slots` -/
@[irreducible] def builtin : Nat := 256
@[irreducible] def slots : Nat := 257

structure Fonts where
  loaded : Array Bool
  ascii  : Array Bool
  /-- 読み込んである番号。小さい順。 -/
  order  : Array Nat

/-- はじめは内蔵フォントだけ。 -/
def Fonts.new (ascii : Bool) : Fonts := ⟨(Array.replicate builtin false).push true, (Array.replicate builtin false).push ascii, #[builtin]⟩

/-- `Fonts.load`。ascii は、ASCII の文字をすべて持っているか。使えない番号は断る。 -/
def Fonts.load (f : Fonts) (font : Nat) (ascii : Bool) : Option Fonts :=
  if font < builtin then do
    let loaded ← put f.loaded font true
    let a ← put f.ascii font ascii
    some ⟨loaded, a, (Array.range slots).filter fun i => loaded[i]? = some true⟩
  else some f

/-- `Fonts.resolve` -/
def Fonts.resolve (f : Fonts) (font : Nat) : Option Nat := do
  let l ← f.loaded[font]?
  if l then some font else f.order[0]?

/-- `Fonts.pick`: 文字 cp を描くフォント。 -/
def Fonts.pick (f : Fonts) (e : Engine F) (font : Nat) (cp : UInt32) : Nat :=
  let c := if isControl cp then 32 else cp
  if e.covers font c then font else (f.order.find? fun i => e.covers i c).getD font

/-! ## 範囲に分けて、HarfBuzz に渡す -/

/-- HarfBuzz に 1 度に渡した範囲 -/
structure Call where
  font   : Nat
  script : UInt32
  start  : Nat
  stop   : Nat

/-- 字形を溜めるところ (`GlyphBuffer` と `codes`)。calls と work (見た文字と字形の数) は、証明のための記録。 -/
structure Buf (F : Type) where
  glyphs : Array (Glyph F) := #[]
  codes  : Array UInt32 := #[]
  calls  : Array Call := #[]
  work   : Nat := 0

/-- `Shaped.code` -/
def codeOf (id : UInt32) (font : Nat) : UInt32 := (id &&& (0xfffff : UInt32)) ||| (UInt32.ofNat font <<< (20 : UInt32))

/-- `Shaper.run` -/
def run (e : Engine F) (b : ByteArray) (ligatures : Bool) (font : Nat) (script : UInt32) (start stop : Nat) (o : Buf F) : Buf F :=
  let script := if script = undecided then latin else script
  let gs := e.shape font script b start stop ligatures
  { glyphs := o.glyphs ++ gs, codes := o.codes ++ gs.map fun g => codeOf g.id font
    calls := o.calls.push ⟨font, script, start, stop⟩, work := o.work + gs.size }

/-- `split` の途中の値。[start, i) が、まだ渡していない範囲。 -/
structure Scan where
  start   : Nat
  i       : Nat
  /-- `none` は、まだ 1 文字も見ていない (実装では -1)。 -/
  font    : Option Nat := none
  script  : UInt32 := undecided
  /-- 終わりに続いている、飛ばされる文字の数 -/
  ignored : Nat := 0

/-- 文字 cp (用字系 s) を描くフォント。前の文字に付いて働くものは、前と同じにする。 -/
def Scan.choose (w : Scan) (e : Engine F) (fonts : Fonts) (font : Nat) (cp s : UInt32) : Nat :=
  match w.font with
  | some f => if s == inherited || isAttached cp then f else fonts.pick e font cp
  | none => fonts.pick e font cp

/-- 記号や数字は隣に合わせ、和文は 1 つにまとめる。 -/
def group (s : UInt32) : UInt32 :=
  if s == common || s == inherited || s == unknown then undecided else if s == han || s == katakana then hiragana else s

/-- `Shaper.MaxIgnored` -/
def maxIgnored : Nat := 64

/-- 次の文字 (フォント g・用字系 k・飛ばされるか) の前で区切るなら、それまでの範囲を渡す。 -/
def Scan.cut (w : Scan) (e : Engine F) (b : ByteArray) (ligatures : Bool) (g : Nat) (k : UInt32) (skip : Bool) (o : Buf F) : Scan × Buf F :=
  match w.font with
  | none => (w, o)
  | some f =>
    if g ≠ f ∨ (k ≠ undecided ∧ w.script ≠ undecided ∧ k ≠ w.script) ∨ (skip = true ∧ w.ignored = maxIgnored) then
      ({ w with start := w.i, script := undecided, ignored := 0 }, run e b ligatures f w.script w.start w.i o)
    else (w, o)

/-- 次の文字 (長さ n) を範囲に入れる。 -/
def Scan.take (w : Scan) (g : Nat) (k : UInt32) (skip : Bool) (n : Nat) : Scan :=
  { w with i := w.i + n, font := some g, script := if w.script = undecided then k else w.script, ignored := if skip then w.ignored + 1 else 0 }

/-- `split` のループの 1 回ぶん。`covers` は、多くて、指定のフォントと、読み込んであるものすべてについて聞く。 -/
def splitStep (e : Engine F) (fonts : Fonts) (b : ByteArray) (ligatures : Bool) (font stop : Nat) : Scan × Buf F → Option (Step (Scan × Buf F) (Scan × Buf F)) :=
  fun (w, o) =>
    if w.i < stop then do
      let cp ← charAt b w.i
      let n ← charLen b w.i
      let s := e.script cp
      let g := w.choose e fonts font cp s
      let r := w.cut e b ligatures g (group s) (isIgnorable cp) { o with work := o.work + (fonts.order.size + 2) }
      some (.go (r.1.take g (group s) (isIgnorable cp) n, r.2))
    else some (.done (w, o))

/-- `split`。1 文字も見ていなければ `none` (実装では、-1 番のフォントを渡すことになる)。 -/
def splitAll (e : Engine F) (fonts : Fonts) (b : ByteArray) (ligatures : Bool) (font start stop : Nat) (o : Buf F) : Option (Buf F) := do
  let r ← loop (splitStep e fonts b ligatures font stop) (stop - start + 1) ({ start, i := start }, o)
  let f ← r.1.font
  some (run e b ligatures f r.1.script r.1.start stop r.2)

/-- `ascii`: 復帰を除く ASCII の文字だけか。 -/
def plain (b : ByteArray) (stop i : Nat) : Option Bool :=
  if i < stop then do
    let c ← b[i]?
    if c < 0x80 ∧ c ≠ 13 then plain b stop (i + 1) else some false
  else some true
termination_by stop - i

def isPlain (fonts : Fonts) (b : ByteArray) (font start stop : Nat) : Option Bool := do
  let a ← fonts.ascii[font]?
  if a then plain b stop start else some false

/-- `split`。ASCII だけで、指定のフォントがそれをすべて持っていれば、分けずに渡す。 -/
def split (e : Engine F) (fonts : Fonts) (b : ByteArray) (ligatures : Bool) (font start stop : Nat) (o : Buf F) : Option (Buf F) := do
  let p ← isPlain fonts b font start stop
  let o := { o with work := o.work + (stop - start) }
  if p then some (run e b ligatures font latin start stop o) else splitAll e fonts b ligatures font start stop o

/-! ## まとまりの先頭に印を付ける -/

/-- 段落を前からなぞっている途中の値。last は、なぞった中で最後の飛ばさない文字。 -/
structure Trace where
  seen : Nat
  last : UInt32 := 0
  work : Nat := 0

def traceStep (b : ByteArray) (start pos : Nat) (t : Trace) : Option (Step Trace Trace) :=
  if t.seen < pos then do
    let c ← charAt b t.seen
    let n ← charLen b t.seen
    some (.go ⟨t.seen + n, if t.seen = start ∨ isSkipped c = false then c else t.last, t.work + 1⟩)
  else some (.done t)

/-- 字形 g は、まとまりの先頭か。pos はその位置。 -/
def isNew (gs : Array (Glyph F)) (first g pos : Nat) : Option Bool :=
  if g = first then some true else do
    let p ← gs[g - 1]?
    some (pos != p.cluster)

/-- まとまりの先頭に付ける印。inside は、段落の先頭ではないか。 -/
def flags (inside : Bool) (last cp : UInt32) : UInt32 :=
  0x20000000 ||| ((if isSpace cp then 0x80000000 else 0) ||| (if inside && canBreak last cp then 0x40000000 else 0))

structure Marking where
  g     : Nat
  t     : Trace
  codes : Array UInt32

/-- まとまりの先頭の字形に印を付ける。 -/
def markOne (b : ByteArray) (first start pos : Nat) (m : Marking) : Option Marking := do
  let t ← loop (traceStep b start pos) (pos - m.t.seen + 1) m.t
  let cp ← charAt b pos
  let c ← m.codes[m.g]?
  let codes ← put m.codes m.g (c ||| flags (m.g != first) t.last cp)
  some { m with t, codes }

def markIf (b : ByteArray) (first start pos : Nat) (new : Bool) (m : Marking) : Option Marking :=
  if new then markOne b first start pos m else some m

def markStep (b : ByteArray) (gs : Array (Glyph F)) (first start : Nat) (m : Marking) : Option (Step Marking Marking) :=
  if m.g < gs.size then do
    let x ← gs[m.g]?
    let new ← isNew gs first m.g x.cluster
    let m ← markIf b first start x.cluster new m
    some (.go { m with g := m.g + 1 })
  else some (.done m)

/-- `mark`: start から始まる段落の、first 番目から後ろの字形。 -/
def mark (b : ByteArray) (first start : Nat) (o : Buf F) : Option (Buf F) := do
  let m ← loop (markStep b o.glyphs first start) (o.glyphs.size - first + 1) ⟨first, ⟨start, 0, 0⟩, o.codes⟩
  some { o with codes := m.codes, work := o.work + m.t.work + (o.glyphs.size - first) }

/-! ## 全体 -/

/-- i から後ろの、最初の改行。なければ文字列の終わり。 -/
def lineEnd (b : ByteArray) (i : Nat) : Nat := if h : i < b.size then if b[i] = 10 then i else lineEnd b (i + 1) else i
termination_by b.size - i

/-- `shape` の途中の値。start は次の段落の先頭。 -/
structure Para (F : Type) where
  start : Nat := 0
  ends  : Array Nat := #[]
  o     : Buf F := {}

def splitIf (e : Engine F) (fonts : Fonts) (b : ByteArray) (ligatures : Bool) (font start stop : Nat) (o : Buf F) : Option (Buf F) :=
  if start < stop then split e fonts b ligatures font start stop o else some o

def paraStep (e : Engine F) (fonts : Fonts) (b : ByteArray) (ligatures : Bool) (font : Nat) (p : Para F) : Option (Step (Para F) (Para F)) :=
  if p.start ≤ b.size then do
    let stop := lineEnd b p.start
    let o ← splitIf e fonts b ligatures font p.start stop { p.o with work := p.o.work + (stop - p.start) + 1 }
    let o ← mark b p.o.glyphs.size p.start o
    some (.go ⟨stop + 1, p.ends.push o.glyphs.size, o⟩)
  else some (.done p)

/-- `shifts`: 1 つもずれていなければ空。最初にずれている字形より前は 0。 -/
def shifts [Length F] (gs : Array (Glyph F)) : Array F :=
  let k := gs.findIdx fun g => !(isZero g.dx && isZero g.dy)
  if k = gs.size then #[] else Array.replicate (k * 2) zero ++ (gs.extract k gs.size).flatMap fun g => #[g.dx, g.dy]

/-- `shape`。font は読み込み済みの番号。結果の 2 つめは記録。 -/
def shape [Length F] (e : Engine F) (fonts : Fonts) (b : ByteArray) (ligatures : Bool) (font : Nat) : Option (Shaped F × Buf F) := do
  let p ← loop (paraStep e fonts b ligatures font) (b.size + 2) {}
  some (⟨p.o.codes, p.o.glyphs.map Glyph.advance, shifts p.o.glyphs, p.ends⟩, p.o)

end Solfege.Shaping
