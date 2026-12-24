# Solfege 実装プロンプト v0.17 (2026-12-24)

このファイルは、別セッションのAIエージェントに Solfege の実装を依頼するときに貼るプロンプトです。repo: https://github.com/sh-sunfaded/solfege

対応する仕様: **SPEC.md v0.17**。§1〜§5 が現行の指示で、§6 以降は版ごとの差分記録。古い版の記述と食い違うときは新しい版 (§16 > §15 > §14 > §13 > §12 > §11 > §10 > §9 > §8 > §7 > §6) が優先する。

## 1. 最初にやること

1. repo を clone し、`SPEC.md` を **§1から§21まで順にすべて読む** こと (§20は精査記録、§21は次回精査の論点)
2. `docs/review/2026-12-13-claude-review-response.md` (Claude精査の返答24件) と、最新の精査 `docs/review/2026-12-14-review-round4.md` (§2 所見、§7 Scala 3 ルート、§8 第5回実測) を読むこと
3. `README.md`、`NOTICE` を読むこと (`AGENTS.md` / `SECURITY.md` はまだ無い。作る場合は SPEC と矛盾させない)
4. `docs/stages.md` (今どこまで進んだか) と、直近の `docs/increments/` の記録を読むこと
5. `spikes/2026-12-14-round4/` と `spikes/2026-12-14-round5/` は使い捨ての実験コード。設計の根拠として読んでよいが、そのまま本実装へ移さない
6. 不明点があれば作業前に質問すること (勝手に仕様を変えない)

## 2. 絶対に守ること

- **wasmのABIは数値型と数値配列のみ** (@WasmExport/@WasmImportの制約)。文字列・構造体・線形メモリポインタ・リングバッファは使わない (旧線形メモリ案は廃案、SPEC §20.4)
- **言語版**: 本体 (host・IR・`solfege-ui`) は **Scala 3.10.1 以上**。wasm の `@WasmExport`/`@WasmImport` 宣言だけを Scala 2.13.18 の薄い境界モジュール `solfege-ui-abi` に置く (Scala 3.10.x はこれらの注釈を出力しないため)。Scala 3.11.0 で境界モジュールを撤去する (SPEC §3/§18)。3.9.x は wasm 側に使えない
- **リアクティブ層は自前最小コアが本線** (SPEC §16)。Airstream は bare WasmModule にリンクできないことを確認済みで不採用。Zag.jsは使わない (廃案)。自前コアは数値特化の束縛を基本にし、フレームごとの文字列生成を避ける (SPEC §12/§16)。**毎フレームの経路は wasm の割り当て 0 を保つ** (GC の費用は触れたオブジェクトの数に比例する、SPEC §15.3)
- **転送路は route (a) `emit_patch` のみ** (SPEC §5.2)。(b)/(c) は削除済み。emit_patch の host 実装は unchecked の C shim でバッファに積み、Scala Native は end_frame 後にまとめて読む。host→wasm はスカラー引数のみ
- パッチのドロップ禁止。バッファ溢れ時は full スナップショットで再同期
- reentrancy 禁止。hostコールバック中にwasmを再入させない (キューに積む。状態機械 Idle→InFrame→Delivering、UI が生きているかは別の状態で持つ、SPEC §5.3)
- ライセンスは LGPL-3.0-only。依存は permissive のみ (NOTICE参照)。フォントはOFLのみ
- 公開APIは全て `Result[SolfegeError, A]`。panic禁止、any/as/非null断言/空catch禁止
- C FFI境界にpanicを伝播させない。@extern は1ライブラリ1ファイル
- GC は boehm または none 固定
- wasmtime: StoreLimiter (memoryLimitMiB) と init 用 epoch deadline は必須設定。フレーム deadline の既定は 20 ms (暴走検出用、予算監視は p99)。作ったばかりのインスタンスの組み立てフレームだけは init と同じ制限を使う (SPEC §5.4)。host 関数は unchecked 系 (SPEC §5.4/§15.1)
- **wasm 側で循環参照を作らない** (既定の collector は循環を回収しない、SPEC §15.3 A16)。循環 soak を CI に入れ、`recycleUi()` を実装する
- sokol は @2d763a0。`sg_update_image` 等は存在しない。動的アトラスは staging buffer + `sg_copy_buffer_to_image` (SPEC §18)。`sg_setup` / `sg_shutdown` とレンダーパスの開始・終了はゲームの持ち物で、Solfege は触らない (SPEC §6)。画像・view・バッファの枠は `slf_gfx_new` ですべて取り、描いている途中には取り足さない (枠が尽きると sokol の検査に掛かり、ゲームごと落ちる)
- **見た目を変えたらゴールデン画像を直す前に目で確かめる**。画像は `scripts/run-i2.sh golden` (図形)、`scripts/run-i3.sh golden` (文字)、`scripts/run-i4.sh golden` (操作)、`scripts/run-i5.sh golden` (レイアウトとウィジェット) で作り直し、変わった理由を記録に書く。シェーダを直したら `scripts/shaders.sh` で変換し直す
- コミットは conventional commits。SHA-256 object format の repo なので push 前に `git status` で確認

