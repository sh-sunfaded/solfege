# Solfege 仕様書 v0.1 (SPEC)

- 版: v0.1 (2026-12-13 策定。2026-12-12の設計・精査の決定を反映)
- 位置づけ: Solfege の仕様の正本。論証・競合比較・精査の経緯はプロジェクト正本キャンバス側に記録する
- プロジェクト: Solfege — Scala 3単一言語で書くネイティブ描画ゲームUIフレームワーク

## 1. 目的・スコープ

- 目的: Scala Native製ゲームに、WebViewを使わず、単一言語Scala 3で書ける高性能UIフレームワークを提供する
- v1スコープ: UI計算層(Scala.js/wasm) + ネイティブ描画層(Scala Native/sokol) のブリッジ構成、IR契約、レイアウト/テキスト/入力、単一バイナリ配布
- v1非スコープ: Web版UI、商用レベルのHTML/CSS完全対応、エディタ並みの高度なテキスト編集、IME/テキスト入力、縦書き、マルチウィンドウ、別ウィンドウ、DPR>1、専用DSL、本格アクセシビリティ、WebGPU (以上v2以降)

## 2. 全体アーキテクチャ

```mermaid
flowchart TD
  game["ゲームコア (Scala Native)"]
  host["solfege-host (Scala Native)<br/>wasmtime埋め込み + ブリッジ + 入力"]
  wasm["solfege-ui (Scala.js → wasm)<br/>Airstream等のリアクティブUI計算"]
  ir["solfege-ir (Scala.js/Native共有)<br/>sealed ADT のIRスキーマ"]
  layout["Yoga C API (FFI)"]
  scene["Scene構築 (描画プリミティブ列)"]
  text["テキスト: HarfBuzz + FreeType/SDFアトラス"]
  gfx["sokol_gfx パイプライン (ゲームのパス内にサブミット)"]
  game --> host
  host -->|"同期呼び出し (イベント)"| wasm
  wasm --> ir
  ir -->|"差分IR (フレーム)"| host
  host --> layout
  layout --> scene
  text --> scene
  scene --> gfx
```

### 2.1 モジュール構成 (sbt crossProject)

| モジュール | プラットフォーム | 役割 |
|---|---|---|
| solfege-ir | JS / Native / JVM 共通 | IRスキーマ (sealed ADT)、差分エンコーダ/デコーダ、バージョン管理 |
| solfege-ui | Scala.js (wasm出力) | UI計算層。Airstream単独が本線、Zag.js headless FSMはオプション |
| solfege-host | Scala Native | wasmtime埋め込み、ブリッジ、入力ルーティング、フレーム調停 |
| solfege-layout | Scala Native | Yoga C API のFFIラッパ |
| solfege-text | Scala Native | HarfBuzz/FreeType FFI、SDFアトラス、キャッシュ |
| solfege-gfx | Scala Native | sokol_gfx FFI、Scene→sokol描画、シェーダはsokol-shdc事前コンパイル |
| examples/ | Scala Native | I0〜I6 のPoC兼サンプル |

## 3. IR契約 (ブリッジの核心)

```scala
// solfege-ir: 単一の契約定義。JS側もNative側もこれだけを見る
sealed trait Node derives Codec
object Node:
  case class Box(children: List[Node], style: Style, id: Id) extends Node
  case class Text(content: String, style: TextStyle, id: Id) extends Node
  case class Image(atlas: AtlasRef, rect: Rect, id: Id) extends Node

sealed trait Event derives Codec   // host→wasm 同期イベント / wasm→host 応答
object Event:
  case class Pointer(kind: PointerKind, id: Id, pos: Point) extends Event
  case class Key(key: KeyCode, mods: Mods) extends Event
  case class Click(id: Id, pos: Point) extends Event

sealed trait Patch derives Codec  // wasm→host のフレーム差分 (Add/Remove/SetStyle/SetText...)
```

