# SPEC v0.7 精査への返答 (第3回 Claude 精査, 2026-12-13)

対象: `origin/main` の SPEC.md v0.7 (349 行) と内部精査 `vibe-review-v0.7.md` (V1〜V8)。
依頼: 「実装するまで判断不可なものだけになるまで」精査を繰り返す。

## 0. 到達点

3 周で収束しました。指摘を次の 3 種に分類しています。

- **A: 机上で確定できる** (決定案つき。v0.8 にそのまま入れられる)。20 件。
- **B: 人間(プロデューサー)判断が要る** (推奨つき)。6 件。
- **C: 実装・実測でしか決まらない** (何が分かれば決まるかと合格基準つき)。14 件。

致命的な指摘はありません。ただし次の 2 点は重要です。

1. **v0.5 の再構成で v0.3 の仕様が複数脱落しています (A11)。** Config スキーマ、フォーカス移動、ポインタキャプチャ、フォント代替、GPU 状態などです。v0.3 には 1 件以上あり、v0.7 には 0 件であることを grep で確認しました。
2. **公開情報の確認で、転送路 (b)(c) と F4/F7 の前提が崩れました (A1)。** 一括コピー関数がなく、配列は毎回コピーされます。

## 1. 今回確認した事実 (一次情報)

| # | 事実 | 出典 | SPEC への影響 |
|---|---|---|---|
| 1 | `@WasmExport`/`@WasmImport` は数値型と数値配列のみ。`Array[Byte]` は `(ref (array (mut i8)))` に対応し、**「配列は常に境界でコピーされ、参照渡しされない」** | scala-js の `WasmExport.scala` / `WasmImport.scala` | F4 (出力バッファ再利用) は成立しない。A1 |
| 2 | wasmtime C API `arrayref.h`: `len` / `get` / `set` (いずれも要素 1 個) / `new` (全要素を同じ値で初期化) / `type`。**一括コピー関数なし** | docs.wasmtime.dev/c-api/arrayref_8h.html | (b) は 1 要素ずつの取得になる。F7 の「64KiB ≤0.1ms」は非現実的。A1 |
| 3 | C API `config.h` (56 関数) に `gc_support` / `wasm_gc` / `wasm_exceptions` / `function_references` / `tail_call` / `epoch_interruption` / `consume_fuel` / `max_wasm_stack` / `target` / `cranelift_flag` はある。**GC の collector 選択と GC ヒープサイズの設定は見当たらない** | docs.wasmtime.dev/c-api/config_8h.html | collector を Scala Native 側から固定できない。A16 |
| 4 | Collector: DeferredReferenceCounting は**循環ゴミを回収できない** (store 破棄まで漏れる)。`Auto` は「現状は常に copying」とあるが、`Copying` は「未完成で未動作」とも書かれ、記述が矛盾している | docs.wasmtime.dev/api/wasmtime/enum.Collector.html | 循環リークは実測 (C3) で確定。机上では対策 (A16) まで |
| 5 | Airstream `Transaction.scala` が `com.raquo.ew.{JsArray, JsMap}`、`js.UndefOr`、`js.undefined` を直接使用 (前回確認)。`ew` が JS ファサードである点は未確認だが確度は高い | raquo/Airstream | A9 |

## 2. 反復の経緯

- **周1**: v0.7 本文と V1〜V8 を通読し、新規指摘と事実確認を実施。
- **周2**: 周1 の改訂案を自分で再検査。次を発見。
  - F4 の `getOutputLen` は、配列が毎回コピーされるので意味がない。
  - wasm 側に保持型ツリーがないと、snapshot が作れない。
  - staging 溢れ時の snapshot 要求が無限ループしうる。
  - consumed の返却タイミングが「キュー処理」と矛盾している。
- **周3**: 残りを A/B/C に分類し、C は「何が分かれば決まるか」まで落とした。

---

## 3. A: 机上で確定できる指摘 (決定案つき)

### 【高】

