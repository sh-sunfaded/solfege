import Answers.Tree
import Answers.Small
import Answers.Emit
import Answers.Glyphs
import Answers.Scene
import Answers.Atlas
import Answers.Host
import Answers.Text
import Answers.Parts
/-!
使い方 (`proofs/` で):

* `lake exe answers` … 答え (`proofs/expected/*.txt`) を書き直す。`lake exe answers only scene host` のように、組を選ぶこともできる
* `lake exe answers tree <種>`・`glyphs <種>`・`scene <種>`・`atlas <種>`・`host <種>`・`text <種>` … 1 つの種について、フレームや呼び出しごとの詳しい様子を出す
-/
open Solfege Solfege.Answers

def write (name head : String) (lines : Array String) : IO Unit := do
  IO.FS.createDirAll "expected"
  IO.FS.writeFile s!"expected/{name}.txt" (s!"# {head}\n" ++ String.join (lines.toList.map (· ++ "\n")))

/-- 種ごとの答えを、並べて作る。 -/
def each (n : Nat) (f : Nat → IO α) : IO (Array α) := do
  let tasks ← (Array.range n).mapM fun seed => IO.asTask (f seed)
  tasks.mapM fun t => IO.ofExcept t.get

def tree : IO Unit := do
  let runs ← each 120 fun seed => treeRun seed fun _ => pure ()
  let out := runs.mapIdx fun seed s => s!"{seed} {s.patches} {hex s.hash}"
  let sum (f : State → Nat) : Nat := runs.foldl (fun n s => n + f s) 0
  let codes := runs.foldl (fun n s => n.zipWith (· + ·) s.codes) (Array.replicate 24 0)
  let total := s!"total {runs.size * frames} {sum (·.patches)} {sum (·.rebuilt)} {sum (·.carried)} {" ".intercalate (codes.toList.map toString)}"
  write "tree" "木とパッチの読み取り: 種・パッチの数・要約。最後の行は、フレーム・パッチ・組み立て直し・見つかった前の Id の数と、エラー番号ごとの回数" (out.push total)

def small : IO Unit := do
  let values ← each 260 fun p => do
    let (n, h) := valueRun p
    return s!"value {p} {n} {hex h}"
  let utf8 := (utf8Run ()).toArray.map fun (k, n, h) => s!"utf8 {k} {n} {hex h}"
  let maps ← each 40 fun seed => do
    let (n, h) ← mapRun seed
    return s!"map {seed} {n} {hex h}"
  write "small" "値の検査 (プロパティ・受け付けた数・要約)、UTF-8 (長さ・正しい数・要約)、安定キーの表 (種・読み飛ばした数・要約)" (values ++ utf8 ++ maps)

def emit : IO Unit := do
  let out ← each 40 fun seed => do
    let (n, h) ← emitRun seed
    return s!"{seed} {n} {hex h}"
  write "emit" "import のバッファ: 種・止めた回数・要約" out

def glyphs : IO Unit := do
  let caches ← each 40 fun seed => do
    let (n, h) ← cacheRun seed
    return s!"cache {seed} {n} {hex h}"
  let stores ← each 40 fun seed => do
    let r ← glyphRun seed fun _ => pure ()
    return s!"store {seed} {r.store.pages} {r.store.evictions} {" ".intercalate (r.seen.toList.map toString)} {hex r.hash}"
  write "glyphs" "忘れてもよいものの表 (種・見つかった数・要約)、字形の絵の置き場 (種・板の数・空にした回数・置いた絵・空白・置けない・手間切れ・要約)"
    (caches ++ stores)

def scene : IO Unit := do
  let out ← each 80 fun seed => do
    let r ← Shapes.sceneRun seed fun _ => pure ()
    return s!"{seed} {r.seen.1} {r.seen.2.1} {r.seen.2.2} {hex r.hash}"
  write "scene" "描く図形の組み立て: 種・図形の数・描画命令の数・打ち切った画面の数・要約" out

def atlas : IO Unit := do
  let out ← each 96 fun seed => do
    let r ← Images.atlasRun seed fun _ => pure ()
    return s!"{seed} {" ".intercalate (r.seen.toList.map toString)} {hex r.hash}"
  write "atlas" "画像の置き場: 種・受け取られた数・受け取られなかった数・降ろした数・上限を超えた画面の数・後回しにした数・要約" out

