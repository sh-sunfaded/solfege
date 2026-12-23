// PNG の書き出し (stb_image_write)。検査の結果を画像で残すためだけに使う。
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define STB_IMAGE_WRITE_IMPLEMENTATION
#define STB_IMAGE_WRITE_STATIC
#define STBI_WRITE_NO_STDIO
#include "stb_image_write.h"

typedef struct sink { uint8_t* bytes; int32_t len, cap; } sink;

static void put(void* user, void* data, int size) {
  sink* s = user;
  if (s->len + size > s->cap) {
    while (s->len + size > s->cap) s->cap = s->cap ? s->cap * 2 : 65536;
    s->bytes = realloc(s->bytes, (size_t)s->cap);
  }
  if (s->bytes) memcpy(s->bytes + s->len, data, (size_t)size);
  s->len += size;
}

// 確保したバイト列を返す。使い終わったら stage_png_free
uint8_t* stage_png_encode(const uint8_t* rgba, int32_t w, int32_t h, int32_t* len) {
  sink s = {0};
  if (!stbi_write_png_to_func(put, &s, w, h, 4, rgba, w * 4)) {
    free(s.bytes);
    return NULL;
  }
  *len = s.len;
  return s.bytes;
}

void stage_png_free(uint8_t* p) { free(p); }