**A1. §5.2 / §11 / §17 — 転送路の確定と F4・F7 の撤回**
- 問題点: 事実 1・2 のとおり、(b) は 1 要素ずつ `wasmtime_arrayref_get` を呼ぶしかなく、配列は export のたびに新規確保される (F4 の再利用は不可)。(c)「`takeByte(i)` で 1 バイトずつ」は、wasm 呼び出しを 1 バイトごとに伴うため、(b) に常に劣る。`Array[Byte]` の要素取得は packed 要素の符号拡張も未確認で扱いにくい。
- 決定案
  1. **(a) を既定とする。** `emit_patch` を 1 パッチ 1 呼び出しにする (A2)。
  2. **(c) は削除する。**
  3. (b) は `Array[Long]` 版だけを I1 の比較対象に残す。(a) の実測が (b) の 2 倍以上悪い場合のみ昇格。
  4. F4 (`getOutputLen`・出力バッファ再利用) は撤回する。
  5. F7 の「(b) 64KiB ≤0.1ms」は「`Array[Long]` 8192 要素の取得 ≤0.3ms」に置き換える (暫定値、C2 で確定)。
  6. §5.2 の「ワイヤフォーマット (magic "SLFG" + varint + 8B アライン)」は (b) 専用に格下げし、正本は A2 の op 表とする。
- host→wasm の配列生成 (N1 関連の「未決」) は机上で決着する。**`wasmtime_array_ref_pre_new` + `wasmtime_arrayref_new` + 要素ごとの `set` で技術的には可能だが、一括手段がないので採用しない。host→wasm はスカラー引数のみ**とする (A2)。

**A2. §5.1 / §17 — ABI シグネチャの確定表 (V1・V2・V3・V4・V6 を吸収)**
- 問題点: signature と bit 割り当てが未定義のままでは、I0a の実装者が決めてしまう。
- 決定案 (v0.8 の §17 を正本とし、§5 は参照にする):

**export (host→wasm、すべて数値)**

| 名前 | 引数 | 戻り | 備考 |
|---|---|---|---|
| `solfege_abi_version` | () | i32 | `major<<16 \| minor`。major 一致必須、host.minor ≥ wasm.minor |
| `solfege_set_config` | (key i32, value i64) | i32 | init 前のみ。key: `INSTANCE_GEN`、`SURFACE_W/H`、`SCALE_F32BITS`、`SEED`、各上限 |
| `solfege_init` | () | i32 | 0=OK |
| `solfege_shutdown` | () | — | |
| `solfege_begin_frame` | (dt_us i64, flags i32) | i32 | flags bit0=full snapshot 要求 |
| `solfege_event` | (kind i32, target i64, a i64, b i64) | i32 | bit0=consumed。座標は f32×2 を `a` に格納 (x bits \| y<<32) |
| `solfege_state_begin` | (topic i32, version i32, total_len i32) | i32 | 可変長 payload の開始 (V1) |
| `solfege_state_chunk` | (a,b,c,d i64) | i32 | 32B/呼び出し (リトルエンディアン、最後は 0 埋め) |
| `solfege_state_commit` | () | i32 | 古い version は破棄。end_frame までに commit されなければ破棄 |
| `solfege_push_state` | (topic i32, version i32, a,b,c i64) | i32 | ≤24B のショートカット (begin+chunk+commit 相当) |
| `solfege_end_frame` | () | i32 | bit0=wantsNextFrame、bit1=snapshotComplete |

**import (wasm→host、モジュール名 `solfege`)**

| 名前 | 引数 | 戻り | 備考 |
|---|---|---|---|
| `emit_patch` | (op i32, id i64, a i64, b i64) | — | |
| `emit_event` | (kind i32, id i64, a i64, b i64) | — | host はキューに積むだけ (Delivering で配信) |
| `subscribe_state` | (topic i32) | i32 | 購読ビットマスク (topic < 32) |
| `now_ms` / `rng` | () | i64 | |
| `log_i64` | (v i64) | — | デバッグビルド限定 |

**op コード (i32) = `class<<24 | code`** (V6 の予約表)

