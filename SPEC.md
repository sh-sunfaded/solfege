# Solfege 仕様書 v0.1 (SPEC)

- 版: v0.3 (2026-12-13。§17詳細設計・§18依存ピン留め・§19実装構造を追加)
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
- 依存のピン留め: §18 の正本に従う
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
- 描画テストはゴールデン画像比較 (所定シーンを所定シードで構築しPNG比較)
- IR差分適用の冪等性 (差分適用 = 全置換と同じ結果) をプロパティテストで検証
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
- 依存ライセンス整合: すべてpermissive (ライセンス一覧は NOTICE を参照)。フォントはOFL系のみ
- 命名: Solfege (ラテン語 scala=scaleに由来する言語Scalaの音階唱名 solfège から。「Solfege = Scalaの音階」)。repo名・パッケージ名は小文字の solfege で統一。新規repoは SHA-256 object format で作成する規約

## 17. 詳細設計 (第三回深掘り, 2026-12-13)

v0.1時点でまだ抽象だった「層」をバイト/シグネチャ単位まで落としたもの。I0〜I1で実装しながら実測で確定させる前提の机上設計。

### 17.1 IRワイヤフォーマット (リングバッファのレコード形式)

- ヘッダ: magic 4B "SLFG" + スキーマversion u16 LE + flags u16 (bit0: batch終端)
- レコード: opcode u8 + flags u8 + payloadLen u32 LE + payload (8Bアライン)。opcodeは Patch種別 (Add=0x01, Remove=0x02, SetStyle=0x03, SetText=0x04, SetImage=0x05, Move=0x06, BatchEnd=0x7F)
- 可変長フィールド: 文字列は「長さu32 + UTF-8バイト列」。64B以下はペイロード内インライン、超過は線形メモリ別領域への (ptr u32 + len u32) 参照 (§4の規約のバイト版)
- 数値はvarint (LEB128) で圧縮。座標・サイズはi32固定でもよいがvarint既定
- リングバッファ: 容量は設定で指定 (既定256KiB)。head/tailはu32オフセット、空/満杯は (head==tail) と残容量1レコード分で区別。満杯時は描画系レコードをドロップして次フレームへ繰り越し、ackはhostがレコード消費時にtailを進めるだけ

### 17.2 wasm ABI (export/importの exact シグネチャ)

- export (wasm→hostが呼ぶ): solfege_init(cfgPtr: i32, cfgLen: i32) -> i32 (0=成功、負=エラーコード), solfege_shutdown(), solfege_begin_frame() -> i32, solfege_event(ptr: i32, len: i32) -> i32, solfege_end_frame() (この時点で差分パッチがリングバッファへ書かれる), solfege_alloc(size: i32) -> i32 (hostがwasm線形メモリへ書き込むためのアロケータ), memory (export必須)
- import (host→wasm): solfege_emit_event(ptr, len) (wasmがhostへイベント応答を返す時), solfege_subscribe_state(topicPtr, topicLen, version) (host→wasm状態購読の実体。§4の2関数capabilityはこちらに対応), now_ms() -> f64, rng() -> f64 (決定性テスト用の時計/乱数注入)
- イベントの流れ: hostはフレーム内に solfege_event をイベント件数分だけ同期呼び出しし、wasmはその場で状態を更新する。wasm→hostの通知 (クリック等) は同フレーム内に solfege_emit_event で返る (同期なのでreentrantにならないよう、host側は呼び出し中フラグを立てる)

### 17.3 フレームシーケンス (確定版)

1. host: solfege_begin_frame() を呼ぶ
2. host: 溜まった入力イベントを solfege_event(ptr,len) で件数分呼ぶ
3. host: 状態変化があれば solfege_subscribe_state(topic, version, ptr, len) でpush (batch中はversionをまとめる)
4. host: solfege_end_frame() を呼ぶ → wasmが差分パッチをリングバッファへ書く
5. host: リングバッファをtailから読み、IRツリーへ差分適用 (冪等性テスト対象)
6. host: Yogaでレイアウト (dirtyノードのみ)
7. host: Scene構築 (描画島単位にバッチ)
8. host: sokol passへサブミットしてpresent

