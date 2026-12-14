// solfege-host の wasmtime v51 C API shim (SPEC v0.9 §5.2 / §5.4 / §15)。
//
// - import (emit_patch / emit_event / subscribe_state / now_ms / rng) は unchecked の C 関数で定義し、
//   emit_patch / emit_event は host のフレーム一時バッファに積むだけにする (§5.2)。
// - Scala Native 側は end_frame 後にバッファをまとめて読む。Scala のコールバックは hot path に置かない。
// - export 呼び出しも unchecked (§15.1 A15)。戻り値は状態コードで返し、trap の分類は Scala 側が行う。
// - epoch タイマーは C 側スレッド (§15.1)。
#define _POSIX_C_SOURCE 200809L
#define _DEFAULT_SOURCE
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <wasm.h>
#include <wasmtime.h>

// ---- export 表 (§17 の正本と同じ順) ----
enum {
  SLF_ABI_VERSION, SLF_SET_CONFIG, SLF_INIT, SLF_SHUTDOWN, SLF_BEGIN_FRAME, SLF_EVENT,
  SLF_STATE_BEGIN, SLF_STATE_CHUNK, SLF_STATE_COMMIT, SLF_PUSH_STATE, SLF_END_FRAME, SLF_EXPORT_COUNT
};
static const char* const EXPORT_NAMES[SLF_EXPORT_COUNT] = {
  "solfege_abi_version", "solfege_set_config", "solfege_init", "solfege_shutdown", "solfege_begin_frame",
  "solfege_event", "solfege_state_begin", "solfege_state_chunk", "solfege_state_commit", "solfege_push_state",
  "solfege_end_frame"};
// 引数の型列: 'i' = i32, 'I' = i64。戻り: 'i' = i32, 0 = なし
static const char* const EXPORT_PARAMS[SLF_EXPORT_COUNT] = {
  "", "iI", "", "", "Ii", "iIII", "iii", "IIII", "", "iiIII", ""};
static const char EXPORT_RESULT[SLF_EXPORT_COUNT] = {'i', 'i', 'i', 0, 'i', 'i', 'i', 'i', 'i', 'i', 'i'};

// ---- 呼び出し結果コード ----
#define SLF_OK 0
#define SLF_TRAP_CODE 1    // wasm trap (code あり: epoch / fuel / OOM / 境界外 など)
#define SLF_TRAP_NOCODE 2  // code なし = Scala 例外 (round4 C4)
#define SLF_ERROR 3        // wasmtime_error (trap 以外の失敗)
#define SLF_HOST_LIMIT 4   // host 側上限 (コールバック数 / emit_event 数) で止めた

typedef struct slf_engine {
  wasm_engine_t* engine;
  wasmtime_linker_t* linker;
  int fuel, epoch, epoch_interval_us;
  volatile int run;
  pthread_t th;
} slf_engine;

typedef struct slf_inst {
  wasmtime_store_t* store;
  wasmtime_context_t* ctx;
  wasmtime_instance_t inst;
  wasmtime_func_t f[SLF_EXPORT_COUNT];
  // フレーム一時バッファ (§5.2 トランザクション化: end_frame 正常終了でのみ commit)
  int64_t* patches; int32_t patch_cap, patch_len, patch_overflow;
  int64_t* events;  int32_t event_cap, event_len;
  int64_t host_calls, host_call_limit;
  uint32_t subs;
  int clock_virtual; int64_t clock_ms;
  uint64_t rng_state;
  // 直近の失敗
  int limit_hit; int trap_code; char msg[512];
} slf_inst;

static void set_msg(char* dst, size_t cap, const char* src, size_t n) {
  if (n >= cap) n = cap - 1;
  memcpy(dst, src, n); dst[n] = 0;
}
static void err_to(char* dst, size_t cap, wasmtime_error_t* err) {
  wasm_byte_vec_t m; wasmtime_error_message(err, &m); set_msg(dst, cap, m.data, m.size);
  wasm_byte_vec_delete(&m); wasmtime_error_delete(err);
}

