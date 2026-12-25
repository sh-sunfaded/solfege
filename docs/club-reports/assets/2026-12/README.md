# 2026年12月 個人活動報告書の画像

[報告書の PDF](../../2026-12.pdf) に載せた画像と、そのキャプション。

| 図 | ファイル | 内容 | 撮影日 | 対象 | 実行環境 |
| --- | --- | --- | --- | --- | --- |
| 図1 | [i6-window.png](i6-window.png) | 見本ゲーム「灯守」を、実際のウィンドウで動かしているところ | 2026年12月25日 | 見本ゲーム「灯守」(I6)。自動操作 (i6 play) で遊ばせ、1280×720 のウィンドウをそのまま撮影 | Linux x64、OpenGL 4.5 (Mesa llvmpipe、CPU 描画)、仮想ディスプレイ (Xvfb) に開いたウィンドウ |
| 図2 | [i6-title.png](i6-title.png) | 題名の画面 | 2026年12月25日 | 画面テスト i6 verify の title (960×540) | Linux x64、OpenGL 4.5 (Mesa llvmpipe、CPU 描画) |
| 図3 | [i6-talk.png](i6-talk.png) | 会話の画面 | 2026年12月25日 | 画面テスト i6 verify の talk (960×540) | Linux x64、OpenGL 4.5 (Mesa llvmpipe、CPU 描画) |
| 図4 | [i6-battle-linux.png](i6-battle-linux.png) | 戦いの画面 (Linux) | 2026年12月25日 | 画面テスト i6 verify の battle (960×540) | Linux x64、OpenGL 4.5 (Mesa llvmpipe、CPU 描画) |
| 図5 | [i6-battle-windows.png](i6-battle-windows.png) | 戦いの画面 (Windows) | 2026年12月23日 (UTC) | 画面テスト i6 verify の battle (960×540) | Windows x64、Direct3D 11.1 (WARP、CPU 描画) |
| 図6 | [i6-settings.png](i6-settings.png) | 設定の窓 | 2026年12月25日 | 画面テスト i6 verify の settings (440×300 の部分) | Linux x64、OpenGL 4.5 (Mesa llvmpipe、CPU 描画) |
| 図7 | [i6-over.png](i6-over.png) | 負けたときの窓 | 2026年12月25日 | 画面テスト i6 verify の over (440×300 の部分) | Linux x64、OpenGL 4.5 (Mesa llvmpipe、CPU 描画) |
| 図8 | [i5-settings.png](i5-settings.png) | 設定画面 (タブ、スライダー、チェックボックス) | 2026年12月25日 | 画面テスト i5 verify の settings (640×480) | Linux x64、OpenGL 4.5 (Mesa llvmpipe、CPU 描画) |
| 図9 | [i5-talk.png](i5-talk.png) | 会話の一覧と状態の画面 (折り返しとスクロール) | 2026年12月25日 | 画面テスト i5 verify の talk (640×480) | Linux x64、OpenGL 4.5 (Mesa llvmpipe、CPU 描画) |
| 図10 | [i4-bought.png](i4-bought.png) | 店の画面。薬草を 5 個買ったあと | 2026年12月25日 | 画面テスト i4 verify の bought (640×480) | Linux x64、OpenGL 4.5 (Mesa llvmpipe、CPU 描画) |
| 図11 | [i4-dialog.png](i4-dialog.png) | 買う前の確認の窓。キーボードで操作 | 2026年12月25日 | 画面テスト i4 verify の dialog (640×480) | Linux x64、OpenGL 4.5 (Mesa llvmpipe、CPU 描画) |
| 図12 | [i3-layout.png](i3-layout.png) | 日本語テキストの折り返し、行間、省略、切り抜き | 2026年12月25日 | 画面テスト i3 verify の layout (640×480) | Linux x64、OpenGL 4.5 (Mesa llvmpipe、CPU 描画) |
| 図13 | [i2-order.png](i2-order.png) | 四角と画像の重なり順と半透明 | 2026年12月25日 | 画面テスト i2 verify の order (640×480) | Linux x64、OpenGL 4.5 (Mesa llvmpipe、CPU 描画) |

- 図2〜図4 と図6〜図13 は、テストの基準画像 (`examples/i2/golden/gl/` 〜 `examples/i6/golden/gl/`、12月23日 (UTC) に保存) と同じもの。12月25日に画面テストを動かして撮り直し、ファイルごと一致することを確かめた
- 図5 は `examples/i6/golden/d3d11/battle.png` と同じもの。12月23日 (UTC) の CI で Windows が描いた
- 図1 は、画面テストではなく、ゲームを自動操作で動かしながら撮った (`i6 play --seconds 150 --deadline 500`)
- Linux の環境は、クラウドの仮想マシン (Ubuntu 24.04、4 vCPU、Mesa 25.2.8)。Windows の環境は、GitHub Actions の windows-2025 (Windows Server 2025)
- どの画像も CPU で描画した。実物の GPU では撮影していない
