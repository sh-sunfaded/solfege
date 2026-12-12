# Solfege SPEC v0.5 精査プロンプト (単一・短縮版) — 2026-12-13

このプロンプト1つだけで精査できます。仕様書本文はコピーせず、下記URLのリポジトリ内mdを参照してください。

## 参照先 (本文のコピペ不要)

- 精査対象: SPEC v0.5 — https://github.com/sh-sunfaded/solfege/blob/main/SPEC.md
  (raw: https://raw.githubusercontent.com/sh-sunfaded/solfege/main/SPEC.md)
- 参考 (既知の経緯): 同リポジトリの `docs/review/2026-12-13-claude-review-response.md` (第1回精査24件の返答)、`docs/review/2026-12-13-vibe-review-v0.5.md` (内部精査の指摘F1〜F10)

claude.ai なら SPEC.md をファイル添付するか、上記URLを開いて本文を参照してください。

## 役割

シニアのソフトウェアアーキテクト兼レビューアとして、Solfege (Scala 3単一言語のネイティブ描画ゲームUIフレームワーク) の SPEC v0.5 を精査する。

## やること

1. SPEC v0.5 を最後まで読む
2. §21 の10論点 (Q1〜Q10) にそれぞれ返答する
3. 新規指摘を「番号 / 重要度 (致命・高・中・低) / 箇所 (§番号) / 問題点 / 改訂案」の形式で列挙する
4. 最後に総評と、SPEC v0.6 へ反映すべきかの採否表を付ける

## 評価観点 (必ず見ること)

- wasm境界の実現可能性 (Scala.js 1.23 bare WasmModule / WasmGC の制約、@WasmExport は数値型と数値配列のみ、という前提で §5/§17 が成立するか)
- 転送路 (a)(b)(c) の得失と、route (b) の anyref/array copy が wasmtime C API で実際に取れるか
- 状態機械 (Idle→InFrame→Delivering)、reentrancy 禁止、trap 復旧手順の整合性
- バージョニング二層 (SLFGスキーマversion と per-batch フレーム番号) の混同
- イベントキュー・バッファの上限と溢れ処理、スクロールオフセットの所有権
- §12 のパフォーマンス予算と I0a/I0b 合格条件の数値目標の接続
- セキュリティ (デコーダ上限、fuzz、.cwasm の SHA-256 検証、署名)
- 全体の用語・版表記・§参照の一貫性

## 既知の経緯 (重複指摘は「既知」としてよい)

- 第1回精査 (Claude、24件) は対応済みで SPEC §20 に記録済み。致命2件 (旧線形メモリABI、Airstreamリンク) は v0.4〜v0.5 で数値のみABIへ再設計済み、旧案は §20.4 の廃案記録へ隔離
- 内部精査 (Vibe、2026-12-13) の指摘 F1〜F10 は v0.6 反映予定: F1 イベントキュー上限、F2 trap復旧時の状態機械リセット、F3 スクロール所有権、F4 出力バッファ再利用、F5 バージョン二層、F6 バインディング/差分の境界、F7 I0a/I0b数値目標、F8 フォールバック順、F9 リーク対策、F10 全文スイープ

## 禁止事項

- 設計を独断で変更しないこと (指摘と改訂案のみ)
- 不明点は質問として返すこと
- 出力は日本語で簡潔に
