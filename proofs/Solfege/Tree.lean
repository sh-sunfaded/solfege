import Solfege.Shape
import Solfege.LongMap
/-!
# host が持つ木 (`RetainedTree`)

UI のパッチを 1 つずつ木に当てる。`none` は、あってはならないこと (配列の外の読み書き、止まらない再帰、
食い違った親子) を表し、`some (t, e)` の `e` は `PatchError` の番号を表す。

`work` は実装と同じ手間の計数。`steps` は証明のためだけにあり、実際に回った繰り返しの数を数える。
-/
namespace Solfege

structure Tree where
  nodes        : Table
  gen          : Nat
  nextGen      : Nat
  needSnapshot : Bool
  headerSeen   : Bool
  count        : Nat
  textBytes    : Nat
  work         : Nat
  inSnapshot   : Bool
  snapFrame    : UInt64
  snapCount    : Nat
  old          : Table
  keys         : LongMap
  snapshotDone : Bool
  frame        : UInt64
  requests     : Nat
  /-- 組み立て直しを知らせた部品に返した Id (実装との突き合わせのためだけにある)。 -/
  told         : List UInt64
  steps        : Nat

/-- `RetainedTree.shuffling` -/
def shuffling (n : Nat) : Nat := 1 + n / 128

/-- `RetainedTree.find` -/
def find (t : Table) (id : UInt64) : Option Node :=
  match t.get (ix id) with
  | some n => if n.id = id then some n else none
  | none => none

/-- `indexInParent` で探し、`removeKid` で詰める。親の列にいなければ `none`。 -/
def pull (ks : List Nat) (i : Nat) : Option (List Nat) := if i ∈ ks then some (ks.erase i) else none

/-- `insertKid`。列の終わりより先なら `none`。 -/
def insertAt (ks : List Nat) (k i : Nat) : Option (List Nat) := if k ≤ ks.length then some (ks.insertIdx k i) else none

/-- `RetainedTree.ensure` -/
def grow (lim : Limits) (t : Table) (i : Nat) : Table :=
  if i ≥ t.size then t ++ Array.replicate (min (lim.maxNodes + 3) (max (i + 1) (t.size * 2)) - t.size) none else t

/-- 部分木の番号を、親から順に並べる。 -/
def family (lim : Limits) (g : Nat → Option Node) (i : Nat) : Option (List Nat) := do
  let l ← walk g (fun _ _ => ()) (lim.maxDepth + 1) () i
  some (l.map Prod.fst)

/-- `isWithin`: 親をさかのぼって `b` に着くか。 -/
def within (g : Nat → Option Node) (b : Nat) : Nat → Nat → Option Bool
  | 0, _ => none
  | f + 1, i =>
    if i = b then some true
    else do
      let n ← g i
      if n.isRoot then some false else within g b f n.parent

namespace Tree

def missing (t : Tree) (id : UInt64) : Nat := if genOf id ≠ t.gen then Err.wrongInstance else Err.unknownId

def exhausted (lim : Limits) (t : Tree) : Prop := t.work > lim.maxTreeWork

instance (lim : Limits) (t : Tree) : Decidable (t.exhausted lim) := inferInstanceAs (Decidable (_ > _))

def add (lim : Limits) (t : Tree) (id parent : UInt64) (index kind : Nat) : Option (Tree × Nat) :=
  if genOf id ≠ t.gen then some (t, Err.wrongInstance)
  else if ix id < 3 then some (t, Err.fixedRoot)
  else if ix id ≥ lim.maxNodes + 3 then some (t, Err.tooManyNodes)
  else if t.count ≥ lim.maxNodes then some (t, Err.tooManyNodes)
  else if (t.nodes.get (ix id)).isSome then some (t, Err.duplicateId)
  else match find t.nodes parent with
    | none => some (t, Err.badParent)
    | some p =>
      if p.kind ≠ 1 then some (t, Err.badParent)
      else if index > p.kids.length then some (t, Err.badIndex)
      else if p.depth + 1 > lim.maxDepth then some (t, Err.tooDeep)
      else if t.exhausted lim then some (t, Err.tooMuchWork)
      else do
        let ns ← (grow lim t.nodes (ix id)).put (ix id) (some (Node.new id kind (ix parent) (p.depth + 1)))
        let ks ← insertAt p.kids index (ix id)
        let ns ← ns.put (ix parent) (some { p with kids := ks })
        some ({ t with
          nodes := ns, count := t.count + 1, work := t.work + shuffling (p.kids.length - index),
          steps := t.steps + (p.kids.length - index) + (if ix id ≥ t.nodes.size then ns.size + t.nodes.size else 0) + 1 }, Err.ok)

