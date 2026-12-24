import Solfege.Lines
/-!
# SHA-256 (`slf_sha256.c`)

コンパイル済みの UI (`.cwasm`) は機械語なので、改変されたものを読み込めば何でもできてしまう。だから、埋め込んだ SHA-256 と一致した
ときにしか読み込まない。示すのは、どんな長さの入力でも

* 配列の外を読み書きしない (`none` にならない)
* 実装のように「64 バイトずつ済ませて、余りだけを別の配列で仕上げる」やり方が、規格 (FIPS 180-4) のとおり「入力の後ろに
  0x80 と 0 と長さを足してから、頭から 64 バイトずつ処理する」やり方と、同じ値になる

別の入力が同じ値にならないこと (衝突のないこと) は、証明できることではない。SHA-256 の性質として信頼する。
-/
namespace Solfege.Sha
open Solfege.Lines (put)

def K : Array UInt32 := #[
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
  0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
  0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
  0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
  0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
  0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
  0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2]

/-- a から h までの 8 語 -/
structure State where
  a : UInt32
  b : UInt32
  c : UInt32
  d : UInt32
  e : UInt32
  f : UInt32
  g : UInt32
  h : UInt32
deriving DecidableEq

def initial : State := ⟨0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19⟩

def rotr (x n : UInt32) : UInt32 := x >>> n ||| x <<< (32 - n)

/-- i から 4 バイト (ビッグエンディアン) -/
def load (get : Nat → Option UInt8) (i : Nat) : Option UInt32 :=
  (get i).bind fun a => (get (i + 1)).bind fun b => (get (i + 2)).bind fun c => (get (i + 3)).map fun d =>
    a.toUInt32 <<< 24 ||| b.toUInt32 <<< 16 ||| c.toUInt32 <<< 8 ||| d.toUInt32

def loadAll (get : Nat → Option UInt8) : Nat → Nat → Array UInt32 → Option (Array UInt32)
  | 0, _, w => some w
  | n + 1, i, w => (load get (i * 4)).bind fun x => loadAll get n (i + 1) (w.push x)

/-- 16 語を 64 語に増やす。 -/
def grow : Nat → Array UInt32 → Option (Array UInt32)
  | 0, w => some w
  | n + 1, w =>
    (w[w.size - 15]?).bind fun x => (w[w.size - 2]?).bind fun y => (w[w.size - 16]?).bind fun p => (w[w.size - 7]?).bind fun q =>
      grow n (w.push (p + (rotr x 7 ^^^ rotr x 18 ^^^ x >>> 3) + q + (rotr y 17 ^^^ rotr y 19 ^^^ y >>> 10)))

def round (v : State) (k w : UInt32) : State :=
  let t1 := v.h + (rotr v.e 6 ^^^ rotr v.e 11 ^^^ rotr v.e 25) + ((v.e &&& v.f) ^^^ (~~~v.e &&& v.g)) + k + w
  let t2 := (rotr v.a 2 ^^^ rotr v.a 13 ^^^ rotr v.a 22) + ((v.a &&& v.b) ^^^ (v.a &&& v.c) ^^^ (v.b &&& v.c))
  ⟨t1 + t2, v.a, v.b, v.c, v.d + t1, v.e, v.f, v.g⟩

def rounds (w : Array UInt32) : Nat → Nat → State → Option State
  | 0, _, v => some v
  | n + 1, i, v => (K[i]?).bind fun k => (w[i]?).bind fun x => rounds w n (i + 1) (round v k x)

def State.add (s v : State) : State := ⟨s.a + v.a, s.b + v.b, s.c + v.c, s.d + v.d, s.e + v.e, s.f + v.f, s.g + v.g, s.h + v.h⟩