- Styleは3層分離: Layout(flex系・padding/margin・width/height・position) / Paint(fill・border・opacity・shadow・gradient) / Text(font・size・weight・color・lineHeight・align・ellipsis)。YogaへはLayoutのみ渡す
- Id: wasm側が発行する安定ID (再レンダリングで同一エンティティは同じIDを維持 = key相当)。hostのヒットテスト結果はこのIDで返る
- イベント伝播: キャプチャ→ターゲット→バブリングの3フェーズ。wasm側は stopPropagation で打ち切り可能
- イベント完全セット: pointer{down,up,move,enter,leave,wheel}, key{down,up}, focus/blur, click
- 差分プロトコル: 毎フレームwasm側がPatchのリストを生成し、hostがwasm線形メモリ上のリングバッファ経由で受け取る (JSON文字列は使わない)。デフォルトは構造体直接書き込み (zero-copy)。FlatBuffers/Cap'n ProtoはI1で実測比較して必要なら差し替え
- バージョニング: IRスキーマにバージョン番号を埋め込み、hostとwasmの互換はモジュール先頭数バイトで検査。semver徹底
- 利点: sealed ADTなので契約違反はコンパイル時に潰れる

## 4. ブリッジプロトコル

- wasmに渡すimportは2関数のみ (capability設計): solfege_emit_event(ptr,len) と solfege_subscribe_state(topic)
- host→wasmの同期呼び出しはイベント時のみ。毎フレームは差分パッチの一方通行
- リングバッファ所有権規約: 固定長・wasm線形メモリ上に確保、レコードは長さヘッダ付き・8Bアライン。hostは読み取り後にack、満杯なら次フレームへ繰り越し (描画系パッチはドロップ可)
- 文字列受け渡し規約: UTF-8で64バイト以下は構造体にインライン格納。それ以上や画像バイナリは線形メモリに書き、ポインタ+長さで渡す。閾値はI1で実測して確定
- host→wasm 状態同期: バージョン付きスナップショット/差分配信。hostは pushState(topic, version, payload) を呼び、wasm側はtopicごとに最新versionのみ保持 (古い版は破棄)。beginStateBatch()/endStateBatch() で囲むとend時に1回だけ再レンダリング
- リソース制限: wasmtime StoreLimiterでメモリ上限 (既定32MiB)、epoch interruptionで実行時間上限、fuelで命令数上限。デフォルト有効化

## 5. 実行モデル・エラー処理・ライフサイクル

- wasmはゲームのメインスレッドで同期実行する (Storeはスレッドローカルのため別スレッド実行はv2)
- epoch interruptionはホストのタイマースレッドが周期的にEngine::increment_epochを呼ぶ設計。fuelも併用し、どちらかが切れたらtrap
- trap検知時: UIモジュールを停止状態にして既知の安全なフォールバック表示へ切替し、ゲーム本体は落とさない。その後、新規インスタンスを起こしてUIを初期状態から再構築する (状態はhost側が保持)
- host側のpanicをC FFI境界に伝播させない。公開APIのエラー処理はResult/Option徹底
- ライフサイクルexportは solfege_init() / solfege_shutdown() の2つに固定
- 開発時のホットリロード: wasm再ビルド→旧インスタンス破棄→新インスタンスへ差し替え。本番では無効化

## 6. レンダリングパイプライン (GPUI流の3フェーズ)

1. Layout (Prepaint相当): 差分IRを適用したツリーをYogaに渡し絶対座標を計算。差分が無いノードは再計算しない (dirtyフラグ)
2. Paint (シーン構築): レイアウト済みツリーを深さ優先で走査しScene (四角/角丸/テキストグリフクアッド/画像) をバッチ構築。同一テクスチャ+同一シェーダの連続ノードは1ドローコールにまとめる (ツリー構築時に「描画島」を記録)
3. Present: Sceneをsokol_gfxのパスに変換してサブミット。ゲームのレンダーパス内にUIを統合 (swapchain passの最後、またはoffscreen passでテクスチャ化して合成、を選択可)
- クリッピング: overflow=hidden はscissor矩形でクリップ。入れ子は矩形交差で畳み込む。角丸クリップはv2
- アトラスVRAM: グリフ(SDF)アトラスとスプライトアトラスを分離。スプライトアトラスは最終使用フレーム番号つきLRUプールで管理し、予算 (既定64MB) 超過時は若いものから退避
- DPI: v1は pointScaleFactor=1.0 (整数ピクセル) のみ。DPR>1はv2
- フレーム調停: ゲーム側が solfege.begin_frame() / solfege.end_frame() を呼ぶか、vsync駆動かを選択可能

