import Answers.Gen
import Solfege.Tree
/-!
# 突き合わせ: パッチの読み取りと木

正しいパッチの列と、それをところどころ壊した列を作り、フレームごとに当てる。比べるのは、エラー番号・失敗した位置・手間の計数・
文字の量・host への要求の数・前の Id を引いた答えと、木の中身のすべて。
-/
namespace Solfege.Answers

def limits (seed : Nat) : Limits :=
  match seed % 5 with
  | 0 => ⟨24, 5, 64, 400, 2000000, by decide, by decide, by decide, by decide, by decide⟩
  | 1 => ⟨24, 5, 64, 90, 30, by decide, by decide, by decide, by decide, by decide⟩
  | 2 => ⟨60, 3, 300, 300, 2000000, by decide, by decide, by decide, by decide, by decide⟩
  | 3 => ⟨700, 8, 40, 5000, 150, by decide, by decide, by decide, by decide, by decide⟩
  | _ => ⟨700, 8, 40, 5000, 1200, by decide, by decide, by decide, by decide, by decide⟩

/-- 兄弟の多い木を作る種か。 -/
def isWide (seed : Nat) : Bool := seed % 5 = 4

def makeId (gen serial index : Nat) : UInt64 := UInt64.ofNat (gen * 2 ^ 48 + serial * 2 ^ 32 + index)

instance : Inhabited Quad := ⟨⟨0, 0, 0, 0⟩⟩

structure Ctx where
  lim     : Limits
  t       : Tree
  /-- 組み立て直しに使う世代 -/
  gen     : Nat
  frame   : UInt64
  /-- 引数ごとに、わざと間違える割合 (%) -/
  trouble : Nat
  /-- 兄弟の多い木を作る -/
  wide    : Bool

def Ctx.span (c : Ctx) : Nat := min (c.lim.maxNodes + 3) c.t.nodes.size

/-- `start` から順に、条件に合う番号を探す。なければ `start`。 -/
def search (span start : Nat) (p : Nat → Bool) : Nat := Id.run do
  for k in [0:span] do
    let i := (start + k) % span
    if p i then return i
  return start

/-- 根でない要素の番号。なければ根。 -/
def node (c : Ctx) : Gen Nat := do
  let start ← below c.span
  let i := search c.span start fun i => i ≥ 3 && (c.t.nodes.get i).isSome
  return if (c.t.nodes.get i).isSome then i else i % 3

/-- 子を持てる要素の番号 -/
def box (c : Ctx) : Gen Nat := do
  let start ← below c.span
  return search c.span start fun i => (c.t.nodes.get i).any fun n => n.kind == 1

def idAt (c : Ctx) (i : Nat) : UInt64 := (c.t.nodes.get i).elim 0 Node.id

def oops (c : Ctx) : Gen Bool := chance c.trouble

/-- ときどき、違う Id にする。 -/
def vary (c : Ctx) (id : UInt64) : Gen UInt64 := do
  if ← oops c then
    match ← below 5 with
    | 0 => return id ^^^ 0x1000000000000
    | 1 => return id ^^^ 0x100000000
    | 2 => return id + 1
    | 3 => return UInt64.ofNat (← below 4)
    | _ => next
  else return id

def smalls : Array UInt64 := #[0, 1, 2, 3, 4, 5, 8, 9, 10, 100, 255, 10000, 10001, 0x7fffffff, 0x80000000, 0xffffffffffffffff]

/-- 境目に当たりやすい語 -/
def wild : Gen UInt64 := do
  if ← chance 60 then pick smalls else next

def floats : Array UInt32 :=
  #[0x00000000, 0x80000000, 0x00000001, 0x3f000000, 0x3f800000, 0x3f800001, 0xbf800000, 0x40000000, 0x40400000, 0x41200000, 0x42c80000,
    0x42c80001, 0x44000000, 0x44000001, 0x45800000, 0x461c4000, 0x46800000, 0x49742400, 0x49742401, 0xc9742400, 0xc9742401, 0x7f7fffff,
    0x7f800000, 0xff800000, 0x7fc00000, 0xffc00001]

