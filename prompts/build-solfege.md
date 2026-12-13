# Solfege 実装プロンプト v0.6 (2026-12-13)

このファイルは、別セッションのAIエージェントに Solfege の実装を依頼するときに貼るプロンプトです。repo: https://github.com/sh-sunfaded/solfege

## 1. 最初にやること

1. repo を clone し、`SPEC.md` を **§1から§21まで順にすべて読む** こと (§20は精査記録、§21は次回精査の論点)
2. `docs/review/2026-12-13-claude-review-response.md` (Claude精査の返答24件) を読むこと
3. `README.md`、`NOTICE`、`AGENTS.md`、`SECURITY.md` を読むこと
4. 不明点があれば作業前に質問すること (勝手に仕様を変えない)

## 2. 絶対に守ること

- **wasmのABIは数値型と数値配列のみ** (@WasmExport/@WasmImportの制約)。文字列・構造体・線形メモリポインタ・リングバッファは使わない (旧線形メモリ案は廃案、SPEC §20.4)
- **Airstream は I0b でリンク可否が確定するまで本線扱い**。リンク失敗時は自前リアクティブコア (Signal/Var/Observer/split) に切替 (SPEC §20.4)。Zag.jsは使わない (廃案)
- 転送路は SPEC §5.2 の (a) を既定候補とし、I0aで (b) のanyref/arrayコピー可否を検証、I1で実測して (a)/(b)/(c) から確定すること
- パッチのドロップ禁止。バッファ溢れ時は full スナップショットで再同期
- reentrancy 禁止。hostコールバック中にwasmを再入させない (キューに積む。状態機械 Idle→InFrame→Delivering)
- ライセンスは LGPL-3.0-only。依存は permissive のみ (NOTICE参照)。フォントはOFLのみ
- 公開APIは全て `Result[SolfegeError, A]`。panic禁止、any/as/非null断言/空catch禁止
- C FFI境界にpanicを伝播させない。@extern は1ライブラリ1ファイル
- GC は boehm または none 固定
- コミットは conventional commits。SHA-256 object format の repo なので push 前に `git status` で確認

## 3. 作業の進め方 (リスク順)

SPEC §11 の順に進めること。まず **I0a** (数値のみのHello wasm を wasmtime C API で往復)、次に **I0b** (Airstream 17.2.0 の bare WasmModule リンク試験)。

- I0a の合格条件: 往復が決定どおり動く、StoreLimiter/epoch/fuel 下で制限どおりにtrapする、呼び出しコスト実測を記録、wasm-objdump で export/import/wasm-features をダンプ、転送路(b)の anyref/array コピールートが使えるか検証
- I0b の合格条件: Airstream 同梱モジュールがリンクして動くか、ダメなら自前コアへ切替を決定
- 各Incrementの結果は `docs/increments/` に実測値つきで記録すること

## 4. 成果物の規約

- コードのコメントは日本語でよい。README等の文書は日本語
- テスト: 決定性テストは fuel で制御 (epochは非決定)。ゴールデン画像はバックエンドごとに許容閾値付き
- CI: 3ターゲット (Linux x64 / Windows x64 / macOS arm64) のビルドmatrix + wasmビルド + I0a〜I6 + wasm-objdump によるABI検証
- 変更があったら SPEC.md とこのプロンプトの該当箇所も更新すること

## 5. 禁止事項

- 線形メモリ/リングバッファ方式に戻さないこと (廃案、SPEC §20.4)
- 独自のリアクティブ層を勝手に設計変更しない (I0b結果まではAirstream前提)
- 依存ライブラリの版を勝手に上げない (SPEC §18 のピン留めを守る。更新は四半期評価)
- 勝手にスコープを広げない (v1スコープは SPEC §1 どおり。スクロールコンテナとscaleFactorは入れる。IME/縦書き/マルチウィンドウ/DPR>1はv2)

---

## 6. SPEC v0.7 差分 (2026-12-13) — このプロンプトは v0.7

SPEC v0.7 (commit 98df3cb4) の差分を必ず反映すること:

- ABI: export に `solfege_push_state(topic: u32, version: u32, a: i64, b: i64, c: i64)` (host→wasm 状態 push) と `solfege_abi_version(): u32` を追加済み。import にはデバッグビルド限定の `log_i64` 等を許可 (リリースでは wasm-objdump で不在を検査)
- 状態機械: Uninit / Idle / InFrame / Delivering / Faulted(Restarting) / Shutdown。trap 検出時は Idle へ強制遷移し未配信バッファと入力キューを破棄する
- 差分は host の一時バッファに溜め、end_frame 正常終了でコミットする (トランザクション化。途中 trap では破棄)
- Id は安定ID + generation + インスタンス世代 (trap復旧後の衝突回避)
- 入力キュー上限 1024 件。超過時は pointer move / wheel のみ coalesce し、key down/up は捨てない。超過時は QueueOverflow イベントを通知
- スクロール: オフセットは host 所有、wasm は購読のみ。wasm→host に `SetScroll(id, x, y, animated)`、host→wasm の Scroll は絶対オフセット
- 文字列は UTF-8 を 8B パックした継続レコードで転送 (テーブルID方式は使わない)
- N6 確定: wasmtime はフルビルド (JIT可)。.cwasm の SHA-256 不一致・deserialize 失敗時は JIT へフォールバック
- I0a の数値目標は SPEC §11 の F7 項目を参照 (スカラー往復 ≤2µs、route (a) 1000パッチ ≤0.15ms、route (b) 64KiB ≤0.1ms、deserialize ≤20ms、Airstream込み wasm ≤1MB、soak GC ±5%、trap復旧 ≤50ms)

---

## 7. SPEC v0.8 差分 (2026-12-13) — このプロンプトは v0.8

SPEC v0.8 (A1〜A20 + B決定反映済み) に合わせること:
- 転送路は (a) emit_patch 既定・(c) 削除。(b) は Array[Long] 版のみ I1 で比較。F4撤回済み。host→wasm はスカラーのみ
- ABI の正本は SPEC §17 のシグネチャ表 (export/import/op)。§5.1 の記述は参照のみ
- 状態機械 Uninit/Idle/InFrame/Delivering/Faulted(Restarting)/Shutdown、trap時 Idle復帰+キュー破棄
- 入力は InFrame 中同期処理 (consumed 即時返却)、InFrame 外のみキューへ
- Id = instance_gen(16)|slot_gen(16)|index(32)、INSTANCE_GEN は set_config で init 前に渡す
- リアクティブ層は自前最小コアが本線 (Airstream互換API)。I0b は確認のみ
- 固定3レイヤー (Base/Popup/Tooltip)、フォーカス/キャプチャ/SET_SCROLL 等の host 所有物 op (class 0x04)
- I0a 合格条件: ビルド成立 (Scala 3.9.x + Scala.js 1.23.x + sbt 2.1.x)、import は solfege のみ、数値目標は SPEC §11
