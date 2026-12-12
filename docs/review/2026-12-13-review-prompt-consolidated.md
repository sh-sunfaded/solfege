# Solfege SPEC v0.5 外部精査用プロンプト (単一自己完結版) — 2026-12-13

このファイル1つだけをコピーして、そのまま claude.ai のチャット (または任意のLLM) に貼り付ければ精査が完結します。SPEC v0.5 の全文を下部に埋め込み済みです。

## あなたの役割
シニアなソフトウェアアーキテクト兼レビューアとして、Solfege (Scala 3単一言語のネイティブ描画ゲームUIフレームワーク) の仕様書 SPEC v0.5 を精査してください。

## 目的
SPEC v0.5 の論理矛盾・実現不能な設計・抜け漏れ・セキュリティ/性能上のリスクを洗い出し、§21 に掲げた10の論点へ返答したうえで、新規指摘を列挙すること。

## 手順
1. まず下部の SPEC v0.5 全文を最後まで読むこと。
2. §21 の10論点 (Q1〜Q10) にそれぞれ返答すること。
3. 新たな指摘を「番号 / 重要度 (致命・高・中・低) / 箇所 (§番号) / 問題点 / 改訂案」の形式で列挙すること。
4. 最後に総評と、SPEC v0.6 へ反映すべきかの採否表を付けること。

## 評価観点 (必ず見ること)
- wasm境界の実現可能性 (Scala.js 1.23 bare WasmModule / WasmGC の制約、@WasmExport は数値型と数値配列のみ、という前提で §5/§17 が成立するか)
- 転送路 (a)(b)(c) の得失と、route (b) の anyref/array copy が wasmtime C API で実際に取れるか
- 状態機械 (Idle→InFrame→Delivering) と reentrancy 禁止、trap 復旧手順の整合性
- バージョニング二層 (SLFGスキーマversion と per-batch フレーム番号) の混同
- イベントキュー・バッファの上限と溢れ処理
- スクロールオフセットの所有権
- パフォーマンス予算 (§12) と I0a/I0b 合格条件の数値目標の接続
- セキュリティ (デコーダ上限、fuzz、.cwasm の SHA-256 検証、署名)
- 全体の用語・版表記・§参照の一貫性

## 既知の経緯 (重複指摘は「既知」としてよい)
- 第1回精査 (Claude、24件) は対応済みで §20 に記録済み。致命2件 (旧線形メモリABI、Airstreamリンク) は v0.4〜v0.5 で数値のみABIへ再設計済み、旧案は §20.4 の廃案記録へ隔離
- 内部精査 (Vibe、2026-12-13) の指摘 F1〜F10 は docs/review/2026-12-13-vibe-review-v0.5.md に記録済みで v0.6 反映予定 (F1 イベントキュー上限、F2 trap復旧時の状態機械リセット、F3 スクロール所有権、F4 出力バッファ再利用、F5 バージョン二層、F6 バインディング/差分の境界、F7 I0a/I0b数値目標、F8 フォールバック順、F9 リーク対策、F10 全文スイープ)

## 禁止事項
- 設計を独断で変更しないこと (指摘と改訂案のみ)
- 不明点は質問として返すこと
- 出力は日本語で簡潔に

---

## SPEC v0.5 全文 (ここから下が精査対象)

````markdown
# Solfege 仕様書 (SPEC)

版: v0.5 (2026-12-13)

改訂履歴:
- v0.1 (2026-12-12): 設計書を仕様書化して初版を配置
- v0.2 (2026-12-13): ABI をバイト/シグネチャ単位まで具体化 (§17)
- v0.3 (2026-12-13): 依存ライブラリの版ピン留め (§18) と実装構造 (§19) を追加
- v0.4 (2026-12-13): Claude精査の反映を §20 に追記 (線形メモリABIを暫定に格下げ)
- v0.5 (2026-12-13): **再構成**。Claude精査で確定した方針を本文へ折り込み、§5ブリッジと§17 ABIを「数値のみABI」前提で書き直した。旧線形メモリ案・Zag.js案は §20.4 の廃案記録へ隔離。次回精査の論点を §21 に整理