/-- `detach`: 親の列から外し、子孫ごと表から消す。 -/
def detach (lim : Limits) (t : Tree) (i : Nat) : Option Tree := do
  let n ← t.nodes.get i
  let p ← t.nodes.get n.parent
  let ks ← pull p.kids i
  let ns ← t.nodes.put n.parent (some { p with kids := ks })
  let l ← family lim ns.get i
  let ns' ← ns.update (fun _ => none) l
  some { t with
    nodes := ns', count := t.count - l.length, textBytes := t.textBytes - (l.map fun j => (ns.get j).elim 0 Node.bytes).sum,
    steps := t.steps + p.kids.length + l.length }

def remove (lim : Limits) (t : Tree) (id : UInt64) : Option (Tree × Nat) :=
  match find t.nodes id with
  | none => some (t, t.missing id)
  | some n =>
    if n.isRoot then some (t, Err.fixedRoot)
    else if t.exhausted lim then some (t, Err.tooMuchWork)
    else do
      let p ← t.nodes.get n.parent
      let t ← detach lim { t with work := t.work + shuffling p.kids.length } (ix id)
      some (t, Err.ok)

/-- 深さをずらす (`shiftDepth`)。 -/
def deeper (up down : Nat) (n : Node) : Option Node := some { n with depth := n.depth + up - down }

/-- `move` の、検査が終わってからの部分。 -/
def relink (ns : Table) (l : List Nat) (i p index : Nat) : Option Table := do
  let n ← ns.get i
  let a ← ns.get n.parent
  let ks ← pull a.kids i
  let ns ← ns.put n.parent (some { a with kids := ks })
  let b ← ns.get p
  let ks ← insertAt b.kids index i
  let ns ← ns.put p (some { b with kids := ks })
  let ns ← ns.put i (some { n with parent := p })
  if b.depth + 1 = n.depth then some ns else ns.update (deeper (b.depth + 1) n.depth) l

def move (lim : Limits) (t : Tree) (id parent : UInt64) (index : Nat) : Option (Tree × Nat) :=
  match find t.nodes id with
  | none => some (t, t.missing id)
  | some n =>
    if n.isRoot then some (t, Err.fixedRoot)
    else match find t.nodes parent with
      | none => some (t, Err.badParent)
      | some p =>
        if p.kind ≠ 1 then some (t, Err.badParent)
        else do
          let inside ← within t.nodes.get (ix id) (lim.maxDepth + 1) (ix parent)
          if inside then some ({ t with steps := t.steps + lim.maxDepth + 1 }, Err.cycle)
          else do
            let a ← t.nodes.get n.parent
            let room := if n.parent = ix parent then p.kids.length - 1 else p.kids.length
            if index > room then some ({ t with steps := t.steps + lim.maxDepth + 1 }, Err.badIndex)
            else if t.exhausted lim then some ({ t with steps := t.steps + lim.maxDepth + 1 }, Err.tooMuchWork)
            else do
              let l ← family lim t.nodes.get (ix id)
              let deepest := (l.map fun j => (t.nodes.get j).elim 0 Node.depth).foldl max 0
              let t := { t with
                work := t.work + l.length + shuffling (a.kids.length + room - index),
                steps := t.steps + lim.maxDepth + 1 + 2 * l.length + a.kids.length + (room - index) }
              if deepest + (p.depth + 1) > lim.maxDepth + n.depth then some (t, Err.tooDeep)
              else do
                let ns ← relink t.nodes l (ix id) (ix parent) index
                some ({ t with nodes := ns }, Err.ok)

/-- 1 つの要素の値だけを書き換える命令に共通の検査。 -/
def onNode (t : Tree) (id : UInt64) (prop : Nat) (f : Node → Option (Tree × Nat)) : Option (Tree × Nat) :=
  match find t.nodes id with
  | none => some (t, t.missing id)
  | some n =>
    if n.isRoot then some (t, Err.fixedRoot)
    else if (row prop).kinds / 2 ^ n.kind % 2 = 0 then some (t, Err.wrongKind)
    else f n

/-- 要素を差し替える。 -/
def swap (t : Tree) (i : Nat) (n : Node) : Option Tree := do
  let ns ← t.nodes.put i (some n)
  some { t with nodes := ns, steps := t.steps + 1 }

def set (t : Tree) (id : UInt64) (prop state : Nat) (raw : UInt64) : Option (Tree × Nat) :=
  t.onNode id prop fun n => do
    let d ← n.data.set prop state raw
    let t ← t.swap (ix id) { n with data := d }
    some (t, Err.ok)

