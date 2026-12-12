# Solfege 仕様書 (SPEC)

版: v0.7 (2026-12-13)

改訂履歴:
- v0.1 (2026-12-12): 設計書を仕様書化して初版を配置
- v0.2 (2026-12-13): ABI をバイト/シグネチャ単位まで具体化 (§17)
- v0.3 (2026-12-13): 依存ライブラリの版ピン留め (§18) と実装構造 (§19) を追加
- v0.4 (2026-12-13): Claude精査の反映を §20 に追記 (線形メモリABIを暫定に格下げ)
- v0.5 (2026-12-13): **再構成**。Claude精査で確定した方針を本文へ折り込み、§5ブリッジと§17 ABIを「数値のみABI」前提で書き直した。旧線形メモリ案・Zag.js案は §20.4 の廃案記録へ隔離。次回精査の論点を §21 に整理
- v0.6 (2026-12-13): 第2回Claude精査 (N1〜N14) と内部精査 (F1〜F10) を本文へ反映。host→wasm経路の追加 (N1)、Id世代 (N2)、フレームのトランザクション化 (N3)、ABI version export (N4)、スクロールIR (N5)、デバッグimport (N10)、文字列転送 (N11)、キュー上限 (F1)、状態機械拡張 (Q2/F2) など。対応表は §20.6。N6 (JITかruntime-onlyか) は未決のまま §10 に両案併記
- v0.7 (2026-12-13): プロデューサー採決により N6 を確定 (推奨案どおりフルビルド/JIT可を採用、runtime-only不採用)。host→wasm への任意長配列受け渡し (N1関連) と公証 macOS の v1 含有 (N7) は「未定、I0a の結果次第」として未決のまま §21 に記録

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

sealed trait Event derives Codec   // host→wasm の入力イベント (N8-1: wasm→host の通知は emit_event 側で別型として定義し、入力用と通知用を分ける)
object Event:
  case class Click(id: Id, pos: Point) extends Event
  case class Key(key: KeyCode, mods: Mods) extends Event
  case class Scroll(id: Id, dx: Double, dy: Double) extends Event
  case class Layout(id: Id, rect: Rect) extends Event   // 仮想リスト/ツールチップ用に予約

