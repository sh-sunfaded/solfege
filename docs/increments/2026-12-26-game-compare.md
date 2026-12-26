# Solfege と GPUI で同じ小さなゲームを作って比べる (2026-12-26)

対象: `examples/i6`「灯守」を仕様にした小さなゲーム。Solfege の側は `examples/bench-game` (新規)、GPUI の側は公式リポジトリ (zed-industries/gpui) の clone に `crates/gpui/examples/bench_game` (新規)。
**Solfege の SPEC とコアは変えていない**。GPUI はフォークせず、公開 API だけで書いた。
計測した日時: 2026-12-26 03:05〜05:10 JST。
生ログ: 手元の `out/bench-game/` (コミットしていない。下の「ログの所在」)。

## 結論

- **正しさ: 合格**。同じ 60,000 フレームの入力の台本で、Solfege と GPUI (Wayland と X11) の **毎フレームの状態の指紋が全フレームで一致した** (bench 9 回、soak 4 回のすべて)。場面の移り変わり (題名 16 回、戦い 46 回、休む 39 回、灯が消えた 7 回) も同じ。主な UI の矩形 18 種、1,304 個は **すべて 1 px の内で一致** した (GPUI の文字の箱が 1 px 上に来る)。60,000 フレームの台本は夜明けに一度も届かないので、**夜明けの場面は別の台本 (6,000 フレーム、朝まで休まず戦う) で確かめた**。Solfege と GPUI (Wayland と X11) で、指紋が記録のときと全フレームで一致し、「夜が明けた」の画面の矩形 84 個も 1 px の内で一致した (追記を参照)
- **両方とも実物の GPU で描いた**。Solfege は OpenGL の radeonsi、GPUI は Vulkan の RADV (wgpu が software emulated ではないと報告)。llvmpipe ではない
- **UI の計算時間は Solfege のほうが短い**。5000 フレームの bench で、Solfege の UI (wasm で作り直し + 差分の適用 + レイアウト + Scene + 描画命令) は p50 0.080〜0.085 ms、p99 0.25〜0.27 ms。GPUI の UI (`Window::draw` から景色の paint を引いたもの) は p50 0.22〜0.23 ms、p99 0.51〜0.53 ms。**ただし Solfege は最大値が悪い**: 1.4〜5.1 ms (soak で 6.5 ms) の飛び出しがときどきあり、GPUI は最大 0.9 ms (soak で 1.2 ms)。Solfege の飛び出しは、Boehm GC の回収 (最長 5.1 ms) と大きさが合う (フレームとの対応は取っていない)
- **画面を出す間隔は、どちらも 100 Hz に乗った**。missed refresh は、Solfege が bench で 0〜1 回、soak で 6 回 (0.010 %、どれも上の飛び出しのフレーム)。GPUI の Wayland は 0 回。GPUI の X11 は 1 回目の soak で 0 回、2 回目の soak で 350 回 (12 秒の間だけ 30〜40 ms の間隔)。**原因は、GPUI が非アクティブなウィンドウを約 30 fps に間引く既定の動き** (`WindowOptions::inactive_frame_interval` = 33.3 ms) で、その 12 秒の間、ベンチのウィンドウからフォーカスが外れていた (所見 3。何がフォーカスを取ったかは記録が無く不明)
- **メモリは GPUI のほうが小さい**。RSS / RssAnon は Solfege が 234 / 153 MB で始まり 225 / 144 MB で終わる。GPUI (profiler を切った実行) は 84.5 / 29.6 MB で始まり 88.1 / 32.7 MB で終わる。どちらも 60,000 フレームで増えていない。GPUI の profiler を有効にすると、その記録で RssAnon が 1 フレーム約 0.3 KiB ずつ増える (所見 2)
- **起動**: exec から最初のフレームを出し終えるまで (10 回の p50)、Solfege 107.6 ms、GPUI の Wayland 112.8 ms、GPUI の X11 97.9 ms。文字がそろうまでは Solfege 124.3 ms (文字のラスタライズを待つ)、GPUI は最初のフレームで文字がそろう
- **入力から GPU の fence までの外部計測はしていない (未実行)**。fakeland はこの機械に無い。プロセスの中の計測で、範囲は下に書いた
- GPUI の側の変更は GPUI の clone のローカルのブランチ `solfege-bench-game` にコミットした。GPUI の公式のリポジトリには書き込めず、PR は作っていない。**コードは Solfege の `examples/bench-game/gpui/` に写して push した** (`setup.sh` で GPUI を clone してビルドできる。利用者の選択)

## 環境