## 3. 作業の進め方 (リスク順)

SPEC §11 の順に進めること。**I0a・I1・I2・I3・I4・I5 は完了** (`docs/increments/`)。次は I6。I0c は macOS とともに v1.1 へ延期した (`docs/review/2026-12-15-macos-v1-decision.md`)。S1〜S4 の進め方の採決は `docs/review/2026-12-23-large-impl-decision.md` (increment ごとに自己検証と別 PR)。以下は I0a 時点の指示 (記録): まず **I0a** (数値のみのHello wasm を wasmtime C API で往復)。計画は `docs/increments/2026-12-13-i0a-plan.md`、最小形は `spikes/2026-12-14-round4/glue213/`。I0b (Airstream リンク試験) は round4 で実施済み (リンク不可) なので記録の転記だけでよい。

- I0a の合格条件: SPEC §11 の I0a 行。ビルド成立 = wasm 側 Scala 3.10.1+ (境界のみ 2.13.18) + Scala.js 1.23.x + sbt 2.1.x、host 側 Scala 3.10.1 + Scala Native 0.5.13。往復が決定どおり動く、StoreLimiter/epoch/fuel 下で制限どおりに trap する、呼び出しコスト実測を記録、wasm-objdump で export/import/wasm-features をダンプ、epoch deadline の既定値を校正 (GC 停止が deadline に入るため)
- 各Incrementの結果は `docs/increments/` に実測値つきで記録すること

## 4. 成果物の規約

- コードのコメントは日本語でよい。README等の文書は日本語
- テスト: 決定性テストは fuel で制御 (epochは非決定)。ゴールデン画像はバックエンドごとに許容閾値付き
- CI: 2ターゲット (Linux x64 / Windows x64) の matrix。wasm は Linux の job で 1 回作り、同じものを両 OS の native ランナーで検査する。ABI 検証は `scripts/abi_check.py`
- FFI を持たない論理は shared に置き、JVM でも試験する。FFI を持つものだけ native に置く (SPEC §3/§19)
- 時間の合否は手元の計測で決める。共有ランナーの CI では記録するだけにする (`SOLFEGE_PERF=report`)
- 変更があったら SPEC.md とこのプロンプトの該当箇所も更新すること

## 5. 禁止事項

- 線形メモリ/リングバッファ方式に戻さないこと (廃案、SPEC §20.4)
- リアクティブ層の方針 (自前最小コア本線、SPEC §16) を勝手に変えない
- 依存ライブラリの版を勝手に上げない (SPEC §18 のピン留めを守る。更新は四半期評価)
- 勝手にスコープを広げない (v1スコープは SPEC §1 どおり。スクロールコンテナとscaleFactorは入れる。IME/縦書き/マルチウィンドウ/DPR>1はv2)

---

## 6. SPEC v0.7 差分 (2026-12-13、記録)

SPEC v0.7 (commit 98df3cb4) の差分を必ず反映すること:

