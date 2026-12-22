# I1 着手指示 (start-i1, 2026-12-23)

このファイルはローカルのコーディングエージェント (Code) への最初の指示である。仕様本文は同梱しない。リポジトリ内の md を読んで進めること。

##読む順
1. `SPEC.md` (v0.10) — 特に §4 (IR契約)、§5 (ブリッジ、route (a) 確定済み)、§11 (I1 の合格条件)、§17 (ABI 正本表・暫定数値表)、§19 (実装構造)
2. `prompts/build-solfege.md` (v0.10) — 実装マスタープロンプト (絶対制約・テスト規約)
3. `docs/stages.md` — ステージ表 (S1 = I1 が次であること)、`docs/increments/2026-12-14-i0a.md` — I0a の実測結果と所見
4. `examples/i0a/` — 土台。solfege-ir / solfege-ui-abi / solfege-ui / solfege-host の骨格を流用する

##やること
- 最小IR契約 (Patch ADT、保持型ツリー、差分エンコーダ/デコーダ) を `solfege-ir` に実装し、wasm→host のラウンドトリップテストを通す
- route (a) を実際の op 表で再計測し、§17 の暫定数値表 (set_config key / op code / event kind、ABI版) を確定する
- デコーダの fuzz を開始し、コンパイル時契約違反の検出デモを用意する
- 循環 soak を CI と I1 の受け入れ条件に入れる (v0.10: wasm の既定 collector は循環を回収しないため、循環参照を作らない設計が必須。`Solfege.recycleUi()` は必須)
- 自前リアクティブコアの数値特化 (Long/Double 専用の Var/Signal、boxing なし、書式化文字列のキャッシュ、配列なし UTF-8 emit) を実装する。HUD 100 ノード更新 ≤0.8ms (p99) を予算目標にする
- 結果を `docs/increments/2026-12-23-i1.md` に記録し、SPEC §11 の I1 行と照合する
- 変更は commit して push すること

##禁止 (start-i0a と同じ)
- 単一言語 Scala 3 (solfege-ui-abi の境界のみ例外)、WebView 禁止、依存は全 permissive のみ、Result の徹底
- §17 の ABI 表と矛盾する変更、import に solfege モジュール以外を足すこと、機密語の混入
- オブジェクト参照の循環を作る設計 (Signal↔Observer の双方向参照など。依存は数値 Id の表引きで片方向に)
