// 文字を扱う C (slf_text.c) を、でたらめな文字列・範囲・大きさで動かす。scripts/run-proofs.sh が ASan と UBSan を付けて作り、
// 範囲の外の読み書きと未定義の動きを見張る。HarfBuzz と FreeType も同じように作るので、渡し方の間違いもここで見つかる。
//
// 証明が前提にしている約束 (proofs/README.md の「信じているもの」) も、そのつど確かめる。
//
//   text <種> <文字列の数> <フォントのファイル>...
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef struct slf_text slf_text;
slf_text* slf_text_new(char* errbuf, int32_t errcap);
void slf_text_free(slf_text* t);
const char* slf_text_error(const slf_text* t);
int32_t slf_text_load(slf_text* t, int32_t font, const uint8_t* data, int32_t size, int32_t weight);
int32_t slf_text_covers(const slf_text* t, int32_t font, int32_t cp);
int32_t slf_text_script(int32_t cp);
int32_t slf_text_shape(slf_text* t, int32_t font, int32_t script, const uint8_t* text, int32_t length, int32_t from, int32_t until, int32_t ligatures);
void slf_text_glyphs(slf_text* t, int32_t* glyphs, int32_t* clusters, float* advances, float* dxs, float* dys);
void slf_text_render(slf_text* t, int32_t font, int32_t glyph, float size, int32_t phase, int32_t hinted, int32_t* box);
int32_t slf_text_request(slf_text* t, int32_t font, int32_t glyph);
int32_t slf_text_take(slf_text* t, int32_t* out);
void slf_text_copy(const slf_text* t, uint8_t* dst, int32_t stride);

#define BUILTIN 256 // FontEngine.Builtin
#define CHECK(ok, ...) do { if (!(ok)) { fprintf(stderr, __VA_ARGS__); fputc(10, stderr); abort(); } } while (0)

static uint64_t state;
static uint64_t next(void) {
  uint64_t z = (state += 0x9e3779b97f4a7c15ULL);
  z = (z ^ (z >> 30)) * 0xbf58476d1ce4e5b9ULL;
  z = (z ^ (z >> 27)) * 0x94d049bb133111ebULL;
  return z ^ (z >> 31);
}
static int32_t below(int32_t n) { return (int32_t)((next() >> 1) % (uint64_t)n); }

// 組み合わせで形や順が変わる文字と、ないものとして扱われる文字を多めに入れる
static const uint32_t RANGES[][2] = {
  {0x20, 0x7e}, {0x01, 0x09}, {0x0b, 0x1f}, {0x7f, 0x9f}, {0xa0, 0x17f}, {0x300, 0x36f}, {0x590, 0x5f4}, {0x600, 0x6ff}, {0x900, 0x97f},
  {0xe00, 0xe5b}, {0xf00, 0xfda}, {0x1000, 0x109f}, {0x1100, 0x11ff}, {0x1780, 0x17f9}, {0x180b, 0x180f}, {0x2000, 0x206f}, {0x20d0, 0x20f0},
  {0x2e80, 0x2fdf}, {0x3000, 0x30ff}, {0x3099, 0x309a}, {0x3200, 0x33ff}, {0x4e00, 0x9fff}, {0xac00, 0xd7a3}, {0xe000, 0xe0ff}, {0xfe00, 0xfe0f},
  {0xfe30, 0xfe4f}, {0xfeff, 0xfeff}, {0xff00, 0xffef}, {0xfff0, 0xffff}, {0x1d173, 0x1d17a}, {0x1f1e6, 0x1f1ff}, {0x1f300, 0x1faff},
  {0x20000, 0x2a6df}, {0xe0000, 0xe01ef}, {0x10fff0, 0x10ffff}};

static uint32_t any(void) {
  if (below(20) == 0) {
    const uint32_t c = (uint32_t)below(0x110000 - 0x800);
    return c < 0xd800 ? c : c + 0x800;
  }
  const uint32_t* r = RANGES[below(3) ? below(sizeof RANGES / sizeof *RANGES) : below(2) * 18];
  return r[0] + (uint32_t)below((int32_t)(r[1] - r[0] + 1));
}

static int32_t put(uint8_t* out, uint32_t c) {
  if (c < 0x80) return out[0] = (uint8_t)c, 1;
  if (c < 0x800) return out[0] = (uint8_t)(0xc0 | c >> 6), out[1] = (uint8_t)(0x80 | (c & 63)), 2;
  if (c < 0x10000) return out[0] = (uint8_t)(0xe0 | c >> 12), out[1] = (uint8_t)(0x80 | (c >> 6 & 63)), out[2] = (uint8_t)(0x80 | (c & 63)), 3;
  return out[0] = (uint8_t)(0xf0 | c >> 18), out[1] = (uint8_t)(0x80 | (c >> 12 & 63)), out[2] = (uint8_t)(0x80 | (c >> 6 & 63)), out[3] = (uint8_t)(0x80 | (c & 63)), 4;
}

static long strings, glyphs, pictures, distances;
static double grow; // 字形の数が、バイト数の何倍になったか (いちばん大きいとき)
static int32_t widest, last_w, last_h; // 直前の絵の大きさ

// 直前の絵を、ちょうどの大きさの場所に写す
static void copy(const slf_text* t) {
  const int32_t gap = below(3);
  uint8_t* px = malloc((size_t)(last_w + gap) * (size_t)last_h + 1);
  slf_text_copy(t, px, last_w + gap);
  free(px);
}
static void picture(const slf_text* t, int32_t w, int32_t h) {
  CHECK(w >= 0 && h >= 0, "絵の大きさが %d x %d", w, h);
  if (w > widest) widest = w;
  if (h > widest) widest = h;
  last_w = w;
  last_h = h;
  copy(t);
}

