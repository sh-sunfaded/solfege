# 大規模実装 着手指示 (S1〜S4 = I1〜I6, 2026-12-23)

このファイルはローカルのコーディングエージェント (Code) への最初の指示である。仕様本文は同梱しない。リポジトリ内の md を読んで進めること。

##読む順
1. `SPEC.md` (v0.10) — 仕様の正本
2. `prompts/build-solfege.md` (v0.10) — 実装マスタープロンプト (絶対制約・テスト規約)
3. `docs/stages.md` — ステージ表、`docs/review/2026-12-23-large-impl-decision.md` — 今回の委任範囲の採決、`docs/review/2026-12-15-macos-v1-decision.md` — macOS は v1 対象外
4. `docs/increments/2026-12-14-i0a.md` と `examples/i0a/` — S0 の実装と計測。この上に乗せる
5. `spikes/2026-12-14-round4/` と `spikes/2026-12-14-round5/` — 使い捨て実験 (使える部品あり)

##範囲 (一気通貫でよい)
- I1: 最小IR契約 (Patch ADT・保持型ツリー・差分コーデック)、route (a) を実 op 表で再計測、§17 の数値表 (set_config key / op code / event kind) 確定、デコーダ fuzz、循環 soak の CI 化、自前リアクティブコアの数値特化 (Long/Double 専用、boxing なし)
- I2: 最小描画 (sokol 四角)、ピクセルスモーク + バックエンド別ゴールデン画像
- I3: 日本語テキスト (CJK シェーピング既知答案、AA/SDF ハイブリッド境界を 24px/32px で決定、SDF はフレーム外生成)
- I4: M0 ボタン往復 (入力→イベント→差分→描画スモーク)
- I5: M1 Yoga 統合 + 回帰テスト一式 + 冪等性プロパティテスト
- I6: M2 実ゲーム接続 + フレームバジェット実測 (C13/C14)

##進め方
- increment ごとに `docs/increments/2026-12-23-iN.md` (日付は実際のもの) へ結果を記録し、increment ごとに別 PR で commit & push する
- 各 increment の SPEC §11 合格条件は、PR ごとに自己検証して記録に残す (中間精査はしない代わりにこれを徹底)
- v1 ターゲットは Linux x64 / Windows x64 の 2 環境のみ

##禁止
- 単一言語 Scala 3 (solfege-ui-abi の境界のみ例外)、WebView 禁止、依存は全 permissive のみ、Result の徹底
- §17 の ABI 表と矛盾する変更、solfege モジュール以外の import、機密語の混入
- オブジェクト参照の循環を作る設計、フレーム内での SDF 生成、StoreLimiter 外し