## 7. テキストパイプライン

- シェーピング: HarfBuzz C API (hb_buffer/hb_shape)。HarfBuzzは行折り返しを行わないため、折り返しは自前で実装する
- 行折り返し (v1): CJKは文字単位、欧文は単語単位の簡易方式。UAX#14完全準拠・禁則の厳密実装・ICUはv2。ellipsisは末尾1文字を…に置換して実現
- ラスタライズ: FreeType (FTL) でSDFグリフをアトラス化しsokolテクスチャとして登録。グリフアトラスはLRU、シェーピング結果は文字列ハッシュでキャッシュ
- フォント: OFL系のみ同梱可 (Noto Sans JP / M PLUS系)。IPAフォントはライセンス上不採用
- 縦書き: v1非対応 (HarfBuzzは完全な縦書きレイアウトを解かないため)。v2候補

## 8. 入力ルーティング

- ヒットテスト: レイアウト済みツリーを逆順に走査し、最初にhitしたノードへルーティング
- UIがイベントを消費したらゲーム側へ渡さない (captureの概念)
- すべての入力源 (キーボード/マウス/タッチ/将来のパッド) は「アクション層」に正規化してからUIとゲーム本体へ配信する (Common UI方式)。UIは navigate/confirm/cancel 等のUIアクションを消費し、ゲーム本体とは干渉しない。v1はキーボード+マウスのみだがIRのイベント型はこの設計に合わせる

## 9. セキュリティ

- 脅威モデル: ゲームが読み込むUIモジュール (将来のMOD等) がホストを壊さないこと
- 対策: capability 2関数のみ公開、WASI無効、StoreLimiter/epoch/fuel、線形メモリに閉じ込め
- wasm署名: v1は署名なし (自前UIのみ同梱)。外部UI wasm読み込み時は wsc/Ed25519署名 + SHA-256ハッシュ検証を標準IFとして予約 (実装はv2)

## 10. ビルド・配布・ターゲット

- ビルド: sbt crossProject。solfege-ui は Scala.js 1.23 で moduleKind := WasmModule (bare) に設定しwasmを出力 (WasmGC+exnrefのためホストはWasm 3.0必須、wasmtimeは対応)
- wasmホスト: wasmtime C API (wasmtime.h) をScala NativeからC FFIで叩く。静的リンク。Rust crateはScala Nativeから不可
- 配布: ゲームバイナリ + 埋め込みUI wasm + 静的リンクwasmtime = 単一exe。sokolは単一ヘッダをリソース同梱コンパイル
- 起動コスト対策: リリース時に wasmtime の事前コンパイル済みモジュール (.cwasm) を生成・同梱し、起動時は deserialize で読む。wasmtimeのバージョン/アーキテクチャに紐づくためCIで6ターゲット分を作り直す。キャッシュが無い環境ではJITにフォールバック。開発時は常にJIT
- wasmサイズ: linkerのDCE+minifyと後処理(-Oz相当)で削減し、UI層wasm単体で1MB以下 (gzip前) を目標。I0でHelloWorld級、I5でAirstream同梱後を計測
- プラットフォーム (v1): Linux / Windows / macOS × x86_64 / aarch64 の6ターゲット。CIで6ターゲットをビルド
- 依存のピン留め: Scala Native 0.5.13、Scala.js 1.23.x、wasmtime C API版、sokol単一ヘッダはコミットハッシュ固定
- GC: ゲームループでは GC.none または Boehm 固定 (マルチスレッドImmix/Commixのヒープ破損問題が未解決のため不採用。継続ウォッチ)
- 公開API表面: Solfege.init(config), Solfege.beginFrame(), Solfege.endFrame(), Solfege.injectEvent(ev), Solfege.pushState(topic, payload)。sbtプラグイン sbt-solfege が wasmビルド/事前コンパイルキャッシュ生成/ゴールデン画像更新タスクを提供

## 11. パフォーマンス予算 (机上目標。I6で実測)

| 項目 | 予算 |
|---|---|
| フレーム全体 (60fps) | 16.6ms |
| UI層合計 | < 1ms |
| レイアウト再計算 (差分適用含む) | < 0.3ms |
| Scene構築 | < 0.3ms |
| テキストアトラス更新 | < 0.5ms |
| ブリッジ往復 (イベント1件) | < 0.2ms |

