import Solfege.Shaping
import Solfege.LinesProof
/-!
# 文字列の分割の証明

`shape_ok` が結論。前提は、文字列が検査 (`Utf8.isValid`) を通っていること、フォントの表が正しいこと (`Fonts.Ok`)、HarfBuzz が
約束を守ること (`Engine.Fair`)。
-/
namespace Solfege.Shaping

open Lines (Length Shaped Step loop put loop_ok isStart isBreak code)
open Chars

/-! ## フォントの表 -/

/-- 読み込み済みの番号か -/
def Fonts.Has (f : Fonts) (i : Nat) : Prop := f.loaded[i]? = some true

structure Fonts.Ok (f : Fonts) : Prop where
  loaded  : f.loaded.size = slots
  ascii   : f.ascii.size = slots
  order   : ∀ i ∈ f.order, f.Has i
  builtin : builtin ∈ f.order
  /-- 1 文字のために調べるフォントの数 -/
  few     : f.order.size ≤ slots

theorem Fonts.Ok.lt {f : Fonts} (h : f.Ok) (hi : f.Has i) : i < slots := by
  unfold Fonts.Has at hi
  rw [← h.loaded]
  false_or_by_contra
  rw [Array.getElem?_eq_none (by omega)] at hi; cases hi

theorem Fonts.new_ok (ascii : Bool) : (Fonts.new ascii).Ok := by
  refine ⟨by simp [Fonts.new, slots, Shaping.builtin], by simp [Fonts.new, slots, Shaping.builtin], ?_, by simp [Fonts.new], by simp [Fonts.new, slots]⟩
  intro i hi
  simp only [Fonts.new, Array.mem_singleton] at hi
  subst hi
  unfold Fonts.Has Fonts.new
  rw [Array.getElem?_push, ite_eq_left (by simp)]

