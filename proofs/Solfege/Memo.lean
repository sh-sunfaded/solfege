import Solfege.Cache
import Solfege.ShapingProof
/-!
# 字形に直した文字列を覚えておいて、幅に合わせて組む (`Shaper.apply`, `TextEngine.block`)

字形に直すのは重いので、結果を 2 世代の表に覚えておく。キーは文字列のハッシュから作るので、別の文字列なのに同じキーになるものを、UI は
わざと選べる。示すのは、フォントの読み込みと、文字列を組む頼みが、どんな順で何回来ても (`play_ok`)

* 必ず終わる。できたものは、配列の中だけを指す
* 使う字形は、いつも、頼まれた文字列を、頼まれたフォントで直したもの。キーが同じでも、別の文字列のものは使わない
* 覚えておく量は、2 × (1 MiB + いちばん大きい 1 件) まで
-/
namespace Solfege.Shaping

open Lines (Length Shaped Style Metrics Block compose isZero)
variable {F : Type}

/-- `Shaper.MaxEntries` -/
def maxEntries : Nat := 1024
/-- `Shaper.MaxBytes` -/
@[irreducible] def maxBytes : Nat := 1048576

/-- 覚えておくもの (`Shaped`)。text・font・ligatures は、頼まれたときのもの。 -/
structure Entry (F : Type) where
  text      : ByteArray
  font      : Nat
  ligatures : Bool
  shaped    : Shaped F

/-- `Shaped.bytes` -/
def Entry.bytes (s : Entry F) : Nat :=
  s.text.size + (s.shaped.codes.size + s.shaped.advances.size + s.shaped.shifts.size + s.shaped.ends.size) * 4

/-- `Shaped.same` -/
def Entry.same (s : Entry F) (b : ByteArray) (font : Nat) (ligatures : Bool) : Bool :=
  s.font == font && s.ligatures == ligatures && s.text == b

/-- 2 世代の表 -/
structure Memo (F : Type) where
  recent : Cache (Entry F) := .blank 8
  older  : Cache (Entry F) := .blank 8
  /-- recent に入れたものの大きさの和 -/
  held   : Nat := 0
  /-- 実際に字形へ直した回数 -/
  shaped : Nat := 0

def lookup (c : Cache (Entry F)) (key : UInt64) (b : ByteArray) (font : Nat) (ligatures : Bool) : Option (Option (Entry F)) := do
  let r ← c.get key
  some (r.filter fun s => s.same b font ligatures)

/-- いっぱいなら、次の世代に移る。 -/
def Memo.turn (m : Memo F) : Memo F :=
  if m.recent.n ≥ maxEntries ∨ m.held ≥ maxBytes then { m with recent := .blank 8, older := m.recent, held := 0 } else m

def Memo.keep (m : Memo F) (key : UInt64) (s : Entry F) : Option (Memo F) := do
  let recent ← m.turn.recent.put 11 key s
  some { m.turn with recent, held := m.turn.held + s.bytes }

/-- 新しいほうの表になかったとき。古いほうにあればそれを、なければ字形に直して、新しいほうへ入れる。 -/
def Memo.miss [Length F] (e : Engine F) (fonts : Fonts) (key : UInt64) (b : ByteArray) (font : Nat) (ligatures : Bool) (m : Memo F) :
    Option (Entry F × Memo F) := do
  let old ← lookup m.older key b font ligatures
  match old with
  | some s => (m.keep key s).map (s, ·)
  | none => do
    let r ← shape e fonts b ligatures font
    let s : Entry F := ⟨b, font, ligatures, r.1⟩
    (Memo.keep { m with shaped := m.shaped + 1 } key s).map (s, ·)

/-- `Shaper.apply`。hash は文字列のハッシュ (`Utf8Text.hash`)。 -/
def Memo.apply [Length F] (e : Engine F) (fonts : Fonts) (hash : UInt64) (b : ByteArray) (font : Nat) (ligatures : Bool) (m : Memo F) :
    Option (Entry F × Memo F) := do
  let key := hash * 31 + UInt64.ofNat font * 2 + (if ligatures then 1 else 0)
  let hit ← lookup m.recent key b font ligatures
  match hit with
  | some s => some (s, m)
  | none => m.miss e fonts key b font ligatures