static long asked[BUILTIN + 1]; // 距離の絵を頼んで、まだ受け取っていない数。フォントを差し替えると、頼んだことごと消える
static void ask(slf_text* t, int32_t font, int32_t glyph) {
  CHECK(!slf_text_request(t, font, glyph), "絵を頼めない");
  asked[font]++;
}
static void take(slf_text* t) {
  int32_t v[7];
  while (slf_text_take(t, v)) {
    CHECK(asked[v[0]]-- > 0, "フォント %d の、頼んでいない絵が届いた", v[0]);
    picture(t, v[3], v[4]);
    distances++;
  }
}

static void shape(slf_text* t, int32_t fonts) {
  uint32_t cps[400];
  int32_t at[401], n = 1 + below(below(4) ? 40 : 400), length = 0;
  uint8_t long_enough[1600];
  for (int32_t i = 0; i < n; i++) cps[i] = i && below(3) == 0 ? cps[i - 1] : any(); // 同じ文字を続ける
  for (int32_t i = 0; i < n; i++) {
    at[i] = length;
    length += put(long_enough + length, cps[i]);
  }
  at[n] = length;
  uint8_t* text = malloc((size_t)length); // 読み過ぎが見つかるように、ちょうどの大きさにする
  memcpy(text, long_enough, (size_t)length);
  const int32_t a = below(3) ? 0 : below(n), b = below(3) ? n : a + 1 + below(n - a);
  const int32_t from = at[a], until = at[b], font = below(fonts + 1) ? below(fonts) : BUILTIN;
  const int32_t script = slf_text_script((int32_t)cps[a + below(b - a)]);
  CHECK(slf_text_covers(t, font, (int32_t)cps[a]) <= 1, "字形の有無");
  const int32_t count = slf_text_shape(t, font, script, text, length, from, until, below(2));
  free(text); // 結果は、文字列がなくても読める
  CHECK(count >= 0, "字形の数が %d", count);
  if ((double)count / (until - from) > grow) grow = (double)count / (until - from);
  const size_t room = (size_t)count * 4 + 1;
  int32_t *ids = malloc(room), *clusters = malloc(room);
  float *advance = malloc(room), *dx = malloc(room), *dy = malloc(room);
  slf_text_glyphs(t, ids, clusters, advance, dx, dy);
  for (int32_t i = 0; i < count; i++) {
    int32_t k = a;
    while (k < b && at[k] != clusters[i]) k++;
    CHECK(k < b, "まとまりの位置 %d が、範囲 %d〜%d の文字の先頭でない", clusters[i], from, until);
    CHECK(ids[i] >= 0 && ids[i] < 65536, "字形の番号が %d", ids[i]);
    CHECK(isfinite(advance[i]) && isfinite(dx[i]) && isfinite(dy[i]), "送り幅が有限でない");
  }
  strings++;
  glyphs += count;
  for (int32_t i = below(8); i < count; i += 1 + below(40)) {
    int32_t box[4];
    const float size = below(50) ? 1.0f + (float)below(4000) / 100.0f : 1.0f + (float)below(1000);
    slf_text_render(t, font, ids[i], size, below(4), below(2), box);
    picture(t, box[0], box[1]);
    pictures++;
    if (below(2)) ask(t, font, ids[i]);
  }
  free(ids); free(clusters); free(advance); free(dx); free(dy);
}

int main(int argc, char** argv) {
  if (argc < 4) return 2;
  state = strtoull(argv[1], NULL, 10);
  const int32_t fonts = argc - 3;
  char err[256] = "";
  slf_text* t = slf_text_new(err, sizeof err);
  CHECK(t, "%s", err);
  uint8_t** data = calloc((size_t)fonts, sizeof *data);
  int32_t* sizes = calloc((size_t)fonts, sizeof *sizes);
  for (int32_t i = 0; i < fonts; i++) {
    FILE* f = fopen(argv[3 + i], "rb");
    CHECK(f, "%s を開けない", argv[3 + i]);
    fseek(f, 0, SEEK_END);
    sizes[i] = (int32_t)ftell(f);
    rewind(f);
    data[i] = malloc((size_t)sizes[i]);
    CHECK(fread(data[i], 1, (size_t)sizes[i], f) == (size_t)sizes[i], "%s を読めない", argv[3 + i]);
    fclose(f);
    CHECK(!slf_text_load(t, i, data[i], sizes[i], 400), "%s", slf_text_error(t));
  }
  const long rounds = strtol(argv[2], NULL, 10);
  for (long k = 0; k < rounds; k++) {
    shape(t, fonts);
    if (below(4) == 0) take(t);
    if (below(50) == 0) { // 専用のスレッドが絵を作っている途中で、そのフォントを差し替える
      const int32_t i = below(fonts);
      for (int32_t g = 0; g < 4; g++) ask(t, i, 1 + below(1000));
      CHECK(!slf_text_load(t, i, data[i], sizes[i], 100 + 100 * below(9)), "%s", slf_text_error(t));
      asked[i] = 0;
      copy(t); // 直前の絵は、捨てたフォントのものだったかもしれない
    }
  }
  take(t);
  slf_text_free(t); // 頼んだ仕事が残っていても片付く
  for (int32_t i = 0; i < fonts; i++) free(data[i]);
  free(data);
  free(sizes);
  printf("文字列 %ld 本, 字形 %ld 個 (バイト数の %.2f 倍まで), 絵 %ld 枚 (一辺 %d px まで), 距離の絵 %ld 枚\n", strings, glyphs, grow, pictures, widest, distances);
  return 0;
}