| | |
|---|---|
| OS | Fedora Linux 45、カーネル 7.3.11-300.fc45.x86_64 |
| デスクトップ | KDE Plasma 6.8.4、KWin 6.8.4 (Wayland)。Xwayland 24.1.15 |
| GPU | AMD Radeon RX 5500 XT (Navi 14)、Mesa 26.3.2 (radeonsi と RADV)。amdgpu の DPM は auto |
| CPU | AMD Ryzen 5 5600X。scaling governor は powersave |
| モニタ | ゲームのウィンドウは DP-1 (1920 × 1080 @ 100 Hz、倍率 1)。HDMI-A-1 (60 Hz) もつながっている |
| Solfege の道具 | JDK 21.0.13 (`/opt/jdk-21`)、sbt 2.1.2、Scala 3.10.1、Scala Native 0.5.13 |
| GPUI の道具 | Rust 1.100.0 (GPUI の `rust-toolchain.toml`。rustup で入れた)、wgpu 31.0.1 |
| 裏で動いていたもの | KWin (CPU 約 4.5 %)、JetBrains Toolbox、tailscaled、Konsole、このセッションの Claude Code。利用者のプログラムは止めていない。計測の前後の load average (1 分) は 0.08〜1.72。最大は起動の計測の直後 |

## バージョンとコミット

| | |
|---|---|
| Solfege | 計測は `3e7e1dc` (main) の上の作業ツリー。この記録と同じコミットで `examples/bench-game/` と `build.sbt` (bench-game の 2 つのプロジェクト) を足した。計測のあとに 2 つ変えた: 台本で遊ぶとき OS の入力を渡さない (所見 5)、自動操作に朝まで戦う動き (`--pilot dawn`、追記) を足した。どちらも計測した `run` の動きは変えない |
| GPUI | zed-industries/gpui の `9b5c8f975d1888f4d4c343af726f7a463d027bba` (2026-12-25) を clone して、ローカルのブランチ `solfege-bench-game` に `ac3be2b8` (例を足す)、`68f33cc8` (出力を逐次書く、profiler を切れるようにする)、`d7c5b7da` (非アクティブの間引きを切れるようにする。計測の後) をコミット。公式のリポジトリへは push できない (読むだけの権限) ので、同じ .rs を `examples/bench-game/gpui/` に置いた。PR は無い |
| 台本 | `examples/bench-game/script-60000.txt.gz` (コミットした)。戻すと 81,841 行、60,000 フレーム、sha256 `e4dd8c1f5d9cf8ece490fb22dc58c59f61841f081740907e79e1894902d0b01a`。`bench-game record --frames 60000` で作った (再現性は所見 5) |

## 作ったもの

共通のゲームの仕様と、一致しないところの一覧は `examples/bench-game/README.md`。要点:

- 画面は 1280 × 720、倍率 1。題名・戦い・休む・終わりだけ。W A S D、クリック、Space、Esc で同じ操作をする
- 1 フレーム 1 歩 (16,667 µs) の固定。seed は固定、浮動小数は f32 で演算の順番までそろえた。毎フレームの状態を FNV-1a 64 の指紋にして比べる
- 入力は台本だけ。GPUI は OS の入力を無視する。Solfege は計測した版では OS の入力も通していた (所見 5。いまは通さない)。Solfege は `Game.input`、GPUI は `Window::dispatch_event` に `PlatformInput` を渡す。つまり GPUI でもヒットテスト、フォーカス、ボタンの on_click は GPUI 自身が処理する
- 景色 (森、影、玉) は UI ではないので、Solfege ではゲームのシェーダ、GPUI では `paint_quad` で描き、GPUI では時間を分けた

## コマンド

```sh
# Solfege (リポジトリのルート。xtst のヘッダの場所は手元の事情)
JAVA_HOME=/opt/jdk-21 PATH=/opt/jdk-21/bin:$PATH sbt "benchGameUi/fullLinkJS; benchGame/nativeLink"
target/out/native0.5/scala-3.10.1/bench-game/bench-game record --frames 60000 --script out/bench-game/script-60000.txt --out out/bench-game/record

# GPUI (clone で。libxkbcommon-x11 の開発用リンクが無いので、手元に作ったリンクの場所を LIBRARY_PATH に渡した)
LIBRARY_PATH=/home/user/gpui-compare/syslibs cargo build --release -p gpui --example bench_game --features profiler

# 計測 (bench ×3、soak、GPUI の profiler なしの soak、起動 ×10 を順に)
SOLFEGE=.../bench-game GPUI=.../bench_game SCRIPT=out/bench-game/script-60000.txt OUT=out/bench-game/final \
  examples/bench-game/scripts/run-all.sh                 # 1 回目 (Solfege と GPUI)
ONLY=gpui ... examples/bench-game/scripts/run-all.sh     # GPUI の出力の書き方を直して、GPUI だけやり直した (所見 2)

# まとめ
python3 examples/bench-game/scripts/analyze.py --refresh-ms 10 out/bench-game/final/bench-* 
python3 examples/bench-game/scripts/compare_layout.py out/bench-game/final/soak-solfege out/bench-game/final/soak-gpui-wayland
cmp out/bench-game/final/soak-solfege/trace.txt out/bench-game/final/soak-gpui-wayland/trace.txt
```

