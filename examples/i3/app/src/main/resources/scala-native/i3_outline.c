// 比べる相手として、フォントの輪郭をそのまま面積で塗る (stb_truetype)。整形も描画も本体とはまったく別の実装。
// 字の形を格子に合わせる補正 (ヒント) はしない。可変フォントは扱えない。
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define STBTT_STATIC
#define STB_TRUETYPE_IMPLEMENTATION
#if defined(__clang__)
#pragma clang diagnostic ignored "-Wunused-function"
#endif
#include "stb_truetype.h"

static uint8_t* data;
static stbtt_fontinfo font;

int32_t i3_outline_open(const uint8_t* ttf, int32_t length) {
  free(data);
  data = malloc((size_t)length);
  if (!data) return -1;
  memcpy(data, ttf, (size_t)length);
  return stbtt_InitFont(&font, data, stbtt_GetFontOffsetForIndex(data, 0)) ? 0 : -1;
}

// 文字 cp を size px で塗り、原点を (x, y) に置いたものを w × h の画像 out (1 画素 1 バイト) に重ねる。収まらない部分は捨てる
void i3_outline_draw(int32_t cp, float size, int32_t x, int32_t y, uint8_t* out, int32_t w, int32_t h) {
  const float scale = stbtt_ScaleForMappingEmToPixels(&font, size);
  int gw, gh, left, top;
  uint8_t* g = stbtt_GetCodepointBitmap(&font, scale, scale, cp, &gw, &gh, &left, &top);
  if (!g) return;
  for (int j = 0; j < gh; j++)
    for (int i = 0; i < gw; i++) {
      const int px = x + left + i, py = y + top + j;
      if (px >= 0 && px < w && py >= 0 && py < h && g[j * gw + i] > out[py * w + px]) out[py * w + px] = g[j * gw + i];
    }
  stbtt_FreeBitmap(g, NULL);
}

void i3_outline_close(void) {
  free(data);
  data = NULL;
}