### 17.4 状態同期の補間 (tween) 方針

- HPゲージ等の数値アニメーションはwasmでなくhost側で行う。hostはイージング関数 (easeOutCubic既定) で値を補間し、描画に必要な粒度 (例: 10段階) まで落としてからpushする。毎フレームpushしない
- これによりwasmは純粋に「現在値を受け取って表示する」受動層になり、アニメーションのフレーム落ちがゲーム本体に影響しない

### 17.5 テキスト詳細

- SDFパラメータ: spread=8px相当、カットオフはアトラス生成時に記録してシェーダで適用。アトラスページは1024x1024、R8単一チャンネル (シェーダでSDF→アルファに展開)
- シェーピングキャッシュキー: (文字列ハッシュ, fontId, size, features) → グリフ配置リスト。アトラスはページ単位LRU
- フォントフォールバック: main font → 指定フォールバック列 → .notdef。OFLフォントのみ登録可 (ライセンス検査はビルド時に静的チェック)
- 行折り返しv1アルゴリズム: (a) 欧文: 空白で単語分割し、はみ出した単語は次の行へ (長い単語は文字単位で強制分割)、(b) CJK: 文字単位で折り返し、簡易禁則 (行頭禁則: 。、」』etc. のみ最小セット) を適用。ellipsisは末尾から1グリフずつ削って…を入れて収まるか試す

### 17.6 GPU詳細

- UI用sokolパイプライン: premultiplied alpha ブレンド有効、depth無効、scissor有効。SDFテキスト用とアトラス画像用の2パイプライン (シェーダはsokol-shdcで事前コンパイル)
- SDFテキスト: R8テクスチャをサンプリングし、smoothstep(cutoff-spread/2, cutoff+spread/2) でアルファ化
- クリップ: scissor rectをスタックで管理し、入れ子は交差を取る。sokolのscissorはパス単位なので、UIサブミット時に1回設定してバッチ内は維持、島が変わる所で再設定

### 17.7 ヒットテストと座標系

- 座標系: スクリーン座標 = UI座標 (DPR=1.0固定) + サーフェスオフセットのみ。変換は加算1回
- ヒットテスト: レイアウト済みツリーを深さ優先の逆順 (手前から) に走査し、最初に矩形に含まれるノードを採用。pointer capture中はcapture先ノード固定
- wheelイベントはdeltaを正規化 (行単位/ピクセル単位を吸収) してからwasmへ

### 17.8 フォーカスナビゲーション

- 方向キー (上下左右) でフォーカス移動。候補は現在フォーカスノードの中心から各方向の矩形中心までの距離で最小のものを採用 (Common UI方式)
- focus ringはhost側がフォーカスノードの矩形+アウトラインで描画 (wasmからは focus/blur イベントで通知されるので見た目はUI側でもよい。v1はhost側の標準リングを既定とし、カスタムはv2)

### 17.9 エラー型

- solfege-irに sealed trait SolfegeError: WasmInit(code), WasmTrap(code), BridgeOverflow, LayoutFailed, TextFailed(fontId), GfxFailed(msg), ConfigInvalid(field)
- 公開APIはすべて Result[SolfegeError, A] で返す。ログへの出力はしない (ライブラリの規約)

### 17.10 Configスキーマ (solfege_initに渡す構造体)

- SolfegeConfig: memoryLimitMiB (既定32), fuelPerFrame (既定値はI0実測から決定、暫定1e8), epochIntervalMs (既定4), ringBufferBytes (既定256KiB), atlasBudgetBytes (既定64MiB), fonts (フォント登録リスト: path+family), surfaceSize (w,h), locale (v1は単一)

### 17.11 I6 bench harness

