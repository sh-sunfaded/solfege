// solfege-host の wasmtime v51 C API shim (SPEC §5.2 / §5.4 / §15 / §17)。
//
//  - import は unchecked の C 関数で定義し、emit_patch / emit_event / log_i64 はバッファに積むだけにする。
//    Scala 側は end_frame の後にまとめて読む (Scala のコールバックを hot path に置かない)
//  - export も unchecked で呼ぶ。失敗の分類 (trap code あり / なし / wasmtime_error / host 上限) は戻り値で返す
//  - epoch の時計は C のスレッドが進める (Scala のヒープに触れない)
#include "slf_platform.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <wasm.h>
#include <wasmtime.h>

#if defined(_MSC_VER) && !defined(__clang__)
#include <intrin.h>
#define SLF_LOAD(p) _InterlockedOr((volatile long*)(p), 0)
#define SLF_STORE(p, v) _InterlockedExchange((volatile long*)(p), (v))
#else
#define SLF_LOAD(p) __atomic_load_n((p), __ATOMIC_ACQUIRE)
#define SLF_STORE(p, v) __atomic_store_n((p), (v), __ATOMIC_RELEASE)
#endif

// ---- export 表 (SPEC §17 の正本と同じ順) ----
enum {
  SLF_ABI_VERSION, SLF_SET_CONFIG, SLF_INIT, SLF_SHUTDOWN, SLF_BEGIN_FRAME, SLF_EVENT,
  SLF_STATE_BEGIN, SLF_STATE_CHUNK, SLF_STATE_COMMIT, SLF_PUSH_STATE, SLF_END_FRAME, SLF_EXPORT_COUNT
};
static const char* const EXPORT_NAMES[SLF_EXPORT_COUNT] = {
  "solfege_abi_version", "solfege_set_config", "solfege_init", "solfege_shutdown", "solfege_begin_frame",
  "solfege_event", "solfege_state_begin", "solfege_state_chunk", "solfege_state_commit", "solfege_push_state",
  "solfege_end_frame"};
// 引数の型の列: 'i' = i32, 'I' = i64。戻り値はすべて i32 (shutdown だけなし)
static const char* const EXPORT_PARAMS[SLF_EXPORT_COUNT] = {
  "", "iI", "", "", "Ii", "iIII", "iii", "IIII", "", "iiIII", ""};

// ---- 呼び出しの結果 ----
#define SLF_OK 0
#define SLF_TRAP_CODE 1    // wasm trap (epoch / fuel / 範囲外 など)
#define SLF_TRAP_NOCODE 2  // code なしの trap = 捕まえられなかった Scala 例外
#define SLF_ERROR 3        // wasmtime_error (GC ヒープの枯渇など)
#define SLF_HOST_LIMIT 4   // host 側の上限で止めた

#define SLF_LOG_CAP 4096

typedef struct slf_engine {
  wasm_engine_t* engine;
  wasmtime_linker_t* linker;
  int fuel, epoch, interval_us;
  int run;
  slf_thread* th;
} slf_engine;

typedef struct slf_inst {
  wasmtime_store_t* store;
  wasmtime_context_t* ctx;
  wasmtime_instance_t inst;
  wasmtime_func_t f[SLF_EXPORT_COUNT];
  // フレームの出力。end_frame が正常に終わったときだけ使われる (SPEC §5.2 N3)
  int64_t* patches; int32_t patch_cap, patch_len, patch_overflow;
  int64_t* events;  int32_t event_cap, event_len;
  int64_t* logs;    int32_t log_len;
  int64_t host_calls, host_call_limit;
  uint32_t subs;
  int clock_virtual; int64_t clock_ms;
  uint64_t rng_state;
  // 直近の失敗
  int limit_hit; int trap_code; char msg[512];
} slf_inst;

// ---- エラー文字列 ----
static void set_msg(char* dst, size_t cap, const char* src, size_t n) {
  if (cap == 0) return;
  if (n >= cap) n = cap - 1;
  memcpy(dst, src, n); dst[n] = 0;
}
static void take_error(char* dst, size_t cap, wasmtime_error_t* err) {
  wasm_byte_vec_t m; wasmtime_error_message(err, &m); set_msg(dst, cap, m.data, m.size);
  wasm_byte_vec_delete(&m); wasmtime_error_delete(err);
}
static void take_trap(char* dst, size_t cap, wasm_trap_t* trap) {
  wasm_byte_vec_t m; wasm_trap_message(trap, &m); set_msg(dst, cap, m.data, m.size);
  wasm_byte_vec_delete(&m); wasm_trap_delete(trap);
}