/-- `setText`。`old` は差し替えられる文字列の長さ、`n` は差し替えた後の要素。 -/
def setText (lim : Limits) (t : Tree) (id : UInt64) (prop : Nat) (n : Node) (s : ByteArray) : Option (Tree × Nat) :=
  let old := if prop = textContent then n.text.size else n.label.size
  let total := t.textBytes - old + s.size
  if total > lim.maxTextBytes then some (t, Err.tooMuchText)
  else do
    let t ← t.swap (ix id) (if prop = textContent then { n with text := s } else { n with label := s })
    some ({ t with textBytes := total }, Err.ok)

def unset (lim : Limits) (t : Tree) (id : UInt64) (prop state : Nat) : Option (Tree × Nat) :=
  t.onNode id prop fun n =>
    if state = 0 ∧ (row prop).vtype = 8 then t.setText lim id prop n ByteArray.empty
    else do
      let d ← n.data.unset prop state
      let t ← t.swap (ix id) { n with data := d }
      some (t, Err.ok)

def string (lim : Limits) (t : Tree) (id : UInt64) (prop : Nat) (s : ByteArray) : Option (Tree × Nat) :=
  t.onNode id prop fun n => t.setText lim id prop n s

def transition (t : Tree) (id : UInt64) (prop ms easing : Nat) : Option (Tree × Nat) :=
  t.onNode id prop fun n => do
    let d ← n.data.transition prop ms easing
    let t ← t.swap (ix id) { n with data := d }
    some (t, Err.ok)

def subscribe (t : Tree) (id : UInt64) (on : Bool) : Option (Tree × Nat) :=
  match find t.nodes id with
  | none => some (t, t.missing id)
  | some n => do
    let t ← t.swap (ix id) { n with data := { n.data with layout := on } }
    some (t, Err.ok)

/-- `request`。`none` を許すのはフォーカスだけ。 -/
def request (t : Tree) (id : UInt64) : Option (Tree × Nat) :=
  if (find t.nodes id).isSome then some ({ t with requests := t.requests + 1 }, Err.ok) else some (t, t.missing id)

def deltaBegin (t : Tree) (frame : UInt64) : Option (Tree × Nat) :=
  if t.headerSeen ∨ t.needSnapshot then some (t, Err.snapshotOrder)
  else if frame ≠ t.frame then some (t, Err.frameMismatch)
  else some ({ t with headerSeen := true }, Err.ok)

/-- 根だけの表 (`Array.fill` と `installRoots`)。 -/
def blank (size gen : Nat) : Option Table := do
  let t ← Table.put (Array.replicate size none) 0 (some (Node.new (layerId gen 0) 1 0 0))
  let t ← t.put 1 (some (Node.new (layerId gen 1) 1 1 0))
  t.put 2 (some (Node.new (layerId gen 2) 1 2 0))

def snapshotBegin (t : Tree) (frame : UInt64) (n : Nat) : Option (Tree × Nat) :=
  if t.headerSeen then some (t, Err.snapshotOrder)
  else if frame ≠ t.frame then some (t, Err.frameMismatch)
  else do
    let ns ← blank t.nodes.size t.nextGen
    some ({ t with
      headerSeen := true, old := t.nodes, gen := t.nextGen, nodes := ns, count := 0, textBytes := 0, requests := 0,
      inSnapshot := true, snapFrame := frame, snapCount := n, steps := t.steps + t.count + ns.size }, Err.ok)

/-- 安定キーを、上のキーと混ぜる (`chain`)。 -/
def chain (k scope : UInt64) : UInt64 := if k = 0 then scope else mix (scope ^^^ mix k)

/-- 部分木をたどりながらキーを混ぜる。2 つめは、この要素自身が効いているか (`s != scope`)。 -/
def keyStep (s : UInt64 × Bool) (n : Node) : UInt64 × Bool :=
  let k := chain (n.data.key.getD 0) s.1
  (k, k ≠ s.1)

/-- `indexKeys` を、たどった順に行う。 -/
def indexKeys (lim : Limits) : List (Nat × UInt64 × Bool) → Tree → Option Tree
  | [], t => some t
  | (i, s, own) :: l, t => do
    let n ← t.nodes.get i
    let _ ← n.data.key
    if own ∧ ¬ t.exhausted lim then do
      let m ← t.keys.add s i
      indexKeys lim l { t with
        keys := m, work := t.work + 1 + (m.skipped - t.keys.skipped), steps := t.steps + 2 + (m.skipped - t.keys.skipped) }
    else indexKeys lim l { t with steps := t.steps + 1 }