/-- **読み込みを何度くり返しても、表は正しいまま。** -/
theorem Fonts.load_ok {f : Fonts} (h : f.Ok) (font : Nat) (ascii : Bool) :
    ∃ f', f.load font ascii = some f' ∧ f'.Ok ∧ (∀ i, f.Has i → f'.Has i) ∧ (font < Shaping.builtin → f'.Has font) := by
  unfold Fonts.load
  by_cases h1 : font < Shaping.builtin
  · rw [ite_eq_left h1]
    have l0 : font < slots := by unfold slots; unfold Shaping.builtin at h1; omega
    have l1 : font < f.loaded.size := h.loaded ▸ l0
    have l2 : font < f.ascii.size := h.ascii ▸ l0
    simp only [put, dite_eq_left l1, dite_eq_left l2, Option.bind_eq_bind, Option.bind_some]
    have keep : ∀ i, f.Has i → (f.loaded.set font true l1)[i]? = some true := by
      intro i hi
      unfold Fonts.Has at hi
      rw [Array.getElem?_set]; split
      · rfl
      · exact hi
    refine ⟨_, rfl, ⟨by simp [h.loaded], by simp [h.ascii], ?_, ?_, ?_⟩, keep, fun _ => ?_⟩
    · intro i hi
      show (f.loaded.set font true l1)[i]? = some true
      exact of_decide_eq_true (Array.mem_filter.1 hi).2
    · refine Array.mem_filter.2 ⟨by simp [slots, Shaping.builtin], decide_eq_true (keep _ (h.order _ h.builtin))⟩
    · refine Nat.le_trans (Array.size_filter_le ..) (by simp)
    · simp [Fonts.Has]
  · rw [ite_eq_right h1]
    exact ⟨f, rfl, h, fun _ => id, fun h2 => absurd h2 h1⟩

/-- **UI がどの番号 (0〜255) を選んでも、使うのは読み込み済みのもの。** -/
theorem Fonts.resolve_ok {f : Fonts} (h : f.Ok) (hi : font < slots) : ∃ i, f.resolve font = some i ∧ f.Has i := by
  have l : font < f.loaded.size := by rw [h.loaded]; exact hi
  have hp : 0 < f.order.size := Array.size_pos_of_mem h.builtin
  unfold Fonts.resolve
  rw [Array.getElem?_eq_getElem l]
  simp only [Option.bind_eq_bind, Option.bind_some]
  split
  · rename_i e; exact ⟨font, rfl, by unfold Fonts.Has; rw [Array.getElem?_eq_getElem l, e]⟩
  · exact ⟨_, Array.getElem?_eq_getElem hp, h.order _ (Array.getElem_mem hp)⟩

theorem Fonts.pick_ok {f : Fonts} (h : f.Ok) (e : Engine F) (hf : f.Has font) (cp : UInt32) : f.Has (f.pick e font cp) := by
  unfold Fonts.pick
  generalize (if isControl cp then 32 else cp) = c
  show f.Has (if e.covers font c then font else (f.order.find? fun i => e.covers i c).getD font)
  by_cases h1 : e.covers font c
  · rw [ite_eq_left h1]; exact hf
  · rw [ite_eq_right h1]
    cases hx : f.order.find? fun i => e.covers i c with
    | none => exact hf
    | some i => exact h.order i (Array.mem_of_find?_eq_some hx)

/-! ## HarfBuzz に渡す範囲 -/

/-- HarfBuzz の約束: まとまりの位置は、どれも、渡した範囲の中の文字の先頭。字形の数は、範囲のバイト数の grow 倍まで
(grow は、フォントの字形の置き換え方で決まる)。 -/
def Engine.Fair (grow : Nat) (e : Engine F) : Prop :=
  ∀ font script b start stop ligatures, Edge b start → Edge b stop → start < stop →
    (∀ g ∈ e.shape font script b start stop ligatures, start ≤ g.cluster ∧ g.cluster < stop ∧ Edge b g.cluster) ∧
      (e.shape font script b start stop ligatures).size ≤ grow * (stop - start)

/-- start から i まで 1 文字ずつ進み、その間に、飛ばされる文字は `maxIgnored` 個より続かない。k は、終わりに続いている数。 -/
inductive Calm (b : ByteArray) (start : Nat) : Nat → Nat → Prop
  | nil  : Calm b start start 0
  | on   : Calm b start i k → isIgnorable (chr b i) = false → Calm b start (i + size b i) 0
  | skip : Calm b start i k → isIgnorable (chr b i) = true → k < maxIgnored → Calm b start (i + size b i) (k + 1)

/-- 渡してよい範囲 -/
structure Call.Ok (fonts : Fonts) (b : ByteArray) (c : Call) : Prop where
  some  : c.start < c.stop
  start : Edge b c.start
  stop  : Edge b c.stop
  font  : fonts.Has c.font
  calm  : ∃ k, Calm b c.start c.stop k

/-- 範囲は、lo から hi までの中で、前から順に並び、重ならない。 -/
def Row : List Call → Nat → Nat → Prop
  | [], lo, hi => lo ≤ hi
  | c :: cs, lo, hi => lo ≤ c.start ∧ c.start < c.stop ∧ Row cs c.stop hi

theorem Row.wider : ∀ {cs : List Call} {lo hi hi' : Nat}, Row cs lo hi → hi ≤ hi' → Row cs lo hi'
  | [], _, _, _, h, h1 => Nat.le_trans h h1
  | _ :: _, _, _, _, h, h1 => ⟨h.1, h.2.1, h.2.2.wider h1⟩

theorem Row.push : ∀ {cs : List Call} {lo hi : Nat} {c : Call}, Row cs lo hi → hi ≤ c.start → c.start < c.stop → Row (cs ++ [c]) lo c.stop
  | [], _, _, _, h, h1, h2 => ⟨Nat.le_trans h h1, h2, Nat.le_refl _⟩
  | _ :: _, _, _, _, h, h1, h2 => ⟨h.1, h.2.1, h.2.2.push h1 h2⟩

/-- 渡した範囲の長さの和 -/
def total : List Call → Nat
  | [] => 0
  | c :: cs => (c.stop - c.start) + total cs

theorem total_push : ∀ (cs : List Call) (c : Call), total (cs ++ [c]) = total cs + (c.stop - c.start)
  | [], _ => by simp [total]
  | d :: cs, c => by simp only [List.cons_append, total, total_push cs c]; omega

/-- 渡す回数も、渡すバイト数も、文字列の長さまで。 -/
theorem Row.total_le : ∀ {cs : List Call} {lo hi : Nat}, Row cs lo hi → total cs + lo ≤ hi ∧ cs.length ≤ total cs
  | [], _, _, h => by unfold Row at h; simp only [total, List.length_nil]; omega
  | c :: _, _, _, h => by
    have := h.2.2.total_le; have := h.1; have := h.2.1; simp only [total, List.length_cons]; omega

/-! ## 字形の印 -/

theorem and_bit (c : UInt32) (k : Nat) (hk : k < 32) : (c &&& UInt32.ofNat (2 ^ k) != 0) = c.toNat.testBit k := by
  have h1 : (UInt32.ofNat (2 ^ k)).toNat = 2 ^ k := by
    rw [UInt32.toNat_ofNat', Nat.mod_eq_of_lt (Nat.pow_lt_pow_right (by decide) hk)]
  have h2 : (c &&& UInt32.ofNat (2 ^ k) = 0) ↔ c.toNat.testBit k = false := by
    rw [← UInt32.toNat_inj, UInt32.toNat_and, h1]
    constructor
    · intro h
      have := congrArg (fun n => n.testBit k) h
      simpa [Nat.testBit_two_pow_self] using this
    · intro h
      apply Nat.eq_of_testBit_eq
      intro i
      simp only [Nat.testBit_and, Nat.testBit_two_pow]
      by_cases e : k = i
      · subst e; simp [h]
      · simp [e]
  cases ht : c.toNat.testBit k <;> simp [ht] at h2 ⊢ <;> exact h2

theorem isStart_eq (c : UInt32) : isStart c = c.toNat.testBit 29 := and_bit c 29 (by decide)
theorem isBreak_eq (c : UInt32) : isBreak c = c.toNat.testBit 30 := and_bit c 30 (by decide)

/-- 行を分けてよいのは、まとまりの先頭だけ。 -/
def Fine (c : UInt32) : Prop := isBreak c → isStart c

/-- 字形の番号とフォントを詰めたものに、印は付いていない。 -/
theorem codeOf_fine (id : UInt32) (h : font < slots) : Fine (codeOf id font) := by
  intro hb
  rw [isBreak_eq] at hb
  have h1 : (id &&& (0xfffff : UInt32)).toNat < 2 ^ 30 := by
    rw [UInt32.toNat_and]
    exact Nat.lt_of_le_of_lt Nat.and_le_right (by decide)
  have h2 : (UInt32.ofNat font <<< (20 : UInt32)).toNat < 2 ^ 30 := by
    unfold slots at h
    rw [UInt32.toNat_shiftLeft, UInt32.toNat_ofNat', Nat.mod_eq_of_lt (show font < 2 ^ 32 by omega), Nat.shiftLeft_eq]
    refine Nat.lt_of_le_of_lt (Nat.mod_le _ _) ?_
    simp only [UInt32.reduceToNat, Nat.reduceMod, Nat.reducePow]; omega
  have h3 : (codeOf id font).toNat < 2 ^ 30 := by
    unfold codeOf; rw [UInt32.toNat_or]; exact Nat.or_lt_two_pow h1 h2
  rw [Nat.testBit_lt_two_pow h3] at hb; cases hb

/-- 印を付けたものには、必ず「先頭」の印がある。 -/
theorem flags_fine (c : UInt32) (inside : Bool) (last cp : UInt32) : Fine (c ||| flags inside last cp) := by
  intro _
  rw [isStart_eq, flags, UInt32.toNat_or, UInt32.toNat_or, Nat.testBit_or, Nat.testBit_or,
    show Nat.testBit (0x20000000 : UInt32).toNat 29 = true by decide]
  simp

/-! ## 溜めた字形 -/

/-- 溜めた字形について、いつでも成り立っていること。hi は、渡した範囲の終わり。 -/
structure Buf.Ok (grow : Nat) (fonts : Fonts) (b : ByteArray) (hi : Nat) (o : Buf F) : Prop where
  codes : o.codes.size = o.glyphs.size
  fine  : ∀ c ∈ o.codes, Fine c
  calls : ∀ c ∈ o.calls, c.Ok fonts b
  row   : Row o.calls.toList 0 hi
  few   : o.glyphs.size ≤ grow * total o.calls.toList

/-- first 番目から後ろの字形のまとまりは、どれも lo から hi までの中の文字の先頭にある。 -/
def Within (b : ByteArray) (first lo hi : Nat) (gs : Array (Glyph F)) : Prop :=
  ∀ i x, first ≤ i → gs[i]? = some x → lo ≤ x.cluster ∧ x.cluster < hi ∧ Edge b x.cluster

theorem Buf.Ok.wider {o : Buf F} (h : o.Ok grow fonts b hi) (h1 : hi ≤ hi') : o.Ok grow fonts b hi' :=
  ⟨h.codes, h.fine, h.calls, h.row.wider h1, h.few⟩

theorem run_ok {e : Engine F} (he : e.Fair grow) {fonts : Fonts} (hf : fonts.Ok) {b : ByteArray} (ligatures : Bool) (script : UInt32)
    {o : Buf F} (h : o.Ok grow fonts b hi) (hw : Within b first lo hi' o.glyphs) (h1 : hi ≤ start) (h2 : lo ≤ start) (h3 : hi' ≤ stop)
    (c : Call.Ok fonts b ⟨font, script', start, stop⟩) :
    let r := run e b ligatures font script start stop o
    r.Ok grow fonts b stop ∧ Within b first lo stop r.glyphs ∧ o.glyphs.size ≤ r.glyphs.size ∧ r.work + o.glyphs.size = o.work + r.glyphs.size := by
  intro r
  obtain ⟨hg, hk⟩ := he font (if script = undecided then latin else script) b start stop ligatures c.start c.stop c.some
  refine ⟨⟨?_, ?_, ?_, ?_, ?_⟩, ?_, ?_, ?_⟩
  · simp [r, run, h.codes]
  · intro x hx
    rcases Array.mem_append.1 (show x ∈ o.codes ++ _ from hx) with hx | hx
    · exact h.fine x hx
    · obtain ⟨g, -, rfl⟩ := Array.mem_map.1 hx
      exact codeOf_fine _ (hf.lt c.font)
  · intro x hx
    rcases Array.mem_push.1 (show x ∈ o.calls.push _ from hx) with hx | rfl
    · exact h.calls x hx
    · exact ⟨c.some, c.start, c.stop, c.font, c.calm⟩
  · show Row (o.calls.push _).toList 0 stop
    rw [Array.toList_push]
    exact h.row.push h1 c.some
  · show (o.glyphs ++ _).size ≤ grow * total (o.calls.push _).toList
    rw [Array.toList_push, total_push, Nat.mul_add, Array.size_append]
    exact Nat.add_le_add h.few hk
  · intro i x hi hx
    have hx : (o.glyphs ++ e.shape font (if script = undecided then latin else script) b start stop ligatures)[i]? = some x := hx
    rw [Array.getElem?_append] at hx
    split at hx
    · have := hw i x hi hx
      exact ⟨this.1, by omega, this.2.2⟩
    · have := hg x (Array.mem_of_getElem? hx)
      exact ⟨by omega, this.2.1, this.2.2⟩
  · simp [r, run]
  · simp [r, run]; omega

/-! ## 分ける -/

/-- `split` の途中で成り立っていること。lo は段落の先頭、c は 1 文字あたりの手間。 -/
structure Scanning (grow : Nat) (fonts : Fonts) (b : ByteArray) (first lo w0 c : Nat) (w : Scan) (o : Buf F) : Prop where
  start  : Edge b w.start
  i      : Edge b w.i
  low    : lo ≤ w.start
  le     : w.start ≤ w.i
  font   : ∀ f, w.font = some f → fonts.Has f
  empty  : w.font = none → w.i = lo ∧ w.ignored = 0
  calm   : Calm b w.start w.i w.ignored
  few    : w.ignored ≤ maxIgnored
  ok     : o.Ok grow fonts b w.start
  within : Within b first lo w.start o.glyphs
  mono   : first ≤ o.glyphs.size
  work   : o.work + first ≤ w0 + o.glyphs.size + c * (w.i - lo)

theorem Scanning.cut {e : Engine F} (he : e.Fair grow) {fonts : Fonts} (hf : fonts.Ok) {b : ByteArray} (ligatures : Bool)
    {w : Scan} {o : Buf F} (h : Scanning grow fonts b first lo w0 c w o) (hs : ∀ f, w.font = some f → w.start < w.i) (g : Nat) (k : UInt32) (skip : Bool) :
    let r := w.cut e b ligatures g k skip o
    Scanning grow fonts b first lo w0 c r.1 r.2 ∧ r.1.i = w.i ∧ (skip = true → r.1.ignored < maxIgnored) := by
  intro r
  cases hw : w.font with
  | none =>
    have hr : r = (w, o) := by simp only [r, Scan.cut, hw]
    rw [hr]
    exact ⟨h, rfl, fun _ => by rw [(h.empty hw).2]; decide⟩
  | some f =>
    by_cases h1 : g ≠ f ∨ (k ≠ undecided ∧ w.script ≠ undecided ∧ k ≠ w.script) ∨ (skip = true ∧ w.ignored = maxIgnored)
    · have hr : r = ({ w with start := w.i, script := undecided, ignored := 0 }, run e b ligatures f w.script w.start w.i o) := by
        simp only [r, Scan.cut, hw]; exact ite_eq_left h1
      rw [hr]
      have hlt := hs f hw
      have hq := run_ok he hf ligatures w.script h.ok h.within (Nat.le_refl _) h.low (Nat.le_of_lt hlt)
        (script' := w.script) ⟨hlt, h.start, h.i, h.font f hw, w.ignored, h.calm⟩
      have hm := h.mono
      have hk := h.work
      have hle := h.le
      have hlo := h.low
      refine ⟨⟨h.i, h.i, by simp only; omega, Nat.le_refl _, h.font, fun e => ⟨(h.empty e).1, rfl⟩, .nil, Nat.zero_le _, hq.1, hq.2.1, Nat.le_trans hm hq.2.2.1, ?_⟩, rfl,
        fun _ => (by decide : 0 < maxIgnored)⟩
      have := hq.2.2.2
      simp only at this ⊢; omega
    · have hr : r = (w, o) := by simp only [r, Scan.cut, hw]; exact ite_eq_right h1
      rw [hr]
      refine ⟨h, rfl, fun hk => ?_⟩
      have := h.few
      have : w.ignored ≠ maxIgnored := fun e => h1 (Or.inr (Or.inr ⟨hk, e⟩))
      show w.ignored < maxIgnored
      omega

theorem choose_ok {fonts : Fonts} (hf : fonts.Ok) (e : Engine F) (w : Scan) (hw : ∀ f, w.font = some f → fonts.Has f) (hl : fonts.Has font)
    (cp s : UInt32) : fonts.Has (w.choose e fonts font cp s) := by
  unfold Scan.choose
  cases h : w.font with
  | none => exact Fonts.pick_ok hf e hl cp
  | some f =>
    show fonts.Has (if s == inherited || isAttached cp then f else fonts.pick e font cp)
    split
    · exact hw f h
    · exact Fonts.pick_ok hf e hl cp

theorem Scanning.take {fonts : Fonts} {b : ByteArray} {w : Scan} {o : Buf F} (h : Scanning grow fonts b first lo w0 c w o) (hi : w.i < b.size)
    (hg : fonts.Has g) (k : UInt32) (skip : Bool) (hk : skip = isIgnorable (chr b w.i)) (hn : skip = true → w.ignored < maxIgnored)
    (hc : o'.work = o.work + c) (h1 : o'.glyphs = o.glyphs) (h2 : o'.codes = o.codes) (h3 : o'.calls = o.calls) :
    Scanning grow fonts b first lo w0 c (w.take g k skip (size b w.i)) o' := by
  have hp := size_pos b w.i
  have := h.le
  have := h.low
  refine ⟨h.start, (h.i.on hi).2, h.low, (by simp only [Scan.take]; omega), (fun f e => by cases e; exact hg), (fun e => by cases e), ?_, ?_,
    ⟨(by rw [h1, h2]; exact h.ok.codes), (by rw [h2]; exact h.ok.fine), (by rw [h3]; exact h.ok.calls), (by rw [h3]; exact h.ok.row), (by rw [h1, h3]; exact h.ok.few)⟩,
    (by rw [h1]; exact h.within), (by rw [h1]; exact h.mono), ?_⟩
  · simp only [Scan.take]
    cases hs : skip with
    | false => exact .on h.calm (by rw [← hk, hs])
    | true => exact .skip h.calm (by rw [← hk, hs]) (hn hs)
  · simp only [Scan.take]
    cases hs : skip with
    | false => exact Nat.zero_le _
    | true => exact hn hs
  · have h4 := h.work
    have h5 : c * (w.i - lo) + c ≤ c * (w.i + size b w.i - lo) := by
      rw [← Nat.mul_succ]; exact Nat.mul_le_mul_left c (by omega)
    simp only [Scan.take]
    rw [hc, h1]; omega

theorem cut_work (w : Scan) (e : Engine F) (b : ByteArray) (ligatures : Bool) (g : Nat) (k : UInt32) (skip : Bool) (o : Buf F) (c : Nat) :
    w.cut e b ligatures g k skip { o with work := o.work + c } =
      ((w.cut e b ligatures g k skip o).1, { (w.cut e b ligatures g k skip o).2 with work := (w.cut e b ligatures g k skip o).2.work + c }) := by
  unfold Scan.cut
  cases w.font with
  | none => rfl
  | some f =>
    simp only
    split
    · simp only [run, Nat.add_right_comm]
    · rfl

/-- `split` のループの不変量 -/
structure Splitting (grow : Nat) (fonts : Fonts) (b : ByteArray) (first lo w0 c stop : Nat) (s : Scan × Buf F) : Prop where
  scan : Scanning grow fonts b first lo w0 c s.1 s.2
  some : ∀ f, s.1.font = some f → s.1.start < s.1.i
  stop : s.1.i ≤ stop

theorem splitStep_ok {e : Engine F} (he : e.Fair grow) {fonts : Fonts} (hf : fonts.Ok) {b : ByteArray} (ligatures : Bool) (hl : fonts.Has font)
    {stop : Nat} (h2 : Edge b stop) (s : Scan × Buf F) (h : Splitting grow fonts b first lo w0 (fonts.order.size + 2) stop s) :
    ∃ x, splitStep e fonts b ligatures font stop s = some x ∧ match x with
      | .go t => Splitting grow fonts b first lo w0 (fonts.order.size + 2) stop t ∧ stop - t.1.i < stop - s.1.i
      | .done r => Splitting grow fonts b first lo w0 (fonts.order.size + 2) stop r ∧ r.1.i = stop := by
  obtain ⟨w, r⟩ := s
  obtain ⟨hS, hs, hi⟩ := h
  simp only at hS hs hi
  by_cases hlt : w.i < stop
  · have hsz : w.i < b.size := by have := h2.1; omega
    simp only [splitStep, ite_eq_left hlt, charAt_ok hS.i hsz, charLen_eq hsz, Option.bind_eq_bind, Option.bind_some, cut_work]
    have hG : fonts.Has (w.choose e fonts font (chr b w.i) (e.script (chr b w.i))) := choose_ok hf e w hS.font hl _ _
    generalize w.choose e fonts font (chr b w.i) (e.script (chr b w.i)) = g at hG ⊢
    generalize group (e.script (chr b w.i)) = k
    have hc := hS.cut he hf ligatures hs g k (isIgnorable (chr b w.i))
    generalize w.cut e b ligatures g k (isIgnorable (chr b w.i)) r = q at hc ⊢
    obtain ⟨hq, hqi, hqn⟩ := hc
    rw [← hqi] at hsz hqn hlt ⊢
    have ht := hq.take hsz hG k (isIgnorable (chr b q.1.i)) rfl hqn (o' := { q.2 with work := q.2.work + (fonts.order.size + 2) }) rfl rfl rfl rfl
    have hh := hq.i.skip hlt h2
    have hp := size_pos b q.1.i
    have := hq.le
    refine ⟨_, rfl, ⟨ht, fun f _ => ?_, ?_⟩, ?_⟩
    · show q.1.start < q.1.i + size b q.1.i; omega
    · exact hh.1
    · show stop - (q.1.i + size b q.1.i) < stop - q.1.i; omega
  · refine ⟨.done (w, r), ?_, ⟨hS, hs, hi⟩, ?_⟩
    · exact ite_eq_right hlt
    · show w.i = stop; omega

/-- **段落を分けて渡した範囲は、どれも渡してよいもので、字形のまとまりは、その段落の中の文字の先頭にある。** -/
theorem splitAll_ok {e : Engine F} (he : e.Fair grow) {fonts : Fonts} (hf : fonts.Ok) {b : ByteArray} (ligatures : Bool) (hl : fonts.Has font)
    {start stop : Nat} (h1 : Edge b start) (h2 : Edge b stop) (h3 : start < stop) {o : Buf F} (h : o.Ok grow fonts b start) :
    ∃ o', splitAll e fonts b ligatures font start stop o = some o' ∧ o'.Ok grow fonts b stop ∧ Within b o.glyphs.size start stop o'.glyphs ∧
      o.glyphs.size ≤ o'.glyphs.size ∧ o'.work + o.glyphs.size ≤ o.work + o'.glyphs.size + (fonts.order.size + 2) * (stop - start) := by
  have h0 : Splitting grow fonts b o.glyphs.size start o.work (fonts.order.size + 2) stop ({ start, i := start }, o) := by
    refine ⟨⟨h1, h1, Nat.le_refl _, Nat.le_refl _, (fun f e => by cases e), fun _ => ⟨rfl, rfl⟩, .nil, Nat.zero_le _, h, ?_, Nat.le_refl _, ?_⟩,
      (fun f e => by cases e), Nat.le_of_lt h3⟩
    · intro i x hi hx
      rw [Array.getElem?_eq_none hi] at hx; cases hx
    · simp only; omega
  obtain ⟨⟨w, r⟩, e1, ⟨hS, hs, -⟩, hi⟩ := loop_ok (step := splitStep e fonts b ligatures font stop)
    (Splitting grow fonts b o.glyphs.size start o.work (fonts.order.size + 2) stop)
    (fun s => Splitting grow fonts b o.glyphs.size start o.work (fonts.order.size + 2) stop s ∧ s.1.i = stop)
    (fun s => stop - s.1.i) (fun s hs => by
      obtain ⟨x, e, hx⟩ := splitStep_ok he hf ligatures hl h2 s hs
      exact ⟨x, e, by cases x <;> exact hx⟩) (stop - start + 1) _ h0 (Nat.lt_succ_self _)
  simp only at hS hs hi
  unfold splitAll
  rw [e1]
  cases hw : w.font with
  | none => have := (hS.empty hw).1; omega
  | some f =>
    simp only [Option.bind_eq_bind, Option.bind_some, hw]
    have hlt := hs f hw
    have hc := hS.calm
    rw [hi] at hlt hc
    have hq := run_ok he hf ligatures w.script hS.ok hS.within (Nat.le_refl _) hS.low (Nat.le_of_lt hlt)
      (script' := w.script) ⟨hlt, hS.start, h2, hS.font f hw, w.ignored, hc⟩
    refine ⟨_, rfl, hq.1, hq.2.1, Nat.le_trans hS.mono hq.2.2.1, ?_⟩
    have := hS.work
    have := hq.2.2.2
    rw [hi] at *
    simp only at *; omega

/-! ## ASCII の近道 -/

theorem plain_ok {b : ByteArray} {stop : Nat} (hs : stop ≤ b.size) (i : Nat) :
    ∃ r, plain b stop i = some r ∧ (r = true → ∀ j (hj : j < b.size), i ≤ j → j < stop → b[j] < 0x80 ∧ b[j] ≠ 13) := by
  unfold plain
  by_cases h : i < stop
  · have hb : i < b.size := by omega
    rw [ite_eq_left h, getElem?_pos b i hb]
    simp only [Option.bind_eq_bind, Option.bind_some]
    by_cases hc : b[i] < 0x80 ∧ b[i] ≠ 13
    · rw [ite_eq_left hc]
      obtain ⟨r, e, hr⟩ := plain_ok hs (i + 1)
      refine ⟨r, e, fun h1 j hj h2 h3 => ?_⟩
      by_cases h4 : i = j
      · subst h4; exact hc
      · exact hr h1 j hj (by omega) h3
    · rw [ite_eq_right hc]
      exact ⟨false, rfl, fun h => by cases h⟩
  · rw [ite_eq_right h]
    exact ⟨true, rfl, fun _ j _ h1 h2 => absurd (Nat.lt_of_le_of_lt h1 h2) h⟩
termination_by stop - i

/-- ASCII だけの範囲に、飛ばされる文字はない。 -/
theorem plain_calm {b : ByteArray} {start stop : Nat} (hs : stop ≤ b.size) (h : ∀ j (hj : j < b.size), start ≤ j → j < stop → b[j] < 0x80 ∧ b[j] ≠ 13) :
    ∀ n, start + n ≤ stop → Calm b start (start + n) 0
  | 0, _ => .nil
  | n + 1, hn => by
    have h0 := plain_calm hs h n (by omega)
    have hb : start + n < b.size := by omega
    obtain ⟨h1, h2⟩ := h (start + n) hb (by omega) (by omega)
    have hw : size b (start + n) = 1 := by rw [size_eq hb]; unfold Utf8.width; exact ite_eq_left h1
    have hc : chr b (start + n) = b[start + n].toUInt32 := by
      unfold chr charAt
      rw [getElem?_pos b _ hb]
      simp only [Option.bind_eq_bind, Option.bind_some, ite_eq_left h1, Option.getD_some]
    have hi : isIgnorable (chr b (start + n)) = false := by
      rw [hc]
      generalize b[start + n] = c at h1 h2
      have ha : c.toUInt32 < 0x300 := by
        rw [UInt32.lt_iff_toNat_lt, UInt8.toNat_toUInt32]
        exact Nat.lt_of_lt_of_le c.toNat_lt (by decide)
      unfold isIgnorable
      rw [ite_eq_left ha]
      have h3 : c.toNat < 128 := by rw [UInt8.lt_iff_toNat_lt] at h1; exact h1
      have h4 : c.toNat ≠ 13 := fun e => h2 (UInt8.toNat_inj.1 e)
      have h5 : ¬ c.toUInt32 = 0xad := fun e => by
        have := congrArg UInt32.toNat e
        rw [UInt8.toNat_toUInt32] at this
        have : c.toNat = 173 := this
        omega
      have h6 : ¬ c.toUInt32 = 13 := fun e => by
        have := congrArg UInt32.toNat e
        rw [UInt8.toNat_toUInt32] at this
        exact h4 this
      simp [h5, h6]
    have := Calm.on h0 hi
    rw [hw] at this
    exact this

/-- **段落を分ける。** -/
theorem split_ok {e : Engine F} (he : e.Fair grow) {fonts : Fonts} (hf : fonts.Ok) {b : ByteArray} (ligatures : Bool) (hl : fonts.Has font)
    {start stop : Nat} (h1 : Edge b start) (h2 : Edge b stop) (h3 : start < stop) {o : Buf F} (h : o.Ok grow fonts b start) :
    ∃ o', split e fonts b ligatures font start stop o = some o' ∧ o'.Ok grow fonts b stop ∧ Within b o.glyphs.size start stop o'.glyphs ∧
      o.glyphs.size ≤ o'.glyphs.size ∧ o'.work + o.glyphs.size ≤ o.work + o'.glyphs.size + (fonts.order.size + 3) * (stop - start) := by
  have hw : (fonts.order.size + 3) * (stop - start) = (fonts.order.size + 2) * (stop - start) + (stop - start) := Nat.succ_mul _ _
  have h' : Buf.Ok grow fonts b start { o with work := o.work + (stop - start) } := ⟨h.codes, h.fine, h.calls, h.row, h.few⟩
  have key : ∃ p, isPlain fonts b font start stop = some p ∧ (p = true → ∀ j (hj : j < b.size), start ≤ j → j < stop → b[j] < 0x80 ∧ b[j] ≠ 13) := by
    unfold isPlain
    have l : font < fonts.ascii.size := by rw [hf.ascii]; exact hf.lt hl
    rw [Array.getElem?_eq_getElem l]
    simp only [Option.bind_eq_bind, Option.bind_some]
    split
    · exact plain_ok h2.1 start
    · exact ⟨false, rfl, fun h => by cases h⟩
  obtain ⟨p, ep, hp⟩ := key
  unfold split
  rw [ep]
  simp only [Option.bind_eq_bind, Option.bind_some]
  cases p with
  | false =>
    obtain ⟨o', e1, r1, r2, r3, r4⟩ := splitAll_ok he hf ligatures hl h1 h2 h3 h'
    refine ⟨o', by simpa using e1, r1, r2, r3, ?_⟩
    simp only at r4; omega
  | true =>
    have hc := plain_calm h2.1 (hp rfl) (stop - start) (by omega)
    rw [show start + (stop - start) = stop by omega] at hc
    have hq := run_ok (hi' := start) he hf ligatures latin h' (first := o.glyphs.size) (lo := start)
      (fun i x hi hx => by rw [Array.getElem?_eq_none hi] at hx; cases hx) (Nat.le_refl _) (Nat.le_refl _) (Nat.le_of_lt h3)
      (script' := latin) ⟨h3, h1, h2, hl, 0, hc⟩
    refine ⟨_, by simp only [ite_true], hq.1, hq.2.1, hq.2.2.1, ?_⟩
    have := hq.2.2.2
    simp only at this; omega

/-! ## まとまりの先頭に印を付ける -/

/-- 前からなぞっている途中の値。段落は lo から hi まで。 -/
structure Tracing (b : ByteArray) (lo hi : Nat) (t : Trace) : Prop where
  seen : Edge b t.seen
  low  : lo ≤ t.seen
  high : t.seen ≤ hi
  work : t.work ≤ t.seen - lo

theorem trace_ok {b : ByteArray} {t : Trace} (h : Tracing b lo hi t) (hp : Edge b pos) (h1 : pos ≤ hi) :
    ∃ t', loop (traceStep b lo pos) (pos - t.seen + 1) t = some t' ∧ Tracing b lo hi t' := by
  refine loop_ok (step := traceStep b lo pos) (Tracing b lo hi) (Tracing b lo hi) (fun t => pos - t.seen) (fun t h => ?_) _ t h (Nat.lt_succ_self _)
  unfold traceStep
  by_cases hlt : t.seen < pos
  · have hb : t.seen < b.size := by have := hp.1; omega
    rw [ite_eq_left hlt, charAt_ok h.seen hb, charLen_eq hb]
    simp only [Option.bind_eq_bind, Option.bind_some]
    have hh := h.seen.skip hlt hp
    have := size_pos b t.seen
    have := h.low; have := h.work
    exact ⟨_, rfl, ⟨hh.2, (by simp only; omega), (by simp only; omega), (by simp only; omega)⟩, by simp only; omega⟩
  · rw [ite_eq_right hlt]
    exact ⟨_, rfl, h⟩

/-- 印を付けている途中の値。n は字形の数。 -/
structure Marked (b : ByteArray) (lo hi first n : Nat) (m : Marking) : Prop where
  g     : first ≤ m.g
  t     : Tracing b lo hi m.t
  codes : m.codes.size = n
  fine  : ∀ c ∈ m.codes, Fine c

theorem markOne_ok {b : ByteArray} {m : Marking} (h : Marked b lo hi first n m) (hg : m.g < n) (hp : Edge b pos) (h1 : pos < hi) (h2 : hi ≤ b.size) :
    ∃ m', markOne b first lo pos m = some m' ∧ Marked b lo hi first n m' ∧ m'.g = m.g := by
  obtain ⟨t, et, ht⟩ := trace_ok h.t hp (Nat.le_of_lt h1)
  have hc : m.g < m.codes.size := by rw [h.codes]; exact hg
  unfold markOne
  rw [et, charAt_ok hp (by omega), Array.getElem?_eq_getElem hc]
  simp only [Option.bind_eq_bind, Option.bind_some, put, dite_eq_left hc]
  refine ⟨_, rfl, ⟨h.g, ht, (by simp only [Array.size_set]; exact h.codes), fun c hx => ?_⟩, rfl⟩
  rcases Array.mem_or_eq_of_mem_set (w := hc) hx with hx | rfl
  · exact h.fine c hx
  · exact flags_fine _ _ _ _

theorem mark_ok {b : ByteArray} {o : Buf F} (h : o.Ok grow fonts b hi) (hw : Within b first lo hi o.glyphs) (h1 : Edge b lo) (h2 : lo ≤ hi) (h3 : hi ≤ b.size)
    (h4 : first ≤ o.glyphs.size) :
    ∃ o', mark b first lo o = some o' ∧ o'.Ok grow fonts b hi ∧ o'.glyphs = o.glyphs ∧ o'.calls = o.calls ∧
      o'.work + first ≤ o.work + (hi - lo) + o.glyphs.size := by
  obtain ⟨m, em, hm⟩ := loop_ok (step := markStep b o.glyphs first lo) (Marked b lo hi first o.glyphs.size) (Marked b lo hi first o.glyphs.size)
    (fun m => o.glyphs.size - m.g) (fun m h => by
      unfold markStep
      by_cases hlt : m.g < o.glyphs.size
      · have hx := hw m.g _ h.g (Array.getElem?_eq_getElem hlt)
        have hn : ∃ new, isNew o.glyphs first m.g o.glyphs[m.g].cluster = some new := by
          unfold isNew
          by_cases e : m.g = first
          · exact ⟨true, ite_eq_left e⟩
          · have := h.g
            rw [ite_eq_right e, Array.getElem?_eq_getElem (show m.g - 1 < o.glyphs.size by omega)]
            exact ⟨_, rfl⟩
        obtain ⟨new, en⟩ := hn
        rw [ite_eq_left hlt, Array.getElem?_eq_getElem hlt]
        simp only [Option.bind_eq_bind, Option.bind_some, en]
        have key : ∃ m', markIf b first lo o.glyphs[m.g].cluster new m = some m' ∧ Marked b lo hi first o.glyphs.size m' ∧ m'.g = m.g := by
          unfold markIf
          cases new with
          | false => exact ⟨m, rfl, h, rfl⟩
          | true => exact markOne_ok h hlt hx.2.2 hx.2.1 h3
        obtain ⟨m', e', hm', hg⟩ := key
        rw [e']
        have := h.g
        exact ⟨_, rfl, ⟨(by simp only; omega), hm'.t, hm'.codes, hm'.fine⟩, by simp only; omega⟩
      · rw [ite_eq_right hlt]
        exact ⟨_, rfl, h⟩) (o.glyphs.size - first + 1) ⟨first, ⟨lo, 0, 0⟩, o.codes⟩
    ⟨Nat.le_refl _, ⟨h1, Nat.le_refl _, h2, Nat.zero_le _⟩, h.codes, h.fine⟩ (Nat.lt_succ_self _)
  unfold mark
  rw [em]
  have := hm.t.work; have := hm.t.high; have := hm.t.low
  exact ⟨_, rfl, ⟨hm.codes, hm.fine, h.calls, h.row, h.few⟩, rfl, rfl, by simp only; omega⟩

/-! ## 全体 -/

theorem lineEnd_ok {b : ByteArray} (i : Nat) (hi : i ≤ b.size) :
    ∃ stop, lineEnd b i = stop ∧ i ≤ stop ∧ stop ≤ b.size ∧ ∀ h : stop < b.size, b[stop] = 10 := by
  unfold lineEnd
  by_cases h : i < b.size
  · rw [dite_eq_left h]
    by_cases hc : b[i] = 10
    · rw [ite_eq_left hc]; exact ⟨i, rfl, Nat.le_refl _, hi, fun _ => hc⟩
    · rw [ite_eq_right hc]
      obtain ⟨stop, e, h1, h2⟩ := lineEnd_ok (i + 1) h
      exact ⟨stop, e, by omega, h2⟩
  · rw [dite_eq_right h]; exact ⟨i, rfl, Nat.le_refl _, hi, fun h' => absurd h' h⟩
termination_by b.size - i

/-- `shape` の途中で成り立っていること。1 段落を終えるごとに、start は改行の次へ進む。 -/
structure Paragraphs (grow : Nat) (fonts : Fonts) (b : ByteArray) (p : Para F) : Prop where
  start  : p.start ≤ b.size → Edge b p.start
  most   : p.start ≤ b.size + 1
  ok     : p.o.Ok grow fonts b (min p.start b.size)
  sorted : p.ends.toList.Pairwise (· ≤ ·)
  within : ∀ x ∈ p.ends, x ≤ p.o.glyphs.size
  ends   : p.ends.size ≤ p.start
  work   : p.o.work ≤ (fonts.order.size + 5) * p.start + 2 * p.o.glyphs.size

theorem paraStep_ok {e : Engine F} (he : e.Fair grow) {fonts : Fonts} (hf : fonts.Ok) {b : ByteArray} (ligatures : Bool) (hl : fonts.Has font)
    (p : Para F) (h : Paragraphs grow fonts b p) :
    ∃ x, paraStep e fonts b ligatures font p = some x ∧ match x with
      | .go t => Paragraphs grow fonts b t ∧ b.size + 1 - t.start < b.size + 1 - p.start
      | .done r => Paragraphs grow fonts b r := by
  unfold paraStep
  by_cases hlt : p.start ≤ b.size
  · rw [ite_eq_left hlt]
    obtain ⟨stop, l0, l1, l2, l3⟩ := lineEnd_ok p.start hlt
    have hs := h.start hlt
    simp only [l0]
    -- 段落の終わりは、改行か、文字列の終わり。どちらも切れ目
    have hE : Edge b stop := by
      by_cases hb : stop < b.size
      · exact hs.ascii l1 hb (by rw [l3 hb]; decide)
      · rw [show stop = b.size by omega]; exact Edge.last b
    have ho := h.ok
    rw [Nat.min_eq_left hlt] at ho
    have ho' : Buf.Ok grow fonts b p.start { p.o with work := p.o.work + (stop - p.start) + 1 } := ⟨ho.codes, ho.fine, ho.calls, ho.row, ho.few⟩
    have key : ∃ o', splitIf e fonts b ligatures font p.start stop { p.o with work := p.o.work + (stop - p.start) + 1 } = some o' ∧ o'.Ok grow fonts b stop ∧
        Within b p.o.glyphs.size p.start stop o'.glyphs ∧ p.o.glyphs.size ≤ o'.glyphs.size ∧
        o'.work + p.o.glyphs.size ≤ p.o.work + (stop - p.start) + 1 + o'.glyphs.size + (fonts.order.size + 3) * (stop - p.start) := by
      unfold splitIf
      by_cases hlt' : p.start < stop
      · rw [ite_eq_left hlt']
        exact split_ok he hf ligatures hl hs hE hlt' ho'
      · rw [ite_eq_right hlt']
        refine ⟨_, rfl, ho'.wider l1, fun i x hi hx => ?_, Nat.le_refl _, ?_⟩
        · rw [Array.getElem?_eq_none hi] at hx; cases hx
        · simp only; omega
    obtain ⟨o1, e1, r1, r2, r3, r4⟩ := key
    obtain ⟨o2, e2, q1, q2, q3, q4⟩ := mark_ok r1 r2 hs l1 l2 r3
    rw [e1]
    simp only [Option.bind_eq_bind, Option.bind_some, e2]
    refine ⟨_, rfl, ⟨fun hb => ?_, ?_, ?_, ?_, ?_, ?_, ?_⟩, ?_⟩
    · exact hE.after hb (by rw [l3 hb]; decide)
    · simp only; omega
    · exact q1.wider (by simp only; omega)
    · simp only [Array.toList_push]
      refine List.pairwise_append.2 ⟨h.sorted, List.pairwise_singleton _ _, fun x hx y hy => ?_⟩
      rw [List.mem_singleton] at hy
      have := h.within x (by simpa using hx)
      rw [hy, q2]; omega
    · intro x hx
      rcases Array.mem_push.1 hx with hx | rfl
      · have := h.within x hx
        simp only; rw [q2]; omega
      · exact Nat.le_refl _
    · have := h.ends
      simp only [Array.size_push]; omega
    · have hw := h.work
      simp only
      rw [q2]
      have e3 : (fonts.order.size + 5) * (stop + 1) = (fonts.order.size + 5) * p.start + (fonts.order.size + 5) * (stop - p.start) + (fonts.order.size + 5) := by
        rw [← Nat.mul_add, ← Nat.mul_succ]; congr 1; omega
      have e4 : (fonts.order.size + 5) * (stop - p.start) = (fonts.order.size + 3) * (stop - p.start) + 2 * (stop - p.start) := by
        rw [← Nat.add_mul]
      rw [e3, e4]
      generalize (fonts.order.size + 3) * (stop - p.start) = w1 at *
      generalize (fonts.order.size + 5) * p.start = w2 at *
      omega
    · simp only; omega
  · rw [ite_eq_right hlt]
    exact ⟨_, rfl, h⟩

theorem size_pairs (gs : List (Glyph F)) : ((gs.flatMap fun g => [g.dx, g.dy]).length) = gs.length * 2 := by
  induction gs with
  | nil => rfl
  | cons g gs ih => simp only [List.flatMap_cons, List.length_append, ih, List.length_cons, List.length_nil]; omega

theorem shifts_size [Length F] (gs : Array (Glyph F)) : (shifts gs).size = 0 ∨ (shifts gs).size = gs.size * 2 := by
  unfold shifts
  simp only
  split
  · exact Or.inl rfl
  · right
    rename_i h
    have hk := Array.findIdx_le_size (xs := gs) (p := fun g => !(Lines.isZero g.dx && Lines.isZero g.dy))
    generalize gs.findIdx (fun g => !(Lines.isZero g.dx && Lines.isZero g.dy)) = k at h hk
    rw [Array.size_append, Array.size_replicate]
    have : ((gs.extract k gs.size).flatMap fun g => #[g.dx, g.dy]).size = (gs.size - k) * 2 := by
      rw [← Array.length_toList, Array.toList_flatMap, size_pairs]
      simp
    rw [this]; omega

/-- **字形に直す。** 検査を通ったどんな文字列でも、読み込み済みのフォントなら、文字列の外を読まずに終わる。

* できたものは、行分けの前提 `Lines.Shaped.Ok` を満たす (`Lines.compose_ok` とつながる)
* HarfBuzz に渡した範囲は、どれも `Call.Ok` で、前から順に並んで重ならない
* 字形の数は、文字列の長さの grow 倍まで。段落の数は、文字列の長さ + 1 まで
* 手間は、(フォントの数 + 5) × (文字列の長さ + 1) + 2 × 字形の数 まで -/
theorem shape_ok [Length F] {e : Engine F} (he : e.Fair grow) {fonts : Fonts} (hf : fonts.Ok) {b : ByteArray}
    (hb : Utf8.isValid b b.size (Nat.le_refl _) 0 = true) (ligatures : Bool) (hl : fonts.Has font) :
    ∃ s o, shape e fonts b ligatures font = some (s, o) ∧ s.Ok ∧ (∀ c ∈ o.calls, c.Ok fonts b) ∧ Row o.calls.toList 0 b.size ∧
      s.codes.size ≤ grow * b.size ∧ s.ends.size ≤ b.size + 1 ∧ o.work ≤ (fonts.order.size + 5) * (b.size + 1) + 2 * s.codes.size := by
  have h0 : Paragraphs grow fonts b ({} : Para F) := by
    refine ⟨fun _ => ⟨Nat.zero_le _, hb⟩, Nat.zero_le _, ⟨rfl, ?_, ?_, ?_, Nat.zero_le _⟩, List.Pairwise.nil, ?_, Nat.le_refl _, Nat.le_refl _⟩
    · intro c hc; simp at hc
    · intro c hc; simp at hc
    · exact Nat.zero_le _
    · intro c hc; simp at hc
  obtain ⟨p, ep, hp⟩ := loop_ok (step := paraStep e fonts b ligatures font) (Paragraphs grow fonts b) (Paragraphs grow fonts b) (fun p => b.size + 1 - p.start)
    (fun p hp => by
      obtain ⟨x, e, hx⟩ := paraStep_ok he hf ligatures hl p hp
      exact ⟨x, e, by cases x <;> exact hx⟩) (b.size + 2) {} h0 (by simp only; omega)
  unfold shape
  rw [ep]
  have hc := hp.ok.codes
  refine ⟨_, _, rfl, ⟨?_, ?_, hp.sorted, ?_, ?_⟩, hp.ok.calls, hp.ok.row.wider (Nat.min_le_right _ _), ?_, ?_, ?_⟩
  · simp [hc]
  · simp only [hc]; exact shifts_size _
  · intro x hx; simp only [hc]; exact hp.within x hx
  · intro i
    simp only
    by_cases hi : i < p.o.codes.size
    · rw [show code p.o.codes i = p.o.codes[i] by simp [code, hi]]
      exact hp.ok.fine _ (Array.getElem_mem hi)
    · rw [show code p.o.codes i = 0 by simp [code, hi]]
      intro h; revert h; decide
  · have h1 := (hp.ok.row.wider (Nat.min_le_right p.start b.size)).total_le.1
    simp only [hc]
    exact Nat.le_trans hp.ok.few (Nat.mul_le_mul_left _ (by omega))
  · have := hp.ends; have := hp.most; simp only; omega
  · have h1 := hp.work
    have h2 : (fonts.order.size + 5) * p.start ≤ (fonts.order.size + 5) * (b.size + 1) := Nat.mul_le_mul_left _ hp.most
    simp only [hc]; omega

end Solfege.Shaping