構成の狙い (v0.5): §1〜§4 が契約 (スコープ/根拠/構造/IR)、§5〜§10 が成立させる仕組み (ブリッジ/描画/テキスト/入力/セキュリティ/配布)、§11〜§16 が計測と運用 (テスト/予算/決定/best-of/スレッド・trap/描画詳細)、§17〜§19 が具体物 (ABI/依存/実装構造)、§20〜§21 が精査記録と次の精査

## 1. 目的・スコープ

- **目的**: Scala Native製ゲームに、WebViewを使わず、単一言語Scala 3で書ける高性能UIフレームワークを提供する
- **スコープ**: UI計算層 (Scala.js/wasm) + ネイティブ描画層 (Scala Native/sokol) のブリッジ構成、IR契約、レイアウト/テキスト/入力、単一バイナリ配布
- **v1に入れるもの**: 単一サーフェスのUI、基本ウィジェット、スクロールコンテナ (host側プリミティブ、慣性あり)、ホスト側トランジション (Style.transition と hover/active/focus 差分)、Config.scaleFactor (v1は1.0固定、IR座標はf32論理ピクセル)
- **非スコープ (v1)**: Web版UI、HTML/CSS完全対応、高度なテキスト編集、IME、縦書き、マルチウィンドウ、DPR>1の実ピクセル対応 (v1.1以降)、専用DSL、MOD署名読み込み (v2)

## 2. 設計の根拠 (リファレンス解析)

| リファレンス | 得た知見 | 取り入れ |
|---|---|---|
| GPUI (Apache-2.0) | 3フェーズ描画、Sceneバッチング、dirty invalidation | 3フェーズ構造 (§6)。レイアウトはYoga |
| Blitz / dioxus-native | dom → paint (Scene) → レンダラの分割 | モジュール分割の規範 (§3) |
| React Native 新アーキテクチャ | JSI同期呼び出し、Shadow Tree + Yoga | 別ランタイムへ同期で叩く構造 (§5) |
| sokol (floooh/sokol) | 単一ヘッダ、リソースハンドル、pass/pipeline | 描画バックエンド。ゲームのレンダーパス内にサブミット |
| wasmtime | Engine/Store/Linker、host function、StoreLimiter/epoch/fuel | wasmホスト。C APIをScala NativeからFFI (§15, §18) |
| Scala.js 1.23 wasm | bare WasmModule は WasmGC+exnref、Wasm 3.0ホスト必須。線形メモリABI不可・exportは数値型と数値配列のみ | この制約が §5 と §17 の設計の出発点 (§20.1の指摘) |

## 3. アーキテクチャとモジュール

構造: game → host (Scala Native) → wasm (Scala.js UI) → IR → host → Yoga → Scene → テキスト → sokol_gfx

| モジュール | プラットフォーム | 役割 |
|---|---|---|
| `solfege-ir` | JS/Native/JVM共通 | IRスキーマ (sealed ADT)、差分エンコーダ/デコーダ、バージョン管理 |
| `solfege-ui` | Scala.js (wasm出力) | UI計算層。Airstream本線 (I0bでリンク可否確定)。失敗時は自前リアクティブコア (§20.4)。Zag.jsは廃案 |
| `solfege-host` | Scala Native | wasmtime埋め込み、ブリッジ、入力ルーティング、フレーム調停 |
| `solfege-layout` | Scala Native | Yoga C API FFIラッパ |
| `solfege-text` | Scala Native | HarfBuzz/FreeType FFI、アトラス、キャッシュ |
| `solfege-gfx` | Scala Native | sokol_gfx FFI、Scene→sokol描画、sokol-shdc事前コンパイル |
| `examples/` | Scala Native | I0a〜I6 のPoC兼サンプル |

## 4. IR契約 (solfege-ir)

```scala
sealed trait Node derives Codec
object Node:
  case class Box(children: List[Node], style: Style, id: Id) extends Node
  case class Text(content: String, style: TextStyle, id: Id) extends Node
  case class Image(atlas: AtlasRef, rect: Rect, id: Id) extends Node

sealed trait Event derives Codec   // wasm→host 同期イベント
object Event:
  case class Click(id: Id, pos: Point) extends Event
  case class Key(key: KeyCode, mods: Mods) extends Event
  case class Scroll(id: Id, dx: Double, dy: Double) extends Event
  case class Layout(id: Id, rect: Rect) extends Event   // 仮想リスト/ツールチップ用に予約

sealed trait Patch derives Codec  // wasm→host フレーム差分
```