// ---- import の実装 (unchecked) ----
static inline slf_inst* inst_of(wasmtime_caller_t* c) { return (slf_inst*)wasmtime_context_get_data(wasmtime_caller_context(c)); }
static wasm_trap_t* host_limit(slf_inst* in, const char* what) {
  in->limit_hit = 1;
  return wasmtime_trap_new(what, strlen(what));
}
// 全 import が共通で通る。1 フレームの呼び出し回数を数える (SPEC §9 A10)
#define SLF_ENTER                                                                                    \
  (void)env; (void)n;                                                                                \
  slf_inst* in = inst_of(c);                                                                         \
  if (++in->host_calls > in->host_call_limit) return host_limit(in, "host callback limit per frame")

static wasm_trap_t* imp_emit_patch(void* env, wasmtime_caller_t* c, wasmtime_val_raw_t* a, size_t n) {
  SLF_ENTER;
  if (in->patch_len < in->patch_cap) {
    int64_t* q = in->patches + (size_t)in->patch_len * 4;
    q[0] = a[0].i32; q[1] = a[1].i64; q[2] = a[2].i64; q[3] = a[3].i64; in->patch_len++;
  } else {
    in->patch_overflow++; // 1 件も捨てない。溢れたフレームは丸ごと破棄して full snapshot を取り直す
  }
  return NULL;
}
static wasm_trap_t* imp_emit_event(void* env, wasmtime_caller_t* c, wasmtime_val_raw_t* a, size_t n) {
  SLF_ENTER;
  if (in->event_len >= in->event_cap) return host_limit(in, "emit_event limit per frame");
  int64_t* q = in->events + (size_t)in->event_len * 4;
  q[0] = a[0].i32; q[1] = a[1].i64; q[2] = a[2].i64; q[3] = a[3].i64; in->event_len++;
  return NULL;
}
static wasm_trap_t* imp_subscribe_state(void* env, wasmtime_caller_t* c, wasmtime_val_raw_t* a, size_t n) {
  SLF_ENTER;
  int32_t t = a[0].i32; if (t >= 0 && t < 32) in->subs |= (1u << t);
  a[0].i32 = (int32_t)in->subs; return NULL;
}
static wasm_trap_t* imp_now_ms(void* env, wasmtime_caller_t* c, wasmtime_val_raw_t* a, size_t n) {
  SLF_ENTER;
  a[0].i64 = in->clock_virtual ? in->clock_ms : slf_now_ns() / 1000000LL; return NULL;
}
static wasm_trap_t* imp_rng(void* env, wasmtime_caller_t* c, wasmtime_val_raw_t* a, size_t n) {
  SLF_ENTER;
  uint64_t z = (in->rng_state += 0x9E3779B97F4A7C15ULL); // splitmix64
  z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ULL; z = (z ^ (z >> 27)) * 0x94D049BB133111EBULL;
  a[0].i64 = (int64_t)(z ^ (z >> 31)); return NULL;
}
// 開発ビルドの UI だけが import する (N10)
static wasm_trap_t* imp_log_i64(void* env, wasmtime_caller_t* c, wasmtime_val_raw_t* a, size_t n) {
  SLF_ENTER;
  if (in->log_len < SLF_LOG_CAP) in->logs[in->log_len++] = a[0].i64;
  return NULL;
}

static wasm_functype_t* ftype(const char* params, char result) {
  wasm_valtype_t* ps[8]; size_t np = strlen(params);
  for (size_t i = 0; i < np; i++) ps[i] = params[i] == 'I' ? wasm_valtype_new_i64() : wasm_valtype_new_i32();
  wasm_valtype_vec_t pv, rv; wasm_valtype_vec_new(&pv, np, ps);
  if (result) {
    wasm_valtype_t* r[1] = {result == 'I' ? wasm_valtype_new_i64() : wasm_valtype_new_i32()};
    wasm_valtype_vec_new(&rv, 1, r);
  } else wasm_valtype_vec_new_empty(&rv);
  return wasm_functype_new(&pv, &rv);
}

