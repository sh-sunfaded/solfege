# Solfege 仕様書 (SPEC)

版: v0.4 (2026-12-13)

改訂履歴:
- v0.1 (2026-12-12): 設計書を仕様書化して初版を配置
- v0.2 (2026-12-13): §17 追加 (ABI をバイト/シグネチャ単位まで具体化)
- v0.3 (2026-12-13): §18 (依存ライブラリの版ピン留め) と §19 (実装構造) を追加
- v0.4 (2026-12-13): Claude精査 (受領文書: `docs/review/2026-12-13-claude-review-response.md`) を反映 (§20)。§4・§5・§17 の線形メモリ前提ABIは暫定に格下げし I0a/I0b の実証後に確定する。v1ターゲットを3環境に削減、スクロールコンテナをv1スコープに追加など

**v0.4 の注意**: §4・§5・§17 に残っている「wasm線形メモリ上のリングバッファへ構造体直接書き込み」という前提は、Claude精査で「Scala.js 1.23 の bare WasmModule は WasmGC ヒープで線形メモリをABIに使えず、@WasmExport は数値型と数値配列のみ」と指摘され、根本から見直し中 (§20)。現時点では §20 の改訂案が方針で、I0a/I0b で検証してから §17 を書き直す。

## 1. 目的・スコープ

- **目的**: Scala Native製ゲームに、WebViewを使わず、単一言語Scala 3で書ける高性能UIフレームワークを提供する
- **スコープ**: UI計算層 (Scala.js/wasm) + ネイティブ描画層 (Scala Native/sokol) のブリッジ構成、IR契約、レイアウト/テキスト/入力、単一バイナリ配布
- **v1に入れるもの**: 単一サーフェスのUI、ボタン等の基本ウィジェット、スクロールコンテナ (host側プリミティブ、慣性スクロール付き)、ホスト側トランジション (Style.transition と hover/active/focus 差分)、Config.scaleFactor フィールド (v1では1.0固定)
- **非スコープ (v1)**: Web版UI、HTML/CSS完全対応、エディタ並みの高度なテキスト編集、IME、縦書き、マルチウィンドウ、DPR>1の実ピクセル対応 (v1.1以降。IR座標はf32論理ピクセルで設計し scaleFactor で吸収)、専用DSL、MOD署名読み込み (v2)

## 2. リファレンスリポジトリ解析 (設計の根拠)

| リファレンス | 得た知見 | Solfegeへの取り入れ |
|---|---|---|
| GPUI (zed-industries/gpui, Apache-2.0) | 3フェーズ描画 (Prepaint→Paint→Present)、Sceneバッチング、dirty invalidation | 3フェーズ構造を採用。レイアウトはTaffyではなくYoga (C APIでFFIしやすい) |
| Blitz / dioxus-native | blitz-dom → blitz-paint (anyrender Scene) → プラットフォームレンダラのクレート分割 | モジュール分割の規範: dom相当=IR層、paint相当=Scene構築層 |
| React Native 新アーキテクチャ | JSI同期呼び出し、Shadow Tree + Yoga、Fabric同期マウント | 計算層を別ランタイムに載せて同期で叩く構造の規範 |
| sokol (floooh/sokol) | 単一ヘッダ、リソースハンドル制、pass/pipeline構造 | 描画バックエンド。UIはゲームの既存レンダーパスにサブミット (sokol_appは使わない) |
| wasmtime | Engine/Store/Linker、host function、StoreLimiter、epoch interruption、fuel | wasmホストの実装基盤 (C APIをScala NativeからFFI) |
| Scala.js 1.23 wasm | bare WasmModule は WasmGC+exnref で Wasm 3.0 ホスト必須。線形メモリABIは不可 (§20) | UI計算層の出力形式。wasmtimeはWasm 3.0対応 |

## 3. 全体アーキテクチャ

構造 (設計キャンバス §3 の mermaid図が正本): game → host (Scala Native) → wasm (Scala.js UI) → IR → host → Yoga → Scene → テキスト → sokol_gfx