def host : IO Unit := do
  let out ← each 300 fun seed => do
    let r ← Life.lifeRun seed fun _ => pure ()
    return s!"{seed} {r.asked} {r.made} {r.arms} {hex r.hash}"
  write "host" "UI の寿命とフレームの流れ: 種・外に聞いた回数・UI を起こした回数・制限時間を設定した回数・要約" out

def text : IO Unit := do
  let planes ← each 17 fun p => do return s!"chars {p} {hex (Letters.planeRun p)}"
  let runs ← each 80 fun seed => do
    let (r, d) ← Letters.textRun seed fun _ => pure ()
    return s!"text {seed} {d.memo.shaped} {r.lines} {r.dotted} {r.broken} {hex r.hash}"
  let memos ← each 12 fun seed => do
    let (n, most, h) ← Letters.memoRun seed
    return s!"memo {seed} {n} {most} {hex h}"
  write "text" "文字の分類 (面・要約)、字形に直して組む (種・直した回数・行の数・「…」の付いた数・幅で分けた数・要約)、覚えておく表 (種・直した回数・覚えた量の最大・要約)"
    (planes ++ runs ++ memos)

def parts : IO Unit := do
  let logs ← each 40 fun seed => do
    let (n, bad, h) ← Parts.logRun seed
    return s!"log {seed} {n} {bad} {hex h}"
  let nodes ← each 40 fun seed => do
    let (n, h) ← Parts.nodeRun seed
    return s!"nodes {seed} {n} {hex h}"
  let queues ← each 60 fun seed => do
    let (n, m, h) ← Parts.queueRun seed
    return s!"queue {seed} {n} {m} {hex h}"
  let topics ← each 40 fun seed => do
    let (n, m, h) ← Parts.topicRun seed
    return s!"topics {seed} {n} {m} {hex h}"
  write "parts" "小さい部品: UI のログ (種・行・読めない行・要約)、要素の集まり (種・いちばん多いとき・要約)、入力の置き場 (種・まとめて消えた数・調べ直した回数・要約)、状態の受け渡し (種・渡した回数・断った回数・要約)"
    (logs ++ nodes ++ queues ++ topics)

/-- SHA-256 を確かめる長さ -/
def lengths : Array Nat := Array.range 200 ++ #[1000, 4095, 4096, 4097, 65536, 100001]

def shim : IO Unit := do
  let shas ← each lengths.size fun i => do return s!"sha {lengths[i]!} {← Parts.shaRun lengths[i]!}"
  let messages ← each 20 fun seed => do return s!"message {seed} {hex (← Parts.messageRun seed)}"
  let calls ← each Shim.params.size fun i => do
    let (n, h) ← Parts.callRun i
    return s!"call {i} {n} {hex h}"
  write "shim" "C の残り: SHA-256 (長さ・値)、エラーの文を写す (種・要約)、引数を並べ直す (関数の番号・引数の数・要約)" (shas ++ messages ++ calls)

def groups : List (String × IO Unit) :=
  [("tree", tree), ("small", small), ("emit", emit), ("glyphs", glyphs), ("scene", scene), ("atlas", atlas), ("host", host), ("text", text), ("parts", parts), ("shim", shim)]

def rewrite (chosen : List (String × IO Unit)) : IO UInt32 := do
  for (name, f) in chosen do
    let start ← IO.monoMsNow
    f
    IO.println s!"{name}: {(← IO.monoMsNow) - start} ms"
  return 0

def main (args : List String) : IO UInt32 := do
  match args with
  | [] => rewrite groups
  | "only" :: names =>
    for n in names do
      if !groups.any (·.1 == n) then throw (IO.userError s!"{n} という組はない")
    rewrite (groups.filter (names.contains ·.1))
  | ["tree", seed] =>
    let _ ← treeRun seed.toNat! IO.println
    return 0
  | ["glyphs", seed] =>
    let _ ← glyphRun seed.toNat! IO.println
    return 0
  | ["scene", seed] =>
    let _ ← Shapes.sceneRun seed.toNat! IO.println
    return 0
  | ["atlas", seed] =>
    let _ ← Images.atlasRun seed.toNat! IO.println
    return 0
  | ["host", seed] =>
    let _ ← Life.lifeRun seed.toNat! IO.println
    return 0
  | ["text", seed] =>
    let _ ← Letters.textRun seed.toNat! IO.println
    return 0
  | _ => IO.eprintln "使い方: answers [only <組>... | tree <種> | glyphs <種> | scene <種> | atlas <種> | host <種> | text <種>]"; return 2