- ABI: export に `solfege_push_state(topic: u32, version: u32, a: i64, b: i64, c: i64)` (host→wasm 状態 push) と `solfege_abi_version(): u32` を追加済み。import にはデバッグビルド限定の `log_i64` 等を許可 (リリースでは wasm-objdump で不在を検査)
- 状態機械: Uninit / Idle / InFrame / Delivering / Faulted(Restarting) / Shutdown。trap 検出時は Idle へ強制遷移し未配信バッファと入力キューを破棄する
- 差分は host の一時バッファに溜め、end_frame 正常終了でコミットする (トランザクション化。途中 trap では破棄)
- Id は安定ID + generation + インスタンス世代 (trap復旧後の衝突回避)
- 入力キュー上限 1024 件。超過時は pointer move / wheel のみ coalesce し、key down/up は捨てない。超過時は QueueOverflow イベントを通知
- スクロール: オフセットは host 所有、wasm は購読のみ。wasm→host に `SetScroll(id, x, y, animated)`、host→wasm の Scroll は絶対オフセット
- 文字列は UTF-8 を 8B パックした継続レコードで転送 (テーブルID方式は使わない)
- N6 確定: wasmtime はフルビルド (JIT可)。.cwasm の SHA-256 不一致・deserialize 失敗時は JIT へフォールバック
- I0a の数値目標は SPEC §11 の I0a 行を参照 (v0.9 時点: スカラー往復 ≤2µs、route (a) 1000パッチ ≤0.15ms、deserialize ≤20ms、Hello wasm ≤1MB、soak GC ±5%、trap復旧 ≤50ms。route (b) の目標と「Airstream込み」は v0.9 で削除)

---

## 7. SPEC v0.8 差分 (2026-12-13、記録)

SPEC v0.8 (A1〜A20 + B決定反映済み) に合わせること:
- 転送路は (a) emit_patch 既定・(c) 削除 (v0.9 で (b) も削除)。host→wasm はスカラーのみ
- ABI の正本は SPEC §17 のシグネチャ表 (export/import/op)。§5.1 の記述は参照のみ
- 状態機械 Uninit/Idle/InFrame/Delivering/Faulted(Restarting)/Shutdown、trap時 Idle復帰+キュー破棄
- 入力は InFrame 中同期処理 (consumed 即時返却)、InFrame 外のみキューへ
- Id = instance_gen(16)|slot_gen(16)|index(32)、INSTANCE_GEN は set_config で init 前に渡す
- リアクティブ層は自前最小コアが本線 (Airstream互換API)。I0b は確認のみ
- 固定3レイヤー (Base/Popup/Tooltip)、フォーカス/キャプチャ/SET_SCROLL 等の host 所有物 op (class 0x04)
- I0a 合格条件: import は solfege のみ、数値目標は SPEC §11 (ビルド条件は v0.9 で変更、§8)

---

## 8. SPEC v0.9 差分 (2026-12-14、記録)

第4回精査と第5回実測 (`docs/review/2026-12-14-review-round4.md`) を反映した SPEC v0.9 に合わせること:
- 言語版: 本体 Scala 3.10.1 以上 (host も)。wasm の export/import 宣言だけ 2.13.18 の `solfege-ui-abi`。Scala 3.11.0 で撤去
- 転送路: route (a) のみ。emit_patch は unchecked C shim + バッファ。ワイヤフォーマット廃止
- wasmtime: StoreLimiter 必須、init deadline 必須、trap 分類は「trap code なし = Scala 例外」。GC 停止も epoch deadline に入る
- sokol @2d763a0 は staging buffer + `sg_copy_buffer_to_image` でアトラスを更新する (`sg_update_image` は無い)
- テキスト: SDF 生成はフレーム外。AA/SDF の境界は暫定 24px、32px を I3 で比較
- 予算: 自前コアの素朴実装は HUD 100 ノード全更新で約 0.9 ms (予算 0.2 ms)。数値特化の束縛、書式化キャッシュ、配列なし UTF-8、Yoga の増分レイアウトを前提に設計する
- 公証 (macOS): entitlement の第一候補は `allow-unsigned-executable-memory`。I0c で実機確認

---

## 9. SPEC v0.10 差分 (2026-12-14、記録)