/-! ## 全体 -/

/-- 「…」 -/
def ellipsis : ByteArray := "…".toUTF8

/-- 「…」を字形に直したもの。付けないなら空。 -/
def Memo.dots [Length F] (e : Engine F) (fonts : Fonts) (hash : ByteArray → UInt64) (font : Nat) (ligatures wanted : Bool) (m : Memo F) :
    Option (Shaped F × Memo F) :=
  if wanted then (m.apply e fonts (hash ellipsis) ellipsis font ligatures).map fun r => (r.1.shaped, r.2) else some (⟨#[], #[], #[], #[]⟩, m)

/-- 文字を扱う部品 (`TextEngine` の `engine`・`fonts`・`shaper`) -/
structure Desk (F : Type) where
  e     : Engine F
  fonts : Fonts
  memo  : Memo F := {}

inductive Ask (F : Type) where
  /-- フォントを読み込めた。e は、読み込んだ後のフォント。 -/
  | load (e : Engine F) (font : Nat) (ascii : Bool)
  /-- 文字列 b を、番号 font のフォントで、幅 limit に組む。 -/
  | text (b : ByteArray) (font : Nat) (style : Style F) (metrics : Metrics F) (limit : F)

/-- `TextEngine.block` の、組むところ。 -/
def Desk.text [Length F] (hash : ByteArray → UInt64) (d : Desk F) (b : ByteArray) (font : Nat) (style : Style F) (metrics : Metrics F) (limit : F) :
    Option (Block F × Desk F) := do
  let f ← d.fonts.resolve font
  let s ← d.memo.apply d.e d.fonts (hash b) b f (isZero style.spacing)
  let t ← s.2.dots d.e d.fonts hash f (isZero style.spacing) style.ellipsis
  let r ← compose s.1.shaped style metrics limit t.1
  some (r, { d with memo := t.2 })

/-- 頼みを 1 つ。フォントを読み込むと、覚えたものを捨てる (`TextEngine.load`)。使えない番号なら何も変わらない。 -/
def Desk.step [Length F] (hash : ByteArray → UInt64) (d : Desk F) : Ask F → Option (Desk F)
  | .load e font ascii =>
    if font < builtin then (d.fonts.load font ascii).map fun fonts => { e, fonts, memo := { shaped := d.memo.shaped } } else some d
  | .text b font style metrics limit => (d.text hash b font style metrics limit).map (·.2)

def Desk.play [Length F] (hash : ByteArray → UInt64) : List (Ask F) → Desk F → Option (Desk F)
  | [], d => some d
  | a :: rest, d => (d.step hash a).bind (play hash rest)

/-! ## 証明 -/

/-- 覚えてよいもの: その文字列を字形に直したもので、大きさは most まで。 -/
def Entry.Good [Length F] (e : Engine F) (fonts : Fonts) (most : Nat) (s : Entry F) : Prop :=
  (∃ o, shape e fonts s.text s.ligatures s.font = some (s.shaped, o)) ∧ s.shaped.Ok ∧ s.bytes ≤ most

structure Memo.Ok [Length F] (e : Engine F) (fonts : Fonts) (most : Nat) (m : Memo F) : Prop where
  recent : m.recent.Ok (Entry.Good e fonts most) 11
  older  : m.older.Ok (Entry.Good e fonts most) 11
  held   : m.recent.total Entry.bytes ≤ m.held
  few    : m.held ≤ maxBytes + most
  old    : m.older.total Entry.bytes ≤ maxBytes + most

theorem Memo.new_ok [Length F] (e : Engine F) (fonts : Fonts) (most shaped : Nat) : ({ shaped } : Memo F).Ok e fonts most :=
  ⟨Cache.blank_ok _ (by decide) (by decide), Cache.blank_ok _ (by decide) (by decide), by simp [Cache.total_blank], Nat.zero_le _,
    by simp [Cache.total_blank]⟩

/-- **引いて使うのは、頼まれた文字列のものだけ。** -/
theorem lookup_ok {P : Entry F → Prop} {c : Cache (Entry F)} (h : c.Ok P 11) (key : UInt64) (b : ByteArray) (font : Nat) (ligatures : Bool) :
    ∃ r, lookup c key b font ligatures = some r ∧ ∀ s, r = some s → P s ∧ s.text = b ∧ s.font = font ∧ s.ligatures = ligatures := by
  obtain ⟨r, e, hr⟩ := Cache.get_ok h key
  unfold lookup
  rw [e]
  refine ⟨_, rfl, fun s hs => ?_⟩
  obtain ⟨h1, h2⟩ := Option.filter_eq_some_iff.1 hs
  simp only [Entry.same, Bool.and_eq_true, beq_iff_eq] at h2
  exact ⟨hr s h1, h2.2, h2.1.1, h2.1.2⟩

theorem Memo.turn_ok [Length F] {e : Engine F} {fonts : Fonts} {m : Memo F} (h : m.Ok e fonts most) : m.turn.Ok e fonts most ∧ m.turn.held ≤ maxBytes := by
  unfold Memo.turn
  by_cases hc : m.recent.n ≥ maxEntries ∨ m.held ≥ maxBytes
  · rw [ite_eq_left hc]
    exact ⟨⟨Cache.blank_ok _ (by decide) (by decide), h.recent, by simp [Cache.total_blank], Nat.zero_le _, Nat.le_trans h.held h.few⟩, Nat.zero_le _⟩
  · rw [ite_eq_right hc]
    exact ⟨h, by omega⟩

theorem Memo.keep_ok [Length F] {e : Engine F} {fonts : Fonts} {m : Memo F} (h : m.Ok e fonts most) (key : UInt64) {s : Entry F}
    (hs : s.Good e fonts most) : ∃ m', m.keep key s = some m' ∧ m'.Ok e fonts most := by
  obtain ⟨ht, hl⟩ := Memo.turn_ok h
  obtain ⟨c, ec, oc, _⟩ := Cache.put_ok ht.recent key hs
  unfold Memo.keep
  rw [ec]
  have h1 := Cache.put_total Entry.bytes ht.recent ec
  have h2 := ht.held
  have h3 := hs.2.2
  exact ⟨_, rfl, ⟨oc, ht.older, by simp only; omega, by simp only; omega, ht.old⟩⟩

/-- 1 件の大きさの上限。n は文字列の長さの上限。 -/
def largest (grow n : Nat) : Nat := n + (4 * (grow * n) + n + 1) * 4

theorem shape_good [Length F] {e : Engine F} (he : e.Fair grow) {fonts : Fonts} (hf : fonts.Ok) {b : ByteArray}
    (hb : Utf8.isValid b b.size (Nat.le_refl _) 0 = true) (hn : b.size ≤ n) (ligatures : Bool) (hl : fonts.Has font) :
    ∃ r, shape e fonts b ligatures font = some r ∧ (⟨b, font, ligatures, r.1⟩ : Entry F).Good e fonts (largest grow n) := by
  obtain ⟨s, o, es, hs, -, -, h1, h2, -⟩ := shape_ok he hf hb ligatures hl
  refine ⟨(s, o), es, ⟨o, es⟩, hs, ?_⟩
  have h3 := Nat.mul_le_mul_left grow hn
  have h4 := hs.advances
  have h5 := hs.shifts
  simp only [Entry.bytes, largest]
  omega

/-- **覚えてあるものでも、直したばかりのものでも、頼まれた文字列を、頼まれたフォントで直したもの。** -/
theorem Memo.apply_ok [Length F] {e : Engine F} (he : e.Fair grow) {fonts : Fonts} (hf : fonts.Ok) {m : Memo F} (h : m.Ok e fonts (largest grow n))
    (hash : UInt64) {b : ByteArray} (hb : Utf8.isValid b b.size (Nat.le_refl _) 0 = true) (hn : b.size ≤ n) (ligatures : Bool) (hl : fonts.Has font) :
    ∃ s m', m.apply e fonts hash b font ligatures = some (s, m') ∧ m'.Ok e fonts (largest grow n) ∧ s.shaped.Ok ∧
      ∃ o, shape e fonts b ligatures font = some (s.shaped, o) := by
  unfold Memo.apply
  simp only
  generalize hash * 31 + UInt64.ofNat font * 2 + (if ligatures then 1 else 0) = key
  obtain ⟨hit, e1, h1⟩ := lookup_ok h.recent key b font ligatures
  rw [e1]
  simp only [Option.bind_eq_bind, Option.bind_some]
  cases hit with
  | some s =>
    obtain ⟨⟨⟨o, eo⟩, hs, -⟩, rfl, rfl, rfl⟩ := h1 s rfl
    exact ⟨s, m, rfl, h, hs, o, eo⟩
  | none =>
    unfold Memo.miss
    obtain ⟨old, e2, h2⟩ := lookup_ok h.older key b font ligatures
    rw [e2]
    simp only [Option.bind_eq_bind, Option.bind_some]
    cases old with
    | some s =>
      obtain ⟨hs, rfl, rfl, rfl⟩ := h2 s rfl
      obtain ⟨m', e3, h3⟩ := Memo.keep_ok h key hs
      obtain ⟨⟨o, eo⟩, hs, -⟩ := hs
      exact ⟨s, m', by simp only [e3, Option.map_some], h3, hs, o, eo⟩
    | none =>
      obtain ⟨r, e3, h3⟩ := shape_good he hf hb hn ligatures hl
      have h' : ({ m with shaped := m.shaped + 1 } : Memo F).Ok e fonts (largest grow n) := ⟨h.recent, h.older, h.held, h.few, h.old⟩
      obtain ⟨m', e4, h4⟩ := Memo.keep_ok h' key h3
      obtain ⟨⟨o, eo⟩, hs, -⟩ := h3
      refine ⟨_, m', ?_, h4, hs, o, eo⟩
      simp only [e3, Option.bind_some, e4, Option.map_some]