モジュール (sbt crossProject):

| モジュール | プラットフォーム | 役割 |
|---|---|---|
| `solfege-ir` | JS/Native/JVM共通 | IRスキーマ (sealed ADT)、差分エンコーダ/デコーダ、バージョン管理 |
| `solfege-ui` | Scala.js (wasm出力) | UI計算層。Airstream本線だが bare WasmModule でリンクしない公算あり。リンク失敗時は自前の軽量リアクティブコア (Signal/Var/Observer/split、数百行) が本線候補 (§20.4)。Zag.js案は削除 |
| `solfege-host` | Scala Native | wasmtime埋め込み、ブリッジ、入力ルーティング、フレーム調停 |
| `solfege-layout` | Scala Native | Yoga C API FFIラッパ |
| `solfege-text` | Scala Native | HarfBuzz/FreeType FFI、SDFアトラス、キャッシュ |
| `solfege-gfx` | Scala Native | sokol_gfx FFI、Scene→sokol描画、シェーダはsokol-shdc事前コンパイル |
| `examples/` | Scala Native | I0a〜I6 のPoC兼サンプル |

## 4. IR設計 (契約の核心)

```scala
// solfege-ir:単一の契約定義。JS側もNative側もこれだけを見る
sealed trait Node derives Codec
object Node:
  case class Box(children: List[Node], style: Style, id: Id) extends Node
  case class Text(content: String, style: TextStyle, id: Id) extends Node
  case class Image(atlas: AtlasRef, rect: Rect, id: Id) extends Node

sealed trait Event derives Codec   // wasm→host の同期イベント
object Event:
  case class Click(id: Id, pos: Point) extends Event
  case class Key(key: KeyCode, mods: Mods) extends Event
  case class Scroll(id: Id, dx: Double, dy: Double) extends Event  // v0.4追加
  case class Layout(id: Id, rect: Rect) extends Event             // 仮想リスト/ツールチップ用に予約

sealed trait Patch derives Codec  // wasm→host のフレーム差分 (Add/Remove/SetStyle/SetText/Move)
```

- **差分プロトコル (v0.4改訂、§20.3参照)**: 毎フレーム wasm側が Patch 列を生成し host が受け取る。転送路は「数値のみABI」の候補 (a) パッチごとの数値呼び出し (b) Array[Byte] にエンコードして返す (c) pull型 の3案から I0/I1 で選定。文字列は数値化して運ぶ。パッチのドロップは禁止 (Addを落とすと後続のSetStyleが壊れる) → バッファ溢れ時は全量スナップショットで再同期
- **バージョニング**: バッチ単位でフレーム番号 + full/delta フラグを付与。Id は generation 番号付き。IRスキーマのバージョンは先頭数バイトで検査
- 利点: sealed ADT なので契約違反はコンパイル時に潰れる

## 5. ブリッジプロトコル (v0.4改訂、§20.3参照)

- wasmのexportは **数値型のみ** (@WasmExportの制約): `solfege_init()`, `solfege_shutdown()`, `solfege_begin_frame()`, `solfege_end_frame()`, `solfege_event(...)` (consumedビットを返す)、パッチ取得系
- importはcapability最小: `solfege_emit_event(...)` と `solfege_subscribe_state(topic: u32)` (topicは文字列でなくu32 enum) + 決定性注入の `now_ms()` / `rng()`
- **reentrancy禁止**: hostコールバック中のwasm再入はキューに積む。状態機械 Idle→InFrame→Delivering で検出し、違反時は SolfegeError を返す
- Config は init 時の数値引数または `setConfig(key: u32, value: i64)` で渡す
- リソース制限: StoreLimiter (メモリ既定32MiB)、epoch interruption (時間、既定4ms/フレーム)、fuel (命令数、既定1e8)。fuelはフレーム時間の保護にならないことに注意 (epochが担う。hostコールバックは両方を迂回するのでreentrancy禁止で担保)

## 6. レンダリングパイプライン (GPUI 3フェーズ)

