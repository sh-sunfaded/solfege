# 第4回精査 (SPEC v0.8 対象) + I0a 前倒し実験 — 2026-12-14

対象: `SPEC.md` v0.8 (9b41151)、`prompts/build-solfege.md`、`docs/increments/2026-12-13-i0a-plan.md`、`docs/review/` の round3 / B 決定 / v0.7 応答。
方針: 本格制作はしない。I0a〜I0c の前提を壊しうる点だけを使い捨てスパイク (`spikes/2026-12-14-round4/`) で先に確かめた。**SPEC.md は編集していない** (変更案は §5)。
追記 (2026-12-14): 依頼「全部やって」を受けて §5 の変更案を SPEC.md v0.9 に適用し、第5回実測を §8 に追加した。

## 0. 要約

> **2026-12-14 追記**: 第5回実測 (依存確認・C6/C9/C10/C11・C8 机上) と SPEC v0.9 への反映は §8。

1. **致命**: Scala 3 のコンパイラは `@WasmExport` / `@WasmImport` を実装していない。Scala 3 でビルドすると「リンク成功」と表示されるが **.wasm が 1 つも出ない**。さらにピン留めの Scala 3.9.0 (および 3.8.x、3.10.0) は bare WasmModule のリンク自体が失敗する。Scala 2.13.18 なら同じコードで正しく出力される。「Scala 3 のみ」の前提は solfege-ui (wasm 側) で成り立たない。
   - **追記**: 判断「Scala 3 を追う」を受けて追加調査した (§7)。原因は Scala 3 が同梱する Scala.js IR が 1.22 止まりで、1.23 の wasm 連携が未移植なこと。**Scala 3.10.1 以上なら、wasm 境界だけ Scala 2.13 の薄いモジュールに置けば本体は Scala 3 で動く** (実測済み)。さらに Scala 3.10.1 のバックエンドを手元で 1.23 に上げる改造 (2 ファイル約 90 行) で、Scala 3 単独でも Hello が動いた。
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
- **追記: 判断は「Scala 3 を追う」。推奨を案 A' (本体 Scala 3.10.1 以上 + 2.13 の薄い境界モジュール) と上流への移植寄与に変更する (§7)。案 A は取り下げ。**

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

1. **§2/§18 言語版** (§7 で改訂): 「Scala 3 のみ」は維持し、例外として「wasm の export/import 宣言だけを置く `solfege-ui-abi` (Scala 2.13.18、本体ロジックなし) を許す。上流の Scala 3 が Scala.js 1.23 の wasm 連携に追従したら削除する」と書く。wasm 側の Scala 3 は **3.10.1 以上** (3.9.0 / 3.10.0 は F2 でリンク不能)。host 側を 3.9.x のままにするか 3.10.1 に揃えるかは、Scala Native 0.5.13 + 3.10.1 の確認後に決める (未計測)。
2. **§5.2**: route (b) を削除し (a) 単独で確定。emit_patch は unchecked の C shim でバッファに積む、と明記 (F3/F4/F5)。
3. **§5.2 host→wasm**: 「スカラーのみ」の確定を実測で裏付け (配列は 23 倍遅い)。§21 の旧問い 1 を閉じる。
4. **§15 / A13**: start 関数ありを確認済みとして init deadline を必須に。Scala 例外は trap code なしの wasm 例外として来るので、エラー分類は「code なし = Scala 例外」で行う。
5. **§10 / §15**: StoreLimiter の memory 上限を必須設定に。`memoryLimitMiB` = GC ヒープ上限。
6. **§18**: wasmtime 行を「フルビルド」に、Airstream 行を「不採用 (C5 で確認)」に。
7. **§11 I0a**: 「Airstream 込み wasm ≤1MB」→「Hello wasm ≤1MB (実測 47 KB)」。受け入れ条件のビルド成立を「wasm 側 Scala 3.10.1+ (境界のみ 2.13.18) + Scala.js 1.23 + sbt 2.1、host 側 Scala 3.9 + Scala Native 0.5.13」に。
8. **§20.4 / §13 / §21**: 上記「中」の食い違いを修正。
9. **`prompts/build-solfege.md`**: F6 の箇所を v0.8 に合わせる。存在しないファイルへの参照を外すか作る。
10. **C8**: entitlement は `allow-unsigned-executable-memory` を第一候補として I0c で検証、と書き換え。

## 6. I0a 計画への影響

