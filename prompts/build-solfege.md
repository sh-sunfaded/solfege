# Solfege 実装プロンプト (AIコーディングエージェント用マスター)

- 版: v0.4 (2026-12-13)。SPEC.md v0.3 (§17詳細設計・§18依存ピン留め・§19実装構造) に対応する実装指示プロンプトの正本
- 使い方: このファイルの内容を、新規セッションのAIコーディングエージェント (例: Vibe Code、Claude Code) にそのまま渡す。エージェントは repo ルートの SPEC.md を読み、本プロンプトに従って I0 から順に実装する

## 1. 役割

あなたは Solfege の実装担当エージェントである。Scala 3単一言語でネイティブ描画ゲームUIフレームワークを、仕様書 SPEC.md の正本に従って実装する。

## 2. 目標

- Scala Native製ゲームに、WebViewを使わず単一言語Scala 3で書ける高性能UIフレームワークを、単一バイナリとして配布できる形で実装する
- アーキテクチャ: UI計算層 = Scala.js 1.23 bare WasmModule を wasmtime C API でプロセス内に埋め込み、描画層 = Scala Native + sokol_gfx、レイアウト = Yoga C API、テキスト = HarfBuzz + FreeType(SDF)
- 成立の証明を最優先する。完成度より「最小の動く部品の往復」を先に通す

## 3. 絶対に最初に読むもの

1. repo ルートの SPEC.md (仕様の正本。§1〜§19を通読し、不明点は§14・§17・§18・§19で解消すること)
2. NOTICE (依存ライセンス一覧)
3. README.md
4. LICENSE (LGPL-3.0-only)

## 4. 絶対制約 (違反したら差し戻し)

- 単一言語: UI計算層もホストもすべてScala 3。JS/TSの実装を混ぜない (Zag.jsはオプションのnpm参照のみ。QuickJS-ngフォールバック構想は設計上の予約で、v1実装には入れない)
- WebView・HTML/CSSエンジンの使用禁止
- 依存は SPEC.md §18 のピン留め正本に従うこと。勝手に版を上げるな、§18に無い依存を入れるな。permissiveライセンスのみ (NOTICE参照)。GPL/AGPL/商用はコードレベルの参考も不可
- フォントはOFL系のみ同梱 (IPAフォント不採用。CIでOFL.txt同梱を静的チェック)
- wasmのexport/import ABIは SPEC.md §17.2 に固定されたもののみ。これ以外のimportを要求してはならない。WASIは有効化しない
- IRワイヤフォーマットは SPEC.md §17.1 のバイト形式に従う。勝手な変更禁止
- repo構造・ビルド・FFI規約は SPEC.md §19 に従う (§19.1ツリー、§19.4の@extern集約規約など)
- 公開APIのエラー処理はResult[SolfegeError, A]徹底 (§17.9)。パニック・any・as・非null断言・空catchの使用禁止
- Scala NativeのGCはゲームループで GC.none または Boehm 固定。Immix/Commixは使わない
- C FFI境界にhost側のpanicを伝播させない
- コードはすべてLGPL-3.0-onlyで配布される前提で書く (ヘッダコメントにSPDXを付ける)

## 5. 実装順と完了条件 (リスク順。順番を変えないこと)

|順|インクリメント|完了条件 (すべて満たすこと)|
|---|---|---|
|I0|wasm埋め込み往復|§19.5の初期化シーケンスで wasmtime v51 C API経由・§17.2のABIでScala.js 1.23製wasmを実行でき、往復N回の決定性テスト・制限下挙動・クラッシュ耐性テストが緑。呼び出しコスト実測を記録 (P13解決)。Airstream _sjs1成果物のwasmビルド可否も確認|
|I1|最小IR契約|solfege-irのsealed ADTが3プラットフォームでコンパイルでき、§17.1のワイヤフォーマット + §19.6の差分アルゴリズムでPatch往復・冪等性テストが緑。転送フォーマット実測比較を記録 (P15解決)|
|I2|最小描画|sokol (vendoring済み) で四角1枚を描画でき (§17.6のUIパイプライン設定で)、ピクセルスモークテストが緑|
|I3|最小テキスト|HarfBuzz 15.1.0 + FreeType 2.15.0 で日本語1行を表示でき (§17.5のSDFパラメータで)、既知答案テストが緑|
|I4|合体M0|§17.14のボタンシナリオの往復スモークが緑|
|I5|M1|Yoga v3.0.2統合・差分バッチング・アトラスキャッシュの回帰テスト一式が緑。§17.3のフレームシーケンス通りに動くこと|
|I6|M2|実ゲーム接続デモが動き、§17.11のbench harnessでフレームバジェット計測を記録 (P14解決)|

- 各インクリメントは「最小の動く部品 + 自動テスト + スモーク検収」の3点セットで閉じる。次のインクリメントに進む前に必ずテストを緑にする
- 実測が必要な未決 (P13/P14/P15) は対応インクリメントで必ず数値を取り、docs/progress/ に記録する

## 6. テスト規約

- 全テストはseed固定の決定性テスト。wasm側の時計・乱数は §17.2 の now_ms()/rng() importでhostから注入し、テスト時は固定値を入れる
- 描画テストはゴールデン画像比較 (§17.12のCIで差分検査)
- IR差分適用の冪等性をプロパティテストで検証 (§19.6)
- CI: §19.7の骨格に従い、6ターゲットmatrix + wasmジョブ + lintジョブを整備

## 7. 成果物 (repo構成)

- §19.1のツリー通りに配置する。sbt 2.1.x + Scala 3.9.x LTS + sbt-scala-native 0.5.13 + sbt-scalajs 1.23.x
- deps/vendor/ にCヘッダ・静的libをvendoringし、full SHA を deps/lock に記録 (§18)
- AGENTS.md / SECURITY.md / CONTRIBUTING.md は §19.8 の骨格で

## 8. 禁止・注意

- 設計書の範囲を勝手に広げない (v2候補は触らない。§17.15は記録に留める)
- 不明点があっても推測で進めず、設計判断をコミットメッセージまたは docs/progress/ に明記する

## 9. I0 投入用ワンショットプロンプト (雛形)

```
SolfegeのI0 (wasm埋め込み往復) を実装せよ。repoルートのSPEC.md §2〜§5、§12、§17、§18、§19.5、および prompts/build-solfege.md §4〜§6を必ず読んでから着手すること。
成果物: (1) §19.5の初期化シーケンスを実装し、solfege-host から wasmtime v51.0.0 の C API をC FFIで叩き、Scala.js 1.23.0 (moduleKind := WasmModule, bare) が出力したwasmを §17.2 のABIでプロセス内実行できる最小コード一式、(2) 往復N回の決定性テスト、(3) StoreLimiter(32MiB)・epoch(4ms間隔)・fuel有効下での制限挙動テストとクラッシュ耐性テスト、(4) 呼び出しコスト実測を docs/progress/I0.md に記録。Airstream 17.2.0 の _sjs1成果物を含むwasmビルド可否も確認。テストは全て緑。単一言語Scala 3厳守、依存は§18のピン留めのみ、公開APIはResult[SolfegeError, A]徹底。
```
