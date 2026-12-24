import Answers.Tree
import Answers.Small
import Answers.Emit
/-!
使い方 (`proofs/` で):

* `lake exe answers` … 答え (`proofs/answers/*.txt`) を書き直す
* `lake exe answers tree <種>` … 1 つの種について、フレームごとの詳しい様子を出す
-/
open Solfege Solfege.Answers

def write (name head : String) (lines : Array String) : IO Unit := do
  IO.FS.createDirAll "answers"
  IO.FS.writeFile s!"answers/{name}.txt" (s!"# {head}\n" ++ String.join (lines.toList.map (· ++ "\n")))

def tree : IO Unit := do
  let mut out := #[]
  let mut codes := Array.replicate 24 0
  let mut frames := 0
  let mut patches := 0
  let mut rebuilt := 0
  let mut carried := 0
  for seed in [0:120] do
    let s ← treeRun seed fun _ => pure ()
    out := out.push s!"{seed} {s.patches} {hex s.hash}"
    codes := codes.zipWith (· + ·) s.codes
    frames := frames + Answers.frames
    patches := patches + s.patches
    rebuilt := rebuilt + s.rebuilt
    carried := carried + s.carried
  let total := s!"total {frames} {patches} {rebuilt} {carried} {" ".intercalate (codes.toList.map toString)}"
  write "tree" "木とパッチの読み取り: 種・パッチの数・要約。最後の行は、フレーム・パッチ・組み立て直し・見つかった前の Id の数と、エラー番号ごとの回数" (out.push total)

def small : IO Unit := do
  let mut out := #[]
  for p in [0:260] do
    let (n, h) := valueRun p
    out := out.push s!"value {p} {n} {hex h}"
  for (k, n, h) in utf8Run do
    out := out.push s!"utf8 {k} {n} {hex h}"
  for seed in [0:40] do
    let (n, h) ← mapRun seed
    out := out.push s!"map {seed} {n} {hex h}"
  write "small" "値の検査 (プロパティ・受け付けた数・要約)、UTF-8 (長さ・正しい数・要約)、安定キーの表 (種・読み飛ばした数・要約)" out

def emit : IO Unit := do
  let mut out := #[]
  for seed in [0:40] do
    let (n, h) ← emitRun seed
    out := out.push s!"{seed} {n} {hex h}"
  write "emit" "import のバッファ: 種・止めた回数・要約" out

def main (args : List String) : IO UInt32 := do
  match args with
  | [] => tree; small; emit; return 0
  | ["tree", seed] =>
    let _ ← treeRun seed.toNat! IO.println
    return 0
  | _ => IO.eprintln "使い方: answers [tree <種>]"; return 2