- C1 / C2 / C3 (soak の一部) / C4 / C5 / C12 (Linux) は本スパイクで先行確認済み。I0a で再計測するときはこのハーネスを流用できる。
- ~~I0a の着手前に F1 の言語版決定が必要。~~ 決定済み (Scala 3 を追う)。I0a は §7.6 の構成 (本体 Scala 3.10.1 + 2.13 境界モジュール) で雛形を書ける。`spikes/2026-12-14-round4/glue213/` がそのまま最小形。

## 7. 追記: Scala 3 ルートの追跡 (判断「Scala 3 を追う」を受けて)

### 7.1 原因

- Scala 3 コンパイラは Scala.js の IR 定義を `dotty.tools.sjs.ir` として自分の中に同梱している (scala3-compiler の sources jar の `scalajs-ir-src/`)。同梱版は 3.7.4 → 1.19、3.8.0 → 1.20.1、**3.9.0 / 3.10.0 / 3.10.1 / 3.10.2-RC2 → 1.22.0**。
- `@WasmExport` / `@WasmImport` と、それを表す IR (`TopLevelWasmMethodExportDef`、`WasmImportedMethodDef`、`ApplyWasmImport`、`ClassDef.topLevelImportDefs`) は **Scala.js 1.23.0 で入った**。scalajs-library 1.19〜1.22 には注釈クラス自体がない。
- Scala 2 側は `scalajs-compiler` (nscplugin) の `PrepWasmInterop` と `GenJSCode` (クラス生成時の export/import 登録、export 用 static forwarder、呼び出し側の `ApplyWasmImport`) が担う。Scala 3 のバックエンド (`dotty/tools/backend/sjs/JSCodeGen.scala` ほか) には対応コードが 1 行もない。注釈は未知の注釈として黙って捨てられ、export が 0 個のモジュールとしてリンクが「成功」する。

### 7.2 バグか未対応か

- **未対応 (追従待ち) と判断する**。Scala.js 1.23.0 は 2026-11 中旬の公開で、Scala 3 の同梱 IR はまだ 1.22。Scala 3 側の Scala.js 版上げは例年 Scala.js 本体の公開から遅れて入る。
- ただし「注釈が黙って無視され、成功と表示される」のは利用者から見て欠陥。上流に出すなら、移植とは別に「未対応の wasm 注釈を警告かエラーにする」も小さな提案になる。
- ~~上流 (scala/scala3) に既存の issue / PR があるかは未確認。~~ **§7.7 で確認: 上流ではすでに修正が main に入っている** (未リリース)。

### 7.3 回避策 A': 境界だけ Scala 2.13 の薄いモジュール (`spikes/2026-12-14-round4/glue213/`)

- `glue` (Scala 2.13.18): `@WasmImport` の宣言、それを包む普通のメソッド (`Host.emitPatch`)、`@WasmExport` の関数群 (中身は `Glue.ui` に委譲するだけ)。`Ui` trait を定義。
- `app` (Scala 3): `enum` などを使った本体が `Ui` を実装し、`main` で `Glue.ui = App` を差す。
- 注意点 2 つ: (1) Scala 3 側から `@WasmImport` のメソッドを直接呼ぶと普通の呼び出しになりリンクで失敗するので、2.13 側に普通のメソッドの包みを置く。(2) sbt の `dependsOn` は 2.13 と 3 の混在を拒否するので、glue の成果物を `unmanagedClasspath` に載せる。
- 結果 (wasmtime v51、FUEL=1 EPOCH=1): Scala 3.10.1 / 3.10.2-RC2 で成立。fullopt 44,693 B、export 5 個 + import は `solfege.emit_patch` のみ、start 関数あり。スカラー往復 unchecked 19.8 ns / checked 201.9 ns、`solfege_event` 22.0 ns、route (a) 1000 / 8192 / 20000 パッチで 9.3 / 9.6 / 9.4 ns/パッチ (trait 経由の分だけ純 2.13 より約 3 ns 増)、Scala 例外は従来どおり code なしの wasm 例外 (復旧 0.03〜0.15 ms)。
- **Scala 3.9.0 では不成立** (F2 と同じ `Uses JS interop with a Wasm-without-JS module kind`)。wasm 側は 3.10.1 以上が必要。

### 7.4 手元での移植試作 (`spikes/2026-12-14-round4/scala3-wasm-poc/`)