| class | 内容 |
|---|---|
| `0x01` 構造 | `ADD(id=新, a=親Id, b=index<<8\|nodeKind)`、`REMOVE(id)`、`MOVE(id, a=新親, b=index)` |
| `0x02` プロパティ | `SET_PROP(id, a=state<<16\|propId, b=値bits)`。state は normal/hover/active/focus/disabled。値は f32/u32 色/enum/i64 |
| `0x03` 文字列 | `STR_BEGIN(id, a=propId, b=byteLen)`、`STR_CHUNK(a0,a1,a2 の 3 スロットすべてが payload=24B)` |
| `0x04` host 所有物 | `SET_SCROLL`、`SET_FOCUS`、`CAPTURE`、`SET_TRANSITION`、`SUBSCRIBE_LAYOUT` (A5) |
| `0x7F` 制御 | `SNAPSHOT_BEGIN/END` |
| `0x80` 以上 | 無視可能な拡張 (未知でもエラーにしない)。それ以外の未知 op はエラー |

- `emit_event` の `kind`: `0x0000–0x0FFF` はフレームワーク予約、`0x1000` 以上はアプリ定義。host は Config で登録した allowlist のみ受理し、1 フレームの上限は 256 (V3、A10)。
- 入力 `Event` の種別 (V4 含む): `POINTER_DOWN/UP/MOVE/ENTER/LEAVE`、`WHEEL`、`KEY_DOWN/UP` (repeat フラグ)、`CHAR` (予約)、`FOCUS/BLUR`、`ACTION`、`SCROLL` (絶対値、f32 x/y に改名)、`LAYOUT`、`RESIZE`、`APP_FOCUS`、`QUEUE_OVERFLOW`。`CLICK` は host が down/up から合成する。

**A3. §5.3 / §8 / §16 — 入力の同期モデル (consumed のタイミングが矛盾)**
- 問題点: §5.3 は「events (キューから消費)」としながら、ゲームは自分のロジックの前に「UI が消費したか」を知る必要があります。キューで後から処理すると、ゲームが先に入力を使ってしまいます。
- 決定案
  1. **InFrame 中の入力は同期処理し、`solfege_event` の consumed を即座に返す** (`Solfege.handleInput(ev): Result[SolfegeError, Boolean]`)。
  2. キュー (上限 1024、F1) は、InFrame 外 (OS コールバック等) に届いた入力だけに使う。beginFrame で順に処理し、consumed は「不明扱い」とする (結果は `takeConsumed()` で取得可能)。
  3. 公開 API の `Solfege.injectEvent` は「生入力」を受けて host がヒットテスト・フォーカス判定する形にし、ゲームが解決済みの `Event` を渡す形にはしない。

**A4. §6 / §12 — idle スキップと時間駆動の矛盾**
- 問題点: 「idle フレームは wasm 呼び出しをスキップ」と、Ticker など時間駆動のリアクティブ処理が両立しません。`begin_frame` に `dt` 引数もありません。
- 決定案: `solfege_end_frame` の戻り bit0 `wantsNextFrame` (時間駆動の保留あり) を定義し、host は **「入力なし・state push なし・transition なし・wantsNextFrame=0」のときだけ** begin/end をスキップします。`solfege_begin_frame(dt_us, flags)` で時刻を渡します。`Solfege.endFrame()` は `FrameInfo(needsNextFrame)` を返し、オンデマンド描画のゲームが眠れるようにします。

**A5. §4 / §8 / §16 — host が持つべき対話状態の欠落 (フォーカス・キャプチャ・オーバーレイ)**
- 問題点: スクロールは host 所有と決めましたが、同種の状態が未定義です。
  - フォーカス: v0.3 の §17.8 (方向キーで中心間距離最小へ移動、focus ring は host 標準) が脱落しています。wasm から `focus()` する経路もありません。
  - ポインタキャプチャ: スライダーなど、矩形外へドラッグしても move を受ける仕組みがありません。
  - オーバーレイ: ポップアップ、ツールチップ、モーダルの描画順と入力遮断がありません。