- 計測区間: begin_frame〜end_frameをhost内で区間タイマー (clock_gettime MONOTONIC) で囲み、レイアウト/Scene/presentを分離計測
- 指標: フレーム時間のp50/p99、UI層合計、各フェーズ。60fps維持が合格線で、UI層<1msが予算
- 再現: bench/ 以下に固定シーンデータとseedを置き、CIでも同じ計測を回して結果をアーティファクト保存

### 17.12 CI詳細

- matrix: 6ターゲット (3OS×2arch) のビルド + テスト
- wasmジョブ: solfege-uiのwasmビルド → wasm-objdump -x でimport/export一覧をダンプして差分検査 (capabilityが2+時計/乱数のみであることを自動検証) → サイズ計測 → .cwasm事前コンパイル生成 (リリース時)
- golden画像: examplesの所定シーンをレンダリングしてPNG保存、mainとのピクセル差分を計算

### 17.13 セキュリティ詳細

- fuel上限の校正: 既知の最大級シーンをI6で回し、その命令数の1.5倍を上限に設定 (余裕を持たせる)
- epoch間隔: 4ms (250Hz) を既定。タイマースレッドがEngine::increment_epochを呼ぶ
- メモリ上限: StoreLimiterで既定32MiB。超過はtrap→フォールバック

### 17.14 I4 (M0ボタン) のコードスケッチ

```scala
// wasm側 (solfege-ui, Scala.js): Airstreamでボタン1つ
val clicks = Var(0)
val view = Div(
  id = Id("btn"),
  style = Style(paint = Paint(fill = Color(0x3366CC))),
  onClick = _ => clicks.update(_ + 1),
  children = List(Text(s"Clicked: ", id = Id("label")))
)
// host側 (Scala Native): フレーム内
Solfege.beginFrame()
Solfege.injectEvent(ev)   // マウスdown/up → wasmがClickをemit
Solfege.endFrame()        // 差分パッチがリングバッファへ
// → レイアウト → Scene → sokolへサブミット
```

### 17.15 v2への拡張ポイント (今の設計のどこが受けるか)

- 縦書き: §7の折り返し/シェーピング層を差し替え (IRは不変)
- IME: §8の入力に composition イベントを追加 (Event拡張のみ)
- DSL: solfege-uiのScala 3 macro層として追加 (IR不変)
- マルチウィンドウ/DPR>1: §6の座標変換とサーフェス管理を拡張 (DPRはpointScaleFactor連動)
- MOD署名ロード: §9のwsc/Ed25519検証をhostのロードパスに追加
- WebGPU: solfege-gfxのバックエンド追加 (Sceneは不変)
- wasm別スレッド実行: §5のStoreをスレッドごとに複数持つ形へ

## 18. 依存ライブラリのピン留め正本 (2026-12-13 調査)

すべてpermissiveライセンスであることを確認済み (ライセンス表記は NOTICE に集約)。更新方針: 四半期に1回評価し、マイナーは追従可、メジャー版は設計見直しを挟む。Cヘッダ/静的ライブラリは deps/vendor/ に取り込み、その時点の full SHA を deps/lock に記録する。

