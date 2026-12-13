# I0a 着手指示 (start-i0a, 2026-12-14)

このファイルはローカルのコーディングエージェント (Code) への最初の指示である。仕様本文は同梱しない。リポジトリ内の md を読んで進めること。

##読む順
1. `SPEC.md` (v0.9) — 仕様の正本。特に §3 (モジュール構成と solfege-ui-abi)、§5 (ブリッジ、route (a) 確定)、§11 (I0a の合格条件と数値目標)、§17 (ABI シグネチャ正本表)、§19 (実装構造)
2. `prompts/build-solfege.md` (v0.9) — 実装マスタープロンプト (絶対制約・テスト規約・I0〜I6 の順)
3. `docs/increments/2026-12-14-i0a-plan-v09.md` — I0a 本番の残タスク一覧 (spikes で実測済みのものは除外済み)
4. 参考: `spikes/2026-12-14-round4/` と `spikes/2026-12-14-round5/` — 使い捨て実験のコードと実測ログ。使える部品 (harness.c, recover.c, shim.c 等) がある

##やること
- `examples/i0a/` に sbt crossProject の骨格を SPEC §19 どおりに作成し、数値のみの Hello wasm (Scala.js 1.23, bare WasmModule) と Scala Native ホスト (wasmtime C API FFI) を実装する
- wasm 側は本体 Scala 3.10.1 以上、wasm の `@WasmExport`/`@WasmImport` 宣言だけを Scala 2.13.18 の境界モジュール `solfege-ui-abi` に置く (SPEC §3。3.11.0 で撤去予定)
- 計測する: wasm-objdump による ABI 検証 (wasm-features: GC/function-references/exceptions/tail-call、memory なし、start 関数あり、import は solfege モジュール分のみ)、.cwasm deserialize ≤20ms、100万フレーム soak で GC ヒープ増分 ±5% 以内、trap 復旧 ≤50ms、fuel 両方有効 vs epoch のみの比較 (N9)、クラッシュ耐性
- 結果を `docs/increments/2026-12-14-i0a.md` に記録し、SPEC §11 の I0a 行の数値目標と照合する
- 変更は commit して push すること

##禁止 (build-solfege.md と同じ)
- 単一言語 Scala 3 (solfege-ui-abi の境界のみ例外)、WebView 禁止、依存は全 permissive のみ、Result の徹底
- §17 の ABI 表と矛盾する変更、import に solfege モジュール以外を足すこと、機密語の混入