// ---- engine ----
// 経過時間から進めるべき tick 数を決めるので、OS の待ち時間が伸びても deadline は伸びない。
// 休止からの復帰などで一度に進みすぎないよう、1 回に進める量は抑える
static void epoch_main(void* p) {
  slf_engine* e = (slf_engine*)p;
  slf_sleeper* s = slf_sleeper_new();
  int64_t step = (int64_t)e->interval_us * 1000, next = slf_now_ns() + step;
  while (SLF_LOAD(&e->run)) {
    int64_t now = slf_now_ns();
    if (now < next) { if (s) slf_sleeper_wait_us(s, (next - now + 999) / 1000); continue; }
    int k = 0;
    while (next <= now && k < 4) { wasmtime_engine_increment_epoch(e->engine); next += step; k++; }
    if (next <= now) next = now + step;
  }
  slf_sleeper_free(s);
}

// probe_off: 0 = すべて有効。1 = gc、2 = exceptions、3 = tail_call、4 = function_references を切る
static wasm_engine_t* make_engine(int fuel, int epoch, const char* target, int probe_off, char* errbuf, int errcap) {
  wasm_config_t* cfg = wasm_config_new();
  wasmtime_config_wasm_gc_set(cfg, probe_off != 1);
  wasmtime_config_wasm_function_references_set(cfg, probe_off != 4 && probe_off != 1);
  wasmtime_config_wasm_exceptions_set(cfg, probe_off != 2);
  wasmtime_config_wasm_tail_call_set(cfg, probe_off != 3);
  // Scala.js の UI は線形メモリも表も持たない。そのための機能と SIMD などは要らないので、すべて切る (SPEC §9)
  wasmtime_config_wasm_relaxed_simd_set(cfg, false);
  wasmtime_config_wasm_simd_set(cfg, false);
  wasmtime_config_wasm_threads_set(cfg, false);
  wasmtime_config_wasm_multi_memory_set(cfg, false);
  wasmtime_config_wasm_memory64_set(cfg, false);
  wasmtime_config_wasm_wide_arithmetic_set(cfg, false);
  wasmtime_config_consume_fuel_set(cfg, fuel != 0);
  wasmtime_config_epoch_interruption_set(cfg, epoch != 0);
  if (target && *target) {
    // 対象を明示すると、ビルドした機械の CPU 機能ではなく既定の下限に合わせたコードになる (SPEC §9)
    wasmtime_error_t* err = wasmtime_config_target_set(cfg, target);
    if (err) { take_error(errbuf, (size_t)errcap, err); wasm_config_delete(cfg); return NULL; }
  }
  return wasm_engine_new_with_config(cfg);
}

void slf_engine_free(slf_engine* e) {
  if (!e) return;
  SLF_STORE(&e->run, 0);
  slf_thread_join(e->th);
  if (e->linker) wasmtime_linker_delete(e->linker);
  if (e->engine) wasm_engine_delete(e->engine);
  free(e);
}

slf_engine* slf_engine_new(int fuel, int epoch, int interval_us, const char* target, char* errbuf, int errcap) {
  slf_engine* e = (slf_engine*)calloc(1, sizeof *e);
  if (!e) { set_msg(errbuf, (size_t)errcap, "out of memory", 13); return NULL; }
  e->fuel = fuel; e->epoch = epoch; e->interval_us = interval_us > 0 ? interval_us : 1000;
  set_msg(errbuf, (size_t)errcap, "engine", 6);
  e->engine = make_engine(fuel, epoch, target, 0, errbuf, errcap);
  if (!e->engine) { free(e); return NULL; }
  e->linker = wasmtime_linker_new(e->engine);
  struct { const char* name; const char* p; char r; wasmtime_func_unchecked_callback_t cb; } imps[] = {
    {"emit_patch", "iIII", 0, imp_emit_patch}, {"emit_event", "iIII", 0, imp_emit_event},
    {"subscribe_state", "i", 'i', imp_subscribe_state}, {"now_ms", "", 'I', imp_now_ms}, {"rng", "", 'I', imp_rng},
    {"log_i64", "I", 0, imp_log_i64}};
  for (size_t i = 0; i < sizeof imps / sizeof imps[0]; i++) {
    wasm_functype_t* t = ftype(imps[i].p, imps[i].r);
    wasmtime_error_t* err = wasmtime_linker_define_func_unchecked(
      e->linker, "solfege", 7, imps[i].name, strlen(imps[i].name), t, imps[i].cb, NULL, NULL);
    wasm_functype_delete(t);
    if (err) { take_error(errbuf, (size_t)errcap, err); slf_engine_free(e); return NULL; }
  }
  if (epoch) {
    e->run = 1;
    e->th = slf_thread_start(epoch_main, e);
    if (!e->th) { set_msg(errbuf, (size_t)errcap, "epoch thread", 12); slf_engine_free(e); return NULL; }
  }
  return e;
}