| 部品 | ピン留め版 (2026-12-13時点) | ライセンス | 取得元 | 用途 |
|---|---|---|---|---|
| Scala | 3.9.x LTS (3.9.0, 2026-09-03開幕のLTS系列) | Apache-2.0 | scala-lang.org | 言語基盤 |
| sbt | 2.1.x (2.1.2現在) | Apache-2.0 | scala-sbt.org | ビルド |
| sbt-scala-native | 0.5.13 | Apache-2.0 | Maven Central | SNビルドプラグイン |
| Scala Native | 0.5.13 (2026-11-24) | Apache-2.0 | github.com/scala-native/scala-native/releases | ホストランタイム |
| Scala.js + sbt-scalajs | 1.23.x (1.23.0で bare WasmModule対応) | Apache-2.0 | github.com/scala-js/scala-js | UI層wasm出力 |
| Airstream | 17.2.0 (com.raquo %%% airstream。18.0.0-M5は評価待ち) | MIT | Maven Central | UIリアクティブ層 |
| wasmtime (C API同梱) | v51.0.0 (2026-11-20)。各archの静的ライブラリがリリースページに同梱 | Apache-2.0 + LLVM例外 | github.com/bytecodealliance/wasmtime/releases | wasmホスト |
| sokol (単一ヘッダ群) | master @ 2d763a0 (2026-12-07時点) をvendoring、full SHAは deps/lock に記録 | zlib | github.com/floooh/sokol | 描画バックエンド |
| sokol-shdc | sokol-tools-bin 最新リリース (版は deps/lock に記録) | zlib | github.com/floooh/sokol-tools-bin | シェーダ事前コンパイル |
| Yoga | v3.0.2 (C API同梱) | MIT | github.com/facebook/yoga/releases | レイアウト |
| HarfBuzz | 15.1.0 (2026-11, リリースブランチ c0afc56) | Old MIT | github.com/harfbuzz/harfbuzz/releases | テキストシェーピング |
| FreeType | 2.15.0 (2026-10-12) | FTL | freetype releases | SDFラスタライズ |
| stb_image | v2.34 (master) | public domain | github.com/nothings/stb | 画像ロード |
| Noto Sans JP | google/fonts ofl/notosansjp (OFL同梱版) | OFL-1.1 | github.com/google/fonts / notofonts/noto-cjk | 同梱フォント(主) |
| M PLUS 1p | 最新リリース (OFL同梱) | OFL-1.1 | github.com/coz-m/MPLUS_FONTS | 同梱フォント(欧文/代替) |
| wsc (v2の署名検証用) | 未ピン留め (v2で決定) | — | crates.io/crates/wsc | MOD署名検証 (v2) |

- Airstreamは _sjs1 成果物で配布されており、Scala.js 1.16以降の Wasmバックエンドからも消費できる仕様。ただし bare WasmModule との組み合わせは I0 で実際にwasmビルドして確認する (P13に含める)
- フォントはビルド時に OFL.txt の同梱を静的チェックし、OFL以外 (IPA等) の同梱をCIで拒否する
- 依存追加の規約: permissiveのみ、SPEC §18 に版を追記してから入れる。GPL/AGPL/商用はコードレベルの参考も不可

## 19. 実装構造の具体化 (第四回深掘り, 2026-12-13)

AIエージェントが迷わず I0 から書き始められる粒度まで、repo構造・ビルド・FFI・初期化・差分アルゴリズムを固定する。

### 19.1 repoツリー (正本)

```
solfege/
  README.md  SPEC.md  NOTICE  LICENSE  AGENTS.md  SECURITY.md  CONTRIBUTING.md
  build.sbt  project/plugins.sbt  project/build.properties
  solfege-ir/       (crossProject JS/Native/JVM)
  solfege-ui/       (Scala.js → wasm)
  solfege-host/     (Scala Native)
  solfege-layout/   solfege-text/   solfege-gfx/
  examples/  bench/  docs/ (progress/, review/)  deps/ (vendor/, lock)
  prompts/build-solfege.md
  .github/workflows/ci.yml
```

### 19.2 build.sbt 骨格 (sbt 2.1.x / Scala 3.9.x LTS)

- ir は crossProject(JSPlatform, NativePlatform, JVMPlatform) で3プラットフォーム共通コード
- solfege-ui: scalaJSLinkerConfig で moduleKind := ModuleKind.WasmModule、Wasmバックエンド有効化 (1.22で安定化、1.23でbare対応)
- Nativeモジュール: nativeConfig で withGC := "boehm" (または "none")、withEmbedResources で wasmバイナリとフォントを埋め込み
- 依存は §18 のピン留めのみ。plugins.sbt は sbt-scala-native 0.5.13 + sbt-scalajs 1.23.x

### 19.3 パッケージ構成