I0a 実装結果 (`docs/increments/2026-12-14-i0a.md`) の反映:
- 循環参照の禁止: wasm の既定 collector は循環を回収しない (実測で約 106 秒で 32MiB を使い切る)。自前コアは依存グラフを数値 Id の表で持つ等で循環を作らない。循環 soak を CI と I1 の受け入れ条件に入れる。`Solfege.recycleUi()` は必須 (SPEC §15.3/§16)
- フレーム deadline の既定は 20 ms (暴走検出用)。tick 1 ms。フレーム予算は p99 計測で監視する (SPEC §5.4)
- trap 分類は 4 つ: trap code あり / code なし = Scala 例外 / wasmtime_error (GC ヒープ枯渇) / host 上限 (SPEC §15.3)
- ABI 検証は wasm-objdump -h + 最小パーサ (import/export) + wasmtime 検証プローブ (wasm-features)。`examples/i0a/scripts/abi_check.py` を流用する (SPEC §19)
- set_config key / op code / event kind は SPEC §17 の暫定数値表に従い、I1 で確定させる

---

## 10. SPEC v0.11 差分 (2026-12-23、記録)

I1 実装結果 (`docs/increments/2026-12-23-i1.md`) と 2026-12-15 の採決の反映:
- v1 の対象は Linux x64 / Windows x64 の 2 環境。macOS arm64 (署名・公証、I0c、Metal) は v1.1
- §17 の数値表は確定 (ABI 1.0)。表とコードの一致は `AbiTableTest` が見張る。表を変えたら `sbt "irJVM/Test/runMain solfege.ir.updateSpecTables"` で SPEC を書き直す
- 本実装はルートの `solfege-*` モジュール。`examples/i0a/` は当時の記録として残してあり、もう変更しない
- 依存は `deps/lock` に版・ハッシュ・取得元を書き、`deps/fetch.py` で取得する。足すときは permissive だけ、SPEC §18 と NOTICE に書いてから
- 検査は `scripts/run-i1.sh`。後の increment でも通り続けること
- 未実装で残っているもの: .cwasm の exe への埋め込み (I6)。入力キューの coalesce と `takeConsumed()` は I4 で入れた

---

## 11. SPEC v0.12 差分 (2026-12-23、記録)

I2 実装結果 (`docs/increments/2026-12-23-i2.md`) の反映:
- 公開 API の入口は `solfege-game` (`Launcher` / `Solfege`)。`solfege-host` は描画に依存させない。文字・入力・アニメーションの部品もここで束ねる
- 呼ぶ順は `beginFrame` → `topics.put` → `endFrame` (パスの外) → パスの中で `draw` → `sg_commit` (SPEC §6)
- 図形は `Scene` に描く順に渡せばよい。まとめ描きは `Scene` が重なりを調べて行うので、順序の規約を足さない
- 文字は `Scene.KindText` として同じ 56 バイトの並びに載せる (パイプラインは図形・画像と文字の 2 本)
- 描画の検査は `scripts/run-i2.sh`。ゴールデン画像はバックエンドごと (`examples/i2/golden/{gl,d3d11}/`)。Windows の分は CI から取り込む。検査に落ちると描いた画像がログに書かれるので、`scripts/images.py load <ログ> <i2 など> <置き場所>` で戻し、目で確かめてから置く (成果物 `logs-windows-2025` の `i2/d3d11/` も同じ画像)
- 描画を持つ increment の画面は、`position: absolute` と px だけで書けば Yoga を入れても絵が変わらない

## 12. SPEC v0.13 差分 (2026-12-23、記録)

