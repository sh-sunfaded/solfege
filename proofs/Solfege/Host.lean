import Solfege.LongMap
/-!
# UI の寿命と、フレームの調停 (`solfege-host` の `SolfegeHost` と、それを包む `solfege-game` の `Solfege`)

UI (wasm) は、どの呼び出しで止まるか、何を返すか、何を送ってくるかわからない。ゲームの関数 (`onUiFault` など) は、処理の途中で呼ばれて、
どの API も呼びうるし、例外も投げうる。時計も、読むたびにどんな値を返すかわからない。ここではそれらをすべて外からの答え (`World`) とし、
好きなように決めてよいことにする。証明は、その決め方によらない (`HostProof`)。

してはならないことをしたら、その場で `bad` にする:

* 閉じたインスタンスに触る。2 つ目のインスタンスを作る
* 失敗したインスタンスの関数を、もう一度呼ぶ
* 制限時間を設定しないで、wasm の関数を呼ぶ
* 片付けた後 (`Solfege.shutdown` の後) に、フォント・レイアウト・GPU・モジュールを使う
-/
namespace Solfege.Host

/-- `Phase` -/
inductive Phase where
  | uninit | idle | inFrame | delivering | shutdown
  deriving DecidableEq

/-- `UiHealth` -/
inductive Health where
  | running | restarting | stopped
  deriving DecidableEq

/-- `SolfegeError` のうち、ここで区別が要るもの -/
inductive Err where
  | state | shutdown | init | fault | patch | overflow | givenUp
  deriving DecidableEq

/-- `SolfegeError.restartable`: 作り直せば直る見込みがあるか -/
def Err.again : Err → Bool
  | .fault | .patch => true
  | _ => false

/-- ゲームが呼ぶもの。`draw` は、`setFont` と `setAtlas` も兼ねる (どれも、GPU やフォントを直に使う)。
`resize` は、大きさが範囲の中か、今と違うか。 -/
inductive Op where
  | init | shutdown | recycle | beginFrame | event | endFrame | draw
  | resize (good other : Bool)
  | resync
  | put (topic : Nat)

/-- UI が 1 巡の終わりまでに送ってきたパッチ。asked は、頼まれたとおりの snapshot か差分。heavy は、その snapshot が描ききれない画面のもの。 -/
inductive Sent where
  | asked | heavy | nothing | snapshot | delta | broken

/-- 外の世界の答え 1 つ。何を聞いたかによって、使う項目が違う。 -/
structure Answer where
  /-- 呼び出しが成功したか。レイアウトなら、上限の内側で終わったか -/
  ok     : Bool := true
  /-- 失敗の理由が、作り直せば直るかもしれないものか -/
  again  : Bool := true
  /-- 呼び出しの戻り値 -/
  value  : Nat := 0
  /-- この呼び出しの後の、購読している topic -/
  subs   : UInt32 := 0
  sent   : Sent := .asked
  /-- パッチがあふれたか -/
  lost   : Bool := false
  /-- 送ってきたイベントか、ログの行の数 -/
  count  : Nat := 0
  /-- ゲームの関数が、その中で呼ぶもの -/
  acts   : List Op := []
  /-- ゲームの関数が例外を投げるか -/
  raises : Bool := false
  /-- 答えるまでにかかった時間 -/
  spent  : Int := 0

/-- 外の世界。何番目に何を聞かれたかで答えを決める。どんな関数でもよいので、どんなふるまいでも表せる。 -/
structure World where
  answer  : Nat → Nat → Answer
  /-- 前に時計を読んでから過ぎた時間 (`Answer.spent` のほかに) -/
  jump    : Nat → Int
  /-- 描いてみたら、上限を超えたか。描ききれない画面の木 (`Soft.heavy`) を描いたかどうかも見て決める。 -/
  tooMuch : Nat → Bool → Bool

/-- `HostConfig` のうち、流れに関わるもの。範囲は `HostConfig.problem` が確かめる。 -/
structure Config where
  /-- 再起動の回数を数える期間 -/
  window      : Int
  maxRestarts : Nat
  backoff     : Array Int
  /-- 起動のときに渡す設定の数 -/
  entries     : Nat
  /-- topic の値の長さ (バイト) -/
  bytes       : Nat → Nat
  window_pos  : 0 < window
  backoff_pos : 0 < backoff.size