/-- `chainOf`: 根まで再帰でさかのぼる。 -/
def chainOf (g : Nat → Option Node) : Nat → Nat → Option UInt64
  | 0, _ => none
  | f + 1, i => do
    let n ← g i
    if n.isRoot then some (mix (UInt64.ofNat i))
    else do
      let s ← chainOf g f n.parent
      let k ← n.data.key
      some (chain k s)

/-- `remap`: 前の木の Id に当たる、新しい木の Id (なければ 0)。 -/
def remap (lim : Limits) (t : Tree) (id : UInt64) : Option (UInt64 × Tree) :=
  if id = 0 then some (0, t)
  else if ix id < 3 then some (layerId t.gen (ix id), t)
  else if (find t.nodes id).isSome then some (id, t)
  else match t.old.get (ix id) with
    | none => some (0, t)
    | some o =>
      if o.id ≠ id then some (0, t)
      else do
        let k ← o.data.key
        if k = 0 ∨ t.exhausted lim then some (0, t)
        else do
          let s ← chainOf t.old.get (lim.maxDepth + 1) (ix id)
          let (v, m) ← t.keys.get s
          let t := { t with
            keys := m, work := t.work + 1 + o.depth + (m.skipped - t.keys.skipped),
            steps := t.steps + 1 + o.depth + (m.skipped - t.keys.skipped) }
          if v < 0 then some (0, t)
          else do
            let n ← t.nodes[v.toNat]?
            some (n.elim 0 Node.id, t)

/-- 小数として 0 か (符号は問わない)。 -/
def still (x : UInt32) : Bool := x.toNat % 2 ^ 31 == 0

/-- スクロール位置の引き継ぎ (`snapshotEnd` の中の繰り返し)。 -/
def carry (lim : Limits) : List Nat → Tree → Option Tree
  | [], t => some t
  | i :: l, t =>
    if t.exhausted lim then some t
    else
      let t := { t with steps := t.steps + 1 }
      match t.old.get i with
      | none => carry lim l t
      | some o =>
        if still o.data.scrollX ∧ still o.data.scrollY then carry lim l t
        else do
          let (id, t) ← t.remap lim o.id
          match find t.nodes id with
          | none => carry lim l t
          | some n => do
            let t ← t.swap (ix id) { n with data := { n.data with scrollX := o.data.scrollX, scrollY := o.data.scrollY } }
            carry lim l t

/-- `snapshotApplied` の間に、通知を受けた部品が前の Id を引く。 -/
def answer (lim : Limits) : List UInt64 → Tree → Option Tree
  | [], t => some t
  | id :: l, t => do
    let (new, t) ← t.remap lim id
    answer lim l { t with told := t.told ++ [new] }