/-- 64 バイトの処理。get は、その 64 バイトの i 番目を読む。 -/
def block (h : State) (get : Nat → Option UInt8) : Option State :=
  (loadAll get 16 0 #[]).bind fun w => (grow 48 w).bind fun w => (rounds w 64 0 h).map h.add

/-- `blocks_c`。b の p 番目から n 個 -/
def blocks (b : Array UInt8) : Nat → Nat → State → Option State
  | 0, _, h => some h
  | n + 1, p, h => (block h fun i => b[p + i]?).bind fun h => blocks b n (p + 64) h

/-! ### 余りの仕上げ -/

/-- `memcpy` -/
def copy (src : Array UInt8) : Nat → Nat → Nat → Array UInt8 → Option (Array UInt8)
  | 0, _, _, dst => some dst
  | n + 1, s, d, dst => (src[s]?).bind fun x => (put dst d x).bind fun dst => copy src n (s + 1) (d + 1) dst

/-- 長さ (ビット) を、end の手前の 8 バイトに置く。 -/
def stamp (bits : UInt64) (stop : Nat) : Nat → Array UInt8 → Option (Array UInt8)
  | 0, t => some t
  | i + 1, t => (put t (stop - 1 - i) (bits >>> UInt64.ofNat (i * 8)).toUInt8).bind (stamp bits stop i)

/-- 余り + 0x80 + 0 埋め + 長さ -/
def tail (b : Array UInt8) : Option (Array UInt8) :=
  let rest := b.size % 64
  (copy b rest (b.size - rest) 0 (Array.replicate 128 0)).bind fun t =>
    (put t rest 0x80).bind fun t => stamp (UInt64.ofNat b.size * 8) (if rest < 56 then 64 else 128) 8 t

/-- `slf_sha256` -/
def digest (b : Array UInt8) : Option State :=
  (blocks b (b.size / 64) 0 initial).bind fun h => (tail b).bind fun t => blocks t ((if b.size % 64 < 56 then 64 else 128) / 64) 0 h

/-- 出力の 32 バイト -/
def State.bytes (s : State) : List UInt8 :=
  [s.a, s.b, s.c, s.d, s.e, s.f, s.g, s.h].flatMap fun (x : UInt32) => [(x >>> 24).toUInt8, (x >>> 16).toUInt8, (x >>> 8).toUInt8, x.toUInt8]

/-! ### 規格 (FIPS 180-4 の 5.1.1 と 6.2) -/

/-- 長さ (ビット) の 8 バイト (ビッグエンディアン) -/
def size64 (n : Nat) : List UInt8 := (List.range 8).map fun i => ((UInt64.ofNat n * 8) >>> UInt64.ofNat ((7 - i) * 8)).toUInt8

/-- 0x80、64 の倍数になるまでの 0、長さ -/
def pad (b : Array UInt8) : Array UInt8 := b ++ (0x80 :: List.replicate (((b.size + 8) / 64 + 1) * 64 - b.size - 9) 0 ++ size64 b.size).toArray

def standard (b : Array UInt8) : Option State := blocks (pad b) ((pad b).size / 64) 0 initial

-- 規格の例題
example : (standard "abc".toUTF8.data).map State.bytes = some
    [0xba, 0x78, 0x16, 0xbf, 0x8f, 0x01, 0xcf, 0xea, 0x41, 0x41, 0x40, 0xde, 0x5d, 0xae, 0x22, 0x23,
     0xb0, 0x03, 0x61, 0xa3, 0x96, 0x17, 0x7a, 0x9c, 0xb4, 0x10, 0xff, 0x61, 0xf2, 0x00, 0x15, 0xad] := by decide +kernel
example : (standard "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".toUTF8.data).map State.bytes = some
    [0x24, 0x8d, 0x6a, 0x61, 0xd2, 0x06, 0x38, 0xb8, 0xe5, 0xc0, 0x26, 0x93, 0x0c, 0x3e, 0x60, 0x39,
     0xa3, 0x3c, 0xe4, 0x59, 0x64, 0xff, 0x21, 0x67, 0xf6, 0xec, 0xed, 0xd4, 0x19, 0xdb, 0x06, 0xc1] := by decide +kernel

/-! ## 証明 -/

theorem put_eq {a : Array α} {i : Nat} (v : α) (h : i < a.size) : put a i v = some (a.set i v h) := by simp [put, h]

theorem load_ok (get : Nat → Option UInt8) (i : Nat) (h : ∀ j, j < 4 → ∃ x, get (i + j) = some x) : ∃ x, load get i = some x := by
  obtain ⟨a, ha⟩ := h 0 (by omega)
  obtain ⟨b, hb⟩ := h 1 (by omega)
  obtain ⟨c, hc⟩ := h 2 (by omega)
  obtain ⟨d, hd⟩ := h 3 (by omega)
  unfold load
  rw [Nat.add_zero] at ha
  rw [ha, hb, hc, hd]
  exact ⟨_, rfl⟩

theorem loadAll_ok (get : Nat → Option UInt8) (h : ∀ j, j < 64 → ∃ x, get j = some x) : ∀ (n i : Nat) (w : Array UInt32), i + n = 16 →
    ∃ w', loadAll get n i w = some w' ∧ w'.size = w.size + n
  | 0, _, w, _ => ⟨w, rfl, rfl⟩
  | n + 1, i, w, hi => by
    obtain ⟨x, hx⟩ := load_ok get (i * 4) fun j hj => h _ (by omega)
    obtain ⟨w', e, hs⟩ := loadAll_ok get h n (i + 1) (w.push x) (by omega)
    exact ⟨w', by unfold loadAll; rw [hx]; exact e, by simp only [Array.size_push] at hs; omega⟩

theorem grow_ok : ∀ (n : Nat) (w : Array UInt32), 16 ≤ w.size → ∃ w', grow n w = some w' ∧ w'.size = w.size + n
  | 0, w, _ => ⟨w, rfl, rfl⟩
  | n + 1, w, h => by
    unfold grow
    rw [Array.getElem?_eq_getElem (by omega), Array.getElem?_eq_getElem (by omega), Array.getElem?_eq_getElem (by omega), Array.getElem?_eq_getElem (by omega)]
    simp only [Option.bind_some]
    obtain ⟨w', e, hs⟩ := grow_ok n (w.push _) (by simp only [Array.size_push]; omega)
    exact ⟨w', e, by simp only [Array.size_push] at hs; omega⟩

theorem rounds_ok (w : Array UInt32) (hw : w.size = 64) : ∀ (n i : Nat) (v : State), i + n = 64 → ∃ v', rounds w n i v = some v'
  | 0, _, v, _ => ⟨v, rfl⟩
  | n + 1, i, v, h => by
    unfold rounds
    have hk : K.size = 64 := by decide
    rw [Array.getElem?_eq_getElem (by omega), Array.getElem?_eq_getElem (by omega)]
    exact rounds_ok w hw n (i + 1) _ (by omega)

/-- 64 バイトがそろっていれば、必ず終わりまで進む。 -/
theorem block_ok (h : State) (get : Nat → Option UInt8) (hg : ∀ j, j < 64 → ∃ x, get j = some x) : ∃ h', block h get = some h' := by
  obtain ⟨w, e1, s1⟩ := loadAll_ok get hg 16 0 #[] (by omega)
  obtain ⟨w', e2, s2⟩ := grow_ok 48 w (by simp at s1; omega)
  obtain ⟨v, e3⟩ := rounds_ok w' (by simp at s1; omega) 64 0 h (by omega)
  exact ⟨h.add v, by unfold block; rw [e1, Option.bind_some, e2, Option.bind_some, e3]; rfl⟩

theorem loadAll_congr (get get' : Nat → Option UInt8) (h : ∀ j, j < 64 → get j = get' j) : ∀ (n i : Nat) (w : Array UInt32), i + n = 16 →
    loadAll get n i w = loadAll get' n i w
  | 0, _, _, _ => rfl
  | n + 1, i, w, hi => by
    unfold loadAll
    have : load get (i * 4) = load get' (i * 4) := by
      unfold load
      rw [h _ (by omega), h _ (by omega), h _ (by omega), h _ (by omega)]
    rw [this]
    cases load get' (i * 4) with
    | none => rfl
    | some x => exact loadAll_congr get get' h n (i + 1) _ (by omega)

theorem blocks_ok (b : Array UInt8) : ∀ (n p : Nat) (h : State), p + n * 64 ≤ b.size → ∃ h', blocks b n p h = some h'
  | 0, _, h, _ => ⟨h, rfl⟩
  | n + 1, p, h, hp => by
    obtain ⟨h1, e1⟩ := block_ok h (fun i => b[p + i]?) fun j hj => ⟨b[p + j], Array.getElem?_eq_getElem (by omega)⟩
    obtain ⟨h2, e2⟩ := blocks_ok b n (p + 64) h1 (by omega)
    exact ⟨h2, by unfold blocks; rw [e1]; exact e2⟩

theorem block_congr (h : State) (get get' : Nat → Option UInt8) (e : ∀ j, j < 64 → get j = get' j) : block h get = block h get' := by
  unfold block
  rw [loadAll_congr get get' e 16 0 #[] (by omega)]

/-- 読む所の中身が同じなら、結果も同じ。 -/
theorem blocks_congr (a b : Array UInt8) : ∀ (n p q : Nat) (h : State), (∀ i, i < n * 64 → a[p + i]? = b[q + i]?) → blocks a n p h = blocks b n q h
  | 0, _, _, _, _ => rfl
  | n + 1, p, q, h, e => by
    have next : ∀ h1, blocks a n (p + 64) h1 = blocks b n (q + 64) h1 := fun h1 => blocks_congr a b n (p + 64) (q + 64) h1 fun i hi => by
      have := e (64 + i) (by omega)
      rw [Nat.add_assoc, Nat.add_assoc]
      exact this
    unfold blocks
    rw [block_congr h _ (fun i => b[q + i]?) fun j hj => e j (by omega)]
    simp only [next]

theorem blocks_succ (b : Array UInt8) (n p : Nat) (h : State) : blocks b (n + 1) p h = (block h fun i => b[p + i]?).bind fun h => blocks b n (p + 64) h := rfl

theorem blocks_append (b : Array UInt8) : ∀ (m n p : Nat) (h : State), blocks b (m + n) p h = (blocks b m p h).bind fun h => blocks b n (p + m * 64) h
  | 0, n, p, h => by simp [blocks]
  | m + 1, n, p, h => by
    rw [Nat.add_right_comm, blocks_succ, blocks_succ]
    cases block h fun i => b[p + i]? with
    | none => rfl
    | some h1 =>
      simp only [Option.bind_some]
      have : p + (m + 1) * 64 = p + 64 + m * 64 := by omega
      rw [blocks_append b m n (p + 64) h1, this]

theorem copy_ok (src : Array UInt8) : ∀ (n s d : Nat) (dst : Array UInt8), s + n ≤ src.size → d + n ≤ dst.size →
    ∃ dst', copy src n s d dst = some dst' ∧ dst'.size = dst.size ∧ ∀ j, dst'[j]? = if d ≤ j ∧ j < d + n then src[s + (j - d)]? else dst[j]?
  | 0, _, _, dst, _, _ => ⟨dst, rfl, rfl, fun j => by rw [ite_eq_right (by omega)]⟩
  | n + 1, s, d, dst, h1, h2 => by
    have hs : s < src.size := by omega
    have hd : d < dst.size := by omega
    obtain ⟨t, e1, e2, e3⟩ := copy_ok src n (s + 1) (d + 1) (dst.set d src[s] hd) (by omega) (by simp; omega)
    refine ⟨t, by unfold copy; rw [Array.getElem?_eq_getElem hs, Option.bind_some, put_eq _ hd]; exact e1, by simpa using e2, fun j => ?_⟩
    rw [e3, Array.getElem?_set]
    by_cases hj : j = d
    · subst hj
      rw [ite_eq_right (by omega), ite_eq_left rfl, ite_eq_left (by omega), Nat.sub_self, Nat.add_zero, Array.getElem?_eq_getElem hs]
    · by_cases hr : d + 1 ≤ j ∧ j < d + 1 + n
      · rw [ite_eq_left hr, ite_eq_left (by omega)]; congr 1; omega
      · rw [ite_eq_right hr, ite_eq_right (Ne.symm hj), ite_eq_right (by omega)]

theorem stamp_ok (bits : UInt64) (stop : Nat) : ∀ (n : Nat) (t : Array UInt8), n ≤ 8 → 8 ≤ stop → stop ≤ t.size →
    ∃ t', stamp bits stop n t = some t' ∧ t'.size = t.size ∧
      ∀ j, t'[j]? = if stop - n ≤ j ∧ j < stop then some (bits >>> UInt64.ofNat ((stop - 1 - j) * 8)).toUInt8 else t[j]?
  | 0, t, _, _, _ => ⟨t, rfl, rfl, fun j => by rw [ite_eq_right (by omega)]⟩
  | n + 1, t, h1, h2, h3 => by
    have hi : stop - 1 - n < t.size := by omega
    obtain ⟨t', e1, e2, e3⟩ := stamp_ok bits stop n (t.set (stop - 1 - n) (bits >>> UInt64.ofNat (n * 8)).toUInt8 hi) (by omega) h2 (by simpa using h3)
    refine ⟨t', by unfold stamp; rw [put_eq _ hi]; exact e1, by simpa using e2, fun j => ?_⟩
    rw [e3, Array.getElem?_set]
    by_cases hj : j = stop - 1 - n
    · subst hj
      rw [ite_eq_right (by omega), ite_eq_left rfl, ite_eq_left (by omega)]
      congr 5; omega
    · by_cases hr : stop - n ≤ j ∧ j < stop
      · rw [ite_eq_left hr, ite_eq_left (by omega)]
      · rw [ite_eq_right hr, ite_eq_right (Ne.symm hj), ite_eq_right (by omega)]

theorem pad_size (b : Array UInt8) : (pad b).size = ((b.size + 8) / 64 + 1) * 64 := by
  simp only [pad, size64, Array.size_append, List.size_toArray, List.length_append, List.length_cons, List.length_replicate, List.length_map, List.length_range]
  omega

theorem pad_get (b : Array UInt8) (j : Nat) (hj : j < (pad b).size) :
    (pad b)[j]? = if j < b.size then b[j]? else if j = b.size then some 0x80
      else if j < (pad b).size - 8 then some 0 else some ((UInt64.ofNat b.size * 8) >>> UInt64.ofNat (((pad b).size - 1 - j) * 8)).toUInt8 := by
  have hs := pad_size b
  generalize hz : (pad b).size = z at hj hs ⊢
  simp only [pad, Array.getElem?_append]
  by_cases h1 : j < b.size
  · rw [ite_eq_left h1, ite_eq_left h1]
  · rw [ite_eq_right h1, ite_eq_right h1, List.getElem?_toArray]
    by_cases h2 : j = b.size
    · rw [ite_eq_left h2, h2]; simp
    · rw [ite_eq_right h2]
      obtain ⟨k, rfl⟩ : ∃ k, j = b.size + (k + 1) := ⟨j - b.size - 1, by omega⟩
      rw [Nat.add_sub_cancel_left, List.cons_append, List.getElem?_cons_succ, List.getElem?_append, List.length_replicate]
      by_cases h3 : b.size + (k + 1) < z - 8
      · rw [ite_eq_left h3, ite_eq_left (by omega), List.getElem?_replicate, ite_eq_left (by omega)]
      · rw [ite_eq_right h3, ite_eq_right (by omega)]
        simp only [size64, List.getElem?_map]
        rw [List.getElem?_range (by omega)]
        simp only [Option.map_some]
        congr 5; omega

theorem tail_ok (b : Array UInt8) :
    ∃ t, tail b = some t ∧ t.size = 128 ∧
      ∀ i, i < (if b.size % 64 < 56 then 64 else 128) → t[i]? = (pad b)[b.size / 64 * 64 + i]? := by
  have hm : b.size % 64 < 64 := Nat.mod_lt _ (by decide)
  obtain ⟨t1, e1, s1, g1⟩ := copy_ok b (b.size % 64) (b.size - b.size % 64) 0 (Array.replicate 128 0) (by omega) (by simp; omega)
  rw [Array.size_replicate] at s1
  have hr : b.size % 64 < t1.size := by omega
  generalize hstop : (if b.size % 64 < 56 then 64 else 128) = stop
  have hstop' : stop = 64 ∧ b.size % 64 < 56 ∨ stop = 128 ∧ 56 ≤ b.size % 64 := by
    by_cases h : b.size % 64 < 56
    · rw [ite_eq_left h] at hstop; omega
    · rw [ite_eq_right h] at hstop; omega
  obtain ⟨t2, e2, s2, g2⟩ := stamp_ok (UInt64.ofNat b.size * 8) stop 8 (t1.set (b.size % 64) 0x80 hr) (by omega) (by omega) (by simp; omega)
  refine ⟨t2, ?_, by simpa [s1] using s2, ?_⟩
  · unfold tail
    simp only [e1, Option.bind_some, put_eq _ hr, hstop]
    exact e2
  · intro i hi
    have hz := pad_size b
    have hz' : (pad b).size = b.size / 64 * 64 + stop := by omega
    rw [pad_get b _ (by omega), g2, Array.getElem?_set, g1, hz']
    by_cases c1 : i < b.size % 64
    · rw [ite_eq_right (by omega), ite_eq_right (by omega), ite_eq_left (by omega), ite_eq_left (by omega)]
      congr 1; omega
    · by_cases c2 : i = b.size % 64
      · rw [ite_eq_right (by omega), ite_eq_left c2.symm, ite_eq_right (by omega), ite_eq_left (by omega)]
      · by_cases c3 : i < stop - 8
        · rw [ite_eq_right (by omega), ite_eq_right (Ne.symm c2), ite_eq_right (by omega), ite_eq_right (by omega), ite_eq_right (by omega), ite_eq_left (by omega),
            Array.getElem?_replicate, ite_eq_left (by omega)]
        · rw [ite_eq_left (by omega), ite_eq_right (by omega), ite_eq_right (by omega), ite_eq_right (by omega)]
          congr 5; omega

/-- **どんな長さの入力でも、配列の外に触らず、規格のとおりの値になる。** -/
theorem digest_ok (b : Array UInt8) : ∃ h, digest b = some h ∧ standard b = some h := by
  have hz := pad_size b
  obtain ⟨t, e, ht, hg⟩ := tail_ok b
  have hn : (pad b).size / 64 = b.size / 64 + (if b.size % 64 < 56 then 64 else 128) / 64 := by
    by_cases h : b.size % 64 < 56
    · rw [ite_eq_left h]; omega
    · rw [ite_eq_right h]; omega
  have hs : standard b = digest b := by
    unfold standard digest
    rw [hn, blocks_append, blocks_congr (pad b) b (b.size / 64) 0 0 initial fun i hi => by
      rw [pad_get b _ (by omega), ite_eq_left (by omega)]]
    congr 1
    funext h
    rw [e, Option.bind_some]
    refine blocks_congr (pad b) t _ _ _ h fun i hi => ?_
    have := hg i (by by_cases c : b.size % 64 < 56
                     · rw [ite_eq_left c] at hi ⊢; omega
                     · rw [ite_eq_right c] at hi ⊢; omega)
    rw [Nat.zero_add, Nat.zero_add, this]
  obtain ⟨h1, e1⟩ := blocks_ok b (b.size / 64) 0 initial (by omega)
  obtain ⟨h2, e2⟩ := blocks_ok t ((if b.size % 64 < 56 then 64 else 128) / 64) 0 h1 (by split <;> omega)
  have hd : digest b = some h2 := by unfold digest; rw [e1, Option.bind_some, e, Option.bind_some, e2]
  exact ⟨h2, hd, by rw [hs, hd]⟩

end Solfege.Sha
