# Solfege — Scala 3 一本で書くネイティブ描画ゲーム UI フレームワーク

Scala Native 製のゲームに、WebView を使わず Scala 3 だけで UI を足すためのフレームワークです。

- UI の計算は Scala.js で作った wasm を、wasmtime でゲームのプロセスに埋め込んで動かします。UI が無限ループやメモリ不足で止まってもゲームは落ちず、UI だけを作り直して続けます
- 描画は sokol_gfx で GPU に直接行い、ゲームのレンダーパスの中に混ざります
- UI とゲームの約束 (差分・イベント・状態) は Scala 3 の型で定義し、違反はコンパイル時に見つけます
- UI が何を送ってきても、ゲームのメモリを壊したり、決まった量を超えて使ったりできないように作っています。守りの中心の部品は Lean 4 で証明し、残りは悪意のある UI の役などで検査しています (言えたことと、証明していないことは [proofs/README.md](proofs/README.md))

仕様の正本は [SPEC.md](SPEC.md)、進み具合は [docs/stages.md](docs/stages.md)、increment ごとの結果は [docs/increments/](docs/increments/) にあります。

> v1 の範囲 (I1〜I6) はひととおり動きます。小さなアクションゲームにつないだ見本が [examples/i6](examples/i6/) にあります。実物の GPU での計測はまだで、性能の目標に届いていない項目があります ([I6 の記録](docs/increments/2026-12-23-i6.md))。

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

`:=` は決まった値、`<--` は値が変わるたびに更新される束縛です。変わった値だけがゲーム側へ送られます。会話やお知らせのように、画面に出すだけの文字は、`Topic[Utf8Text]` で受けて `text(...)` に渡すと、UI 側の GC の負担になりません (`String` は 1 文字ごとに 3 個のオブジェクトを作ります)。大きさはどれも px で、`lineHeight` も CSS のような倍率ではありません。

名札や飛び出す数字のように毎フレーム動くものは、`position := Position.Absolute` にして `left` と `top` を px で動かします。位置だけの変化なら、レイアウトは計算し直しません。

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

Solfege は sokol の画像と view の枠を、「`HostConfig.atlases` に書いた画像の数 + 2」ずつ使います。`sg_setup` に渡す `image_pool_size` (既定 128) と `view_pool_size` (既定 256) は、ゲームが使う数にこれを足しても足りるようにしてください。足りないときは、`Launcher.start` が理由を返します。

UI から届くイベントは `ui.host.on(heal)(n => …)` で受けます。呼ばれるのは `endFrame` の中です。そこでは求めを覚えておくだけにして、次のフレームの始めにまとめて行うと、ゲームの絵と UI が同じフレームで変わります。

ウィンドウに sokol_app を使っているなら、届いたイベントは `SappInput.of(…)` で `Input` に変わります。ウィンドウを開くところから終わるところまでの見本は [Window.scala](examples/i6/game/src/main/scala/solfege/i6/Window.scala) と [Game.scala](examples/i6/game/src/main/scala/solfege/i6/Game.scala) です。

UI の wasm の GC は、互いを参照するオブジェクトを片付けられません。画面が大きく変わる区切り (題名へ戻るときなど) で `ui.recycleUi()` を呼び、UI を作り直してください。画面はゲームが渡した状態から元に戻ります。

どの要素に届けるか、UI とゲームのどちらの入力かは Solfege が決めます。ボタンや板の上の操作は UI のもの、何もない所の操作はゲームのもので、押したのを受け取った側が離したのも受け取ります。UI の要素に `focusable := true` を付ければ、Tab・方向キー・Enter でも操作できます。載せたとき・押したときの見た目は `hover(...)` や `active(...)` に値を書くだけで変わり、その計算はゲーム側で済むので UI の wasm は動きません。決まりの全体は [SPEC.md](SPEC.md) の §8 にあります。

## 配布する

ゲームは 1 つの実行ファイルになります。UI の wasm は、ビルドの途中で機械語にして (`.cwasm`) 実行ファイルに入れるので、遊ぶ人の機械でコンパイルを待つことはありません。

`build.sbt` の `embedUi(UI のプロジェクト)` をゲームのプロジェクトに付けると、次の 3 つが `nativeLink` のたびに行われます (見本は `i6Game`)。

1. UI を wasm にする (`fullLinkJS`)
2. `solfege-precompile <main.wasm> <出力先>` で、`.cwasm` と、それを実行ファイルに入れる C のソースを作る
3. ゲームと一緒にコンパイルしてリンクする

ゲームは `Launcher.start` の代わりに `Launcher.startEmbedded(cfg)` を呼びます。起動のたびに SHA-256 を照合し、合わないときや、`.cwasm` を作ったときと違う設定 (`fuel` など) で起動したときは、一緒に入れてある `.wasm` をその場でコンパイルして続けます。どちらになったかは `ui.host.loadedBy` で分かります。

遊ぶ人の機械に要る共有ライブラリは、見本のゲームでは次のとおりです。

| | 要るもの |
|---|---|
| Linux x64 | glibc 2.38 以上、libstdc++ (GLIBCXX_3.4.32 以上)、libGL、libX11、libXi、libXcursor (Ubuntu 24.04 でビルドした場合) |
| Windows x64 | Windows 10 以降の OS の部品 (Direct3D 11 など) と、Microsoft Visual C++ 再頒布可能パッケージ (`MSVCP140.dll`・`VCRUNTIME140.dll`・`VCRUNTIME140_1.dll`)。動かして確かめたのは Windows Server 2025 だけ |

