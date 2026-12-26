# examples/bench-game/gpui — GPUI の側の bench_game

`examples/bench-game` と同じゲームを、[GPUI](https://github.com/zed-industries/gpui) の公開 API だけで書いたもの。GPUI の例 (`crates/gpui/examples/bench_game/`) として GPUI のリポジトリの中でビルドする。GPUI そのものは変えていない。

計測に使った GPUI は `9b5c8f975d1888f4d4c343af726f7a463d027bba` (2026-12-25)。ここにある .rs は、そのときの GPUI の clone のローカルのブランチ `solfege-bench-game` (`ac3be2b8`、`68f33cc8`、`d7c5b7da`) と同じ中身。GPUI の公式のリポジトリには書き込めないので、こちらに置いた。

## 作る

```sh
examples/bench-game/gpui/setup.sh ~/gpui-compare/gpui   # clone → 9b5c8f9 に合わせる → 写す → ビルド
```

Rust は GPUI の `rust-toolchain.toml` に従う (計測では 1.100.0)。Linux では GPUI の要るシステムのライブラリ (xkbcommon-x11、wayland、vulkan など) の開発用のパッケージが要る。

## 動かす

```sh
G=~/gpui-compare/gpui/target/release/examples/bench_game
gunzip -k examples/bench-game/script-60000.txt.gz
$G run --frames 5000 --script examples/bench-game/script-60000.txt --out out/bench-game/gpui --assets deps/vendor
$G start --assets deps/vendor     # 起動の時間を測るだけ
```

`--assets` は Solfege の `deps/vendor` (M PLUS 1p のフォントを読む)。`WAYLAND_DISPLAY` を外すと X11 で開く。出力の形は Solfege の側と同じ (`frames.csv`、`trace.txt`、`landmarks.txt`、`info.txt`)。

環境変数:

| | |
|---|---|
| `BENCH_NO_TRACE=1` | GPUI の profiler を切る。時間は取れないが、profiler が持ち続ける記録でメモリが増えない (メモリはこれで測る) |
| `BENCH_NO_INACTIVE_THROTTLE=1` | フォーカスの無い窓を約 30 fps に間引く GPUI の既定 (`WindowOptions::inactive_frame_interval`) を切る |

## ファイル

| ファイル | 中身 |
|---|---|
| `main.rs` | アプリ、台本の再生 (`Window::dispatch_event`)、profiler の時間の集め方、出力 |
| `game.rs` | ゲームの状態と UI とのやり取り (Solfege の `Game.scala` に当たる)、状態の指紋 |
| `sim.rs` | 森と影の動き (Solfege の `Sim.scala` を f32 の演算の順番までそろえて写したもの) |
| `view.rs` | UI (題名、HUD、休む、終わり) と、名前の付いた矩形を拾う所 |
| `scenery.rs` | 景色 (`paint_quad` で描く) |
| `setup.sh` | GPUI を clone して、ここの .rs を写してビルドする |