`build.sh` が Scala 3.10.1 のバックエンドのソースと Scala.js IR 1.23.0 のソースを取り、IR を `dotty.tools.sjs.ir` に置き直し、パッチ (`scala3-3.10.1-sjs-1.23-wasm.patch`、2 ファイル・変更 89 行) を当てて差し替えクラスを作る。それを先頭に置いた Scala 3.10.1 で `hello-wasm/Hello.scala` を**そのまま Scala 3 として**コンパイルし、普通の sbt-scalajs 1.23.0 でリンクした。

パッチの中身:
1. IR 1.23 の改名に追従: `ClassDef` の `jsNativeMembers` → `topLevelImportDefs`。
2. `JSDefinitions`: `WasmImport` / `WasmExport` 注釈 (古い scalajs-library でも壊れないよう `getClassIfDefined`)。
3. `JSCodeGen.genScalaClass`: `@WasmImport def` → `WasmImportedMethodDef`、`@WasmExport def` → 通常メソッド + `PublicStatic` の forwarder + `TopLevelWasmMethodExportDef`。nscplugin の実装をほぼ写した。
4. 呼び出し側: `@WasmImport` メソッドの呼び出しを `ApplyWasmImport` に。
5. **IR 1.23 のもう 1 つの変更への追従**: `String_+` の両辺が `string` 型であることを要求するようになった (1.22 以前の IR は読み込み時に補正される)。これを直さないと文字列連結を含むコードが IR 検査で落ちる。移植作業は wasm だけでは済まない例。

結果 (Scala 3 単独、fullopt 48,313 B、export 11 個 + import 2 個、start 関数あり):

| 項目 | 純 Scala 3 (試作) | 参考: 2.13.18 (§3) |
|---|---|---|
| スカラー往復 unchecked / checked | 19.9 / 201.4 ns | 15〜21 / 約 200 ns |
| route (a) 1000 / 8192 / 20000 | 7.6 / 7.3 / 7.1 ns/パッチ | 6.2 ns/パッチ |
| route (b) 8192 要素 | 1.05 ms | 1.08 ms |
| trap 分類 (例外 / 配列外 / NPE / 無限ループ / GC 暴走) | code なし / 14 / 9 / 10 / 10 | 同じ |
| soak 100 万フレーム RSS 増分 | +0.0% | +0.0% |

試作でやっていないこと: 宣言の検査 (トップレベル object 内か、引数・戻り値が数値型か、本体が `wasm.native` か、export 名の重複)、テスト、`.sjsir` の IR 版が 1.23 になることの互換方針 (古い sbt-scalajs ではリンクできなくなる)。**改造コンパイラを本番で使うことは勧めない**。上流に出す下書きとしてのみ置く。

### 7.5 Scala 3 への寄与の道筋 (§7.7 により不要になった)

1. scala/scala3 と scala-js/scala-js で「Scala.js 1.23 への追従」の issue / PR が既にあるか確かめる。あれば、最小再現 (`min/`) と本試作の知見 (特に `String_+` の変更) を添えて合流する。
2. なければ issue を立てる。内容は「Scala 3 で `@WasmExport`/`@WasmImport` が黙って無視される」+ 最小再現 + 原因 (同梱 IR 1.22) + 提案。
3. PR の範囲 (推測を含む): 同梱 IR を 1.23 に上げる (ビルド定義側の Scala.js 版指定)、本試作のコード生成部分、`PrepWasmInterop` 相当の検査を `PrepJSInterop` に移植、`String_+` 対応、Scala.js のテストスイートを Scala 3 で回すジョブでの wasm ケース。Scala.js 版上げは例年 Scala.js の作者自身が行っているので、先に issue で方針を合わせるのがよい。
4. 手続き: Scala の CLA 署名が要る (署名先・方式は着手時に要確認)。PR は dotty の contributing ガイドに従う。
5. **issue・PR・コメントの投稿はまだしていない**。公開の書き込みになるので、出すかどうかと文面は判断を待つ。

### 7.6 推奨 (§7.7 で改訂)

