# examples/bench-game — Solfege と GPUI の比べるための小さなゲーム

`examples/i6`「灯守」を仕様にして、**題名・戦い・休む・終わり** だけに削ったゲーム。同じものを [GPUI](https://github.com/zed-industries/gpui) の公開 API だけでも書き (`gpui/`。GPUI の例 `crates/gpui/examples/bench_game/` としてビルドする。`gpui/setup.sh` を参照)、同じ入力の台本で動かして、場面の移り変わり・状態・レイアウトが一致することを確かめてから性能を比べる。結果は `docs/increments/2026-12-26-game-compare.md`。

SPEC もコアも変えていない。ここにあるのは見本 (i6) の写しを削ったものと、計測のためのランナー。

## 共通の仕様

- 画面: 1280×720 の論理ピクセル、拡大率 1。
- 場面: 題名 (はじめる・終わる) → 戦い (HUD: 守り手とかがり火の数値、夜明けまでの時計、お知らせ、はらい火のボタン、影の名札と当たりの数字) ⇄ 休む (続ける・題名へ戻る・終わる) → 終わり (夜が明けた / 灯が消えた、得点、はらった影、もう一度・題名へ戻る)。
- 操作: W A S D で歩く、左クリックで灯の玉 (押している間は続けて投げる)、Space ではらい火、Esc で休む。休む画面と終わりの画面では Esc で閉じる。ボタンはクリックで押す。
- 決定性: 1 フレームに 1 歩 (16667 µs) だけ進める。乱数は xorshift32 で seed は固定 (`Sim` の 20261223、景色の 20261223)。浮動小数は f32 で、演算の順番を両方でそろえてある。
- 状態の指紋: 毎フレーム、場面・時刻・体力・灯・得点・位置・影・玉・火の粉・当たり・お知らせを FNV-1a 64 にかける (`Game.fingerprint` / `game.rs` の `fingerprint`)。並びは両方で同じ。

## 台本

`record` は自動操作 (`Pilot.scala`: 題名ではじめるを押し、影を狙って撃ち、ときどき休み、終わったらもう一度か題名へ) でゲームを動かし、毎フレームの入力を台本に書く。台本は `フレーム 種類 引数` の行で、種類は `move` `down` `up` (x y は整数) と `key` `keyup` (W A S D Space Escape)。`run` は台本だけでゲームを動かす。`record` と `run` では、OS からの入力 (キー、マウス、フォーカス) をゲームに渡さない。

比べるのに使った台本は `script-60000.txt.gz` (`gunzip -k` で戻す。sha256 は戻した後で `e4dd8c1f…b0d01a`)。これは `record` で作ったが、作ったときはまだ OS の入力を止めておらず、フレーム 59,653 で本物のフォーカスの移動が入って休む画面になった (台本には入っていない)。そのため、いま `record` を走らせても、その先は同じ台本にならない。台本で遊ぶ (`run`) かぎり、何度でも、Solfege と GPUI のどちらでも同じことが起きる。

この台本は夜明けに届かない (自動操作がときどき休み、題名へ戻る)。夜明けの場面は `script-dawn-6000.txt.gz` で確かめる。`record --pilot dawn` で作った、休まず朝まで戦う 6,000 フレームの台本 (sha256 は戻した後で `1f0e3684…07d50d`)。

```sh
# リポジトリのルートで
sbt "benchGameUi/fullLinkJS; benchGame/nativeLink"
E=target/out/native0.5/scala-3.10.1/bench-game/bench-game
$E record --frames 60000 --script out/bench-game/script-60000.txt --out out/bench-game/record
$E run    --frames 5000  --script out/bench-game/script-60000.txt --out out/bench-game/bench
$E start                 # 起動の時間を測るだけ: 文字がそろって最初のフレームを出したら閉じる
```

GPUI の側 (`gpui/setup.sh DIR` で GPUI を clone してビルドしたもの。詳しくは `gpui/README.md`):

```sh
cargo build --release -p gpui --example bench_game --features profiler
target/release/examples/bench_game run --frames 5000 --script SCRIPT --out DIR --assets SOLFEGE/deps/vendor
target/release/examples/bench_game start --assets SOLFEGE/deps/vendor
```

どちらも `DIR` に `frames.csv` (フレームごとの時間・数・メモリ)、`trace.txt` (`フレーム 場面 指紋`)、`landmarks.txt` (名前の付いた UI の矩形、場面が変わって 5 フレーム後と 500 フレームごと)、`info.txt` (描画のバックエンドと GPU) を書く。

## スクリプト

| ファイル | すること |
|---|---|
| `scripts/run-all.sh` | bench (5000 フレーム) ×3、soak (60000 フレーム)、起動 ×10 を、Solfege・GPUI (Wayland)・GPUI (X11) で順に。前後の load average と GPU の使用率も記録する |
| `scripts/analyze.py DIR...` | `frames.csv` から p50 / p90 / p99 / p99.9 / 最大、フレーム間隔と missed refresh、メモリの伸び、場面の数 |
| `scripts/compare_layout.py A B` | 2 つの `landmarks.txt` の矩形を比べる (既定の許し 1 px) |
| `scripts/startup.py --times N -- CMD...` | exec の直前の CLOCK_MONOTONIC から、プログラムが出す `FIRST_FRAME_MONO_NS` `READY_MONO_NS` までを測る |

指紋が全フレームで同じかは `cmp A/trace.txt B/trace.txt` で見る。

## 測る範囲

| 列 | Solfege | GPUI |
|---|---|---|
| UI の計算 | `ui_ns` = `beginFrame` (入力) + `endFrame` (wasm で UI を作り直す、差分の適用、Yoga のレイアウト、Scene の生成、GPU への転送) | `Window::draw` (`profiler` の `FrameTiming`: request_layout・prepaint・paint) から景色の paint (`world_ns`) を引いたもの |
| UI の描画命令 | `draw_ns` (sokol_gfx に UI の draw を積む) | 上に含まれる (paint で Scene を作る)。GPU への提出は `present_ns` |
| ゲーム | `game_ns` (入力、1 歩、カメラ、topic の公開) | `game_ns` (入力の dispatch、1 歩、カメラ)。キーの入力で GPUI が同期で描いた分 (`inline_draw_ns`) は引いてある |
| 間隔 | 前のフレームの `sapp` の frame コールバックの終わりから (swap は vsync) | 前のフレームの present の始めから |
| 入力から present | フレームの始め (台本の入力を渡す直前) から、UI の描画命令を積み終えるまで (sokol の commit は含むが swap は含まない) | フレームのコールバックの始めから present の終わりまで |

GPU の fence までの外部計測 (fakeland など) はこの機械に無く、Wayland で入力を外から注ぐ手段 (libei 等) も用意できなかったので、入力は両方ともプロセスの中で注いでいる。

## 一致しないところ

- **描画のバックエンド**: Solfege は sokol_gfx の OpenGL (GLX、Xwayland、radeonsi)。GPUI は wgpu の Vulkan (RADV)、ウィンドウは Wayland のネイティブ (`WAYLAND_DISPLAY` を外すと X11)。
- **字間**: GPUI に letter-spacing が無いので、題名「灯守」は 2 つの文字の間に 14 px の隙間を置いて同じ幅にした。
- **行の高さ**: Solfege はフォントの hhea (M PLUS 1p: 1075 / −320 / 90) から決まる。GPUI では同じ式で `line_height` を px で与えた。
- **ボタンの見た目の移り変わり**: Solfege は hover と press で色を補間する (`transition`)。GPUI の `hover` / `active` は即座に変わる。レイアウトには関わらない。
- **景色**: Solfege はゲームの側のシェーダ (`world.c`、柔らかい縁と光)。GPUI は `paint_quad` の角丸の矩形で、光は半透明の円。形と順番は同じだが、ピクセルは合わない (合わせることは求めていない)。GPUI ではこれも UI と同じ `Window::draw` の中で描かれるので、時間を `world_ns` に分けて UI から引いた。
- **作り方**: Solfege は保持モード (wasm の UI が差分を patch で送る、ノードは残る)。GPUI は即時モード (毎フレーム要素の木を作り直す)。数は Solfege がノード数とパッチ数、GPUI が要素の数 (このゲームが作る `div` などの数) で、同じ物差しではない。
- **再描画**: Solfege は毎フレーム描く。GPUI はこの例では毎フレーム `notify` して描かせる。加えて GPUI はキーの入力の前に、汚れているウィンドウを同期で描く (`dispatch_key_event` → `draw_if_dirty`)。その分の draw も数えている (`draws` 列)。
- **文字の縦の位置**: 同じ行の高さでも、GPUI の文字の箱は Solfege より 1 px 上に来る (矩形の y が 1 小さい)。幅と高さは合う。ボタンの矩形も同じで、`compare_layout.py` の許し 1 px の内。
- **GPUI の profiler のメモリ**: 時間を取るために `profiler` を有効 (`set_trace_enabled(true)`) にすると、GPUI はその記録をメモリに持ち続け、RssAnon が 1 フレームあたり約 0.3 KiB 増える。切る (`BENCH_NO_TRACE=1`) と増えない。メモリの比較は切った実行の値を使う。
- **非アクティブな窓の間引き**: GPUI は既定で、フォーカスの無い窓を約 30 fps (33.3 ms ごと、`WindowOptions::inactive_frame_interval`) にしか描かない。Solfege にはこれが無い。計測の間はベンチの窓にフォーカスを置く。切るには `BENCH_NO_INACTIVE_THROTTLE=1` (GPUI の例)。
- **起動**: GPUI はフォントを同期で読み込むので、最初のフレームで文字がそろっている。Solfege は文字のラスタライズを待つ (`READY` は文字がそろって数え始めたフレームの後)。