- Style は Layout(→Yoga) / Paint(→描画) / Text の3サブ構造に分離。加えて transition と hover/active/focus 差分は host 側で適用 (§6)
- Id は wasm側発行の安定ID + generation 番号 (再生成で枯渇しない)
- **バージョニング**: 差分バッチ単位でフレーム番号 + full/delta フラグ。IRスキーマのバージョンは先頭数バイトで検査
- 利点: sealed ADT なので契約違反はコンパイル時に潰れる

## 5. ブリッジプロトコル (数値のみABI)

**設計原則**: wasmの export/import は **数値型と数値配列のみ** (@WasmExport/@WasmImport の制約、§20.1)。文字列・構造体・線形メモリポインタはABIに使わない。旧線形メモリ/リングバッファ案は廃案 (§20.4)

### 5.1 export / import

- export: `solfege_init()`, `solfege_shutdown()`, `solfege_begin_frame()`, `solfege_end_frame()`, `solfege_event(...)` (consumed ビットを返す)、転送路固有のパッチ取得系 (§5.2)
- import (capability最小): `solfege_emit_event(...)`、`solfege_subscribe_state(topic: u32)` (topicはu32 enum)、決定性注入の `now_ms()` / `rng()`
- Config は init 時数値引数または `setConfig(key: u32, value: i64)`

### 5.2 wasm→host の差分転送路 (I0/I1で選定)

| 候補 | 仕組み | 懸念 |
|---|---|---|
| (a) 既定候補 | end_frame 中にパッチごとに import `emit_patch(op, i64×N)` を数値呼び出し | 呼び出し回数コスト |
| (b) | wasmがパッチ列を `Array[Byte]` (GCヒープのi8配列) にエンコードして export経由で返す。host は wasmtime C API でコピー | anyref/arrayコピー関数の実在をI0aで要検証 |
| (c) 最終手段 | `takeByte(i)` のpull型で1バイトずつ host が読む | 遅い |

- 文字列は数値化して運ぶ (UTF-8バイト列、またはhost登録の文字列テーブルID参照)
- **パッチのドロップ禁止** (Addを落とすと後続のSetStyleが壊れる)。バッファ溢れ時は full スナップショットで再同期
- バッファはフレーム単位 (毎フレーム先頭でreset)。リングバッファではない
- host側デコーダのワイヤフォーマット: magic "SLFG" + version u16、レコード = opcode u8 + flags u8 + len u32 + 8Bアライン、varint数値、文字列は64B閾値 (§17)

### 5.3 フレームシーケンスと状態機械

- begin_frame → events (キューから消費) → state push → end_frame (差分を転送) → hostが差分適用 → Yoga → Scene → present
- **reentrancy禁止**: hostコールバック中のwasm再入はキューに積む。状態機械 Idle→InFrame→Delivering で検出し、違反時は SolfegeError
- host→wasm の同期呼び出しはイベント時のみ。毎フレームは差分の一方通行

### 5.4 リソース制限

- StoreLimiter (メモリ既定32MiB)、epoch interruption (時間、既定4ms/フレーム)、fuel (命令数、既定1e8)。いずれかでtrapしたら §15.3 の復旧手順へ
- 注意: fuelはフレーム時間の保護にならない (epochが担う)。hostコールバックは両方を迂回するので §5.3 のreentrancy禁止で担保

## 6. レンダリングパイプライン (GPUI 3フェーズ)

1. **Layout**: 差分適用済みツリーをYogaへ。差分の無いノードは再計算しない
2. **Paint**: Scene (四角/角丸/グリフ/画像) をバッチ構築。同一テクスチャ+同一シェーダの連続ノードを1ドローコールに
3. **Present**: ゲームのレンダーパス内にサブミット
- クリップ: overflow=hidden は scissor、入れ子は矩形交差。角丸クリップはv2
- 無効化: ノード単位dirty。**idleフレームはwasm呼び出しを丸ごとスキップ** (§12)
- **ホスト側アニメーション**: Style.transition(duration, easing) と hover/active/focus 差分は host が wasm 往復なしで適用 (離散化によるガタつき対策)
- フレーム調停: ゲーム側が `Solfege.beginFrame()` / `Solfege.endFrame()`