- solfege.ir: Node/Style/Patch/Event/SolfegeError/Codec契約。solfege.ir.wire: §17.1のワイヤエンコーダ/デコーダ
- solfege.ui: Airstream統合層と最小View API。solfege.ui.exports: §17.2のwasm ABI実装 (export群)
- solfege.host: Solfege公開API、WasmtimeBridge、Frame調停、Input、StateSync。solfege.host.ffi: wasmtime C APIの@extern集約
- solfege.layout.ffi: Yoga C APIの@extern集約 + 薄いラッパ。solfege.text: HarfBuzz/FreeType FFI + SDFアトラス管理。solfege.gfx: sokol FFI + Scene→sokol変換

### 19.4 FFIバインディング規約

- 各CライブラリのC関数は、対応モジュール内の単一 @extern object に集約する (例: solfege.host.ffi.wasmtime)。1ライブラリ=1ファイルが目安
- Cの戻り値 (ポインタ/構造体/エラーコード) は薄いScalaラッパで Result[SolfegeError, A] に変換する。@extern側では生ポインタのまま
- サンプル (wasmtime Engine生成のイメージ):

```scala
@extern object wasmtime:
  def wasmtime_engine_new(): CVoidPtr = extern
  def wasmtime_engine_delete(engine: CVoidPtr): Unit = extern
  // ...

object WasmtimeBridge:
  def createEngine(): Result[SolfegeError, CVoidPtr] =
    val p = wasmtime.wasmtime_engine_new()
    if p == null then Left(SolfegeError.WasmInit(-1)) else Right(p)
```

### 19.5 host初期化シーケンス (擬似コード、I0で実装)

1. wasmtime Config: epoch interruption有効 + fuel有効化 → Engine::new
2. Store::new(engine) + StoreLimiterでメモリ上限 (§17.10)
3. Module: リリース時は .cwasm を deserialize、開発時は埋め込みwasmバイト列を compile
4. Linker に4 importを登録: solfege_emit_event, solfege_subscribe_state, now_ms, rng (§17.2)
5. Instance::new(linker) → export取得 (solfege_init 他 + memory)
6. リングバッファ領域を wasm線形メモリに solfege_alloc で確保し、アドレスをhost側に記録
7. solfege_init(cfgPtr, cfgLen) を呼び、戻り値0を確認

### 19.6 ツリー差分アルゴリズム (wasm側がフレーム毎に実行)

- wasm側は旧IRツリーと新IRツリーを保持し、Id (安定) でノードを対応付ける
- 共通Id: Style/Text/Imageの差分 → SetStyle/SetText/SetImage のPatch
- 新規Id → Add (親Id + 子リスト位置つき)、消滅Id → Remove、順序変更 → Move
- host側はPatch列を適用してツリーを更新し、変更ノードにdirtyマーク
- 冪等性: 任意のPatch列の適用結果 == 対応する全置換ツリー (プロパティテストで検証、§12)

### 19.7 CI骨格 (.github/workflows/ci.yml)

- jobs: build-test (matrix: ubuntu/windows/macos × x86_64/aarch64相当のtarget指定) で sbt compile + test
- wasm ジョブ: solfege-ui の wasmビルド → wasm-objdump -x でimport/exportをダンプし §17.2 と差分検査 → サイズ記録 → golden画像生成
- lint ジョブ: 全ソースのSPDXヘッダ検査、機密語grep、フォントのOFL.txt同梱チェック
- リリースジョブ (タグ時): 6ターゲットの配布物ビルド + .cwasm生成 + CHANGELOG

### 19.8 雑多ファイルの骨格

- AGENTS.md: 本規約の要約 + prompts/build-solfege.md への導線 + 禁止事項 (any/as/非null断言/空catch、機密語、GPL依存)
- SECURITY.md: 脆弱性報告窓口 (GitHub private vulnerability reporting) と対応方針
- CONTRIBUTING.md: PR規約 (I0〜I6の順守、テスト必須、SPEC改訂はSPEC.mdへ)

### 19.9 レビュー受け渡し文書

- 外部AI (Claude等) による設計精査の際は docs/review/ に受け渡し文書を置き、返答もそこに記録する。2026-12-13時点の受け渡し文書: docs/review/2026-12-13-claude-review-request.md
