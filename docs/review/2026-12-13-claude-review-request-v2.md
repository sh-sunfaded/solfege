# SPEC.md v0.5 精査依頼 (第2回、2026-12-13)

対象: SPEC.md v0.5 (再構成版。v0.4の§20にあったClaude精査の決定を本文へ折り込み、§5/§17を「数値のみABI」前提で書き直した版)

## お願い

以下の10の論点について、設計の矛盾・抜け・リスクを指摘してください。返答は「指摘番号 / 重要度(高中低) / 問題点 / なぜ問題か / 改訂案」の形式で、箇条書きでお願いします。

## 論点

1. §5.2 の転送路 (a) emit_patch数値呼び出し / (b) Array[Byte]返却+hostコピー / (c) takeByte pull型 について、I0aで検証すべき観点 (wasmtime C APIでのanyref/arrayコピー関数の有無を含む) は十分ですか
2. §5.3 のreentrancy対策 (キュー+状態機械 Idle→InFrame→Delivering) に抜け漏れはありませんか
3. §15.3 のtrap復旧 (Module再利用/Store・Instance作り直し/全量再送/snapshot・restore) は一貫していますか
4. §16 の fine-grained bindings (Signal更新が直接SetStyle/SetTextを発行) は本当にI1より前に決めるべきですか。その場合の設計で足りますか
5. I0b失敗時の自前リアクティブコア (Signal/Var/Observer/split、数百行) の最小構成で足りますか
6. スクロールコンテナ (§1/§6/§8) のhost側実装とIRの関係は妥当ですか
7. 3ターゲット + 各環境分の .cwasm (§10) で配布は足りますか。wasmtime静的lib肥大への対処は十分ですか
8. §4 のバージョニング (フレーム番号+full/delta+Idのgeneration) に抜けはありませんか
9. v0.5 全体を通して、まだ残っている矛盾・曖昧さ・抜けを洗い出してください
10. §20.4 の廃案 (線形メモリABI、Zag.js、Airstream fork、6ターゲット) の判断に見落としはありませんか

## 参考

前回の精査返答24件: `docs/review/2026-12-13-claude-review-response.md` (v0.5ではその決定を本文へ反映済み。今回は「反映が正しくできているか」「新たに生まれた穴はないか」を見てください)