bench は台本の最初の 5,000 フレーム、soak は 60,000 フレーム全部。統計は最初の 120 フレームを除いた 4,880 / 59,880 フレーム。

## ノード数・パッチ数・要素数

| | 題名 | 中央値 | 最大 | 1 フレームのパッチ |
|---|---|---|---|---|
| Solfege のノード (保持される木) | 27 | 148 (bench・soak) | 159 (bench)、163 (soak) | 平均 16.7 (bench)、21.7 (soak)。最大 1,138 / 1,153 (場面が変わるフレーム) |
| GPUI の要素 (毎フレーム作り直す) | 46〜51 | 119 (bench)、139 (soak) | 190 (bench)、196 (soak) | (無い。即時モード) |

GPUI の要素の数は、このゲームが 1 フレームに作る `div`・`canvas` などの数 (例の中で数えた)。Solfege のノードとは物差しが違う (Solfege の文字は 1 つのノード、GPUI でも文字は 1 つの要素だが、GPUI はボタンの中の位置を取るための `canvas` を足しているなど)。

## 計測の範囲

| | Solfege | GPUI |
|---|---|---|
| UI の計算 (下の表の「UI」) | `beginFrame` + `endFrame` (wasm で UI を作り直す、差分の適用、Yoga のレイアウト、Scene、GPU への転送) + UI の描画命令を sokol_gfx に積む | `Window::draw` (profiler の `FrameTiming`: request_layout + prepaint + paint) − 景色の paint。1 フレームに draw が 2 回以上あれば足す |
| GPU への提出 | 含まない (sokol の commit と swap) | 「present」に別に出す (scene を wgpu に渡して提出する時間) |
| 間隔 | 前のフレームの commit の後から (swap は vsync で待つ) | 前のフレームの present の始めから |
| 入力から | フレームの始め (台本の入力を渡す直前) から UI の描画命令を積み終えるまで (景色を含む、swap は含まない) | フレームのコールバックの始めから present の終わりまで (景色を含む) |

GPU の fence や画面に出た時刻は、どちらも取っていない。missed refresh は、間隔が 15 ms (100 Hz の 1.5 周期) を超えたフレームの数。

## 結果: bench (5,000 フレーム、3 回ずつ)

UI の時間 (ms):

| 実行 | p50 | p90 | p99 | p99.9 | 最大 |
|---|---|---|---|---|---|
| Solfege 1 | 0.084 | 0.160 | 0.273 | 0.558 | 1.635 |
| Solfege 2 | 0.080 | 0.156 | 0.251 | 0.598 | 5.096 |
| Solfege 3 | 0.085 | 0.162 | 0.252 | 0.564 | 1.435 |
| GPUI Wayland 1 | 0.227 | 0.341 | 0.506 | 0.724 | 0.897 |
| GPUI Wayland 2 | 0.230 | 0.336 | 0.518 | 0.684 | 0.879 |
| GPUI Wayland 3 | 0.228 | 0.340 | 0.530 | 0.709 | 0.833 |
| GPUI X11 1 | 0.223 | 0.332 | 0.516 | 0.687 | 0.784 |
| GPUI X11 2 | 0.226 | 0.338 | 0.521 | 0.692 | 0.867 |
| GPUI X11 3 | 0.229 | 0.340 | 0.515 | 0.688 | 0.835 |

間隔・入力から・GPUI の present と景色 (ms、p50 / p99 / 最大):