// 機能を 1 つ切った engine で検証が通らなければ、その機能が必須。
// bit0 = gc, bit1 = exceptions, bit2 = tail_call, bit3 = function_references, bit31 = 全機能有効でも検証失敗
int slf_feature_probe(const uint8_t* bytes, size_t len) {
  int mask = 0; char msg[64];
  for (int k = 0; k <= 4; k++) {
    wasm_engine_t* e = make_engine(0, 0, NULL, k, msg, sizeof msg);
    wasmtime_error_t* err = wasmtime_module_validate(e, bytes, len);
    if (err) { wasmtime_error_delete(err); mask |= k == 0 ? (int)(1u << 31) : 1 << (k - 1); }
    wasm_engine_delete(e);
  }
  return mask;
}

// ---- module ----
wasmtime_module_t* slf_module_compile(slf_engine* e, const uint8_t* bytes, size_t len, char* errbuf, int errcap) {
  wasmtime_module_t* m = NULL; wasmtime_error_t* err = wasmtime_module_new(e->engine, bytes, len, &m);
  if (err) { take_error(errbuf, (size_t)errcap, err); return NULL; }
  return m;
}
// v の中身を *out に写して v を片付ける
static int take_bytes(wasm_byte_vec_t* v, uint8_t** out, size_t* outlen, char* errbuf, int errcap) {
  uint8_t* p = (uint8_t*)malloc(v->size ? v->size : 1);
  if (p) { memcpy(p, v->data, v->size); *out = p; *outlen = v->size; }
  else set_msg(errbuf, (size_t)errcap, "out of memory", 13);
  wasm_byte_vec_delete(v);
  return p ? 0 : -1;
}
// *out は slf_bytes_free で解放する
int slf_module_serialize(wasmtime_module_t* m, uint8_t** out, size_t* outlen, char* errbuf, int errcap) {
  wasm_byte_vec_t v; wasmtime_error_t* err = wasmtime_module_serialize(m, &v);
  if (err) { take_error(errbuf, (size_t)errcap, err); return -1; }
  return take_bytes(&v, out, outlen, errbuf, errcap);
}
void slf_bytes_free(uint8_t* p) { free(p); }
// テキスト形式 (.wat) を .wasm に直す。試験と道具用。*out は slf_bytes_free で解放する
int slf_wat2wasm(const char* wat, size_t len, uint8_t** out, size_t* outlen, char* errbuf, int errcap) {
  wasm_byte_vec_t v; wasmtime_error_t* err = wasmtime_wat2wasm(wat, len, &v);
  if (err) { take_error(errbuf, (size_t)errcap, err); return -1; }
  return take_bytes(&v, out, outlen, errbuf, errcap);
}
wasmtime_module_t* slf_module_deserialize(slf_engine* e, const uint8_t* bytes, size_t len, char* errbuf, int errcap) {
  wasmtime_module_t* m = NULL; wasmtime_error_t* err = wasmtime_module_deserialize(e->engine, bytes, len, &m);
  if (err) { take_error(errbuf, (size_t)errcap, err); return NULL; }
  return m;
}
void slf_module_free(wasmtime_module_t* m) { if (m) wasmtime_module_delete(m); }

// ---- instance ----
void slf_inst_free(slf_inst* in) {
  if (!in) return;
  if (in->store) wasmtime_store_delete(in->store);
  free(in->patches); free(in->events); free(in->logs); free(in);
}