// ---- 時計 / 計測 ----
int64_t slf_now_ns(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return (int64_t)t.tv_sec * 1000000000LL + t.tv_nsec; }
long slf_rss_kb(void) {
  FILE* f = fopen("/proc/self/statm", "r"); long a = 0, b = 0;
  if (f) { if (fscanf(f, "%ld %ld", &a, &b) != 2) b = 0; fclose(f); }
  return b * sysconf(_SC_PAGESIZE) / 1024;
}

// ---- import の実装 (unchecked) ----
static inline slf_inst* inst_of(wasmtime_caller_t* c) { return (slf_inst*)wasmtime_context_get_data(wasmtime_caller_context(c)); }
static wasm_trap_t* host_limit(slf_inst* in, const char* what) {
  in->limit_hit = 1; set_msg(in->msg, sizeof in->msg, what, strlen(what));
  return wasmtime_trap_new(what, strlen(what));
}
static wasm_trap_t* imp_emit_patch(void* env, wasmtime_caller_t* c, wasmtime_val_raw_t* a, size_t n) {
  (void)env; (void)n; slf_inst* in = inst_of(c);
  if (++in->host_calls > in->host_call_limit) return host_limit(in, "solfege: host callback limit per frame");
  if (in->patch_len < in->patch_cap) {
    int64_t* q = in->patches + (size_t)in->patch_len * 4;
    q[0] = a[0].i32; q[1] = a[1].i64; q[2] = a[2].i64; q[3] = a[3].i64; in->patch_len++;
  } else {
    in->patch_overflow++; // ドロップはせず、フレームごと破棄して full 再同期する (§5.2)
  }
  return NULL;
}
static wasm_trap_t* imp_emit_event(void* env, wasmtime_caller_t* c, wasmtime_val_raw_t* a, size_t n) {
  (void)env; (void)n; slf_inst* in = inst_of(c);
  if (++in->host_calls > in->host_call_limit) return host_limit(in, "solfege: host callback limit per frame");
  if (in->event_len >= in->event_cap) return host_limit(in, "solfege: emit_event limit per frame");
  int64_t* q = in->events + (size_t)in->event_len * 4;
  q[0] = a[0].i32; q[1] = a[1].i64; q[2] = a[2].i64; q[3] = a[3].i64; in->event_len++;
  return NULL;
}
static wasm_trap_t* imp_subscribe_state(void* env, wasmtime_caller_t* c, wasmtime_val_raw_t* a, size_t n) {
  (void)env; (void)n; slf_inst* in = inst_of(c);
  int32_t t = a[0].i32; if (t >= 0 && t < 32) in->subs |= (1u << t);
  a[0].i32 = (int32_t)in->subs; return NULL;
}
static wasm_trap_t* imp_now_ms(void* env, wasmtime_caller_t* c, wasmtime_val_raw_t* a, size_t n) {
  (void)env; (void)n; slf_inst* in = inst_of(c);
  a[0].i64 = in->clock_virtual ? in->clock_ms : slf_now_ns() / 1000000LL; return NULL;
}
static wasm_trap_t* imp_rng(void* env, wasmtime_caller_t* c, wasmtime_val_raw_t* a, size_t n) {
  (void)env; (void)n; slf_inst* in = inst_of(c);
  uint64_t z = (in->rng_state += 0x9E3779B97F4A7C15ULL); // splitmix64
  z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ULL; z = (z ^ (z >> 27)) * 0x94D049BB133111EBULL;
  a[0].i64 = (int64_t)(z ^ (z >> 31)); return NULL;
}

static wasm_functype_t* ftype(const char* params, char result) {
  wasm_valtype_t* ps[8]; size_t np = strlen(params);
  for (size_t i = 0; i < np; i++) ps[i] = params[i] == 'I' ? wasm_valtype_new_i64() : wasm_valtype_new_i32();
  wasm_valtype_vec_t pv, rv; wasm_valtype_vec_new(&pv, np, ps);
  if (result) { wasm_valtype_t* r[1] = {result == 'I' ? wasm_valtype_new_i64() : wasm_valtype_new_i32()}; wasm_valtype_vec_new(&rv, 1, r); }
  else wasm_valtype_vec_new_empty(&rv);
  return wasm_functype_new(&pv, &rv);
}

