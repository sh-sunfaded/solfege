# Solfege(solfege) — Scala 3一本で書くネイティブ描画ゲームUIフレームワーク

## 概要

- Scala Native製ゲームに、WebViewを使わず単一言語Scala 3で書けるUIフレームワーク
- UI計算層はScala.js製wasmをwasmtimeでプロセス内に埋め込み、描画はsokol_gfxでネイティブGPUに直接行う
- IR契約はScala 3のsealed ADTで定義し、ブリッジの契約違反をコンパイル時に潰す
- 仕様の正本は [SPEC.md](SPEC.md)

## 必要環境

- Scala 3 / sbt、Scala Native 0.5.13、Scala.js 1.23.x
- wasmtime C API、Yoga C API、HarfBuzz、FreeType、sokol単一ヘッダ
- v1ターゲット: Linux / Windows / macOS × x86_64 / aarch64

## 使い方

- ゲーム側から Solfege.init(config) で初期化し、フレーム内で Solfege.beginFrame() / Solfege.endFrame() を呼ぶ
- UIは solfege-ui (Scala.js/wasm) にScala 3コード (Airstream) で記述する
- 詳細は [SPEC.md](SPEC.md) の §3〜§12 を参照

## AIエージェントでの実装

- 新規セッションのAIコーディングエージェントに [prompts/build-solfege.md](prompts/build-solfege.md) を渡すと、SPEC.md に従って I0 から順に実装できる

## 制限

- v1は単一サーフェス、横書きテキストのみ、IME/テキスト入力なし、DPR=1.0固定、縦書き・マルチウィンドウ・WebGPUはv2以降
- 詳細は [SPEC.md](SPEC.md) の §1 を参照

## テスト

- I0〜I6のインクリメンタルを定義済み。CIで6ターゲットのビルドと往復テストを実行
- 決定性テスト (seed固定) とゴールデン画像比較を採用

## ライセンス

LGPL-3.0-only(LICENSEを参照)。
