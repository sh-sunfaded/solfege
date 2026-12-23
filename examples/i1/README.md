# examples/i1 — IR 契約・リアクティブコア・host の検査と計測 (I1)

SPEC §11 の I1。本物の UI 層 (`solfege-ui`) で書いた画面を wasm にし、Scala Native の host から動かして、契約・復旧・時間・メモリを確かめる。描画はまだ無い (I2 から)。結果は `docs/increments/2026-12-23-i1.md`。

## 構成

| ディレクトリ | 内容 |
|---|---|
| `ui/` | 計測用の画面 (HUD 100 ノード / 並べ替える一覧 / 循環 soak / 大量の値 / 故障の注入)。場面は topic で切り替える |
| `app/` | ランナー `i1`。CHECK が 1 つでも FAIL なら終了コード 1 |
| `testdata/` | 受け入れてはいけないモジュール (solfege 以外の import、ABI 版違い) |
| `logs/` | 記録に使った実行のログ |

計測の共通部品は `examples/kit/`。

## 動かし方

リポジトリのルートで実行する。前提は [README](../../README.md#必要環境) と同じ。

```sh
scripts/run-i1.sh          # ビルド → 単体テスト → ABI 検証 → 検査・計測・soak・fuzz (結果は out/i1/)
scripts/run-i1.sh check    # ビルド済みのものを検査だけ
```

ランナーを直接呼ぶ場合:

```sh
i1 precompile main.wasm --out main.cwasm      # 事前コンパイル
i1 verify main.wasm [--dev 開発版.wasm] [--fixtures examples/i1/testdata]
i1 bench  main.wasm [--cwasm main.cwasm] [--frames 20000]
i1 soak   main.wasm [--cwasm main.cwasm] [--frames 200000] [--deadline ms]
i1 fuzz   main.wasm [--cwasm main.cwasm] [--frames 20000] [--seed 1] [--deadline ms]
```

共有の機械で動かすときは `SOLFEGE_PERF=report` で時間のしきい値を合否から外し、`SOLFEGE_DEADLINE` で soak と fuzz の制限時間を延ばす (CI の設定がこれ)。