| 実行 | 間隔 | missed | 入力から | present | 景色の paint |
|---|---|---|---|---|---|
| Solfege 1 | 10.000 / 10.342 / 14.887 | 0 | 0.112 / 0.311 / 4.967 | — | — |
| Solfege 2 | 10.000 / 10.286 / 15.028 | 1 | 0.108 / 0.287 / 5.146 | — | — |
| Solfege 3 | 10.001 / 10.256 / 11.929 | 0 | 0.113 / 0.283 / 2.021 | — | — |
| GPUI Wayland 1 | 10.001 / 10.389 / 10.863 | 0 | 0.659 / 1.156 / 1.544 | 0.235 / 0.277 / 0.483 | 0.184 / 0.404 / 0.604 |
| GPUI Wayland 2 | 10.000 / 10.382 / 10.656 | 0 | 0.661 / 1.176 / 1.493 | 0.236 / 0.275 / 0.576 | 0.184 / 0.392 / 0.601 |
| GPUI Wayland 3 | 10.001 / 10.384 / 10.664 | 0 | 0.662 / 1.168 / 1.608 | 0.236 / 0.307 / 0.446 | 0.184 / 0.401 / 0.611 |
| GPUI X11 1 | 10.009 / 10.340 / 10.622 | 0 | 0.646 / 1.151 / 1.502 | 0.223 / 0.257 / 0.630 | 0.183 / 0.385 / 0.554 |
| GPUI X11 2 | 10.009 / 10.349 / 10.660 | 0 | 0.648 / 1.161 / 1.491 | 0.225 / 0.263 / 0.729 | 0.182 / 0.384 / 0.571 |
| GPUI X11 3 | 10.009 / 10.354 / 10.642 | 0 | 0.653 / 1.136 / 1.518 | 0.228 / 0.262 / 0.346 | 0.183 / 0.385 / 0.577 |

## 結果: soak (60,000 フレーム、100 Hz で 600 秒)

| 実行 | UI p50 | p90 | p99 | p99.9 | 最大 | 間隔 p50 / p99 / 最大 | missed | 入力から p50 / p99 / 最大 |
|---|---|---|---|---|---|---|---|---|
| Solfege | 0.093 | 0.168 | 0.265 | 0.538 | 6.469 | 10.000 / 10.293 / 16.335 | 6 (0.010 %) | 0.121 / 0.298 / 6.517 |
| GPUI Wayland | 0.256 | 0.483 | 0.765 | 0.878 | 1.007 | 10.000 / 10.442 / 10.839 | 0 | 0.694 / 1.600 / 1.980 |
| GPUI X11 | 0.255 | 0.483 | 0.768 | 0.876 | 1.221 | 10.009 / 10.494 / 40.629 | 350 (0.585 %) | 0.686 / 1.583 / 2.218 |

内訳 (soak、ms、p50 / p99 / 最大):

- Solfege: wasm 0.027 / 0.102 / 1.533、適用 0.004 / 0.012 / 0.147、レイアウト 0.019 / 0.104 / 5.381、Scene 0.025 / 0.038 / 5.484、転送 0.006 / 0.009 / 0.222、描画命令 0.002 / 0.004 / 0.026、入力 0.001 / 0.018 / 6.315
- GPUI (Wayland): request_layout 0.074 / 0.221 / 0.409、prepaint 0.066 / 0.239 / 0.386、paint 0.265 / 0.833 / 1.057 (うち景色 0.188 / 0.601 / 0.749)、present 0.235 / 0.270 / 0.731

GPUI の X11 と Wayland の差は、UI の時間でも present でも 0.01 ms ほど (X11 の present がわずかに短い)。ウィンドウシステムの違いは、このゲームの UI の時間にはほとんど出ない。

### メモリ (KiB)

| 実行 | 最初 RSS / RssAnon | 10 % の時点 | 最後 | 10 %→最後 |
|---|---|---|---|---|
| Solfege soak | 234,100 / 153,384 | 237,276 / 156,392 | 224,768 / 143,884 | −5.3 % / −8.0 % |
| GPUI Wayland soak、profiler なし | 84,548 / 29,620 | 88,044 / 32,668 | 88,096 / 32,720 | +0.06 % / +0.16 % |
| GPUI Wayland soak、profiler あり | 84,656 / 29,724 | 91,912 / 36,468 | 109,604 / 54,160 | +19.3 % / +48.5 % |
| GPUI X11 soak、profiler あり | 83,548 / 28,488 | 91,704 / 36,196 | 109,412 / 53,904 | +19.3 % / +48.9 % |

Solfege の RSS には wasmtime (UI の `.cwasm` とその実行のメモリ) と Boehm GC のヒープが入る。

### 起動 (10 回、ms)

exec の直前の CLOCK_MONOTONIC から、最初のフレームを出し終えた次のフレームの始めまで (`scripts/startup.py`)。

| | 最初のフレーム p50 (最小〜最大) | 文字がそろう p50 (最小〜最大) |
|---|---|---|
| Solfege | 107.6 (105.2〜109.5) | 124.3 (121.0〜125.5) |
| GPUI Wayland | 112.8 (110.9〜124.4) | 同じ |
| GPUI X11 | 97.9 (95.7〜99.4) | 同じ |

GPUI はフォントをウィンドウを開く前に同期で読み込むので、最初のフレームで文字がそろっている。1 回目の計測の GPUI も 111.7 ms (Wayland) と 96.2 ms (X11) で、ほぼ同じ。