static int check_export(slf_inst* in, int idx, char* errbuf, int errcap) {
  wasmtime_extern_t ex; const char* nm = EXPORT_NAMES[idx];
  if (!wasmtime_instance_export_get(in->ctx, &in->inst, nm, strlen(nm), &ex) || ex.kind != WASMTIME_EXTERN_FUNC) {
    snprintf(errbuf, (size_t)errcap, "missing export %s", nm); return -1;
  }
  in->f[idx] = ex.of.func;
  wasm_functype_t* t = wasmtime_func_type(in->ctx, &ex.of.func);
  const wasm_valtype_vec_t* ps = wasm_functype_params(t); const wasm_valtype_vec_t* rs = wasm_functype_results(t);
  const char* want = EXPORT_PARAMS[idx]; int bad = ps->size != strlen(want) || rs->size != (idx == SLF_SHUTDOWN ? 0u : 1u);
  for (size_t i = 0; !bad && i < ps->size; i++) bad = wasm_valtype_kind(ps->data[i]) != (want[i] == 'I' ? WASM_I64 : WASM_I32);
  if (!bad && rs->size) bad = wasm_valtype_kind(rs->data[0]) != WASM_I32;
  wasm_functype_delete(t);
  if (bad) { snprintf(errbuf, (size_t)errcap, "export %s has wrong signature", nm); return -1; }
  return 0;
}

// export 呼び出し。args は i64 で受け取り、型の表に従って詰める
int slf_call(slf_inst* in, int idx, const int64_t* args, int32_t* ret) {
  wasmtime_val_raw_t raw[8]; const char* p = EXPORT_PARAMS[idx]; size_t np = 0;
  for (; p[np]; np++) { raw[np].i64 = 0; if (p[np] == 'I') raw[np].i64 = args[np]; else raw[np].i32 = (int32_t)args[np]; }
  if (np == 0) raw[0].i64 = 0;
  wasm_trap_t* trap = NULL; in->limit_hit = 0;
  wasmtime_error_t* err = wasmtime_func_call_unchecked(in->ctx, &in->f[idx], raw, np > 1 ? np : 1, &trap);
  if (err) {
    // host 関数が返した trap も error として届くことがある
    take_error(in->msg, sizeof in->msg, err); in->trap_code = -1;
    return in->limit_hit ? SLF_HOST_LIMIT : SLF_ERROR;
  }
  if (trap) {
    wasmtime_trap_code_t code = 0; int has = wasmtime_trap_code(trap, &code);
    take_trap(in->msg, sizeof in->msg, trap);
    if (in->limit_hit) { in->trap_code = -1; return SLF_HOST_LIMIT; }
    in->trap_code = has ? (int)code : -1;
    return has ? SLF_TRAP_CODE : SLF_TRAP_NOCODE;
  }
  *ret = idx == SLF_SHUTDOWN ? 0 : raw[0].i32;
  return SLF_OK;
}

typedef struct slf_limits {
  int64_t memory_bytes;
  uint64_t init_deadline_ticks, init_fuel;
  int64_t host_calls;
  int64_t patches, events;
  uint64_t seed;
  int64_t abi_major;
} slf_limits;