/-- `asks` は、通知を受けた部品 (フォーカスやスクロールなど) が引く Id。 -/
def snapshotEnd (lim : Limits) (t : Tree) (frame : UInt64) (asks : List UInt64) : Option (Tree × Nat) :=
  if ¬ t.inSnapshot ∨ frame ≠ t.snapFrame then some (t, Err.snapshotOrder)
  else if t.count ≠ t.snapCount then some (t, Err.snapshotOrder)
  else if t.exhausted lim then some (t, Err.tooMuchWork)
  else do
    let m := t.keys.reset (t.count + 3)
    let t := { t with
      inSnapshot := false, snapshotDone := true, needSnapshot := false, keys := m, told := [], steps := t.steps + m.vals.size }
    let l ← each (fun r => walk t.nodes.get keyStep (lim.maxDepth + 1) (mix (UInt64.ofNat r), false) r) [0, 1, 2]
    let t ← indexKeys lim l t
    let t ← carry lim (List.range' 3 (t.old.size - 3)) t
    let t ← answer lim asks t
    some (t, if t.exhausted lim then Err.tooMuchWork else Err.ok)

/-- 命令を 1 つ当てる。 -/
def exec (lim : Limits) (asks : List UInt64) (t : Tree) : Cmd → Option (Tree × Nat)
  | .add id parent index kind => t.add lim id parent index kind
  | .remove id => t.remove lim id
  | .move id parent index => t.move lim id parent index
  | .set id prop state raw => t.set id prop state raw
  | .unset id prop state => t.unset lim id prop state
  | .string id prop bytes len => t.string lim id prop (bytes.extract 0 len)
  | .scroll id _ _ _ => t.request id
  | .focus id => if id = 0 then some ({ t with requests := t.requests + 1 }, Err.ok) else t.request id
  | .capture id _ => t.request id
  | .transition id prop ms easing => t.transition id prop ms easing
  | .subscribe id on => t.subscribe id on
  | .snapshotBegin frame n => t.snapshotBegin frame n
  | .snapshotEnd frame => t.snapshotEnd lim frame asks
  | .deltaBegin frame => t.deltaBegin frame

/-- `PatchDecoder.run`: 失敗した番号と、その位置も返す。 -/
def run (lim : Limits) (asks : List UInt64) : List Quad → Nat → Dec lim → Tree → Option (Tree × Nat × Nat)
  | [], i, d, t => some (t, if d.busy then (Err.truncated, i - 1) else (Err.ok, i))
  | q :: qs, i, d, t =>
    match d.step q with
    | .error e => some (t, e, i)
    | .ok (d, none) => run lim asks qs (i + 1) d t
    | .ok (d, some c) => do
      let (t, e) ← t.exec lim asks c
      if e = Err.ok then run lim asks qs (i + 1) d t else some (t, e, i)

/-- `apply` の前半: 先頭が見出しであることを確かめて、順に当てる。 -/
def start (lim : Limits) (t : Tree) (qs : List Quad) (asks : List UInt64) : Option (Tree × Nat × Nat) :=
  match qs with
  | [] => some (t, Err.ok, 0)
  | q :: qs =>
    if q.op ≠ Op.deltaBegin ∧ q.op ≠ Op.snapshotBegin then some (t, Err.snapshotOrder, 0)
    else run lim asks (q :: qs) 0 (Dec.new lim) t

/-- `apply` の終わりの番号: 組み立て直しの途中で終わっていたら、失敗とみなす。 -/
def verdict (t : Tree) (e : Nat) : Nat := if e = Err.ok ∧ t.inSnapshot then Err.truncated else e

/-- `apply` の後始末: 失敗していたら、次の組み立て直しまで差分を受け付けない。 -/
def settle (t : Tree) (e : Nat) : Tree :=
  if t.verdict e ≠ Err.ok then { t with needSnapshot := true, inSnapshot := false, requests := 0, old := #[] } else { t with old := #[] }

/-- `RetainedTree.apply` -/
def apply (lim : Limits) (t : Tree) (qs : List Quad) (frame : UInt64) (asks : List UInt64) : Option (Tree × Nat × Nat) := do
  let (t, e, k) ← start lim { t with work := 0, frame := frame, snapshotDone := false, headerSeen := false } qs asks
  some (t.settle e, t.verdict e, k)

/-- `RetainedTree.expectInstance` -/
def expect (t : Tree) (gen : Nat) : Tree := { t with nextGen := gen, needSnapshot := true, requests := 0 }

/-- `RetainedTree.clearDirty` のうち、要求を捨てるところ。 -/
def clearDirty (t : Tree) : Tree := { t with requests := 0 }

/-- 作った直後 -/
def new : Option Tree := do
  let ns ← blank 256 1
  some { nodes := ns, gen := 1, nextGen := 1, needSnapshot := true, headerSeen := false, count := 0, textBytes := 0, work := 0,
         inSnapshot := false, snapFrame := 0, snapCount := 0, old := #[], keys := LongMap.new, snapshotDone := false,
         frame := 0, requests := 0, told := [], steps := 0 }

/-- host がスクロール位置を書く (`Scroller`)。いない要素なら何もしない。 -/
def scrollTo (t : Tree) (id : UInt64) (x y : UInt32) : Option Tree :=
  match find t.nodes id with
  | none => some t
  | some n => t.swap (ix id) { n with data := { n.data with scrollX := x, scrollY := y } }

/-- 根 `l` の子を、後ろから 1 つずつ外す (`clear` の中の繰り返し)。`f` 回で終わらなければ `none`。 -/
def clearRoot (lim : Limits) (l : Nat) : Nat → Tree → Option Tree
  | 0, _ => none
  | f + 1, t => do
    let r ← t.nodes.get l
    match r.kids.getLast? with
    | none => some t
    | some c => do
      let t ← t.detach lim c
      clearRoot lim l f t

/-- `RetainedTree.clear` -/
def clear (lim : Limits) (t : Tree) : Option Tree := do
  let t ← clearRoot lim 0 (lim.maxNodes + 1) t
  let t ← clearRoot lim 1 (lim.maxNodes + 1) t
  let t ← clearRoot lim 2 (lim.maxNodes + 1) t
  some { t with requests := 0, needSnapshot := true }

end Tree
end Solfege
