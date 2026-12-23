# Solfege — Scala 3 一本で書くネイティブ描画ゲーム UI フレームワーク

Scala Native 製のゲームに、WebView を使わず Scala 3 だけで UI を足すためのフレームワークです。

- UI の計算は Scala.js で作った wasm を、wasmtime でゲームのプロセスに埋め込んで動かします。UI が無限ループやメモリ不足で止まってもゲームは落ちず、UI だけを作り直して続けます
- 描画は sokol_gfx で GPU に直接行い、ゲームのレンダーパスの中に混ざります
- UI とゲームの約束 (差分・イベント・状態) は Scala 3 の型で定義し、違反はコンパイル時に見つけます

仕様の正本は [SPEC.md](SPEC.md)、進み具合は [docs/stages.md](docs/stages.md)、increment ごとの結果は [docs/increments/](docs/increments/) にあります。

> 開発中です。UI の計算層と host 側の橋渡し (I1)、図形と画像の描画 (I2)、日本語の文字 (I3)、操作とアニメーション (I4)、フレックスボックスのレイアウトと基本ウィジェット (I5) が動きます。残りは、実際のウィンドウとゲームにつなぐところ (I6) です。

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

`:=` は決まった値、`<--` は値が変わるたびに更新される束縛です。変わった値だけがゲーム側へ送られます。会話のような長い文章は、`Topic[Utf8Text]` で受けて `text(...)` に渡すと、UI 側の GC の負担になりません。

並べ方は CSS のフレックスボックスです。`row` は横に、`column` と `box` は縦に並べ、残りの場所は `flex := 1f` で分け合います。既定値が違う所 (縮まない、など) と、CSS と結果の違う場面は [SPEC.md](SPEC.md) の §6.1 にまとめてあります。

### 基本ウィジェット

`panel`・`button`・`checkbox`・`slider`・`progressBar`・`tabBar`・`dialog` があります。マウスでもキーボードでも操作できます。

```scala
val page  = Var(0)                               // UI だけが使う状態
val quiet = Var(false)
column(
  gap := 12.px,
  tabBar(page, Seq("音", "画面")),
  checkbox("後ろにあるときは鳴らさない", quiet),
  // ゲームが持つ値は、見せる値と、変えたいことの届け先を渡す。ゲームが topic を変えると、つまみが動く
  slider(Editable(volume.map(_.toFloat), v => setVolume.emit(v.toInt)), 0f, 100f, 5f),
  button("決定", backgroundColor := Color.rgb(0x3c9c70), onClick --> (_ => saved.emit(())))
)
```

中身は `box` と `text` の組み合わせなので、どの指定も付け足せ、後ろに書いたものが既定の見た目より優先します。配色と大きさは `given Theme = Theme.dark.copy(...)` でまとめて変えられます。

## ゲームへの組み込み

`sg_setup` を済ませた後に起動し、毎フレームこの順に呼びます。

```scala
Launcher.start(HostConfig(fonts = Vector("main"), surfaceWidth = 1280, surfaceHeight = 720), wasm) match
  case Left(e) => println(e.message)      // 起動できなかった理由
  case Right(ui) =>
    ui.setFont("main", fontFile)          // TTF / OTF の中身 (Array[Byte])。Solfege には英数字だけの字形しか入っていない
    // ここから毎フレーム
    events.foreach(ui.injectEvent)        // OS から届いた入力。例: Input.Down(x, y)、Input.KeyDown(KeyCode.Enter)
    ui.beginFrame(dtUs)                   // 前のフレームからの時間 (マイクロ秒)
    for Handled(input, consumed) <- ui.takeConsumed() do
      if !consumed then play(input)       // UI が使わなかった入力だけをゲームで使う
    ui.topics.put(hp, Array(80L, 100L))   // ゲームの状態を渡す
    ui.endFrame()                         // UI の計算からアップロードまで。レンダーパスの外で呼ぶ
    // sg_begin_pass とゲームの描画
    ui.draw()                             // 同じパスの中で、ゲームの絵の上に重ねる
    // sg_end_pass と sg_commit
```

どの呼び出しも失敗を `Result` で返し (上の例では受け取っていません)、例外は投げません。UI が止まったフレームでも `draw()` は最後の画面を描きます。

