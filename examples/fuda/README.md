# 祓い札 — Solfege の見本のゲーム

札で妖をはらう、1 人用の札の戦いです。月夜の参道に出る五つの妖をはらえば、夜が明けます。

![戦いの画面](docs/battle.jpg)

Solfege のスナップショット版 `0.1.0-SNAPSHOT` を、外のプロジェクトと同じように依存として使っています。ルートの `build.sbt` とは別の、独立した sbt のビルドです。画面に出るものは、背景や妖の絵も含めて、すべて Solfege の UI が描いています。

## 動かす

要るものは、[ルートの README の「必要環境」](../../README.md#必要環境) と同じです。リポジトリのルートで次を動かします。

```sh
examples/fuda/setup.sh                                        # Solfege をこの機械に入れて、ゲームを作る
examples/fuda/target/out/native0.5/scala-3.10.1/fuda/fuda     # 始める
```

`setup.sh` は、C のライブラリとフォントを取得し、スナップショット版を `~/.ivy2/local` に置いて (`publishLocal`)、ゲームをビルドします。ゲームだけを直したときは、`examples/fuda` で `sbt game/nativeLink` を動かせば足ります。

自動で遊ぶ様子を見るには `--auto` を付けます。`--seed 376` のように種を渡すと、札の出方がいつも同じになります。

## 遊び方

- 札を押すと、左上の数だけ気を使って、効き目が出ます。気は番のはじめに 3 に戻ります
- 妖が次にすることは、いつも横に見えています。攻めが来るなら、守りで受けます
- 番を終えると、残った手札は捨て札へ行きます。山札が尽きたら、捨て札を混ぜて山札に戻します
- 妖をはらうたびに、札を 1 枚もらうか、休んで体力を 15 戻すかを選びます

| キー | すること |
|---|---|
| 1〜8 | 手札を使う |
| E | 番を終える |
| Esc | 休む・窓を閉じる |
| Tab・矢印・Enter | 選んで決める |

## 作り

| 場所 | 中身 |
|---|---|
| `core/` | 札と妖と戦いの規則。`Contract.scala` は、ゲームと UI の間の約束 (状態とイベントの型) |
| `ui/` | 画面。Scala.js で wasm になる |
| `game/` | 旅の進行と、ウィンドウ (sokol_app)。UI の wasm は、実行ファイルに入る |
| `art/` | 絵を塗る小さな道具と、背景・妖・札の絵。画像のファイルは持たず、始めるときに塗る |

規則と進行はゲームが持ち、UI は、見せることと「この札を使いたい」と伝えることだけをします。

Solfege の使い方の例として見るなら、次の所です。

| 見たいこと | 場所 |
|---|---|
| 外のプロジェクトから Solfege を使う設定 | [`build.sbt`](build.sbt) |
| 状態とイベントの型を決める | [`Contract.scala`](core/src/main/scala/fuda/Contract.scala) |
| 1 フレームの流れ (状態を渡す、イベントを受ける、UI が使わなかったキーを使う) | [`Game.scala`](game/src/main/scala/fuda/Game.scala) の `frame` |
| UI を起動し、フォントと画像を渡す | [`Main.scala`](game/src/main/scala/fuda/Main.scala) の `open` |
| 並びを追いかけて動き、使うと飛んでいく手札 | [`Field.scala`](ui/src/main/scala/fuda/ui/Field.scala) の `slip` |
| 窓、タブ、スクロール、説明の吹き出し | [`Screens.scala`](ui/src/main/scala/fuda/ui/Screens.scala) の `Piles`、[`Look.scala`](ui/src/main/scala/fuda/ui/Look.scala) の `Hints` |

## 確かめる

```sh
(cd examples/fuda && sbt coreJVM/testFull)    # 規則の試験
examples/fuda/check.sh                        # ウィンドウを開いて、自動で旅を 1 つ通す (1 分半ほど)
```

規則の試験は、自動の遊び手に 2000 回の旅をさせて、難しさも確かめます (勝つのは 3 回に 1 回ほど)。CI は、Linux x64 と Windows x64 で `setup.sh` と `check.sh` を動かします。

まだ確かめていないこと:

- 実物の GPU では動かしていません。ここまでの検査は、CPU で描くドライバで行いました
- HiDPI の画面では動かしていません

音はありません。ゲームパッドでは遊べません。

## 自分のプロジェクトで使う

[`build.sbt`](build.sbt) を手本にしてください。Solfege のソースの場所は、環境変数 `SOLFEGE_HOME` で渡します。C のライブラリとヘッダは jar に入らないので、ビルドのときにソースの `deps/vendor` などを読むためです。