気をつけること:

- **Linux では、対象にするいちばん古いディストリビューションでビルドする**。新しい glibc や libstdc++ でビルドすると、古いものしか無い機械では起動しません
- **フォントは自分で添える**。実行ファイルに入っているのは英数字だけの予備のフォントです
- **ライセンスの表示を付ける**。[NOTICE](NOTICE) の「配布物に入るもの」が対象です
- **Solfege は LGPL-3.0-only** です。静的にリンクして配るときは、Solfege のソースに加えて、Solfege を差し替えてリンクし直すのに要るもの (ゲームのオブジェクトファイルなど) も渡せるようにする決まりがあります (LGPL-3.0 の 4 条 d)

## 必要環境

v1 の対象は **Linux x86_64 と Windows x86_64** です (macOS は v1.1 の予定)。

| | Linux | Windows |
|---|---|---|
| 共通 | JDK 21、sbt 2.1 系、Python 3、clang | 同左 (LLVM の clang と Visual Studio の C++ ビルドツール) |
| Boehm GC と描画 | `apt install libgc-dev libgl-dev libegl-dev` (検査には Mesa の llvmpipe も使う)。ウィンドウを開くゲームには `libx11-dev libxi-dev libxcursor-dev` も | `vcpkg install bdwgc --triplet x64-windows-static-md` を入れ、環境変数 `SOLFEGE_GC_HOME` で場所を渡す |
| 本物のウィンドウの検査 (`run-i6.sh`) | `apt install xvfb libxtst-dev` | 要らない |

上の Linux のパッケージ名は Ubuntu / Debian のものです。**Fedora** では次のとおりにします。

```sh
sudo dnf install gc-devel mesa-libGL-devel mesa-libEGL-devel libX11-devel libXi-devel libXcursor-devel \
  libXtst-devel xorg-x11-server-Xvfb make
scripts/gc-static.sh       # 静的な Boehm GC を作る (初回だけ)
```

ウィンドウを開くゲームは GC を実行ファイルに入れるので `libgc.a` が要りますが、Fedora はどのパッケージにも入れていません。`scripts/gc-static.sh` は `deps/lock` に書いた版の Boehm GC を取得して `deps/vendor/gc-static/` に作り、ビルドはそれがあれば自動で使います (環境変数 `SOLFEGE_GC_HOME` を渡したときは、そちらが先)。JDK は 21 を使ってください (`JAVA_HOME` で指定できます)。

wasmtime などの C ライブラリは `deps/lock` に書かれた版とハッシュで `deps/fetch.py` が取得し、`deps/vendor/` に置きます。

## ビルドと検査

```sh
python3 deps/fetch.py      # C ライブラリの取得 (初回だけ)
scripts/run-i1.sh          # UI の計算層と host: ビルド、単体テスト、ABI 検証、検査・計測・soak・fuzz
scripts/run-i2.sh          # 描画: ゴールデン画像との比較、参照実装との比較、計測 (GPU も画面も要りません)
scripts/run-i3.sh          # 文字: 整形の既知答案、輪郭との比較、ゴールデン画像、計測
scripts/run-i4.sh          # 操作: マウス・キーボードから画面の変化まで、ゴールデン画像、計測
scripts/run-i5.sh          # レイアウトとウィジェット: ブラウザーの答えとの比較、差分 = 全体の試験、ゴールデン画像、計測
scripts/run-i6.sh          # 見本のゲーム: 台本どおりの操作、本物のウィンドウ、長時間の自動操作、フレーム時間、起動の時間
scripts/run-guard.sh       # 守り: 悪意のある UI の役を動かし、上限で止まることを確かめる
```

守りの証明の検査は Linux だけで動きます。先に Lean などを取得してください (Lean は 661 MB、広げると 3.3 GB)。

```sh
python3 deps/fetch.py wasmtime lean yoga harfbuzz freetype mplus1p-regular notosansjp
scripts/run-proofs.sh check
```

個別に動かす場合:

```sh
sbt "irJVM/testFull; uiJVM/testFull; hostJVM/testFull; layoutJVM/testFull; gfxJVM/testFull; textJVM/testFull; gameJVM/testFull"   # JVM で動く単体テスト (test は変わった所だけ)
sbt "irNegative/checkNegative"                           # コンパイルできてはいけないコードの検査
```

CI は同じ検査を Linux x64 と Windows x64 で回します (証明は Linux だけ)。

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
| `solfege-precompile/` | UI の wasm を、実行ファイルに入れる形にするビルド用の道具 |
| `examples/` | increment ごとの検査とサンプル。`examples/i6/` は見本のゲーム、`examples/guard/` は悪意のある UI の役、`examples/i0a/` は最初の実証の記録 |
| `proofs/` | 守りの証明 (Lean 4) と、実装との突き合わせ |

## 制限 (v1)

単一の画面、横書きテキスト、DPR 1.0 固定です。IME とテキスト入力、縦書き、マルチウィンドウは含みません。詳しくは [SPEC.md](SPEC.md) の §1 を参照してください。

## ライセンス

LGPL-3.0-only ([LICENSE](LICENSE))。静的リンクしてゲームを配布する場合、ソース提供の義務がかかるのは Solfege の部分です (リンクし直すのに要るものも渡せるようにします。「[配布する](#配布する)」を参照)。依存ライブラリの一覧は [NOTICE](NOTICE) にあります。