どの要素に届けるか、UI とゲームのどちらの入力かは Solfege が決めます。ボタンや板の上の操作は UI のもの、何もない所の操作はゲームのもので、押したのを受け取った側が離したのも受け取ります。UI の要素に `focusable := true` を付ければ、Tab・方向キー・Enter でも操作できます。載せたとき・押したときの見た目は `hover(...)` や `active(...)` に値を書くだけで変わり、その計算はゲーム側で済むので UI の wasm は動きません。決まりの全体は [SPEC.md](SPEC.md) の §8 にあります。

## 必要環境

v1 の対象は **Linux x86_64 と Windows x86_64** です (macOS は v1.1 の予定)。

| | Linux | Windows |
|---|---|---|
| 共通 | JDK 21、sbt 2.1 系、Python 3、clang | 同左 (LLVM の clang と Visual Studio の C++ ビルドツール) |
| Boehm GC と描画 | `apt install libgc-dev libgl-dev libegl-dev` (検査には Mesa の llvmpipe も使う) | `vcpkg install bdwgc --triplet x64-windows-static-md` を入れ、環境変数 `SOLFEGE_GC_HOME` で場所を渡す |

wasmtime などの C ライブラリは `deps/lock` に書かれた版とハッシュで `deps/fetch.py` が取得し、`deps/vendor/` に置きます。

## ビルドと検査

```sh
python3 deps/fetch.py      # C ライブラリの取得 (初回だけ)
scripts/run-i1.sh          # UI の計算層と host: ビルド、単体テスト、ABI 検証、検査・計測・soak・fuzz
scripts/run-i2.sh          # 描画: ゴールデン画像との比較、参照実装との比較、計測 (GPU も画面も要りません)
scripts/run-i3.sh          # 文字: 整形の既知答案、輪郭との比較、ゴールデン画像、計測
scripts/run-i4.sh          # 操作: マウス・キーボードから画面の変化まで、ゴールデン画像、計測
scripts/run-i5.sh          # レイアウトとウィジェット: ブラウザーの答えとの比較、差分 = 全体の試験、ゴールデン画像、計測
```

個別に動かす場合:

```sh
sbt "irJVM/testFull; uiJVM/testFull; hostJVM/testFull; layoutJVM/testFull; gfxJVM/testFull; textJVM/testFull; gameJVM/testFull"   # JVM で動く単体テスト (test は変わった所だけ)
sbt "irNegative/checkNegative"                           # コンパイルできてはいけないコードの検査
```

CI は同じ検査を Linux x64 と Windows x64 で回します。

## 構成

| ディレクトリ | 内容 |
|---|---|
| `solfege-ir/` | UI と host の契約: ABI の数値表、差分とイベントの型、保持型ツリー |
| `solfege-ui/` | UI の計算層: リアクティブコアと要素の書き方、基本ウィジェット |
| `solfege-ui-abi/` | wasm の import/export の宣言だけを置く境界 (Scala 2.13。Scala 3.11 で撤去予定) |
| `solfege-host/` | ゲーム側: wasm の実行、フレームの調停、停止からの復旧 |
| `solfege-layout/` | 要素の位置と大きさの計算 (Yoga によるフレックスボックス) |
| `solfege-gfx/` | 図形をまとめて GPU で描く部分 (sokol_gfx) と画像の管理 |
| `solfege-text/` | 文字: 整形 (HarfBuzz)、行分割と禁則、字形の絵 (FreeType) |
| `solfege-game/` | ゲームに組み込む入口 (`Launcher` と `Solfege`)。上の 4 つを束ね、入力の振り分け・スクロール・アニメーションを受け持つ |
| `examples/` | increment ごとの検査とサンプル。`examples/i0a/` は最初の実証の記録 |

## 制限 (v1)

単一の画面、横書きテキスト、DPR 1.0 固定です。IME とテキスト入力、縦書き、マルチウィンドウは含みません。詳しくは [SPEC.md](SPEC.md) の §1 を参照してください。

## ライセンス

LGPL-3.0-only ([LICENSE](LICENSE))。静的リンクしてゲームを配布する場合、ソース提供の義務がかかるのは Solfege の部分です。依存ライブラリの一覧は [NOTICE](NOTICE) にあります。
