// C の残りの突き合わせ。proofs/Answers/Parts.lean と同じ入力を、実物の slf_sha256・set_msg・slf_call に渡す。
// scripts/run-proofs.sh が、ASan と UBSan を付けたもの (普通の C の SHA-256) と、付けないもの (SHA 命令を使うもの) を動かし、
// proofs/expected/shim.txt と比べる。
#define _GNU_SOURCE
#include <wasm.h>
#include <wasmtime.h>
static wasmtime_error_t* seen_call(wasmtime_context_t*, const wasmtime_func_t*, wasmtime_val_raw_t*, size_t, wasm_trap_t**);
#define wasmtime_func_call_unchecked seen_call
#include "slf_wasmtime.c"
#include <inttypes.h>
#include <sys/mman.h>

int slf_sha256(const uint8_t* data, size_t len, uint8_t out[32], int portable);

static uint64_t state;
static uint64_t mix(uint64_t x) {
  uint64_t z = x + 0x9e3779b97f4a7c15ULL;
  z = (z ^ (z >> 30)) * 0xbf58476d1ce4e5b9ULL;
  z = (z ^ (z >> 27)) * 0x94d049bb133111ebULL;
  return z ^ (z >> 31);
}
static uint64_t next(void) {
  uint64_t r = mix(state);
  state += 0x9e3779b97f4a7c15ULL;
  return r;
}
static int below(int n) { return (int)((next() >> 1) % (uint64_t)n); }
static uint64_t add(uint64_t h, uint64_t x) { return mix(h ^ x); }

// n バイトを、すぐ前かすぐ後ろが触れないページになるように置く。外を読めばその場で止まる
static uint8_t* fence(size_t n, int front) {
  size_t page = 4096, room = (n + page - 1) / page * page;
  uint8_t* p = (uint8_t*)mmap(NULL, room + 2 * page, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
  if (p == MAP_FAILED || (room && mprotect(p + page, room, PROT_READ | PROT_WRITE))) { perror("mmap"); exit(3); }
  return front ? p + page : p + page + room - n;
}

// スタックを 0 でない値で汚す。初期化を忘れた所があれば、答えが変わる
__attribute__((noinline)) static void dirty(void) {
  volatile uint8_t junk[8192];
  for (size_t i = 0; i < sizeof junk; i++) junk[i] = 0xaa;
}

static int hardware = 0;

static void sha(size_t n, int portable) {
  uint8_t got[2][32];
  for (int front = 0; front < 2; front++) {
    uint8_t* p = fence(n, front);
    state = mix(17000 + n);
    for (size_t i = 0; i < n; i++) p[i] = (uint8_t)next();
    dirty();
    hardware |= slf_sha256(p, n, got[front], portable);
  }
  if (memcmp(got[0], got[1], 32)) { fprintf(stderr, "置き場所で値が変わった: %zu\n", n); exit(4); }
  printf("sha %zu ", n);
  for (int i = 0; i < 32; i++) printf("%02x", got[0][i]);
  printf("\n");
}

static void message(int seed) {
  state = mix((uint64_t)(18000 + seed));
  uint64_t h = 0;
  for (int i = 0; i < 300; i++) {
    int big = below(100) < 10, cap = below(20), extra = below(100) < 10, n = below(30);
    if (big) cap = 512;
    if (extra) n += 500;
    uint8_t* src = fence((size_t)n, i % 2);
    for (int j = 0; j < n; j++) src[j] = (uint8_t)next();
    uint8_t* dst = fence((size_t)cap, i / 2 % 2);
    memset(dst, 0xaa, (size_t)cap);
    set_msg((char*)dst, (size_t)cap, (const char*)src, (size_t)n);
    h = add(h, (uint64_t)cap);
    for (int j = 0; j < cap; j++) h = add(h, dst[j]);
  }
  printf("message %d %016" PRIx64 "\n", seed, h);
}

static uint64_t seen;
static size_t params;
static wasmtime_error_t* seen_call(wasmtime_context_t* c, const wasmtime_func_t* f, wasmtime_val_raw_t* raw, size_t n, wasm_trap_t** trap) {
  (void)c; (void)f; (void)trap;
  if (n != (params > 1 ? params : 1)) { fprintf(stderr, "引数の数が違う: %zu\n", n); exit(5); }
  for (size_t i = 0; i < n; i++) seen = add(seen, (uint64_t)raw[i].i64);
  return NULL;
}

static void call(int idx) {
  state = mix((uint64_t)(19000 + idx));
  seen = 0;
  params = strlen(EXPORT_PARAMS[idx]);
  slf_inst* in = (slf_inst*)calloc(1, sizeof *in);
  for (int i = 0; i < 100; i++) {
    int64_t* args = (int64_t*)fence(8 * sizeof(int64_t), i % 2);
    for (int j = 0; j < 8; j++) args[j] = (int64_t)next();
    int32_t ret = 0;
    dirty();
    if (slf_call(in, idx, args, &ret) != SLF_OK) exit(6);
  }
  free(in);
  printf("call %d %zu %016" PRIx64 "\n", idx, params, seen);
}

// 引数が native なら、使えるときは SHA 命令を使う
int main(int argc, char** argv) {
  int portable = !(argc > 1 && strcmp(argv[1], "native") == 0);
  printf("# C の残り: SHA-256 (長さ・値)、エラーの文を写す (種・要約)、引数を並べ直す (関数の番号・引数の数・要約)\n");
  for (size_t n = 0; n < 200; n++) sha(n, portable);
  static const size_t more[] = {1000, 4095, 4096, 4097, 65536, 100001};
  for (size_t i = 0; i < sizeof more / sizeof *more; i++) sha(more[i], portable);
  for (int seed = 0; seed < 20; seed++) message(seed);
  for (int idx = 0; idx < SLF_EXPORT_COUNT; idx++) call(idx);
  fprintf(stderr, "SHA 命令: %s\n", hardware ? "使った" : "使っていない");
  return 0;
}
