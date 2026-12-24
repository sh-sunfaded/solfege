# Solfege 仕様書 (SPEC)

版: v0.16 (2026-12-23)

改訂履歴:
- v0.1 (2026-12-12): 設計書を仕様書化して初版を配置
- v0.2 (2026-12-13): ABI をバイト/シグネチャ単位まで具体化 (§17)
- v0.3 (2026-12-13): 依存ライブラリの版ピン留め (§18) と実装構造 (§19) を追加
- v0.4 (2026-12-13): Claude精査の反映を §20 に追記 (線形メモリABIを暫定に格下げ)
- v0.5 (2026-12-13): **再構成**。Claude精査で確定した方針を本文へ折り込み、§5ブリッジと§17 ABIを「数値のみABI」前提で書き直した。旧線形メモリ案・Zag.js案は §20.4 の廃案記録へ隔離。次回精査の論点を §21 に整理
- v0.6 (2026-12-13): 第2回Claude精査 (N1〜N14) と内部精査 (F1〜F10) を本文へ反映。host→wasm経路の追加 (N1)、Id世代 (N2)、フレームのトランザクション化 (N3)、ABI version export (N4)、スクロールIR (N5)、デバッグimport (N10)、文字列転送 (N11)、キュー上限 (F1)、状態機械拡張 (Q2/F2) など。対応表は §20.6。N6 (JITかruntime-onlyか) は未決のまま §10 に両案併記
- v0.7 (2026-12-13): プロデューサー採決により N6 を確定 (推奨案どおりフルビルド/JIT可を採用、runtime-only不採用)。host→wasm への任意長配列受け渡し (N1関連) と公証 macOS の v1 含有 (N7) は「未定、I0a の結果次第」として未決のまま §21 に記録
- v0.8 (2026-12-13): 第3回Claude精査 (A1〜A20) と B1〜B6 決定 (推奨案採用、docs/review/2026-12-13-b-items-decision.md) を反映。転送路を (a) 既定・(c) 削除へ確定 (A1)、ABI シグネチャ正本を §17 に新設 (A2)、入力同期モデル (A3)、idleスキップ条件の精密化 (A4)、フォーカス/キャプチャ/固定3レイヤー (A5+B6)、保持型ツリーと snapshot 保証 (A6)、Id ビットレイアウト (A7=V2解)、trap復旧の数値 (A8)、自前リアクティブコア本線 (A9+B4)、パッチ検証不変条件と既定上限 (A10)、v0.3 からの脱落仕様の復元 (A11)、文書掃除 (A12)、運用規約 (A13〜A20)、内部精査 round3 の W2/W3/W8 対応。対応表は §20.7
- v0.9 (2026-12-14): 第4回精査 (I0a 前倒し実験、`docs/review/2026-12-14-review-round4.md` §2〜§7) と第5回実測 (同 §8) を反映。言語版を「本体 Scala 3.10.1 以上 + wasm の export/import 宣言だけ Scala 2.13.18 の境界モジュール `solfege-ui-abi`、Scala 3.11.0 で撤去」に (F1/F2)、route (b) を削除して (a) 単独で確定 (F3)、emit_patch は unchecked の C shim でバッファに積む (F4/F5)、host→wasm はスカラーのみを実測で確定、init deadline と StoreLimiter を必須化、trap 分類 (code なし = Scala 例外)、§18 の版と sokol 新 API (staging buffer + `sg_copy_buffer_to_image`) への書き換え、公証 entitlement の第一候補、性能実測 (C6/C9〜C11) にもとづく設計規約、§20.4/§13/§21 の食い違い修正。対応表は §20.8
- v0.10 (2026-12-14): I0a 実装結果 (`docs/increments/2026-12-14-i0a.md`) の反映提案 1〜5 を推奨案どおり採用。循環参照の禁止と循環 soak の CI 化、`recycleUi()` 必須化 (§15.3/§16)、フレーム deadline の既定を 20 ms (暴走検出用) へ (§5.4)、trap 分類を 4 つへ (§15.3)、ABI 検証の方法 (§19)、set_config key / op code / event kind の暫定数値表 (§17、I1 で確定)。対応表は §20.9
- v0.11 (2026-12-23): I1 の結果 (`docs/increments/2026-12-23-i1.md`) を反映。§17 の数値表を確定 (ABI 1.0)、§4 の IR を実物に合わせて書き直し、自前コアの実装方式と割り当ての規約 (§16)、組み立てフレームの制限時間 (§5.4)、フェーズと UI の状態の分離 (§5.3)、wasm の GC の費用の性質 (§15.3)、エラーの全列挙 (§15.2)、依存の取得方法 (§18)、実際の repo 構成と CI (§19)。macOS を v1.1 へ移す採決 (`docs/review/2026-12-15-macos-v1-decision.md`) を本文に反映し、v1 は Linux x64 / Windows x64 の 2 ターゲットに。対応表は §20.10
- v0.12 (2026-12-23): I2 の結果 (`docs/increments/2026-12-23-i2.md`) を反映。公開 API の入口になるモジュール `solfege-game` (§3)、呼ぶ順と `draw()` (§6)、まとめ描きの方式と色・縁・不透明度の決まり (§6)、画像プール (§16)、シェーダの変換とライセンス表記 (§18)、描画の検査方法 (§12/§19)。対応表は §20.11
- v0.13 (2026-12-23): I3 の結果 (`docs/increments/2026-12-23-i3.md`) を反映。§7 を実物に合わせて書き直し (AA / SDF の境界 32 px、SDF は別スレッドで生成、フォントの選び方、整形のキャッシュ、行分割と禁則、省略、字形の板)、画面に出すエラーの番号 (§15.2)、UI を諦めた後の画面 (§15.3)、フォントの登録 (§16)、長い文章の topic (§16)、HarfBuzz / FreeType の組み込み方と検査用の依存 (§18)。対応表は §20.12
- v0.14 (2026-12-23): I4 の結果 (`docs/increments/2026-12-23-i4.md`) を反映。§8 を実物に合わせて書き直し (ヒットテスト、UI が使ったかの決まり、「押したのを受け取った側が離したのも受け取る」、フォーカスと枠、層とモーダル、捕捉、スクロール、キュー)、入力の渡し方 (§5.3)、ホスト側アニメーションの決まり (§6)、作り直しをまたいで引き継ぐもの (§15.3)。対応表は §20.13
- v0.15 (2026-12-23): I5 の結果 (`docs/increments/2026-12-23-i5.md`) を反映。Yoga によるフレックスボックスのレイアウトの決まりと、CSS と違う所の一覧 (§6.1)、レイアウトと文字のつなぎ (§7)、窓の外へ出たときとモーダルの手前の操作 (§8)、実測 (§12)、基本ウィジェットと、bare wasm にリンクできない標準ライブラリ (§16)、間隔は px だけ (§17.4)、その指定で意味を持たない Align (§17.5)、Yoga の組み込み方 (§18)。対応表は §20.14
- v0.16 (2026-12-23): I6 の結果 (`docs/increments/2026-12-23-i6.md`) を反映。見本のゲームにつないだ実測と、予算に届かない項目 (§12、採決待ち)、コールバックの規約の確認 (§5.3)、位置だけの変化の近道 (§6.1)、Esc の届き方と sokol_app からの変換 (§8)、読み込みの時間 (§9。I1 の値を訂正)、`.cwasm` を実行ファイルに入れる手順と、要る共有ライブラリ (§10)、wasm の GC が始まる条件 (§15.3)。対応表は §20.15

構成の狙い (v0.5): §1〜§4 が契約 (スコープ/根拠/構造/IR)、§5〜§10 が成立させる仕組み (ブリッジ/描画/テキスト/入力/セキュリティ/配布)、§11〜§16 が計測と運用 (テスト/予算/決定/best-of/スレッド・trap/描画詳細)、§17〜§19 が具体物 (ABI/依存/実装構造)、§20〜§21 が精査記録と次の精査

## 1. 目的・スコープ

- **目的**: Scala Native製ゲームに、WebViewを使わず、単一言語Scala 3で書ける高性能UIフレームワークを提供する (v0.9: wasm の export/import 宣言だけは Scala 3.11.0 まで 2.13 の境界モジュールに置く。利用者が書くコードは Scala 3 のみ、§3)
- **スコープ**: UI計算層 (Scala.js/wasm) + ネイティブ描画層 (Scala Native/sokol) のブリッジ構成、IR契約、レイアウト/テキスト/入力、単一バイナリ配布
- **v1に入れるもの**: 単一サーフェスのUI、基本ウィジェット、スクロールコンテナ (host側プリミティブ、慣性あり)、ホスト側トランジション (Style.transition と hover/active/focus 差分)、Config.scaleFactor (v1は1.0固定、IR座標はf32論理ピクセル)、固定3レイヤー (Base/Popup/Tooltip、B6)
- **非スコープ (v1)**: Web版UI、HTML/CSS完全対応、TextField/IME/高度なテキスト編集 (CHAR イベントのみ予約、A20/B3)、縦書き、マルチウィンドウ、DPR>1の実ピクセル対応 (v1.1以降)、専用DSL、外部UIモジュール (MOD) の実行 (B5。署名付きMODはv2)、macOS (v0.11: v1.1 で署名・公証付き配布。2026-12-15 採決)、Linux arm64 / Windows arm64 (B2)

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

構造: ゲーム → `solfege-game` → host (Scala Native) → wasm (Scala.js UI) → IR → host → Yoga → Scene → テキスト → sokol_gfx

