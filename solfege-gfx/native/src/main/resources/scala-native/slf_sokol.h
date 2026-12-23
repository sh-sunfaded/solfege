// sokol_gfx の使い方をそろえるための入口。sokol を使う C ファイルはすべてこれを読む。
#ifndef SLF_SOKOL_H
#define SLF_SOKOL_H

#if !defined(SOKOL_GLCORE) && !defined(SOKOL_D3D11)
#if defined(_WIN32)
#define SOKOL_D3D11
#else
#define SOKOL_GLCORE
#endif
#endif

// sokol の検査 (引数や呼ぶ順序の誤りを報告する層) は常に組み込み、使うかどうかは sg_desc.disable_validation で決める
#ifndef SOKOL_DEBUG
#define SOKOL_DEBUG
#endif
// 誤りを見つけても、ログへ流して続ける (既定では abort する)。ゲーム本体は落とさない (SPEC §15.3)
#ifndef SOKOL_VALIDATE_NON_FATAL
#define SOKOL_VALIDATE_NON_FATAL
#endif
// SOKOL_DEBUG に付いてくる glGetError は、呼ぶたびに GL の処理待ちになりうるので外す
#ifndef _SG_GL_CHECK_ERROR
#define _SG_GL_CHECK_ERROR()
#endif

#if defined(_WIN32)
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#endif

#include "sokol_gfx.h"
#endif
