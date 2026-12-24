import Solfege.Lines
/-!
# 画像の置き場 (`AtlasPool`)

ゲームが登録した画像のうち、どれを GPU に置くかを決める。画面でどの画像を何回使うかは UI が決められる。GPU が画像を受け取るかどうかは分からない。
示すのは `AtlasProof` で、登録と画面とがどんな順で何回来て、GPU が何と答えても (`run_ok`)

* 配列の外を読み書きしない。繰り返しは、必ず決まった回数までで終わる (`none` にならない)
* 置いてある量は上限まで。数え間違えない
* 置いていないものだけを送り、置いてあるものだけを降ろす (`Pool.Ok.gpu`)

1 つの画面のためにすることは (`prepare_ok`)

* 送るのは、その画面が使うものだけを、1 枚につき 1 度まで、合わせて上限まで。GPU が受け取らなかった分も含む
* 降ろすのは、その画面が使わないものだけ
* 画面の画像が上限に収まるなら、置いていないものは、どれも試す。受け取られれば、すべて置かれる

登録するときは、画素の配列の長さが、本当に 幅 × 高さ × 4 バイトであることを確かめる (`register_ok`)。GPU に渡すとき、C はその大きさだけ読む。

画面の画像が上限に収まらないとき、どれを後に回すか (受け取られなかったことのあるものを、あとで試す) は、証明していない。試験で確かめる。
-/
namespace Solfege.Atlas
open Solfege.Lines (put)

/-- `AtlasPool.Slots` -/
abbrev slots : Nat := 256

/-- 番号 1 つぶん -/
structure Slot where
  /-- 登録された画像の、画素のバイト数。0 なら登録されていない (画像は 1 画素以上ある)。 -/
  size     : Nat := 0
  resident : Bool := false
  lastUse  : Nat := 0
  seen     : Nat := 0
  failed   : Nat := 0
deriving Repr, DecidableEq, Inhabited

/-- GPU に頼んだこと。ok は GPU の答え。 -/
inductive Call where
  | load (i size : Nat) (ok : Bool)
  | unload (i : Nat)
deriving Repr, DecidableEq

structure Pool where
  slots : Array Slot := Array.replicate Atlas.slots {}
  clock : Nat := 0
  used  : Nat := 0
  /-- これまでに GPU に頼んだこと (実装にはない。数えるためのもの) -/
  calls : Array Call := #[]

/-- `prepare` が知らせること -/
inductive Err where
  | over (i : Nat)
  | gpu (i : Nat)
deriving Repr, DecidableEq

/-- `drop` -/
def Pool.drop (p : Pool) (i : Nat) : Option Pool :=
  (p.slots[i]?).bind fun s =>
    if s.resident then
      (put p.slots i { s with resident := false }).map fun slots => { p with slots, used := p.used - s.size, calls := p.calls.push (.unload i) }
    else some p

/-- `bytes`。64 ビットで掛ける。 -/
def bytes (w h : Int32) : Int64 := w.toInt64 * h.toInt64 * 4

/-- `register`。len は画素の配列の長さ。断ったら false。 -/
def Pool.register (budget : Nat) (atlas w h len : Int32) (p : Pool) : Option (Pool × Bool) :=
  if atlas < 0 ∨ atlas ≥ 256 then some (p, false)
  else if w < 1 ∨ h < 1 ∨ len.toInt64 ≠ bytes w h then some (p, false)
  else if (bytes w h).toInt > budget then some (p, false)
  else
    let i := atlas.toInt.toNat
    (p.drop i).bind fun p => (p.slots[i]?).bind fun s =>
      (put p.slots i { s with size := (bytes w h).toInt.toNat }).map fun slots => ({ p with slots }, true)

/-- `textureOf`。バッチの (種類, 画像の番号)。種類 0 が図形。 -/
def textureOf (b : Int32 × Int32) : Option Nat :=
  if b.1 = 0 ∧ b.2 < 256 ∧ 0 ≤ b.2 then some b.2.toInt.toNat else none

/-- `prepare` の始め: 使うものに印を付ける。missing は、GPU にないものがあるか。 -/
def touch (clock : Nat) : List (Int32 × Int32) → Array Slot → Bool → Option (Array Slot × Bool)
  | [], a, missing => some (a, missing)
  | b :: bs, a, missing =>
    match textureOf b with
    | none => touch clock bs a missing
    | some t =>
      (a[t]?).bind fun s => (put a t { s with lastUse := clock }).bind fun a => touch clock bs a (missing || !s.resident)