static void* epoch_thread(void* p) {
  slf_engine* e = (slf_engine*)p;
  while (e->run) { usleep(e->epoch_interval_us); wasmtime_engine_increment_epoch(e->engine); }
  return NULL;
}

// ---- engine ----
// probe_off: 0 = 全機能有効。1 = gc 無効、2 = exceptions 無効、3 = tail_call 無効、4 = function_references 無効 (feature probe 用)
static wasm_engine_t* make_engine(int fuel, int epoch, int probe_off) {
  wasm_config_t* cfg = wasm_config_new();
  wasmtime_config_wasm_gc_set(cfg, probe_off != 1);
  wasmtime_config_wasm_function_references_set(cfg, probe_off != 4 && probe_off != 1);
  wasmtime_config_wasm_exceptions_set(cfg, probe_off != 2);
  wasmtime_config_wasm_tail_call_set(cfg, probe_off != 3);
  wasmtime_config_consume_fuel_set(cfg, fuel);
  wasmtime_config_epoch_interruption_set(cfg, epoch);
  return wasm_engine_new_with_config(cfg);
}

slf_engine* slf_engine_new(int fuel, int epoch, int epoch_interval_us, char* errbuf, int errcap) {
  slf_engine* e = calloc(1, sizeof *e);
  e->fuel = fuel; e->epoch = epoch; e->epoch_interval_us = epoch_interval_us > 0 ? epoch_interval_us : 1000;
  e->engine = make_engine(fuel, epoch, 0);
  if (!e->engine) { set_msg(errbuf, errcap, "engine", 6); free(e); return NULL; }
  e->linker = wasmtime_linker_new(e->engine);
  struct { const char* name; const char* p; char r; wasmtime_func_unchecked_callback_t cb; } imps[] = {
    {"emit_patch", "iIII", 0, imp_emit_patch}, {"emit_event", "iIII", 0, imp_emit_event},
    {"subscribe_state", "i", 'i', imp_subscribe_state}, {"now_ms", "", 'I', imp_now_ms}, {"rng", "", 'I', imp_rng}};
  for (size_t i = 0; i < sizeof imps / sizeof imps[0]; i++) {
    wasm_functype_t* t = ftype(imps[i].p, imps[i].r);
    wasmtime_error_t* err = wasmtime_linker_define_func_unchecked(e->linker, "solfege", 7, imps[i].name, strlen(imps[i].name), t, imps[i].cb, NULL, NULL);
    wasm_functype_delete(t);
    if (err) { err_to(errbuf, errcap, err); return NULL; }
  }
  if (epoch) { e->run = 1; pthread_create(&e->th, NULL, epoch_thread, e); }
  return e;
}
void slf_engine_free(slf_engine* e) {
  if (!e) return;
  if (e->epoch) { e->run = 0; pthread_join(e->th, NULL); }
  wasmtime_linker_delete(e->linker); wasm_engine_delete(e->engine); free(e);
}

// 機能を 1 つ切った engine で検証が通らなければ、その機能が必須。戻り値 bit0=gc, bit1=exceptions, bit2=tail_call, bit3=function_references。
// bit31 = 全機能有効でも検証失敗。
int slf_feature_probe(const uint8_t* bytes, size_t len) {
  int mask = 0;
  wasm_engine_t* full = make_engine(0, 0, 0);
  wasmtime_error_t* err = wasmtime_module_validate(full, bytes, len);
  if (err) { wasmtime_error_delete(err); mask |= (int)(1u << 31); }
  wasm_engine_delete(full);
  for (int k = 1; k <= 4; k++) {
    wasm_engine_t* e = make_engine(0, 0, k);
    err = wasmtime_module_validate(e, bytes, len);
    if (err) { wasmtime_error_delete(err); mask |= 1 << (k - 1); }
    wasm_engine_delete(e);
  }
  return mask;
}

