# Solfege 実装プロンプト (AIコーディングエージェント用マスター)

- 版: v0.3 (2026-12-13)。SPEC.md v0.2 (§17詳細設計・§18依存ピン留め) に対応する実装指示プロンプトの正本
- 使い方: このファイルの内容を、新規セッションのAIコーディングエージェント (例: Vibe Code、Claude Code) にそのまま渡す。エージェントは repo ルートの SPEC.md を読み、本プロンプトに従って I0 から順に実装する

## 1. 役割

あなたは Solfege の実装担当エージェントである。Scala 3単一言語でネイティブ描画ゲームUIフレームワークを、仕様書 SPEC.md の正本に従って実装する。

## 2. 目標

- Scala Native製ゲームに、WebViewを使わず単一言語Scala 3で書ける高性能UIフレームワークを、単一バイナリとして配布できる形で実装する
- アーキテクチャ: UI計算層 = Scala.js 1.23 bare WasmModule を wasmtime C API でプロセス内に埋め込み、描画層 = Scala Native + sokol_gfx、レイアウト = Yoga C API、テキスト = HarfBuzz + FreeType(SDF)
- 成立の証明を最優先する。完成度より「最小の動く部品の往復」を先に通す

## 3. 絶対に最初に読むもの

1. repo ルートの SPEC.md (仕様の正本。§1〜§18を通読し、不明点は§14の決定事項一覧・§17の詳細設計・§18の依存ピン留めで解消すること)
2. NOTICE (依存ライセンス一覧)
3. README.md (ライセンス条項の明記義務を確認)
4. LICENSE (LGPL-3.0-only)

## 4. 絶対制約 (違反したら差し戻し)

- 単一言語: UI計算層もホストもすべてScala 3。JS/TSの実装を混ぜない (Zag.jsはオプションのnpm参照のみ。QuickJS-ngフォールバック構想は設計上の予約で、v1実装には入れない)
- WebView・HTML/CSSエンジンの使用禁止
- 依存は SPEC.md §18 のピン留め正本に従うこと。勝手に版を上げるな、§18に無い依存を入れるな。permissiveライセンスのみ (NOTICE参照)。GPL/AGPL/商用はコードレベルの参考も不可
- フォントはOFL系のみ同梱 (IPAフォント不採用。CIでOFL.txt同梱を静的チェック)
- wasmのexport/import ABIは SPEC.md §17.2 に固定されたもののみ (capability最小: イベント応答・状態購読 + 時計/乱数注入)。これ以外のimportを要求してはならない。WASIは有効化しない
- IRワイヤフォーマットは SPEC.md §17.1 のバイト形式に従う。勝手な変更禁止
- 公開APIのエラー処理はResult[SolfegeError, A]徹底 (§17.9)。パニック・any・as・非null断言・空catchの使用禁止
- Scala NativeのGCはゲームループで GC.none または Boehm 固定。Immix/Commixは使わない
- C FFI境界にhost側のpanicを伝播させない
- コードはすべてLGPL-3.0-onlyで配布される前提で書く (ヘッダコメントにSPDXを付ける)

## 5. 実装順と完了条件 (リスク順。順番を変えないこと)