// 失敗すると NULL。*stage: 1 = instantiate の失敗、2 = ABI の major 不一致 (*version に相手の版)、3 = export の不一致、
// 4 = start 関数か abi_version が trap (*version に trap code)、5 = 同じく Scala 例外
slf_inst* slf_inst_new(slf_engine* e, wasmtime_module_t* m, const slf_limits* lim, int32_t* stage, int32_t* version, char* errbuf, int errcap) {
  *stage = 1; *version = 0;
  slf_inst* in = (slf_inst*)calloc(1, sizeof *in);
  if (!in) { set_msg(errbuf, (size_t)errcap, "out of memory", 13); return NULL; }
  in->patch_cap = (int32_t)lim->patches; in->event_cap = (int32_t)lim->events;
  in->patches = (int64_t*)malloc(((size_t)lim->patches + 1) * 4 * sizeof(int64_t));
  in->events = (int64_t*)malloc(((size_t)lim->events + 1) * 4 * sizeof(int64_t));
  in->logs = (int64_t*)malloc(SLF_LOG_CAP * sizeof(int64_t));
  in->host_call_limit = lim->host_calls; in->rng_state = lim->seed;
  if (!in->patches || !in->events || !in->logs) { set_msg(errbuf, (size_t)errcap, "out of memory", 13); slf_inst_free(in); return NULL; }
  in->store = wasmtime_store_new(e->engine, in, NULL);
  in->ctx = wasmtime_store_context(in->store);
  // StoreLimiter と init 用の deadline は必ず設定する (SPEC §5.4)。最初の値は線形メモリと GC ヒープの 1 つずつにかかり、合計には
  // かからない。UI が使うのは GC ヒープだけなので、線形メモリと表は 1 つも持たせない。これで合計が memory_bytes に収まる
  wasmtime_store_limiter(in->store, lim->memory_bytes, /* table_elements */ 0, /* instances */ 1, /* tables */ 0, /* memories */ 0);
  if (e->epoch) wasmtime_context_set_epoch_deadline(in->ctx, lim->init_deadline_ticks);
  if (e->fuel) {
    wasmtime_error_t* fe = wasmtime_context_set_fuel(in->ctx, lim->init_fuel);
    if (fe) { take_error(errbuf, (size_t)errcap, fe); slf_inst_free(in); return NULL; }
  }
  wasm_trap_t* trap = NULL;
  wasmtime_error_t* err = wasmtime_linker_instantiate(e->linker, in->ctx, m, &in->inst, &trap);
  if (err) { take_error(errbuf, (size_t)errcap, err); slf_inst_free(in); return NULL; }
  if (trap) {
    wasmtime_trap_code_t code = 0;
    *stage = wasmtime_trap_code(trap, &code) ? 4 : 5; *version = code;
    take_trap(errbuf, (size_t)errcap, trap); slf_inst_free(in); return NULL;
  }
  // 版の照合は、ほかの export を見るより先に行う (版違いを「export がない」と取り違えないため)
  if (check_export(in, SLF_ABI_VERSION, errbuf, errcap)) { *stage = 3; slf_inst_free(in); return NULL; }
  int64_t none[1] = {0};
  int rc = slf_call(in, SLF_ABI_VERSION, none, version);
  if (rc != SLF_OK) {
    if (rc == SLF_TRAP_CODE || rc == SLF_TRAP_NOCODE) { *stage = rc == SLF_TRAP_CODE ? 4 : 5; *version = in->trap_code; }
    set_msg(errbuf, (size_t)errcap, in->msg, strlen(in->msg)); slf_inst_free(in); return NULL;
  }
  if ((*version >> 16) != (int32_t)lim->abi_major) { *stage = 2; slf_inst_free(in); return NULL; }
  for (int i = 1; i < SLF_EXPORT_COUNT; i++)
    if (check_export(in, i, errbuf, errcap)) { *stage = 3; slf_inst_free(in); return NULL; }
  *stage = 0;
  return in;
}

// ---- 1 フレームの準備と取り出し ----
void slf_frame_arm(slf_engine* e, slf_inst* in, uint64_t deadline_ticks, uint64_t fuel) {
  in->patch_len = 0; in->patch_overflow = 0; in->event_len = 0; in->host_calls = 0;
  if (e->epoch) wasmtime_context_set_epoch_deadline(in->ctx, deadline_ticks);
  if (e->fuel) { wasmtime_error_t* err = wasmtime_context_set_fuel(in->ctx, fuel); if (err) wasmtime_error_delete(err); }
}
int64_t slf_fuel_left(slf_engine* e, slf_inst* in) {
  uint64_t f = 0;
  if (e->fuel) { wasmtime_error_t* err = wasmtime_context_get_fuel(in->ctx, &f); if (err) wasmtime_error_delete(err); }
  return (int64_t)f;
}
const int64_t* slf_patches(slf_inst* in) { return in->patches; }
int32_t slf_patch_len(slf_inst* in) { return in->patch_len; }
int32_t slf_patch_overflow(slf_inst* in) { return in->patch_overflow; }
const int64_t* slf_events(slf_inst* in) { return in->events; }
int32_t slf_event_len(slf_inst* in) { return in->event_len; }
const int64_t* slf_logs(slf_inst* in) { return in->logs; }
int32_t slf_take_logs(slf_inst* in) { int32_t n = in->log_len; in->log_len = 0; return n; }
int32_t slf_subscriptions(slf_inst* in) { return (int32_t)in->subs; }
void slf_set_clock(slf_inst* in, int virtual_clock, int64_t ms) { in->clock_virtual = virtual_clock; in->clock_ms = ms; }
int slf_trap_code(slf_inst* in) { return in->trap_code; }
const char* slf_message(slf_inst* in) { return in->msg; }