// ---- module ----
wasmtime_module_t* slf_module_compile(slf_engine* e, const uint8_t* bytes, size_t len, char* errbuf, int errcap) {
  wasmtime_module_t* m = NULL; wasmtime_error_t* err = wasmtime_module_new(e->engine, bytes, len, &m);
  if (err) { err_to(errbuf, errcap, err); return NULL; }
  return m;
}
// .cwasm 化。*out は malloc されたバッファ (slf_bytes_free で解放)
int slf_module_serialize(wasmtime_module_t* m, uint8_t** out, size_t* outlen, char* errbuf, int errcap) {
  wasm_byte_vec_t v; wasmtime_error_t* err = wasmtime_module_serialize(m, &v);
  if (err) { err_to(errbuf, errcap, err); return -1; }
  *out = malloc(v.size); memcpy(*out, v.data, v.size); *outlen = v.size; wasm_byte_vec_delete(&v); return 0;
}
void slf_bytes_free(uint8_t* p) { free(p); }
wasmtime_module_t* slf_module_deserialize(slf_engine* e, const uint8_t* bytes, size_t len, char* errbuf, int errcap) {
  wasmtime_module_t* m = NULL; wasmtime_error_t* err = wasmtime_module_deserialize(e->engine, bytes, len, &m);
  if (err) { err_to(errbuf, errcap, err); return NULL; }
  return m;
}
void slf_module_free(wasmtime_module_t* m) { if (m) wasmtime_module_delete(m); }

// ---- instance ----
static int check_export(slf_inst* in, int idx, char* errbuf, int errcap) {
  wasmtime_extern_t ex; const char* nm = EXPORT_NAMES[idx];
  if (!wasmtime_instance_export_get(in->ctx, &in->inst, nm, strlen(nm), &ex) || ex.kind != WASMTIME_EXTERN_FUNC) {
    snprintf(errbuf, errcap, "missing export %s", nm); return -1;
  }
  in->f[idx] = ex.of.func;
  wasm_functype_t* t = wasmtime_func_type(in->ctx, &ex.of.func);
  const wasm_valtype_vec_t* ps = wasm_functype_params(t); const wasm_valtype_vec_t* rs = wasm_functype_results(t);
  const char* want = EXPORT_PARAMS[idx]; int bad = ps->size != strlen(want) || rs->size != (EXPORT_RESULT[idx] ? 1u : 0u);
  for (size_t i = 0; !bad && i < ps->size; i++) bad = wasm_valtype_kind(ps->data[i]) != (want[i] == 'I' ? WASM_I64 : WASM_I32);
  if (!bad && rs->size) bad = wasm_valtype_kind(rs->data[0]) != WASM_I32;
  wasm_functype_delete(t);
  if (bad) { snprintf(errbuf, errcap, "export %s has wrong signature", nm); return -1; }
  return 0;
}

