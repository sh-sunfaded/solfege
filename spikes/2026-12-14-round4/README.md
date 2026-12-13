# spikes/2026-12-14-round4 (使い捨て実験)

第4回精査 (`docs/review/2026-12-14-review-round4.md`) の実測に使った最小コード。本実装ではない。solfege-ir/ui/host には何も足していない。

| ディレクトリ | 内容 | 主な結果 |
|---|---|---|
| `min/` | `@WasmExport` 1 個だけの bare WasmModule。`-Dsv=<Scala版>` で切替 | Scala 3 では .wasm が出力されない / 3.8〜3.10.0 はリンク不能 |
| `hello-wasm/` | 数値のみ Hello (I0a 相当)。export/import 一式、trap 誘発、route (b) 用配列 export | Scala 2.13.18 でのみ成立。fullopt 47,019 B |
| `harness/harness.c` | wasmtime v51 C API の計測ハーネス (scalar/routea/routeb/host2wasm/traps/soak) | 本文 §3 の数値 |
| `harness/recover.c` | trap 後の Store/Instance 再生成の最小確認 | 繰り返し復旧可 |
| `native-host/` | Scala Native 0.5.13 + Scala 3.9.0 + sbt 2.1.2 から wasmtime 静的 lib を C shim 経由で呼ぶ (C12) | ビルド・実行成立。Scala コールバックは遅い |
| `airstream/` | Airstream 17.2.0 を bare WasmModule にリンク (C5) | 予測どおり失敗 |
| `glue213/` | 回避策 A': export/import 宣言だけ Scala 2.13 の `glue`、本体は Scala 3 の `app` (報告書 §7.3) | Scala 3.10.1 / 3.10.2-RC2 で成立、route (a) 約 9.4 ns/パッチ。3.9.0 は不成立 |
| `repro-issue/` | issue 用の最小再現と、隔離環境での版ごとの再現テスト (報告書 §7.7) | 23 回すべて一致。上流 main では修正済み (3.11.0 予定) |
| `scala3-wasm-poc/` | Scala 3.10.1 の Scala.js バックエンドを IR 1.23 に上げて wasm 注釈を実装した試作 (§7.4)。上流向けの下書き | `Hello.scala` が Scala 3 単独で動作、2.13 と同等の数値 |

## 再現手順 (Linux x86_64)

```sh
# 前提: JDK 21, sbt 2.1.2, clang 18, libgc-dev, wasmtime v51.0.0 C API を /opt/tools/wasmtime-v51.0.0-x86_64-linux-c-api に展開
cd hello-wasm && sbt -batch "clean; fullLinkJS"           # scalaVersion 既定 2.13.18
W=$PWD/target/out/sjs1/scala-2.13.18/hello-wasm/hello-wasm-opt/main.wasm
cd ../harness
C=/opt/tools/wasmtime-v51.0.0-x86_64-linux-c-api
gcc -O2 -o harness harness.c -I$C/include $C/lib/libwasmtime.a -lpthread -ldl -lm
./harness $W scalar; ./harness $W routea; ./harness $W routeb; ./harness $W host2wasm
FUEL=1 EPOCH=1 ./harness $W traps; MEMLIM=33554432 FUEL=1 EPOCH=0 ./harness $W traps
./harness $W soak 1000000
# Scala 3 再現
cd ../min && sbt -batch -Dsv=3.10.1 "clean; fullLinkJS"    # 成功表示だが .wasm なし
cd ../glue213 && sbt -batch "app/fullLinkJS"          # -Dsv=3.9.0 にすると F2 で失敗
# 試作コンパイラ (cs, java 17+ が必要。作業は scala3-wasm-poc/work/)
cd ../scala3-wasm-poc && ./build.sh && cd link && sbt -batch fullLinkJS
cd ../native-host && sbt -batch -Dsv=3.9.0 -Dgc=boehm nativeLink && ./target/out/native0.5/scala-3.9.0/native-host/native-host $W
```

環境変数: `FUEL`/`EPOCH`/`UNCHECKED` (0/1)、`MEMLIM` (StoreLimiter の memory 上限 bytes、0 で limiter なし、既定 32MiB)。