## 7. テキストパイプライン

- シェーピング: HarfBuzz C API。行折り返しは自前 (CJK文字単位/欧文単語単位。UAX#14・ICUはv2)
- ラスタライズ: FreeType (FTL)。**ハイブリッド方式**: 24px未満のCJKはビットマップAA、大きい文字はSDF。I3でゴールデン比較
- アトラス: グリフアトラスLRU、1024px R8ページ、シェーピング結果は文字列ハッシュでキャッシュ
- フォント: OFLのみ (Noto Sans JP / M PLUS 1p)。サブセット化を検討し Reserved Font Name をCIで静的チェック。縦書きはv1非対応

## 8. 入力ルーティング

- ヒットテスト: レイアウト済みツリーを逆順に走査 (DPR=1の加算のみ)
- 消費: UIが消費したらゲームへ渡さない。capture→target→bubbling、wasm側でstopPropagation
- pointer move 等の洪水は最新1件にcoalesce
- 入力源は「アクション層」に正規化してから配信 (v1はキーボード+マウス。IRはアクション層経由の設計で、v2でパッド追加)
- IME/本格テキスト入力はv1非スコープ

## 9. セキュリティと脅威モデル

- 脅威モデル: ゲームが読み込むUIモジュール (将来のMOD) がホストを壊さないこと
- wasm側: capability最小import、WASI無効、StoreLimiter/epoch/fuel
- host側デコーダの上限: ノード数/ツリー深さ/文字列長/1フレームのパッチ数。超過と範囲外Idはエラー。AtlasRef/フォントはhost登録IDのみ (wasmからパス指定不可)
- デコーダのfuzzをI1から
- `.cwasm` は信頼境界: exe埋め込み時にSHA-256検証、不一致・デシリアライズ失敗でJITへフォールバック
- v1は自前UIのみで署名なし。外部wasmはv2で wsc/Ed25519+SHA-256

## 10. ビルド・配布・ターゲット・ライセンス

- sbt crossProject。`solfege-ui` は Scala.js 1.23 で `moduleKind := WasmModule` (bare)
- **v1ターゲット3環境**: Linux x86_64、Windows x86_64、macOS arm64 (Scala NativeのWindows aarch64非対応のため)
- wasmtime静的libは数十MBになりうるので runtime-onlyビルド/動的リンクを検討
- 配布: 単一exe = ゲームバイナリ + 埋め込みwasm (.cwasm優先+SHA-256検証) + wasmtime
- **ライセンス: LGPL-3.0-only** (静的リンク時のソース提供義務はSolfege部分にかかることをREADMEに明記)
- 依存は全permissive (NOTICEに一覧): sokol=zlib、Yoga=MIT、HarfBuzz=Old MIT、FreeType=FTL、wasmtime=Apache-2.0+LLVM例外、Scala.js/Native=Apache-2.0、フォント=OFL
- 命名: Solfege / repo `solfege` (SHA-256 object format) / パッケージ `solfege.*`

## 11. テスト戦略とインクリメント (リスク順)

| Increment | 部品 | テスト/合格条件 |
|---|---|---|
| I0a | 数値のみHello wasmのwasmtime往復 | 往復決定性、制限下trap、クラッシュ耐性、呼び出しコスト実測、wasm-objdumpでexport/import/wasm-features検証、転送路(b)のanyref/arrayコピー可否を検証 |
| I0b | Airstream 17.2.0 のbare WasmModuleリンク試験 | リンク可否の確定。失敗時は自前リアクティブコアへ (§20.4) |
| I1 | 最小IR契約 + 転送路選定 (a)/(b)/(c) | ラウンドトリップ、コンパイル時契約違反デモ、デコーダfuzz開始、転送路実測 |
| I2 | 最小描画 (sokol四角) | ピクセルスモーク、バックエンドごとのゴールデン画像+許容閾値 |
| I3 | 日本語テキスト | CJKシェーピング既知答案 + ハイブリッド方式ゴールデン |
| I4 | M0 ボタン往復 | 入力→イベント→差分→描画スモーク |
| I5 | M1 Yoga統合 | 回帰テスト一式、冪等性プロパティテスト (差分適用=全置換) |
| I6 | M2 実ゲーム接続 | フレームバジェット実測 |

- 決定性: wasm側の時計/乱数はimport注入。決定性テストはfuelで制御 (epochは非決定)
- この他: 障害注入、soak、スキーマ不一致エラー、GPU-less CIレンダーパス、.cwasm不一致フォールバック
- 結果は `docs/increments/` に実測値つきで記録
- 公開時規約 (coverage≥90%、mutation≥70%、fuzz) はフレームワーク化段階で全面適用

## 12. パフォーマンス予算

- 4シナリオ (idle / hover / HUD 100ノード / トランジション中) ごとに p99 を計測して予算化。idleフレームはwasm呼び出しをスキップするのでほぼ0
- 目安 (I6で実測確定): 60fpsフレーム16.6msのうちUI層はシナリオ次第で <1ms を目標

## 13. 机上決定事項

- wasmホスト: wasmtime C API (wasmtime.h) をScala NativeからC FFI (先行事例 scala-wasm-isolated #9)
- 差分転送: §5.2 の3候補からI0/I1で選定 (旧リングバッファ決定は廃案、§20.4)
- 署名: v1なし、v2でwsc/Ed25519
- 縦書き/マルチウィンドウ/WebGPU/subpixel/DPR>1/DSL/IME/アクセシビリティ本格対応: v2以降
- GC: none または Boehm 固定
- 実証待ち: P13=I0a/I0b、P14=予算実測 (I6)、P15=転送コスト実測 (I1)

## 14. best-of マップ

GPUI=3フェーズ/Sceneバッチング、egui=呼び出し形API、iced=Elmアーキテクチャ、Slint=DSL/アクセシビリティ、Dioxus=細粒度signals/hot reload、Tauri=capability、Flutter=ツリー差分、Compose=細粒度リアクティビティ、Unity UI Toolkit=3層分離、Unreal Common UI=入力レイヤー化、Godot=テーマ一元管理、Gameface=バッチング/スタンドアロンプレイヤー、RN Fabric=JSI同期。原則: 思想は参考にするが依存はpermissiveのみ

## 15. 運用上の決定

### 15.1 スレッド
- wasmはゲームのメインスレッドで同期実行。Storeはスレッドローカル (別スレッドはv2)
- epochタイマーは **C側スレッド** で回す (Boehm GC配下でScalaヒープに触れない)

### 15.2 エラー
- 公開APIは全て `Result[SolfegeError, A]` (sealed trait 8種)。C FFI境界にpanicを伝播させない

### 15.3 trap復旧
- Moduleは再利用、Store/Instanceは作り直す。再開は上限+バックオフ付き
- 復旧後の最初のフレームは全量スナップショットを再送
- wasm内のVar等の状態は失われるので、重要な状態は host側topic規約または `snapshot()`/`restore()` で担保
- ゲーム本体は落とさない (フォールバック表示に切替)

## 16. 描画・テキストの詳細決定

- **fine-grained bindings (I1より前に確定する不可逆決定)**: ツリー全体のO(N)差分は毎フレームでは無駄なので、Signal更新が直接 SetStyle/SetText パッチを発行する方式を本線に。リストは split で差分化
- バッチング: 「描画島」をツリー構築時に記録
- アトラスVRAM: スプライトアトラスはLRUプール (最終使用フレーム番号管理、既定64MB)
- ゴールデン画像テスト (閾値以下で合格)、冪等性プロパティテスト
- 公開API: `Solfege.init/beginFrame/endFrame/injectEvent/pushState`。sbtプラグイン `sbt-solfege` をv1.0と同時公開

## 17. ABI詳細 (v0.5: 数値のみABIで書き直し)

- export: `solfege_init` / `solfege_shutdown` / `solfege_begin_frame` / `solfege_end_frame` / `solfege_event(id, kind, a, b, c): u32` (consumed) + 転送路固有の取得系
- import: `solfege_emit_event(...)` / `solfege_subscribe_state(topic: u32)` / `now_ms(): i64` / `rng(): i64` / (route a) `emit_patch(op: u32, a: i64, b: i64, c: i64)`
- 転送路: §5.2 の (a) を既定候補とし、I0aで (b) のanyref/arrayコピー可否を検証、I1で実測して確定。(c) は最終手段
- バッファ: フレーム単位、毎フレームreset、ドロップ禁止、溢れたらfullフラグ+全量スナップショット
- ワイヤフォーマット (hostデコーダ用): magic "SLFG" + version u16、レコード = opcode u8 + flags u8 + len u32 + 8Bアライン、varint、文字列64B閾値
- I0a/I0b の結果を受けて微調整する (構造は変えない)

## 18. 依存ライブラリ (ピン留め、2026-12-13)

| 区分 | 版 | 備考 |
|---|---|---|
| Scala / sbt | 3.9.x LTS / 2.1.x | sbt 2.x と sbt-scala-native・sbt-crossproject の互換はI0aより前に確認 |
| Scala Native | 0.5.13 | GC=boehm/none |
| Scala.js | 1.23.x (1.23.0) | bare WasmModule。wasmでのtestはexperimentalなので単体テストはJVM/JS、統合テストはhost経由 |
| UIリアクティブ | Airstream 17.2.0 | bare WasmModuleでリンクしない公算あり。I0bで確定、失敗時は自前コア (§20.4) |
| wasmホスト | wasmtime v51.0.0 C API静的lib | 静的lib肥大に備えruntime-onlyビルド検討 |
| 描画 | sokol @2d763a0 + sokol-shdc、stb_image v2.34 | VulkanはexperimentalのためGLフォールバック維持。sg_update_imageは1画像1フレーム1回まで |
| レイアウト/テキスト | Yoga v3.0.2、HarfBuzz 15.1.0、FreeType 2.15.0 | |
| フォント | Noto Sans JP + M PLUS 1p (OFL-1.1) | サブセット化、RFNをCIで静的チェック |

Cヘッダ/静的libは deps/vendor/ へvendoringし full SHA を deps/lock に記録。更新は四半期評価。

## 19. 実装構造

- repoツリー: 6モジュール + examples/bench/docs/deps/prompts + .github/workflows
- build.sbt骨格: crossProject 3プラットフォーム、WasmModule設定、リソース埋め込み
- FFI規約: C関数は @extern object に1ライブラリ1ファイル、Result変換は薄いラッパ
- host初期化: Engine → Store+limiter → Module (.cwasm優先+SHA-256検証) → Linker (capability importのみ) → Instance → solfege_init
- ツリー差分アルゴリズム: 安定Id+generationで対応付け、Add/Remove/Set*/Move生成、冪等性をプロパティテストで担保
- CI: 3ターゲットmatrix + wasmビルド + I0a〜I6 + wasm-objdumpによるABI検証 (export/import/wasm-features差分検出)

## 20. Claude精査記録 (2026-12-13)

返答文書: `docs/review/2026-12-13-claude-review-response.md` (24件: 高8/中12/低4)。精査はユーザー自身が claude.ai で SPEC v0.3 を貼って実施 (受け渡し: `docs/review/2026-12-13-claude-review-request.md`、`docs/review/2026-12-13-claude-chat-prompt.md`)

### 20.1 致命的指摘 (v0.5で本文へ反映済み)

1. 線形メモリ前提ABI (リングバッファ/solfege_alloc/memory export/ptr-len) は bare WasmModule (WasmGC) と不成立。@WasmExport は数値型と数値配列のみ → §5/§17 を数値のみABIで書き直し
2. Airstream 17.2.0 は ew が JsArray/JsMap/js.UndefOr を直接参照しておりリンクしない公算大 → I0bで試験、失敗時は自前コア

### 20.2 I0の分割

- I0a: 数値のみHello往復 (wasmtime C API)。I0b: Airstreamリンク試験

### 20.3 その他の主な反映

topicのu32 enum化、consumedビット、setConfig、reentrancy禁止+状態機械、trap復旧手順、fine-grained bindings、DPR対応 (f32論理ピクセル+scaleFactor)、スクロール追加、ホスト側transition、デコーダ上限+fuzz、.cwasm+SHA-256、sokol制約、CJK小文字ハイブリッド、予算4シナリオ×p99、バージョニング (フレーム番号+full/delta+generation)、3ターゲット化、sbt 2.x互換確認、Event ADT拡充、テスト拡充、epoch C側スレッド、版表記修正、フォントサブセット+RFN

### 20.4 廃案記録

- **線形メモリ上リングバッファABI (v0.3までの§17)**: bare WasmModuleと両立しない (§20.1)。採用不可
- **Zag.js headless FSMオプション**: 単一言語の売りと wasm肥大化を優先し削除。複雑コンポーネントのFSMが必要になったらv2で再検討
- **Airstream forkしてew差し替え**: 重すぎて不採用
- **6ターゲット配布**: Scala NativeのWindows aarch64非対応のため3ターゲットへ

### 20.5 24件対応表

| # | 指摘 | 対応 | 反映先 |
|---|---|---|---|
| 1 | 線形メモリABI不成立 | 採用 | §5/§17書き直し、§20.4廃案 |
| 2 | Airstreamリンク不可公算 | 採用 | §11 I0b、§20.4自前コア |
| 3 | WasmGC運用リスク | 採用 | §15/§11 soak |
| 4 | ABI命名/方向不整合 | 採用 | §5.1 (u32 topic/consumed/setConfig) |
| 5 | reentrancy | 採用 | §5.3 |
| 6 | trap復旧 | 採用 | §15.3 |
| 7 | ツリー差分O(N) | 採用 | §16 fine-grained |
| 8 | DPR矛盾 | 採用 | §1 scaleFactor |
| 9 | スクロール欠落 | 採用 | §1/§6/§8 |
| 10 | ホスト側ガタつき | 採用 | §6 transition |
| 11 | デコーダ上限 | 採用 | §9 |
| 12 | .cwasm信頼境界 | 採用 | §9/§10 |
| 13 | sokol制約 | 採用 | §18 |
| 14 | 小CJKのSDF品質 | 採用 | §7 ハイブリッド |
| 15 | 予算超過 | 採用 | §12 4シナリオ×p99 |
| 16 | バージョニング | 採用 | §4 |
| 17 | 6→3ターゲット | 採用 | §10 |
| 18 | 静的lib肥大 | 条件付き | §10/§18 runtime-only検討 |
| 19 | sbt2.x/ bare test | 採用 | §18備考、§11 |
| 20 | Event ADT不足 | 採用 | §4/§8 |
| 21 | テスト不足 | 採用 | §11 |
| 22 | epochスレッド | 採用 | §15.1 C側スレッド |
| 23 | 版表記食い違い | 採用 | 本版で修正 |
| 24 | フォント肥大/RFN | 採用 | §7/§18 |

## 21. 次回Claude精査 (v0.5対象) の論点

次回はユーザーが claude.ai で本 v0.5 を貼って精査する。受け渡し文書は `docs/review/2026-12-13-claude-review-request-v2.md` と `docs/review/2026-12-13-claude-chat-prompt-v2.md`。主な問い:

1. §5.2 の転送路 (a)/(b)/(c) について、I0aで検証すべき観点 (anyref/arrayコピー関数の有無を含む) は十分か
2. §5.3 の状態機械 (Idle→InFrame→Delivering) に抜け漏れはないか
3. §15.3 のtrap復旧 (全量再送+snapshot/restore) は一貫しているか
4. §16 の fine-grained bindings は本当にI1より前に決めるべきか、その場合の設計は
5. I0b失敗時の自前リアクティブコアの最小構成 (Signal/Var/Observer/split) で足りるか
6. スクロールコンテナ (§1/§6) のhost側実装とIRの関係は妥当か
7. 3ターゲット+各環境.cwasm (§10) で配布は足りるか
8. §4 のバージョニング (フレーム番号+full/delta+generation) に抜けはないか
9. v0.5 全体で残っている矛盾・曖昧さ・抜けの洗い出し
10.線形メモリ廃案 (§20.4) の判断に見落としはないか
````