/-- 生きているインスタンス (`UiInstance`) -/
structure Live where
  /-- 何番目に作ったものか。古いものと取り違えないための番号 -/
  serial : Nat
  failed : Bool := false
  /-- 制限時間を設定してから、まだその 1 巡を終えていない -/
  armed  : Bool := true
  /-- 組み立て用の長い制限時間を設定した回数 -/
  long   : Nat := 0
  value  : Nat := 0
  subs   : UInt32 := 0
  err    : Err := .init
  sent   : Sent := .asked
  lost   : Bool := false
  count  : Nat := 0

/-- 進んでいる途中の処理が頼りにするもの。ゲームの関数の中から呼ばれた API が変えてはならない。 -/
structure Core where
  phase     : Phase := .uninit
  health    : Health := .running
  /-- 持っているインスタンス (`ui`) -/
  ui        : Option Nat := none
  gen       : Nat := 0
  /-- 今のインスタンスの begin_frame の回数 (`frameNo`) -/
  round     : Nat := 0
  opened    : Bool := false
  settled   : Bool := false
  broken    : Bool := false
  wantsNext : Bool := false
  /-- 数える期間の中で止まった時刻 (`restarts`) -/
  recent    : List Int := []
  retryAt   : Int := 0
  /-- 木がどの世代の UI のものか、次の snapshot がどの世代になるか、snapshot を待っているか (`RetainedTree`) -/
  treeGen   : Nat := 1
  treeNext  : Nat := 1
  treeWaits : Bool := true
  -- ここから下は、外の世界の側
  live      : Option Live := none
  /-- 片付けたか -/
  closed    : Bool := false
  /-- インスタンスを作ろうとした回数と、そのうちゲームが頼んだもの (`init` と `recycleUi`) -/
  made      : Nat := 0
  wanted    : Nat := 0
  /-- 制限時間を設定した回数 -/
  arms      : Nat := 0
  /-- UI が止まった時刻のすべて (新しい順) -/
  faults    : List Int := []

/-- ゲームの関数の中からでも変えてよいもの -/
structure Soft where
  recycleAsked : Bool := false
  needFull     : Bool := true
  resized      : Bool := false
  /-- 値がある topic と、今のインスタンスにまだ渡していない topic (`Topics`) -/
  stored       : UInt32 := 0
  pending      : UInt32 := 0
  /-- いまの木は、描ききれない画面か -/
  heavy        : Bool := false
  now          : Int := 0
  /-- 外の世界に聞いた回数、時計を読んだ回数 -/
  asked        : Nat := 0
  reads        : Nat := 0
  /-- 起きたことの要約 (突き合わせに使う) -/
  trace        : UInt64 := 0

structure State where
  core : Core := {}
  soft : Soft := {}

/-- 処理の結果。`raised` は、ゲームの関数が投げた例外が抜けてきたとき。`bad` は、してはならないことをしたとき。 -/
inductive Out (α : Type) where
  | ok (a : α) (s : State)
  | raised (s : State)
  | bad

def M (α : Type) : Type := State → Out α

instance : Monad M where
  pure a := fun s => .ok a s
  bind m f := fun s => match m s with
    | .ok a t => f a t
    | .raised t => .raised t
    | .bad => .bad

def look : M State := fun s => .ok s s
def core (f : Core → Core) : M Unit := fun s => .ok () { s with core := f s.core }
def soft (f : Soft → Soft) : M Unit := fun s => .ok () { s with soft := f s.soft }
def bad : M α := fun _ => .bad
def raise : M α := fun s => .raised s

/-- `try body finally last`。どちらの答えも返す。 -/
def both (body : M α) (last : M β) : M (α × β) := fun s => match body s with
  | .ok a t => match last t with
    | .ok b u => .ok (a, b) u
    | .raised u => .raised u
    | .bad => .bad
  | .raised t => match last t with
    | .ok _ u => .raised u
    | .raised u => .raised u
    | .bad => .bad
  | .bad => .bad

/-- `try body finally last` -/
def always (body : M α) (last : M Unit) : M α := do return (← both body last).1

