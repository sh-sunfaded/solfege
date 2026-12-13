# 第4回精査 (SPEC v0.8 対象) + I0a 前倒し実験 — 2026-12-14

対象: `SPEC.md` v0.8 (9b41151)、`prompts/build-solfege.md`、`docs/increments/2026-12-13-i0a-plan.md`、`docs/review/` の round3 / B 決定 / v0.7 応答。
方針: 本格制作はしない。I0a〜I0c の前提を壊しうる点だけを使い捨てスパイク (`spikes/2026-12-14-round4/`) で先に確かめた。**SPEC.md は編集していない** (変更案は §5)。

## 0. 要約

1. **致命**: Scala 3 のコンパイラは `@WasmExport` / `@WasmImport` を実装していない。Scala 3 でビルドすると「リンク成功」と表示されるが **.wasm が 1 つも出ない**。さらにピン留めの Scala 3.9.0 (および 3.8.x、3.10.0) は bare WasmModule のリンク自体が失敗する。Scala 2.13.18 なら同じコードで正しく出力される。「Scala 3 のみ」の前提は solfege-ui (wasm 側) で成り立たない。
2. **高**: route (b) (`Array[Long]` 8192 要素取得) は 1.08 ms で目標 0.3 ms の約 3.6 倍。(a) は目標内なので **(a) 単独で確定してよい**。
3. **高**: host 関数を Scala Native のコールバック (`CFuncPtr`) で実装すると 1 パッチ 45〜160 ns で、Boehm では 1000 パッチ 0.10〜0.16 ms と目標 0.15 ms の境界。**emit_patch は C shim でバッファに積み、Scala Native はフレーム末に読む**構成なら 6〜9 ns/パッチ。
4. 目標内だったもの: スカラー往復 15〜21 ns (unchecked)、route (a) 1000 パッチ 0.006 ms、.cwasm deserialize 0.4〜0.7 ms、trap 復旧 0.04〜0.6 ms、100 万フレーム soak の RSS 増分 0.0%、StoreLimiter は GC ヒープにも効く、import は `solfege` のみ。
5. Airstream 17.2.0 は bare WasmModule にリンクできない (C5、予測どおり)。
6. 文書間の食い違いが残っている (特に `prompts/build-solfege.md` が Airstream 本線・route (c) を前提のまま)。

## 1. 実験環境

- クラウド Linux x86_64、4 vCPU、RAM 15 GB、OpenJDK 21.0.13、gcc / clang 18.1.3、libgc 8.2.6
- sbt 2.1.2、sbt-scalajs 1.23.0 (`sbt-scalajs_sbt2_3`)、sbt-scala-native 0.5.13 (`_sbt2_3`)、Scala.js 1.23.0
- wasmtime 51.0.0 (32656dc48 2026-11-20) CLI と C API 静的 lib (`libwasmtime.a` 66 MB、ハーネス実行ファイル 34 MB)
- wasm-tools 1.243.0
- 数値はすべて単一マシンの値。macOS / Windows / ARM は未計測 (§4)。

## 2. 所見 (重大度順)

### 致命