I3 実装結果 (`docs/increments/2026-12-23-i3.md`) の反映:
- 文字は `solfege-text` の `TextEngine` が測って描く。測るときは枠を含まない大きさを返す。Yoga (I5) の measure もここへつなぎ、フォントが変わったら `LayoutEngine.invalidate()` で全部のテキストを測り直す
- AA と SDF の境界は 32 px (`GlyphStore.Boundary`)。見え方の数字 (基準の大きさ、縁の幅、痩せる字の判定) を変えるときは、`i3 verify` の輪郭との比較の表と、目で見た比べを記録に書く
- SDF をフレームの中で作らない。頼むだけにして、できあがりは次のフレームの始めに受け取る
- 文字列の整形を呼ぶ前に必ず `Shaper` のキャッシュを通す。ノードごと・幅ごとの組んだ結果も覚えてあるので、同じものを組み直さない
- 画面に出すだけの長い文章は `Topic[Utf8Text]` で配る。wasm の `String` は 1 文字ごとに 3 個のオブジェクトを作る
- HarfBuzz・FreeType の設定 (`slf_harfbuzz.h`、`slf_freetype.h`) を変えたら、`scripts/run-i3.sh` で既知答案まで確かめる。内蔵フォントと答案は `scripts/builtin_font.py` / `scripts/shaping_answers.py` で作り直す (fontTools と uharfbuzz が要る。版は CI の手順にある)
- 同梱してよいフォントは OFL だけ。利用者のフォントは `setFont` で受け取る

---

## 13. SPEC v0.14 差分 (2026-12-23、記録)

I4 実装結果 (`docs/increments/2026-12-23-i4.md`) の反映:
- 入力の決まりの正本は SPEC §8。どの入力を UI が使ったことにするか、フォーカスを示すかどうか、モーダルの範囲を変えるときは、SPEC・`InputTest`・`InputFuzzTest` を一緒に直す
- 押したのを受け取った側が、離したのも受け取る。UI が止まる、作り直される、キューが溢れる、のどの場合もこれを崩さない
- 載せただけ・動いているだけのフレームでは wasm を呼ばない (`i4 bench` が見張る)。見た目の状態は host が決め、wasm へは受け取るハンドラがあるときだけ送る
- 入力の処理は `beginFrame`〜`endFrame` の間に済ませ、フレームの終わりに分かったこと (スクロール、下に来た要素など) は次の `beginFrame` で知らせる
- 基本ウィジェット (I5) は、この上の組み合わせとして `solfege-ui` に書く。host に専用の処理を足さない
- 操作の検査は `scripts/run-i4.sh`。`examples/stage/` は、画面を持つ検査ランナーに共通の部品

---

## 14. SPEC v0.15 差分 (2026-12-23、記録)

I5 実装結果 (`docs/increments/2026-12-23-i5.md`) の反映:
- レイアウトの決まりの正本は SPEC §6.1。「変わった所だけを計算した結果 = 木をはじめから計算した結果」を崩さない。Yoga に渡す値や、使い回しの判定を変えたら、`i5 same` を種を変えて (`--from`) 1 万本ほど回す
- Yoga のソースは直さない。差し替えるのは `slf_yoga_core.cpp` の 2 か所だけ。版を上げるときは、この 2 か所がまだ要るかと、`examples/i5/answers/differs.txt` の答えがどう変わるかを見る
- レイアウトの答えは、Yoga ではなく Chromium から取る (`scripts/flex_answers.js`)。食い違ったら、Yoga の答えで上書きせず、どちらが CSS として正しいかを調べてから `flex.txt` か `differs.txt` に入れる
- 画面をどう変えても、差分を当て続けた画面と、全量から作り直した画面 (`host.resync()`) が同じになること。`i5 verify --seed N --frames M` で確かめる。I5 では、この比較がレイアウトの誤り 1 件と入力処理の誤り 2 件を見つけた
- 基本ウィジェットは `solfege-ui` の `Widgets.scala`。`box` と `text` の組み合わせで書き、足りない機能は host でなく DSL の側に足す。値は `Editable` で受け取り、見た目の既定値は `Theme` から取る
- UI のコードを足したら、JVM の単体テストだけでなく wasm のリンクまで通す (`math.round` のように、bare wasm にはリンクできないものがある)
- 検査は `scripts/run-i5.sh`

---

## 15. SPEC v0.16 差分 (2026-12-23) — このプロンプトは v0.16

