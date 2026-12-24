import Solfege.Lines
/-!
# ゲームから UI へ配る状態 (`StateWriter`・`Topics`)

ゲームの値はバイト列に直して 64 ビットの語に詰め、topic ごとに最新のものだけを覚えておく。UI には 4 語ずつ渡す。
示すのは、どんな値をどんな順に入れても

* 配列の外を読み書きしない (`none` にならない)。上限を超えた値は、途中まで書いて断る
* UI に渡るのは、最後に入れた値そのもの。長い値の後に短い値を入れても、前の値の残りは渡らない
-/
namespace Solfege.Topics
open Solfege.Lines (put)

/-! ### 値をバイト列にする (`StateWriter`) -/

structure Writer where
  words : Array UInt64
  n     : Nat := 0
  over  : Bool := false

/-- 末尾に 4 語の余白を取る。 -/
def Writer.new (max : Nat) : Writer := { words := Array.replicate ((max + 7) / 8 + 4) 0 }

/-- `u8` -/
def Writer.u8 (max : Nat) (w : Writer) (v : UInt8) : Option Writer :=
  if w.n ≥ max then some { w with over := true }
  else (w.words[w.n / 8]?).bind fun x =>
    (put w.words (w.n / 8) (x ||| v.toUInt64 <<< UInt64.ofNat (w.n % 8 * 8))).map fun words => { w with words, n := w.n + 1 }

def Writer.all (max : Nat) (w : Writer) : List UInt8 → Option Writer
  | [] => some w
  | v :: vs => (w.u8 max v).bind fun w => w.all max vs

/-- `word` -/
def Writer.word (w : Writer) (i : Nat) : UInt64 := (w.words[i]?).getD 0

/-! ### 置き場 (`Topics`) -/

/-- topic 1 つの置き場。渡していないかどうかは `Host.lean` で扱う。 -/
structure Slot where
  words   : Array UInt64 := Array.replicate 4 0
  bytes   : Nat := 0
  version : UInt32 := 0
  stored  : Bool := false
deriving Inhabited

/-- `room`。4 語ずつ渡すので、余りの 0 を含めて確保しておく。 -/
def Slot.room (s : Slot) (k : Nat) : Array UInt64 := if s.words.size < k then Array.replicate ((k + 3) / 4 * 4) 0 else s.words

/-- i 番目から n 語を写す。違うものがあれば `false` -/
def copy (src : Nat → UInt64) : Nat → Nat → Array UInt64 → Bool → Option (Array UInt64 × Bool)
  | 0, _, dst, same => some (dst, same)
  | n + 1, i, dst, same =>
    (dst[i]?).bind fun x =>
      if x = src i then copy src n (i + 1) dst same else (put dst i (src i)).bind fun dst => copy src n (i + 1) dst false

/-- `mark` の、残りかすを消す所 -/
def wipe : Nat → Nat → Array UInt64 → Option (Array UInt64)
  | 0, _, a => some a
  | n + 1, i, a => (put a i 0).bind (wipe n (i + 1))

/-- `put`。src の先頭から、n バイトの値を入れる。 -/
def Slot.put (s : Slot) (src : Nat → UInt64) (n : Nat) : Option Slot :=
  let k := (n + 7) / 8
  (copy src k 0 (s.room k) (s.stored && s.bytes == n)).bind fun (words, same) =>
    if same then some { s with words }
    else (wipe (words.size - k) k words).map fun words => { words, bytes := n, version := s.version + 1, stored := true }

/-- 型付きの値を入れる。大きすぎれば断る。 -/
def Slot.putBytes (max : Nat) (s : Slot) (v : List UInt8) : Option (Slot × Bool) :=
  ((Writer.new max).all max v).bind fun w => if w.over then some (s, false) else (s.put w.word w.n).map (·, true)

/-- 数値だけの値を入れる (`NumTopic`)。data の先頭から size 語を使う。 -/
def Slot.putWords (max : Nat) (s : Slot) (size : Nat) (data : Array UInt64) : Option (Slot × Bool) :=
  if data.size < size ∨ size * 8 > max then some (s, false)
  else (s.put (fun i => (data[i]?).getD 0) (size * 8)).map (·, true)

/-! ### UI に渡す (`send`) -/

inductive Msg where
  | push (version : UInt32) (a b c : UInt64)
  | start (version : UInt32) (bytes : Nat)
  | chunk (a b c d : UInt64)
  | commit

