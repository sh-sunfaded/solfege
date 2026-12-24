import Solfege
import Lean.Elab.Command
/-!
# 証明の土台の検査

`lake env lean Audit.lean` で動かす。証明が通っていても、土台に穴があれば意味がないので、次のことを確かめる。

* 使っている公理が、Lean の論理にもともと含まれている 3 つだけであること。`sorry` (証明の飛ばし) も `native_decide` (計算の結果を、
  コンパイラを信頼してそのまま使うもの) も、別の公理として現れるので、ここで見つかる
* 定義に、証明したものと違う動きをさせる仕掛け (`unsafe`・`partial`・`implemented_by`・`extern`) がないこと。あると、実装と突き合わせたものが、
  証明したものではなくなる。Lean が自分で作るもの (`made`) は除く
* 言いたいこと (部品ごとのいちばん外側の定理) が、名前だけ残って消えたり、定理でなくなったりしていないこと
-/
open Lean

/-- 使ってよい公理 -/
def allowed : List Name := [``propext, ``Classical.choice, ``Quot.sound]

/-- 部品ごとの、いちばん外側の定理 -/
def goals : List Name := [
  ``Solfege.Emit.run_ok, ``Solfege.Emit.counters_fit,
  ``Solfege.Utf8.isValid_iff,
  ``Solfege.Tree.apply_ok, ``Solfege.Tree.history_ok,
  ``Solfege.Kids.run_ok, ``Solfege.Kids.insertAt_eq, ``Solfege.Kids.pull_eq,
  ``Solfege.Skyline.history_ok, ``Solfege.Glyphs.history_ok,
  ``Solfege.Scene.paint_ok,
  ``Solfege.Atlas.run_ok, ``Solfege.Atlas.prepare_ok, ``Solfege.Atlas.register_ok,
  ``Solfege.Host.play_ok,
  ``Solfege.Shaping.shape_ok, ``Solfege.Shaping.play_ok, ``Solfege.Lines.compose_ok,
  ``Solfege.UiLog.run_ok, ``Solfege.NodeSet.run_ok, ``Solfege.Input.run_ok, ``Solfege.Input.drained, ``Solfege.Input.visits_le,
  ``Solfege.Topics.set_ok, ``Solfege.Topics.send_ok, ``Solfege.Topics.run_ok,
  ``Solfege.Sha.digest_ok, ``Solfege.Shim.setMsg_ok, ``Solfege.Shim.call_ok]

/-- 1 つの定義や証明が、直に使っているもの -/
def uses : ConstantInfo → Array Name
  | .thmInfo v => v.type.getUsedConstants ++ v.value.getUsedConstants
  | .defnInfo v => v.type.getUsedConstants ++ v.value.getUsedConstants
  | .opaqueInfo v => v.type.getUsedConstants ++ v.value.getUsedConstants
  | .inductInfo v => v.type.getUsedConstants ++ v.ctors.toArray
  | .recInfo v => v.rules.foldl (fun s r => s ++ r.rhs.getUsedConstants) v.type.getUsedConstants
  | i => i.type.getUsedConstants

/-- 名前から始めて、使っているものを端までたどる。たどり着いた公理と、見つからなかった名前と、たどった数を返す。 -/
partial def trace (env : Environment) (names : Array Name) : Array Name × Array Name × Nat := Id.run do
  let mut seen : NameSet := {}
  let mut axioms := #[]
  let mut lost := #[]
  let mut todo := names
  while h : todo.size > 0 do
    let n := todo.back
    todo := todo.pop
    if seen.contains n then continue
    seen := seen.insert n
    match env.find? n with
    | none => lost := lost.push n
    | some i =>
      if i matches .axiomInfo _ then axioms := axioms.push n
      todo := todo ++ (uses i).filter (!seen.contains ·)
  return (axioms, lost, seen.size)

/-- Lean が自分で作る、実行用の写し。再帰をそのまま実行するもの (`_unsafe_rec`) と、何番目の種類かを読むもの (`ctorIdx._impl`) がある。 -/
def made : Name → Bool
  | .str _ "_unsafe_rec" => true
  | .str (.str _ "ctorIdx") "_impl" => true
  | _ => false

run_cmd Elab.Command.liftCoreM do
  let env ← getEnv
  let mut names : Array Name := #[]
  for (m, i) in env.header.moduleNames.zipIdx do
    if (`Solfege).isPrefixOf m then names := names ++ env.header.moduleData[i]!.constNames
  let mut theorems : Nat := 0
  let mut definitions : Nat := 0
  let mut bad : Array String := #[]
  for name in names do
    let some info := env.find? name | bad := bad.push s!"{name} が見つからない"
    match info with
    | .thmInfo _ => theorems := theorems + 1
    | .defnInfo _ | .opaqueInfo _ => definitions := definitions + 1
    | .axiomInfo _ => bad := bad.push s!"{name} は公理として置かれている"
    | _ => pure ()
    if (info.isUnsafe || info.isPartial) && !made name then bad := bad.push s!"{name} は unsafe か partial"
    if (Compiler.getImplementedBy? env name).any (!made ·) then bad := bad.push s!"{name} は、別のものに差し替えて実行される"
    if isExtern env name then bad := bad.push s!"{name} は、Lean の外の関数で実行される"
  -- 読み込んだファイルに書いてある一覧は当てにせず、証明そのものをたどって数え直す
  let (axioms, lost, total) := trace env names
  for n in lost do bad := bad.push s!"{n} が見つからない"
  for a in axioms do
    if !allowed.contains a then bad := bad.push s!"使ってはいけない公理 {a} に頼っている"
  for g in goals do
    if !(env.find? g).any (·.isTheorem) then bad := bad.push s!"{g} という定理がない"
  if theorems < 500 then bad := bad.push s!"定理が {theorems} しか見つからない (検査が空振りしている)"
  if !bad.isEmpty then throwError "証明の土台に問題がある:\n{"\n".intercalate bad.toList}"
  logInfo m!"定理 {theorems}・定義 {definitions}。たどった先のものも合わせて {total}。頼っている公理は {axioms.toList}"