- **短期 (I0a〜)**: 本体は Scala 3.10.1 以上、wasm の export/import 宣言だけを 2.13.18 の薄いモジュールに置く (案 A')。境界は数値のみなので 2.13 側は数十行で済み、ABI 表から生成もできる。3.9.0 は wasm 側に使えない。
- **中期**: ~~上流の追従を待つか寄与する。~~ **Scala 3.11.0 を待つ** (§7.7)。出たら境界モジュールを消して `@WasmExport` を Scala 3 側に戻すだけで、本体のコードは変わらない。
- 確認が残るもの: Scala Native 0.5.13 + Scala 3.10.1 で host が組めるか (揃えられるなら全体を 3.10.1 にピンできる)、3.9.x の LTS パッチで F2 が直るか。

### 7.7 issue 投稿前の再現テストと上流の状況 (2026-12-14 追記)

#### 再現テスト (`spikes/2026-12-14-round4/repro-issue/`)

- 最小再現 `proj/`: `object Host { @WasmImport("env", "log_i32") def logI32(x: Int): Unit = wasm.native }` と `object Exports { @WasmExport("add_one") def addOne(x: Int): Int }` の 1 ファイル。sbt 2.1.2 + sbt-scalajs 1.23.0、`withUseWebAssembly(true)` + `ModuleKind.WasmModule`、`fullLinkJS`。
- 隔離: 毎回 `HOME`、coursier キャッシュ、sbt の boot / global を専用ディレクトリに向け、`target` と `project/target` を消し、`sbt -batch --server` で常駐サーバーを使わずに 1 回ずつ起動した。さらに 3.10.1 と 3.9.0 は空のキャッシュから 1 回ずつ追加。
- 結果 (各版 3 回 + 空キャッシュ 2 回、計 23 回。**全回で版ごとの結果が完全に一致**、生データは `matrix-2026-12-13.txt`):

| Scala | 結果 (毎回同じ) |
|---|---|
| 2.13.18 (対照) | 成功。`main.wasm` 42,042 B、`import "env" "log_i32"` と `export "add_one"` あり |
| 3.7.4 / 3.10.1 / 3.10.2-RC2 | `[success]`、終了コード 0。出力ディレクトリは空で `.wasm` なし。警告もなし (`log-3.10.1-silent.txt`) |
| 3.8.4 / 3.9.0 / 3.10.0 | リンク失敗 `Uses JS interop with a Wasm-without-JS module kind` (経路は `Vector$.<init>` → `System.getProperty` → … → `BoxesRunTime.equals`、`log-3.9.0-link-error.txt`) |

- コンパイラ段階の確認: `compile` 後の `.sjsir` に export 名 `add_one` / import 名 `log_i32` の文字列が 2.13.18 では入り、3.10.1 では入らない。リンカではなくコンパイラが注釈を落としている。

#### 上流の状況

- scala/scala3 の **PR #27630「Upgrade to Scala.js 1.23.0.」(作者 sjrd、本文「And implement `WasmModule` support.」) が 2026-12-02 に main へマージ済み**。ラベルは `needs-minor-release`。
- 2026-12-12 時点の main を浅く clone して確かめた: `JSCodeGen` に `@WasmImport` / `@WasmExport` の生成 (`genWasmImportedMethodDef`、`genWasmExportedMethodForwarder`、`ApplyWasmImport`)、`String_+` の `maybeConvertToString`、検査用の `PrepWasmInterop.scala` (258 行) がある。sbt-scalajs は 1.23.0。開発中の版は `3.11.0` (`project/Versions.scala`)。本試作 (§7.4) とほぼ同じ方針で、試作になかった宣言の検査も入っている。
- F2 (3.8〜3.10.0 のリンク失敗) も上流で対処されている。PR #27299 (2026-10、未マージで閉じた) の本文に「BoxesRunTime と同様に WasmModule 定数を手元で定義」とあり、`BoxesRunTime` 側の修正が先に入って 3.10.1 で直ったと見られる (推測)。
- 既存 issue: scala/scala3 の issue 検索で `WasmExport` / `WasmModule` / `"Scala.js 1.23"` はいずれも 0 件。

#### 判断

- 再現は完全に取れたが、**修正は上流 main にマージ済みで、Scala 3.11.0 で出る見込み**。新しい issue は重複になるので**下書きは作らなかった**。上流への寄与として残る作業は見当たらない。
- 未確認: main の nightly で実際に直っているか。nightly のリポジトリ (repo.scala-lang.org) にこの環境から接続できず、試せなかった。3.11.0-RC1 も未公開。確かめるなら、手元で scala3 の main をビルドするか、RC1 の公開を待って `repro-issue/run.sh 3.11.0-RC1 1` を流す。
- 推奨の改訂: 短期は §7.6 どおり (本体 Scala 3.10.1+ と 2.13 の境界モジュール)。**3.11.0 が出たら境界モジュールを外す**。SPEC §18 のピンは「wasm 側 3.10.1 以上、3.11.0 で境界モジュール撤去」と書けば足りる。

## 8. 第5回実測と SPEC v0.9 への反映 (2026-12-14 追記)

依頼「全部やって」(SPEC/プロンプト改訂、依存確認、残る性能仮説の計測、公証 entitlement の机上調査) への結果。本格制作はしていない。スパイクは `spikes/2026-12-14-round5/` (再現手順は同 README)。環境は §1 と同じ Linux x86_64 の CPU のみで、**GPU は無い**。

### 8.1 要約

1. **SPEC v0.9 を作成** (§5 の提案 1〜10 と本節の結果を反映、改訂履歴と §20.8 対応表つき)。`prompts/build-solfege.md` も v0.9 に追従 (F6 の 5 か所を修正)。
2. **host も Scala 3.10.1 で組める**。Scala Native 0.5.13 + sbt 2.1.2 + wasmtime 静的 lib でビルドと実行が通り、数値は 3.9.0 と同じ傾向。全体を 3.10.1 にピンできる。
3. **ピン留めの依存は全部実在し、ビルドできた**。ただし **sokol @2d763a0 には `sg_update_image` が無い** (2026-10 に削除済み)。SPEC §18 の「1 画像 1 フレーム 1 回」は前提ごと古い。新しい staging buffer 経由の更新は GL で動作を確認した。
4. **自前コアの素朴実装は wasm 予算 0.2 ms を満たさない** (HUD 100 行全更新 p50 0.9 ms)。数値だけの束縛なら 0.10 ms。原因は 1 ノード約 1 µs の汎用コストと、文字列生成による GC 停止 (1.5〜5 ms)。**GC 停止は epoch deadline 4 ms に入り、trap した**。
5. **Yoga は増分レイアウトなら予算内**、全体再計算は予算の 2 倍強。**SDF 生成は 1 グリフ 0.4〜4 ms** で、フレーム内ではできない。
6. **公証 (C8) は机上**: wasmtime v51 は MAP_JIT を使わないので、entitlement は `allow-unsigned-executable-memory` が必要な見込み。Pulley (インタプリタ) なら実行可能メモリが要らないが、C6 で約 9 倍遅い (実測)。

### 8.2 依存の確認

| 項目 | 結果 |
|---|---|
| host: Scala 3.10.1 + Scala Native 0.5.13 + sbt 2.1.2 | ビルド・実行可 (`round4/native-host` を `-Dsv=3.10.1`)。echo 16.8 ns/回 (Immix)、17〜18 ns (Boehm)。emit_patch を Scala コールバックにすると Immix 44〜51 / Boehm 94〜100 ns/パッチ、C バッファなら 6.4〜7.3 ns/パッチ。10 秒の churn で Immix 233,401 / Boehm 102,473 フレーム、異常なし |
| Yoga v3.0.2 | タグ実在 (397d304e)。`yoga/` サブディレクトリの CMake で `libyogacore.a`。最上位 CMake は googletest を取りに行くためこの環境では失敗。新版 v3.2.2 あり |
| HarfBuzz 15.1.0 | 実在 (3df40d9b)、FreeType 連携つき静的ビルド可。新版 15.2.0 あり |
| FreeType 2.15.0 (VER-2-15-0) | 実在 (37515cf5)、静的ビルド可 |
| sokol @2d763a0 | 実在 (2026-12-07)。HEAD は 2026-12-12。**旧 `sg_update_image` / `sg_update_buffer` / `sg_append_buffer` と dynamic/stream usage は削除済み** |
| stb_image v2.34 | master のヘッダが v2.34 |
| フォント | Noto Sans JP (可変) と M PLUS 1p を google/fonts から取得 |

### 8.3 C6: 自前リアクティブコア (`reactive/`)

構成: Rx (ランク別バケットで flush、グリッチフリー)、Var / Mapped / Combined / Observer / Owner。HUD 100 行 (各行 `"アイテム " + v + " ×" + n` と比率・偶奇)、ヘッダ、数値グラフ、ダイヤモンド検査。glue は 2.13.18、本体は Scala 3.10.1、wasm 164,547 B。wasmtime v51 (Cranelift)、epoch 有効、unchecked host 関数、20,000 フレーム。

| シナリオ | p50 ms | p99 ms | 備考 |
|---|---|---|---|
| init (100 ノードの束縛 + 初回 flush) | 1.0〜1.2 | — | パッチ 507 |
| idle | 0.0001 | 0.0001 | |
| 1 行だけ変化 | 0.0036 | 0.13 | |
| ヘッダ 2 テキスト | 0.0043 | 0.03 | max 2.6〜4.6 (GC) |
| hp → 100 行 (ダイヤモンド) | 0.97 | 1.36 | 401 パッチ、203 再計算 |
| 100 行すべて変化 | 0.94 | 1.47 | |
| 文字列 100 個を作るだけ | 0.015 | 1.6〜1.8 | GC 停止 |
| 作る + getBytes | 0.13 | 2.0 | |
| 数値パッチ 100 個 | 0.0008 | 0.0009 | |
| Rx 数値のみ 100 行 | 0.10 | 0.14 | |
| 配列なし UTF-8 emit 100 個 | 0.020 | 0.035 | getBytes 版は 0.10 / 1.6 |
| 100 行すべて変化 (配列なし UTF-8) | 0.49〜0.52 | 0.54〜0.77 | |
| グリッチ | 0 件 | | |

- 予算 (wasm 0.2 ms) に対し、全行更新は素朴実装で 4〜6 倍。内訳の目安: Rx の 1 ノードあたり約 1 µs (ジェネリクスと boxing)、`getBytes` 約 1 µs/文字列 (配列なしで約 0.2 µs)、文字列生成の GC 停止。
- **既定の deadline 4 ms では、シナリオ 2 以降で GC 停止により `wasm trap: interrupt` が出た** (`c6-deadline4ms.log`)。GC 停止はフレーム予算ではなく暴走検出の deadline に当たる。
- SPEC への反映: §5.4 (deadline 再校正)、§12 (設計規約)、§16 (数値特化 API、書式化キャッシュ)、§5.2 (配列なし UTF-8)。
- Pulley (`PULLEY=1`): WasmGC も含めて動く。ダイヤモンド p50 8.8 ms、数値のみ 1.28 ms、init 9.7 ms で、**Cranelift の約 9 倍**。

### 8.4 C11 / C13 のレイアウト: Yoga (`yoga/`、`yoga-sn/`)

| ツリー | 全体 p50 / p99 ms | 1 テキスト dirty | 10% dirty | padding 1 か所 |
|---|---|---|---|---|
| 111 ノード | 0.22 / 0.34 | 0.033 / 0.052 | 0.146 / 0.233 | 0.035 / 0.075 |
| 211 ノード (HUD 100) | 0.46 / 0.69 | 0.065 / 0.086 | 0.41 / 0.65 | 0.062 / 0.103 |
| 1,021 | 2.35 / 3.10 | 0.19 / 0.23 | | |
| 5,051 | 11.5 / 16.5 | 0.57 / 0.69 | | |
| 20,101 | 47 / 59 | 2.05 / 2.76 | | |

- 変化なしは 0.0001 ms。measure 呼び出しはテキスト 100 個で全体 100〜200 回、1 個 dirty で 1〜11 回 (折り返し + grow のとき多い)。
- 予算 0.2 ms (HUD 100) に対し、増分は収まる。全体再計算と 10% dirty は超える。
- Scala Native (3.10.1) から: measure を C shim 経由で Scala `CFuncPtr` にしても C の measure と同等 (211 ノード全体 p50 0.30 vs 0.29 ms、1 dirty 約 0.029 ms)。p99 は Boehm で 0.62〜0.70 vs 0.46〜0.48 ms。`-lstdc++` でリンク可。

### 8.5 C10: テキスト (`text/`)

| 計測 | Noto Sans JP (可変) | M PLUS 1p |
|---|---|---|
| フォント読込 | 0.09 ms (キャッシュ済み) 〜 1.2 ms (初回) | 0.08 ms |
| hb_shape 1 行 (約 15 文字) | p50 1.0 µs | p50 0.87 µs |
| 100 行を毎フレーム | p50 0.114 / p99 0.141 ms | p50 0.093 ms |
| AA ラスタ 1 グリフ (12〜48px) | 5.9〜8.6 µs | 1.7〜3.7 µs |
| SDF (outline、spread 8 既定) | 2.6〜4.5 ms | 2.0〜3.4 ms |

- spread 別 (M PLUS、24〜48px): spread 2 で sdf 0.50〜0.59 / bsdf 0.38〜1.1 ms、spread 4 で 1.0〜1.3 / 0.45〜1.3 ms、spread 8 で 2.8〜3.7 / 0.8〜1.9 ms。**どれも 1 グリフでフレーム予算を超える** → 事前焼き込み、別スレッド、または 1 フレームの生成数上限 (SPEC §7)。
- 見比べ (`c10-noto.png`、`c10-mplus.png`、`c10-noto-small-zoom.png`、素朴な bsdf: 32px ビットマップから spread 4、双線形拡大 + smoothstep): 12〜16px の SDF は AA より細く薄い。24〜28px でも「エ」「ト」など軸に沿った細い画が薄れる。**24px 境界は細い CJK には低めで、32px が候補**。正式な実装での判定は I3 のゴールデンで行う (予備観察)。

### 8.6 C9: sokol @2d763a0 (`sokol/`)

- API 変化 (sokol_gfx.h の文書と 2026-10-04 の変更記録): 永続データの更新は staging buffer (`.usage = {.staging_buffer, .write_transient, .copy_src}`) に `sg_write_buffer_transient` で書き、**パスの外**で `sg_copy_buffer_to_image` (dst.x/y と size で部分領域) を呼ぶ。同じ staging buffer への書き込みはそのフレームの最初の copy より前に済ませる。D3D11 は copy 元が staging buffer に限られる。毎フレームの頂点は `.write_transient` バッファ。
- 計測: GL 4.3 core を EGL surfaceless (Mesa 25.2.8 llvmpipe) で作り、2048² R8 アトラスへ 32×32 グリフを N 個コピー、transient 頂点 + 1 パイプライン + scissor を K 回切り替えて描画。sokol の検証レイヤー有効 (debug)、検証エラー 0 件。CPU 時間 (sokol 呼び出し、glFinish 前):

| アトラス更新 | クワッド | scissor 区間 | 更新呼び出し p50 | CPU 送出 p50 / p99 ms |
|---|---|---|---|---|
| 0 | 400 | 1 | — | 0.052 / 0.11 |
| 0 | 2000 | 10 | — | 0.17 / 0.25 |
| 0 | 2000 | 100 | — | 0.25 / 0.41 |
| 10 | 2000 | 10 | 0.03 ms | 0.26 / 0.42 |
| 50 | 2000 | 10 | 0.06 ms | 0.29 / 0.53 |
| 200 | 2000 | 100 | 0.15 ms | 0.44 / 0.75 |

- 部分コピーは 1 フレームに何回でも呼べる (旧制約は該当しない)。グリフ 1 個あたり約 0.7〜3 µs の CPU コスト。
- **GPU 側は測れていない**: glFinish 込みの値 (0.4〜1.0 ms) は llvmpipe (CPU ラスタライザ) の数値で実 GPU の参考にならない。Metal / D3D11 / 実 GPU の GL は未実施 (I2 で実機)。

### 8.7 C13 / C14: フレーム予算の見積もり (未実施部分あり)

HUD 100 ノード全更新の部品別 (CPU、p50): wasm 0.9 (素朴) / 0.5 (配列なし UTF-8) / 0.10 (数値のみ)、パッチ適用 (C バッファ 300 パッチ) 約 0.002、Yoga 0.065 (増分) 〜 0.46 (全体)、シェーピング 100 行 0.115 (キャッシュなし)、sokol CPU 送出 0.2 前後。

- 予算 0.8 ms は「数値中心の束縛 + 増分レイアウト + シェーピングキャッシュ」なら届く見込み (0.10 + 0.07 + 0.0〜0.1 + 0.2 ≒ 0.4〜0.5)。文字列を毎フレーム全行作り直す HUD は届かない。
- **実 GPU での p99 と C14 (Delivering のコールバック規約が厳しすぎないか) は、実ゲームが要るので未実施** (I6)。

### 8.8 C8: macOS 公証の entitlement (机上、**未実施**)

- Apple の文書: `com.apple.security.cs.allow-jit` は MAP_JIT 付きの mmap を許すだけで、Hardened Runtime 下では **MAP_JIT 領域は 1 つしか作れない**。書き込みは `pthread_jit_write_with_callback_np` (許可リスト entitlement が要る) か `pthread_jit_write_protect_np` 経由、実行前に `sys_icache_invalidate` ([Porting just-in-time compilers to Apple silicon](https://developer.apple.com/documentation/apple-silicon/porting-just-in-time-compilers-to-apple-silicon))。
- `com.apple.security.cs.allow-unsigned-executable-memory` は MAP_JIT の制限なしで書き込み可能かつ実行可能なメモリを許す。Apple は「脆弱性にさらす」と注意書きしている ([Allow Unsigned Executable Memory Entitlement](https://developer.apple.com/documentation/bundleresources/entitlements/com.apple.security.cs.allow-unsigned-executable-memory))。DTS は「両方入れるのは無意味 (後者が前者を含む)」「allow-jit が最も安全だがコード側の対応が要る」と答えている ([Apple Developer Forums 776290](https://developer.apple.com/forums/thread/776290))。別スレッドでも DTS は wasm ランタイムに対し allow-jit を推し、多くの旧来 JIT は unsigned-executable-memory に頼っていると述べる。同梱の .wasm はデータ扱いで `Contents/Resources` に置けばよい ([Forums 805941](https://developer.apple.com/forums/thread/805941))。
- wasmtime: コード領域は MAP_JIT なしの mmap で全体を写し、後から実行権限を付ける。MAP_JIT 対応は issue #11989 で、メンテナが「パッチは粗いが取り込んでよい」と言った段階で**未マージ** (2026-11 時点)。2026-08 時点で利用者が unsigned-executable-memory がまだ必要と報告 ([Zulip アーカイブ](https://bytecodealliance.github.io/zulip-archive/stream/225357-git-wasmtime/topic/wasmtime.20.2F.20issue.20.2311989.20Support.20mmap.20flag.20MAP_JIT.20for.20MACOS.html))。.cwasm の deserialize も同じくコード領域に実行権限を付けるので、JIT を使わなくても同じ entitlement が要る見込み。
- 結論 (推定): **wasmtime v51 では `allow-unsigned-executable-memory` が要る**。`allow-jit` だけでは、wasmtime がモジュールごとに MAP_JIT なしの領域を作るため通らない見込み。I0c で公証済みバイナリで確認する。代替は Pulley (実行可能メモリ不要、ただし 9 倍遅い) と、上流の MAP_JIT 対応待ち。
- 未確認: v51 の macOS ビルドが内部で MAP_JIT を使うかのソース確認、公証サービスがこの entitlement を受け入れるか (受け入れる前提の報告は多いが実機未確認)、Steam 配信時の扱い。

### 8.9 SPEC v0.9 と prompts の変更点

- SPEC: 改訂履歴 v0.9、§1 (境界モジュールの注記)、§3 (`solfege-ui-abi`)、§5.2 ((a) 確定、C shim、スカラーのみ、配列なし UTF-8、ワイヤフォーマット廃止)、§5.4 (StoreLimiter・init deadline 必須、GC 停止と deadline)、§7 (SDF 境界候補 32px、SDF 生成はフレーム外)、§10 (C8 第一候補、Pulley)、§11 (I0a のビルド条件と数値目標、I0b 実施済み、I1)、§12 (部品別の先行実測と設計規約)、§13、§15.3 (エラー分類)、§16 (自前コア実測)、§17、§18 (版、Airstream 不採用、wasmtime フルビルド、sokol 新 API、依存の新版)、§20.4 (6 ターゲットの理由訂正、廃案追加)、§20.8 (対応表)、§21 (v0.9 時点の未決)。
- prompts: 見出しを v0.9 に、§1 の存在しないファイル参照を外し最新報告とスパイクの扱いを追加、§2 の Airstream 本線・(a)/(b)/(c) 選定を現行方針に、§3 の I0a/I0b 条件、§5 の Airstream 前提、§6 の route (b) 目標、§7 の Scala 3.9.x を修正、§8 に v0.9 差分を追加。

### 8.10 確認していないこと

- GPU 実機 (Metal / D3D11 / 実 GPU の GL) でのアトラス更新と描画時間、Windows / macOS での上記すべて。
- 公証済み macOS バイナリでの wasmtime 実行 (C8)。
- 正式な SDF 実装でのゴールデン比較 (C10)、実ゲームでのフレーム予算 (C13) と Delivering 規約 (C14)。
- 自前コアを数値特化に書き直したときの実測 (I1 で設計)。

