// HarfBuzz を、横書きの整形に要る機能だけで組み込むための設定 (SPEC §7)。HarfBuzz のソース (.cc) を読み込む前に include する。
//
// 上流の HB_LEAN から、可変フォント (HB_NO_VAR) だけを戻したもの。HB_LEAN のままでは後から打ち消せないので並べて書く。
#ifndef SLF_HARFBUZZ_H
#define SLF_HARFBUZZ_H
#define HB_DISABLE_DEPRECATED
#define HB_NO_ATEXIT
#define HB_NO_BUFFER_MESSAGE
#define HB_NO_BUFFER_SERIALIZE
#define HB_NO_BUFFER_VERIFY
#define HB_NO_BITMAP
#define HB_NO_ERRNO
#define HB_NO_FACE_COLLECT_UNICODES
#define HB_NO_GETENV
#define HB_NO_HINTING
#define HB_NO_LAYOUT_FEATURE_PARAMS
#define HB_NO_LAYOUT_COLLECT_GLYPHS
#define HB_NO_LAYOUT_RARELY_USED
#define HB_NO_LAYOUT_UNUSED
#define HB_NO_MATH
#define HB_NO_META
#define HB_NO_METRICS
#define HB_NO_MMAP
#define HB_NO_NAME
#define HB_NO_OPEN
#define HB_NO_OT_FETCH
#define HB_NO_OT_FONT_GLYPH_NAMES
#define HB_NO_SETLOCALE
#define HB_NO_STYLE
#define HB_NO_SUBSET_DEPEND
#define HB_NO_VERTICAL
#define HB_NO_COLOR
#define HB_NO_DRAW
#define HB_NO_PAINT
// Apple 独自の表 (morx / kerx) は使わない
#define HB_NO_AAT
// 1 つのスレッドからしか呼ばない
#define HB_NO_MT
#endif