/-- 小数のビット列。`good` なら、たいていのプロパティが受け付ける値。 -/
def float (good : Bool) : Gen UInt64 := do
  if good then return (← pick #[0x00000000, 0x3f000000, 0x3f800000, 0x40000000, 0x41200000]).toUInt64
  if ← chance 85 then return (← pick floats).toUInt64
  return (← next) &&& 0xffffffff

/-- プロパティの型に合わせた値。`good` でなければ、境目や型違いの値も混ぜる。 -/
def value (p : Nat) (good : Bool) : Gen UInt64 := do
  let odd ← chance 15
  if !good && odd then return ← wild
  match (row p).vtype with
  | 1 => float good
  | 2 =>
    let u ← below (if good then 3 else 4)
    if u = 2 then return 0x200000000
    return (UInt64.ofNat u <<< 32) ||| (← float good)
  | 3 => return (← next) &&& 0xffffffff
  | 4 | 5 => if good then return UInt64.ofNat (← below 2) else pick smalls
  | 6 => if good then return UInt64.ofNat (← below 6) else next
  | 7 =>
    let x ← float good
    let y ← float good
    return x ||| (y <<< 32)
  | _ => next

/-- 要素の種類に使えるプロパティ -/
def prop (c : Ctx) (kind : Nat) : Gen Nat := do
  if ← oops c then return ← below 260
  let start ← below slotCount
  let k := search slotCount start fun k => (row (slotProps.getD k 0)).kinds / 2 ^ kind % 2 = 1
  return slotProps.getD k 0

/-- 状態を重ねられるプロパティ -/
def paintProp (c : Ctx) (kind : Nat) : Gen Nat := do
  if ← oops c then return ← below 260
  let start ← below slotCount
  let k := search slotCount start fun k =>
    let r := row (slotProps.getD k 0)
    r.kinds / 2 ^ kind % 2 = 1 && r.paint ≥ 0
  return slotProps.getD k 0

def setOp (p state : Nat) : UInt32 := UInt32.ofNat (0x02000000 + state * 65536 + p)

def kindOf (c : Ctx) (i : Nat) : Nat := (c.t.nodes.get i).elim 0 Node.kind

/-- 値を書く・戻す -/
def setting (c : Ctx) (id : UInt64) (kind : Nat) (undo : Bool) : Gen (Array Quad) := do
  let state ← if ← chance 30 then pick #[1, 2, 4, 8] else pure 0
  let state ← if ← oops c then below 10 else pure state
  let p ← if state = 0 then prop c kind else paintProp c kind
  let good := !(← oops c)
  let a ← if undo then (if good then pure 0 else wild) else value p good
  let b ← if ← oops c then wild else pure (if undo then 1 else 0)
  return #[⟨setOp p state, id, a, b⟩]

def pieces : Array (List UInt8) :=
  #[[0x61], [0x7f], [0x00], [0xc2, 0x80], [0xc3, 0xa9], [0xdf, 0xbf], [0xe0, 0xa0, 0x80], [0xe3, 0x81, 0x82], [0xed, 0x9f, 0xbf], [0xee, 0x80, 0x80],
    [0xef, 0xbf, 0xbf], [0xf0, 0x90, 0x80, 0x80], [0xf0, 0x9f, 0x98, 0x80], [0xf4, 0x8f, 0xbf, 0xbf]]

def fill : Nat → List UInt8 → Gen (List UInt8)
  | 0, l => pure l
  | k + 1, l => do
    let p ← pick pieces
    fill k (l ++ p)

/-- 8 バイトを下から詰める。 -/
def word (b : Array UInt8) (i : Nat) : UInt64 :=
  (List.range 8).foldl (fun w k => w ||| ((b.getD (i + k) 0).toUInt64 <<< UInt64.ofNat (k * 8))) 0

/-- 文字列を送る。 -/
def stringing (c : Ctx) (id : UInt64) (p : Nat) : Gen (Array Quad) := do
  let empty ← chance 20
  let long ← chance 10
  let n ← below (if long then 40 else 9)
  let n := if empty then 0 else n
  let mut b := (← fill n []).toArray
  let broken ← oops c
  if broken && b.size > 0 then
    let i ← below b.size
    let v ← next
    b := b.set! i v.toUInt8
  let size ← if ← oops c then wild else pure (UInt64.ofNat b.size)
  let mut out := #[⟨Op.strBegin, id, UInt64.ofNat p, size⟩]
  let chunks := (b.size + 23) / 24
  let chunks ← if ← oops c then below (chunks + 2) else pure chunks
  for k in [0:chunks] do
    out := out.push ⟨Op.strChunk, word b (k * 24), word b (k * 24 + 8), word b (k * 24 + 16)⟩
  return out