/-- 要約に 1 つ足す。突き合わせにしか使わないので、証明の中では中身を見ない。 -/
opaque stir (trace : UInt64) (what : Nat) : UInt64 := mix (trace ^^^ UInt64.ofNat what)

/-- 起きたことを要約に足す。 -/
def note (what : Nat) : M Unit := soft fun s => { s with trace := stir s.trace what }

section
variable (w : World) (cfg : Config)

/-- 外の世界に聞く。 -/
def ask (what : Nat) : M Answer := fun s =>
  let a := w.answer s.soft.asked what
  .ok a { s with soft := { s.soft with
    asked := s.soft.asked + 1, now := s.soft.now + a.spent, trace := stir s.soft.trace what } }

/-- 時計を読む (`nowNs`)。 -/
def clock : M Int := fun s =>
  let t := s.soft.now + w.jump s.soft.reads
  .ok t { s with soft := { s.soft with now := t, reads := s.soft.reads + 1 } }

/-! ## インスタンス (`UiInstance`) -/

/-- `u` が生きていることを確かめて、その様子を読む。 -/
def alive (u : Nat) : M Live := fun s => match s.core.live with
  | some l => if l.serial = u then .ok l s else .bad
  | none => .bad

/-- `UiModule.instantiate`。制限時間は、作るときに設定される。 -/
def instantiate : M (Except Err Nat) := do
  let s ← look
  if s.core.closed || s.core.live.isSome then bad
  else
    let a ← ask w 10
    core fun c => { c with made := s.core.made + 1, live := if a.ok then some { serial := s.core.made + 1 } else none }
    return if a.ok then .ok (s.core.made + 1) else .error (if a.again then .fault else .init)

/-- wasm の関数を 1 つ呼ぶ。 -/
def call (u what : Nat) : M Bool := do
  let l ← alive u
  if l.failed || !l.armed then bad
  else
    let a ← ask w what
    core fun c => { c with live := some { l with
      failed := !a.ok, err := if a.again then .fault else .init, value := a.value, subs := a.subs, sent := a.sent, lost := a.lost, count := a.count } }
    return a.ok

/-- 出力を空にし、制限時間を設定し直す。 -/
def arm (u : Nat) (building : Bool) : M Unit := do
  let l ← alive u
  if l.failed then bad
  else
    note (if building then 21 else 20)
    core fun c => { c with arms := c.arms + 1, live := some { l with armed := true, long := if building then l.long + 1 else l.long } }

def close (u : Nat) : M Unit := do
  let _ ← alive u
  note 22
  core fun c => { c with live := none }

/-! ## `SolfegeHost` -/

variable (inner : Op → M Unit)

/-- ゲームの関数が、次々に API を呼ぶ。 -/
def acts : List Op → M Unit
  | [] => pure ()
  | op :: ops => do
    inner op
    acts ops

def act (what : Nat) : M Unit := do
  let a ← ask w what
  acts inner a.acts
  if a.raises then raise else pure ()

/-- ゲームの関数を呼ぶ。 -/
def tell (what : Nat) : M Unit := do
  let s ← look
  core fun c => { c with phase := .delivering }
  always (act w inner what) (core fun c => { c with phase := s.core.phase })

def lines (u : Nat) : Nat → M Unit
  | 0 => pure ()
  | n + 1 => do
    let _ ← alive u
    tell w inner 50
    lines u n

/-- 溜まったログを渡す。 -/
def logs (u : Nat) : M Unit := do
  let _ ← alive u
  let a ← ask w 49
  lines w inner u a.count

def dispose (u : Nat) : M Unit := always (logs w inner u) (close u)

/-- `old.foreach(dispose)` -/
def disposeOld : Option Nat → M Unit
  | none => pure ()
  | some u => dispose w inner u

def configure (u : Nat) : Nat → M (Option Err)
  | 0 => pure none
  | n + 1 => do
    let ok ← call w u 11
    let l ← alive u
    if !ok then return some l.err
    else if l.value ≤ 1 then configure u n
    else return some .init

/-- 動き出したインスタンスで、フレームを始められるようにする。 -/
def started : M Unit := do
  core fun c => { c with
    health := .running, round := 0, wantsNext := false, opened := false, settled := false, treeNext := c.gen, treeWaits := true
    live := c.live.map fun l => { l with armed := false } }
  soft fun s => { s with needFull := true, resized := false, pending := s.stored }