sealed trait Patch derives Codec  // wasm→host フレーム差分
```

- Style は Layout(→Yoga) / Paint(→描画) / Text の3サブ構造に分離。加えて transition と hover/active/focus 差分は host 側で適用 (§6)
- Id は wasm側発行の安定ID + generation 番号 (再生成で枯渇しない) に加え「インスタンス世代」を含む (N2: trap復旧後の新インスタンスが採番し直しても衝突しない)。スクロール・フォーカス等を維持したいノードにはユーザー指定の安定キー (文字列ハッシュ) を IR に持たせる
- **バージョニング (二層分離, F5/N4/Q8)**: (i) ABI/IRスキーマの version は `solfege_abi_version(): u32` export で host がインスタンス化直後に検査 (不一致は SolfegeError)、(ii) 差分バッチ単位のフレーム番号 + full/delta フラグはバッチ内の順序・再送判定のみに使う。受理側はまず (i) を照合し、次に (ii) の連続性を検査する
- 利点: sealed ADT なので契約違反はコンパイル時に潰れる
- アクセシビリティ用に `role` / `label` の空きフィールドを予約する (N12。後から足すとスキーマが壊れるため)

## 5. ブリッジプロトコル (数値のみABI)

**設計原則**: wasmの export/import は **数値型と数値配列のみ** (@WasmExport/@WasmImport の制約、§20.1)。文字列・構造体・線形メモリポインタはABIに使わない。旧線形メモリ/リングバッファ案は廃案 (§20.4)

### 5.1 export / import

- export: `solfege_init()`, `solfege_shutdown()`, `solfege_begin_frame()`, `solfege_end_frame()`, `solfege_event(...)` (consumed ビットを返す)、転送路固有のパッチ取得系 (§5.2)、**host→wasm 状態 push: `solfege_push_state(topic: u32, version: u32, a: i64, b: i64, c: i64)`** (N1: host→wasm のデータ経路。可変長は `put_chunk` 継続呼び出しで 8B ずつパックして送る。引数の型とパック規則 (ビット割り当て) は §17 の表にまとめる。subscribe の戻り値は「現在の購読トピックのビットマスク」とする)
- import (capability最小): `solfege_emit_event(...)`、`solfege_subscribe_state(topic: u32)` (topicはu32 enum)、決定性注入の `now_ms()` / `rng()`。
- デバッグビルド限定の import: `log_i64(a: i64)` 等 (N10)。bareモジュールは println 不可のため。リリースでは wasm-objdump 検査で「無いこと」を確認する
- Config は init 時数値引数または `setConfig(key: u32, value: i64)`

### 5.2 wasm→host の差分転送路 (I0/I1で選定)

| 候補 | 仕組み | 懸念 |
|---|---|---|
| (a) 既定候補 | end_frame 中にパッチごとに import `emit_patch(op, i64×N)` を数値呼び出し | 呼び出し回数コスト |
| (b) | wasmがパッチ列を `Array[Byte]` (GCヒープのi8配列) にエンコードして export経由で返す。host は wasmtime C API でコピー | anyref/arrayコピー関数の実在をI0aで要検証 |
| (c) 最終手段 | `takeByte(i)` のpull型で1バイトずつ host が読む | 遅い |

- 文字列は数値化して運ぶ (N11): 動的テキストは wasm 側で作るのでテーブルID方式は使えず、UTF-8バイト列を 8B ずつパックした継続レコードとして `emit_patch` (route a) / バッファ (route b/c) で送る。文字列長の上限は §9 のデコーダ上限に含める
- **パッチのドロップ禁止** (Addを落とすと後続のSetStyleが壊れる)。バッファ溢れ時は full スナップショットで再同期
- **フレームのトランザクション化 (N3)**: route (a) の逐次 emit で end_frame 中に trap した場合に備え、差分は host の一時バッファに溜め、end_frame が正常終了した時点でコミットする。trap・上限超過時は丸ごと破棄する
- バッファはフレーム単位 (毎フレーム先頭でreset)。リングバッファではない
- host側デコーダのワイヤフォーマット: magic "SLFG" + version u16、レコード = opcode u8 + flags u8 + len u32 + 8Bアライン、varint数値、文字列は64B閾値 (§17)

### 5.3 フレームシーケンスと状態機械

- begin_frame → events (キューから消費) → state push → end_frame (差分を転送) → hostが差分適用 → Yoga → Scene → present
- **reentrancy禁止**: hostコールバック中のwasm再入はキューに積む。違反時は SolfegeError
- **状態機械 (Q2 拡張)**: Uninit → Idle → InFrame → Delivering → (trap 時) Faulted(Restarting) → Idle、および Shutdown。Delivering は「end_frame 後に wasm が出したイベントをゲームのコールバックへ配る相」とする。コールバック内の `Solfege.*` 呼び出しは次フレームのキューに積むだけ。InFrame 外の `injectEvent` / `pushState` はキューまたは topic ストアへ積み、begin_frame で反映する。trap 検出時は状態機械を Idle へ強制遷移する (F2)
- host→wasm の同期呼び出しはイベント時のみ。毎フレームは差分の一方通行

### 5.4 リソース制限

- StoreLimiter (メモリ既定32MiB)、epoch interruption (deadline、既定4ms/フレーム。N8-2: tick間隔ではなく deadline と明記し、JIT/Airstream初期化用に init 用の別 deadline を持つ)、fuel (命令数、既定1e8)。いずれかでtrapしたら §15.3 の復旧手順へ
- 注意: fuelはフレーム時間の保護にならない (epochが担う)。hostコールバックは両方を迂回するので §5.3 のreentrancy禁止で担保
- 本番は epoch のみ有効とし、fuel は決定性テストと上限用に切り替え可能にする (N9)。I0a で「両方有効」と「epoch のみ」を測り比べる

## 6. レンダリングパイプライン (GPUI 3フェーズ)

1. **Layout**: 差分適用済みツリーをYogaへ。差分の無いノードは再計算しない
2. **Paint**: Scene (四角/角丸/グリフ/画像) をバッチ構築。同一テクスチャ+同一シェーダの連続ノードを1ドローコールに
3. **Present**: ゲームのレンダーパス内にサブミット
- クリップ: overflow=hidden は scissor、入れ子は矩形交差。角丸クリップはv2
- 無効化: ノード単位dirty。**idleフレームはwasm呼び出しを丸ごとスキップ** (§12)
- **ホスト側アニメーション**: Style.transition(duration, easing) と hover/active/focus 差分は host が wasm 往復なしで適用 (離散化によるガタつき対策)。transition 実行中に SetStyle が来た場合は「現在値から新目標へ再起動」とする (N13)
- フレーム調停: ゲーム側が `Solfege.beginFrame()` / `Solfege.endFrame()`

## 7. テキストパイプライン

- シェーピング: HarfBuzz C API。行折り返しは自前 (CJK文字単位/欧文単語単位。UAX#14・ICUはv2)
- ラスタライズ: FreeType (FTL)。**ハイブリッド方式**: 24px未満のCJKはビットマップAA、大きい文字はSDF。I3でゴールデン比較
- アトラス: グリフアトラスLRU、1024px R8ページ、シェーピング結果は文字列ハッシュでキャッシュ
- フォント: OFLのみ (Noto Sans JP / M PLUS 1p)。サブセット化を検討し Reserved Font Name をCIで静的チェック。縦書きはv1非対応

## 8. 入力ルーティング

- ヒットテスト: レイアウト済みツリーを逆順に走査 (DPR=1の加算のみ)
- 消費: UIが消費したらゲームへ渡さない。capture→target→bubbling、wasm側でstopPropagation
- 入力キューに上限 (既定1024件) を設ける (F1)。超過時の合成は pointer move と wheel のみ (最新/積算に畳む)。key down/up は絶対に捨てない (押しっぱなしになる)。超過時は Event 1 件 (kind = QueueOverflow) を wasm 側へ通知する
- 入力源は「アクション層」に正規化してから配信 (v1はキーボード+マウス。IRはアクション層経由の設計で、v2でパッド追加)
- IME/本格テキスト入力はv1非スコープ

## 9. セキュリティと脅威モデル

- 脅威モデル: ゲームが読み込むUIモジュール (将来のMOD) がホストを壊さないこと
- wasm側: capability最小import、WASI無効、StoreLimiter/epoch/fuel
- host側デコーダの上限: ノード数/ツリー深さ/文字列長/1フレームのパッチ数。超過と範囲外Idはエラー。AtlasRef/フォントはhost登録IDのみ (wasmからパス指定不可)
- デコーダのfuzzをI1から
- `.cwasm` は信頼境界: exe埋め込み時にSHA-256検証、不一致・デシリアライズ失敗でJITへフォールバック (N6 確定済み: フルビルドのため JIT フォールバック有効)。.cwasm は host 本体と同じ Engine 設定 (epoch/fuel/GC等) とベースライン CPU 機能で、ビルド工程が生成する (CI の実行機依存にしない)
- v1は自前UIのみで署名なし。外部wasmはv2で wsc/Ed25519+SHA-256

## 10. ビルド・配布・ターゲット・ライセンス

- sbt crossProject。`solfege-ui` は Scala.js 1.23 で `moduleKind := WasmModule` (bare)
- **v1ターゲット3環境**: Linux x86_64、Windows x86_64、macOS arm64 (Scala NativeのWindows aarch64非対応のため)
- wasmtime静的libは数十MBになりうるので runtime-onlyビルド/動的リンクを検討
- **N6 確定 (2026-12-13 採決「推奨案で」)**: (i) フルビルド (JIT可) を採用し配布サイズを受け入れる。runtime-only は不採用 (.cwasm が Engine設定/CPU機能に依存しており利用者環境で読めないリスクを重視)。§9 の JIT フォールバック記述はこのまま維持する
- **公証 (N7)**: macOS の署名・公証配布を v1 に含む場合、deserialize した .cwasm の実行にも実行可能メモリ権限 (JIT系entitlement) が必要 (要確認)。I0a の合格条件に「公証済みバイナリでの実行」を加える。Engine 設定は差し替え可能にしておき、将来の Pulley (インタプリタ) に備える
- 配布: 単一exe = ゲームバイナリ + 埋め込みwasm (.cwasm優先+SHA-256検証) + wasmtime
- **ライセンス: LGPL-3.0-only** (静的リンク時のソース提供義務はSolfege部分にかかることをREADMEに明記)
- 依存は全permissive (NOTICEに一覧): sokol=zlib、Yoga=MIT、HarfBuzz=Old MIT、FreeType=FTL、wasmtime=Apache-2.0+LLVM例外、Scala.js/Native=Apache-2.0、フォント=OFL
- 命名: Solfege / repo `solfege` (SHA-256 object format) / パッケージ `solfege.*`

## 11. テスト戦略とインクリメント (リスク順)

| Increment | 部品 | テスト/合格条件 |
|---|---|---|
| I0a | 数値のみHello wasmのwasmtime往復 | 往復決定性、制限下trap、クラッシュ耐性、wasm-objdumpでexport/import/wasm-features検証、転送路(b)のanyref/arrayコピー可否 (長さ取得・一括コピー関数の有無、export された Array[Byte] の実際の wasm 型、host→wasm の配列生成可否、Scala例外が trap か wasm例外 か)、公証済みバイナリでの実行 (N7)、**数値目標 (F7)**: スカラー往復 ≤2µs/回 (100万回平均)、route (a) 1000パッチ ≤0.15ms、route (b) 64KiB取得 ≤0.1ms (メモリコピー相当速度が出なければ (b) 不採用)、.cwasm deserialize ≤20ms、Airstream込み wasm ≤1MB、100万フレーム soak で GC ヒープ増分 ±5% 以内、trap復旧完了 ≤50ms、fuel両方有効 vs epochのみ の比較 (N9) |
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

- wasmホスト: wasmtime C API (wasmtime.h) をScala NativeからC FFI (先行事例として scala-wasm-isolated の issue を参照。#9 の番号は第2回精査で未確認と指摘されたため出典注記つき)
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
- Moduleは再利用、Store/Instanceは作り直す。再開は上限+バックオフ付き。trap 検出時は状態機械を Idle へ強制遷移し、未配信の出力バッファと入力イベントキューを破棄する (F2)。host 側の Id キー状態 (スクロール位置・フォーカス・ポインタキャプチャ・hover・進行中 transition) は明示的に破棄する (N2)
- 復旧後の最初のフレームは全量スナップショットを再送
- wasm内のVar等の状態は失われるので、重要な状態は host側 topic 規約に一本化する (Q3: 数値のみABIでは任意構造を運べないため `snapshot()`/`restore()` は削除)。復旧後は全 topic の最新値を再 push する。復旧前に emit 済みのイベントは捨てる
- ゲーム本体は落とさない (フォールバック表示に切替)

## 16. 描画・テキストの詳細決定

- **fine-grained bindings (I1より前に確定する不可逆決定, Q4賛成)**: ツリー全体のO(N)差分は毎フレームでは無駄なので、Signal更新が直接 SetStyle/SetText パッチを発行する方式を本線に。リストは split で差分化
- パッチの順序不変条件: 親 Add → 子 Add → Set*、Remove は子孫ごと。同一フレーム内の (id, prop) は後勝ちで畳む。バインディングの寿命はノードの寿命に束縛する
- **ツリー差分との書き分け (F6)**: ノードの生成・破棄・親子関係の変更はツリー差分、既存ノードのプロパティ変更は細粒度バインディング。入れ替えは「破棄+生成」としてツリー差分側に倒す (§19 の記述もこちらに合わせる)
- **スクロールの所有権 (F3)**: オフセットは host が所有し wasm は購読のみ、慣性も host 側で完結、wasm には確定オフセットのみ渡す。wasm→host に `SetScroll(id, x, y, animated)` を追加し (N5)、host→wasm の Scroll は絶対オフセットとする。ビューポート/コンテンツサイズは Layout イベントで購読ノードのみに通知
- バッチング: 「描画島」をツリー構築時に記録
- アトラスVRAM: スプライトアトラスはLRUプール (最終使用フレーム番号管理、既定64MB)
- ゴールデン画像テスト (閾値以下で合格)、冪等性プロパティテスト
- 公開API: `Solfege.init/beginFrame/endFrame/injectEvent/pushState`。sbtプラグイン `sbt-solfege` は v1.0 同時公開から外し、v1 は手動ビルド手順で足りる (N14)
- 自前リアクティブコア (I0b失敗時の本線, Q5/F9): Signal/Var/Observer/split に Owner (購読の寿命スコープ。ノード Remove で自動解除しリーク防止)、グリッチフリーな伝播順序 (ダイヤモンド依存で中間状態を見せない)、キー付き split (キーごとに子 Owner)、時間源として begin_frame の `dt` を Ticker で公開 (JSタイマー不可)、ユーザーコールバックの例外で伝播が壊れないこと、を要件に追加する

## 17. ABI詳細 (v0.5: 数値のみABIで書き直し)

- export: `solfege_init` / `solfege_shutdown` / `solfege_begin_frame` / `solfege_end_frame` / `solfege_event(id, kind, a, b, c): u32` (consumed) / `solfege_push_state(topic: u32, version: u32, a: i64, b: i64, c: i64)` (N1) / `solfege_abi_version(): u32` (N4) + 転送路固有の取得系。`solfege_event` の引数型 (i64/f64 のビット割り当て: 座標 f32×2 + ボタン + 修飾キー) はここで表に定める
- import: `solfege_emit_event(...)` / `solfege_subscribe_state(topic: u32)` / `now_ms(): i64` / `rng(): i64` / (route a) `emit_patch(op: u32, a: i64, b: i64, c: i64)` / デバッグビルド限定 `log_i64(a: i64)` 等 (N10)
- 転送路: §5.2 の (a) を既定候補とし、I0aで (b) のanyref/arrayコピー可否を検証、I1で実測して確定。(c) は最終手段。**フォールバック判断木 (F8)**: 転送路は (a)→(b)→(c)、リアクティブ層は Airstream→自前コア。いずれも失敗なら I0a 不合格として自前コア路線を本線化する。(b) が成立した場合のみ、wasm 側の出力バッファを再利用し長さだけ `getOutputLen` で返す方式とする (F4)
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
- ツリー差分アルゴリズム: 安定Id+generation(+インスタンス世代, N2)で対応付け、Add/Remove/Set*/Move生成、冪等性をプロパティテストで担保。記述は §16 の書き分け (F6) に合わせ、構造変更のみをここで扱う
- CI: 3ターゲットmatrix + wasmビルド + I0a〜I6 + wasm-objdumpによるABI検証 (export/import/wasm-features差分検出)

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

## 21. 次回Claude精査 (v0.5対象) の論点

第2回精査は 2026-12-13 に完了 (返答: `docs/review/2026-12-13-claude-review-response-v0.5.md`、プロンプト: `docs/review/2026-12-13-review-prompt.md`)。v0.6 で反映済み (§20.6)。残る論点 (I0a 結果待ち): host→wasm の配列生成可否 (N1関連) は「I0a の結果次第」で未決、公証 macOS の v1 含有 (N7) は「未定」。N6 は v0.7 で確定済み (フルビルド/JIT可)。かつての主な問い:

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