**F1. Scala 3 では `@WasmExport`/`@WasmImport` が無視される**
- 再現: `spikes/2026-12-14-round4/min/` (export 1 個) を `-Dsv=3.10.1` / `3.7.4` で `fullLinkJS` → `[success]` だが public module 0 個、`main.wasm` なし。同じソースを 2.13.18 にすると `main.wasm` が出て export も正しい。
- 根拠: scala3-compiler 3.10.1 と 3.10.2-RC2 の JSDefinitions には JSPI 関連の参照はあるが WasmExport/WasmImport の参照が 0 件。Scala.js の WebAssembly 文書 (https://www.scala-js.org/doc/project/webassembly.html) は WasmModule を説明するが Scala 3 への言及がない。
- 影響: §2 の「Scala 3 のみ」、§18 の Scala 3.9.x ピン、I0a の受け入れ条件「Scala 3.9.x + Scala.js 1.23.x + sbt 2.1.x のビルド成立」がそのままでは満たせない。

**F2. Scala 3.8.0 / 3.8.4 / 3.9.0 / 3.10.0 は bare WasmModule のリンク自体が失敗する**
- エラー: `Uses JS interop with a Wasm-without-JS module kind`。経路は core module emitter → `Object.toString` → `JavaScriptException.hashCode` → `MurmurHash3` → `scala.package` → `Vector.<init>` → `System.getProperty` → … → `BoxesRunTime.equals` (Scala 3 でコンパイルされた scalajs-scalalib 内)。
- 3.10.1 と 3.7.4 はリンクは通る (ただし F1 で出力なし)。

**F1/F2 への推奨 (要判断、B 群扱い)**
- 案 A (推奨): **solfege-ui (wasm 側のみ) を Scala 2.13 で書く**。host (Scala Native) と IR の Scala 側は Scala 3 のまま。IR の op 表・定数は 2.13/3 両対応のソース (またはコード生成) で共有する。ABI が数値のみなので境界は言語版に依存しない。代償: wasm 側で Scala 3 の enum / opaque type / given が使えない。
- 案 B: Scala 3 コンパイラへの WasmExport/WasmImport 実装を待つか寄与する。時期が読めないので I0a のゲートにはできない。
- 案 C: Scala 3 のまま JS グルーあり (WasmModule でない) にする。wasmtime 単体でホストできなくなるため不可。
- I0a の前に「wasm 側の言語版」を決めないと、Hello の雛形もビルド設定も書けない。

### 高

**F3. route (b) は目標を大きく超える (C2)**
- `take_patches(8192)` を `wasmtime_arrayref_get` で 1 要素ずつ読むと平均 1.08 ms (132 ns/要素)。`Array[Byte]` 8192 要素も 1.07 ms。目標 ≤0.3 ms に対し約 3.6 倍。
- C API の arrayref は len/get/set (1 要素) と new (1 値で埋める) しかなく、一括コピーはない (A1 の確認どおり)。
- `Array[Byte]` の要素は i32 にゼロ拡張されて返る (-128 → 128)。使うなら host で符号拡張が要る。
- 推奨: (b) は I1 の比較対象から外し、§5.2 を (a) 単独に。

**F4. checked な host 関数は 12 倍遅い (C1 / A15)**
- route (a): unchecked host 関数で 6.2 ns/パッチ (1000 パッチ 0.0062 ms、8192: 0.050 ms、20000: 0.123 ms)。checked (`wasmtime_func_new`) だと 75 ns/パッチ (1000: 0.075 ms、8192: 0.61 ms)。
- fuel+epoch 両方有効でも 6.2〜6.8 ns、何も無効で 5.9 ns。差は小さい (N9)。
- 推奨: A15 (unchecked 系を最初から使う) を「必須」に格上げ。

**F5. Scala Native のコールバックを hot path に置くと遅い (C1/C12)**
- `native-host/` で wasmtime を C shim 経由で静的リンクし、emit_patch の中身を Scala の `CFuncPtr4` にした場合: Boehm 101〜161 ns/パッチ (1000 パッチ 0.10〜0.16 ms)、Immix 45〜50 ns/パッチ。
- 同じ host 関数を C で書き、C の配列に積んでフレーム末に Scala が読む場合: Boehm 7.5〜9.1 ns、Immix 6.4 ns/パッチ。
- 推奨: §5.2 (a) に「emit_patch の host 実装は C shim。Scala Native は end_frame 後にバッファをまとめて読む」を追加。Scala 側コールバックは低頻度の import (ログ等) のみに限る。

**F6. `prompts/build-solfege.md` が SPEC v0.8 と食い違う**
- §2/§5: 「I0b 結果までは Airstream 前提」「Airstream は I0b でリンク可否が確定するまで本線扱い」→ SPEC v0.8 (A9/B4) は自前コア本線。
- §2: 「(a)/(b)/(c) から確定」→ (c) は削除済み。
- §6: route (b) 目安「64KiB ≤0.1ms」(撤回済み) → SPEC は「8192 要素 ≤0.3ms」。
- 見出しが v0.6、本文が v0.7/v0.8 混在。§1 が参照する `AGENTS.md` / `SECURITY.md` はリポジトリに無い。
- 実装エージェントはこのプロンプトを読むので、I0a 前に直す必要がある。

### 中 (SPEC 内の取りこぼし)

- §18 wasmtime 行「runtime-only ビルド検討」→ §10 N6 でフルビルド確定済み。
- §18 Airstream 行「失敗時は自前コア」→ 自前コア本線の言い方に。C5 で失敗を確認 (F8)。
- §20.4「6 ターゲット配布: Scala Native の Windows aarch64 非対応のため」→ W2/B2 の訂正と矛盾。
- §11 I0a「Airstream 込み wasm ≤1MB」→ I0a 計画は「Airstream 抜き」。
- §13「差分転送: §5.2 の 3 候補から選定」、§5.2 文字列転送の「バッファ (route b/c)」→ (c) 削除の反映漏れ。
- §21 の「かつての主な問い」に「v0.5 全体」が残る。

### 低 / 確認できたこと

**F7. wasm の形 (C4)**
- 必要な提案: GC + function-references + exceptions (新 EH、legacy ではない) + tail-call。`wasm-tools validate --features wasm3` で通る。memory セクションなし。
- 命令の内訳 (fullopt): return_call 133、ref.cast 194、struct.new 292、throw 13 (タグは externref 1 引数)、try_table 0。
- import は `solfege.emit_patch` と `solfege.now_ms` のみ (C4 合格)。**start 関数あり** (A13 の init deadline は必要)。
- サイズ: fullopt 47,019 B、fastopt 122,291 B。
- 配列型 (`array (mut i64)` 等) は rec group に入っておらず単独定義なので、host が `wasmtime_array_type_new` で同値型を作れる。

**F8. Airstream 17.2.0 は bare WasmModule にリンク不可 (C5)**
- `BaseObservable.removeInternalObserver` 等で JS interop、`com.raquo.ew.JsArray` で `js.Function1` を使用。2.13.18 で確認 (3.x は F1/F2 で論外)。自前コア本線は正しい。

## 3. 実測値 (C 群対応)

ハーネス: `spikes/2026-12-14-round4/harness/harness.c`。wasm: Scala 2.13.18 fullopt `main.wasm` 47,019 B。

| 項目 | 結果 | 目標 | 判定 |
|---|---|---|---|
| スカラー往復 `echo` (unchecked、100 万回平均) | 15.5 ns (epoch)、18.2 ns (fuel+epoch)、14.2 ns (なし)。checked は約 190 ns | ≤2 µs | 合格 |
| `solfege_event` 4 引数 (unchecked) | 19.2 / 21.4 / 16.8 ns | — | — |
| 同上、Scala Native から C shim 経由 | 16.4〜17.0 ns | ≤2 µs | 合格 |
| route (a) 1000 パッチ (C1) | 0.0062 ms (unchecked)、0.075 ms (checked) | ≤0.15 ms | 合格 |
| route (a) 8192 / 20000 パッチ | 0.050 / 0.123 ms | — | — |
| route (b) `Array[Long]` 8192 取得 (C2) | 1.08 ms | ≤0.3 ms | **不合格** |
| host→wasm `Array[Long]` 8192 (生成+set+呼び出し) | 1.18 ms (4 要素 0.0012 ms、256 要素 0.039 ms) | — | — |
| 同量 (8192 個の i64) をスカラー 3 引数呼び出しで | 0.051 ms | — | 約 23 倍速い |
| Cranelift コンパイル | 69〜79 ms | — | — |
| .cwasm サイズ | 480,680 B (epoch 有)、435,536 B (無) | — | — |
| .cwasm deserialize (20 回の最良) (C7) | 0.43〜0.68 ms | ≤20 ms | 合格 |
| instantiate (start 関数込み) | 0.09〜0.19 ms | — | — |
| trap 復旧 (Store+Instance 再生成+`solfege_init`) | 0.04〜0.6 ms (limiter なしの OOM 後のみ 19.6 ms) | ≤50 ms | 合格 |
| 100 万フレーム soak (C3) | RSS 37,684 KiB → 37,684 KiB (+0.0%)、2.4 µs/フレーム | ±5% | 合格 (注: RSS で代用) |
| Scala Native 10 秒連続 (Boehm、epoch スレッド並走、GC 強制込み) (C12) | 92,329 フレーム、異常なし。Immix は 228,732 フレーム | 共存 | 合格 |

### trap の見え方 (C4)

| 誘発 | wasmtime からの見え方 | 時間 |
|---|---|---|
| Scala の `throw` (未捕捉) | trap code なし (-1)、「thrown Wasm exception」 | 0.02 ms |
| 配列範囲外 | code 14 out of bounds array access | — |
| NPE | code 9 `unreachable` (Scala.js の NPE は unreachable になる) | — |
| 無限ループ | epoch: code 11 interrupt (4 ms deadline で 3.85 ms)。fuel: all fuel consumed | — |
| 無制限 GC 確保 | 下表 | — |

**GC ヒープと StoreLimiter (C3)** (`FUEL=1 EPOCH=0`)

| limiter の memory 上限 | 結果 | 到達時間 | RSS |
|---|---|---|---|
| なし | GC ヒープは止まらず、fuel 切れで停止 | 307 ms | 814 MB |
| 8 MiB | `GC heap out of memory` | 1.7 ms | 37 MB |
| 32 MiB | 同上 | 7.2 ms | 61 MB |
| 128 MiB | 同上 | 28.7 ms | 121 MB |

→ StoreLimiter の memory 上限は GC ヒープに効く。`memoryLimitMiB` は「GC ヒープ上限」と定義してよい。**limiter を付けないと 1 フレームで数百 MB 確保されうる**ので、limiter 設定は必須。既定 collector の種別と循環ゴミのリーク量は未確認 (soak の負荷は循環を作らない)。

### Scala Native 側 (C12)

- Scala 3.9.0 + Scala Native 0.5.13 + sbt 2.1.2 でビルド成立。wasmtime 静的 lib は `nativeConfig.linkingOptions` に渡すだけで Linux ではリンクできた (strip 後 25.8 MB)。
- epoch 用 C スレッドを C 側で `pthread_create` しても Boehm / Immix とも問題なし (このスレッドは GC ヒープに触れない)。
- 注意: シングルスレッド扱い (`multithreadingEnabled=false`) で検出された。epoch スレッドを Scala から作ると話が変わるので、**C で作る**と規約化するのがよい。
- Windows のシステムライブラリ (ws2_32 等) は未確認。

## 4. 確認していないこと

- macOS / Windows / ARM での実行、.cwasm の CPU ベースライン違いでの読み込み可否と JIT フォールバック時間 (C7 後半)。
- 公証済み macOS バイナリでの動作 (C8)。以下は机上調査のみ (実行していない):
  - `allow-jit` は `MAP_JIT` 付き mmap だけを許す。`MAP_JIT` なしで書き込み+実行可能メモリを作るには `allow-unsigned-executable-memory` が要る (Apple Developer Forums: https://developer.apple.com/forums/thread/776290)。
  - wasmtime は自前でコード領域を mmap しており、macOS 向けに `MAP_JIT` を付けるパッチは試されたが、2026 年時点の議論では利用者がまだ `allow-unsigned-executable-memory` を使っているとの報告がある (wasmtime issue #11989 の Zulip 記録: https://bytecodealliance.github.io/zulip-archive/stream/225357-git-wasmtime/topic/wasmtime.20.2F.20issue.20.2311989.20Support.20mmap.20flag.20MAP_JIT.20for.20MACOS.html)。
  - 推測: v51 では `allow-unsigned-executable-memory` が必要になる可能性が高い。.cwasm 読み込みでもコード領域を実行可能にするので、JIT を使わなくても同じ entitlement が要る見込み。I0c で実機確認が必要。
- Scala Native の Windows ARM64 対応状況 (公式 changelog を一部検索したのみ、結論なし)。Steam 配信での公証要否。
- Yoga v3.0.2 / HarfBuzz 15.1.0 / FreeType 2.15.0 / sokol @2d763a0 の実在確認 (この環境から取得できなかった)。
- 自前コアの伝播性能 (C6)、sokol / テキスト / Yoga (C9〜C11)、フレーム予算 (C13/C14)。

## 5. SPEC への変更提案 (未適用)

1. **§2/§18 言語版**: 「wasm 側 (solfege-ui) は Scala 2.13.18、host と IR は Scala 3.9.x」とする (F1/F2)。IR の op 表は両版で読めるソースに置く。新しい B 項目として決定を取る。
2. **§5.2**: route (b) を削除し (a) 単独で確定。emit_patch は unchecked の C shim でバッファに積む、と明記 (F3/F4/F5)。
3. **§5.2 host→wasm**: 「スカラーのみ」の確定を実測で裏付け (配列は 23 倍遅い)。§21 の旧問い 1 を閉じる。
4. **§15 / A13**: start 関数ありを確認済みとして init deadline を必須に。Scala 例外は trap code なしの wasm 例外として来るので、エラー分類は「code なし = Scala 例外」で行う。
5. **§10 / §15**: StoreLimiter の memory 上限を必須設定に。`memoryLimitMiB` = GC ヒープ上限。
6. **§18**: wasmtime 行を「フルビルド」に、Airstream 行を「不採用 (C5 で確認)」に。
7. **§11 I0a**: 「Airstream 込み wasm ≤1MB」→「Hello wasm ≤1MB (実測 47 KB)」。受け入れ条件のビルド成立を「wasm 側 Scala 2.13 + Scala.js 1.23 + sbt 2.1、host 側 Scala 3.9 + Scala Native 0.5.13」に。
8. **§20.4 / §13 / §21**: 上記「中」の食い違いを修正。
9. **`prompts/build-solfege.md`**: F6 の箇所を v0.8 に合わせる。存在しないファイルへの参照を外すか作る。
10. **C8**: entitlement は `allow-unsigned-executable-memory` を第一候補として I0c で検証、と書き換え。

## 6. I0a 計画への影響

- C1 / C2 / C3 (soak の一部) / C4 / C5 / C12 (Linux) は本スパイクで先行確認済み。I0a で再計測するときはこのハーネスを流用できる。
- I0a の着手前に F1 の言語版決定が必要。決定までは I0a の雛形を書かない。
