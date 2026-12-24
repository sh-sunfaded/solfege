#!/usr/bin/env bash
# 守りの証明 (proofs/README.md、SPEC §9) の検査。Linux だけで動かす。
#
#   scripts/run-proofs.sh check [出力先]  証明を確かめ、実装と突き合わせる答えが今の証明のものかを見て、C の側を突き合わせる (既定 out/proofs)
#   scripts/run-proofs.sh answers        答え (proofs/expected/) を書き直す
#
# Lean 4 は deps/vendor/lean (python3 -I deps/fetch.py lean) のもの、なければ PATH のものを使う。
# Scala の側の突き合わせ (*ProofTest) は、ここではなく sbt の testFull が動かす。
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD

# 同梱の clang が先に見つからないように、PATH には足さない
if [ -x deps/vendor/lean/bin/lean ]; then lean=$root/deps/vendor/lean/bin
elif command -v lean >/dev/null; then lean=$(cd proofs && lean --print-prefix)/bin
else echo "Lean がありません。python3 -I deps/fetch.py lean で取得してください" >&2; exit 2; fi

in_proofs() { (cd proofs && "$@"); }

build() {
  local want have
  want=$(cut -d: -f2 proofs/lean-toolchain | tr -d v)
  have=$("$lean/lean" --version)
  case "$have" in *"version $want,"*) ;; *) echo "Lean の版が違います (要るのは $want): $have" >&2; exit 2 ;; esac
  in_proofs "$lean/lake" build
}

# 1 つの検査を動かし、ログの最後に合否を書く。関数を if の条件にすると set -e が効かず、途中の失敗を見逃すので、裏で動かして待つ
step() {
  local name=$1 log=$out/$2.log code=0
  shift 2
  ("$@") >"$log" 2>&1 &
  wait $! || code=$?
  if [ "$code" = 0 ]; then echo "CHECK PASS $name"; else echo "CHECK FAIL $name (終了コード $code)"; fi >>"$log"
}

audit() { in_proofs "$lean/lake" env "$lean/lean" Audit.lean; }

# できあがった証明のファイルを、Lean の核だけで検査し直す
again() { in_proofs "$lean/lake" env "$lean/leanchecker" Solfege && echo "leanchecker: すべて通った"; }

# 部品ごとのいちばん外側の定理を、別の言語 (Rust) で書かれた検査器でも確かめる。使ってよい公理も、こちらで改めて絞る
other() {
  local goals
  goals=$(sed -n '/^def goals/,/\]$/p' proofs/Audit.lean | grep -o '``[A-Za-z0-9._]*' | tr -d '`')
  cat >"$out/nanoda.json" <<JSON
{"use_stdin": true, "permitted_axioms": ["propext", "Classical.choice", "Quot.sound"], "unpermitted_axiom_hard_error": true,
 "nat_extension": true, "string_extension": true, "num_threads": 4, "stack_size_bytes": 268435456, "print_success_message": true}
JSON
  # shellcheck disable=SC2086 # 名前ごとに分ける
  in_proofs "$lean/lake" env "$lean/leanexport" Solfege -- $goals | "$lean/nanoda_bin" "$out/nanoda.json"
}

# 答えを作り直して、コミットしたもの (試験が実装と比べるもの) と同じことを見る
answers() {
  rm -rf "$out/expected"
  (cd "$out" && "$root/proofs/.lake/build/bin/answers")
  diff -r "$out/expected" proofs/expected
}

# C の側。san は範囲外の読み書きと未定義の動きを見張り、native は出荷するものと同じ clang で作って SHA 命令も使う
drive() {
  local name=$1 mode=$2 r=solfege-host/native/src/main/resources/scala-native w=deps/vendor/wasmtime
  local cc=(clang -O2)
  [ "$mode" = native ] || cc=(gcc -O1 -g -fsanitize=address,undefined -fno-sanitize-recover=all)
  "${cc[@]}" -w -I"$w/include" -I"$r" "proofs/c/$name.c" "$r/slf_platform.c" "$r/slf_sha256.c" -o "$out/$name-$mode" "$w/lib/libwasmtime.a" -lpthread -ldl -lm
  if [ "$mode" = native ]; then "$out/$name-$mode" native; else "$out/$name-$mode"; fi >"$out/$name-$mode.txt"
  diff "$out/$name-$mode.txt" "proofs/expected/$name.txt"
}

check() {
  out=$(realpath -m "${1:-out/proofs}")
  mkdir -p "$out"
  build
  echo "CHECK PASS 証明"
  local steps=(audit again other answers emit-san shim-san shim-native) s failed=0
  for s in "${steps[@]}"; do rm -f "$out/$s.log"; done
  step "頼っている公理と、差し替えのないこと" audit audit &
  step "Lean の核での検査し直し" again again &
  step "別の検査器での検査" other other &
  step "突き合わせる答えが、今の証明のもの" answers answers &
  step "C の import のバッファ (ASan・UBSan)" emit-san drive emit san &
  step "C の SHA-256 など (ASan・UBSan)" shim-san drive shim san &
  step "C の SHA-256 など (SHA 命令)" shim-native drive shim native &
  wait
  for s in "${steps[@]}"; do
    cat "$out/$s.log"
    [[ "$(tail -n 1 "$out/$s.log")" == "CHECK PASS "* ]] || failed=1
  done
  return $failed
}

case "${1:-}" in
  check) check "${2:-}" ;;
  answers) build; in_proofs .lake/build/bin/answers ;;
  *) sed -n '2,8p' "$0"; exit 2 ;;
esac