- 決定案
  - `SET_FOCUS(id)`、`focusable` プロパティ、Tab 順=ツリー順、方向移動は v0.3 の §17.8 を復元して host が行う。
  - `CAPTURE(id, on)` を追加し、pointer up/cancel で自動解除。
  - ルートに固定 3 レイヤー (Base / Popup / Tooltip) を持たせ、Popup に `modal` フラグを許して、下のレイヤーへの入力を遮断。`pointerEvents: none|auto` と `disabled` も追加。
  - `SUBSCRIBE_LAYOUT(id, on)` を追加し、`Event.Layout` は購読したノードにだけ送る。

**A6. §5.2 / §15.3 — wasm 側の保持型ツリーと snapshot の保証**
- 問題点: 細粒度バインディングはパッチを直接出しますが、全量 snapshot (復旧時・溢れ時) の生成元がありません。staging が上限を超えたときの手順が未定義で、snapshot 自体が上限を超えると無限ループします。
- 決定案
  - wasm は**保持型ツリー (ノード表)** を持ち、バインディングは表とパッチの両方を更新。snapshot は表の走査で生成する。
  - staging が上限超過なら、そのフレームを破棄して次の `begin_frame` に full 要求を立てる。
  - snapshot 自体が上限を超えたら `BridgeOverflow` (致命、Faulted 扱い) とし、再要求しない。

**A7. §4 / §15.3 — Id のビットレイアウトと復旧時の再結合 (V2・V7)**
- 決定案
  - Id (i64) = `instance_gen(16) | slot_gen(16) | index(32)`。`instance_gen` は host が `set_config(INSTANCE_GEN)` で init 前に渡す (V2 の解)。host は他世代の Id を拒否する。
  - host が持つ Id キー状態 (スクロール、フォーカス、hover など) は、`key` プロパティ (ユーザー指定文字列の 64bit ハッシュ) を持つノードに限り、**full snapshot 適用時に key 一致で再結合**する (V7 の解)。key のないノードの状態は破棄。

**A8. §15.3 — trap 復旧の数値とフォールバック表示**
- 問題点: 「上限+バックオフ」「フォールバック表示」の中身が未定義です。
- 決定案
  - 再起動は 60 秒の窓で最大 3 回、待ち 0 / 1 / 5 秒 (壁時計)。超えたら恒久フォールバック。init での trap も回数に数える。
  - フォールバック表示は host 内蔵の静的 Scene (ASCII のみの内蔵フォントで「UI unavailable (code N)」)。wasm に依存しない。
  - `onUiFault(SolfegeError, restartsLeft)` をゲームへ通知し、UI 不在中の入力は全てゲームへ素通しする (consumed=false)。
  - 復旧後の初回フレームは「full snapshot + 全 topic 再 push + 購読再確立」。

**A9. §3 / §11 / §18 — リアクティブ層は自前コアを本線にする (I0b を待たない)**
- 問題点: Airstream の中核が JS ファサード (`ew` の `JsArray`/`JsMap`) と `js.UndefOr` に依存しており (事実 5)、bare WasmModule は JS interop を全て無効にするので (公式)、リンクはほぼ確実に失敗します。I0b の結果を待って自前コアに切り替えると、設計 (§16 の細粒度バインディング、Owner モデル) が後付けになります。
- 決定案
  - **設計の本線を自前コアに変更し、I0b は「予測の確認」に格下げ**する。
  - 自前コアは Airstream 互換 API の最小サブセット (Var / Signal / EventStream / Observer / Owner / split)。Airstream の設計 (トランザクション順、トポロジカル伝播) は MIT 帰属のうえで参照・部分移植してよい。fork 全体は §20.4 のとおり不採用のまま。
  - V8 (「ew 参照のみなら部分対応」) は §20.4 と矛盾するので**却下**。I0b は二値 (リンク可否) で、失敗箇所の一覧は記録のみ。

