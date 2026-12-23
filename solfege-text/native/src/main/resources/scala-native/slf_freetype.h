// FreeType を、使う機能だけで組み込むための設定 (SPEC §7)。FreeType のソース (.c) を読み込む前に include する。
//
// フォントは TrueType / OpenType (CFF) だけを受け付ける。圧縮フォント・埋め込みビットマップ・カラー絵文字は扱わない。
#ifndef SLF_FREETYPE_H
#define SLF_FREETYPE_H
#define FT2_BUILD_LIBRARY
#include <ft2build.h>
#include <freetype/config/ftoption.h>
#undef FT_CONFIG_OPTION_ENVIRONMENT_PROPERTIES
#undef FT_CONFIG_OPTION_INCREMENTAL
#undef FT_CONFIG_OPTION_MAC_FONTS
#undef FT_CONFIG_OPTION_SVG
#undef FT_CONFIG_OPTION_USE_LZW
#undef FT_CONFIG_OPTION_USE_ZLIB
#undef TT_CONFIG_OPTION_BDF
#undef TT_CONFIG_OPTION_COLOR_LAYERS
#undef TT_CONFIG_OPTION_EMBEDDED_BITMAPS
#endif