1. **Layout**: 差分適用済みツリーをYogaへ。差分が無いノードは再計算しない
2. **Paint**: Scene (四角/角丸/テキストグリフ/画像) をバッチ構築。同一テクスチャ+同一シェーダの連続ノードを1ドローコールにまとめる
3. **Present**: Sceneをsokol_gfxのパス内にサブミット。ゲームのレンダーパス内に統合
- クリップ: overflow=hidden は scissor 矩形、入れ子は矩形交差で畳み込む。角丸クリップはv2
- 無効化: ノード単位dirtyフラグ。**idleフレーム (入力も状態変化も無い) はwasm呼び出しを丸ごとスキップ** (§11)
- **ホスト側アニメーション (v0.4追加)**: Style.transition(duration, easing) と hover/active/focus のスタイル差分は host が wasm 往復なしで適用する (ホスト側の離散化によるガタつきを防ぐ)
- フレーム調停: ゲーム側が `Solfege.beginFrame()` / `Solfege.endFrame()` を呼ぶ

## 7. テキストパイプライン

- シェーピング: HarfBuzz C API (hb_buffer/hb_shape)。行折り返しは自前 (CJKは文字単位、欧文は単語単位。UAX#14完全準拠やICUは重いのでv2)
- ラスタライズ: FreeType (FTLビルド)。**ハイブリッド方式 (v0.4)**: 24px未満のCJKはSDFだと品質が落ちるためビットマップAA、大きい文字はSDF。I3でゴールデン画像比較
- アトラス: グリフアトラスはLRU、1024px R8ページ、シェーピング結果は文字列ハッシュでキャッシュ
- フォント: OFL系のみ同梱 (Noto Sans JP / M PLUS 1p)。IPA不採用。Noto Sans JP は数MB級なのでサブセット化を検討し、OFLの Reserved Font Name 規約をCIで静的チェック
- 縦書きはv1非対応

## 8. 入力ルーティング

- ヒットテスト: レイアウト済みツリーを逆順に走査 (DPR=1の加算のみで済む構成)
- イベント消費: UIが消費したらゲームへ渡さない。capture→target→bubbling、wasm側でstopPropagation可能
- pointer move 等の洪水イベントは最新1件にcoalesce
- すべての入力源を「アクション層」に正規化してから配信 (v1はキーボード+マウスのみ。IRのイベント型はアクション層経由の設計にしておき、v2でパッドを足す)
- IME/本格テキスト入力はv1非スコープ (最小限の直接テキスト入力のみv1後半で検討)

## 9. セキュリティ

- 脅威モデル: ゲームが読み込むUIモジュール (将来のMOD等) がホストを壊さないこと
- wasm側: capability最小のimportのみ、WASI無効、StoreLimiter/epoch/fuel、線形メモリに閉じ込め
- **host側デコーダの上限 (v0.4追加)**: ノード数/ツリー深さ/文字列長/1フレームのパッチ数に上限を設け、超過はエラー。範囲外Idはエラー。AtlasRef/フォントはhost登録IDのみ (wasmからパス指定は不可)
- デコーダのfuzzテストをI1から実施
- `.cwasm` (事前コンパイル済みモジュール) は信頼境界: exeへ埋め込み時にSHA-256検証し、不一致・デシリアライズ失敗時はJITにフォールバック
- v1は自前UIのみ同梱で署名なし。外部wasm (MOD) はv2で wsc/Ed25519+SHA-256検証

## 10. ビルド・配布・ライセンス・命名

- ビルド: sbt crossProject。`solfege-ui` は Scala.js 1.23 で `moduleKind := WasmModule` (bare)
- **v1ターゲットは3環境 (v0.4改訂)**: Linux x86_64、Windows x86_64、macOS arm64。Scala Native が Windows aarch64 を未サポートのため 6→3 に削減
- wasmtime静的libは数十MBになりうる (配布exeの肥大化) ので、runtime-onlyビルドや動的リンクを検討 (§20.5、§18)
- 配布: ゲームバイナリ + 埋め込みUI wasm (.cwasm優先、SHA-256検証付き) + wasmtime静的リンク = 単一exe
- **ライセンス: LGPL-3.0-only** (周辺プロジェクトと統一。静的リンク時のソース提供義務はSolfege部分にかかることをREADMEに明記)
- 依存は全てpermissive (sokol=zlib、Yoga=MIT、HarfBuzz=Old MIT、FreeType=FTL、wasmtime=Apache-2.0+LLVM例外、Scala.js/Scala Native=Apache-2.0、フォント=OFL)
- 命名: プロジェクト名 Solfege、repo `solfege` (SHA-256 object format)、パッケージ `solfege.*`

## 11. テスト戦略 (アジャイル・リスク順)

| Increment | 部品 | テスト |
|---|---|---|
| I0a | wasmtime上での数値のみScala.js wasm往復 (Hello) | 往復決定性、制限下挙動、クラッシュ耐性、呼び出しコスト実測、wasm-objdumpでexport/import/wasm-featuresを検証 |
| I0b | Airstream 17.2.0 の bare WasmModule リンク試験 | リンク可否の確定。失敗時は自前リアクティブコアへ切替 (§20.4) |
| I1 | 最小IR契約 + 転送路選定 (a)/(b)/(c) | ラウンドトリップ、コンパイル時契約違反デモ、デコーダfuzz開始、各転送路の実測比較 |
| I2 | 最小描画 (sokol四角) | ピクセルスモーク、バックエンドごとのゴールデン画像+許容閾値 |
| I3 | 日本語テキスト1行 | CJKシェーピング既知答案 + ハイブリッド方式のゴールデン比較 |
| I4 | M0 ボタン往復 | 入力→イベント→差分→描画スモーク |
| I5 | M1 Yoga統合 | 回帰テスト一式、冪等性プロパティテスト |
| I6 | M2 実ゲーム接続 | フレームバジェット実測 |

- **パフォーマンス予算 (v0.4改訂)**: 従来の「UI層合計<1ms」単一表は廃止し、4シナリオ (idle / hover / HUD 100ノード / トランジション中) ごとに p99 を計測して予算化する。idleフレームはwasm呼び出しをスキップする設計なのでidle予算はほぼ0
- 決定性: wasm側の時計/乱数は import で注入。決定性テストでは fuel で制御 (epochは非決定なので使わない)
- この他: 障害注入テスト、soakテスト、スキーマ不一致エラー、GPU-less CIレンダーパス、.cwasmターゲット不一致時のフォールバック
- 公開時規約 (coverage≥90%、mutation≥70%、fuzz) はフレームワーク化段階で全面適用

## 12. 机上決定事項 (2026-12-12〜13)

- wasmホスト: wasmtime C API (wasmtime.h) をScala NativeからC FFI (Rust crateは不可。先行事例 [scala-wasm-isolated #9](https://github.com/windymelt/scala-wasm-isolated/issues/9))
- 差分転送スキーマ: v0.4でリングバッファ廃止、§20.3の3案からI0/I1で選定 (旧決定を上書き)
- 署名: v1なし、v2でwsc/Ed25519+SHA-256
- 縦書き/マルチウィンドウ/WebGPU/subpixel/DPR>1/DSL/IME/アクセシビリティ本格対応: すべてv2以降
- GC: GC.none または Boehm 固定 (Immix/Commix のヒープ破損 [#5086](https://github.com/scala-native/scala-native/issues/5086) 等未解決のため)
- **実証待ち**: P13 → I0a/I0b に分割 (§20.2)、P14 フレームバジェット実測 (I6)、P15 転送コスト実測 (I1)

## 13. best-of マップ

GPUI=3フェーズとSceneバッチング、egui=「ライブラリを呼び出す形」のAPI、iced=Elmアーキテクチャ、Slint=DSLとアクセシビリティ、Dioxus=細粒度signalsとhot reload、Tauri=IPC capability、Flutter=ツリー差分、Compose=細粒度リアクティビティ、Unity UI Toolkit=構造/スタイル/バインディング3層分離、Unreal Common UI=入力レイヤー化、Godot=テーマ一元管理、Gameface=バッチングとスタンドアロンプレイヤー、RN Fabric=JSI同期呼び出し。原則: 設計思想は参考にするが依存に入れるのはpermissiveのみ。詳細は設計キャンバス §13。

## 14. 技術調査メモ (2026-12-12〜13)

- Scala.js bare WasmModule は WasmGCヒープで動くため線形メモリABIは不可 (§20)。WasmGC運用リスク: Configで GC/function-references/exnref/tail-call を有効化すること、循環参照の回収コスト、soakテストが必要
- wasmtime C API: Store/Linker/リソース制限あり。StoreLimiter/epoch/fuelはデフォルト無効なので明示設定が必要
- bare module がリンクできない標準APIの例: System.nanoTime、正規表現、超越関数、unseeded RNG (時計/乱数はhost注入IFで代替)
- QuickJS-ng + Scala.js JSバックエンドはABI問題も同時に解決するフォールバックとして保持

## 15. 第一回精査の記録 (2026-12-12)

- wasmはゲームのメインスレッドで同期実行。Storeはスレッドローカル (別スレッド実行はv2)
- epochタイマーは **C側のスレッド** で回す (Boehm GC配下でScalaヒープに触れないようにする)
- trap復旧 (v0.4改訂): Moduleは再利用、Store/Instanceは作り直す。再開は上限+バックオフ付き。復旧後の最初のフレームは全量スナップショットを再送。wasm内のVar等の状態は失われるので、重要な状態は host側topic規約または snapshot()/restore() で担保。ゲーム本体は落とさない
- エラー: 公開APIは全て `Result[SolfegeError, A]` (sealed trait 8種)。C FFI境界にpanicを伝播させない

## 16. 第二回精査の記録 (2026-12-12)

- **fine-grained bindings (v0.4で方針確定、I1より前に確定する不可逆決定)**: ツリー全体のO(N)差分は毎フレームでは無駄なので、Signalの更新が直接 SetStyle/SetText パッチを発行する方式を本線にする。リストは split で差分化
- アトラスVRAM: スプライトアトラスはLRUプール (最終使用フレーム番号で管理、予算既定64MB、超過時は若いものから退避)
- ゴールデン画像テスト (ピクセル差分が閾値以下で合格)、冪等性プロパティテスト (差分適用=全置換)
- 公開API表面: `Solfege.init(config)`, `Solfege.beginFrame()`, `Solfege.endFrame()`, `Solfege.injectEvent(ev)`, `Solfege.pushState(topic, payload)`。sbtプラグイン `sbt-solfege` をv1.0と同時公開

## 17. ABI詳細 (暫定 — §20参照)

**この節は v0.4 時点で暫定。** 線形メモリ上リングバッファ + `solfege_alloc` の設計は Claude精査で不成立の公算を指摘された。確定済みの部分だけ残す:

- export群: `solfege_init` / `solfege_shutdown` / `solfege_begin_frame` / `solfege_end_frame` / `solfege_event` (すべて数値のみ)
- import群: `solfege_emit_event` / `solfege_subscribe_state(u32 topic)` / `now_ms` / `rng`
- フレームシーケンス: begin_frame → events → state push → end_frame → hostが差分適用 → Yoga → Scene → present
- host側デコーダ用ワイヤフォーマット: magic "SLFG" + version u16、レコード = opcode u8 + flags u8 + len u32 + 8Bアラインのペイロード、varint数値、文字列は64B閾値 (wasm→host の文字列はv0.4で数値化方針)
- I0a/I0b の結果を受けて全面書き直し

## 18. 依存ライブラリ (ピン留め、2026-12-13)

| 区分 | 版 | 備考 |
|---|---|---|
| Scala / sbt | 3.9.x LTS / 2.1.x | sbt 2.x と sbt-scala-native・sbt-crossproject の互換は I0a より前に確認 |
| Scala Native | 0.5.13 | GC=boehm/none |
| Scala.js | 1.23.x (1.23.0) | bare WasmModule。wasmでのtestはexperimentalなのでUIロジックの単体テストはJVM/JSで、統合テストはhost経由 |
| UIリアクティブ | Airstream 17.2.0 | **bare WasmModuleでリンクしない公算あり (ew が JsArray/JsMap/js.UndefOr を直接参照)。I0bで確定、失敗時は自前コア (§20.4)** |
| wasmホスト | wasmtime v51.0.0 C API静的lib | 静的libが数十MBになりうるので runtime-onlyビルドを検討 |
| 描画 | sokol @2d763a0 + sokol-shdc、stb_image v2.34 | Vulkanはexperimental扱いなのでGLフォールバックを維持。sg_update_image は1画像1フレーム1回まで |
| レイアウト/テキスト | Yoga v3.0.2、HarfBuzz 15.1.0、FreeType 2.15.0 | |
| フォント | Noto Sans JP + M PLUS 1p (OFL-1.1) | サブセット化検討、Reserved Font Name をCIで静的チェック |

ライセンス一覧は NOTICE に集約。Cヘッダ/静的libは deps/vendor/ へvendoringし full SHA を deps/lock に記録。更新は四半期評価。

## 19. 実装構造 (2026-12-13)

- repoツリー: 6モジュール + examples/bench/docs/deps/prompts + .github/workflows
- build.sbt骨格: crossProject 3プラットフォーム、WasmModule設定、リソース埋め込み
- FFI規約: C関数は @extern object に1ライブラリ1ファイル、Result変換は薄いラッパで
- host初期化シーケンス: Engine → Store+limiter → Module (.cwasm優先、SHA-256検証) → Linker (capability importのみ) → Instance → solfege_init。(v0.3の「allocでリング確保」工程は削除、§20へ)
- ツリー差分アルゴリズム: 安定Id + generationで対応付け、Add/Remove/Set*/Moveを生成、冪等性をプロパティテストで担保
- CI: 3ターゲットビルドmatrix + wasmビルド + I0a〜I6テスト + wasm-objdumpによるABI検証 (export/import/wasm-featuresの差分検出)

## 20. Claude精査 (2026-12-13) の反映

受領文書: `docs/review/2026-12-13-claude-review-response.md` (24件の指摘: 高8/中12/低4)。精査はユーザー自身が claude.ai のチャットで SPEC を貼って実施 (受け渡し文書は `docs/review/2026-12-13-claude-review-request.md` と `docs/review/2026-12-13-claude-chat-prompt.md`)。

### 20.1 結論

1. **§17の線形メモリ前提ABIは不成立の公算が高い**: Scala.js bare WasmModule は WasmGCヒープで線形メモリをABIに使えず、memory export も ptr/len引数も `solfege_alloc` も不可。@WasmExport は数値型と数値配列のみ
2. **Airstream 17.2.0 は bare WasmModule でリンクしない公算が高い** (com.raquo.ew が JsArray/JsMap/js.UndefOr を直接参照)。「_sjs1 は Wasm バックエンドから読める」という話は ESModule+Wasm のJSホスト前提

### 20.2 I0の分割

- **I0a**: 数値のみのHello モジュールを wasmtime C API で往復 (export/import/呼び出しコスト/制限下挙動)
- **I0b**: Airstream 17.2.0 同梱モジュールのリンク試験。失敗なら §20.4 の自前コアへ

### 20.3 ABI改訂案 (I0/I1で選定)

- リングバッファ廃止 → **フレーム単位バッファ** (毎フレーム先頭でreset)
- 転送路候補: (a) パッチごとに `emit_patch(op, i64×N)` の数値呼び出し / (b) wasmがパッチを `Array[Byte]` (GCヒープのi8配列) にエンコードして返し host が wasmtime C API でコピー (anyref/arrayコピー関数はI0aで要検証) / (c) `takeByte(i)` のpull型は最終手段
- 文字列は数値化して運ぶ (UTF-8バイト列の数値化、またはhost登録の文字列テーブル参照)
- パッチのドロップ禁止 → 溢れたら全量スナップショットで再同期
- topic は u32 enum、Config は数値引数または `setConfig(key, value)`、`solfege_event` は consumed ビットを返す
- reentrancy: hostコールバック中の再入禁止、イベントはキューに積む。状態機械 Idle→InFrame→Delivering

### 20.4 リアクティブ層

- 本線: Airstream (I0bで可否確定)
- リンク失敗時: 自前の軽量リアクティブコア (Signal/Var/Observer/split、数百行) を本線候補に格上げ
- 代替: QuickJS-ng + Scala.js JSバックエンド (ABI問題も同時に解ける)
- **Zag.js案は削除**。Airstream をforkしてewを差し替える案は重すぎて不採用

### 20.5 スコープ改訂

- 追加: スクロールコンテナ (host側、慣性あり)、Config.scaleFactor (v1は1.0固定、IRはf32論理ピクセル)、ゲームパッドのアクション層をIRに反映、最小限の直接テキスト入力 (v1後半)
- 削除: Zag.jsオプション、offscreen passオプション
- ターゲット: 6→3 (Linux x64 / Windows x64 / macOS arm64)

### 20.6 24件への対応表

| # | 指摘 | 対応 |
|---|---|---|
| 1 | 線形メモリABI不成立 | 採用 (§20.3。I0a/I0bで検証) |
| 2 | Airstreamリンク不可の公算 | 採用 (§20.2 のI0b、§20.4 の自前コア) |
| 3 | WasmGC運用リスク (Config設定/循環参照/soak) | 採用 (§14、I0aでsoak) |
| 4 | ABIの命名/方向の不整合 (subscribe_state等) | 採用 (§5改訂: u32 topic、consumedビット、setConfig) |
| 5 | reentrancy | 採用 (§5: キュー+状態機械) |
| 6 | trap復旧 | 採用 (§15: Module再利用/全量再送/上限+バックオフ) |
| 7 | ツリー差分O(N)の無駄 | 採用 (§16: fine-grained bindings、I1より前に決定) |
| 8 | DPR=1とRetinaの矛盾 | 採用 (§1: f32論理ピクセル + scaleFactor、v1は1.0固定) |
| 9 | スクロール欠落 | 採用 (§1/§6/§8に追加) |
| 10 | ホスト側離散化のガタつき | 採用 (§6: transition/hover/active/focus差分) |
| 11 | hostデコーダの上限不足 | 採用 (§9) |
| 12 | .cwasm信頼境界 | 採用 (§9: 埋め込み+SHA-256、不一致でJITフォールバック) |
| 13 | sokol制約 (update_image回数/Vulkan成熟度) | 採用 (§18: GLフォールバック維持) |
| 14 | 小さいCJKのSDF品質 | 採用 (§7: ハイブリッド方式、I3で検証) |
| 15 | 予算表の合計超過 | 採用 (§11: 4シナリオ×p99、idleはwasmスキップ) |
| 16 | バージョニング | 採用 (§4: フレーム番号+full/delta、Idにgeneration) |
| 17 | ターゲット6→3 | 採用 (§10) |
| 18 | wasmtime静的lib肥大 | 条件付き採用 (§10/§18: runtime-onlyビルド検討) |
| 19 | sbt 2.x互換・bare moduleのtest | 採用 (§18備考。I0aより前に確認、単体テストはJVM/JS) |
| 20 | Event ADT不足 (Action/focus詳細、coalescing) | 採用 (§4/§8) |
| 21 | テスト不足 (fault injection/fuzz/soak/バックエンド別golden/GPU-less CI) | 採用 (§11) |
| 22 | epochスレッドとBoehm GC | 採用 (§15: C側スレッド) |
| 23 | 版表記の食い違い (v0.1/v0.3) | 採用 (本版で修正: タイトルと版を分離) |
| 24 | フォント肥大とOFL Reserved Font Name | 採用 (§7: サブセット化+CIチェック) |