/-- `solfege_init` -/
def boot (u : Nat) : M (Option Err) := do
  let ok ← call w u 12
  let l ← alive u
  if !ok then return some l.err
  else if l.value ≠ 0 then return some .init
  else
    started
    logs w inner u
    return none

/-- 新しいインスタンスを作って solfege_init まで進める。`none` なら成功。 -/
def create (t0 : Int) : M (Option Err) := do
  core fun c => { c with health := .restarting, retryAt := t0, gen := if c.gen ≥ 0xffff then 1 else c.gen + 1 }
  match ← instantiate w with
  | .error e => return some e
  | .ok u =>
    core fun c => { c with ui := some u }
    match ← configure w u cfg.entries with
    | some e => return some e
    | none => boot w inner u

/-- `stopped` のうち、続けて作り直すまで。答えは、続けて作り直してよいか。 -/
def stop (e : Err) (t0 : Int) : M Bool := do
  let s ← look
  let recent := (t0 :: s.core.recent).filter fun t => t0 - t < cfg.window
  if h : recent.length = 0 then bad
  else
    core fun c => { c with ui := none, opened := false, broken := true, recent := recent, faults := t0 :: c.faults }
    soft fun s => { s with needFull := true }
    if cfg.maxRestarts < recent.length || !e.again then
      core fun c => { c with health := .stopped, treeWaits := true }
      disposeOld w inner s.core.ui
      tell w inner 40
      return false
    else
      let wait := cfg.backoff[min recent.length cfg.backoff.size - 1]'(by have := cfg.backoff_pos; omega)
      core fun c => { c with health := .restarting, retryAt := t0 + wait }
      disposeOld w inner s.core.ui
      tell w inner (41 + (cfg.maxRestarts - recent.length) * 256)
      return wait == 0

def restart (t0 : Int) : M Unit := do
  match ← create w cfg inner t0 with
  | none => pure ()
  | some e =>
    let t ← clock w
    let _ ← stop w cfg inner e t

def stopped (e : Err) (t0 : Int) : M Unit := do
  if ← stop w cfg inner e t0 then restart w cfg inner t0 else pure ()

/-- 失敗した呼び出しの理由を読んで、止める。 -/
def failed (u : Nat) : M Err := do
  let l ← alive u
  let t ← clock w
  stopped w cfg inner l.err t
  return l.err

/-- 木が今の UI のものか (`attached`) -/
def Core.attached (c : Core) : Bool := c.ui.isSome && c.settled && c.treeGen = c.gen

/-- 受け取った画面を出すのに、手間がかかりすぎた。 -/
def reject : M Unit := do
  let s ← look
  if s.core.phase = .idle && s.core.attached then
    let t ← clock w
    stopped w cfg inner .fault t
  else pure ()

def init : M (Except Err Nat) := do
  let s ← look
  if s.core.phase ≠ .uninit then return .error .state
  else
    core fun c => { c with phase := .idle, wanted := c.wanted + 1 }
    let t ← clock w
    match ← create w cfg inner t with
    | none => return .ok 0
    | some e =>
      if e.again then
        let t ← clock w
        stopped w cfg inner e t
        let s ← look
        return if s.core.health = .stopped then .error .givenUp else .ok 0
      else
        let s ← look
        core fun c => { c with ui := none, phase := .uninit, health := .running }
        disposeOld w inner s.core.ui
        return .error e

/-- 動いている UI に別れを告げて閉じる。 -/
def farewell : Option Nat → M Unit
  | none => pure ()
  | some u => do
    arm u false
    let _ ← call w u 13
    close u

/-- `SolfegeHost.shutdown` -/
def leave : M (Except Err Nat) := do
  let s ← look
  match s.core.phase with
  | .shutdown => return .error .shutdown
  | .inFrame | .delivering => return .error .state
  | _ =>
    farewell w s.core.ui
    core fun c => { c with ui := none, phase := .shutdown, treeWaits := true }
    return .ok 0

def closeOld : Option Nat → M Unit
  | none => pure ()
  | some u => close u

