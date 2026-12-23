// sokol_gfx の実装をここで 1 回だけコンパイルする (SPEC §18 の版)。バックエンドは Linux が GL、Windows が D3D11 (SPEC §6 A18)。
//
// ゲームが自前で sokol_gfx を組み込んでいるなら SLF_NO_SOKOL_IMPL を定義してこのファイルを空にする。
// sg_setup / sg_shutdown と、レンダーパスの開始・終了は常にゲーム側の仕事で、Solfege は呼ばない。
#include "slf_sokol.h"

#ifndef SLF_NO_SOKOL_IMPL
#define SOKOL_GFX_IMPL
#include "sokol_gfx.h"
#endif