## 実 GPU の確認と描画のバックエンド

| | Solfege | GPUI |
|---|---|---|
| API | OpenGL 4.6 Core (sokol_gfx) | Vulkan (wgpu 31.0.1) |
| ドライバ | `AMD Radeon RX 5500 XT (radeonsi, navi14, ACO, DRM 3.64, 7.3.11-300.fc45.x86_64)` (`GL_RENDERER`) | `AMD Radeon RX 5500 XT (RADV NAVI14)`、driver `radv`、`Mesa 26.3.2`、`is_software_emulated=false` (`Window::gpu_specs`) |
| ウィンドウ | Xwayland の X11 (GLX)。sokol_app に Wayland が無い | Wayland のネイティブ (`WAYLAND_DISPLAY` を外すと X11) |
| GPU の使用率 (`gpu_busy_percent`) | bench の直後 5〜7 %、soak の間 (10 秒ごと) 4〜10 % | bench の直後 15〜19 %、soak の間 2〜9 % (Wayland)、0〜12 % (X11) |

llvmpipe はどちらも使っていない。GPU の差を切り分けるため、GPUI は X11 でも測った。GPUI の Wayland と X11 で UI の時間が変わらないので、UI の時間の差 (Solfege が速い) はウィンドウシステムのせいではない。API (GL と Vulkan) の差は、どちらでも UI の計算は CPU で、GPU への提出は別に測った (GPUI の present 0.23 ms。Solfege の GL の commit はこの計測の範囲の外) ので、UI の時間には入っていない。GPU の上の描画の時間は、どちらも測っていない。

## 合格・不合格

性能の予算は与えられていないので、値の良し悪しで合格・不合格は付けない。付けたのは条件。

| 項目 | 結果 |
|---|---|
| 同じ入力で同じ場面の移り変わり | **合格** (指紋が bench 9 回・soak 4 回の全フレームで一致)。夜明けの場面は別の台本で **合格** (追記) |
| 主なレイアウトの一致 | **合格** (1,304 個の矩形がすべて 1 px の内。GPUI の文字が 1 px 上) |
| 5000 フレームの bench、60000 フレームの soak を両方で | **合格** (どの実行も終了コード 0、Solfege は UI の問題 0、sokol の警告 0) |
| UI 計算の p50 / p90 / p99 / p99.9 / 最大 | **記録した** |
| フレーム間隔と missed refresh | **記録した** |
| RSS / RssAnon、起動時間 | **記録した**。どちらもメモリは増えていない (GPUI は profiler を切った実行で) |
| 実 GPU で描画、llvmpipe ではない | **合格** (両方) |
| 描画バックエンドの違いと切り分け | **記録した** (GPUI は Wayland と X11 の両方) |
| 入力から GPU fence までの外部計測 | **未実行**。fakeland 系の道具がこの機械に無い。プロセスの中の計測で、範囲を上に明記した |
| バックグラウンド負荷 | 止めていない (利用者のもの)。load average を記録した (0.08〜1.72) |

## 所見