/-- `oldest` の繰り返し。n は残り、i は見る位置、best はこれまでの答え。 -/
def scan (at_ : Slot → Nat) (want : Slot → Bool) (a : Array Slot) : Nat → Nat → Option Nat → Option (Option Nat)
  | 0, _, best => some best
  | n + 1, i, best =>
    (a[i]?).bind fun s =>
      if want s then
        match best with
        | none => scan at_ want a n (i + 1) (some i)
        | some b => (a[b]?).bind fun t => scan at_ want a n (i + 1) (if at_ s < at_ t then some i else best)
      else scan at_ want a n (i + 1) best

/-- `oldest` -/
def oldest (at_ : Slot → Nat) (want : Slot → Bool) (a : Array Slot) : Option (Option Nat) := scan at_ want a slots 0 none

/-- `next` が探すもの -/
def Slot.waiting (clock : Nat) (s : Slot) : Bool := s.lastUse == clock && s.seen < clock && !s.resident && s.size > 0
/-- `evictOldest` が探すもの -/
def Slot.idle (clock : Nat) (s : Slot) : Bool := s.resident && s.lastUse < clock

/-- 場所を空ける (`while used + n > budgetBytes && evictOldest()`)。始めの数は、降ろしてよい回数。 -/
def Pool.room (budget n : Nat) : Nat → Pool → Option Pool
  | 0, _ => none
  | fuel + 1, p =>
    if p.used + n > budget then
      (oldest (·.lastUse) (·.idle p.clock) p.slots).bind fun
        | none => some p
        | some i => (p.drop i).bind (room budget n fuel)
    else some p

/-- `fill` の途中 -/
structure Filling where
  pool    : Pool
  sent    : Nat := 0
  failure : Option Err := none

/-- 画像 1 枚を送ってみる。gpu は、何回目の頼みを受け取るか。 -/
def Filling.place (budget : Nat) (gpu : Nat → Bool) (t : Nat) (f : Filling) : Option Filling :=
  (f.pool.slots[t]?).bind fun s =>
  (put f.pool.slots t { s with seen := f.pool.clock }).bind fun slots =>
  (Pool.room budget s.size (Atlas.slots + 1) { f.pool with slots }).bind fun p =>
    if p.used + s.size > budget then some { f with pool := p, failure := f.failure.or (some (.over t)) }
    else if f.sent + s.size ≤ budget then
      (p.slots[t]?).bind fun s =>
        if gpu p.calls.size then
          (put p.slots t { s with resident := true }).map fun slots =>
            { pool := { p with slots, used := p.used + s.size, calls := p.calls.push (.load t s.size true) }, sent := f.sent + s.size, failure := f.failure }
        else
          (put p.slots t { s with failed := p.clock }).map fun slots =>
            { pool := { p with slots, calls := p.calls.push (.load t s.size false) }, sent := f.sent + s.size, failure := f.failure.or (some (.gpu t)) }
    else some { f with pool := p }

/-- `fill`。始めの数は、繰り返してよい回数。 -/
def Filling.loop (budget : Nat) (gpu : Nat → Bool) : Nat → Filling → Option Filling
  | 0, _ => none
  | fuel + 1, f =>
    (oldest (·.failed) (·.waiting f.pool.clock) f.pool.slots).bind fun
      | none => some f
      | some t => (f.place budget gpu t).bind (loop budget gpu fuel)

/-- `prepare` -/
def Pool.prepare (budget : Nat) (gpu : Nat → Bool) (scene : List (Int32 × Int32)) (p : Pool) : Option (Pool × Option Err) :=
  (touch (p.clock + 1) scene p.slots false).bind fun r =>
    let p := { p with slots := r.1, clock := p.clock + 1 }
    if r.2 then (Filling.loop budget gpu (Atlas.slots + 1) { pool := p }).map fun f => (f.pool, f.failure) else some (p, none)

inductive Op where
  | register (atlas w h len : Int32)
  | prepare (scene : List (Int32 × Int32))

def Pool.step (budget : Nat) (gpu : Nat → Bool) (p : Pool) : Op → Option Pool
  | .register atlas w h len => (p.register budget atlas w h len).map (·.1)
  | .prepare scene => (p.prepare budget gpu scene).map (·.1)

def Pool.run (budget : Nat) (gpu : Nat → Bool) : List Op → Pool → Option Pool
  | [], p => some p
  | op :: ops, p => (p.step budget gpu op).bind (run budget gpu ops)

end Solfege.Atlas