def textProp (c : Ctx) (kind : Nat) : Gen Nat := do
  if ← oops c then return ← below 260
  let content ← chance 70
  return if kind = 2 ∧ content then 200 else 201

def pickKind (c : Ctx) : Gen Nat := do
  if ← oops c then return ← below 256
  let k ← below 10
  return if k < 6 then 1 else if k < 8 then 2 else 3

/-- 差分の命令を 1 つ作る。 -/
def edit (c : Ctx) : Gen (Array Quad) := do
  let k ← below 100
  if k < 22 then
    let start ← below c.span
    let i := search c.span start fun i => i ≥ 3 && (c.t.nodes.get i).isNone
    let id ← vary c (makeId c.t.gen (← below 2) i)
    let p ← box c
    let parent ← vary c (idAt c p)
    let room := (c.t.nodes.get p).elim 0 fun n => n.kids.length
    let index ← if ← oops c then wild else pure (UInt64.ofNat (← below (room + 1)))
    let kind ← pickKind c
    return #[⟨Op.add, id, parent, (index <<< 8) ||| UInt64.ofNat kind⟩]
  if k < 28 then return #[⟨Op.remove, ← vary c (idAt c (← node c)), 0, 0⟩]
  if k < 42 then
    let i ← node c
    let p ← box c
    -- 自分の中へは、たまにしか動かさない
    let bad := (within c.t.nodes.get i 10 p).getD true
    let force ← chance 10
    let p := if bad && !force then p % 3 else p
    let id ← vary c (idAt c i)
    let parent ← vary c (idAt c p)
    let room := (c.t.nodes.get p).elim 0 fun n => n.kids.length
    let room := if (c.t.nodes.get i).any (fun n => n.parent == p) && i ≥ 3 then room - 1 else room
    let index ← if ← oops c then wild else pure (UInt64.ofNat (← below (room + 1)))
    return #[⟨Op.move, id, parent, index⟩]
  let i ← node c
  let id ← vary c (idAt c i)
  let kind := kindOf c i
  if k < 64 then return ← setting c id kind false
  if k < 72 then return ← setting c id kind true
  if k < 84 then return ← stringing c id (← textProp c kind)
  if k < 87 then
    let x ← float !(← oops c)
    let y ← float !(← oops c)
    let b ← if ← oops c then wild else pure (UInt64.ofNat (← below 2))
    return #[⟨Op.setScroll, id, x ||| (y <<< 32), b⟩]
  if k < 90 then
    let none ← chance 30
    return #[⟨Op.setFocus, if none then 0 else id, 0, 0⟩]
  if k < 92 then
    let on ← if ← oops c then wild else pure (UInt64.ofNat (← below 2))
    return #[⟨Op.capture, id, on, 0⟩]
  if k < 96 then
    let p ← paintProp c kind
    let ms ← if ← oops c then wild else pick #[0, 1, 250, 60000]
    let e ← if ← oops c then below 256 else below 4
    return #[⟨Op.setTransition, id, UInt64.ofNat p, (ms <<< 8) ||| UInt64.ofNat e⟩]
  if k < 98 then
    let on ← if ← oops c then wild else pure (UInt64.ofNat (← below 2))
    return #[⟨Op.subscribeLayout, id, on, 0⟩]
  -- 知らなければ無視してよい命令
  let r ← next
  return #[⟨r.toUInt32 ||| 0x80000000, ← next, ← next, ← next⟩]

def delta (c : Ctx) : Gen (Array Quad) := do
  let frame ← if ← oops c then wild else pure c.frame
  let mut out : Array Quad := #[⟨Op.deltaBegin, 0, frame, 0⟩]
  let n ← below 12
  for _ in [0:n] do
    out := out ++ (← edit c)
  return out