1. **GPUI はキーの入力の前に、汚れたウィンドウを同期で描く**。`Window::dispatch_event` から `dispatch_key_event` が `draw_if_dirty` を呼ぶ (キーマップの文脈を新しくするため)。この台本では、マウスの移動で hover が変わった直後にキーが来ると、そのフレームの中で draw がもう 1 回走る。soak では 8,420 フレーム (14 %) で 2〜4 回の draw があった。この draw の時間は UI の時間に足し (1 フレームの UI の仕事だから)、ゲームの時間からは引いた (`inline_draw_ns`)。GPUI の soak の p90 が bench より高いのはこれ: draw が 1 回だけのフレームでは、soak でも p90 0.330 ms / p99 0.416 ms で bench (p90 0.326 ms) と同じ。2 回以上のフレームは p50 0.550 ms。bench ではこのフレームが 169 (3.5 %) しかない
2. **GPUI の profiler は記録をメモリに持ち続ける**。時間を取るための `profiler` の機能 (`set_trace_enabled(true)`) を有効にすると、RssAnon が 60,000 フレームで 29.7 MB → 54.2 MB と、ほぼ直線に増えた。切ると (`BENCH_NO_TRACE=1`) 32.7 MB で止まる (20,000 フレームの試しでも同じ)。はじめは例の側でもフレームごとの行をメモリに溜めていたので (1 回目の GPUI の計測、`out/bench-game/final-gpui-v1/`。RssAnon は 65.8 MB まで増えた)、Solfege と同じく逐次ファイルに書くように直して、GPUI の計測を全部やり直した。時間の値は 1 回目とやり直しでほぼ同じ (UI の p99 の差 0.05 ms 以内)
3. **GPUI の X11 の 2 回目の soak の 350 回の missed refresh は、GPUI の「非アクティブなウィンドウの間引き」による** (調べた中身は下の追記「X11 の soak の missed refresh の原因」)。フレーム 17,883〜18,232 の約 12 秒だけ、間隔が 30〜40 ms (平均 33.49 ms) になった。その間も GPUI の draw は 0.41〜0.95 ms、present は 0.21〜0.47 ms で、ふだんの範囲。GPUI は既定で、アクティブでない (フォーカスの無い) ウィンドウを 33.3 ms ごと (約 30 fps) にしか描かない (`WindowOptions::inactive_frame_interval`)。100 Hz では次の vblank が 30 ms か 40 ms 後になるので、この形になる。この 12 秒の間、ベンチのウィンドウからフォーカスが外れていたと見られる。**何がフォーカスを取ったかは、ログに残っておらず分からない**。続く profiler なしの soak が 600 秒のはずが 1,907 秒かかった (1 フレーム平均 31.76 ms、GPU の使用率ほぼ 0 %) のも、同じ間引きで説明がつく (ウィンドウが最初からフォーカスを持たなかった)。こちらはフォーカスを記録していないので、推定。profiler なしの soak はメモリのためだけの実行で、メモリはフレームごとに数えているので、その値は使える。ほかの GPUI の実行 (bench 6 回、Wayland と 1 回目の X11 の soak) は missed refresh が 0 で、間引かれていない
4. **Solfege の 5 ms ほどの飛び出しは、Boehm GC の回収とみられる**。soak で 2 ms を超えたのは 7 フレーム (最初の 120 フレームの 1 つを含む)。そのたびに、ふだん数 µs〜0.1 ms の段 (入力、レイアウト、Scene) のどれか 1 つが 5〜6 ms になる。どの段かは毎回違う。`GC_PRINT_STATS=1` で 10,000 フレーム走らせると、回収は 18 回、2 ms を超えたのは 4 回、最長は 5.1 ms。大きさは合うが、フレームとの一対一の対応は取っていない。この飛び出しが missed refresh の 6 回 (どれも 15〜16 ms の間隔) になった
5. **`record` で台本を作り直しても、同じ台本にはならなかった**。2 回目の記録はフレーム 59,652 まで同じで、その先が違う。原因は 1 回目の記録のフレーム 59,653 で、Solfege の窓に **本物のフォーカスの移動 (`AppFocus(false)`)** が届いてゲームが休んだこと (台本に Esc は無い)。計測に使った版の Solfege の窓は、台本で遊ぶときも OS の入力をゲームに渡していた。計測のあと、`record` と `run` では OS の入力を渡さないように直した (`Watch.ignoresOsInput`)。直した版でも bench の 5,000 フレームの指紋と矩形は計測のときと同じ。計測のときに OS の入力が混ざらなかったことは、Solfege の実行どうし、GPUI (台本の入力だけを通す) との指紋が全フレームで一致したことで確かめた (マウスの位置もフォーカスも指紋に入る)。台本は作り直せないので、そのものを `examples/bench-game/script-60000.txt.gz` としてコミットした
6. **字間が無い**: GPUI に letter-spacing が無いので、題名「灯守」は 2 文字の間に 14 px を置いて同じ幅 (270 px) にした。ほかの文字は字間 0 で、幅は Solfege と一致した
7. ボタンの色の移り変わり (Solfege の transition) は GPUI では即座に変わる。景色は Solfege がシェーダ、GPUI が角丸の矩形と半透明の円で、ピクセルは合わない (求めていない)

## 制約

- fakeland 系の外部計測は無い。入力は両方ともプロセスの中から注いだ。Wayland で外から入力を注ぐ手段 (libei など) も用意していない
- sudo はパスワードが要るので使っていない。GPUI のビルドに要る `libxkbcommon-x11` の開発用のリンク (`.so`) が無く、`/home/user/gpui-compare/syslibs/libxkbcommon-x11.so` → `/usr/lib64/libxkbcommon-x11.so.0` を作って `LIBRARY_PATH` で渡した。システムには何も入れていない
- Rust はこの作業のために rustup で入れた (`~/.cargo`、PATH は変えていない)
- 利用者のデスクトップの上で、利用者のプログラムを止めずに測った。CPU の governor は powersave のまま
- GPUI の側の PR は作っていない。GPUI の公式のリポジトリには書き込めないので、コードは Solfege の `examples/bench-game/gpui/` に置いた (利用者の選択)
- 景色の描き方が両方で違う (Solfege はゲームのシェーダ、GPUI は `paint_quad`)。GPUI では景色が UI と同じ draw の中にあるので時間を分けて引いたが、景色を描くことでレイアウトのキャッシュなどに及ぶ影響までは分けられない
- 計測は 1 台、1 日。値は裏の仕事の分を割り引いていない