**A10. §9 — パッチ検証の不変条件と既定上限**
- 決定案 (違反は §15.3 の Faulted と同等):
  - 不変条件: Id 一意、世代一致、親が存在し自己や子孫でない (循環禁止)、index ∈ [0, 子数]、`REMOVE` は子孫ごと、Add 前の Set* 禁止、propId は既知で型と範囲が正しい、浮動小数は有限かつ |v| ≤ 1e6 (NaN/Inf は Yoga に渡さない)、文字列は正当な UTF-8 (不正は置換せず拒否)。
  - 既定上限 (Config で変更可): ノード 10,000、深さ 64、1 フレームのパッチ 20,000、host コールバック呼び出し 50,000、`emit_event` 256、文字列 4KiB、状態 payload 4KiB。

**A11. 全体 — v0.3 から v0.7 の再構成で脱落した仕様の復元**
v0.3 には存在し、v0.7 に存在しないことを grep で確認しました。

| 脱落した仕様 | v0.3 の位置 | 復元先案 |
|---|---|---|
| Config スキーマ (`memoryLimitMiB`、`fuelPerFrame`、`epochIntervalMs`、`atlasBudgetBytes`、`fonts`、`surfaceSize`、`locale`) | §17.10 | §17 に `set_config` の key 表として |
| `SolfegeError` の列挙 (§15.2 は「8種」とだけ記載) | §17.9 | §15.2 に列挙 |
| フォーカス方向移動、focus ring | §17.8 | A5 |
| ポインタキャプチャ、wheel 正規化 (行/ピクセル差の吸収) | §17.7 | §8 |
| フォントのフォールバック列 (main → 指定列 → .notdef)、シェーピングキャッシュキー、SDF パラメータ、禁則の最小セット、ellipsis の方式 | §17.5 | §7 |
| GPU 状態 (premultiplied alpha、depth 無効、scissor、2 パイプライン) | §17.6 | §6 |
| bench ハーネス (`clock_gettime` MONOTONIC、p50/p99、フェーズ分離、固定シーン) | §17.11 | §12 |
| fuel 上限の校正 (最大シーンの 1.5 倍) | §17.13 | §5.4 |
| 状態同期のセマンティクス (topic ごとに最新 version のみ保持、古い版は破棄) | §4 | A2 の `state_commit` に取り込む |
| v2 への拡張ポイント | §17.15 | 付録 |

**A12. 文書の不整合の掃除**
- §10 と §18 に「runtime-only/動的リンクを検討」が残っており、N6 の確定 (フルビルド) と矛盾しています。削除してください。
- §17 の見出し「v0.5」、§21「次回Claude精査 (v0.5対象)」は古いです。§21 は「v0.8 への未決一覧 (B と C)」に置き換えてください。
- §5.1 と §17 に signature が二重に書かれています。正本を §17 に一本化してください。
- §5.2 / §17 のワイヤフォーマット (magic "SLFG" など) が (a) 路の既定と整合しません (A1)。
- `now_ms` / `rng` の戻り値が過去版と異なります (f64→i64)。意味 (ms 精度、乱数は seed からの決定列) を一行で定義してください。

### 【中】

**A13. §5.4 — epoch/fuel の運用規約**
- 決定案
  - deadline は `begin_frame` の前に設定し、イベント処理・state push・`end_frame` の合計に適用する。
  - **instantiate の前に init 用の deadline を設定する。** Scala.js の出力に start 関数があれば、インスタンス化時点で初期化が走る (C4 で確認)。
  - host コールバックの所要時間も deadline に算入され、wasm 側の trap の原因になる。コールバックは O(1) に保つ。
  - fuel は本番 off、テスト on。

**A14. §11 — 予算表の復元**
- 暫定値 (C13 で確定): idle 0ms、hover ≤0.2ms、HUD 100 ノード更新 ≤0.8ms (内訳: wasm 0.2 / パッチ適用 0.1 / レイアウト 0.2 / Scene 0.2 / アップロード+描画 0.1)、transition 中 ≤0.3ms (host のみ)。p99 で評価。

