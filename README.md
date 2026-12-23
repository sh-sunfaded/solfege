# Solfege — Scala 3 一本で書くネイティブ描画ゲーム UI フレームワーク

Scala Native 製のゲームに、WebView を使わず Scala 3 だけで UI を足すためのフレームワークです。

- UI の計算は Scala.js で作った wasm を、wasmtime でゲームのプロセスに埋め込んで動かします。UI が無限ループやメモリ不足で止まってもゲームは落ちず、UI だけを作り直して続けます
- 描画は sokol_gfx で GPU に直接行い、ゲームのレンダーパスの中に混ざります
- UI とゲームの約束 (差分・イベント・状態) は Scala 3 の型で定義し、違反はコンパイル時に見つけます

仕様の正本は [SPEC.md](SPEC.md)、進み具合は [docs/stages.md](docs/stages.md)、increment ごとの結果は [docs/increments/](docs/increments/) にあります。

> 開発中です。いま動くのは UI の計算層と host 側の橋渡し (I1) までで、描画・テキスト・レイアウトはこれからです。

## UI の書き方

```scala
object Main extends SolfegeApp:
  val hp   = NumTopic(0, 2)                    // ゲームから届く状態 (hp, 最大 hp)
  val heal = AppEvent[Int](0x1001)             // ゲームへ送るイベント

  def view(): Element =
    val ratio = hp.int(0).combineWith(hp.int(1))((h, m) => if m > 0 then h.toFloat / m else 0f)
    column(
      padding := 8.px,
      text(fmt"HP ${hp.int(0)} / ${hp.int(1)}", fontSize := 20f),
      box(height := 6.px, width <-- ratio.map(r => (r * 100f).pct), backgroundColor := Color.rgb(0x40c060)),
      box(hover(backgroundColor) := Color.rgb(0x404060), onClick --> (_ => heal.emit(10)), text("回復"))
    )
```

`:=` は決まった値、`<--` は値が変わるたびに更新される束縛です。変わった値だけがゲーム側へ送られます。

## 必要環境

v1 の対象は **Linux x86_64 と Windows x86_64** です (macOS は v1.1 の予定)。

| | Linux | Windows |
|---|---|---|
| 共通 | JDK 21、sbt 2.1 系、Python 3、clang | 同左 (LLVM の clang と Visual Studio の C++ ビルドツール) |
| Boehm GC | `apt install libgc-dev` | `vcpkg install bdwgc --triplet x64-windows-static-md` を入れ、環境変数 `SOLFEGE_GC_HOME` で場所を渡す |

wasmtime などの C ライブラリは `deps/lock` に書かれた版とハッシュで `deps/fetch.py` が取得し、`deps/vendor/` に置きます。

## ビルドと検査

```sh
python3 deps/fetch.py      # C ライブラリの取得 (初回だけ)
scripts/run-i1.sh          # ビルド、単体テスト、ABI 検証、検査・計測・soak・fuzz
```

個別に動かす場合:

```sh
sbt "irJVM/testFull; uiJVM/testFull; hostJVM/testFull"   # JVM で動く単体テスト (test は変わった所だけ)
sbt "irNegative/checkNegative"                           # コンパイルできてはいけないコードの検査
```

CI は同じ検査を Linux x64 と Windows x64 で回します。

## 構成

| ディレクトリ | 内容 |
|---|---|
| `solfege-ir/` | UI と host の契約: ABI の数値表、差分とイベントの型、保持型ツリー |
| `solfege-ui/` | UI の計算層: リアクティブコアと要素の書き方 |
| `solfege-ui-abi/` | wasm の import/export の宣言だけを置く境界 (Scala 2.13。Scala 3.11 で撤去予定) |
| `solfege-host/` | ゲーム側: wasm の実行、フレームの調停、停止からの復旧 |
| `examples/` | increment ごとの検査とサンプル。`examples/i0a/` は最初の実証の記録 |

## 制限 (v1)

単一の画面、横書きテキスト、DPR 1.0 固定です。IME とテキスト入力、縦書き、マルチウィンドウは含みません。詳しくは [SPEC.md](SPEC.md) の §1 を参照してください。

## ライセンス

LGPL-3.0-only ([LICENSE](LICENSE))。静的リンクしてゲームを配布する場合、ソース提供の義務がかかるのは Solfege の部分です。依存ライブラリの一覧は [NOTICE](NOTICE) にあります。
