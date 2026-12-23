// SHA-256 (FIPS 180-4)。埋め込み .cwasm の改変・取り違えを読み込み前に見つけるために使う (SPEC §9)。
// x86 の SHA 拡張命令があれば使い、なければ普通の C で計算する。
#include <stddef.h>
#include <stdint.h>
#include <string.h>

static const uint32_t K[64] = {
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
  0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
  0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
  0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
  0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
  0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
  0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2};

#define ROTR(x, n) (((x) >> (n)) | ((x) << (32 - (n))))

static void blocks_c(uint32_t h[8], const uint8_t* p, size_t n) {
  for (; n; n--, p += 64) {
    uint32_t w[64], v[8];
    for (int i = 0; i < 16; i++)
      w[i] = (uint32_t)p[i * 4] << 24 | (uint32_t)p[i * 4 + 1] << 16 | (uint32_t)p[i * 4 + 2] << 8 | p[i * 4 + 3];
    for (int i = 16; i < 64; i++) {
      uint32_t x = w[i - 15], y = w[i - 2];
      w[i] = w[i - 16] + (ROTR(x, 7) ^ ROTR(x, 18) ^ (x >> 3)) + w[i - 7] + (ROTR(y, 17) ^ ROTR(y, 19) ^ (y >> 10));
    }
    memcpy(v, h, sizeof v);
    for (int i = 0; i < 64; i++) {
      uint32_t a = v[0], e = v[4];
      uint32_t t1 = v[7] + (ROTR(e, 6) ^ ROTR(e, 11) ^ ROTR(e, 25)) + ((e & v[5]) ^ (~e & v[6])) + K[i] + w[i];
      uint32_t t2 = (ROTR(a, 2) ^ ROTR(a, 13) ^ ROTR(a, 22)) + ((a & v[1]) ^ (a & v[2]) ^ (v[1] & v[2]));
      v[7] = v[6]; v[6] = v[5]; v[5] = e; v[4] = v[3] + t1;
      v[3] = v[2]; v[2] = v[1]; v[1] = a; v[0] = t1 + t2;
    }
    for (int i = 0; i < 8; i++) h[i] += v[i];
  }
}

#if defined(__x86_64__) && defined(__clang__)
#include <cpuid.h>
#include <immintrin.h>

static int has_sha(void) {
  unsigned a, b, c, d;
  if (!__get_cpuid(1, &a, &b, &c, &d) || !(c & (1u << 9)) || !(c & (1u << 19))) return 0; // SSSE3, SSE4.1
  return __get_cpuid_count(7, 0, &a, &b, &c, &d) && (b & (1u << 29));
}

__attribute__((target("sha,sse4.1,ssse3")))
static void blocks_ni(uint32_t h[8], const uint8_t* p, size_t n) {
  const __m128i big = _mm_set_epi64x(0x0c0d0e0f08090a0bLL, 0x0405060700010203LL);
  // 命令が求める並び (ABEF / CDGH) に直す
  __m128i t = _mm_shuffle_epi32(_mm_loadu_si128((const __m128i*)&h[0]), 0xB1);
  __m128i u = _mm_shuffle_epi32(_mm_loadu_si128((const __m128i*)&h[4]), 0x1B);
  __m128i s0 = _mm_alignr_epi8(t, u, 8), s1 = _mm_blend_epi16(u, t, 0xF0);
  for (; n; n--, p += 64) {
    __m128i a = s0, c = s1, w[4];
    for (int i = 0; i < 4; i++) w[i] = _mm_shuffle_epi8(_mm_loadu_si128((const __m128i*)(p + i * 16)), big);
    for (int r = 0; r < 16; r++) { // 1 周で 4 ラウンド
      if (r >= 4) {
        __m128i x = _mm_sha256msg1_epu32(w[r & 3], w[(r + 1) & 3]);
        x = _mm_add_epi32(x, _mm_alignr_epi8(w[(r + 3) & 3], w[(r + 2) & 3], 4));
        w[r & 3] = _mm_sha256msg2_epu32(x, w[(r + 3) & 3]);
      }
      __m128i k = _mm_add_epi32(w[r & 3], _mm_loadu_si128((const __m128i*)&K[r * 4]));
      s1 = _mm_sha256rnds2_epu32(s1, s0, k);
      s0 = _mm_sha256rnds2_epu32(s0, s1, _mm_shuffle_epi32(k, 0x0E));
    }
    s0 = _mm_add_epi32(s0, a); s1 = _mm_add_epi32(s1, c);
  }
  t = _mm_shuffle_epi32(s0, 0x1B); u = _mm_shuffle_epi32(s1, 0xB1);
  _mm_storeu_si128((__m128i*)&h[0], _mm_blend_epi16(t, u, 0xF0));
  _mm_storeu_si128((__m128i*)&h[4], _mm_alignr_epi8(u, t, 8));
}
#else
static int has_sha(void) { return 0; }
static void blocks_ni(uint32_t h[8], const uint8_t* p, size_t n) { blocks_c(h, p, n); }
#endif

// portable != 0 なら SHA 命令を使わない。戻り値は SHA 命令を使ったか
int slf_sha256(const uint8_t* data, size_t len, uint8_t out[32], int portable) {
  uint32_t h[8] = {0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19};
  int ni = !portable && has_sha();
  void (*blocks)(uint32_t*, const uint8_t*, size_t) = ni ? blocks_ni : blocks_c;
  blocks(h, data, len / 64);
  // 余り + 0x80 + 0 埋め + ビット長 (ビッグエンディアン 64bit)
  uint8_t tail[128] = {0}; size_t rest = len % 64, end = rest < 56 ? 64 : 128;
  if (rest) memcpy(tail, data + (len - rest), rest);
  tail[rest] = 0x80;
  for (int i = 0; i < 8; i++) tail[end - 1 - (size_t)i] = (uint8_t)(((uint64_t)len * 8) >> (i * 8));
  blocks(h, tail, end / 64);
  for (int i = 0; i < 32; i++) out[i] = (uint8_t)(h[i / 4] >> (24 - (i % 4) * 8));
  return ni;
}