def quad (a : Array UInt64) (i : Nat) : Option Msg :=
  (a[i]?).bind fun x => (a[i + 1]?).bind fun y => (a[i + 2]?).bind fun z => (a[i + 3]?).map fun w => .chunk x y z w

/-- i 語目から後ろを、4 語ずつ。 -/
def chunks (a : Array UInt64) (n i : Nat) : Option (List Msg) :=
  if i * 8 < n then (quad a i).bind fun m => (chunks a n (i + 4)).map (m :: ·) else some [.commit]
termination_by n - i * 8

def Slot.send (s : Slot) : Option (List Msg) :=
  if s.bytes = 24 then (s.words[0]?).bind fun a => (s.words[1]?).bind fun b => (s.words[2]?).map fun c => [.push s.version a b c]
  else (chunks s.words s.bytes 0).map (.start s.version s.bytes :: ·)

/-- UI が受け取った語 -/
def words : List Msg → List UInt64
  | [] => []
  | .push _ a b c :: l => a :: b :: c :: words l
  | .chunk a b c d :: l => a :: b :: c :: d :: words l
  | _ :: l => words l

/-! ## 証明 -/

theorem put_eq {a : Array α} {i : Nat} (v : α) (h : i < a.size) : put a i v = some (a.set i v h) := by simp [put, h]

/-- b の i 番目のバイト。外は 0 -/
def byte (b : List UInt8) (i : Nat) : UInt64 := ((b[i]?).getD 0).toUInt64

/-- バイト列を詰めたときの、i 語目 (リトルエンディアン) -/
def pack (b : List UInt8) (i : Nat) : UInt64 :=
  byte b (i * 8) ||| byte b (i * 8 + 1) <<< 8 ||| byte b (i * 8 + 2) <<< 16 ||| byte b (i * 8 + 3) <<< 24 |||
    byte b (i * 8 + 4) <<< 32 ||| byte b (i * 8 + 5) <<< 40 ||| byte b (i * 8 + 6) <<< 48 ||| byte b (i * 8 + 7) <<< 56

theorem byte_push (b : List UInt8) (v : UInt8) (i : Nat) : byte (b ++ [v]) i = if i = b.length then v.toUInt64 else byte b i := by
  unfold byte
  rw [List.getElem?_append]
  by_cases h : i < b.length
  · rw [ite_eq_left h, ite_eq_right (by omega)]
  · rw [ite_eq_right h]
    by_cases h1 : i = b.length
    · subst h1; simp
    · rw [ite_eq_right h1, List.getElem?_eq_none (by simp; omega), List.getElem?_eq_none (by omega)]

theorem byte_out (b : List UInt8) (i : Nat) (h : b.length ≤ i) : byte b i = 0 := by simp [byte, List.getElem?_eq_none h]

theorem pack_out (b : List UInt8) (i : Nat) (h : (b.length + 7) / 8 ≤ i) : pack b i = 0 := by
  unfold pack
  rw [byte_out b _ (by omega), byte_out b _ (by omega), byte_out b _ (by omega), byte_out b _ (by omega), byte_out b _ (by omega),
    byte_out b _ (by omega), byte_out b _ (by omega), byte_out b _ (by omega)]
  rfl

theorem pack_push (b : List UInt8) (v : UInt8) (i : Nat) :
    pack (b ++ [v]) i = if i = b.length / 8 then pack b i ||| v.toUInt64 <<< UInt64.ofNat (b.length % 8 * 8) else pack b i := by
  unfold pack
  simp only [byte_push]
  by_cases h : i = b.length / 8
  · rw [ite_eq_left h]
    have hr : b.length % 8 < 8 := Nat.mod_lt _ (by decide)
    have hd : b.length = i * 8 + b.length % 8 := by omega
    generalize b.length % 8 = r at hr hd
    have out : ∀ j, r ≤ j → byte b (i * 8 + j) = 0 := fun j hj => byte_out b _ (by omega)
    have out0 : r = 0 → byte b (i * 8) = 0 := fun hj => byte_out b _ (by omega)
    clear h
    match r, hr with
    | 0, _ => simp [hd, out, out0]
    | 1, _ => simp [hd, out]
    | 2, _ => simp [hd, out]
    | 3, _ => simp [hd, out]
    | 4, _ => simp [hd, out]
    | 5, _ => simp [hd, out]
    | 6, _ => simp [hd, out]
    | 7, _ => simp [hd, out]
  · rw [ite_eq_right h, ite_eq_right (by omega), ite_eq_right (by omega), ite_eq_right (by omega), ite_eq_right (by omega), ite_eq_right (by omega),
      ite_eq_right (by omega), ite_eq_right (by omega), ite_eq_right (by omega)]

