# 守りの証明

UI の wasm が何をしてきても、ゲームは落ちず、メモリは壊れず、1 フレームの仕事も使うメモリも決まった量を超えない。この主張のうち、下の表の部品が受け持つ分を、[Lean 4](https://lean-lang.org/) で証明したもの。検査にだけ使い、配布物には入らない。

**「Solfege に脆弱性がない」ことの証明ではない。** 言えたのは下の表のことで、「信じているもの」と「証明していないこと」に書いたことは含まない。見つかった脆弱性と直し方は [docs/increments/2026-12-24-proofs.md](../docs/increments/2026-12-24-proofs.md) にある。

## 言えたこと

次の部品について、実装と同じ分岐を持つ関数を Lean で書き、どんな入力がどんな順に何回来ても次のことが成り立つと証明した。どれも、配列の外の読み書きのような「あってはならないこと」が起きないことを含む。

| 部品 | 実装 | 証明 (`Solfege/`) | 言えること |
|---|---|---|---|
| wasm から呼ばれる側 | `slf_wasmtime.c` の import | `Emit` | バッファの外に書かず、数える変数はあふれない。入りきらなかったパッチは、必ずその数を覚えている |
| 値の検査 | `Utf8`・`F32`・`PropTable` | `Utf8` `Values` `Table` | 検査を通る文字列は、正しい UTF-8 のすべてで、それ以外は通らない。通った小数は有限で絶対値 100 万まで、番号はそのプロパティの範囲の中 |
| パッチと木 | `PatchDecoder`・`RetainedTree`・`LongMap` | `Decoder` `Node` `Nodes` `Shape` `LongMap` `Tree*` | 親と子は食い違わず、輪もない。要素の数・深さ・文字の総量は上限まで。1 フレームの手間は、上限と 1 操作ぶんまで。壊れたパッチの後は、組み立て直すまで差分を受け付けない |
| 子の並びの配列 | `TreeNode.insertKid`・`removeKid` | `Kids` | 並びは、リストに入れたり抜いたりしたものと同じ。配列の大きさは、いつも子の数の 4 倍 + 4 まで。伸び縮みのために写す数は、ならして 1 回 6 個まで |
| UI の寿命とフレーム | `SolfegeHost`・`Solfege` | `Host*` | 止まった UI や片付けた資源を使わず、制限時間なしで UI を動かさない。ゲームの関数が途中で何を呼んでも、例外を投げても同じ。作り直しは、決めた期間に決めた回数まで |
| 文字列を字形に直す | `Chars`・`Fonts`・`Shaper` | `Chars` `Shaping*` | HarfBuzz に渡す範囲は、文字列の中の、文字の切れ目から切れ目まで。手間は長さに比例する |
| 行に分ける | `Typesetter` | `Lines*` | できた行は字形の列の中を指す。手間は字形の数に比例する |
| 覚えておく表 | `Cache`・`Shaper`・`TextEngine` の組み合わせ | `Cache` `Memo` | 使う字形は、いつも、頼まれた文字列を頼まれたフォントで直したもの。覚える量は、2 × (1 MiB + いちばん大きい 1 件) まで |
| 字形の絵の置き場 | `GlyphStore`・`Skyline` | `Skyline` `Glyphs*` | 絵を写す先は板の中で、互いに重ならない。板は 16 枚まで、1 回に描く絵は 1,024 個と、決まった手間まで |
| 画像の置き場 | `AtlasPool` | `Atlas*` | GPU に置く画像は、いつも、合わせて上限 (`atlasBudgetMiB`) まで。1 つの画面のために送るのは、画面が使うものだけで、1 枚につき 1 度。GPU が受け取らなかった分も合わせて、上限まで。画面の画像が上限に収まり、GPU が受け取るなら、すべて置かれる |
| 描く図形 | `Scene` | `Scene*` | 図形・描画命令・塗る量は上限まで。描画命令が指すのは送った図形の中で、切り抜く矩形は画面の中 |
| 入力 | `InputQueue` | `Input` | ボタンとキーは 1 つも消えず、順も変わらない。溜まるのは上限まで。画面を調べ直す回数は、移動以外の数 × 2 + 1 まで (位置として読めない移動の分だけ増える) |
| 要素の集まり | `NodeSet` | `NodeSet` | 中身は、足したものから外したものを除いたもの。数は木の置き場の大きさまで |
| 状態の受け渡し | `StateWriter`・`Topics` | `Topics` | UI に渡るのは、最後に入れた値そのもの。前の値の残りは渡らない |
| UI のログ | `UiLogDecoder` | `UiLog` | 溜めるのは 1,024 バイトまで。文字列に戻すのは、検査を通ったものだけ |
| SHA-256 | `slf_sha256.c` | `Sha` | どんな長さの入力でも、規格 (FIPS 180-4) のとおりの値になる |
| C の小さな関数 | `slf_wasmtime.c` の `set_msg`・`slf_call` | `Shim` | どんな長さの文でも、どの関数を呼んでも、配列の外に触らない |

部品ごとのいちばん外側の定理は、[Audit.lean](Audit.lean) の `goals` に並べてある。

「手間」はどれも**回数**で、時間ではない。1 回が何秒になるかは、悪意のある UI を実際に動かして測っている (`scripts/run-guard.sh`)。

## 信じているもの

- **ライブラリ**: wasmtime (wasm が外に出られないこと、制限時間とメモリの上限が効くこと)、sokol と GPU のドライバ、Yoga、Boehm GC、OS、Scala Native と clang。証明が HarfBuzz と FreeType について使うのは、次のことだけ。どちらも、本物にでたらめな文字列を渡して、守られているかをそのつど確かめている (`c/text.c`)
  - HarfBuzz: 返ってくる「まとまり」の位置は、渡した範囲の中の、どれかの文字の先頭。字形の数は、バイト数の決まった倍まで
  - FreeType: 絵の大きさは、言ったとおり
- **ゲームの側**: フォント・画像・設定・モジュールはゲームが選んだもの。ゲームの関数は、いつかは戻る
- **Lean の核**: 公理は Lean にもともとある 3 つ (`propext`・`Classical.choice`・`Quot.sound`) だけ。できた証明は、Rust で書かれた別の検査器 ([nanoda](https://github.com/ammkrn/nanoda_lib)) でも確かめる
- **SHA-256 の強さ**: 別の中身が同じ値にならないこと

## 証明していないこと

- **実装が、写した関数と同じ動きをすること。** 証明したのは Lean の関数で、Scala や C のプログラムそのものではない。大量の入力で突き合わせて確かめている (次の節)
- **次の部品**: UI から届いたものが通るが、Lean には写していない。落ちる所や、配列の外を触る所がないかをソースで読んだうえで、右の方法で確かめている

  | 部品 | 実装 | 確かめ方 |
  |---|---|---|
  | 入力を渡す相手、フォーカス、スクロール | `InputRouter`・`NodeRules`・`Scroller` | 単体テスト、でたらめな操作 (`InputFuzzTest`)、悪意のある UI |
  | 見た目の移り変わり、場面の組み立て | `Transitions`・`Painter` | 単体テスト、見本の画像との比較、悪意のある UI |
  | レイアウトと、その手間の数え方 | `Layout`・`YogaLayout`・`slf_layout.cpp`・Yoga | でたらめな木を、サニタイザを付けて計算する (`c/layout.cpp`)、I5 の検査、悪意のある UI。桁があふれた答えは、`Rects` が端に寄せてから描画と入力の側に渡す (単体テスト) |
  | 字形の並びと絵を作る C | `NativeFontEngine`・`slf_text.c`・HarfBuzz・FreeType | でたらめな文字列を、サニタイザを付けて組む (`c/text.c`)、I3 の検査、悪意のある UI |
  | GPU に渡すところ | `GlyphPages`・`SokolGfx`・`slf_gfx.c` | I2 の検査 (でたらめな場面、画像の入れ替え、sokol の枠を使い切る場面) |
  | wasmtime を動かすところ | `Wasm`・`slf_platform.c`・`slf_wasmtime.c` の残り | I1 の検査 (受け付けないモジュール、書き換えた `.cwasm`、故障の分類、作り直し) と fuzz |

  配布するソースのうち、どちらの表にも無いのは、値の形を変えるだけのもの (`Event`・`Id`・`Bits` など。どんな値でも答えが決まる)、ゲームが渡したものだけを扱うもの (`HostConfig`・`Images`・`SappInput`・`Launcher`)、型や C の関数の宣言だけのもの (`UiModule`・`GfxShim` など)、UI の側で動くもの (`solfege-ui`)
- **消えた要素への参照が、どこにも残らないこと**と、**変わった所が必ず一覧に載ること**: 単体テストと fuzz、悪意のある UI で確かめている
- **塗る量の、小数の丸め**: 証明では座標を 1/4 px の整数で表した
- **配列を広げる手間と、広げた配列が残ること** (木のほか)。木のほかで伸びる配列は、画面や表に 1 つずつのものと、できた結果にちょうどの大きさのものだけで、要素ごとに伸びるのは、木の子の並びと、レイアウト (Yoga) の子の並びの 2 つ。後のほうは C++ で、悪意のある UI を動かして確かめている

## 実装との突き合わせ

同じ乱数を Lean と Scala と C に書き、同じ種から同じ入力を作って、途中の状態まで含めた答えの要約を比べる。Lean の答えは [expected/](expected/) に入れてあり、`scripts/run-proofs.sh check` が今の証明から作り直して、同じことを確かめる。

| 答え | 入力の量 | 比べる側 |
|---|---|---|
| `tree.txt` | 3 万フレーム、408 万パッチ。23 種のエラーがどれも 28 回以上起きる。子の並びの配列の大きさは、同じ試験の途中で `checkInvariants` が確かめる | `TreeProofTest` (`solfege-ir`) |
| `small.txt` | プロパティの番号 0〜259 (無い番号も含む) の値、UTF-8 は 3 バイトまでの全部と 4・5 バイトの境目、表の出し入れ 40 種 | 同上 |
| `emit.txt` | import の呼び出し 120 万回 | `c/emit.c` |
| `glyphs.txt` | 表 40 種、板 40 種 × 60 フレーム | `GlyphProofTest` (`solfege-text`) |
| `scene.txt` | 80 種 × 120 画面 | `SceneProofTest` (`solfege-gfx`) |
| `atlas.txt` | 画像の置き場 96 種に、登録と画面を合わせて 28,864 回 | `AtlasProofTest` (`solfege-gfx`) |
| `host.txt` | 起動から片付けまでを 3,600 回、のべ 216,000 操作 | `HostProofTest` (`solfege-game`) |
| `text.txt` | 全部の文字の分類、文字列 12,800 本を 3 通りずつ組む、表の出し入れ 48,000 回 | `TextProofTest` (`solfege-text`) |
| `parts.txt` | ログ・要素の集まり・入力・状態の受け渡し、180 種 | `UiLogProofTest`・`PartsProofTest`・`TopicsProofTest` |
| `shim.txt` | SHA-256 は 206 通りの長さ、エラーの文 20 種、引数は関数の全部 | `c/shim.c` |

突き合わせと、`c/text.c`・`c/layout.cpp` が目を覚ましていることは、実装をわざと 1 か所ずつ壊して、見つかるかどうかで確かめた (結果は記録にある)。

## 動かし方

Linux だけで動く。最初から組み立てると、4 コアの機械で 3 分ほど。

```sh
# 初回だけ。Lean は 661 MB、広げると 3.3 GB
python3 deps/fetch.py wasmtime lean yoga harfbuzz freetype mplus1p-regular notosansjp
# 証明・公理・別の検査器・答えが今の証明のものか・C の突き合わせ・C と C++ をサニタイザを付けて動かす
scripts/run-proofs.sh check
sbt "irJVM/testFull; hostJVM/testFull; gfxJVM/testFull; textJVM/testFull; gameJVM/testFull"   # Scala の突き合わせ
```

## 実装を直すとき

1. 表の「実装」にある部品の動きを変えたら、Lean の関数も同じように直し、`lake build` が通るまで証明を直す
2. `scripts/run-proofs.sh answers` で答えを書き直し、Scala と C の突き合わせを動かす
3. 答えが食い違ったら、種を 1 つ選んで途中の様子を比べる。`lake exe answers host 12` と `sbt "gameJVM/Test/runMain solfege.game.HostProof 12"` のように、どちらの側からも出せる (Scala の側にあるのは `host` と `text`)

プロパティの表 (`Solfege/Table.lean`) は手で直さず、`sbt "irJVM/Test/runMain solfege.ir.updateProofTable"` で書き直す。Lean の版は [lean-toolchain](lean-toolchain) と `deps/lock` の両方にある。
