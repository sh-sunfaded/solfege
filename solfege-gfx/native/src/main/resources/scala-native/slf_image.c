// PNG の読み込み (stb_image)。シンボルは外に出さないので、ゲームが自前の stb_image を持っていても衝突しない。
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define STB_IMAGE_IMPLEMENTATION
#define STB_IMAGE_STATIC
#define STBI_ONLY_PNG
#define STBI_NO_STDIO
#define STBI_MAX_DIMENSIONS 16384
#include "stb_image.h"

// 大きさだけを読む。0 = 成功
int32_t slf_image_size(const uint8_t* bytes, int32_t len, int32_t* w, int32_t* h) {
  int x, y, n;
  if (!stbi_info_from_memory(bytes, len, &x, &y, &n)) return 1;
  *w = x;
  *h = y;
  return 0;
}

// R, G, B, A の順の画素を out (w * h * 4 バイト) に書く。0 = 成功
int32_t slf_image_decode(const uint8_t* bytes, int32_t len, uint8_t* out, int32_t w, int32_t h) {
  int x, y, n;
  stbi_uc* px = stbi_load_from_memory(bytes, len, &x, &y, &n, 4);
  if (!px) return 1;
  const int ok = x == w && y == h;
  if (ok) memcpy(out, px, (size_t)w * (size_t)h * 4);
  stbi_image_free(px);
  return ok ? 0 : 1;
}

const char* slf_image_error(void) {
  const char* r = stbi_failure_reason();
  return r ? r : "大きさが途中で変わりました";
}