I6 実装結果 (`docs/increments/2026-12-23-i6.md`) の反映:
- 見本のゲームは `examples/i6/`。ゲームへのつなぎ方を変えるときは、ここと README の「ゲームへの組み込み」「配布する」を一緒に直す
- **検査を通すために、しきい値や合格の条件を緩めない**。予算 (SPEC §12) に届かない項目は不合格のまま記録し、予算を変えるかどうかは依頼者が決める。測り方を直したときは、何が変わったかを記録に書く
- 起動にかかる時間は、起動と同じ条件 (新しい Engine) で測る。同じ Engine で 2 回目に読むと、型の登録が済んでいて速い
- wasm の GC が始まるのは、ヒープから参照を読んだときだけ。毎フレーム同じものしか触らない画面では、ごみがたまりきるまで始まらず、一度に長く止まる。`UiRuntime` の `GcNudge` がこれを防いでいるので、外さない (SPEC §15.3)
- 毎フレーム動く要素は `Absolute` と `left` / `top` の px で動かす。この形なら Yoga を呼ばない。`YogaLayout` のこの近道を変えたら `i5 moves` と `i5 same` を回す
- 画面に出すだけの文字は、短くても `Utf8Text` で配る
- UI のイベントを受けたゲームの関数では、求めを覚えておくだけにして、次のフレームの始めにまとめて行う (SPEC §5.3 の C14 の表)
- CPU で描くドライバを相手に長く回す検査では、描いたフレームの後に `stage.finish()` を呼ぶ。待たないと、仕事が裏にたまってメモリが増え、アップロードが数百 ms 止まる。メモリは `System.gc()` を 10 回呼んで片付けてから測る (Boehm の GC は、空いた場所を何回か後の GC で OS に返す)
- 検査は `scripts/run-i6.sh`。実物の GPU では `i6 play --seconds 60`

---

## 16. SPEC v0.17 差分 (2026-12-24) — このプロンプトは v0.17

守りの証明の結果 (`docs/increments/2026-12-24-proofs.md`) の反映:
- **UI から届いたものが通る部品を直したら、`proofs/` も直す**。Lean の関数を実装と同じ分岐に合わせ、証明を通し、`scripts/run-proofs.sh answers` で答えを書き直す。部品の表と手順は `proofs/README.md`。`*ProofTest` が落ちたら、答えに合わせて試験を書き換えるのではなく、どちらが正しいかを調べる
- 証明で `sorry`・`native_decide`・`partial`・`implemented_by` は使わない (`proofs/Audit.lean` が断る)
- **UI が増やせる仕事を足したら、回数で数えて上限を付ける** (SPEC §5.4)。時間では止めない。`examples/guard/` にその仕事を使い切る UI を足して、上限いっぱいでも遊べなくなるほどではないことを測る
- **写すときに実装から省いたものは、証明が何も言わない。** 省いたら、`proofs/README.md` の「証明していないこと」に書き、そこに穴がないかを別に確かめる (子の並びをリストで写していて、配列が縮まないことを見逃した)
- **UI から届いたものが通る部品を足したら、`proofs/README.md` の 2 つの表 (証明した部品、証明していない部品) のどちらかに必ず載せる** (画像の置き場と GPU に渡す C が、どちらにも載っていなくて、穴を 2 つ見逃した)
- 要素ごとに伸びる配列を持たせたら、縮める所も書く。縮むことは `checkInvariants` が見る
- 長い並びを 1 つ手前へずらすときは、1 KiB ずつに分けて写す (`TreeNode.removeKid`)。`memmove` は、CPU によっては 10 倍以上遅くなる。時間は手元だけでなく、CI のログの値も見る
- 穴を直したら、直しを一時的に外して、足した試験が落ちることを確かめる。空振りの形は 4 つあった: 上限に届かない数しか試していない、途中の作り直しで溜まったものも消える、ほかの理由で断られて合格になる、片付けを待っているだけの分も含めてメモリを測っていて漏れが埋もれる (`Memory.usedKiB()` で測る)
- 消えた要素 (`TreeNode`) を覚えておく所を足したら、消えたときに忘れる。`solfege-game` の試験の `Afterlife` が、残っている参照を見つける
- ゲームの関数を呼ぶ所は `SolfegeHost.tell` を通す。どこから呼ばれても、中から呼べるものが同じになる (SPEC §5.3)
- 検査は `scripts/run-guard.sh` と `scripts/run-proofs.sh check`