// 失敗時 NULL。*stage: 1 = instantiate (start 関数含む) 失敗、2 = export 不一致
slf_inst* slf_inst_new(slf_engine* e, wasmtime_module_t* m, int64_t mem_limit, uint64_t init_deadline_ticks, uint64_t init_fuel,
                       int32_t patch_cap, int32_t event_cap, int64_t host_call_limit, uint64_t seed,
                       int* stage, char* errbuf, int errcap) {
  slf_inst* in = calloc(1, sizeof *in);
  in->patch_cap = patch_cap; in->patches = malloc((size_t)patch_cap * 4 * sizeof(int64_t));
  in->event_cap = event_cap; in->events = malloc((size_t)(event_cap > 0 ? event_cap : 1) * 4 * sizeof(int64_t));
  in->host_call_limit = host_call_limit; in->rng_state = seed;
  in->store = wasmtime_store_new(e->engine, in, NULL);
  in->ctx = wasmtime_store_context(in->store);
  if (mem_limit > 0) wasmtime_store_limiter(in->store, mem_limit, -1, -1, -1, -1); // StoreLimiter 必須 (§5.4)
  if (e->epoch) wasmtime_context_set_epoch_deadline(in->ctx, init_deadline_ticks);  // init deadline 必須 (§5.4)
  if (e->fuel) wasmtime_context_set_fuel(in->ctx, init_fuel);
  wasm_trap_t* trap = NULL;
  wasmtime_error_t* err = wasmtime_linker_instantiate(e->linker, in->ctx, m, &in->inst, &trap);
  *stage = 0;
  if (err || trap) {
    *stage = 1;
    if (err) err_to(errbuf, errcap, err);
    else { wasm_byte_vec_t msg; wasm_trap_message(trap, &msg); set_msg(errbuf, errcap, msg.data, msg.size); wasm_byte_vec_delete(&msg); wasm_trap_delete(trap); }
    wasmtime_store_delete(in->store); free(in->patches); free(in->events); free(in); return NULL;
  }
  for (int i = 0; i < SLF_EXPORT_COUNT; i++) {
    if (check_export(in, i, errbuf, errcap)) {
      *stage = 2; wasmtime_store_delete(in->store); free(in->patches); free(in->events); free(in); return NULL;
    }
  }
  return in;
}
void slf_inst_free(slf_inst* in) {
  if (!in) return;
  wasmtime_store_delete(in->store); free(in->patches); free(in->events); free(in);
}
// export が 1 つでも欠けたら slf_inst_new は失敗するが、abi_version だけは先に確かめたい (AbiMismatch を区別する)。
// 戻り: 0 = 取得、-1 = export なし、それ以外は呼び出し結果コード + 100
int slf_probe_abi_version(slf_engine* e, wasmtime_module_t* m, int64_t mem_limit, uint64_t init_deadline_ticks, uint64_t init_fuel,
                          int32_t* version, char* errbuf, int errcap) {
  slf_inst tmp; memset(&tmp, 0, sizeof tmp);
  tmp.patch_cap = 0; tmp.event_cap = 0; tmp.host_call_limit = 0;
  tmp.store = wasmtime_store_new(e->engine, &tmp, NULL); tmp.ctx = wasmtime_store_context(tmp.store);
  if (mem_limit > 0) wasmtime_store_limiter(tmp.store, mem_limit, -1, -1, -1, -1);
  if (e->epoch) wasmtime_context_set_epoch_deadline(tmp.ctx, init_deadline_ticks);
  if (e->fuel) wasmtime_context_set_fuel(tmp.ctx, init_fuel);
  wasm_trap_t* trap = NULL; int rc = 0;
  wasmtime_error_t* err = wasmtime_linker_instantiate(e->linker, tmp.ctx, m, &tmp.inst, &trap);
  if (err || trap) {
    if (err) err_to(errbuf, errcap, err); else { wasm_byte_vec_t msg; wasm_trap_message(trap, &msg); set_msg(errbuf, errcap, msg.data, msg.size); wasm_byte_vec_delete(&msg); wasm_trap_delete(trap); }
    wasmtime_store_delete(tmp.store); return 101;
  }
  wasmtime_extern_t ex;
  if (!wasmtime_instance_export_get(tmp.ctx, &tmp.inst, EXPORT_NAMES[0], strlen(EXPORT_NAMES[0]), &ex) || ex.kind != WASMTIME_EXTERN_FUNC) {
    snprintf(errbuf, errcap, "missing export %s", EXPORT_NAMES[0]); wasmtime_store_delete(tmp.store); return -1;
  }
  wasmtime_val_raw_t r[1]; r[0].i64 = 0;
  err = wasmtime_func_call_unchecked(tmp.ctx, &ex.of.func, r, 1, &trap);
  if (err || trap) {
    if (err) err_to(errbuf, errcap, err); else { wasm_byte_vec_t msg; wasm_trap_message(trap, &msg); set_msg(errbuf, errcap, msg.data, msg.size); wasm_byte_vec_delete(&msg); wasm_trap_delete(trap); }
    rc = 102;
  } else *version = r[0].i32;
  wasmtime_store_delete(tmp.store);
  return rc;
}