def recycleNow : M (Except Err Nat) := do
  soft fun s => { s with recycleAsked := false }
  let s ← look
  if s.core.health ≠ .running then return .ok 0
  else
    let t0 ← clock w
    closeOld s.core.ui
    core fun c => { c with ui := none, wanted := c.wanted + 1 }
    match ← create w cfg inner t0 with
    | none => return .ok 0
    | some e =>
      stopped w cfg inner e t0
      return .error e

def recycle : M (Except Err Nat) := do
  let s ← look
  match s.core.phase with
  | .uninit => return .error .state
  | .shutdown => return .error .shutdown
  | .idle => recycleNow w cfg inner
  | _ =>
    soft fun s => { s with recycleAsked := true }
    return .ok 0

def recycleIfAsked : M Unit := do
  let s ← look
  if s.soft.recycleAsked then
    let _ ← recycleNow w cfg inner
  else pure ()

def restartIfDue : M Unit := do
  let s ← look
  if s.core.health = .restarting then
    let t ← clock w
    if s.core.retryAt ≤ t then
      let t ← clock w
      restart w cfg inner t
    else pure ()
  else pure ()

def beginFrame : M (Except Err Nat) := do
  let s ← look
  match s.core.phase with
  | .idle =>
    core fun c => { c with opened := false, broken := false }
    recycleIfAsked w cfg inner
    restartIfDue w cfg inner
    core fun c => { c with phase := .inFrame }
    return .ok 0
  | .shutdown => return .error .shutdown
  | _ => return .error .state

/-- このフレームでまだ呼んでいなければ、solfege_begin_frame を呼ぶ。 -/
def openFrame (u : Nat) : M Bool := do
  let s ← look
  if s.core.opened then return true
  else
    arm u (!s.core.settled && s.core.round < 2)
    core fun c => { c with round := c.round + 1 }
    let ok ← call w u (if s.soft.needFull then 15 else 14)
    core fun c => { c with opened := ok }
    return ok

/-- 前が成功していたら、続ける (`&&`)。 -/
def next (ok : Bool) (m : M Bool) : M Bool := if ok then m else pure false

def event : M (Except Err Nat) := do
  let s ← look
  match s.core.phase with
  | .inFrame =>
    match s.core.ui with
    | none => return .ok 0
    | some u =>
      if s.core.broken then return .ok 0
      else
        let ok ← openFrame w u
        let ok ← next ok (call w u 16)
        if ok then
          let l ← alive u
          return .ok (l.value % 2)
        else return .error (← failed w cfg inner u)
  | .shutdown => return .error .shutdown
  | _ => return .error .state

/-- 面の大きさが変わっていれば知らせる。 -/
def fitted (u : Nat) : M Bool := do
  let s ← look
  if s.soft.resized then
    soft fun s => { s with resized := false }
    call w u 18
  else return true

/-- 値の n 語め以降を、4 語ずつ渡す。 -/
def chunks (u : Nat) : Nat → M Bool
  | 0 => call w u 25
  | n + 1 => do
    let ok ← call w u 24
    next ok (chunks u n)

/-- topic を 1 つ渡す (`Topics.send`)。 -/
def send (u t : Nat) : M Bool := do
  if cfg.bytes t = 24 then call w u (26 + 256 * t)
  else
    let ok ← call w u (23 + 256 * t)
    let l ← alive u
    if ok && (l.value = 0 || l.value = 3) then chunks w u ((cfg.bytes t + 31) / 32) else return ok

/-- 渡していない topic を、番号の小さい順に渡す (`Topics.flush`)。n は残りの番号の数。 -/
def flush (u : Nat) (rest : UInt32) : Nat → M Bool
  | 0 => pure true
  | n + 1 => do
    let bit : UInt32 := 1 <<< UInt32.ofNat (31 - n)
    if rest &&& bit = 0 then flush u rest n
    else
      let ok ← send w cfg u (31 - n)
      if ok then
        soft fun s => { s with pending := s.pending &&& ~~~bit }
        flush u rest n
      else return false

def flushAll (u : Nat) : M Bool := do
  let l ← alive u
  let s ← look
  flush w cfg u (s.soft.pending &&& l.subs) 32

/-- 送ってきたイベントを、1 つずつゲームに渡す。 -/
def notices (u : Nat) (i : Nat) : Nat → M Unit
  | 0 => pure ()
  | n + 1 => do
    let _ ← alive u
    tell w inner (51 + i % 3)
    notices u (i + 1) n

