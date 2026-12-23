# examples/i0a — 数値のみ Hello wasm の wasmtime 往復 (I0a)

> **記録**: 2026-12-14 時点の実装をそのまま残したもの。本実装はルートの `solfege-*` モジュールと [examples/i1](../i1/) 以降にあり、このディレクトリはルートのビルドにも CI にも含まれない。

SPEC v0.9 §11 の I0a。Scala.js 1.23 の bare WasmModule で作った UI 計算層を、Scala Native ホストが wasmtime v51 C API で埋め込み、数値のみの ABI (§17) で往復させる。計測結果は `docs/increments/2026-12-14-i0a.md`。

## 構成 (SPEC §3 / §19)

| sbt プロジェクト | ディレクトリ | 言語・プラットフォーム | 役割 |
|---|---|---|---|
| `irJS` / `irNative` / `irJVM` | `solfege-ir/` | Scala 3.10.1、crossProject (JS/Native/JVM) | ABI 定数 (版、op、config key、Id のビット配置) |
| `uiAbi` | `solfege-ui-abi/` | Scala 2.13.18、Scala.js | `@WasmExport` / `@WasmImport` の宣言だけ。Scala 3.11.0 で撤去 |
| `ui` | `solfege-ui/` | Scala 3.10.1、Scala.js bare WasmModule | Hello UI (保持型ノード表、full snapshot、差分 SET_PROP、状態 push) |
| `host` | `solfege-host/` | Scala 3.10.1、Scala Native 0.5.13 (boehm) | wasmtime C shim (`resources/scala-native/solfege_wasmtime.c`)、FFI、状態機械、trap 復旧 |
| `i0a` | `i0a-app/` | Scala 3.10.1、Scala Native | 計測ランナー (CHECK 行で合否) |

- `uiAbi` は Scala 2.13、`ui` は Scala 3 なので sbt の `dependsOn` は使えない。`ui` は `uiAbi` の成果物を `unmanagedClasspath` に載せる (round4 の glue213 と同じ)
- `ui` の `I0aEvent` (0x1000〜、アプリ定義の kind) は計測用の故障注入。フレームワークの ABI ではない
- `testdata/*.wat` は不正モジュール (solfege 以外の import、ABI major 不一致)

## 実行

```sh
# 前提 (Linux x86_64): JDK 21, sbt 2.1.2, clang, libgc-dev, python3,
#   wasmtime v51.0.0 C API を /opt/tools/wasmtime-v51.0.0-x86_64-linux-c-api (または WASMTIME_C_API),
#   wabt 1.0.37 (wat2wasm / wasm-objdump)
scripts/run-i0a.sh            # ビルド → ABI 検証 → 計測 (logs/ に出力)
SOAK=20000 scripts/run-i0a.sh # soak を短くして試す
```

`scripts/abi_check.py` は wasm-objdump -h のセクション一覧と、最小パーサでの import/export 一覧から ABI を検証する (wabt 1.0.37 は WasmGC の型を読めないため)。wasm-features の要否はランナーが wasmtime の検証プローブ (機能を 1 つ切って検証が通るか) で判定する。