// export 呼び出し。args は i64 で受け取り、型表に従って i32/i64 に詰める。*ret は戻り値 (i32 を符号拡張)。
int slf_call(slf_inst* in, int idx, const int64_t* args, int64_t* ret) {
  wasmtime_val_raw_t raw[8]; const char* p = EXPORT_PARAMS[idx]; size_t np = strlen(p);
  memset(raw, 0, sizeof raw);
  for (size_t i = 0; i < np; i++) { if (p[i] == 'I') raw[i].i64 = args[i]; else raw[i].i32 = (int32_t)args[i]; }
  wasm_trap_t* trap = NULL; in->limit_hit = 0;
  wasmtime_error_t* err = wasmtime_func_call_unchecked(in->ctx, &in->f[idx], raw, np > 1 ? np : 1, &trap);
  if (err) {
    // host 関数が返した trap は wasmtime_error として届くことがある
    err_to(in->msg, sizeof in->msg, err); in->trap_code = -1;
    return in->limit_hit ? SLF_HOST_LIMIT : SLF_ERROR;
  }
  if (trap) {
    wasmtime_trap_code_t code; int has = wasmtime_trap_code(trap, &code);
    wasm_byte_vec_t msg; wasm_trap_message(trap, &msg); set_msg(in->msg, sizeof in->msg, msg.data, msg.size); wasm_byte_vec_delete(&msg);
    wasm_trap_delete(trap);
    if (in->limit_hit) { in->trap_code = -1; return SLF_HOST_LIMIT; }
    in->trap_code = has ? (int)code : -1;
    return has ? SLF_TRAP_CODE : SLF_TRAP_NOCODE;
  }
  if (ret) *ret = EXPORT_RESULT[idx] ? (int64_t)raw[0].i32 : 0;
  return SLF_OK;
}

// ---- 1 フレームの準備・取得 ----
void slf_frame_reset(slf_inst* in) { in->patch_len = 0; in->patch_overflow = 0; in->event_len = 0; in->host_calls = 0; }
void slf_set_deadline(slf_engine* e, slf_inst* in, uint64_t ticks) { if (e->epoch) wasmtime_context_set_epoch_deadline(in->ctx, ticks); }
void slf_set_fuel(slf_engine* e, slf_inst* in, uint64_t fuel) { if (e->fuel) wasmtime_context_set_fuel(in->ctx, fuel); }
uint64_t slf_get_fuel(slf_engine* e, slf_inst* in) { uint64_t f = 0; if (e->fuel) { wasmtime_error_t* err = wasmtime_context_get_fuel(in->ctx, &f); if (err) wasmtime_error_delete(err); } return f; }
const int64_t* slf_patches(slf_inst* in) { return in->patches; }
int32_t slf_patch_len(slf_inst* in) { return in->patch_len; }
int32_t slf_patch_overflow(slf_inst* in) { return in->patch_overflow; }
const int64_t* slf_events(slf_inst* in) { return in->events; }
int32_t slf_event_len(slf_inst* in) { return in->event_len; }
uint32_t slf_subscriptions(slf_inst* in) { return in->subs; }
void slf_set_clock(slf_inst* in, int virtual_clock, int64_t ms) { in->clock_virtual = virtual_clock; in->clock_ms = ms; }
int slf_trap_code(slf_inst* in) { return in->trap_code; }
const char* slf_message(slf_inst* in) { return in->msg; }

// コミット済みパッチの FNV-1a ハッシュ (決定性テスト用、Scala ループを避ける)
uint64_t slf_patch_hash(slf_inst* in, uint64_t h) {
  const uint8_t* p = (const uint8_t*)in->patches; size_t n = (size_t)in->patch_len * 4 * sizeof(int64_t);
  if (h == 0) h = 1469598103934665603ULL;
  for (size_t i = 0; i < n; i++) { h ^= p[i]; h *= 1099511628211ULL; }
  return h;
}