## 12. テスト戦略

| Increment | 部品 | テスト |
|---|---|---|
| I0 | wasmtime + Scala.js 1.23 wasm往復 | 往復N回の決定性テスト、制限下の挙動、クラッシュ耐性、呼び出しコスト実測 |
| I1 | 最小IR契約 | Patch往復ラウンドトリップ、コンパイル時契約違反の検出デモ、転送フォーマット実測比較 |
| I2 | 最小描画 (sokol四角) | ピクセルスモークテスト |
| I3 | 最小テキスト (日本語1行) | グリフアトラス既知答案テスト (CJKシェーピング) |
| I4 | 合体M0 | ボタン1つの往復スモーク (入力→イベント→差分→描画) |
| I5 | M1 | Yoga統合・差分バッチングの回帰テスト一式 |
| I6 | M2 | 実ゲーム接続、フレームバジェット計測 |

- 全体を通じてseed固定の決定性テスト。wasm側の時計・乱数はhostから注入するIF (now(), rng() をimportで渡す) とし、テスト時は固定値を入れる
- 描画テストはゴールデン画像比較 (所定シーンを所定シードで構築しPNG比較、ピクセル差分が閾値以下なら合格)
- プロパティテスト: IR差分適用が全置換と同じ描画結果になること (冪等性) を検証
- 公開時の厳格規約 (coverage≥90%, mutation≥70%, fuzz必須) はフレームワーク化段階で全面適用。PoC段階は往復テスト重視

## 13. 開発バックログ (アジャイル・リスク順)

I0 → I1 → I2 → I3 → I4 (M0) → I5 (M1) → I6 (M2) の順。各インクリメントは「最小の動く部品 + 自動テスト + スモーク検収」で閉じる

## 14. 決定事項と未決

- 2026-12-12の机上調査で、実証不要な未決はすべて決定済み (UI主役=Airstream単独、差分転送=リングバッファzero-copy既定、縦書きv1非対応、単一サーフェス、sokolはMetal/D3D11/Vulkan確定、整数ピクセル、GC固定、署名はv2予約、DSL/IME/a11yはv2、ホストレスデバッグプレイヤーはv1後半ツール、immediateはデバッグオーバーレイのみ許容)
- 残る未決は実証系3件のみ: P13 wasmtime上でのScala.js 1.23 wasm実走 (I0) / P14 フレームバジェット実測 (I6) / P15 ブリッジ差分転送コスト実測 (I1)

## 15. リスクレジスタ

| リスク | 影響 | 軽減策 |
|---|---|---|
| wasmtime C APIのバージョン差でビルドが壊れる | 中 | wasmtimeをピン留めしC APIヘッダも同梱。更新は四半期に1回評価 |
| Scala.js 1.23のbare WasmModuleが未成熟でバグる | 高 | I0で早期検証。フォールバックはQuickJS-ng + JSバックエンド |
| SDFグリフのCJK品質が見劣りする | 中 | I3でゴールデン画像確認。MSDFへ切替可能なアトラス構造にしておく |
| UI層wasmのサイズが肥大化 | 中 | サイズ削減策 + I5で計測 |
| GC問題が将来解消しても設計が変わらないか | 低 | GC.none/Boehm固定は安全側。将来Immixが直ったら再評価 |
| ドローコール超過でUIが重くなる | 中 | バッチング + I6の予算実測。超過時はアトラス統合を促す |

## 16. ライセンス・命名

- ライセンス: LGPL-3.0-only (周辺プロジェクトと統一)。ゲームがSolfegeを静的リンクする場合、LGPLのソース提供義務はSolfege部分にかかることをREADMEに明記
- 依存ライセンス整合: すべてpermissive (sokol=zlib, Yoga=MIT, HarfBuzz=Old MIT, FreeType=FTL, wasmtime=Apache-2.0+LLVM例外, Scala.js/Scala Native=Apache-2.0)。フォントはOFL系のみ
- 命名: Solfege (ラテン語 scala=scaleに由来する言語Scalaの音階唱名 solfège から。「Solfege = Scalaの音階」)。repo名・パッケージ名は小文字の solfege で統一。新規repoは SHA-256 object format で作成する規約