/-- 作っている途中の入れ物 -/
structure Box where
  id    : UInt64
  depth : Nat
  kids  : Nat
deriving Inhabited

/-- 全体を組み立て直す列 -/
def snapshot (c : Ctx) : Gen (Array Quad) := do
  let n ← below (min (if c.wide then 600 else 40) c.lim.maxNodes + 1)
  let base ← below c.lim.maxNodes
  let stride ← pick #[1, 7, 11, 13]
  let frame ← if ← oops c then wild else pure c.frame
  let count ← if ← oops c then wild else pure (UInt64.ofNat n)
  let mut out : Array Quad := #[⟨Op.snapshotBegin, 0, frame, count⟩]
  let mut boxes : Array Box := #[⟨layerId c.gen 0, 0, 0⟩, ⟨layerId c.gen 1, 0, 0⟩, ⟨layerId c.gen 2, 0, 0⟩]
  for k in [0:n] do
    let serial ← if ← chance 5 then pure 1 else pure 0
    let id0 := makeId c.gen serial (3 + (base + k * stride) % c.lim.maxNodes)
    let j ← below (if c.wide then min 5 boxes.size else boxes.size)
    let j := if boxes[j]!.depth + 1 > c.lim.maxDepth then 0 else j
    let p := boxes[j]!
    let id ← vary c id0
    let parent ← vary c p.id
    let index ← if ← oops c then wild else pure (UInt64.ofNat (← below (p.kids + 1)))
    let kind ← pickKind c
    let kind := if c.wide && k % 8 > 0 then 1 + k % 3 else kind
    out := out.push ⟨Op.add, id, parent, (index <<< 8) ||| UInt64.ofNat kind⟩
    boxes := boxes.set! j { p with kids := p.kids + 1 }
    if kind = 1 then boxes := boxes.push ⟨id0, p.depth + 1, 0⟩
    if ← chance 60 then out := out.push ⟨setOp keyProp 0, id0, UInt64.ofNat (← below 6), 0⟩
    if ← chance 25 then out := out ++ (← stringing c id0 (← textProp c kind))
    if ← chance 25 then out := out ++ (← setting c id0 kind false)
  let frame ← if ← oops c then wild else pure c.frame
  return out.push ⟨Op.snapshotEnd, 0, frame, 0⟩

/-- 1 語だけ書き換える。 -/
def poke (qs : Array Quad) : Gen (Array Quad) := do
  let i ← below qs.size
  let f ← below 4
  let v ← wild
  let q := qs[i]!
  return qs.set! i (match f with
    | 0 => { q with op := v.toUInt32 }
    | 1 => { q with id := v }
    | 2 => { q with a := v }
    | _ => { q with b := v })

/-! ### 要約 -/

def bytes (h : UInt64) (b : ByteArray) : UInt64 := b.foldl (fun h x => add h x.toUInt64) (add h (UInt64.ofNat b.size))

def digest (n : Node) (h : UInt64) : UInt64 :=
  let d := n.data
  let h := add h n.id
  let h := add h (UInt64.ofNat n.kind)
  let h := add h (UInt64.ofNat n.parent)
  let h := add h (UInt64.ofNat n.depth)
  let h := n.kids.foldl (fun h k => add h (UInt64.ofNat k)) (add h (UInt64.ofNat n.kids.length))
  let h := d.values.foldl (fun h v => add h v) h
  let h := add h d.explicit
  let h := d.over.foldl (fun h v => add h v) (add h (UInt64.ofNat d.over.size))
  let h := add h (UInt64.ofNat d.overMask.toNat)
  let h := d.trans.foldl (fun h v => add h (UInt64.ofNat v)) (add h (UInt64.ofNat d.trans.size))
  let h := add h (if d.layout then 1 else 0)
  let h := add h d.scrollX.toUInt64
  let h := add h d.scrollY.toUInt64
  bytes (bytes h n.text) n.label

def summary (t : Tree) : UInt64 := Id.run do
  let mut h : UInt64 := UInt64.ofNat t.nodes.size
  h := add h (UInt64.ofNat t.gen)
  h := add h (UInt64.ofNat t.count)
  h := add h (UInt64.ofNat t.textBytes)
  for i in [0:t.nodes.size] do
    match t.nodes.get i with
    | none => pure ()
    | some n => h := digest n (add h (UInt64.ofNat i))
  return h