**A15. §15.1 / §17 — host コールバックの hot path**
- 方針: `wasmtime_func_new_unchecked` / `wasmtime_func_call_unchecked` 系 (存在すれば) を最初から使う実装にする。存在と効果は C1 で確認。

**A16. §5.4 / §15.3 — GC の循環リーク対策 (collector は C API から選べない)**
- 事実 3・4 のとおり collector を固定できず、DRC なら循環が漏れます。机上で決められる対策は次のとおりです。
  1. 自前コアは dispose 時に相互参照を明示的に切る (循環を作らない設計規約)。
  2. 計画的なインスタンス再生成 `Solfege.recycleUi()` (画面遷移時など。状態は topic から復元)。
  3. soak で漏れが見えた場合は、2 を必須化する。

**A17. §9 / §10 — `.cwasm` の SHA-256 の意味**
- exe 埋め込みの `.cwasm` を埋め込み済みハッシュで検証しても、攻撃者が exe を改変できるならハッシュも改変できます。検証の対象は**外部ファイルのキャッシュと将来の外部モジュールだけ**とし、埋め込み分の保護は OS のコード署名に任せる、と書き分けてください。

**A18. §11 — GPU なし CI の戦略**
- 決定案: golden 画像の正本は Linux のソフトウェア GL (Mesa llvmpipe など)。Windows/macOS は閾値つきスモークのみ。ロジックテストは sokol の dummy backend (`SOKOL_DUMMY_BACKEND`)。Linux の v1 バックエンドは GL に固定 (Vulkan は experimental のため v1 対象外)。

**A19. §6 / §17 — SET_PROP の状態セレクタと transition**
- 決定案: hover/active/focus/disabled は SET_PROP の state ビットで表し、host が wasm 往復なしで適用 (§6 の方針どおり)。`SET_TRANSITION(id, a=propId, b=duration_ms<<8|easing)`。

**A20. §8 — 文字入力**
- v1 に TextField を含めない場合でも、`CHAR(codepoint)` イベントは予約しておく (IME なしの直接入力を v1.1 で足せる)。

---

## 4. B: 人間(プロデューサー)判断が要る項目 (推奨つき)

| # | 判断事項 | 推奨 | 理由 |
|---|---|---|---|
| B1 | macOS の署名・公証配布を v1 に含めるか (N7) | 含める。ただし I0a とは別ゲート (I0c) にする | .cwasm の実行にも実行可能メモリの権限が要る可能性が高く、Apple 開発者アカウントが要る |
| B2 | Linux arm64 / Windows arm64 を v1 の対象外と明記するか | 明記する | Scala Native が Windows aarch64 非対応。Steam Deck は x86_64 |
| B3 | v1 に TextField を含めるか | 含めない (A20 で `CHAR` を予約) | IME 非対応のため範囲が不明確になる |
| B4 | リアクティブ層を Airstream 本線から自前コア本線へ切り替えるか (A9) | 切り替える | 事実 5 と公式ドキュメントの JS interop 無効化 |
| B5 | 外部 UI モジュール (MOD) を v1 で許すか | 許さない | 脅威モデル (§9) の受け入れ条件を絞れる。署名は v2 |
| B6 | ポップアップ/モーダル/ツールチップ (固定 3 レイヤー) を v1 に含めるか (A5) | 含める | ゲーム UI で必須。後から足すと IR が壊れる |

---

## 5. C: 実装・実測でしか決まらない項目