## 追記: 夜明けの場面 (2026-12-26 15:39〜15:45 JST)

60,000 フレームの台本では、自動操作が 1,500 フレームごとに休み、3 回に 1 回は題名へ戻るので、夜 (5,400 歩) を最後まで戦うことがなく、夜明け (`Mode.Dawn`、「夜が明けた」の終わりの画面) に届かなかった。そこで自動操作に「休まず、題名へも戻らず、朝まで戦う」動きを足し (`record --pilot dawn`。ゲームと UI は変えていない)、夜明けの画面を出す台本を作った。

- 台本: `examples/bench-game/script-dawn-6000.txt.gz`。戻すと 10,296 行、6,000 フレーム、sha256 `1f0e3684619733fb42c54885536dc76b82071b8765e4d6dea8e806d34707d50d`。`bench-game record --pilot dawn --frames 6000` で作った (OS の入力を通さない版で)
- 場面: 題名 61 → 戦い 5,399 → **夜明け 92** → 題名 62 → 戦い 386 (フレーム数)。夜明けは 5,461 フレーム目から。夜明けの画面で「題名へ戻る」をクリックして題名へ戻る移り変わりも入っている
- 指紋: Solfege の `run`、GPUI の Wayland、GPUI の X11 の `trace.txt` が、記録のときの `trace.txt` と **全 6,000 フレームでバイトまで一致** (`cmp`)
- レイアウト: 17 フレームの 84 個の矩形を比べて、Wayland・X11 とも **すべて 1 px の内**、欠けも 0。夜明けの画面 (5,466 フレーム目) は次のとおり (x, y, w, h)

| 目印 | Solfege | GPUI |
|---|---|---|
| 夜が明けた | 475, 242, 330, 54 | 475, 241, 330, 54 |
| 得点 | 475, 352, 30, 22 | 475, 351, 30, 22 |
| はらった影 | 475, 396, 75, 22 | 475, 395, 75, 22 |
| もう一度 (ボタン) | 475, 438, 160, 41 | 475, 437, 160, 41 |
| 題名へ戻る (ボタン) | 645, 438, 160, 41 | 645, 437, 160, 41 |

  ほかの差は、本文と同じく GPUI の文字が 1 px 上に来ることだけ。
- どの実行も終了コード 0、Solfege は UI の問題 0・sokol の警告 0。load average (1 分) は前 0.27、後 0.06
- 性能はこの台本では測っていない (正しさの確認だけ)
- 生ログ: 手元の `out/bench-game/dawn/` (`record/` `solfege/` `gpui-wayland/` `gpui-x11/`、`cmp-*.txt`)

## 追記: X11 の soak の missed refresh の原因 (2026-12-26 15:50〜16:10 JST)

GPUI の X11 の 2 回目の soak で、約 12 秒だけ 30〜40 ms の間隔が続いた (所見 3) 原因を調べた。

### その時刻に何があったか

- 時刻: CLOCK_MONOTONIC は機械が眠っている間は進まないので、`journalctl` の休止の記録 (2026-12-25 19:47〜20:26、2026-12-26 05:49〜15:35) で直して、フレームの時刻を壁時計にした。遅かったのは **04:17:29〜04:17:41 (±0.5 秒)**
- その 2 分間 (04:16:30〜04:18:30) の journal は **0 行**。近くの出来事は 04:19:48 の `dnf-makecache` (遅い間より後)、04:24:39 の plasmashell の `PipeWire remote error: target not found` (X11 の soak の窓が閉じた 4 秒後。タスクバーのウィンドウのサムネイルの流れが、消えた窓を探したもの)、04:50:59〜04:51:01 の plasmashell の NetworkManager の統計の開始と停止 (パネルのネットワークのアプレットを開いた形)。計測の間にデスクトップが使われていた形跡はあるが、04:17 の操作の記録は無い
- PCP (`pmlogger`) の記録は 1 分ごとで、12 秒の出来事は分からない (コンテキストスイッチが 04:17:30 ごろから 1 秒あたり約 900 増えた程度)

### 試したこと (ベンチのウィンドウだけを、KWin のスクリプトでプロセス番号から選んで動かした)