structure State where
  t       : Tree
  gen     : Nat
  fresh   : Bool
  hash    : UInt64
  patches : Nat
  codes   : Array Nat
  /-- 組み立て直しが通った数・前の Id の答えのうち、見つかったもの -/
  rebuilt : Nat
  carried : Nat

/-- 1 フレーム -/
def frame (lim : Limits) (wide : Bool) (k : Nat) (s : State) (say : String → IO Unit) : StateT UInt64 IO State := do
  let run {α} (g : Gen α) : StateT UInt64 IO α := modifyGet g.run
  let trouble ← run (do if ← chance 55 then pure 0 else pure 4)
  let c : Ctx := ⟨lim, s.t, s.gen, UInt64.ofNat (k + 1), trouble, wide⟩
  let mut asks : List UInt64 := []
  for _ in [0:← run (below 4)] do
    let i ← run (node c)
    asks := asks ++ [← run (vary c (idAt c i))]
  let whole ← run (chance (if s.fresh then 92 else 12))
  let mut qs ← run (if whole then snapshot c else delta c)
  if trouble > 0 then
    if ← run (chance 30) then qs ← run (poke qs)
    if ← run (chance 10) then
      let n ← run (below (qs.size + 1))
      qs := qs.extract 0 n
  for q in qs do say s!"  {hex q.op.toUInt64} {hex q.id} {hex q.a} {hex q.b}"
  match s.t.apply lim qs.toList c.frame asks with
  | none => throw (IO.userError s!"none at frame {k}")
  | some (t, e, at_) =>
    let headed := qs.size > 0 && (qs[0]!.op == Op.deltaBegin || qs[0]!.op == Op.snapshotBegin)
    let told := if t.snapshotDone then t.told else []
    let mut h := s.hash
    h := add h (UInt64.ofNat e)
    if e ≠ Err.ok ∧ e ≠ Err.truncated ∧ headed then h := add h (UInt64.ofNat at_)
    h := add h (UInt64.ofNat t.work)
    h := add h (if t.snapshotDone then 1 else 0)
    h := add h (UInt64.ofNat t.requests)
    for id in told do h := add h id
    h := add h (summary t)
    say s!"{k}: {qs.size} patches, error {e} at {at_}, work {t.work}, nodes {t.count}, text {t.textBytes}, told {told.map hex}, {hex h}"
    let mut t := t.clearDirty
    let mut gen := s.gen
    let mut fresh := e != Err.ok
    if ← run (chance 40) then
      let c := { c with t := t, trouble := 0 }
      let i ← run (node c)
      let x ← run (pick #[0, 0x80000000, 0x3f800000, 0x41200000])
      let y ← run (pick #[0, 0x80000000, 0x3f800000, 0x41200000])
      match t.scrollTo (idAt c i) x y with
      | none => throw (IO.userError s!"none at scroll {k}")
      | some u => t := u
    if ← run (chance 5) then
      gen := 1 + (← run (below 3))
      t := t.expect gen
      fresh := true
    if ← run (chance 1) then
      match t.clear lim with
      | none => throw (IO.userError s!"none at clear {k}")
      | some u => t := u
      fresh := true
    return { t, gen, fresh, hash := h, patches := s.patches + qs.size, codes := s.codes.modify e (· + 1),
             rebuilt := s.rebuilt + (if t.snapshotDone ∧ e = Err.ok then 1 else 0), carried := s.carried + (told.filter (· ≠ 0)).length }

def frames : Nat := 250

def treeRun (seed : Nat) (say : String → IO Unit) : IO State := do
  let some t := Tree.new | throw (IO.userError "none at new")
  let mut s : State := { t := t, gen := 1, fresh := true, hash := 0, patches := 0, codes := Array.replicate 24 0, rebuilt := 0, carried := 0 }
  let mut r := seeded seed
  for k in [0:frames] do
    let (s', r') ← (frame (limits seed) (isWide seed) k s say).run r
    s := s'
    r := r'
  return s

end Solfege.Answers