| モジュール | プラットフォーム | 役割 |
|---|---|---|
| `solfege-ir` | JS/Native/JVM共通 | IR の契約。ABI の数値表、`Patch` / `Event` / `Notice` の sealed ADT とコーデック、デコーダ、検証しながら当てる保持型ツリー (`RetainedTree`)、宣言的な木の差分 (`TreeDiff`) |
| `solfege-ui` | Scala.js (wasm出力) / JVM (単体テスト) | UI計算層。**自前最小リアクティブコア** (A9/B4、§16) と要素の DSL、topic の受信、基本ウィジェット (v0.15)。Zag.jsは廃案 |
| `solfege-ui-abi` | Scala.js (Scala 2.13.18) | **暫定 (v0.9)**: wasm の `@WasmExport`/`@WasmImport` 宣言だけを置く薄い境界モジュール。本体ロジックは持たず `solfege-ui` (Scala 3) へ数値で委譲する。Scala 3.10.x のコンパイラが wasm 注釈を出力しないための回避策で、**Scala 3.11.0 (上流 PR #27630 収録予定) で撤去**し宣言を `solfege-ui` へ戻す |
| `solfege-host` | shared (Native/JVM) + native | shared: フレームの調停、停止からの復旧、topic の配布。native: wasmtime の埋め込み、`.cwasm` の照合と読み込み。描画には依存しない |
| `solfege-layout` | shared + native | shared: レイアウトの部品の決まり (`LayoutEngine`) と計算済みの矩形、位置をそのまま読む絶対配置 (Yoga を使わない単体テスト用)。native: 木の変化を Yoga に写し、結果を読む層 |
| `solfege-text` | shared + native | shared: 文字ごとのフォント選び、整形のキャッシュ、行分割、字形の板の配置。native: HarfBuzz と FreeType を呼ぶ C の層、内蔵フォント |
| `solfege-gfx` | shared + native | shared: Scene の構築とまとめ描き、画像プール。native: sokol_gfx を呼ぶ C の層、sokol-shdc で変換済みのシェーダ、PNG の読み込み |
| `solfege-game` (v0.12) | shared + native | **ゲームに組み込む入口** (公開 API の `Solfege` と `Launcher`)。host・レイアウト・テキスト・描画を束ね、保持型ツリーから Scene を作る。入力ルーティングとホスト側アニメーションもここに置く。sokol_app のイベントを `Input` に変える `SappInput` も (v0.16) |
| `solfege-precompile` (v0.16) | Scala Native | ゲームのビルドの途中で動く道具。UI の `.wasm` を、そのとき動く host と同じ設定で `.cwasm` にし、実行ファイルに入れる C のソースを書く (§10) |
| `examples/` | Scala Native | I0a〜I6 の検査・計測ランナー兼サンプル |

shared の部分は Native と JVM の両方に向けてビルドする (v0.11)。FFI を持たない論理は JVM の単体テスト・プロパティテスト・fuzz で確かめ、native に残るのは C ライブラリとの境界だけにする。

## 4. IR契約 (solfege-ir)

要点だけの抜粋 (v0.11。全体は `solfege-ir/shared/src/main/scala/solfege/ir/`、数値は §17 が正本):

```scala
enum Patch:                                   // wasm→host のフレーム差分。§17.3 の op と 1 対 1
  case Add(id: Id, parent: Id, index: Int, kind: NodeKind)
  case Remove(id: Id)
  case Move(id: Id, parent: Id, index: Int)
  case SetScroll(id: Id, x: Float, y: Float, animated: Boolean)
  case SnapshotBegin(frame: Long, nodeCount: Int)
  // ほかに SetString / SetFocus / Capture / SubscribeLayout / SnapshotEnd / DeltaBegin。
  // プロパティは生の値を持つ case を外から作れなくし、型付きの入口だけを公開する:
object Patch:
  def set[V](id: Id, prop: Prop[?, V], value: V)(using Bits[V]): Patch
  def setIn[V](id: Id, prop: PaintProp[?, V], state: StyleState, value: V)(using Bits[V]): Patch

enum Event:                                   // host→wasm の入力。種別は §17.6 が正本
  case PointerDown(target: Id, pos: Vec2, info: PointerInfo)
  case Action(target: Id, action: ActionKind, source: InputSource, pos: Vec2)
  // …

enum Notice:                                  // wasm→host の知らせ (emit_event、§17.7)
  case UiError(node: Id, site: UiErrorSite, seq: Int, classHash: Long)
  case App(kind: Int, id: Long, a: Long, b: Long)   // アプリ定義。型付きの入口は AppEvent[A]

sealed trait Node                             // 宣言的な木。TreeDiff の入力とテストの期待値に使う
object Node:
  case class Box(id: Id, children: Vector[Node], style: Style) extends Node
  case class Text(id: Id, content: String, style: Style) extends Node
  case class Image(id: Id, atlas: AtlasRef, pos: Vec2, size: Vec2, style: Style) extends Node
```

- プロパティは `Prop[K, V]` (付けられるノードの種類 K と値の型 V) で表す。「Width に Color」「Box に FontSize」「レイアウト系に hover の上書き」はコンパイルが通らない。数値と範囲・既定値は表 (§17.4) が正本で、wasm 側と host 側が同じ表を引く
- 本線は細粒度束縛 (§16) で、毎フレーム `Node` の木を作るわけではない
- Style は Layout(→Yoga) / Paint(→描画) / Text の3サブ構造に分離。加えて transition と hover/active/focus 差分は host 側で適用 (§6)
- Id (i64) = `instance_gen(16) | slot_gen(16) | index(32)` (A7)。instance_gen は host が init 前に `solfege_set_config(INSTANCE_GEN)` で渡し (V2解)、host は他世代の Id を拒否する。ユーザー指定の安定キー (文字列の64bitハッシュ) を持つノードは full snapshot 適用時に key 一致で host 側状態 (スクロール/フォーカス等) を再結合し、key のないノードの状態は破棄する (N2/V7)
- **バージョニング (二層分離, F5/N4/Q8)**: (i) ABI/IRスキーマの version は `solfege_abi_version(): u32` export で host がインスタンス化直後に検査 (不一致は SolfegeError)、(ii) 差分バッチ単位のフレーム番号 + full/delta フラグはバッチ内の順序・再送判定のみに使う。受理側はまず (i) を照合し、次に (ii) の連続性を検査する
- 利点: 契約違反はコンパイル時に潰れる (v0.11: 型の取り違え 13 種と、網羅漏れ 5 種 (E029 をエラー扱い) をテストで固定した)
- アクセシビリティ用に `role` / `label` の空きフィールドを予約する (N12。後から足すとスキーマが壊れるため)

## 5. ブリッジプロトコル (数値のみABI)

**設計原則**: wasmの export/import は **数値型と数値配列のみ** (@WasmExport/@WasmImport の制約、§20.1)。文字列・構造体・線形メモリポインタはABIに使わない。旧線形メモリ/リングバッファ案は廃案 (§20.4)

### 5.1 export / import

- export/import のシグネチャ正本は §17 (A2/A12: §5.1 との二重定義を廃止)。概念のみ: export は abi_version / set_config / init / shutdown / begin_frame(dt_us, flags) / end_frame / event / state_begin・state_chunk・state_commit・push_state (host→wasm 状態 push、N1/V1解) + 転送路取得系、import は emit_patch / emit_event / subscribe_state / now_ms / rng + デバッグ用 log_i64
- import は capability 最小 (emit_patch / emit_event / subscribe_state / now_ms / rng) + デバッグビルド限定 `log_i64` 等 (N10。bareモジュールは println 不可。リリースでは wasm-objdump 検査で「無いこと」を確認)。正本は §17。`now_ms()` は ms 精度の時計、`rng()` は set_config(SEED) からの決定乱数列を返す i64 (A12)
- Config は init 前に `solfege_set_config(key: i32, value: i64)` で渡す。key 表は §17 (A11: v0.3 の Config スキーマ memoryLimitMiB / fuelPerFrame / epochIntervalMs / atlasBudgetBytes / fonts / surfaceSize / locale 等を復元し、INSTANCE_GEN / SURFACE_W / SURFACE_H / SCALE_F32BITS / SEED / 各上限を追加)

### 5.2 wasm→host の差分転送路 (v0.9 で route (a) に確定)

| 候補 | 仕組み | 懸念 |
|---|---|---|
| **(a) 確定 (v0.9)** | end_frame 中にパッチごとに import `emit_patch(op, id, a, b)` を数値呼び出し (1パッチ1呼び出し。op 表は §17 が正本) | 実測 6.2 ns/パッチ (unchecked、1000 パッチ 0.006 ms。round4 C1)。**v0.11: 実際の op 表と本物の UI 層では 1000 パッチあたり転送 0.039 ms、値の更新なら検証と適用を足しても 0.064 ms** (目標 0.15 ms) |
| (b) | **削除 (v0.9、round4 F3)**。`wasmtime_arrayref_get` の 1 要素ずつ取得で 8192 要素 1.08 ms (目標 0.3 ms の 3.6 倍)。C API に一括コピーがない | — |
| (c) | **削除 (A1)**。1バイトごとに wasm 呼び出しを伴い (b) に常に劣る | — |

- **emit_patch の host 実装は C shim (v0.9、round4 F4/F5)**: `wasmtime_linker_define_func_unchecked` で定義した C 関数が host の一時バッファに積むだけにする。Scala Native は end_frame 後にバッファをまとめて読む。checked な host 関数は 12 倍、Scala の `CFuncPtr` を毎パッチ呼ぶと 7〜15 倍遅い (Boehm 94〜161 ns/パッチ、C 側バッファなら 6〜9 ns)。Scala 側コールバックはログ等の低頻度 import に限る

- host→wasm は**スカラー引数のみ**で確定 (A1、v0.9 で実測裏付け: 配列で渡すと要素ごとの set になりスカラー呼び出しの約 23 倍遅い。round4 §3)

- 文字列は数値化して運ぶ (N11): 動的テキストは wasm 側で作るのでテーブルID方式は使えず、UTF-8バイト列を 8B ずつパックした継続レコードとして `emit_patch` (route a) で送る。文字列長の上限は §9 のデコーダ上限に含める。**wasm 側の UTF-8 化は配列を作らない自前エンコーダで行う** (v0.9、round5 C6: `String.getBytes` は 1 文字列あたり約 1 µs と GC 負荷、配列なしの直接 emit は約 0.2 µs)。v0.11: 送る前に手元の写しと比べ、同じ内容なら送らない
- **パッチのドロップ禁止** (Addを落とすと後続のSetStyleが壊れる)。バッファ溢れ時は full スナップショットで再同期
- **フレームのトランザクション化 (N3)**: route (a) の逐次 emit で end_frame 中に trap した場合に備え、差分は host の一時バッファに溜め、end_frame が正常終了した時点でコミットする。trap・上限超過時は丸ごと破棄する
- バッファはフレーム単位 (毎フレーム先頭でreset)。リングバッファではない
- ワイヤフォーマット (magic "SLFG" 等) は (b) 削除に伴い**廃止** (v0.9)。(a) の正本は §17 の op 表

### 5.3 フレームシーケンスと状態機械

- begin_frame(dt_us, flags) → events (InFrame中は同期処理) → state push → end_frame (差分を転送) → hostが差分適用 → Yoga → Scene → present
- **入力の同期モデル (A3、v0.14 で確定)**: 入力は生のまま受け取り、host がヒットテストとフォーカスの判定を行って、受け取るハンドラがあるときだけ `solfege_event` を呼ぶ (§8)。渡し方は 2 通り。
  - `injectEvent(入力)`: いつでも渡せる。InFrame なら同期処理し、InFrame 外 (OS のコールバックなど) ならキュー (上限 1024、F1) に溜めて次の `beginFrame` で届いた順に処理する。UI が使ったかは `takeConsumed()` で (入力, 使ったか) の組として受け取る。キューがいっぱいで受け取れなければ false を返すので、ゲームがその場で使う (W4)
  - `handleInput(入力)`: InFrame の中だけで使え、UI が使ったかをその場で返す
- **reentrancy禁止**: hostコールバック中のwasm再入はキューに積む。違反時は SolfegeError
- **フェーズと UI の状態 (v0.11)**: 実装は 2 つの軸に分ける。`Phase` = Uninit / Idle / InFrame / Delivering / Shutdown はフレームのどこにいるか、`UiHealth` = Running / Restarting / Stopped は UI (wasm) が生きているか。UI が止まってもゲームのフレームは回り続けるので、下の Faulted(Restarting) を 1 本の状態機械に混ぜると「再起動待ちの InFrame」を表せない
- **状態機械 (Q2 拡張)**: Uninit → Idle → InFrame → Delivering → (trap 時) Faulted(Restarting) → Idle、および Shutdown。Delivering は「end_frame 後に wasm が出したイベントをゲームのコールバックへ配る相」とする。コールバック内の `Solfege.*` 呼び出しは次フレームのキューに積むだけ。InFrame 外の `injectEvent` / `pushState` はキューまたは topic ストアへ積み、begin_frame で反映する。trap 検出時は状態機械を Idle へ強制遷移する (F2)
- host→wasm の同期呼び出しはイベント時のみ。毎フレームは差分の一方通行
- **途中で購読された topic (v0.11)**: 画面の切り替えで新しく購読された topic の値は、同じフレームのうちにもう一巡 (begin_frame → state push → end_frame) だけ回して届ける。そうしないと、最初の 1 フレームだけ初期値が見える。二巡目で更に増えたぶんは次のフレームに回す
- **コールバックの中で呼んだもの (C14、v0.16 で確認)**: Delivering で呼ばれたゲームの関数から `Solfege.*` を呼ぶと、次のように働く。見本のゲーム (`examples/i6/`) では、この決まりのままで困る場面が無かったので、API は変えない。勧める書き方は、**コールバックでは求めを覚えておくだけにして、次のフレームの始めにまとめて行う**。1 フレームのうちに画面が 2 度変わることも、フレームの途中で UI を作り直すこともなくなる

| 呼んだもの | 働くとき |
|---|---|
| `injectEvent` | 次の `beginFrame` |
| `topics.put` | 次の `endFrame` (そのフレームに二巡目があれば、その中) |
| `recycleUi` | 次の `beginFrame` |
| `resize` | 大きさはその場で変わり、UI には次の `endFrame` で届く |
| `setFont` / `setAtlas` | その場 |
| `beginFrame` / `endFrame` / `shutdown` | できない (`InvalidState`)。終わるときは、覚えておいてフレームの後で呼ぶ |


### 5.4 リソース制限

- **StoreLimiter は必須設定** (v0.9): `memoryLimitMiB` (既定 32MiB) を StoreLimiter の memory 上限に渡し、これが wasm GC ヒープの上限を兼ねる。epoch interruption (deadline、既定 20ms/フレーム = 暴走検出用、v0.10。N8-2: tick間隔ではなく deadline と明記し、JIT/Airstream初期化用に init 用の別 deadline を持つ)、fuel (命令数、既定1e8)。いずれかでtrapしたら §15.3 の復旧手順へ
- 注意: fuelはフレーム時間の保護にならない (epochが担う)。hostコールバックは両方を迂回するので §5.3 のreentrancy禁止で担保
- 本番は epoch のみ有効とし、fuel は決定性テストと上限用に切り替え可能にする (N9)。I0a で「両方有効」と「epoch のみ」を測り比べる
- 運用規約 (A13): deadline は begin_frame の前に設定し、イベント処理+state push+end_frame の合計に適用する。instantiate 前に init 用の別 deadline を設定する (Scala.js の start 関数対策、C4で確認)。host コールバックの所要時間も deadline に算入するため O(1) に保つ。fuel 上限は最大シーンの 1.5 倍に校正 (A11復元)
- **init deadline は必須** (v0.9): Scala.js の wasm 出力には start 関数がある (round4 F7 で確認)。instantiate 前に init 用 deadline を必ず設定する
- **GC 停止も deadline に算入される** (v0.9、round5 C6): フレーム内で文字列を生成すると wasm GC の停止が 1.5〜5 ms 出て、既定 4 ms の deadline で trap した。既定値は I0a で 20 ms に再校正した (v0.10、次項)。あわせてフレームごとの文字列生成を抑える設計規約 (§16) を置く
- **フレーム deadline の既定は 20 ms (v0.10、I0a 所見 2)**: deadline はフレーム予算ではなく暴走検出に使う。I0a 実測では、平均 µs 台の軽いフレームでも GC 停止で最大 2〜5 ms、文字列 1000 個/フレームで最大 8.7〜9.2 ms が出て、旧既定 4 ms (1 ms tick で実効 3〜4 ms) は正常な UI を trap させた。20 ms は観測最大の 2 倍以上の余裕を持ち、無限ループを 60 fps で約 1.2 フレームで止める。フレーム予算 (§12) は deadline ではなく p99 計測で監視する。tick は 1 ms (`epochIntervalMs` 既定 1)、deadline は tick 数で設定する
- **制限は実時間で数える (v0.16 で明記)**: UI の計算の途中で、OS が UI のスレッドだけを制限時間より長く止めると、UI に落ち度が無くても切れ、UI は作り直される (§15.3)。プロセスごと止まったときは、時計を 4 tick までしか進めないので切れない (機械の休止や仮想マシンの一時停止も同じ仕組み)。スレッドだけの場合とプロセスごとの場合を、Linux で実際に止めて確かめた (I6)
- **組み立てフレームは init と同じ制限 (v0.11、I1 所見 2)**: 作ったばかりのインスタンスは、最初に成功するフレームまで `initDeadlineMs` / `initFuel` を使う。画面を topic で切り替える UI は、作り直した後の最初のフレームで画面全体を組み立てる。ここにふだんの 20 ms を使うと、一度止まった重い画面は何度作り直しても止まり続ける。ふだんのフレームで大きな画面を開くときは既定の 20 ms のまま (実測は §12)
- **制限は 1 巡ごとに数える (v0.16)**: 画面が変わって二巡するフレーム (§5.3) では、制限時間も命令数も巡ごとに始めから数える。1 フレームが止まるまでの最悪は制限時間の 2 倍になる。`lastFuelUsed` は 1 フレームの合計を返す

## 6. レンダリングパイプライン (GPUI 3フェーズ)

1. **Layout**: 差分適用済みツリーをYogaへ。差分の無いノードは再計算しない (決まりは下の「レイアウト」)
2. **Paint**: Scene (四角/角丸/グリフ/画像) をバッチ構築。同一テクスチャ+同一シェーダのノードを1ドローコールに (v0.12: 重なりがなければ、連続していなくてもまとめる)
3. **Present**: ゲームのレンダーパス内にサブミット
- クリップ: overflow=hidden は scissor、入れ子は矩形交差。角丸クリップはv2
- 無効化: ノード単位dirty。wasm の begin/end スキップは「入力なし・state push なし・transition なし・end_frame 戻り bit0 wantsNextFrame=0」のときのみ (A4)。`Solfege.endFrame()` は `FrameInfo(needsNextFrame)` を返す
- **ホスト側アニメーション**: Style.transition(duration, easing) と hover/active/focus 差分は host が wasm 往復なしで適用 (離散化によるガタつき対策)。transition 実行中に SetStyle が来た場合は「現在値から新目標へ再起動」とする (N13)。hover/active/focus/disabled は SET_PROP の state ビットで表し、`SET_TRANSITION(id, propId, duration_ms<<8|easing)` で指定 (A19)。GPU 状態は premultiplied alpha、depth 無効、scissor、2 パイプラインと明記 (A11: v0.3 §17.6 から復元)。Linux v1 バックエンドは GL に固定 (Vulkan は experimental のため v1 対象外、A18)
- **ホスト側アニメーションの決まり (v0.14)**:
  - 状態ごとの見た目は normal < focus < hover < active < disabled の順に重ねる。自分で操作を受けないノード (ボタンの中の文字など) は、いちばん近い「操作を受ける祖先」の状態を引き継ぐ
  - 値が変わったら、いま画面に出ている値から動き出し、指定の時間で目標に着く。変わったのと同じフレームから動く。途中でまた変わったら、そこから数え直す (N13)。color は不透明度を掛けた値で混ぜる (透明な色の RGB に引きずられないように)
  - 現れたばかりの要素と、前の描画に出ていなかった要素は、すぐ目標の値になる
  - 止まっていた画面が動き出すフレームでは、前のフレームから長く空いていても 16.7 ms ぶんだけ進める (動きの始めを飛ばさない)
  - `FrameInfo.needsNextFrame` は、動いている途中のもの、溜まった入力、まだ知らせていないこと、できあがりを待つ字形の絵があるときにも true になる
- フレーム調停: ゲーム側が `Solfege.beginFrame()` / `Solfege.endFrame()`
- **呼ぶ順 (v0.12)**: `beginFrame(dtUs)` → `topics.put(...)` → `endFrame()` → `sg_begin_pass` → ゲームの描画 → `draw(幅, 高さ)` → `sg_end_pass` → `sg_commit`。`endFrame` は UI の計算・レイアウト・Scene・アップロードまでを行うのでパスの外で、`draw` は描画命令を出すだけなのでパスの中で呼ぶ。`sg_setup` / `sg_shutdown` とパスの開始・終了はゲームの持ち物で、Solfege は自分の資源しか触らない。順序の誤りは sokol に渡す前に見つけて `GfxFailed` を返す。画面が変わらないフレームでも `endFrame` は要る (毎フレーム書き換える頂点バッファは、使うフレームごとに書き直すのが sokol の決まり)
- **まとめ描き (v0.12)**: 図形は描く順に受け取り、同じシェーダ・同じテクスチャの前のバッチへ、間に挟まる図形と重ならない限りさかのぼって足す (最大 16 バッチ)。重なりは画面を 64 × (高さ / 8 px) の格子に分けたビット表で判定し、同じマスに触れたら重なりとみなす。だから見た目は変わらず、まとめ損なうことだけがある。はみ出さない図形には scissor を使わないので、クリップの境目でもバッチは切れない
- **色と縁 (v0.12)**: 色はフレームバッファに入っている値のまま混ぜる (CSS と同じ。sRGB 形式のフレームバッファは対象外)。`opacity` は図形ごとに掛け合わせ、部分木を 1 枚にしてから薄くすることはしない (重なった子どうしは透けて見える)。四角の縁は画素を覆う面積、角丸は線までの距離を 1px の幅でぼかす。枠は内側に引き、地は枠の下まで塗る。画像は切り出しの内側で止め、隣の絵をにじませない

### 6.1 レイアウト (v0.15)

並べ方は CSS のフレックスボックスで、計算は Yoga 3.0.2 が行う。既定値は CSS でなく Yoga に合わせてある (縦に並べる、縮まない、`alignContent` は始めに寄せる。正本は §17.4)。

- **差分 = 全体**: 変わった所と、その影響を受ける所だけを計算し直す。結果は、木をはじめから計算した場合と、位置も大きさもちょうど同じになる。Yoga はそのままではこれを守らないので、前の結果を使い回してよいかの判定を差し替え、使い回せない指定 (割合の余白・最小・最大、`flexBasis`、ベースライン揃え) を持つ要素は毎回計算し直す。Yoga のソースは変えていない
- **丸め**: 計算は端数のまま行い、最後に、画面上の角の位置を 1 px の格子に載せる。大きさを丸めるのではないので、隣り合う要素の間に隙間も重なりもできない
- **相対位置の `left` など**: 並べ終えてからずらす。ほかの要素も、スクロールの範囲に入る余白も動かない。割合は、親の中身を置く範囲 (枠と余白の内側) に対するもの
- **間隔 (`rowGap` / `columnGap`)**: px だけ。割合は受け付けない (Yoga に無い)
- **最小と最大**: 最小が最大より大きければ、最小が勝つ (同じ単位で書いた場合。CSS と同じ)
- **画像の大きさ**: 幅も高さも書かなければ、切り出しの大きさ。片方だけなら、もう片方を縦横比で決める。`alignItems = Stretch` でも引き伸ばさない (アイコンが入れ物の幅いっぱいに広がらないように。ここは CSS と違う)。最小や最大の大きさに当たると縦横比は保たない
- **スクロールする範囲**: 流れの中の子の外側の余白、入れ物の内側の余白、切り取られずにはみ出した子孫までを含む。大きさ 0 の要素も数え、狭い入れ物からはみ出した文字は数えない (この 2 つは CSS と逆)
- **計算できないとき**: 大きさが桁あふれするような指定では、そのフレームの `endFrame` が `LayoutFailed` を返す。UI は動き続け、画面は前の位置のまま描く (増えた要素は出ない)。次にレイアウトに関わる変化があったとき、木を写すところからやり直す
- **残りの場所を分ける**: `flex := 1f` (伸びる比、縮む、中身の大きさを数えない、の 3 つをまとめたもの。CSS の `flex: 1`) を、大きさの決まった入れ物の中で使う。中身から大きさが決まる入れ物の中では `flexGrow` だけを使う
- **費用**: 変わった要素から根までの、それぞれの入れ物の子の数に比例する (子 1 つあたり約 0.6 µs)。何百行もある一覧は、いくつかの入れ物に分けると速い
- **位置だけの変化は計算し直さない (v0.16)**: `position := Absolute` の要素を `left` / `top` (か `right` / `bottom`) の px だけで動かすときは、Yoga を呼ばずに位置を足す。名札や飛び出す数字のように毎フレーム動くものは、この書き方にする。ほかの指定 (割合、左右の両方) で動かすと計算し直すが、答えは同じ
- **並ぶ子のいない入れ物 (v0.16)**: `justifyContent := SpaceAround` で、中身が無いか `display = none` か絶対配置だけのとき、Yoga は余りを 0 で割って大きさが無限大になる。その間だけ中央寄せとして渡す (結果は CSS と同じ)

**CSS と違う所**: 手で書いた 110 例とでたらめに作った 216 例では、答えが Chromium と 1 px も違わない (`examples/i5/answers/`)。見つかっている違いは下の表のとおり。Yoga 3.0.2 のもので、こちらでは直さず、`differs.txt` の 29 例に固定してある。Yoga の版を上げるときは、何が変わるかをそこで見る。

| 場面 | Solfege | CSS | 書き方 |
|---|---|---|---|
| 縮まない文字と、折り返す入れ物 | 縮む指定がなくても、使える幅で折り返す | 1 行のままはみ出す | 折り返したくない文字は `textWrap := NoWrap` |
| 折り返した文字と、それを包む入れ物の幅 | いちばん長い行の幅 | 使える幅いっぱい | そろえたいときは `width` を決める |
| 位置だけを決めた絶対配置の文字 | 親の幅で折り返す | 位置の分を引いた残りで折り返す | 左右の両方か、`maxWidth` を決める |
| 幅が 0 の親の中の、絶対配置の文字 | 折り返さない | 折り返せる所すべてで折り返す | — |
| 中身から大きさが決まる親の中の割合 (大きさ・余白) | 使える大きさに対して効く。`flexGrow` だけで伸ばした入れ物に高さ 100% の子を置くと、兄弟の分だけはみ出す | 高さは auto と同じ。幅と余白は、中身から決まった親の幅に対して効く | 伸ばす入れ物を `flex := 1f` にする |
| 主軸の向きの最小を割合で書く | 親の親の大きさから計算する | 親の大きさから | px で書く |
| 伸びる要素の最小の大きさ | 最小の大きさに、残りを分けて足す | 残りを分けてから、最小に届かなければ広げる | — |
| 内側の余白がある要素を縮める | 余白も含めた大きさに比例して縮める。どれかが余白や最小より小さくなれないと、ほかの要素も縮まないことがある | 余白を除いた大きさに比例して縮め、縮みきれない分は、ほかの要素で分け直す | 余白は、内側に入れ物を足してそちらに付ける |
| 入りきらないときの `spaceAround`・`spaceEvenly` と、auto の余白 | 間を負にして重ねる | 始めに寄せる | — |
| 折り返す入れ物 | 伸び縮みする要素が 1 つだけなら折り返さない。引き伸ばした行の中の寄せ方は、引き伸ばす前の行の高さで決まる。1 行に収まって引き伸ばす要素があると `alignContent` が効かない。交差軸の auto の余白が効かない。縦に折り返すと、外側の余白が要素の大きさを変える | どれも起きない | 間を空けるのは余白でなく `rowGap` / `columnGap` で |
| `flexBasis` | 高さが中身から決まる絶対配置の中では効かない。中身から大きさが決まる入れ物は、中の要素を、中身でなく `flexBasis` で数える | 効く。中身で数える | 大きさの決まった入れ物の中で使う |
| 大きさと、それに反する最小・最大をいっしょに指定した要素 | 中身から大きさが決まる、2 つ以上外側の入れ物が、元の大きさで計算される | 最小・最大で直した大きさで計算する | どちらかだけを指定する |
| 中身を置く範囲の高さが 0 の入れ物 | 中の auto の要素の高さが 0 になる。横に並べるときは、幅が使える幅いっぱいになる | 中身の大きさ | — |
| 最大の大きさが、自分の余白より小さい要素 | 最大の大きさで計算した位置に置かれる | 実際の大きさで計算する | — |

## 7. テキストパイプライン

v0.13: I3 で確定した形に書き直した。実装は `solfege-text`。

- **整形**: HarfBuzz C API、横書きのみ。文字列を「同じフォントで同じ用字系」の区間に分けて渡す。漢字・ひらがな・カタカナは 1 つにまとめ (境目の字詰めが効くように)、記号と数字は隣の区間に合わせる。言語は日本語に固定。結果は 1em を 1 とする長さで持つので、文字の大きさや幅が変わっても作り直さない。文字列とフォントの組でキャッシュする (2 世代。1 世代は 1,024 文字列か 65,536 字形まで)。`letterSpacing` が 0 でないときは合字にしない
- **フォントの選び方**: 文字ごとに「指定のフォント → `HostConfig.fonts` の順 → 内蔵フォント」で、字形を持つものを使う。どれにもなければ指定のフォントの .notdef (□ など)。結合文字と異体字セレクタは、前の文字と同じフォントで扱う。まだ読み込んでいない番号を指定されたら、読み込んである先頭のフォントで代用する
- **行分割**: 和文は文字ごと、欧文は空白ごとの貪欲法。1 行に入らない単語は途中で切る。行末の空白は幅に数えない。禁則は最小の組を追い出しだけで行う: 行頭に置かない (閉じ括弧、句読点、中点、長音、小書きの仮名、繰り返し記号、％ や ℃)、行末に置かない (開き括弧)、「……」「――」は分けない。表は `Chars.scala`。UAX#14・ICU は v2
- **省略**: `textOverflow = Ellipsis` では、`maxLines` で切れた最後の行と、折り返さない設定で幅を超えた行の終わりを「…」に替える。`Clip` は幅で切り落とす
- **縦の位置**: 行の高さは `lineHeight` (px)、0 ならフォントの ascent + descent + 行間。ベースラインは整数の px に載せる (横線がにじまない)。行に入りきらない文字列は、寄せ方によらず行頭から見せる
- **絵の作り方 (境界は 32 px で確定、C10)**:
  - **32 px 未満は濃さの絵**。FreeType の light ヒントで線を画素の格子に合わせ、大きさごと・横の端数 1/4 px ごとに 1 枚作る。その場で作る (1 字 約 0.03 ms)
  - **32 px 以上は距離の絵 (SDF)**。FreeType の `bsdf`、基準 48 px、線の縁から 2 px まで。どの大きさにも同じ 1 枚を使う
  - 24 px でなく 32 px にした理由: 14〜28 px ではヒント付きの濃さの絵のほうが線が締まって見える。距離の絵と輪郭どおりの塗りとの差も、24 px で 3.0〜3.7%、32 px で 2.4〜2.5% と、32 px あたりで頭打ちになる。32 px では見分けがほぼつかない
- **SDF はフレームの外で作る**: 専用のスレッド 1 本が作り (1 字 約 0.7〜1 ms)、できたものを次のフレームの始めに受け取る (1 フレーム 64 字まで)。頼むのは、その字が初めて画面に出たとき。届くまでは同じ大きさの濃さの絵で描くので、字が欠けて見えることはない
- **SDF にすると痩せる字**: 作ったときに等倍で描き直し、濃さの合計がもとの 0.95 に満たない字は、大きくても濃さの絵で描く。48 px で線が 1 画素に満たない字がこれにあたる (Noto Sans JP の太さ 100 ではほぼ全部、400 では数 %)
- **レイアウトとのつなぎ (v0.15)**: Yoga が使える幅を示し、こちらは折り返した大きさ (px に切り上げ) を答える。1 つの語が入りきらなければ、その語の幅まで広げて組み直す。描くときも、丸める前の同じ幅で折り返すので、測ったときと行の分け方が変わらない。`alignItems = Baseline` では 1 行目のベースラインを揃える。字の大きさが変わりうるとき (フォントを読み込んだとき) は、すべて測り直す
- **字形の板**: 1024 px の R8 を最大 16 枚 (配列テクスチャ。最初は 4 枚)。2 種類の絵を同じ板に混ぜて詰める。足りなくなったら、いちばん長く使っていない板を 1 枚まるごと空にする。描いている画面が使う板は空にしない。1 画面で 16 枚を超えたときは、入らない字を描かずに `LimitExceeded` で知らせる
- **フォントの登録**: 名前は `HostConfig.fonts` で先に決め、中身は `Solfege.setFont(名前, データ, 太さ)` で渡す。TTF / OTF と、太さの軸を持つ可変フォント。壊れたファイルは `TextFailed` で断り、前のフォントを使い続ける。ASCII と「…」だけの内蔵フォント (M PLUS 1p から抜き出した 21 KB) は常にあり、§15.3 の表示に使う
- **ライセンス**: 同梱してよいのは OFL のフォントだけ。内蔵フォントの元に Reserved Font Name が無いことと、元のファイルから作り直して同じバイト列になることを CI で確かめる
- 縦書きは v1 非対応

## 8. 入力ルーティング

v0.14: I4 で確定した形に書き直した。実装は `solfege-game` の `InputRouter` (振り分け)、`HitTest` / `FocusSpots` (対象選び)、`Scroller`、`InputQueue`。

- **入力の形**: ゲームは OS から届いたものを `Input` (Move / Down / Up / Leave / Wheel / KeyDown / KeyUp / AppFocus) にして渡す (渡し方は §5.3)。座標は UI サーフェスの論理ピクセル、符号とキーの番号は sokol_app と同じ。位置として扱えない値 (NaN など) は直前の位置のまま、ホイールの量なら 0 とする。ゲームパッドは v2 でここに足す
- **ヒットテスト**: 描いた順の逆に、手前の層・後の子から調べる。当てる相手は、いま画面に出ているレイアウト (変わるのは `endFrame` の中だけ)。切り取られて見えない部分、`display = none`、完全に透明な要素 (載せると現れるものを除く) には当たらない。見た目もハンドラも持たない入れ物と、ただの文字は素通しする。`pointerEvents = none` は子孫へ引き継ぎ、`auto` と書いた子孫から戻る (CSS と同じ)
- **UI が使ったか (consumed)**: 次のどれかに当たる入力は UI のもので、ゲームでは使わない
  1. ハンドラが受け取った (`.passive` を付けたものは数えない)
  2. 地・枠・画像があるか操作を受ける要素の上 (ハンドラがなくても、後ろのゲームには渡さない)
  3. `disabled` の要素の上 (押せないが、後ろにも通さない)
  4. モーダルが開いている間の、ポインタとキーのすべて
  5. UI が押したのを受け取ったボタン・キーの続き
- **押したのを受け取った側が、離したのも受け取る**: ゲームが始めたドラッグは、UI の上を通ってもゲームのもの (hover も変わらない)。UI が受け取ったボタンは、外へ出ても離すまで UI のもの。ウィンドウの外へ出たら、いま離してもクリックにはならないので、押した見た目は戻す。押したまま戻って離せばクリックになる (v0.15)。キーと、押し続けている間の繰り返しも同じ。UI が止まっても作り直されても、この決まりは変わらない。離したことが届かないまま同じボタンが押されたとき、ウィンドウが後ろへ回ったとき、押している要素が消えるか `disabled` になったときは、操作を取りやめて `PointerCancel` を送る
- **配信**: capture → target → bubbling、`stopPropagation` は wasm 側。Enter / Leave / Focus / Blur / Scroll / Layout はその要素だけに届く。**対象か祖先に受け取るハンドラがなければ wasm を呼ばない**。hover などの見た目は host が決めるので (§6)、載せただけのフレームは wasm の計算が 0 になる
- **クリック**: 左ボタンを押した要素と離した要素の両方を含む、いちばん内側の要素への `Action(Activate)`。ボタンの中の文字を押して枠の上で離しても、ボタンのクリックになる。続けて押した回数は、同じ要素の 4 px 以内を 400 ms 以内に押すと増える
- **フォーカス (A5)**
  - Tab は木の順、Shift+Tab は逆順に移る。フォーカスできる要素が画面にあれば、Tab は UI のもの
  - 方向キーは、その向きの正面 (左右に 45 度まで) にあるもののうち、中心どうしがいちばん近い要素へ移る。正面になければ、その向きの側でいちばん近い要素。それもなければ、外側のスクロールする入れ物を 48 px 動かす
  - Enter と Space は `Action(Activate)`、Esc は `Action(Cancel)`。Esc を受け取るハンドラがなければ、示しているフォーカスを消して、キーボードをゲームに返す
  - Esc は、いちばん内側で `onCancel` を持つ要素 1 つだけに届く (v0.16)。窓の中に別の窓を開いても、1 回の Esc で両方が閉じることはない
  - **画面に示すフォーカスと、示さないフォーカスを分ける** (CSS の `:focus-visible` にあたる)。Tab・方向キー・wasm の指示で移ったものだけを示す。マウスで押しただけのフォーカスは示さず、Enter や方向キーをゲームから奪わない
  - 示すときは host が枠を描く (白 2 px の外側に暗い 1 px、手前の兄弟に隠れない)。`focus` の見た目を自分で決めている要素には描かない。移った先が入れ物の外なら、見えるところまでスクロールする
  - Ctrl / Alt / Super を伴うキーには、決まった働きをさせない (ゲームのショートカットに使うため)
- **キー**: フォーカスのある要素に届き、祖先へ伝わる。フォーカスがなければ開いているモーダル。どちらもなければ UI には送らない
- **層とモーダル (A5/B6)**: ルートは固定 3 層 Base / Popup / Tooltip。Popup 層の直下の要素に `modal` を付けると、それより奥の要素とゲームは操作を受けない。モーダルより手前に出ているもの (上の Tooltip 層と、同じ層で後から足した要素) は押せるが、フォーカスはモーダルの中に残る。押している間に画面が変わっても、この範囲は変わらない (v0.15)。モーダルは重ねられる。開くとフォーカスが中へ移り (キーボードで開いたら最初の要素を示し、マウスならキーが押されるまで示さない)、閉じると開く前の要素へ戻る。ゲームが topic で開いたモーダルは、キーを連打している最中かもしれないので、最初の要素を示さない (負けた瞬間に押していた Space で、結果の画面のボタンが押されるのを防ぐ)。示してよい画面では、UI が `NodeRef.focus()` で頼む (v0.16)
- **ポインタキャプチャ (A5)**: `CAPTURE(id, on)`。ボタンを押している間だけ効き、外へ出てもその要素に届き続ける。すべてのボタンを離すと解ける
- **ホイール (A11)**: 1 目盛り = 72 px、1 行 = 24 px、ピクセルはそのまま、に換算する。Shift を押しながらの縦は横になる。ハンドラが使わなければ、内側の入れ物から順に、その向きにまだ動けるものを動かす
- **スクロールの動き (§16 F3)**: 位置は host が持つ。目盛りと行では行き先だけを先に進め、見えている位置は残りの距離に比例した速さで追いつく (残りが 1/e になるまで 70 ms。フレームの間隔が変わっても同じ動き)。ピクセル単位で届くもの (タッチパッド) はその場で動かす。ポインタが止まっていても、下に来た要素の hover は変わる
- **入力キュー (F1)**: 上限は既定 1024 件。いっぱいになったら、ボタンやキーに挟まれた区間ごとに、移動は最後の 1 つ、ホイールは単位と修飾キーごとの合計に畳み、畳んだ件数を `QueueOverflow` で UI に知らせる。ボタンとキーは捨てない (押しっぱなしになる)。それでも空かなければ受け取りを断る (§5.3)
- **フレームの終わりに気づいたこと**: 木とレイアウトが変わった後で、ポインタの下・フォーカス・押している要素を選び直す。見た目は同じフレームで変わり、UI への知らせ (Enter / Leave / Focus / Blur / Scroll / Layout など) は次の `beginFrame` で送る
- **sokol_app からの変換 (v0.16)**: `SappInput.of(…)` が、sokol_app のイベントの数値を `Input` に変える (文字・タッチ・大きさの変化など、UI の入力でないものは `None`)。ホイールは両 OS とも 1 = 1 目盛り。本物のウィンドウを OS の側から操作して確かめてある (`i6 window`)。大きさの変化は `resize` で知らせる。最小化している間も sokol_app は前の大きさを答え、フレームを呼び続ける。最小化するとフォーカスも失うので、ゲームを休ませるきっかけは `AppFocus(false)` だけで足りる。`sglue_swapchain().invalid` のフレーム (OpenGL と Direct3D 11 では起きない) は、レンダーパスを始めず、UI の計算だけを続ける
- **文字入力 (A20/B3)**: IME と本格テキスト入力は v1 非スコープ。`CHAR(codepoint)` イベント種別と「フォーカス要素が文字入力を受ける」IR フラグのみ予約

## 9. セキュリティと脅威モデル

- 脅威モデル: ゲームが読み込むUIモジュール (将来のMOD) がホストを壊さないこと
- wasm側: capability最小import、WASI無効、StoreLimiter/epoch/fuel
- host側デコーダの上限: ノード数/ツリー深さ/文字列長/1フレームのパッチ数。超過と範囲外Idはエラー。AtlasRef/フォントはhost登録IDのみ (wasmからパス指定不可)
- **パッチ検証の不変条件 (A10、違反は §15.3 の Faulted と同等)**: Id 一意・世代一致・親が存在し自己や子孫でない (循環禁止)・index ∈ [0, 子数]・REMOVE は子孫ごと・Add 前の Set* 禁止・propId は既知で型と範囲が正しい・浮動小数は有限かつ |v| ≤ 1e6 (NaN/Inf は Yoga に渡さない)・文字列は正当な UTF-8 (不正は置換せず拒否)
- **既定上限 (Config で変更可、A10)**: ノード 10,000、深さ 64、1フレームのパッチ 20,000、host コールバック呼び出し 50,000、emit_event 256/フレーム (kind 空間: 0x0000–0x0FFF はフレームワーク予約、0x1000〜 はアプリ定義。host は Config の allowlist のみ受理)、文字列 4KiB、状態 payload 4KiB
- デコーダのfuzzをI1から (v0.11: 済み。`solfege-ir` のデコーダと保持型ツリーに壊したパッチ列を与える単体の fuzz、本物の wasm にでたらめな入力と状態を送り続ける fuzz の 2 段で、CI に入っている)
- `.cwasm` は信頼境界: exe埋め込み時にSHA-256検証、不一致・デシリアライズ失敗でJITへフォールバック (N6 確定済み: フルビルドのため JIT フォールバック有効)。.cwasm は host 本体と同じ Engine 設定 (epoch/fuel/GC等) とベースライン CPU 機能で、ビルド工程が生成する (CI の実行機依存にしない)。v0.11: SHA-256 は C で計算し、CPU の SHA 命令があれば使う (7 MB で 5 ms。命令なしの経路は 30 ms、Scala で書いた実装は 43〜49 ms かかり読み込みの予算 20 ms を単独で超えた)
- **SHA-256 検証の意味 (A17)**: 埋め込み .cwasm のハッシュ検証は exe 自体を改変できる攻撃者には効かない。検証対象は外部ファイルのキャッシュと将来の外部モジュールのみとし、埋め込み分の保護は OS のコード署名に任せる。v0.16: 埋め込んだ分も照合は続ける。化けたファイルに気づいて `.wasm` に切り替えるためで、費用は起動のとき 1 回だけ
- **読み込みにかかる時間 (v0.16)**: I0a で決めた 20 ms (Hello wasm のとき) には届かない。起動と同じく新しい Engine に読むと、I1 の UI (`.cwasm` 6.9 MB) で p50 22.6 ms、見本のゲームの UI (8.7 MB) で p50 31〜43 ms かかる (手元、SHA 命令あり。ほかの機械では 19〜34 ms)。照合が 7〜10 ms (SHA 命令の無い CPU なら 37〜52 ms)、残りの大半は wasmtime が GC の型を登録する時間。Scala.js はすべてのクラスの型を 1 つのまとまりとして出すので、約 5,000 個を一度に登録する。I1 で書いた 13.4 ms は、同じ Engine で 2 回目以降に読んだ値だった。予算の扱いは §12
- **照合に落ちたとき (v0.16)**: 一緒に入れてある `.wasm` をその場でコンパイルして続ける。見本のゲームで 2.7 秒かかり、その間メモリを最大で 1 GiB 近く使う (844〜1,017 MiB)
- v1は自前UIのみで署名なし。外部wasmはv2で wsc/Ed25519+SHA-256

## 10. ビルド・配布・ターゲット・ライセンス

- sbt crossProject。`solfege-ui` は Scala.js 1.23 で `moduleKind := WasmModule` (bare)
- **v1ターゲット2環境 (v0.11)**: Linux x86_64、Windows x86_64。macOS arm64 は v1.1 で署名・公証付き配布を目指す (2026-12-15 採決、`docs/review/2026-12-15-macos-v1-decision.md`。実機が無く I0c を確かめられないため)。Linux arm64 / Windows arm64 は v1 非対象・v2 以降で再検討 (CI・実機検証コストのため。「不可能」とは書かない) (B2/W2: 「Scala Native の aarch64 非対応」は未確認のため根拠にしない)
- wasmtime は**フルビルド (JIT可) で確定** (N6、2026-12-13 採決「推奨案で」)。静的lib肥大 (数十MB) は受け入れる。runtime-only は不採用。§9 の JIT フォールバック記述はこのまま維持 (A12: runtime-only 検討の残滓を削除)
- **公証 (N7、v1.1)**: deserialize した .cwasm の実行にも実行可能メモリ権限が要る見込み (v0.9 机上調査、round5 C8)。Engine 設定は差し替え可能にしておき、Pulley (インタプリタ、実行可能メモリ不要) を非常口として残す。Pulley は v51 で WasmGC を含めて動くが、C6 の自前コアでは Cranelift の約 9 倍遅い (round5 実測) ため本線にしない
- 配布: 単一exe = ゲームバイナリ + 埋め込みwasm (.cwasm優先+SHA-256検証) + wasmtime
- **`.cwasm` を実行ファイルに入れる手順 (v0.16)**: ゲームのビルドの途中で `solfege-precompile <main.wasm> <出力先>` が動き、`.cwasm` と、それを `.wasm` と一緒に実行ファイルへ入れる C のソース (`.incbin`。SHA-256 の値も持つ) を書く。道具は host と同じコードで Engine を作るので、設定が食い違わない。`build.sbt` では `embedUi(UI のプロジェクト)` をゲームに付けるだけでよい。ゲームは `Launcher.startEmbedded(cfg)` で起動する。CPU は x86-64 の標準の命令だけを使うので、ビルドした機械に依存しない
- **要る共有ライブラリ (v0.16)**: Linux は glibc・libstdc++・libGL・libX11・libXi・libXcursor。Boehm GC は入っていない環境が多いので、実行ファイルに入れる (`deps/link`)。C++ の標準ライブラリは OS のものを使う (GPL-3.0 + 例外なので、依存は全 permissive のみの決まりに合わない。GPU のドライバも同じものを読み込む)。求める版はビルドした環境で決まるので、対象にするいちばん古いディストリビューションでビルドする (Ubuntu 24.04 でビルドすると glibc 2.38 以上)。Windows は OS の DLL (Windows 10 以降) と Microsoft の C++ ランタイム (`MSVCP140`・`VCRUNTIME140`・`VCRUNTIME140_1`)
- **(v1.1)** macOS は署名・公証付きで配布する (B1、v0.11 で v1.1 へ)。公証済みバイナリでの wasmtime 動作 (.cwasm ロード/JIT) は I0c ゲートで確認 (C8)。**entitlement の第一候補は `com.apple.security.cs.allow-unsigned-executable-memory`** (v0.9、机上): wasmtime v51 はコード領域を MAP_JIT なしの mmap + mprotect で作り、MAP_JIT 対応は issue #11989 で未マージ。`allow-jit` は MAP_JIT 領域を 1 つしか許さないため、モジュールごとにコード領域を作る wasmtime には合わない。I0c で実機の公証済みバイナリで確かめ、`allow-jit` に寄せられるかは上流の MAP_JIT 対応を待って再評価する
- 外部 UI モジュール (MOD) は v1 では許さない (B5): wasm はゲーム作者がビルド時に同梱するもののみ。署名付き MOD は v2。`solfege_abi_version` は v1 から export する
- **ライセンス: LGPL-3.0-only** (静的リンク時のソース提供義務はSolfege部分にかかることをREADMEに明記)
- 依存は全permissive (NOTICEに一覧): sokol=zlib、Yoga=MIT、HarfBuzz=Old MIT、FreeType=FTL、wasmtime=Apache-2.0+LLVM例外、Scala.js/Native=Apache-2.0、フォント=OFL
- 命名: Solfege / repo `solfege` (SHA-256 object format) / パッケージ `solfege.*`

## 11. テスト戦略とインクリメント (リスク順)

| Increment | 部品 | テスト/合格条件 |
|---|---|---|
| I0a | 数値のみHello wasmのwasmtime往復 | 往復決定性、制限下trap、クラッシュ耐性、wasm-objdumpでexport/import/wasm-features検証 (GC + function-references + exceptions + tail-call、memory なし、start 関数あり)、ビルド成立 = **wasm 側 Scala 3.10.1 以上 (境界 `solfege-ui-abi` のみ 2.13.18) + Scala.js 1.23.x + sbt 2.1.x、host 側 Scala 3.10.1 + Scala Native 0.5.13** (v0.9、round4/5 で確認済み)、import は solfege モジュール分のみ (C4/W7)、**数値目標 (F7改訂, A1, v0.9)**: スカラー往復 ≤2µs/回 (100万回平均)、route (a) 1000パッチ ≤0.15ms (C1、実測 0.006ms)、.cwasm deserialize ≤20ms、Hello wasm ≤1MB (実測 47KB)、100万フレーム soak で GC ヒープ増分 ±5% 以内、trap復旧完了 ≤50ms、fuel両方有効 vs epochのみ の比較 (N9) **v0.10: 完了、全項目合格** (`docs/increments/2026-12-14-i0a.md`、ABI 検証の方法は §19) |
| I0b | Airstream 17.2.0 のbare WasmModuleリンク試験 | **確認のみ** (A9/B4: 自前コアが本線、予測は失敗)。二値で記録し、失敗箇所一覧は docs/increments/ へ。**round4 で先行実施済み: リンク不可** (C5) |
| I1 | 最小IR契約 + route (a) の実測確定 | ラウンドトリップ、コンパイル時契約違反デモ、デコーダfuzz開始、route (a) を実際の op 表で再計測。あわせて §17 の数値表の確定、循環 soak の CI 化、`recycleUi()` (v0.10) **v0.11: 完了** (`docs/increments/2026-12-23-i1.md`、Linux x64 / Windows x64)。v0.16 で訂正: I0a から引き継いだ `.cwasm` の読み込み ≤20 ms は、起動と同じ条件で測ると届かない (§9)。ほかは合格 |
| I2 | 最小描画 (sokol四角) | ピクセルスモーク、バックエンドごとのゴールデン画像+許容閾値 **v0.12: 完了、全項目合格** (`docs/increments/2026-12-23-i2.md`、Linux x64 = OpenGL / Windows x64 = Direct3D 11) |
| I3 | 日本語テキスト | CJKシェーピング既知答案 + ハイブリッド方式ゴールデン **v0.13: 完了、全項目合格** (`docs/increments/2026-12-23-i3.md`、境界は 32 px) |
| I4 | M0 ボタン往復 | 入力→イベント→差分→描画スモーク **v0.14: 完了、全項目合格** (`docs/increments/2026-12-23-i4.md`、Linux x64 / Windows x64) |
| I5 | M1 Yoga統合 | 回帰テスト一式、冪等性プロパティテスト (差分適用=全置換) **v0.15: 完了、全項目合格** (`docs/increments/2026-12-23-i5.md`、Linux x64 / Windows x64) |
| I0c (v1.1) | 公証・配布環境の検証 (B1/B2)。v0.11: macOS とともに v1.1 の入口へ | 公証済み macOS バイナリで wasmtime 起動・.cwasm ロード・JIT が動くこと、entitlement 最小構成の確定、Scala Native の Windows ARM64 実状況、Steam 配信での公証要否 (C8) |
| I6 | M2 実ゲーム接続 | フレームバジェット実測 **v0.16: 実施済み** (`docs/increments/2026-12-23-i6.md`、Linux x64 / Windows x64)。見本のゲーム (`examples/i6/`) につないだ。予算に届かない項目があり、採決待ち (§12)。実物の GPU では未計測 |

- 決定性: wasm側の時計/乱数はimport注入。決定性テストはfuelで制御 (epochは非決定)
- 時間を測る検査は 2 通りに分ける (v0.11): 手元の計測では予算を合否に使い、共有ランナーの CI では値を記録するだけにする (`SOLFEGE_PERF=report`)。CI の合否は動作の正しさで決める
- この他: 障害注入、soak、スキーマ不一致エラー、GPU-less CIレンダーパス、.cwasm不一致フォールバック
- 結果は `docs/increments/` に実測値つきで記録
- 公開時規約 (coverage≥90%、mutation≥70%、fuzz) はフレームワーク化段階で全面適用

## 12. パフォーマンス予算

- 4シナリオ (idle / hover / HUD 100ノード / トランジション中) ごとに p99 を計測して予算化。idleフレームはwasm呼び出しをスキップするのでほぼ0
- 予算表暫定値 (A14、C13で確定): idle 0ms、hover ≤0.2ms、HUD 100ノード更新 ≤0.8ms (内訳: wasm 0.2 / パッチ適用 0.1 / レイアウト 0.2 / Scene 0.2 / アップロード+描画 0.1)、transition 中 ≤0.3ms (host のみ)。p99 で評価
- bench ハーネス (A11: v0.3 §17.11 から復元): clock_gettime MONOTONIC、p50/p99、フェーズ分離、固定シーン。GPU-less CI は Linux のソフトウェア GL (llvmpipe 等) を golden 正本とし、Windows は閾値つきスモークのみ。ロジックテストは sokol dummy backend (A18)。**v0.12**: 描画の検査は 4 段にした。(1) 位置ごとの期待色 (スモーク)、(2) バックエンドごとのゴールデン画像 (成分の差 2 まで、違ってよい画素 0.05%)。Windows も WARP の画像を持ち、互いの画像とも見比べる、(3) 図形を 1 つずつ CPU で塗る参照実装と、でたらめな場面の比較、(4) sokol 自身の検査と GL のエラーが 0 件。ロジックのテストは dummy backend の代わりに JVM の偽の GPU (`Gfx` の実装) で行う
- **部品ごとの先行実測 (v0.9、round5、Linux x86_64 の CPU のみ。予算表は I6 まで変えない)**: HUD 100 ノード相当で、wasm (自前コアの素朴実装) 全行更新 p50 0.9 ms / p99 1.3 ms (予算 0.2 の 4〜6 倍)、数値のみの束縛なら p50 0.10 ms。Yoga (211 ノード) は 1 テキストだけ dirty で p50 0.065 ms、全体再計算 p50 0.46 ms (予算 0.2)。HarfBuzz で 100 行シェーピング p50 0.115 ms。sokol GL の CPU 送出 (2000 クワッド、アトラス更新 10 グリフ) p50 0.22 ms。予算を守るには下の設計規約が要る
- **予算のための設計規約 (v0.9)**: (1) 自前コアは数値の束縛を基本とし、文字列はフレームごとに作らない (書式化はキャッシュ、配列なし UTF-8)、(2) Yoga は増分レイアウト前提 (全体再計算は画面遷移時のみ)、(3) シェーピング結果は文字列キャッシュ必須 (§7)、(4) SDF 生成はフレーム外 (§7)、(5) 全行が同時に変わる HUD は予算外として I6 で別シナリオ扱いにするかを決める、(6) 画面に出すだけの文字は、短くても `Topic[Utf8Text]` で配る (v0.13、§16。v0.16: 出入りするお知らせで、`String` の約半分の時間)、(7) 毎フレーム動く要素は `Absolute` と `left` / `top` の px で動かす (v0.16、§6.1)
- **I1 の実測 (v0.11、`docs/increments/2026-12-23-i1.md`)**: HUD 100 ノードがすべて変わるフレーム (121 パッチ) で wasm p99 0.096 ms (予算 0.2)、検証と適用 p99 0.017 ms (予算 0.1)。全行が同時に変わっても予算内なので、(5) の別シナリオ扱いは不要になった。大きな画面を 1 フレームで開く時間は 1 ノード約 6 µs で、840 ノードなら p50 5.4 ms / 最大 8.4 ms (フレーム deadline 20 ms の内)。これを 0.8 ms の予算に収めることは求めない (画面遷移の 1 フレームだけの費用)
- **I2 の実測 (v0.12、`docs/increments/2026-12-23-i2.md`)**: HUD 100 ノードがすべて変わるフレームで、絶対配置 p99 0.037 ms、Scene p99 0.041 ms、アップロードと描画命令を合わせて p99 0.02 ms 未満、`beginFrame` から `draw` までの合計 p99 0.130 ms (文字・Yoga・入力はまだ無い)。描画命令は、CPU で描くドライバだと頂点の計算が混ざるので、命令を捨てるドライバ (`GALLIUM_NOOP=1 GALLIUM_THREAD=0`) で測る
- **I3 の実測 (v0.13、`docs/increments/2026-12-23-i3.md`)**: HUD 100 ノードがすべて変わるフレーム (文字 40 個のうち 20 個は文字列、20 個は色) で、`beginFrame` から `draw` までの合計 p50 0.14 / p99 0.34 ms。p99 の内訳は wasm 0.16 / 適用 0.03 / レイアウト 0.10 / Scene 0.11 ms (命令を捨てるドライバ)。CPU で描くドライバと同じ CPU を取り合うと、レイアウト 0.17・Scene 0.18 ms は予算内に残るが、wasm は 0.29 ms で予算 0.2 を超える (I6 で実際のゲームと一緒に測って判断する)。初めて出る字の濃さの絵は 1 字 約 0.03 ms、整形は 1 字 約 0.1 µs
- **I4 の実測 (v0.14、`docs/increments/2026-12-23-i4.md`)**: 100 ノードの HUD で、ポインタが毎フレーム別の要素へ移るときの合計 p99 0.05 ms (予算 0.2)、100 ノードすべての色が移り変わっている間の合計 p99 0.05 ms (予算 0.3)。どちらも wasm は 1 度も呼ばない。押して離すのを wasm が受けて字を書き換えるフレームは p99 0.07 ms
- **I5 の実測 (v0.15、`docs/increments/2026-12-23-i5.md`)**: フレックスボックスで並べた HUD 100 ノードがすべて変わるフレームで、合計 p50 0.14 / p99 0.18 ms (予算 0.8)。p99 の内訳は wasm 0.05 / 適用 0.01 / レイアウト 0.11 / Scene 0.05 ms (命令を捨てるドライバ)。CPU で描くドライバと CPU を取り合っても、wasm 0.08・レイアウト 0.14 ms で予算内。800 ノードの一覧の 1 行だけが変わるフレームは p99 0.26 ms (うちレイアウト 0.17)、一覧のスクロールは p99 0.15 ms (wasm は呼ばない)、スライダーのドラッグは p99 0.08 ms。画面を開くフレームは最大で、100 ノード 2.2 ms、800 ノード 6.9 ms
- **I6 の実測 (v0.16、`docs/increments/2026-12-23-i6.md`)**: 見本のゲームの戦いの画面 (165 ノード。名札・数字・体力が毎フレーム変わり、お知らせが 30 フレームに 1 回出入りする) を、命令を捨てるドライバで 5,000 フレーム。同じ計測を 8 回くり返したときの幅で示す。使った機械は I1〜I5 のときより遅い (I5 の実行ファイルをそのまま動かすと、p50 が 1.3〜2.5 倍、p99 が 2.2〜4.3 倍になる)

| 場面 (p99) | 予算 | 実測 (8 回の幅) | |
|---|---|---|---|
| idle (変化なし) | 0 ms (検査は 0.05) | 0.008〜0.028 ms | 届く |
| hover | 0.2 ms | 0.11〜0.16 ms | 届く |
| transition 中 | 0.3 ms | 0.08〜0.13 ms | 届く |
| 戦いの合計 | 0.8 ms | **0.65〜0.90 ms** | **境目** (8 回のうち 3 回が超えた) |
| 　うち wasm | 0.2 ms | **0.31〜0.40 ms** | **届かない** (値だけが変わるフレームなら 0.10〜0.14 ms) |
| 　うち 検証と適用 | 0.1 ms | 0.03〜0.05 ms | 届く |
| 　うち レイアウト | 0.2 ms | **0.17〜0.25 ms** | **境目** (8 回のうち 4 回が超えた) |
| 　うち Scene | 0.2 ms | 0.08〜0.13 ms | 届く |
| 　うち アップロードと描画 | 0.1 ms | 0.02〜0.05 ms | 届く |

- **予算の確定 (A14/C13) は採決待ち (v0.16)**: 届かないのは、上の表の wasm の内訳と、`.cwasm` の読み込み ≤20 ms (§9)。戦いの合計とレイアウトは境目。どれも値は変えず、検査は不合格のままにしてある。ほかの機械 (2.3 GHz の仮想マシンで 5 回、GitHub の Linux のランナーで 3 回) では、合計 (p99 0.28〜0.73 ms) とレイアウト (0.06〜0.17 ms) はすべて予算の内で、wasm は 0.16〜0.32 ms だった (8 回のうち 6 回が超えた)。実物の機械での計測 (`i6 bench --hardware`、`i6 play --seconds 60`、`i6 start`) を見てから決めるのがよい。いまの実測からの提案は次のとおり (ほかの機械の 8 回はすべてこれに収まる。上の表の機械では、これでも超える回がある)
  - 合計 0.8 ms は変えず、内訳だけを wasm 0.35 / 適用 0.05 / レイアウト 0.2 / Scene 0.15 / アップロードと描画 0.05 に配り直す
  - `.cwasm` の読み込みは起動のとき 1 回だけなので、≤50 ms (SHA 命令のある CPU) にする
- **文字の検査 (v0.13)**: 描画の 4 段に加えて、(1) 整形の答案 (別の版の HarfBuzz とフォントの表から作り、repo に置く)、(2) 描いた画素と、別の実装 (stb_truetype) が輪郭の面積どおりに塗ったものとの比較、の 2 つを行う

## 13. 机上決定事項

- wasmホスト: wasmtime C API (wasmtime.h) をScala NativeからC FFI (先行事例として scala-wasm-isolated の issue を参照。#9 の番号は第2回精査で未確認と指摘されたため出典注記つき)
- 差分転送: route (a) に確定 (v0.9、§5.2。(b)/(c) は削除、旧リングバッファ決定は廃案、§20.4)
- 署名: v1なし、v2でwsc/Ed25519
- 縦書き/マルチウィンドウ/WebGPU/subpixel/DPR>1/DSL/IME/アクセシビリティ本格対応: v2以降
- GC: none または Boehm 固定
- 実証待ち: P14 (予算実測) は I6 で済み、実物の GPU での計測が残る。P13 (I0a/I0b) と P15 (転送コスト実測、I1) は済み

## 14. best-of マップ

GPUI=3フェーズ/Sceneバッチング、egui=呼び出し形API、iced=Elmアーキテクチャ、Slint=DSL/アクセシビリティ、Dioxus=細粒度signals/hot reload、Tauri=capability、Flutter=ツリー差分、Compose=細粒度リアクティビティ、Unity UI Toolkit=3層分離、Unreal Common UI=入力レイヤー化、Godot=テーマ一元管理、Gameface=バッチング/スタンドアロンプレイヤー、RN Fabric=JSI同期。原則: 思想は参考にするが依存はpermissiveのみ

## 15. 運用上の決定

### 15.1 スレッド
- wasmはゲームのメインスレッドで同期実行。Storeはスレッドローカル (別スレッドはv2)
- epochタイマーは **C側スレッド** で回す (Boehm GC配下でScalaヒープに触れない)
- host コールバックの hot path は `wasmtime_func_new_unchecked` / `wasmtime_func_call_unchecked` 系を最初から使う (存在と効果は C1 で確認) (A15)

### 15.2 エラー
- 公開APIは全て `Result[SolfegeError, A]`。C FFI境界にpanicを伝播させない
- **SolfegeError の全列挙 (A11、v0.11 で確定)**:

| エラー | 番号 (v0.13) | いつ | UI を作り直すか |
|---|---|---|---|
| InitFailed(reason) | 1 | エンジンやモジュールの用意、export の型の照合、`set_config` / `init` の失敗 | しない (何度やっても同じ) |
| AbiMismatch(host, wasm) | 2 | `solfege_abi_version` が合わない | しない |
| ConfigInvalid(field, reason) | 3 | `HostConfig` の値が範囲外 | しない |
| BridgeOverflow(patches) | 4 | full snapshot 自体が上限を超えた (A6) | しない |
| InvalidPatch(code, op, id) | 5 | 差分が §9 の不変条件に反した | する |
| LimitExceeded(what) | 6 | host 側の上限 (topic の大きさ、1 画面に出せる字形の数など) | — |
| LayoutFailed / TextFailed(font, reason) / GfxFailed | 7 / 8 / 9 | レイアウト・テキスト・描画の失敗 | — |
| InvalidState(expected, actual) | 10 | 呼ぶ順序の誤り | — |
| Shutdown | 11 | 終了後の呼び出し | — |
| UiFault(kind, detail) | 20 / 21 / 22 / 100 + trap code | wasm の呼び出しが失敗した。kind は §15.3 の 4 分類で、番号は順に Scala 例外 / wasmtime_error / host 側上限 / wasm trap | する |
| UiGivenUp(last) | 原因の番号 | 60 秒以内に規定回数を超えて止まった | しない (フォールバック表示) |

番号は「UI unavailable (code N)」に出すもの (`displayCode`)。利用者の報告から原因を引けるように、後から変えない

- 旧 TrapRecovered は廃止 (v0.11)。UI の停止と復旧は公開 API の戻り値ではなく `onUiFault(error, restartsLeft)` で知らせ、`endFrame()` はそのフレームの失敗を返す。UI の中で捕まえた例外は `onReport` に届き、UI は動き続ける

### 15.3 trap復旧
- Moduleは再利用、Store/Instanceは作り直す。trap 検出時は状態機械を Idle へ強制遷移し、未配信の出力バッファを破棄する (F2)。v0.14: 溜まっていた入力は捨てず、UI が使わなかったものとしてゲームに返す (入力を失うと、ゲーム側でキーが押しっぱなしになる)
- **作り直しをまたいで引き継ぐもの (N2/V7、v0.14)**: 安定キー (`key`) が一致する要素の、スクロール位置とフォーカスだけ。ポインタキャプチャ・押している操作・進行中の transition は破棄する。hover は新しい画面で選び直す。計画的な作り直し (`recycleUi()`) も同じ。新しい UI には、最初の画面が出た次のフレームで、今のフォーカスの場所とウィンドウが後ろにいることを知らせ直す
- **復旧の数値と手順 (A8)**: 再起動は 60 秒の窓で最大 3 回、待ち 0 / 1 / 5 秒 (壁時計)。超えたら恒久フォールバック (host 内蔵の静的 Scene で「UI unavailable (code N)」を表示、wasm 非依存。内蔵フォントも OFL の最小フォントを同梱、W6。v0.13: 実装済み。N は §15.2 の番号で、無限ループなら 110)。init 時の trap も回数に数える。`onUiFault(SolfegeError, restartsLeft)` をゲームへ通知し、UI 不在中の入力は全てゲームへ素通し (consumed=false)。復旧後の初回フレームは full snapshot + 全 topic 再 push + 購読再確立
- **エラー分類 (v0.10、round4 C4 + I0a 所見 3)**: host は呼び出し失敗を 4 つに分類する。(1) trap code あり = wasm trap (epoch の INTERRUPT / fuel の OUT_OF_FUEL / STACK_OVERFLOW / ARRAY_OUT_OF_BOUNDS / NULL_REFERENCE など)、(2) code なしの trap = Scala 例外 ("thrown Wasm exception")、(3) wasmtime_error = trap 以外の失敗 (GC ヒープ枯渇 "GC heap out of memory" はここに来る)、(4) host 側上限 (コールバック数・emit_event 数。host 関数が返した trap は error 側で届くことがあるため、host が自分でフラグを立てて判別する)。どれも復旧手順は同じ
- **snapshot の保証 (A6)**: wasm は保持型ツリー (ノード表) を持ち、バインディングは表とパッチの両方を更新する。snapshot は表の走査で生成。staging が上限超過ならそのフレームを破棄して次 begin_frame に full 要求を立てる。snapshot 自体が上限を超えたら BridgeOverflow (致命、Faulted 扱い) で再要求しない
- **GC 循環リーク対策 (A16、v0.10 で I0a 実測により確定)**: wasmtime の collector は C API から固定できず、既定の collector は**循環参照を回収しない** (I0a 所見 1: 互いを参照する 2 オブジェクトを 10 組/フレーム作ると 6,383 フレーム、約 106 秒で StoreLimiter 32MiB を使い切る。片方向参照なら 20 万フレームでも溢れない。枯渇の直前は GC が重くなり deadline の trap が先に来る)。対策は 3 つとも必須: (i) 自前コアと wasm 側コードは**循環参照を作らない** (双方向が要る箇所は片方を数値 Id の表引きにする。dispose で参照を切るだけでは不十分とみなす)、(ii) **循環 soak を CI に入れる** (I0a の循環ペア soak と同じ形、StoreLimiter 32MiB 下で 20 万フレーム trap なし)、(iii) 計画的なインスタンス再生成 **`Solfege.recycleUi()` を必須化**する (画面遷移時。状態は topic から復元。I0a の復旧は 0.2〜1.7 ms。v0.11: 実装済み、本物の UI 層で描き直しまで p99 3.0 ms)
- **wasm の GC の費用 (v0.11、I1 所見 1)**: 配布される C API が含むのは遅延参照カウントの collector だけで、コピー型は上流でも未完成 (v51 のソースで確認)。この collector は、割り当てたオブジェクトと**ヒープから読み出した参照**の両方を根の候補として数え、一定数たまるたびに GC を走らせる。費用は触れたオブジェクトの数にほぼ比例し、1 個あたり約 0.35〜0.5 µs。したがって (1) 毎フレームの経路は割り当てを 0 にし、オブジェクトを辿らず数値の表を引く、(2) 組み立ての経路も 1 要素あたりのオブジェクト数を抑える、の 2 つを設計の規約とする
- **wasm の GC が始まる条件 (v0.16、I6 所見 4)**: この collector は、割り当てたときではなく、**まだ一覧に載っていない参照をヒープから読んだとき**にだけ、GC を始めるかを確かめる (v51 のソースと計測で確認)。毎フレーム同じものしか触らず、少しずつ割り当てる画面では、ごみが数万個たまるまで始まらず、一度に 8〜9 ms 止まる。`solfege-ui` は 8 フレームに 1 つ、触っていないオブジェクトを順に読んで、早めに始めさせる (`GcNudge`。同じ場面で p99.9 が 0.5〜0.9 ms になる)。1 回の GC は最も短くて約 0.35 ms かかる (手元) ので、手元の機械では、GC の回は wasm の内訳の予算 0.2 ms を必ず超える
- **`recycleUi()` を呼ぶ所 (v0.16)**: 見本のゲームでは題名へ戻るときに呼ぶ。作り直しと題名の組み立てで p50 2.4〜3.8 ms
- **UI を諦めた後 (v0.16)**: 恒久フォールバックになってもゲームは動き続けるが、遊び続けられるかはゲームしだい。画面のボタンで進めるところ (続ける・もう一度など) には、ゲームが直に受けるキーも用意する
- 復旧後の最初のフレームは全量スナップショットを再送
- wasm内のVar等の状態は失われるので、重要な状態は host側 topic 規約に一本化する (Q3: 数値のみABIでは任意構造を運べないため `snapshot()`/`restore()` は削除)。復旧後は全 topic の最新値を再 push する。復旧前に emit 済みのイベントは捨てる
- ゲーム本体は落とさない (フォールバック表示に切替)

## 16. 描画・テキストの詳細決定

- **fine-grained bindings (I1より前に確定する不可逆決定, Q4賛成)**: ツリー全体のO(N)差分は毎フレームでは無駄なので、Signal更新が直接 SetStyle/SetText パッチを発行する方式を本線に。リストは split で差分化
- パッチの順序不変条件: 親 Add → 子 Add → Set*、Remove は子孫ごと。同一フレーム内の (id, prop) は後勝ちで畳む。バインディングの寿命はノードの寿命に束縛する
- リアクティブ層は自前最小コアが本線 (A9/B4、§3 と同じ)。Airstream 互換 API の最小サブセット (Var / Signal / EventStream / Observer / Owner / split) で書き、I0b はリンク可否の確認のみ
- **ツリー差分との書き分け (F6)**: ノードの生成・破棄・親子関係の変更はツリー差分、既存ノードのプロパティ変更は細粒度バインディング。入れ替えは「破棄+生成」としてツリー差分側に倒す (§19 の記述もこちらに合わせる)
- **スクロールの所有権 (F3)**: オフセットは host が所有し wasm は購読のみ、慣性も host 側で完結、wasm には確定オフセットのみ渡す。v0.14: 慣性は「行き先へ滑らかに追いつく動き」(§8) で、指を離した後も流れ続ける分は OS がタッチパッドの入力として送ってくるので足さない。wasm→host に `SetScroll(id, x, y, animated)` を追加し (N5)、host→wasm の Scroll は絶対オフセットとする。ビューポート/コンテンツサイズは Layout イベントで購読ノードのみに通知
- バッチング: ~~「描画島」をツリー構築時に記録~~ → v0.12: Scene を作るときに重なりを調べ、さかのぼってまとめる (§6)。木の作り方や書く順序に規約を足さずに、同じ効果が得られる
- アトラスVRAM: スプライトアトラスはLRUプール (最終使用フレーム番号管理、既定64MB)。v0.12: 画素は CPU 側に持ち続け、その画像が画面に出るフレームで GPU へ送る。上限を超えたら使っていないものから降ろし、今の画面が使うものは降ろさない。1 画面だけで上限を超えるときは、入らない画像を描かずに `GfxFailed` で知らせる。字形の板はこれと別枠で、最大 16 MiB (§7)
- ゴールデン画像テスト (閾値以下で合格)、冪等性プロパティテスト
- 公開API: `Launcher.start` で作り、`Solfege.beginFrame/topics/endFrame/draw/setAtlas/setFont/recycleUi/shutdown` (v0.12。`setFont` は v0.13)。v0.14: 入力の `injectEvent` / `handleInput` / `takeConsumed` と、面の大きさを変える `resize`。状態の受け渡しは `pushState` ではなく `topics.put(topic, 値)` (最新の値だけが残り、次の `endFrame` で届く)。v0.16: 実行ファイルに入れた UI を起動する `Launcher.startEmbedded` と、sokol_app のイベントを `Input` に変える `SappInput.of`。sbtプラグイン `sbt-solfege` は v1.0 同時公開から外し、v1 は手動ビルド手順で足りる (N14。手順は §10 と README の「配布する」)
- 自前リアクティブコア (I0b失敗時の本線, Q5/F9): Signal/Var/Observer/split に Owner (購読の寿命スコープ。ノード Remove で自動解除しリーク防止)、グリッチフリーな伝播順序 (ダイヤモンド依存で中間状態を見せない)、キー付き split (キーごとに子 Owner)、時間源として begin_frame の `dt` を Ticker で公開 (JSタイマー不可)、ユーザーコールバックの例外で伝播が壊れないこと、を要件に追加する
- **bare wasm にリンクできない標準ライブラリ (v0.15)**: JS と連携して実装されているもの (`math.round` など) は、リンクのときに断られる。JVM の単体テストは通ってしまうので、UI のコードを足したら wasm のリンクまで確かめる。丸めは `math.floor(x + 0.5).toInt` と書く
- **基本ウィジェット (v0.15)**: `panel` / `button` / `checkbox` / `slider` / `progressBar` / `tabBar` / `dialog`。どれも `box` と `text` の組み合わせで、host に専用の処理は無い。だから、書いた指定はどれにも付けられ、後ろに書いたものが既定の見た目より優先する
  - 配色と大きさは `Theme` で決める。場所ごとに `given Theme = Theme.dark.copy(...)` で差し替えられる
  - 値を変えるものは `Editable[A]` (見せる値と、変えたいことの届け先) を受け取る。`Var` はそのまま渡せる。ゲームが持つ値は `Editable(topic の値, v => event.emit(...))` と書く。このとき UI は値を持たず、変えたいことを届けるだけ。届くのは同じフレームの `endFrame` の中なので、表示は、ゲームが次のフレームで topic に入れた値で変わる。ゲームが認めなければ変わらない
  - マウスでもキーボードでも操作できる。スライダーは左右・Home・End を使い、上下と Tab は次の要素へ移るために残す。`dialog` はモーダルの決まり (§8) に従い、Esc で閉じる
- **自前コアの実測 (v0.9、round5 C6)**: グリッチフリー伝播は素朴実装で成立 (ダイヤモンドで中間状態 0 件)。ただし 1 ノードあたり約 1 µs (ジェネリクスと boxing) と文字列生成の GC 停止で HUD 100 ノード予算 0.2 ms を満たさない。数値特化の Var/Signal (Long/Double 専用、boxing なし)、書式化文字列のキャッシュ、配列なし UTF-8 emit を I1 の設計に含める
- **循環参照の禁止 (v0.10、§15.3 A16)**: 自前コアは Signal→Observer と Observer→Signal の双方向参照を作りがちなので、依存グラフを「上流が下流を数値 Id で引く表」で持つ等で、オブジェクト参照の循環を作らない設計にする。I1 の受け入れ条件に循環 soak を含める
- **自前コアの実装方式 (v0.11、I1 で確定)**:
  - グラフのノード・辺・所有スコープ・更新キューは数値の配列で持つ。計算の本体だけがクロージャで、参照してよいのは上流の値と自分の値の入れ物だけ。上流が下流を指すオブジェクト参照は存在しない
  - 数値・真偽・列挙・色・長さ・座標はすべて i64 に詰めて `Array[Long]` に置く (`Bits[A]`)。型の対応はコンパイル時に解決し、値の箱詰めをしない
  - 1 回の更新は「シグナル (深さ順、各 1 回) → 構造の変更 (外側のスコープから) → 束縛と購読」の順。同じフレームで同じ値へ書くエフェクトが何個あっても、下流の計算は 1 回で済む
  - 木の写し・文字列の写しも並列配列。束縛は写しと比べ、変わったものだけを送る
  - 文字列は `fmt"HP $hp / $max"` で組み立てる。固定部分はコンパイル時に UTF-8 の i64 定数へ展開し、数値は桁を直接書く
  - 文章の topic は `String` でも `Utf8Text` でも配れる (並びは同じ)。wasm の `String` は 1 文字ごとに 3 個のオブジェクトを作るので、300 字の文章が毎フレーム変わると GC の停止が 7 ms 前後になる。`Utf8Text` はバイト列のまま画面へ送り、長さによらず数個で済む (停止は最大 0.7 ms)。中身を UI 側で調べたり切ったりするときだけ `String` を使う (v0.13)。短い文字でも同じで、見本のゲームのお知らせ (十数字) は、`Utf8Text` にすると出入りのフレームが半分の時間になった (v0.16)
  - 結果: 数値と文字列の束縛が変わるだけのフレームは wasm の割り当てが **0 回** (I1 で計数して確認)、画面の組み立ては 1 要素あたり約 10 オブジェクト

## 17. ABI詳細 (v0.8: シグネチャ正本、A2)

- **export (host→wasm、すべて数値) の正本**:

| 名前 | 引数 | 戻り | 備考 |
|---|---|---|---|
| `solfege_abi_version` | () | i32 | `major<<16 | minor`。major 一致必須、host.minor ≥ wasm.minor (N4) |
| `solfege_set_config` | (key i32, value i64) | i32 | init 前のみ。key 表は下記 |
| `solfege_init` | () | i32 | 0=OK |
| `solfege_shutdown` | () | — | |
| `solfege_begin_frame` | (dt_us i64, flags i32) | i32 | flags bit0 = full snapshot 要求 (A4) |
| `solfege_event` | (kind i32, target i64, a i64, b i64) | i32 | bit0=consumed。座標は f32×2 を a に格納 (x bits \| y<<32) |
| `solfege_state_begin` | (topic i32, version i32, total_len i32) | i32 | 可変長 payload の開始 (V1解) |
| `solfege_state_chunk` | (a,b,c,d i64) | i32 | 32B/呼び出し、リトルエンディアン、最後は 0 埋め |
| `solfege_state_commit` | () | i32 | 古い version は破棄。end_frame までに commit されなければ破棄 |
| `solfege_push_state` | (topic i32, version i32, a,b,c i64) | i32 | ≤24B のショートカット (begin+chunk+commit と等価、W5) |
| `solfege_end_frame` | () | i32 | bit0=wantsNextFrame、bit1=snapshotComplete (A4) |

- **set_config の key 表 (A11復元+追加)**: §17.2
- **import (wasm→host、モジュール名 `solfege`) の正本**:

| 名前 | 引数 | 戻り | 備考 |
|---|---|---|---|
| `emit_patch` | (op i32, id i64, a i64, b i64) | — | route (a) の正本 |
| `emit_event` | (kind i32, id i64, a i64, b i64) | — | host はキューに積むだけ (Delivering で配信)。kind 空間と上限 256 は §9 |
| `subscribe_state` | (topic i32) | i32 | 購読ビットマスク (topic < 32) |
| `now_ms` / `rng` | () | i64 | ms 精度の時計 / SEED からの決定乱数列 |
| `log_i64` | (v i64) | — | デバッグビルド限定 (N10) |

- **op コード (i32) = `class<<24 | code`** (V6の予約表): class `0x01`=構造 (ADD/REMOVE/MOVE)、`0x02`=プロパティ (SET_PROP、state ビット付き、A19)、`0x03`=文字列 (STR_BEGIN/STR_CHUNK、24B/チャンク)、`0x04`=host 所有物 (SET_SCROLL/SET_FOCUS/CAPTURE/SET_TRANSITION/SUBSCRIBE_LAYOUT、A5)、`0x7F`=制御 (SNAPSHOT_BEGIN/END)、`0x80`以上=無視可能な拡張。それ以外の未知 op はエラー
- 転送路 (v0.9 で確定): **(a) のみ**。(b)/(c) は削除 (§5.2)。host 実装は unchecked の C shim + バッファ。リアクティブ層は自前コア本線 (A9)、I0b (Airstream) は round4 C5 でリンク不可を確認済み
- バッファ: フレーム単位、毎フレームreset、ドロップ禁止、溢れたらfullフラグ+全量スナップショット
- ワイヤフォーマット (magic "SLFG" 等) は廃止 (v0.9)。(a) の正本はこの節の op 表
- **数値表 (v0.11、I1 で確定)**: 下の表が正本。コード側は `solfege-ir` の `Abi.scala` / `Props.scala` / `Values.scala` / `Event.scala` で、`AbiTableTest` が表とコードの一字一句の一致を検査する (書き直しは `sbt "irJVM/Test/runMain solfege.ir.updateSpecTables"`)
- **版の規則 (v0.11)**: op・key・kind・propId・列挙値の**追加**は minor、意味の変更・削除・番号の再利用は major を上げる。host は自分より新しい minor の wasm を拒否する (N4)

<!-- abi:version -->
ABI 版 **1.0** (`solfege_abi_version` = `0x00010000`)。propId 62 個、topic は 0〜31
<!-- /abi:version -->

### 17.1 値の詰め方 (i64)

| 型 | 詰め方 |
|---|---|
| Id | `instance_gen(16) \| slot_gen(16) \| index(32)` (上位から)。0 は「なし」。レイヤーのルートは index 0〜2・slot_gen 0 で、ADD なしで両側に存在する |
| f32 | 下位 32bit に IEEE754 のビット列、上位は 0。NaN / Inf / 範囲外は拒否 |
| f32×2 (xy, wh) | `x のビット列 \| y のビット列<<32` |
| dim (長さ) | `f32 のビット列 \| 単位<<32`。auto は値 0 |
| color | `0xRRGGBBAA` (下位 32bit)。premultiplied ではない |
| NodeKey | 文字列は UTF-8 の FNV-1a64、整数はそのまま。0 は「キーなし」 |
| topic の payload | リトルエンディアンのバイト列を 8 バイトずつ。i32/f32 = 4、i64/f64 = 8、bool = 1、文字列 = i32 のバイト数 + UTF-8、並び = i32 の件数 + 要素、直積型は宣言順 (`derives StateCodec`) |

### 17.2 set_config の key

<!-- abi:config -->
| key | 値 | 内容 (i64) |
|---|---|---|
| INSTANCE_GEN | 1 | インスタンス世代 1〜65535 (Id の上位 16bit)。必須 |
| SURFACE_W | 2 | UI サーフェスの幅 (論理ピクセル、整数) |
| SURFACE_H | 3 | 同じく高さ |
| SCALE_F32BITS | 4 | scaleFactor の f32 ビット列。v1 は常に 1.0 |
| SEED | 5 | `rng` の種 |
| MEMORY_LIMIT_MIB | 6 | GC ヒープの上限 (参考値。強制は StoreLimiter) |
| FUEL_PER_FRAME | 7 | 1 フレームの命令数の上限。0 = fuel なし |
| EPOCH_INTERVAL_MS | 8 | epoch の刻み |
| ATLAS_BUDGET_BYTES | 9 | アトラスの VRAM 上限 |
| LOCALE | 10 | 言語タグ (ASCII 8 文字まで) をリトルエンディアンで詰めた i64。例 `ja-JP` |
| MAX_NODES | 16 | §9 の上限 |
| MAX_DEPTH | 17 | 同上 |
| MAX_PATCHES | 18 | 同上 (パッチ/フレーム) |
| MAX_HOST_CALLS | 19 | 同上 (import 呼び出し/フレーム) |
| MAX_EVENTS | 20 | 同上 (emit_event/フレーム) |
| MAX_STRING_BYTES | 21 | 同上 (UTF-8 バイト) |
| MAX_STATE_BYTES | 22 | 同上 (topic 1 件) |
| INPUT_QUEUE_CAP | 23 | 同上 (件) |
| FONT_BASE | `0x0100` | `0x0100 + fontId` (0〜255) に登録名の FNV-1a64 |
| ATLAS_BASE | `0x0200` | `0x0200 + atlasId` (0〜255) に登録名の FNV-1a64 |
<!-- /abi:config -->

### 17.3 op

1 フレームのバッチは空か、`DELTA_BEGIN` または `SNAPSHOT_BEGIN` で始まる。snapshot は `SNAPSHOT_BEGIN` → ADD (親が先) とその値 → `SNAPSHOT_END` の順で、1 フレームで完結する。文字列は `STR_BEGIN` の直後に必要な数の `STR_CHUNK` を続け、間に別の op を挟まない。

<!-- abi:op -->
| op | 値 | id | a | b |
|---|---|---|---|---|
| ADD | `0x01000001` | ノード | 親 Id | `index<<8 \| kind` |
| REMOVE | `0x01000002` | ノード (子孫ごと消す) | 0 | 0 |
| MOVE | `0x01000003` | ノード | 新しい親 Id | index (取り外した後の兄弟列での位置) |
| SET_PROP | `0x02000000 \| state<<16 \| propId` | ノード | 値 (型ごとの詰め方は下) | bit0 = 既定値へ戻す (state 付きなら上書きを外す) |
| STR_BEGIN | `0x03000001` | ノード | propId | UTF-8 のバイト数 |
| STR_CHUNK | `0x03000002` | 続きの 8 バイト | 次の 8 バイト | 次の 8 バイト |
| SET_SCROLL | `0x04000001` | ノード | xy (f32×2) | bit0 = なめらかに動かす |
| SET_FOCUS | `0x04000002` | ノード (0 ならフォーカスを外す) | 0 | 0 |
| CAPTURE | `0x04000003` | ノード | 1 = 捕捉 / 0 = 解放 | 0 |
| SET_TRANSITION | `0x04000004` | ノード | propId (見た目系のみ) | `duration_ms<<8 \| easing`。0 で解除 |
| SUBSCRIBE_LAYOUT | `0x04000005` | ノード | 1 = 購読 / 0 = 解除 | 0 |
| SNAPSHOT_BEGIN | `0x7F000001` | 0 | フレーム番号 | ノード数 (レイヤーのルートを除く) |
| SNAPSHOT_END | `0x7F000002` | 0 | フレーム番号 | 0 |
| DELTA_BEGIN | `0x7F000003` | 0 | フレーム番号 | 0 |
<!-- /abi:op -->

class `0x80` 以上は知らなければ読み飛ばす。それ以外の未知 op・範囲外の値・不変条件違反は `InvalidPatch` で、host はそのインスタンスを作り直す (§15.3)。

### 17.4 propId

「見た目」は状態 (state) ごとの上書きと transition が使える。0〜255 のうち表に無い番号は未使用。

<!-- abi:props -->
| propId | 名前 | 値 | 付けられるノード | 分類 | 既定値 |
|---|---|---|---|---|---|
| 1 | Display | enum Display | すべて | レイアウト | Flex |
| 2 | PositionType | enum Position | すべて | レイアウト | Relative |
| 3 | FlexDirection | enum FlexDirection | Box | レイアウト | Column |
| 4 | JustifyContent | enum Justify | Box | レイアウト | Start |
| 5 | AlignItems | enum Align | Box | レイアウト | Stretch |
| 6 | AlignSelf | enum Align | すべて | レイアウト | Auto |
| 7 | AlignContent | enum Align | Box | レイアウト | Start |
| 8 | FlexWrap | enum Wrap | Box | レイアウト | NoWrap |
| 9 | FlexGrow | f32 0〜1000000 | すべて | レイアウト | 0 |
| 10 | FlexShrink | f32 0〜1000000 | すべて | レイアウト | 0 |
| 11 | FlexBasis | dim 0〜1000000、auto 可 | すべて | レイアウト | auto |
| 12 | Width | dim 0〜1000000、auto 可 | すべて | レイアウト | auto |
| 13 | Height | dim 0〜1000000、auto 可 | すべて | レイアウト | auto |
| 14 | MinWidth | dim 0〜1000000、auto 可 | すべて | レイアウト | auto |
| 15 | MinHeight | dim 0〜1000000、auto 可 | すべて | レイアウト | auto |
| 16 | MaxWidth | dim 0〜1000000、auto 可 | すべて | レイアウト | auto |
| 17 | MaxHeight | dim 0〜1000000、auto 可 | すべて | レイアウト | auto |
| 18 | AspectRatio | f32 0〜10000 | すべて | レイアウト | 0 |
| 19 | RowGap | dim 0〜1000000、px のみ | Box | レイアウト | 0 |
| 20 | ColumnGap | dim 0〜1000000、px のみ | Box | レイアウト | 0 |
| 21 | PaddingLeft | dim 0〜1000000 | すべて | レイアウト | 0 |
| 22 | PaddingTop | dim 0〜1000000 | すべて | レイアウト | 0 |
| 23 | PaddingRight | dim 0〜1000000 | すべて | レイアウト | 0 |
| 24 | PaddingBottom | dim 0〜1000000 | すべて | レイアウト | 0 |
| 25 | MarginLeft | dim ±1000000、auto 可 | すべて | レイアウト | 0 |
| 26 | MarginTop | dim ±1000000、auto 可 | すべて | レイアウト | 0 |
| 27 | MarginRight | dim ±1000000、auto 可 | すべて | レイアウト | 0 |
| 28 | MarginBottom | dim ±1000000、auto 可 | すべて | レイアウト | 0 |
| 29 | Left | dim ±1000000、auto 可 | すべて | レイアウト | auto |
| 30 | Top | dim ±1000000、auto 可 | すべて | レイアウト | auto |
| 31 | Right | dim ±1000000、auto 可 | すべて | レイアウト | auto |
| 32 | Bottom | dim ±1000000、auto 可 | すべて | レイアウト | auto |
| 33 | BorderWidth | f32 0〜1000 | すべて | レイアウト | 0 |
| 34 | Overflow | enum Overflow | Box | レイアウト | Visible |
| 40 | FontSize | f32 1〜512 | Text | テキスト | 16 |
| 41 | FontId | int 0〜255 | Text | テキスト | 0 |
| 42 | LineHeight | f32 0〜2048 | Text | テキスト | 0 |
| 43 | TextAlign | enum TextAlign | Text | テキスト | Start |
| 44 | TextWrap | enum TextWrap | Text | テキスト | Wrap |
| 45 | MaxLines | int 0〜10000 | Text | テキスト | 0 |
| 46 | TextOverflow | enum TextOverflow | Text | テキスト | Clip |
| 47 | LetterSpacing | f32 -256〜256 | Text | テキスト | 0 |
| 64 | BackgroundColor | color | Box | 見た目 (state 可) | `0x00000000` |
| 65 | BorderColor | color | すべて | 見た目 (state 可) | `0x00000000` |
| 66 | CornerRadius | f32 0〜4096 | すべて | 見た目 (state 可) | 0 |
| 67 | Opacity | f32 0〜1 | すべて | 見た目 (state 可) | 1 |
| 68 | TextColor | color | Text | 見た目 (state 可) | `0xFFFFFFFF` |
| 69 | ImageTint | color | Image | 見た目 (state 可) | `0xFFFFFFFF` |
| 72 | ImageAtlas | int 0〜255 | Image | レイアウト | 0 |
| 73 | ImageSrcPos | vec2 0〜16384 | Image | レイアウト | (0, 0) |
| 74 | ImageSrcSize | vec2 0〜16384 | Image | レイアウト | (0, 0) |
| 128 | Focusable | bool | すべて | 操作 | false |
| 129 | Disabled | bool | すべて | 操作 | false |
| 130 | PointerEvents | enum PointerEvents | すべて | 操作 | Auto |
| 131 | Modal | bool | Box | 操作 | false |
| 132 | Key | i64 | すべて | 操作 | 0 |
| 133 | Role | enum Role | すべて | 操作 | None |
| 134 | AcceptsText | bool | すべて | 操作 | false |
| 135 | ScrollAxis | enum ScrollAxis | Box | 操作 | None |
| 136 | EventMask | int 0〜1048575 | すべて | 操作 | 0 |
| 200 | TextContent | 文字列 (STR_BEGIN) | Text | テキスト | 空 |
| 201 | Label | 文字列 (STR_BEGIN) | すべて | テキスト | 空 |
<!-- /abi:props -->

### 17.5 列挙と番号

<!-- abi:enum -->
| 型 | 値 |
|---|---|
| Display | Flex=0 / None=1 |
| Position | Relative=0 / Absolute=1 |
| FlexDirection | Column=0 / ColumnReverse=1 / Row=2 / RowReverse=3 |
| Justify | Start=0 / Center=1 / End=2 / SpaceBetween=3 / SpaceAround=4 / SpaceEvenly=5 |
| Align | Auto=0 / Start=1 / Center=2 / End=3 / Stretch=4 / Baseline=5 / SpaceBetween=6 / SpaceAround=7 / SpaceEvenly=8 |
| Wrap | NoWrap=0 / Wrap=1 / WrapReverse=2 |
| Overflow | Visible=0 / Hidden=1 |
| ScrollAxis | None=0 / Vertical=1 / Horizontal=2 / Both=3 |
| TextAlign | Start=0 / Center=1 / End=2 |
| TextWrap | Wrap=0 / NoWrap=1 |
| TextOverflow | Clip=0 / Ellipsis=1 |
| PointerEvents | Auto=0 / None=1 |
| Role | None=0 / Button=1 / Label=2 / Image=3 / List=4 / ListItem=5 / Dialog=6 / Checkbox=7 / Slider=8 / ProgressBar=9 / Tab=10 |
| Easing | Linear=0 / EaseIn=1 / EaseOut=2 / EaseInOut=3 |
| Layer | Base=0 / Popup=1 / Tooltip=2 |
| NodeKind | Box=1 / Text=2 / Image=3 |
| StyleState (state) | Normal=0 / Hover=1 / Active=2 / Focus=4 / Disabled=8 |
| Dim の単位 | px=0 / percent=1 / auto=2 |
| FocusReason | Pointer=0 / Tab=1 / Direction=2 / Program=3 |
| ActionKind | Activate=1 / Cancel=2 |
| InputSource | Pointer=0 / Keyboard=1 |
| UiErrorSite | Signal=1 / Effect=2 / Handler=3 / View=4 / Runaway=5 / TextTooLong=6 / DuplicateKey=7 / StateDecode=8 |
| Mods (ビット) | Shift=1 / Ctrl=2 / Alt=4 / Super=8 |
<!-- /abi:enum -->

キーコードは sokol_app / GLFW と同じ番号 (英数字は ASCII の大文字)。

Align は 3 つの指定で共通の型なので、その指定で意味を持たない値がある。その場合は既定値と同じに扱う (v0.15): `alignItems` の Auto と行の間の空け方 (SpaceBetween など) は Stretch、`alignSelf` の行の間の空け方は Auto、`alignContent` の Auto と Baseline は Start。

### 17.6 入力 event (`solfege_event`)

<!-- abi:event -->
| kind | 値 | target | a | b |
|---|---|---|---|---|
| POINTER_DOWN | 1 | ヒットしたノード | xy (f32×2) | `button \| buttons<<8 \| mods<<16 \| pointerId<<24 \| clickCount<<32` |
| POINTER_UP | 2 | 同上 | xy (f32×2) | 同上 |
| POINTER_MOVE | 3 | 同上 | xy (f32×2) | 同上 |
| POINTER_ENTER | 4 | 入ったノード | xy (f32×2) | 同上 |
| POINTER_LEAVE | 5 | 出たノード | xy (f32×2) | 同上 |
| WHEEL | 6 | ヒットしたノード | 移動量 xy (論理ピクセル) | 位置 xy |
| KEY_DOWN | 7 | フォーカス中のノード (無ければ開いているモーダル。どちらも無ければ送らない) | `keycode \| repeat<<32` | mods |
| KEY_UP | 8 | 同上 | keycode | mods |
| CHAR | 9 | 同上 | codepoint | 0。**予約 (A20)。v1 の host は送らない** |
| FOCUS | 10 | 得たノード | 理由 (FocusReason) | 0 |
| BLUR | 11 | 失ったノード | 理由 (FocusReason) | 0 |
| ACTION | 12 | 対象のノード | `action \| source<<8` | 位置 xy |
| SCROLL | 13 | スクロールしたノード | オフセット xy (絶対値) | 端の位置 xy |
| LAYOUT | 14 | 購読したノード | 矩形の左上 xy (サーフェス座標) | 矩形の大きさ wh |
| RESIZE | 15 | 0 | サーフェスの大きさ wh | scaleFactor の f32 ビット列 |
| APP_FOCUS | 16 | 0 | 1 = 得た / 0 = 失った | 0 |
| QUEUE_OVERFLOW | 17 | 0 | 畳んだ件数 | 0 |
| POINTER_CANCEL | 18 | 捕捉・押下中だったノード | xy (f32×2) | PointerDown と同じ |
| LAYOUT_CONTENT | 19 | 購読したスクロール要素 | 中身の大きさ wh | 見えている範囲の大きさ wh |
<!-- /abi:event -->

`0x1000` 以上は将来のアプリ定義の入力用に空けてある (v1 の host は送らない)。UI は知らない kind を無視して 0 を返す。

### 17.7 通知 (`emit_event`)

<!-- abi:notice -->
| kind | 値 | 内容 |
|---|---|---|
| UI_ERROR | `0x0001` | UI コードの例外や規約違反。id = ノード (無ければ 0)、a = `場所<<32 \| 通し番号` (場所は UiErrorSite)、b = 例外クラス名の FNV-1a64 |
| FRAMEWORK_LAST | `0x0FFF` | ここまでフレームワーク予約 |
| APP_BASE | `0x1000` | アプリ定義の通知はここから `0xFFFF` まで。id/a/b はアプリが決める |
<!-- /abi:notice -->

### 17.8 フラグと戻り値

<!-- abi:flags -->
| 場所 | 名前 | 値 | 意味 |
|---|---|---|---|
| solfege_set_config の戻り | OK | 0 | 受理 |
| 同上 | UNKNOWN_KEY | 1 | 知らない key。host は無視して続ける (key の追加は minor) |
| 同上 | INVALID_VALUE | 2 | 値が範囲外。host は InitFailed にする |
| 同上 | AFTER_INIT | 3 | `solfege_init` の後 |
| solfege_begin_frame の flags | FULL_SNAPSHOT | 1 | 全量 (snapshot) を要求 |
| solfege_end_frame の戻り | WANTS_NEXT_FRAME | 1 | 次のフレームも呼んでほしい (Ticker など) |
| 同上 | SNAPSHOT_COMPLETE | 2 | このフレームで全量を出し終えた |
| solfege_event の戻り | CONSUMED | 1 | UI が使った |
| solfege_state_* / push_state の戻り | OK | 0 | 受理 |
| 同上 | INVALID | 1 | topic・長さ・手順が不正 |
| 同上 | STALE_VERSION | 2 | 受理済みの版以前なので捨てた |
| 同上 | NOT_SUBSCRIBED | 3 | 購読者がいないので捨てた |
<!-- /abi:flags -->

`solfege_init` は 0 が成功。`subscribe_state` は購読中の topic のビットマスクを返す (topic が範囲外なら変化なし)。`log_i64` は開発ビルドだけの import で、1 行を `0x534C4F47<<32 | バイト数` に続く 8 バイトずつの UTF-8 で送る。

### 17.9 上限の既定値 (§9)

<!-- abi:limits -->
| 上限 | 既定値 | set_config key |
|---|---|---|
| MAX_NODES | 10000 | 16 |
| MAX_DEPTH | 64 | 17 |
| MAX_PATCHES | 20000 | 18 |
| MAX_HOST_CALLS | 50000 | 19 |
| MAX_EVENTS | 256 | 20 |
| MAX_STRING_BYTES | 4096 | 21 |
| MAX_STATE_BYTES | 4096 | 22 |
| INPUT_QUEUE_CAP | 1024 | 23 |
| MAX_TEXT_BYTES | 524288 | — (host だけ) |
| MAX_TREE_WORK | 4000000 | — (host だけ) |
| MAX_LAYOUT_WORK | 400000 | — (host だけ) |
<!-- /abi:limits -->

## 18. 依存ライブラリ (ピン留め、2026-12-13、v0.9 で改訂)

| 区分 | 版 | 備考 |
|---|---|---|
| Scala / sbt | **3.10.1 以上** (host・IR・`solfege-ui` 本体) / 2.1.x (2.1.2 で確認) | v0.9: 3.9.x は wasm 側で使えない (3.8〜3.10.0 は bare WasmModule のリンク失敗、round4 F2)。host 側も 3.10.1 + Scala Native 0.5.13 で動作確認済み (round5)。Scala 3.11.0 が出たら追従を評価 |
| Scala (境界のみ) | 2.13.18 | `solfege-ui-abi` 専用 (§3)。**Scala 3.11.0 で撤去** (上流 scala/scala3 PR #27630 で Scala.js 1.23 の wasm 注釈に対応済み、`needs-minor-release`) |
| Scala Native | 0.5.13 | GC=boehm/none |
| Scala.js | 1.23.x (1.23.0) | bare WasmModule。wasmでのtestはexperimentalなので単体テストはJVM/JS、統合テストはhost経由 |
| テスト専用 | munit 1.3.7、munit-scalacheck 1.3.1、ScalaCheck。v0.13: fontTools 4.69.1 と uharfbuzz 0.57.0 (整形の答案と内蔵フォントを作るスクリプト)、stb_truetype v1.28 (描いた文字の比較相手) | 配布物には入らない (NOTICE 参照) |
| GC (host) | bdwgc | Scala Native の GC (boehm) が使う。Linux は配布パッケージ libgc-dev、Windows は vcpkg の x64-windows-static-md。v0.16: 配布するゲームでは Linux でも静的にリンクする。`libgc.so` は GC のほかに `_end` も出しているので、`--as-needed` を付けても依存が残る。`-lgc` が静的なほうを選ぶように、リンカーの指示書を先に見つけさせる (`deps/link/libgc.so`) |
| UIリアクティブ | 自前最小コア (§16) | Airstream 17.2.0 は**不採用** (round4 C5 で bare WasmModule にリンク不可を確認)。設計は MIT 帰属のうえ参照可 |
| wasmホスト | wasmtime v51.0.0 C API静的lib | **フルビルド (JIT可)** で確定 (N6)。C API で GC collector は選べない (A16)。Pulley ターゲットも同梱 (§10) |
| 描画 | sokol @2d763a0 (2026-12-07) + sokol-shdc (sokol-tools-bin @4f5b279)、stb_image v2.34 (stb @2186693) | **v0.12**: シェーダは `scripts/shaders.sh` (Linux) が GLSL 430 / HLSL 5 / MSL へ変換し、できたヘッダを repo に入れる (ふだんのビルドに変換器は要らない。CI が元と一致するか確かめる)。Linux で変換した HLSL はソースのまま入り、Windows では起動時に OS 付属の d3dcompiler_47.dll がコンパイルする。stb_image は PNG だけを有効にする。書き出しの stb_image_write v1.19 は検査ランナーだけで使う。VulkanはexperimentalのためGLフォールバック維持。**v0.9: この版では `sg_update_image` / `sg_update_buffer` / `sg_append_buffer` と dynamic/stream usage が削除済み** (2026-10-04 の変更)。動的アトラスは staging buffer (`.usage = {.staging_buffer, .write_transient, .copy_src}`) へ `sg_write_buffer_transient` し、パスの外で `sg_copy_buffer_to_image` (dst.x/y + size で部分領域) を何回でも呼ぶ。同じ staging buffer への書き込みは、そのフレームで最初の copy より前に済ませる。D3D11 は copy 元が staging buffer に限られる。毎フレームの頂点は `.write_transient` バッファ。旧「1画像1フレーム1回」の制約は該当しなくなった。**v0.16**: 見本のゲームは同じ版の sokol_app と sokol_glue でウィンドウを開く (ゲームの側の選択で、`solfege-*` のモジュールは依存しない) |
| レイアウト/テキスト | Yoga v3.0.2、HarfBuzz 15.1.0、FreeType 2.15.0 | 3 つとも実在・静的ビルド可を確認 (round5)。measure は C shim 経由で Scala `CFuncPtr` を呼んでも C と同等 (round5 C11)。**v0.15**: Yoga も CMake を使わず、2 つのファイルにまとめて Scala Native と一緒にコンパイルする。C++20 と例外が要るので、`solfege-layout` だけの指定を `scala-native.properties` に書く (Yoga の内部の検査は例外で失敗を知らせる。C の層がすべて受け止め、Scala には渡さない)。計算の使い回しの判定 2 か所は、ソースを変えずにこちらの関数と差し替える (§6.1)。C++ の標準ライブラリに依存するのは Yoga だけで、Linux では `-lstdc++` を付けてリンクする (v0.16: 配布するゲームでも OS のものを使う、§10)。新版あり: Yoga v3.2.2、HarfBuzz 15.2.0 (四半期評価で検討)。**v0.13**: HarfBuzz と FreeType は CMake を使わず、要る部分だけを Scala Native のネイティブソースとして一緒にコンパイルする。HarfBuzz は `HB_LEAN` に可変フォントを戻した設定 (`slf_harfbuzz.h`)、FreeType は読み込み・自動ヒント・描画・SDF の 10 モジュールだけを登録する (`slf_freetype.h`)。どちらも zlib・libpng・C++ ランタイムに依存しない |
| フォント | M PLUS 1p、Noto Sans JP (google/fonts @ba5b6e5、OFL-1.1) | v0.13: 配布物に入るのは内蔵フォント (M PLUS 1p Regular の ASCII と「…」、21 KB) だけ。検査と見本のフォントは `deps/fetch.py` が取得する。ゲームは好きな OFL フォントを `setFont` で渡す。RFN を CI で確かめる (§7) |

**取得方法 (v0.11)**: `deps/lock` に名前・対象 OS・ハッシュ・取得元を 1 行ずつ書き、`deps/fetch.py` が照合しながら `deps/vendor/` に置く (配布物は SHA-256、ソースは commit)。`deps/vendor/` は repo に入れない。更新は四半期評価。

## 19. 実装構造

- repoツリー (v0.16): `solfege-ir` / `solfege-ui` / `solfege-ui-abi` / `solfege-host` / `solfege-layout` / `solfege-gfx` / `solfege-text` / `solfege-game` / `solfege-precompile`、`examples/iN` (increment ごとの UI とランナー)、`examples/kit` (計測・検査の共通部品)、`examples/stage` (画面のない環境で sokol を動かす舞台、ゴールデン画像との比較、フレーム時間の計測)、`deps` (lock と取得スクリプト、リンカーの指示書)、`scripts` (検査一式と ABI 検証)、`docs`、`prompts`、`.github/workflows`。`examples/i0a` は当時の構成のまま残した記録で、ルートのビルドには含めない
- build.sbt骨格: ルート 1 つ。crossProject (JS / Native / JVM のうち要るもの)、WasmModule 設定。`solfege-ui-abi` (Scala 2.13) は Scala 3 側へ成果物として載せる。負例 (`irNegative / checkNegative`) は狙った理由で落ちることを検査する
- FFI規約: C関数は @extern object に1ライブラリ1ファイル、Result変換は薄いラッパ
- host初期化: Engine → Store+limiter → Module (.cwasm優先+SHA-256検証) → Linker (capability importのみ) → Instance → solfege_init
- ツリー差分アルゴリズム: 安定Id+generation(+インスタンス世代, N2)で対応付け、Add/Remove/Set*/Move生成、冪等性をプロパティテストで担保。記述は §16 の書き分け (F6) に合わせ、構造変更のみをここで扱う
- CI (v0.11): wasm と JVM テストの job (Linux) が作った wasm を、Linux x64 / Windows x64 の matrix がそれぞれ native のランナーで検査する (同じ wasm を両 OS で動かす)。action は commit で固定する
- **ABI 検証の方法 (v0.10、I0a 所見 6)**: wabt 1.0.37 の wasm-objdump は WasmGC の型を読めないため、(1) `wasm-objdump -h` でセクション一覧 (Memory なし / Start あり / Tag あり)、(2) 最小パーサで import/export の名前と種別 (import は solfege モジュールの関数のみ、export は §17 の表ちょうど、リリースは log_i64 なし)、(3) wasmtime の検証プローブ (機能を 1 つずつ切った Engine で `wasmtime_module_validate` が失敗すれば必須) で wasm-features を判定する。実装は `scripts/abi_check.py` (v0.11: セクション一覧も自前で読むので wabt は不要) とランナーの feature probe。host は instantiate 後に export の型も照合する

## 20. Claude精査記録 (2026-12-13)

返答文書: `docs/review/2026-12-13-claude-review-response.md` (24件: 高8/中12/低4)。精査はユーザー自身が claude.ai で SPEC v0.3 を貼って実施 (受け渡し: `docs/review/2026-12-13-claude-review-request.md`、`docs/review/2026-12-13-claude-chat-prompt.md`)。

第2回精査 (v0.5対象): ユーザーが claude.ai で `docs/review/2026-12-13-review-prompt.md` を用いて実施し、返答は `docs/review/2026-12-13-claude-review-response-v0.5.md` (N1〜N14 + §21の10論点への返答 + F1〜F10への所見)。内部精査 (Vibe) は `docs/review/2026-12-13-vibe-review-v0.5.md`。v0.6 で本文へ反映済み (§20.6)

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
- **6ターゲット配布**: CI・実機検証のコストのため 3 ターゲットへ (B2/W2。「Scala Native の Windows aarch64 非対応」は未確認のため根拠にしない、v0.9 で訂正)。v0.11 で macOS を v1.1 へ移し、v1 は 2 ターゲット
- **転送路 (b) `Array[Long]` / ワイヤフォーマット**: 実測で目標の 3.6 倍 (round4 F3)。v0.9 で削除
- **wasm 側 Scala 3.9.x LTS**: bare WasmModule のリンク不能 (round4 F2)。v0.9 で 3.10.1 以上へ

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

### 20.6 第2回精査 (Claude, v0.5対象) と内部精査の対応表 (v0.6反映)

| 指摘 | 重要度 | 採否 | 反映先 |
|---|---|---|---|
| N1 host→wasm の状態 push 経路がない | 高 | 採用 | §5.1, §17 |
| N2 復旧後の Id 衝突 | 高 | 採用 | §4, §15.3 |
| N3 途中 trap で差分が中途半端 | 高 | 採用 | §5.2, §5.3 |
| N4 ABI version 検査手段がない | 高 | 採用 | §4, §17 |
| N5 スクロール IR 不足 | 高 | 採用 | §4, §16 |
| N6 runtime-only と JIT の両立不可 | 中 | 採用: フルビルド/JIT可 (v0.7で確定) | §9, §10 |
| N7 公証・Pulley | 中 | 採用 (I0a条件) | §10, §11 |
| N8 仕様内の食い違い5件 | 中 | 採用 | 各所 (§4, §5.4, §19, §13, §20) |
| N9 fuel と epoch の併用 | 中 | 採用 | §5.4 |
| N10 デバッグ手段なし | 中 | 採用 | §5.1, §9, §17 |
| N11 (a) 路の文字列転送 | 中 | 採用 | §5.2 |
| N12 role/label 予約 | 低 | 採用 | §4 |
| N13 transition 中の SetStyle | 低 | 採用 | §6 |
| N14 sbt-solfege の v1 同時公開 | 低 | 採用 (取りやめ) | §16 |
| F1 キュー上限 | 高 | 採用 (keyは捨てない) | §8 |
| F2 状態機械リセット | 高 | 採用 (N2/N3と統合) | §5.3, §15.3 |
| F3 スクロール所有権 | 中 | 採用 (N5と統合) | §16 |
| F4 出力バッファ再利用 | 中 | 条件付き採用 ((b)成立時のみ) | §17 |
| F5 バージョン二層 | 中 | 採用 (N4と統合) | §4 |
| F6 バインディング/差分の境界 | 中 | 採用 (Q4不変条件を併記) | §16, §19 |
| F7 I0a/I0b 数値目標 | 中 | 採用 (Claude提案値を採用) | §11 |
| F8 フォールバック順 | 低 | 採用 (判断木化) | §17 |
| F9 リーク対策 | 低 | 採用 (Ownerモデル, Q5) | §16 |
| F10 全文スイープ | 低 | 採用 (N8を出発点にv0.6で実施) | 全体 |

### 20.7 第3回精査 (Claude, v0.7対象) と B決定の対応表 (v0.8反映)

- 返答: `docs/review/2026-12-13-claude-review-response-v0.7.md`、B決定: `docs/review/2026-12-13-b-items-decision.md`、内部精査 round3: `docs/review/2026-12-13-vibe-review-round3.md` (W1〜W9)
- **A 群 (机上確定、20件)**: A1 転送路確定 (a)既定/(c)削除 → §5.2/§17、A2 ABI正本表 → §17、A3 入力同期 → §5.3/§8、A4 idle条件 → §6、A5 フォーカス/キャプチャ/レイヤー → §8、A6 保持型ツリー/snapshot → §15.3、A7 Idビットレイアウト → §4、A8 trap復旧数値 → §15.3、A9 自前コア本線 → §3/§16、A10 不変条件+上限 → §9、A11 脱落仕様復元 → 各所、A12 文書掃除 → 各所、A13 epoch/fuel運用 → §5.4、A14 予算表 → §12、A15 unchecked hot path → §15.1、A16 GC循環対策 → §15.3、A17 .cwasmハッシュの意味 → §9、A18 GPU-less CI → §12、A19 stateビット/SET_TRANSITION → §6/§17、A20 CHAR予約 → §8/§4
- **B 群 (人間判断、6件)**: B1〜B6 すべて推奨案で決定済み (b-items-decision.md)。B1 公証は v1 含めるが I0c ゲート、B2 arm64 は v1 非対象 (根拠はコスト、W2)、B3 TextField なし、B4 自前コア本線、B5 MOD 不可、B6 固定3レイヤーあり
- **C 群 (実測、14件)**: C1〜C14 を I0a (C1/C4) / I0b (C5) / I0c (C8) / I2〜I6 で計測し `docs/increments/` へ記録
- 内部精査 round3 の W1〜W9: W2/W3/W8 を v0.8 で対応、W1 は A11 復元時の注意として反映、W4〜W7 も各所に反映済み

### 20.8 第4回精査 (round4) と第5回実測 (round5) の対応表 (v0.9反映)

- 報告: `docs/review/2026-12-14-review-round4.md` (§2 所見 F1〜F8、§5 変更提案 1〜10、§7 Scala 3 ルート、§8 第5回実測)。スパイク: `spikes/2026-12-14-round4/`、`spikes/2026-12-14-round5/`

| 項目 | 内容 | 反映先 |
|---|---|---|
| 提案1 (F1/F2/§7) | 本体 Scala 3.10.1+、境界のみ 2.13.18、3.11.0 で撤去 | §3, §11, §18 |
| 提案2 (F3/F4/F5) | route (b) 削除、emit_patch は unchecked C shim + バッファ | §5.2, §13, §17 |
| 提案3 | host→wasm スカラーのみを実測で確定 | §5.2, §21 |
| 提案4 (F7/C4) | init deadline 必須、trap 分類 | §5.4, §15.3 |
| 提案5 | StoreLimiter 必須、memoryLimitMiB = GC ヒープ上限 | §5.4 |
| 提案6 | §18 wasmtime フルビルド、Airstream 不採用 | §18 |
| 提案7 | I0a の数値目標とビルド条件 | §11 |
| 提案8 | §20.4 / §13 / §21 の食い違い | §13, §20.4, §21 |
| 提案9 (F6) | `prompts/build-solfege.md` を v0.9 に追従 | prompts |
| 提案10 (C8) | entitlement の第一候補 | §10 |
| round5 C6 | 自前コアの実測と設計規約、GC 停止と deadline | §5.4, §12, §16 |
| round5 C9 | sokol 新 API (staging copy) | §18 |
| round5 C10/C11 | SDF 境界候補 32px、SDF 生成はフレーム外、Yoga FFI | §7, §18 |
| round5 依存確認 | host 3.10.1、ピン版の実在とビルド | §18 |

### 20.9 I0a 実装結果の対応表 (v0.10反映)

- 結果: `docs/increments/2026-12-14-i0a.md`、実装: `examples/i0a/`。SPEC §11 の I0a 数値目標はすべて合格 (スカラー往復 51〜79 ns、route (a) 1000 パッチ p50 0.053 ms、deserialize 0.60 ms、wasm 49,941 B、soak 100 万フレーム RSS +0.00% / trap 0、trap 復旧最大 1.69 ms、fuel の上乗せ +1.7〜3.7%)

| 提案 | 内容 | 反映先 |
|---|---|---|
| 1 (所見 1) | 循環参照の禁止、循環 soak の CI 化、`recycleUi()` 必須化 | §15.3, §16 |
| 2 (所見 2) | フレーム deadline の既定 4 ms → 20 ms (暴走検出用)、予算監視は p99 | §5.4 |
| 3 (所見 3) | trap 分類を 4 つ (code あり / code なし = Scala 例外 / wasmtime_error / host 上限) | §15.3 |
| 4 (所見 6) | ABI 検証は wasm-objdump -h + 最小パーサ + wasmtime 検証プローブ | §19 |
| 5 | set_config key / op code / event kind の暫定数値表 (I1 で確定) | §17 |
| 所見 4 | StoreLimiter が GC ヒープ上限として効く (なしでは復旧 130 ms) | §5.4 の既存記述を実測で裏付け (変更なし) |

### 20.10 I1 の結果の対応表 (v0.11反映)

- 結果: `docs/increments/2026-12-23-i1.md`、実装: ルートの各モジュールと `examples/i1/`。SPEC §11 の I1 行と v0.10 の追加条件はすべて合格

| 項目 | 内容 | 反映先 |
|---|---|---|
| 数値表の確定 | set_config key / op / propId / 列挙 / event kind / 上限。表とコードの一致はテストが見張る | §17 |
| IR の実物 | Patch / Event / Notice / Node、`Prop[K, V]` による型の制約 | §4 |
| 所見 1 | wasm の GC の費用は触れたオブジェクトの数に比例する | §15.3, §16 |
| 所見 2 | 組み立てフレームは init と同じ制限にする | §5.4 |
| 所見 3 | SHA-256 は C で計算する | §9 |
| 所見 4 | フェーズと UI の状態を分ける、途中で購読された topic の二巡目 | §5.3 |
| 所見 5 | HUD の全行更新が予算内に収まった | §12 |
| macOS の v1.1 移行 | 2026-12-15 の採決を本文へ | §1, §10, §11, §19 |
| shared + native の構成 | FFI を持たない論理は JVM でも試験する | §3, §19 |

### 20.11 I2 の結果の対応表 (v0.12反映)

- 結果: `docs/increments/2026-12-23-i2.md`、実装: `solfege-gfx` / `solfege-layout` / `solfege-game`、`examples/i2/` と `examples/stage/`。SPEC §11 の I2 行はすべて合格

| 項目 | 内容 | 反映先 |
|---|---|---|
| 公開 API の入口 | host を描画に依存させないため、束ねる側を `solfege-game` に分けた。入力ルーティングの置き場所も host からここへ | §3, §16, §19 |
| 呼ぶ順と `draw()` | アップロードはパスの外、描画命令はパスの中。順序の誤りは `GfxFailed` | §6 |
| まとめ描き | 「描画島」の記録をやめ、重なりを調べてさかのぼる方式に | §6, §16 |
| 見た目の決まり | 色の混ぜ方・不透明度・縁・枠・画像の切り出し | §6 |
| 描画の検査 | スモーク・ゴールデン・参照実装・検査の 4 段。JVM の偽の GPU | §12 |
| シェーダと画像 | 変換済みのヘッダを repo に入れる。HLSL は実行時コンパイル。sokol-shdc は MIT (NOTICE の誤りを訂正) | §18 |

### 20.12 I3 の結果の対応表 (v0.13反映)

- 結果: `docs/increments/2026-12-23-i3.md`、実装: `solfege-text`、`solfege-gfx` の文字用パイプライン、`examples/i3/`。SPEC §11 の I3 行はすべて合格

| 項目 | 内容 | 反映先 |
|---|---|---|
| AA / SDF の境界 | 32 px で確定。基準 48 px・縁から 2 px の `bsdf`。痩せる字は 1 字ずつ判定して AA のまま使う | §7 |
| SDF の生成 | 専用スレッド 1 本。届くまでは同じ大きさの AA で描く | §7 |
| 整形・行分割・省略 | 用字系の分け方、フォントの選び方、キャッシュの単位、禁則の最小の組 | §7 |
| 字形の板 | 1024 px の R8 を 16 枚まで。板 1 枚ずつ入れ替える | §7, §16 |
| 諦めた後の画面 | 内蔵フォントで「UI unavailable (code N)」。番号の表 | §15.2, §15.3 |
| フォントの登録 | `setFont`。壊れたファイルは断って前のものを使う | §7, §16 |
| 組み込み方 | HarfBuzz と FreeType は要る部分だけを一緒にコンパイルする | §18 |
| 文字の検査 | 既知答案・別実装 (stb_truetype) との比較・ゴールデン画像 | §12 |
| 長い文章の topic | `Utf8Text` のまま配ると wasm の GC の停止が出ない | §12, §16 |

### 20.13 I4 の結果の対応表 (v0.14反映)

- 結果: `docs/increments/2026-12-23-i4.md`、実装: `solfege-game` の入力とアニメーション、`examples/i4/`。SPEC §11 の I4 行はすべて合格

| 項目 | 内容 | 反映先 |
|---|---|---|
| 入力の渡し方 | `injectEvent` と `takeConsumed`、`handleInput`。止まった UI が処理しきれなかった入力も必ず返る | §5.3, §15.3 |
| UI とゲームの分担 | どの入力を UI が使ったことにするか。押したのを受け取った側が、離したのも受け取る | §8 |
| フォーカス | 示すものと示さないものを分ける。方向移動は正面を優先。モーダルの出入りで移して戻す | §8 |
| スクロール | 行き先を先に進めて追いつく。作り直しをまたいで続く | §8, §15.3 |
| キューの coalesce | 移動とホイールだけを、ボタンとキーの順序を保ったまま畳む | §8 |
| ホスト側アニメーション | 状態の重ね方、動き始め、色の混ぜ方 | §6 |
| KEY_DOWN の宛先 | フォーカスがなければモーダル。どちらもなければ送らない | §17.6 |

### 20.14 I5 の結果の対応表 (v0.15反映)

- 結果: `docs/increments/2026-12-23-i5.md`、実装: `solfege-layout`、`solfege-ui` の `Widgets.scala`、`examples/i5/`。SPEC §11 の I5 行はすべて合格

| 項目 | 内容 | 反映先 |
|---|---|---|
| レイアウトの決まり | 差分 = 全体、角の丸め、画像の大きさ、相対位置、失敗したとき、費用 | §6.1 |
| CSS と違う所 | Yoga 3.0.2 の振る舞いのうち、直さずに残すもの。28 例に固定 | §6.1 |
| Yoga の組み込み方 | 2 つのファイルにまとめる。使い回しの判定だけを差し替える | §18 |
| 文字とのつなぎ | 測る幅と描く幅、ベースライン | §7 |
| 値の範囲 | 間隔は px だけ。意味を持たない Align は既定値と同じ | §17.4, §17.5 |
| 基本ウィジェット | 7 つ。`Theme` と `Editable`。host に専用の処理は無い | §16 |
| 操作の直し 2 件 | 押したまま窓の外へ出たとき、モーダルの手前を押している間 | §8 |
| bare wasm の制限 | `math.round` はリンクできない | §16 |

### 20.15 I6 の結果の対応表 (v0.16反映)

- 結果: `docs/increments/2026-12-23-i6.md`、実装: `examples/i6/` (見本のゲーム「灯守」と検査)、`solfege-precompile`、`solfege-game` の `SappInput` と `Launcher.startEmbedded`

| 項目 | 内容 | 反映先 |
|---|---|---|
| 予算の実測 (C13) | 見本のゲームで計測。wasm の内訳と `.cwasm` の読み込みが届かず、合計とレイアウトは境目。確定は採決待ち | §12, §9 |
| コールバックの規約 (C14) | 見本のゲームでは困る場面が無く、API は変えない。求めを覚えて次のフレームの始めに行う | §5.3 |
| I1 の値の訂正 | 読み込みの時間を、起動と違う条件で測っていた | §9, §11 |
| 配布 | `.cwasm` を実行ファイルに入れる手順、要る共有ライブラリ | §10, §18 |
| wasm の GC が始まる条件 | 読んだときにだけ確かめる。早めに始めさせる | §15.3 |
| レイアウト | 位置だけの変化は計算し直さない。並ぶ子のいない入れ物の直し | §6.1 |
| 入力 | Esc はいちばん内側の 1 つだけ。sokol_app からの変換。ゲームが開いたモーダルのフォーカス | §8 |
| 制限の数え方 | 二巡するフレームでは巡ごと。実時間で数えるので、OS が UI のスレッドだけを長く止めたときも切れる | §5.4 |

## 21. 未決一覧 (v0.16時点)

第3回精査 (v0.7対象) も完了 (返答: `docs/review/2026-12-13-claude-review-response-v0.7.md`、内部精査 round3: `docs/review/2026-12-13-vibe-review-round3.md`)。v0.8 で A1〜A20 と B決定を反映済み (§20.7)。v0.9 で第4回精査と第5回実測を反映 (§20.8)。残る未決:
- **v0.9 で残る実測**: C8 (公証済み macOS での wasmtime 実行と entitlement、I0c)、C9 の GPU 実機 (Metal/D3D11/実 GPU の GL。round5 は Linux llvmpipe の CPU 側のみ)、C10 (正式な SDF 実装でのゴールデン、I3)、C13/C14 (実ゲームでのフレーム予算と Delivering の制約、I6。v0.16 で計測・確認済み)、Scala 3.11.0 公開後の境界モジュール撤去の確認
- **v0.9 で残る設計判断**: 自前コアを予算内に収める数値特化 API の形 (v0.11 で確定、§16)、SDF 生成の方式 (I3)。epoch deadline の既定値は v0.10 で 20 ms に確定 (I0a)
- **v0.10 で残る実測**: I0a は Linux x86_64 のみ。Windows x86_64 / macOS arm64 での I0a と、埋め込み .cwasm の SHA-256 検証、入力キューの coalesce、文字列転送は I1 以降
- **v0.11 (I1) で閉じたもの**: Windows x86_64 での実行、文字列転送、.cwasm の SHA-256 照合と fallback、数値特化コアの形、循環 soak の CI、`recycleUi()`。**残るもの**: 入力キューの coalesce (I4 の入力ルーティングと一緒に作る)、.cwasm の exe への埋め込み (I6)、C9/C10/C13/C14、C8 (v1.1)、Scala 3.11.0 公開後の境界モジュール撤去
- **v0.13 (I3) で閉じたもの**: C10 (AA / SDF の境界は 32 px)、SDF 生成の方式 (専用スレッド)。**残るもの**: 実物の GPU での文字の見え方 (CPU で動くドライバでしか確かめていない)
- **v0.14 (I4) で閉じたもの**: 入力キューの coalesce、`takeConsumed()`、transition の実装 (N13)。**残るもの**: 本物のウィンドウでの操作 (sokol_app の入力を `Input` に変えるところ。I6)、.cwasm の exe への埋め込み (I6)
- **v0.15 (I5) で閉じたもの**: フレックスボックスのレイアウト、基本ウィジェット。**残るもの**: 配布する exe に C++ の標準ライブラリを含めるか (I6)、Yoga の新しい版で §6.1 の違いがどう変わるか (四半期評価)
- **v0.16 (I6) で閉じたもの**: 本物のウィンドウでの操作、.cwasm の exe への埋め込み、C++ の標準ライブラリの扱い (含めない、§10)、C14 (§5.3)。**採決待ち**: 予算の確定 (C13、§12) — wasm の内訳、戦いの合計とレイアウト (境目)、`.cwasm` の読み込み。**残るもの**: 実物の GPU と、実際に作るゲームでの計測 (見本のゲームでしか測っていない)、LGPL-3.0 で静的にリンクして配るときの、リンクし直すためのものの渡し方 (4 条 d。README の「配布する」に注意を書いた)
- **v0.12 (I2) で残るもの**: C9 のうち実物の GPU での計測 (I2 は両 OS とも CPU で動くドライバ。ランナーの `--hardware` で実物を使える)、sRGB 形式のフレームバッファ、角丸のクリップと部分木単位の不透明度 (どちらも v2)
- **B 群**: B1〜B6 すべて決定済み (docs/review/2026-12-13-b-items-decision.md)
- **C 群**: C1〜C14。C1/C2/C4/C5/C12 は round4、C6/C11 と C9/C10 の一部は round5 で先行計測済み。残りは I0c (C8) → I2〜I6 で計測し `docs/increments/` へ
- 机上の未決は解消済み (host→wasm はスカラーのみで確定、N6 はフルビルドで確定)。かつての主な問い:

1. ~~§5.2 の転送路 (a)/(b)/(c) について、I0aで検証すべき観点は十分か~~ → v0.9 で (a) に確定して閉じた
2. §5.3 の状態機械 (Idle→InFrame→Delivering) に抜け漏れはないか
3. §15.3 のtrap復旧 (全量再送+snapshot/restore) は一貫しているか
4. §16 の fine-grained bindings は本当にI1より前に決めるべきか、その場合の設計は
5. I0b失敗時の自前リアクティブコアの最小構成 (Signal/Var/Observer/split) で足りるか
6. スクロールコンテナ (§1/§6) のhost側実装とIRの関係は妥当か
7. ~~3ターゲット+各環境.cwasm (§10) で配布は足りるか~~ → v0.11 で v1 は 2 ターゲットに確定
8. §4 のバージョニング (フレーム番号+full/delta+generation) に抜けはないか
9. 仕様全体 (v0.9 時点) に残る矛盾・曖昧さ・抜けの洗い出し
10.線形メモリ廃案 (§20.4) の判断に見落としはないか