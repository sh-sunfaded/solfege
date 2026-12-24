// wasm から呼ばれる側のバッファの突き合わせ。proofs/Answers/Emit.lean と同じ操作を、実物の関数 (slf_wasmtime.c) に対して行う。
// scripts/run-proofs.sh が ASan と UBSan を付けて動かし、proofs/expected/emit.txt と比べる。
static void* the_inst;
#include <wasm.h>
#include <wasmtime.h>
#define wasmtime_caller_context(c) NULL
#define wasmtime_context_get_data(x) the_inst
#include "slf_wasmtime.c"
#include <inttypes.h>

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

static const struct { int patches, events, calls; } CAPS[4] = {{16, 0, 100}, {40, 3, 60}, {20, 8, 1000000}, {1000, 65, 5000}};

// slf_inst_new と同じ大きさで確保する
static slf_inst* make(int k) {
  slf_inst* in = (slf_inst*)calloc(1, sizeof *in);
  in->patch_cap = CAPS[k].patches; in->event_cap = CAPS[k].events;
  in->patches = (int64_t*)malloc(((size_t)in->patch_cap + 1) * 4 * sizeof(int64_t));
  in->events = (int64_t*)malloc(((size_t)in->event_cap + 1) * 4 * sizeof(int64_t));
  in->logs = (int64_t*)malloc(SLF_LOG_CAP * sizeof(int64_t));
  in->host_call_limit = CAPS[k].calls;
  return in;
}

static int called(wasm_trap_t* t) {
  if (!t) return 1;
  wasm_trap_delete(t);
  return 0;
}

int main(int argc, char** argv) {
  int seeds = argc > 1 ? atoi(argv[1]) : 40;
  printf("# import のバッファ: 種・止めた回数・要約\n");
  for (int seed = 0; seed < seeds; seed++) {
    slf_inst* in = make(seed % 4);
    the_inst = in;
    slf_engine quiet = {0}; // 時計も燃料も使わない
    state = mix((uint64_t)(3000 + seed));
    uint64_t h = 0;
    int stopped = 0;
    for (int i = 0; i < 30000; i++) {
      wasmtime_val_raw_t a[4];
      int k = below(1000), ok = 1;
      if (k < 650) {
        a[0].i64 = 0;
        a[0].i32 = (int32_t)(uint32_t)next();
        for (int j = 1; j < 4; j++) a[j].i64 = (int64_t)next();
        ok = called(k < 600 ? imp_emit_patch(NULL, NULL, a, 4) : imp_emit_event(NULL, NULL, a, 4));
      } else if (k < 750) {
        a[0].i32 = k < 700 ? (int32_t)(uint32_t)next() : below(40) - 4;
        ok = called(imp_subscribe_state(NULL, NULL, a, 1));
      } else if (k < 800) {
        ok = called(k % 2 ? imp_now_ms(NULL, NULL, a, 1) : imp_rng(NULL, NULL, a, 1));
      } else if (k < 980) {
        a[0].i64 = (int64_t)next();
        ok = called(imp_log_i64(NULL, NULL, a, 1));
      } else if (k < 995 || seed % 8 >= 4) { // 半分の種では、ログのバッファがいっぱいになるまで溜める
        slf_frame_arm(&quiet, in, 0, 0);
      } else {
        slf_take_logs(in);
      }
      stopped += !ok;
      h = add(h, (uint64_t)ok);
      h = add(h, (uint64_t)slf_patch_len(in) + ((uint64_t)slf_patch_overflow(in) << 20));
      h = add(h, (uint64_t)slf_event_len(in) + ((uint64_t)in->log_len << 20));
      h = add(h, (uint32_t)slf_subscriptions(in));
      h = add(h, (uint64_t)in->host_calls);
    }
    for (int i = 0; i < in->patch_len * 4; i++) h = add(h, (uint64_t)slf_patches(in)[i]);
    for (int i = 0; i < in->event_len * 4; i++) h = add(h, (uint64_t)slf_events(in)[i]);
    for (int i = 0; i < in->log_len; i++) h = add(h, (uint64_t)slf_logs(in)[i]);
    printf("%d %d %016" PRIx64 "\n", seed, stopped, h);
    free(in->patches); free(in->events); free(in->logs); free(in);
  }
  return 0;
}
