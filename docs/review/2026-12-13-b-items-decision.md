# B1〜B6 判断事項の詳細と推奨案まとめ（SPEC v0.7 レビュー第3ラウンド）

B は機械的に決まらない「スコープ・コスト・方針」の判断。ここでは推奨案を採用した場合の決定内容を記す。
未確認事項は「未確認」と明記し、実測ゲートに回す。

## 決定サマリ（推奨案を採用）

| # | 判断 | 決定 | 確定ゲート |
|---|---|---|---|
| B1 | macOS 署名・公証配布 | v1 に含める。I0a とは別の I0c ゲート | I0c（署名・公証済みバイナリで wasmtime 起動 / .cwasm ロード / JIT 確認） |
| B2 | Linux arm64 / Windows arm64 | v1 対象外と明記 | I0c（Scala Native の Windows ARM64 実状況を確認） |
| B3 | TextField | v1 に含めない。CHAR イベントと「文字入力を受けるフォーカス」フラグのみ予約 | 今 |
| B4 | リアクティブ層 | 自前最小コアを本線。API は Airstream 互換。I0b で Airstream リンク可否を実測 | I0b |
| B5 | 外部 UI モジュール (MOD) | v1 では許さない。`solfege_abi_version` は v1 から出す。署名付き MOD は v2 | 今 |
| B6 | ポップアップ/モーダル/ツールチップ | 固定3レイヤーを v1 に含める | 今（IR 設計に影響） |

決める順: B4・B6（IR/API の形、戻せない）→ B3・B5（範囲を絞る、戻しやすい）→ B1・B2（実測してから確定）。

## B1 macOS の署名・公証

- 含める場合の作業: Apple Developer Program、Developer ID 署名、notarytool、entitlements、CI の鍵管理。
- 確認済み: Hardened Runtime では実行可能メモリ生成に `com.apple.security.cs.allow-jit` または `allow-unsigned-executable-memory` が必要（Apple 文書、eclecticlight）。
- 推論（未確認）: wasmtime の JIT も `.cwasm` のロードも実行可能メモリを作るため、公証アプリでも entitlement が要る可能性が高い。どちらで足りるかは未確認。
- 未確認: Steam 経由配布での公証要否。
- 付随: entitlement が付くと脅威モデルの説明が一段弱くなる。SPEC に明記する。
- 不可逆になる時点: 配布方針の公開時。

## B2 Linux arm64 / Windows arm64

- **訂正**: 「Scala Native が Windows aarch64 非対応」は未確認。公式 setup ページは「AMD64 と ARM64 のみ対応、Windows は 64bit のみ」と述べるだけで、Windows ARM64 を否定していない。Scala Native は ARM64、wasmtime も arm64 に対応している。
- 対象外にする実際の理由: CI ランナー・実機テスト・sokol バックエンド検証のコスト。
- SPEC の書き方: 「v1 非対象、v2 以降で再検討」。「不可能」とは書かない。
- I0c で Scala Native の Windows ARM64 実状況を確認する。
- 不可逆性は低い（対象は後から足せる）。

## B3 TextField

- 含めると必要になるもの: IME（変換中文字列、候補ウィンドウ位置。Win32 TSF/IMM、macOS NSTextInputClient、Linux IBus/fcitx）、カーソル・選択、クリップボード、BiDi、グラフェム単位削除、アクセシビリティ。IME が最大の未知数。
- v1 では CHAR イベント種別と「フォーカス要素が文字入力を受ける」IR フラグだけ予約する（これを欠くと後で IR が壊れる）。
- チャットや名前入力が必須のゲームは v1 では対象外。

## B4 リアクティブ層

- 確認済み: bare WasmModule は JS interop が全て無効で、到達可能な JS 参照があるとリンク失敗。
- Airstream 17.2.0 の `Transaction.scala` は `com.raquo.ew.{JsArray, JsMap}`、`js.UndefOr`、`JsPriorityQueue` を使用。`ew` が JS ファサードの可能性は高いが、ソース取得が 404 で**未確認**。
- 決定: 自前最小コア（Signal / Var / Observer、トランザクション、トポロジカル順更新、数百行規模）を本線。API は Airstream 互換にして差し替え可能にする。
- I0b で Airstream のリンク可否を実測（30 分程度）。リンクできれば選択肢を残す。
- 不可逆性は高い（ユーザーコードが使う API の形）。公開前に決める。

## B5 外部 UI モジュール (MOD)

- 許すと信頼境界が変わり、悪意ある wasm 前提で fuel / epoch / StoreLimiter / メモリ上限 / 署名検証 / パッチ数・ノード数上限の全てを実効させ、テストする必要がある。
- v1: wasm はゲーム作者がビルド時に同梱するもののみ。信頼境界は「ゲーム作者のコード」。
- `solfege_abi_version` は v1 から出す（A2）。

## B6 固定3レイヤー（popup / modal / tooltip）

- IR に所属レイヤー指定、ホスト側にヒットテスト順（上層優先）、フォーカストラップ、Esc 閉じ、クリップ例外が必要。固定3層に絞れば範囲は有限。
- 含めないと、後から層を足す際にヒットテストとフォーカスの前提が変わり IR が壊れる。
- 不可逆性は高い。

## 次のアクション

1. SPEC v0.8 に B3・B5・B6 の決定、B4 の方針、B1・B2 の I0c ゲートを反映する。
2. I0b: Airstream リンク可否の実測。
3. I0c: 署名・公証済みバイナリでの wasmtime 動作確認、entitlement の最小構成、Scala Native の Windows ARM64 状況、Steam 公証要否。