/-- 覚えている量 -/
def Memo.kept (m : Memo F) : Nat := m.recent.total Entry.bytes + m.older.total Entry.bytes

theorem Memo.Ok.kept_le [Length F] {e : Engine F} {fonts : Fonts} {m : Memo F} (h : m.Ok e fonts most) : m.kept ≤ 2 * (maxBytes + most) := by
  have := h.held; have := h.few; have := h.old; unfold Memo.kept; omega

/-- 部品の全体について、いつでも成り立っていること -/
structure Desk.Ok [Length F] (grow n : Nat) (d : Desk F) : Prop where
  fair  : d.e.Fair grow
  fonts : d.fonts.Ok
  memo  : d.memo.Ok d.e d.fonts (largest grow n)

/-- 頼みについての前提: 文字列は検査を通っていて、長さは n まで。フォントは番号の範囲の中 (読み込み済みでなくてよい)。 -/
def Ask.Ok (grow n : Nat) : Ask F → Prop
  | .load e _ _ => e.Fair grow
  | .text b font _ _ _ => Utf8.isValid b b.size (Nat.le_refl _) 0 = true ∧ b.size ≤ n ∧ font < slots

theorem ellipsis_ok : Utf8.isValid ellipsis ellipsis.size (Nat.le_refl _) 0 = true ∧ ellipsis.size = 3 := by decide +kernel

