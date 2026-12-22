# 採決記録: macOS の v1 対象外化 (2026-12-15)

## 決定
macOS (arm64) は **v1 の対象外**とし、**v1.1 以降**で署名・公証つき配布を目指す。これは B1 (v1 に公証 macOS を含める、I0c ゲート) の改訂である。

## 根拠
- I0c (公証済みバイナリでの .cwasm/JIT 実行確認、C8) は macOS 実機が必要だが、プロデューサーは macOS 実機を持っていないため実機確認不可 (2026-12-15)
- 机上調査では entitlement 第一候補は `com.apple.security.cs.allow-unsigned-executable-memory` だが、未検証のまま v1 に出すのはリスクが大きい
- v1 ターゲットは **Linux x86_64 / Windows x86_64 の 2 環境**に絞る (B2 の arm64 と同じ扱い: 「不可能」ではなく「v1 対象外」)

## 影響
- SPEC §10 の v1 ターゲット表記 (3環境) は次版 (v0.11) で 2環境へ改訂する。§1 の「macOS は署名・公証付きで配布 (B1、I0cゲート)」も v1.1 へ書き換える
- v1 出荷判定の CI matrix は 2ターゲット (Linux x64 / Windows x64) に絞る
- I0c は v1.1 の入口で実施 (実機または Actions macOS runner + Apple Developer Program で公証のみ自動化)
- C8 (公証の実測) は v1.1 まで持ち越し