| 試し | GPUI X11 | GPUI Wayland | Solfege | vkcube (X11 / Wayland) |
|---|---|---|---|---|
| 最小化 | 描かない (5.55 秒の空き) | — | — | — |
| 画面の外へ移す | 不規則、平均 93 ms | — | — | — |
| DDC/CI で両方のモニタを読む (`ddcutil`、読むだけ) | 変化なし | — | — | — |
| 100 Hz のモニタを暗くする (KWin のソフトの明るさ、6 秒) | 1 回目は遅くなり、2 回目は変化なし | 変化なし | 変化なし | 変化なし |
| 通知 (`notify-send`) を角に重ねる | 変化なし | — | — | — |
| 別の X11 の窓 (`glxgears`) を開く (重ねても、離しても) | **30 fps (30 / 40 ms)** | **25 fps (40 ms)** | 変化なし | 変化なし |

- glxgears は vsync で 100 fps、GPU の使用率 1〜2 %、GPU のクロックは最低 (200 MHz) のまま。GPU の取り合いではない。遅いフレームでも GPUI の draw 0.37 ms、present 0.24 ms で、present も詰まっていない。GPUI が次のフレームを頼んでいないだけ
- **glxgears を開くと、アクティブな窓がベンチから glxgears に移る** (`_NET_ACTIVE_WINDOW` が `0x1800001` → `0x1c00002`)。閉じると戻り、100 fps に戻る
- GPUI のソースでは、`WindowOptions::inactive_frame_interval` の既定が 33.333 ms で、「非アクティブで、速い入力が続いていない」ウィンドウのフレームをこの間隔まで間引く (`crates/gpui/src/platform.rs`、`window.rs` の `FramePacer`)。**例に `BENCH_NO_INACTIVE_THROTTLE=1` (この値を `None` にする) を足して同じことをすると、X11 でも Wayland でも、glxgears が前にあっても 100 fps のまま** だった
- 暗くした 1 回目に遅くなったのも、そのときベンチの窓にフォーカスが無かったためと見ている (そのときはフォーカスを記録していない。推定)。10 秒遅く 1 秒速い繰り返しは、台本の入力が続いたときに間引きが外れる (「速い入力が続いていない」の条件) ことと合うが、確かめていない
- Solfege (sokol) にはこの間引きが無い。ふだんの遊びでは、Solfege の側はフォーカスを失うとゲームが休む画面になる (台本で遊ぶときは OS の入力を渡さないので休まない)

### まとめ

- **X11 の soak の 350 回の missed refresh の原因は、GPUI の非アクティブな窓の間引き** (既定の 33.3 ms)。その 12 秒、ベンチの窓からフォーカスが外れていた。glxgears で再現し、間引きを切ると消えることで確かめた。遅い間の平均 33.49 ms も、この間隔と合う
- 何がフォーカスを取ったかは分からない (ログが無い)。計測の間に誰かがデスクトップを触ったか、ほかのアプリの窓が前に出たと考えられる
- X11 と Wayland の違いではない (Wayland も同じく間引かれる)。KWin、Xwayland、RADV、画面の明るさ、DDC、通知の重なりでもない
- 本文の計測の値は変えない (GPUI の既定の動きで測った)。ほかの GPUI の実行は missed refresh が 0 で、間引かれていない。間引きを切って測りたいときは `BENCH_NO_INACTIVE_THROTTLE=1`
- 試しの間に変えたもの (100 Hz のモニタの明るさ 5000 → 1500 → 5000、テストの通知 1 つ、glxgears・vkcube の窓) は、すべて元に戻した。利用者のほかの窓には触れていない
- 生ログ: 手元の `out/bench-game/x11-cause/` (試しごとの `frames.csv` などと、出来事の時刻の `*.events`、KWin のスクリプト、`phases.py` `timeline.py`)

## ログの所在

`out/` は .gitignore なのでコミットしていない。手元の `out/bench-game/` に:

- `final/` — 最終の計測。`bench-solfege-{1,2,3}`、`bench-gpui-{wayland,x11}-{1,2,3}`、`soak-solfege`、`soak-gpui-wayland`、`soak-gpui-x11`、`soak-gpui-wayland-noprofiler` (各 `frames.csv` `trace.txt` `landmarks.txt` `info.txt` とログ)、`startup-*.txt`、`load.log` (GPUI のやり直し)、`load-solfege-and-gpui-v1.log` (1 回目)
- `final-gpui-v1/` — GPUI の 1 回目の計測 (行をメモリに溜めていた版)
- `analysis-bench.txt` `analysis-soak.txt` — `analyze.py` の出力
- `script-60000.txt` — 台本 (コミットしたものと同じ)、`record.log` — 記録したときのログ、`script-60000-again.txt` `record-again/` — 2 回目の記録 (所見 5)、`fixed-check/` — 直した版の 5,000 フレーム
- `gc-try/` `gc-try.log` — `GC_PRINT_STATS=1` の実行