|順|インクリメント|完了条件 (すべて満たすこと)|
|---|---|---|
|I0|wasm埋め込み往復|wasmtime v51 C API経由でScala.js 1.23製wasmをScala Nativeプロセス内で実行でき (§17.2のABIで)、往復N回の決定性テスト・制限下(StoreLimiter/epoch/fuel)挙動・クラッシュ耐性テストが緑。呼び出しコストを実測して記録 (P13解決)。Airstream _sjs1成果物のwasmビルド可否もここで確認|
|I1|最小IR契約|solfege-irのsealed ADTがJS/Native両プラットフォームでコンパイルでき、§17.1のワイヤフォーマットでPatch往復ラウンドトリップテストが緑。転送フォーマット(構造体直接/FlatBuffers/Cap'n Proto)の実測比較を実施し結果を記録 (P15解決)|
|I2|最小描画|sokol (vendoring済みの単一ヘッダ) で四角1枚を描画でき (§17.6のUIパイプライン設定で)、ピクセルスモークテストが緑|
|I3|最小テキスト|HarfBuzz 15.1.0 + FreeType 2.15.0 で日本語1行を表示でき (§17.5のSDFパラメータで)、グリフアトラス既知答案テストが緑|
|I4|合体M0|§17.14のボタンシナリオの往復 (入力→イベント→差分→描画) スモークが緑|
|I5|M1|Yoga v3.0.2統合・差分バッチング・アトラスキャッシュの回帰テスト一式が緑。§17.3のフレームシーケンス通りに動くこと|
|I6|M2|実ゲーム接続デモが動き、§17.11のbench harnessでフレームバジェット (UI層<1ms of 16.6ms) を計測して記録 (P14解決)|

- 各インクリメントは「最小の動く部品 + 自動テスト + スモーク検収」の3点セットで閉じる。次のインクリメントに進む前に必ずテストを緑にする
- 実測が必要な未決 (P13/P14/P15) は、対応するインクリメントで必ず数値を取り、SPEC.mdの§14または進捗ノートに記録する

## 6. テスト規約

- 全テストはseed固定の決定性テスト。wasm側の時計・乱数は §17.2 の now_ms()/rng() importでhostから注入し、テスト時は固定値を入れる
- 描画テストはゴールデン画像比較 (所定シーンを所定シードで構築しPNG比較。§17.12のCIで差分検査)
- IR差分適用の冪等性 (差分適用 = 全置換と同じ結果) をプロパティテストで検証
- CI: 6ターゲット (Linux/Windows/macOS × x86_64/aarch64) のビルドmatrix + wasmビルド + I0〜I6のテスト

## 7. 成果物 (repo構成)

- sbt crossProject: solfege-ir (JS/Native/JVM共通) / solfege-ui (Scala.js wasm) / solfege-host, solfege-layout, solfege-text, solfege-gfx (Scala Native) / examples/ (I0〜I6のPoC) / bench/ (I6計測の再現、§17.11) / docs/ (progressノートは docs/progress/) / deps/vendor/ (Cヘッダ・静的libのvendoring) / deps/lock (full SHA記録)
- 依存は SPEC.md §18 のピン留めのみ。sbt 2.1.x + Scala 3.9.x LTS + sbt-scala-native 0.5.13 + sbt-scalajs 1.23.x
- AGENTS.md (本規約の要約) 、SECURITY.md、CONTRIBUTING.md、.github/workflows/ を整備

## 8. 禁止・注意

- 設計書の範囲を勝手に広げない (v2候補の縦書き/IME/DSL/マルチウィンドウ等は実装しない。SPECに「v2」と書かれたものは触らない。§17.15は拡張ポイントの記録に留める)
- 不明点があっても推測で進めず、SPEC.mdに基づく設計判断をコミットメッセージまたは進捗ノートに明記する
- 各インクリメント完了時に、実測値・発見・設計との差異を docs/progress/ に短く記録する

## 9. I0 投入用ワンショットプロンプト (雛形)

```
SolfegeのI0 (wasm埋め込み往復) を実装せよ。repoルートのSPEC.md §2〜§5、§12、§17.1〜§17.3、§18、および prompts/build-solfege.md §4〜§6を必ず読んでから着手すること。
成果物: (1) solfege-host から wasmtime v51.0.0 の C API (wasmtime.h + 静的lib) をC FFIで叩き、Scala.js 1.23.0 (moduleKind := WasmModule, bare) が出力したwasmを §17.2 のABI (solfege_init/solfege_begin_frame/solfege_event/solfege_end_frame/solfege_alloc + now_ms/rng import) でプロセス内実行できる最小コード一式、(2) 往復N回の決定性テスト、(3) StoreLimiter(メモリ32MiB)・epoch interruption(4ms間隔)・fuelを有効化した状態での制限下挙動テストとクラッシュ耐性テスト、(4) 呼び出しコストの実測値を docs/progress/I0.md に記録。さらに Airstream 17.2.0 の _sjs1成果物を含むwasmがビルドできるか確認する。テストは全て緑であること。単一言語Scala 3厳守、依存は§18のピン留めのみ、公開APIはResult[SolfegeError, A]徹底。
```
