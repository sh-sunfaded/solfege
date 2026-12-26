# Solfege

Scala Native製のゲームに、Scala 3だけでUIを付けるためのフレームワークです。WebViewは使いません。

- **UIが止まってもゲームは落ちない**: UIはゲームから隔離して動かします。無限ループやメモリ不足が起きたら、UIだけを作り直せます
- **型でつながる**: ゲームとUIの間でやり取りする状態とイベントはScalaの型で定義し、食い違いはコンパイル時に見つかります
- **ゲームの描画に重なる**: ゲームと同じ描画処理の中で、GPUに直接描きます

> **開発中です。** Linux x86_64とWindows x86_64で、UIを組み込んだ見本のゲームが動きます。性能の目標に届いていない項目があり、実物のGPUでの計測はこれからです([記録](docs/increments/2026-12-23-i6.md))。

## UIの書き方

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

- `:=` は決まった値、`<--` は値が変わると自動で更新される指定、`-->` は操作されたときの処理です。
- 並べ方はCSSのフレックスボックスに近く、`row` は横、`column` と `box` は縦に並べます。大きさの単位はpxです。

ボタンやスライダーなどの基本部品もあります。マウスでもキーボードでも操作できます。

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

使える部品は `panel`、`button`、`checkbox`、`slider`、`progressBar`、`tabBar`、`dialog` です。配色と大きさはテーマでまとめて変えられます。

## 動かしてみる

JDK 21、sbt 2.1系、Python 3、clangと、OSごとのライブラリが必要です。入れ方は[利用ガイド](docs/guide.md#必要環境)にあります。

```sh
python3 deps/fetch.py   # Cライブラリの取得(初回だけ)
scripts/run-i6.sh       # 見本のゲームのビルドと検査
```

自分のゲームへの組み込み方と、配布の手順も[利用ガイド](docs/guide.md)にあります。

## まだできないこと

- 文字の入力(IMEを含む)、縦書き、複数ウィンドウ
- 高DPI表示
- macOS

## ドキュメント

- [利用ガイド](docs/guide.md): 組み込み、配布、必要環境、検査、ディレクトリ構成
- [SPEC.md](SPEC.md): 仕様
- [examples/i6](examples/i6/): 見本のゲーム
- [proofs](proofs/README.md): 安全性について証明したことと、証明していないこと

## ライセンス

[LGPL-3.0-only](LICENSE)です。ゲームに静的リンクして配る場合は、Solfegeのソースと、Solfegeを差し替えてリンクし直すのに必要なファイルを渡せるようにしてください。依存ライブラリは[NOTICE](NOTICE)にあります。
