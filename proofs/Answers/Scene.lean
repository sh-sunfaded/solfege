import Answers.Gen
import Solfege.Scene
/-!
# 突き合わせ: 描く図形の組み立て (`Scene`)

同じ入力を `solfege-gfx` の `SceneProofTest` が実装に当てる。
-/
namespace Solfege.Answers.Shapes
open Solfege.Scene Solfege.Answers

def limits (seed : Nat) : Limits :=
  match seed % 4 with
  | 0 => ⟨1048576, 4096, 256⟩
  | 1 => ⟨60, 4096, 256⟩
  | 2 => ⟨100000, 12, 256⟩
  | _ => ⟨100000, 4096, 2⟩

/-- 画面の幅か高さ。塗る量の上限を試す種では、1 枚で上限の半分くらいになる大きさにする。 -/
def side (seed : Nat) : Gen Nat := do
  let i ← below 10
  return if seed % 4 = 3 then 990 + i else #[0, 1, 7, 63, 64, 100, 641, 1000, 1920, 16384][i]!

/-- 1/4 px 単位の矩形。面積 (1/16 px²) が 2^24 を超えないようにする (実装の小数の掛け算が、丸めなしになる)。 -/
def rect (seed w h : Nat) : Gen Rect := do
  let k ← below (if seed % 4 = 3 then 4 else 16)
  let x ← below (4 * w + 160)
  let y ← below (4 * h + 160)
  let a ← below 200
  let b ← below 200
  let x : Int := (x : Int) - 80
  let y : Int := (y : Int) - 80
  if k = 0 then return ⟨-(a : Int), -(b : Int), 3990 - b, 3990 - a⟩           -- 画面いっぱい
  if k = 1 then return ⟨-20, y, 4 * w + 20 - a, y + b⟩                        -- 横に長い
  if k = 2 then return ⟨x, -20, x + b, 4 * h + 20 - a⟩                        -- 縦に長い
  return ⟨x, y, x + a, y + b⟩

structure Run where
  s     : State
  hash  : UInt64
  /-- 描けた図形・描画命令・打ち切った画面の数 -/
  seen  : Nat × Nat × Nat

def int (h : UInt64) (x : Int) : UInt64 := add h (UInt64.ofInt x)

def rectSum (h : UInt64) (r : Rect) : UInt64 := int (int (int (int h r.x0) r.y0) r.x1) r.y1

def frame (seed : Nat) (t : Run) : StateT UInt64 IO Run := do
  let w ← side seed
  let hh ← side seed
  let mut s := t.s.begin w hh
  let mut depth := 0
  for _ in [0:← below 600] do
    let what ← below 20
    if what < 2 then
      let r ← rect seed w hh
      s := s.pushClip r
      depth := depth + 1
    else if what < 4 && depth > 0 then
      let some u := s.popClip | throw (IO.userError "none at pop")
      s := u
      depth := depth - 1
    else
      let kind ← below 2
      let texture ← below 5
      let r ← rect seed w hh
      let mut parts := []
      for _ in [0:← below 4] do
        let p ← rect seed w hh
        let c ← next
        parts := (p, c) :: parts
      if s.visible r then
        let some (b, u) := s.openBatch kind (texture - 1) r | throw (IO.userError "none at open")
        let some v := u.puts b parts.reverse | throw (IO.userError "none at put")
        s := v
  let some (rows, out) := s.finish | throw (IO.userError "none at finish")
  let mut h := add t.hash (UInt64.ofNat (s.shapes.size + s.batches.size * 2 ^ 32))
  h := add h (UInt64.ofNat (s.covered * 2 + (if s.cut then 1 else 0)))
  for r in rows do
    h := int (add h (UInt64.ofNat r.kind)) r.texture
    h := add h (UInt64.ofNat (r.first + r.count * 2 ^ 32))
    h := int (int (int (int h r.x) r.y) r.w) r.h
  for p in out do
    h := match p with
      | some p => add (rectSum h p.rect) p.rest
      | none => add h 0
  let (a, b, c) := t.seen
  return ⟨s, h, a + s.shapes.size, b + s.batches.size, c + (if s.cut then 1 else 0)⟩

def sceneRun (seed : Nat) (say : String → IO Unit) : IO Run := do
  let mut t : Run := ⟨State.new (limits seed), 0, 0, 0, 0⟩
  let mut r := seeded (9000 + seed)
  for k in [0:120] do
    let (u, r') ← (frame seed t).run r
    t := u
    r := r'
    say s!"{k}: {t.s.width} x {t.s.height}, 図形 {t.s.shapes.size}, 描画命令 {t.s.batches.size}, 塗った量 {t.s.covered}, 打ち切り {t.s.cut}, 要約 {hex t.hash}"
  return t

end Solfege.Answers.Shapes