/-- **組む。** 必ず終わり、できたものは配列の中だけを指す。 -/
theorem Desk.text_ok [Length F] (hash : ByteArray → UInt64) {d : Desk F} (h : d.Ok grow n) (h3 : 3 ≤ n) {b : ByteArray}
    (hb : Utf8.isValid b b.size (Nat.le_refl _) 0 = true) (hn : b.size ≤ n) (hi : font < slots) (style : Style F) (metrics : Metrics F) (limit : F) :
    ∃ r d', d.text hash b font style metrics limit = some (r, d') ∧ r.Ok ∧ d'.Ok grow n := by
  obtain ⟨f, ef, hl⟩ := Fonts.resolve_ok h.fonts hi
  obtain ⟨s, m, es, hm, hs, -⟩ := Memo.apply_ok h.fair h.fonts h.memo (hash b) hb hn (isZero style.spacing) hl
  have key : ∃ t m', m.dots d.e d.fonts hash f (isZero style.spacing) style.ellipsis = some (t, m') ∧ t.Ok ∧ m'.Ok d.e d.fonts (largest grow n) := by
    unfold Memo.dots
    cases style.ellipsis with
    | false =>
      refine ⟨_, m, rfl, ⟨rfl, Or.inl rfl, List.Pairwise.nil, fun _ h => by simp at h, fun i => ?_⟩, hm⟩
      simp only [Lines.code, List.getElem?_toArray, List.getElem?_nil, Option.getD_none]
      decide
    | true =>
      obtain ⟨s', m', e1, h1, h2, -⟩ := Memo.apply_ok h.fair h.fonts hm (hash ellipsis) ellipsis_ok.1 (by rw [ellipsis_ok.2]; exact h3) (isZero style.spacing) hl
      exact ⟨s'.shaped, m', by simp only [ite_true, e1, Option.map_some], h2, h1⟩
  obtain ⟨t, m', et, ht, hm'⟩ := key
  obtain ⟨r, er, hr, -⟩ := Lines.compose_ok hs ht style metrics limit
  refine ⟨r, { d with memo := m' }, ?_, hr, ⟨h.fair, h.fonts, hm'⟩⟩
  unfold Desk.text
  exact Option.bind_eq_some_iff.2 ⟨f, ef, Option.bind_eq_some_iff.2 ⟨(s, m), es, Option.bind_eq_some_iff.2 ⟨(t, m'), et,
    Option.bind_eq_some_iff.2 ⟨r, er, rfl⟩⟩⟩⟩

/-- **文字の部品は、どんな順で何を頼まれても壊れない。** 覚えている量は、2 × (1 MiB + いちばん大きい 1 件) まで。 -/
theorem play_ok [Length F] (hash : ByteArray → UInt64) (h3 : 3 ≤ n) : ∀ (asks : List (Ask F)) {d : Desk F}, d.Ok grow n → (∀ a ∈ asks, a.Ok grow n) →
    ∃ d', d.play hash asks = some d' ∧ d'.Ok grow n ∧ d'.memo.kept ≤ 2 * (maxBytes + largest grow n)
  | [], d, h, _ => ⟨d, rfl, h, h.memo.kept_le⟩
  | a :: rest, d, h, ha => by
    have step : ∃ d', d.step hash a = some d' ∧ d'.Ok grow n := by
      have ha := ha a (List.mem_cons_self ..)
      cases a with
      | load e font ascii =>
        unfold Desk.step
        by_cases hi : font < Shaping.builtin
        · obtain ⟨f, ef, hf, -⟩ := Fonts.load_ok h.fonts font ascii
          simp only [ite_eq_left hi, ef, Option.map_some]
          exact ⟨_, rfl, ⟨ha, hf, Memo.new_ok ..⟩⟩
        · simp only [ite_eq_right hi]
          exact ⟨d, rfl, h⟩
      | text b font style metrics limit =>
        obtain ⟨r, d', e, -, h'⟩ := Desk.text_ok hash h h3 ha.1 ha.2.1 ha.2.2 style metrics limit
        exact ⟨d', by unfold Desk.step; simp only [e, Option.map_some], h'⟩
    obtain ⟨d1, e1, h1⟩ := step
    obtain ⟨d2, e2, h2⟩ := play_ok hash h3 rest h1 fun a h => ha a (List.mem_cons_of_mem _ h)
    exact ⟨d2, by simp only [Desk.play, e1, Option.bind_some, e2], h2⟩

/-- はじめは、内蔵フォントだけ。 -/
theorem Desk.new_ok [Length F] {e : Engine F} (he : e.Fair grow) (ascii : Bool) (n : Nat) : (⟨e, Fonts.new ascii, {}⟩ : Desk F).Ok grow n :=
  ⟨he, Fonts.new_ok ascii, Memo.new_ok ..⟩

end Solfege.Shaping