| # | 判断に必要な観測 | 決まるもの | 合格基準 (暫定) |
|---|---|---|---|
| C1 | `emit_patch` 1 回の費用 (引数 3/4/8 個の i64、unchecked 系の有無) | (a) の 1 呼び出しあたりの i64 数、既定採用の可否 | 1000 パッチ ≤0.15ms |
| C2 | `wasmtime_arrayref_get` 1 要素の費用、`Array[Long]` vs `Array[Byte]` (packed 要素の符号拡張も確認) | (b) を (a) の代替にするか | 8192 要素 ≤0.3ms |
| C3 | 既定 collector が何か、GC ヒープに `ResourceLimiter` が効くか、循環ゴミのリーク量、GC 実行速度 | `memoryLimitMiB` の意味、A16-2 (再生成) を必須化するか | 100 万フレーム soak で GC ヒープ増分 ±5% |
| C4 | bare モジュールの start 関数の有無、Scala 例外が wasmtime からどう見えるか、実 import/export の一覧 (想定外 import なし)、Hello の wasm サイズ、Scala 3.9 + Scala.js 1.23 + sbt 2 のビルド成立 | A13 の init deadline、エラー処理方式、ビルド設定 | import は `solfege` モジュール分のみ |
| C5 | Airstream のリンク (予測: 失敗。確認のみ) | A9 の前提の確認 | — |
| C6 | 自前コアの伝播性能 (HUD 100 ノード/フレーム) | wasm 側が 0.2ms に収まるか | 0.2ms |
| C7 | `.cwasm` の deserialize 時間、CPU ベースライン (`target_set` / `cranelift_flag`) で他機に読めるか、不一致時の JIT フォールバック時間 | 配布方式 | deserialize ≤20ms |
| C8 | macOS の公証済みバイナリで必要な entitlement (`allow-jit` / `allow-unsigned-executable-memory`) | B1 の実現可否 | 公証済みで起動・実行 |
| C9 | sokol: `sg_update_image` の 1 画像 1 フレーム 1 回制約下でのアトラス更新設計、scissor の切り替え可否、GL / Metal / D3D11 の差 | §6 / §7 の描画詳細 | I2 のスモーク |
| C10 | CJK 小サイズの品質 (24px 境界のビットマップ/SDF 切替の妥当性) | §7 のハイブリッド境界値 | I3 の golden |
| C11 | Yoga の measure コールバック (Scala Native の `CFuncPtr`)、C++ のリンク | `solfege-layout` の FFI 設計 | I5 |
| C12 | Scala Native + Boehm と epoch の C スレッドの共存、wasmtime 静的 lib のリンク (Windows のシステムライブラリ) | ビルド設定 | I0a |
| C13 | フレーム予算 p99 (4 シナリオ) | A14 の確定値 | I6 |
| C14 | Delivering 相のコールバック規約 (内部の `Solfege.*` 呼び出しをキューに積むだけ) が実ゲームで窮屈でないか | API の再検討 | I6 |

---

## 6. 内部精査 V1〜V8 の採否

| 指摘 | 採否 | 反映先 |
|---|---|---|
| V1 push_state の可変長 | 採用 | A2 (`state_begin` / `state_chunk` / `state_commit`) |
| V2 世代を wasm へ渡す経路 | 採用 | A2 / A7 (`set_config(INSTANCE_GEN)`) |
| V3 emit_event の型 | 採用 | A2 (kind 空間、allowlist、1 フレーム 256 件) |
| V4 QUEUE_OVERFLOW の未登録 | 採用 | A2 (Event 種別に追加) |
| V5 実装プロンプトの乖離 | 済 | — |
| V6 文字列チャンクの opcode 予約 | 採用 | A2 (class 0x03) |
| V7 安定キーの再結合 | 採用 | A7 |
| V8 I0b 失敗時の切替基準 | **却下** | §20.4 (fork 不採用) と矛盾。A9 のとおり二値 |

## 7. v0.8 への反映順

1. A1 → A2 → A3 → A4 → A5 → A6 → A7 → A8 → A9 → A10 (ABI と状態の確定。これを I0a の前に)
2. A11 → A12 (脱落した仕様の復元、文書の掃除)
3. A13〜A20 (運用規約)
4. B1〜B6 は人間の判断後に本文へ
5. C1〜C14 は `docs/increments/` に実測値を記録する計画へ

## 8. 総評

机上で確定できる項目 (A) を v0.8 に反映すれば、残るのは実測が必要な項目 (C) と、人間の判断が要る項目 (B) だけになります。特に A1・A2・A6 は、実装者の判断に任せると後からプロトコルが変わるため、I0a の前に確定することを勧めます。