def deliver (u : Nat) : M Unit := do
  logs w inner u
  let l ← alive u
  notices w inner u 0 l.count

/-- `RetainedTree.apply`。中身は `Tree` で別に証明した。ここでは、受け入れたか、木がどの世代のものになったかだけを見る。 -/
def applyTree (full : Bool) (sent : Sent) : M Bool := do
  let s ← look
  let snapshot := match sent with | .snapshot => true | .asked | .heavy => full | _ => false
  let delta := match sent with | .delta => true | .asked | .heavy => !full | _ => false
  if snapshot then
    core fun c => { c with treeGen := c.treeNext, treeWaits := false }
    soft fun s => { s with heavy := sent matches .heavy }
    return true
  else if delta && !s.core.treeWaits then return true
  else match sent with
    | .nothing => return true
    | _ =>
      core fun c => { c with treeWaits := true }
      return false

/-- `FrameInfo` (パッチの数を除く) -/
structure Info where
  next      : Bool := false
  ran       : Bool := false
  snapshot  : Bool := false
  discarded : Bool := false
  events    : Nat := 0

/-- 1 巡のうち、wasm を呼ぶところ -/
def ask1 (u : Nat) : M Bool := do
  let ok ← openFrame w u
  let ok ← next ok (fitted w u)
  let ok ← next ok (flushAll w cfg u)
  let ok ← next ok (call w u 17)
  core fun c => { c with opened := false, live := c.live.map fun l => { l with armed := false } }
  return ok

/-- 受け取った 1 巡ぶんを使う (`run` の後半)。答えの 1 つめは、同じフレームでもう 1 巡するか。 -/
def take (u : Nat) (second : Bool) : M (Except Err (Bool × Info)) := do
  let l ← alive u
  let s ← look
  if l.lost then
    if s.soft.needFull then
      let t ← clock w
      stopped w cfg inner .overflow t
      return .error .overflow
    else
      soft fun s => { s with needFull := true }
      core fun c => { c with wantsNext := true, settled := true }
      deliver w inner u
      return .ok (false, { next := true, ran := true, events := l.count, discarded := true })
  else
    let ok ← applyTree s.soft.needFull l.sent
    if !ok then
      let t ← clock w
      stopped w cfg inner .patch t
      return .error .patch
    else
      let fresh := s.soft.pending &&& l.subs ≠ 0
      soft fun s => { s with needFull := false }
      core fun c => { c with wantsNext := l.value % 2 = 1 || (second && fresh) }
      deliver w inner u
      if fresh && !second then return .ok (true, { snapshot := s.soft.needFull, events := l.count })
      else
        core fun c => { c with settled := true }
        return .ok (false, { next := l.value % 2 = 1 || (second && fresh), ran := true, snapshot := s.soft.needFull, events := l.count })

def turn (u : Nat) (second : Bool) : M (Except Err (Bool × Info)) := do
  let ok ← ask1 w cfg u
  if ok then take w cfg inner u second else return .error (← failed w cfg inner u)

def run (u : Nat) : M (Except Err Info) := do
  match ← turn w cfg inner u false with
  | .error e => return .error e
  | .ok (false, i) => return .ok i
  | .ok (true, i) =>
    match ← turn w cfg inner u true with
    | .error e => return .error e
    | .ok (_, j) => return .ok { j with snapshot := j.snapshot || i.snapshot, events := j.events + i.events }

/-- `SolfegeHost.endFrame` の、フレームの中での仕事 -/
def finish : M (Except Err Info) := do
  let s ← look
  match s.core.ui with
  | none => return .ok { next := s.core.health = .restarting, discarded := s.core.broken }
  | some u =>
    let l ← alive u
    if s.core.opened || s.soft.needFull || s.core.wantsNext || s.soft.resized || s.soft.pending &&& l.subs ≠ 0 then run w cfg inner u
    else return .ok {}

/-! ## `Solfege` -/

/-- フォント・レイアウト・GPU のどれかを使う。 -/
def use : M Unit := do
  let s ← look
  if s.core.closed then bad else pure ()

def judge (ok : Bool) : M Unit := if ok then pure () else reject w cfg inner

