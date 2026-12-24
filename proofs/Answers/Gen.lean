import Solfege.LongMap
/-!
# 突き合わせに使う乱数

証明したのは、実装そのものではなく、それを写した Lean の関数である。写し間違いがないことを、同じ乱数から作った大量の入力で確かめる。
ここで書いた答え (`proofs/expected/*.txt`) を、JVM の試験 (`*ProofTest`) と C の試験 (`scripts/run-proofs.sh`) が、実装の答えと比べる。

乱数の引き方も入力の作り方も、両方に同じものを書いてある。片方を直したら、もう片方も直すこと。
-/
namespace Solfege.Answers

abbrev Gen := StateM UInt64

/-- 途中で様子を書き出す関数の中でも、同じように引けるようにする。 -/
instance : MonadLift Gen (StateT UInt64 IO) := ⟨fun g => modifyGet g.run⟩

/-- splitmix64 -/
def next : Gen UInt64 := modifyGet fun s => (mix s, s + 0x9e3779b97f4a7c15)

/-- 0 以上 n 未満 -/
def below (n : Nat) : Gen Nat := do
  let r ← next
  return (r >>> 1).toNat % n

/-- `percent` % の割合で真 -/
def chance (percent : Nat) : Gen Bool := do
  let r ← below 100
  return r < percent

def pick [Inhabited α] (xs : Array α) : Gen α := do
  let i ← below xs.size
  return xs[i]!

/-- 要約に 1 語を足す。 -/
@[inline] def add (h x : UInt64) : UInt64 := mix (h ^^^ x)

def hex (x : UInt64) : String :=
  let d := String.ofList (Nat.toDigits 16 x.toNat)
  "".pushn '0' (16 - d.length) ++ d

/-- 種から始める乱数 -/
def seeded (seed : Nat) : UInt64 := mix (UInt64.ofNat seed)

end Solfege.Answers