/-- 書いている途中で成り立っていること。b は書いたもの。 -/
structure Writer.Ok (max : Nat) (w : Writer) (b : List UInt8) : Prop where
  size : w.words.size = (max + 7) / 8 + 4
  n    : w.n = min b.length max
  over : w.over = decide (b.length > max)
  word : b.length ≤ max → ∀ i, w.word i = pack b i

theorem writer_new (max : Nat) : (Writer.new max).Ok max [] := by
  refine ⟨by simp [Writer.new], by simp [Writer.new], by simp [Writer.new], fun _ i => ?_⟩
  rw [pack_out [] i (by simp)]
  simp only [Writer.word, Writer.new, Array.getElem?_replicate]
  split <;> rfl

theorem u8_ok {max : Nat} {w : Writer} {b : List UInt8} (h : w.Ok max b) (v : UInt8) : ∃ w', w.u8 max v = some w' ∧ w'.Ok max (b ++ [v]) := by
  unfold Writer.u8
  have hn := h.n
  by_cases hm : w.n ≥ max
  · rw [ite_eq_left hm]
    exact ⟨_, rfl, h.size, by simp only [List.length_append, List.length_cons, List.length_nil]; omega,
      by simp only [List.length_append, List.length_cons, List.length_nil]; simp; omega,
      by intro hl; simp only [List.length_append, List.length_cons, List.length_nil] at hl; omega⟩
  · rw [ite_eq_right hm]
    have hb : b.length < max := by omega
    have hn' : w.n = b.length := by omega
    have hi : w.n / 8 < w.words.size := by rw [h.size]; omega
    rw [Array.getElem?_eq_getElem hi, Option.bind_some, put_eq _ hi]
    refine ⟨_, rfl, by simpa using h.size, by simp only [List.length_append, List.length_cons, List.length_nil]; omega, ?_, ?_⟩
    · have := h.over
      simp only [List.length_append, List.length_cons, List.length_nil]
      rw [this]; simp; omega
    · intro _ i
      have hw := h.word (by omega) i
      simp only [Writer.word, Array.getElem?_set] at hw ⊢
      rw [pack_push, ← hw, ← hn']
      by_cases e : i = w.n / 8
      · subst e
        rw [ite_eq_left rfl, ite_eq_left rfl, Array.getElem?_eq_getElem hi]
        rfl
      · rw [ite_eq_right (Ne.symm e), ite_eq_right e]

theorem all_ok {max : Nat} : ∀ (vs : List UInt8) {w : Writer} {b : List UInt8}, w.Ok max b → ∃ w', w.all max vs = some w' ∧ w'.Ok max (b ++ vs)
  | [], w, b, h => ⟨w, rfl, by simpa using h⟩
  | v :: vs, w, b, h => by
    obtain ⟨w1, e1, h1⟩ := u8_ok h v
    obtain ⟨w2, e2, h2⟩ := all_ok vs h1
    exact ⟨w2, by unfold Writer.all; rw [e1]; exact e2, by simpa using h2⟩

/-- 置き場が、いつでも満たしていること。value は入れた値の語。 -/
structure Slot.Ok (s : Slot) (value : Nat → UInt64) : Prop where
  four  : s.words.size % 4 = 0 ∧ 4 ≤ s.words.size
  room  : s.bytes ≤ s.words.size * 8
  words : ∀ i w, s.words[i]? = some w → w = if i < (s.bytes + 7) / 8 then value i else 0

theorem copy_ok (src : Nat → UInt64) : ∀ (n i : Nat) (dst : Array UInt64) (same : Bool), i + n ≤ dst.size →
    ∃ dst' same', copy src n i dst same = some (dst', same') ∧ dst'.size = dst.size ∧
      (∀ j, dst'[j]? = if i ≤ j ∧ j < i + n then some (src j) else dst[j]?) ∧ (same' = true → same = true ∧ dst' = dst)
  | 0, i, dst, same, _ => ⟨dst, same, rfl, rfl, fun j => by rw [ite_eq_right (by omega)], fun h => ⟨h, rfl⟩⟩
  | n + 1, i, dst, same, h => by
    have hi : i < dst.size := by omega
    unfold copy
    rw [Array.getElem?_eq_getElem hi, Option.bind_some]
    by_cases e : dst[i] = src i
    · rw [ite_eq_left e]
      obtain ⟨d, b, e1, e2, e3, e4⟩ := copy_ok src n (i + 1) dst same (by omega)
      refine ⟨d, b, e1, e2, fun j => ?_, e4⟩
      rw [e3]
      by_cases hj : j = i
      · subst hj
        rw [ite_eq_right (by omega), ite_eq_left (by omega), Array.getElem?_eq_getElem hi, e]
      · by_cases hr : i + 1 ≤ j ∧ j < i + 1 + n
        · rw [ite_eq_left hr, ite_eq_left (by omega)]
        · rw [ite_eq_right hr, ite_eq_right (by omega)]
    · rw [ite_eq_right e, put_eq _ hi, Option.bind_some]
      obtain ⟨d, b, e1, e2, e3, e4⟩ := copy_ok src n (i + 1) (dst.set i (src i) hi) false (by simp; omega)
      refine ⟨d, b, e1, by simpa using e2, fun j => ?_, fun hb => absurd (e4 hb).1 (by simp)⟩
      rw [e3, Array.getElem?_set]
      by_cases hj : j = i
      · subst hj
        rw [ite_eq_right (by omega), ite_eq_left rfl, ite_eq_left (by omega)]
      · by_cases hr : i + 1 ≤ j ∧ j < i + 1 + n
        · rw [ite_eq_left hr, ite_eq_left (by omega)]
        · rw [ite_eq_right hr, ite_eq_right (Ne.symm hj), ite_eq_right (by omega)]

theorem wipe_ok : ∀ (n i : Nat) (a : Array UInt64), i + n = a.size →
    ∃ a', wipe n i a = some a' ∧ a'.size = a.size ∧ ∀ j, a'[j]? = if i ≤ j ∧ j < a.size then some 0 else a[j]?
  | 0, i, a, h => ⟨a, rfl, rfl, fun j => by rw [ite_eq_right (by omega)]⟩
  | n + 1, i, a, h => by
    have hi : i < a.size := by omega
    obtain ⟨a', e1, e2, e3⟩ := wipe_ok n (i + 1) (a.set i 0 hi) (by simp; omega)
    refine ⟨a', by unfold wipe; rw [put_eq 0 hi]; exact e1, by simpa using e2, fun j => ?_⟩
    rw [e3, Array.getElem?_set, Array.size_set]
    by_cases hj : j = i
    · subst hj
      rw [ite_eq_right (by omega), ite_eq_left rfl, ite_eq_left (by omega)]
    · by_cases hr : i + 1 ≤ j ∧ j < a.size
      · rw [ite_eq_left hr, ite_eq_left (by omega)]
      · rw [ite_eq_right hr, ite_eq_right (Ne.symm hj), ite_eq_right (by omega)]

theorem room_ok {s : Slot} {value : Nat → UInt64} (h : s.Ok value) (k : Nat) : k ≤ (s.room k).size ∧ (s.room k).size % 4 = 0 ∧ 4 ≤ (s.room k).size := by
  have := h.four
  unfold Slot.room
  split
  · simp only [Array.size_replicate]; omega
  · omega

/-- **入れると、入れた値だけが残る。** -/
theorem put_ok {s : Slot} {value : Nat → UInt64} (h : s.Ok value) (src : Nat → UInt64) (n : Nat) :
    ∃ s', s.put src n = some s' ∧ s'.Ok src ∧ s'.bytes = n := by
  unfold Slot.put
  obtain ⟨r1, r2, r3⟩ := room_ok h ((n + 7) / 8)
  obtain ⟨d, b, e1, e2, e3, e4⟩ := copy_ok src ((n + 7) / 8) 0 (s.room ((n + 7) / 8)) (s.stored && s.bytes == n) (by omega)
  simp only [e1, Option.bind_some]
  cases b with
  | true =>
    obtain ⟨hs, hd⟩ := e4 rfl
    have hb : s.bytes = n := by simp at hs; exact hs.2
    have hr : s.room ((n + 7) / 8) = s.words := by
      have := h.room
      unfold Slot.room
      rw [ite_eq_right (by omega)]
    rw [hr] at hd e3
    subst hd
    refine ⟨_, by rw [ite_eq_left rfl], ⟨h.four, h.room, ?_⟩, hb⟩
    intro i w hw
    have h1 := h.words i w hw
    show w = if i < (s.bytes + 7) / 8 then src i else 0
    have h2 := e3 i
    rw [hb] at h1 ⊢
    by_cases hi : i < (n + 7) / 8
    · rw [ite_eq_left hi]
      rw [ite_eq_left (by omega), hw] at h2
      simpa using h2
    · rw [ite_eq_right hi] at h1 ⊢
      exact h1
  | false =>
    obtain ⟨a, f1, f2, f3⟩ := wipe_ok (d.size - (n + 7) / 8) ((n + 7) / 8) d (by omega)
    simp only [Bool.false_eq_true, ite_false, f1, Option.map_some]
    refine ⟨_, rfl, ⟨by simp only; omega, by simp only; omega, ?_⟩, rfl⟩
    intro i w hw
    simp only at hw ⊢
    rw [f3] at hw
    by_cases hi : i < (n + 7) / 8
    · rw [ite_eq_right (by omega), e3, ite_eq_left (by omega)] at hw
      rw [ite_eq_left hi]
      simpa using hw.symm
    · rw [ite_eq_right hi]
      by_cases hl : i < d.size
      · rw [ite_eq_left (by omega)] at hw
        simpa using hw.symm
      · rw [ite_eq_right (by omega), Array.getElem?_eq_none (by omega)] at hw
        simp at hw

theorem quad_ok {s : Slot} {value : Nat → UInt64} (h : s.Ok value) (i : Nat) (hi : i % 4 = 0) (hb : i * 8 < s.bytes) :
    ∃ a b c d, quad s.words i = some (.chunk a b c d) ∧ [a, b, c, d] = (List.range' i 4).map fun j => if j < (s.bytes + 7) / 8 then value j else 0 := by
  have := h.four
  have := h.room
  have get : ∀ j, j < s.words.size → s.words[j]? = some (if j < (s.bytes + 7) / 8 then value j else 0) := by
    intro j hj
    rw [Array.getElem?_eq_getElem hj, h.words j _ (Array.getElem?_eq_getElem hj)]
  unfold quad
  rw [get i (by omega), get (i + 1) (by omega), get (i + 2) (by omega), get (i + 3) (by omega)]
  exact ⟨_, _, _, _, rfl, rfl⟩

theorem chunks_ok {s : Slot} {value : Nat → UInt64} (h : s.Ok value) : ∀ (n i : Nat), n = s.bytes - i * 8 → i % 4 = 0 →
    ∃ l, chunks s.words s.bytes i = some l ∧
      words l = (List.range' i ((s.bytes - i * 8 + 31) / 32 * 4)).map fun j => if j < (s.bytes + 7) / 8 then value j else 0 := by
  intro n
  induction n using Nat.strongRecOn with
  | ind n ih =>
    intro i hn hi
    unfold chunks
    by_cases hb : i * 8 < s.bytes
    · rw [ite_eq_left hb]
      obtain ⟨a, b, c, d, e1, e2⟩ := quad_ok h i hi hb
      obtain ⟨l, f1, f2⟩ := ih (s.bytes - (i + 4) * 8) (by omega) (i + 4) rfl (by omega)
      refine ⟨.chunk a b c d :: l, by rw [e1, Option.bind_some, f1]; rfl, ?_⟩
      have : (s.bytes - i * 8 + 31) / 32 * 4 = 4 + (s.bytes - (i + 4) * 8 + 31) / 32 * 4 := by omega
      rw [this, ← List.range'_append_1, List.map_append, ← e2, ← f2]
      rfl
    · rw [ite_eq_right hb]
      refine ⟨_, rfl, ?_⟩
      have : (s.bytes - i * 8 + 31) / 32 * 4 = 0 := by omega
      rw [this]
      rfl

/-- **UI に渡るのは、最後に入れた値そのもの。** 端数は 0 で、前に入れた値の残りは入らない。 -/
theorem send_ok {s : Slot} {value : Nat → UInt64} (h : s.Ok value) :
    ∃ l, s.send = some l ∧ ∃ m, s.bytes ≤ m * 8 ∧ words l = (List.range m).map fun j => if j < (s.bytes + 7) / 8 then value j else 0 := by
  unfold Slot.send
  by_cases hb : s.bytes = 24
  · rw [ite_eq_left hb]
    have := h.four
    have get : ∀ j, j < s.words.size → s.words[j]? = some (if j < (s.bytes + 7) / 8 then value j else 0) := by
      intro j hj
      rw [Array.getElem?_eq_getElem hj, h.words j _ (Array.getElem?_eq_getElem hj)]
    rw [get 0 (by omega), get 1 (by omega), get 2 (by omega)]
    exact ⟨_, rfl, 3, by omega, rfl⟩
  · rw [ite_eq_right hb]
    obtain ⟨l, e1, e2⟩ := chunks_ok h _ 0 rfl rfl
    refine ⟨_, by rw [e1]; rfl, (s.bytes + 31) / 32 * 4, by omega, ?_⟩
    simp only [words, e2, List.range_eq_range']
    simp

theorem new_ok : ({} : Slot).Ok fun _ => 0 := by
  refine ⟨by simp, Nat.zero_le _, fun i w h => ?_⟩
  simp only [Array.getElem?_replicate] at h
  split at h <;> simp at h
  simp [← h]

/-- 入れる値。型付きのもの (バイト列) と、数値だけのもの。 -/
inductive Value where
  | bytes (v : List UInt8)
  | nums (size : Nat) (data : Array UInt64)
deriving Inhabited

/-- 受け付けるもの -/
def Value.fits (max : Nat) : Value → Prop
  | .bytes v => v.length ≤ max
  | .nums size data => size ≤ data.size ∧ size * 8 ≤ max

def Value.length : Value → Nat
  | .bytes v => v.length
  | .nums size _ => size * 8

def Value.word : Value → Nat → UInt64
  | .bytes v => pack v
  | .nums _ data => fun i => (data[i]?).getD 0

def Slot.set (max : Nat) (s : Slot) : Value → Option (Slot × Bool)
  | .bytes v => s.putBytes max v
  | .nums size data => s.putWords max size data

/-- 上限に収まる値は必ず入り、収まらない値は何も変えずに断る。 -/
theorem set_ok (max : Nat) {s : Slot} {value : Nat → UInt64} (h : s.Ok value) (v : Value) :
    (v.fits max ∧ ∃ s', s.set max v = some (s', true) ∧ s'.Ok v.word ∧ s'.bytes = v.length) ∨ (¬ v.fits max ∧ s.set max v = some (s, false)) := by
  cases v with
  | bytes v =>
    obtain ⟨w, e, hw⟩ := all_ok v (writer_new max)
    rw [List.nil_append] at hw
    simp only [Slot.set, Slot.putBytes, e, Option.bind_some, hw.over, Value.fits, Value.word, Value.length]
    by_cases hv : v.length > max
    · exact .inr ⟨by omega, by simp [hv]⟩
    · refine .inl ⟨by omega, ?_⟩
      have hn : w.n = v.length := by have := hw.n; omega
      have hf : w.word = pack v := funext (hw.word (by omega))
      obtain ⟨s', e1, e2, e3⟩ := put_ok h w.word w.n
      refine ⟨s', by simp [hv, e1], ?_, by omega⟩
      rwa [hf] at e2
  | nums size data =>
    simp only [Slot.set, Slot.putWords, Value.fits, Value.word, Value.length]
    by_cases hv : data.size < size ∨ size * 8 > max
    · exact .inr ⟨by omega, by rw [ite_eq_left hv]⟩
    · refine .inl ⟨by omega, ?_⟩
      obtain ⟨s', e1, e2, e3⟩ := put_ok h (fun i => (data[i]?).getD 0) (size * 8)
      exact ⟨s', by rw [ite_eq_right hv, e1]; rfl, e2, e3⟩

def Slot.run (max : Nat) (s : Slot) : List Value → Option Slot
  | [] => some s
  | v :: vs => (s.set max v).bind fun r => r.1.run max vs

/-- **どんな値をどんな順に入れても、配列の外に触らず、いつでも UI に渡せる。** -/
theorem run_ok (max : Nat) : ∀ (vs : List Value) {s : Slot} {value : Nat → UInt64}, s.Ok value →
    ∃ s' value', s.run max vs = some s' ∧ s'.Ok value' ∧ ∃ l, s'.send = some l
  | [], s, value, h => ⟨s, value, rfl, h, by obtain ⟨l, e, _⟩ := send_ok h; exact ⟨l, e⟩⟩
  | v :: vs, s, value, h => by
    rcases set_ok max h v with ⟨_, s1, e1, h1, _⟩ | ⟨_, e1⟩
    · obtain ⟨s2, v2, e2, h2, l2⟩ := run_ok max vs h1
      exact ⟨s2, v2, by unfold Slot.run; rw [e1]; exact e2, h2, l2⟩
    · obtain ⟨s2, v2, e2, h2, l2⟩ := run_ok max vs h
      exact ⟨s2, v2, by unfold Slot.run; rw [e1]; exact e2, h2, l2⟩

end Solfege.Topics