/-- 場面 → アップロード (`show`)。答えは、上限の内側で描けたか。 -/
def picture : M Bool := do
  use
  note 31
  let s ← look
  -- UI を諦めた後は、木ではなく、お知らせを描く
  let over := s.core.health ≠ .stopped && w.tooMuch s.soft.asked s.soft.heavy
  judge w cfg inner !over
  return !over

/-- レイアウト → 場面 → アップロード (`present`)。答えは、どれも上限の内側で終わったか。 -/
def present : M Bool := do
  use
  let a ← ask w 30
  -- 断るときにゲームの関数の例外が抜けてきても、残りは済ませる
  let r ← both (judge w cfg inner a.ok) (picture w cfg inner)
  return a.ok && r.2

def endFrame : M (Except Err Info) := do
  let s ← look
  match s.core.phase with
  | .inFrame =>
    -- ゲームの関数の例外が抜けていくときも、画面は用意する
    let r ← both (always (finish w cfg inner) (core fun c => { c with phase := .idle })) (present w cfg inner)
    return match r.1 with
      | .error e => .error e
      | .ok i => if r.2 then .ok i else .error .fault
  | .shutdown => return .error .shutdown
  | _ => return .error .state

/-- `Solfege.shutdown`。host が片付いたら、ほかの資源も解放する。 -/
def shutdown : M (Except Err Nat) := do
  match ← leave w with
  | .error e => return .error e
  | .ok n =>
    use
    note 60
    core fun c => { c with closed := true }
    return .ok n

def draw : M (Except Err Nat) := do
  let s ← look
  if s.core.phase = .shutdown then return .error .shutdown
  else
    use
    return .ok 0

def resize (good other : Bool) : M (Except Err Nat) := do
  let s ← look
  if s.core.phase = .shutdown then return .error .shutdown
  else if good then
    soft fun s => { s with resized := s.resized || other }
    return .ok 0
  else return .error .init

/-- `Topics.put`。毎回違う値を入れる。 -/
def put (t : Nat) : M (Except Err Nat) := do
  let bit : UInt32 := 1 <<< UInt32.ofNat (t % 32)
  soft fun s => { s with stored := s.stored ||| bit, pending := s.pending ||| bit }
  return .ok 0

def Err.code : Err → Nat
  | .state => 1 | .shutdown => 2 | .init => 3 | .fault => 4 | .patch => 5 | .overflow => 6 | .givenUp => 7

/-- API の答えを要約に足す。 -/
def result : Except Err Nat → M Unit
  | .error e => note (64 + e.code)
  | .ok n => note (128 + n)

def Info.code (i : Info) : Nat :=
  i.next.toNat + 2 * i.ran.toNat + 4 * i.snapshot.toNat + 8 * i.discarded.toNat + 16 * i.events

/-- API を 1 つ呼ぶ。 -/
def step1 : Op → M Unit
  | .init => do result (← init w cfg inner)
  | .shutdown => do result (← shutdown w)
  | .recycle => do result (← recycle w cfg inner)
  | .beginFrame => do result (← beginFrame w cfg inner)
  | .event => do result (← event w cfg inner)
  | .endFrame => do result ((← endFrame w cfg inner).map Info.code)
  | .draw => do result (← draw)
  | .resize good other => do result (← resize good other)
  | .resync => soft fun s => { s with needFull := true }
  | .put t => do result (← put t)

end

/-- ゲームの関数の中から呼ばれたものも、同じ関数で表す。`depth` は、その深さの上限。 -/
def step (w : World) (cfg : Config) : Nat → Op → M Unit
  | 0 => step1 w cfg fun _ => pure ()
  | depth + 1 => step1 w cfg (step w cfg depth)

/-- 次々に API を呼ぶ。ゲームの関数が投げた例外は、呼んだ所で受け止める。`none` なら、してはならないことをした。 -/
def play (w : World) (cfg : Config) (depth : Nat) : List Op → State → Option State
  | [], s => some s
  | op :: ops, s => match step w cfg depth op s with
    | .ok _ t => play w cfg depth ops t
    | .raised t => play w cfg depth ops { t with soft := { t.soft with trace := stir t.soft.trace 99 } }
    | .bad => none

end Solfege.Host
