#ifndef _WIN32
#define _POSIX_C_SOURCE 200809L
#define _DEFAULT_SOURCE
#endif
#include "slf_platform.h"
#include <stdio.h>
#include <stdlib.h>

#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
// psapi.h は windows.h の後
#include <psapi.h>
#include <timeapi.h>

int64_t slf_now_ns(void) {
  static LARGE_INTEGER freq; // 初回だけ書く。値は起動中ずっと同じなので競合しても害はない
  LARGE_INTEGER t;
  if (!freq.QuadPart) QueryPerformanceFrequency(&freq);
  QueryPerformanceCounter(&t);
  return (t.QuadPart / freq.QuadPart) * 1000000000LL + (t.QuadPart % freq.QuadPart) * 1000000000LL / freq.QuadPart;
}
// 確保量 (private bytes)。ワーキングセットは、プログラムが何もしなくても OS が縮めるので使えない
int64_t slf_memory_kb(void) {
  PROCESS_MEMORY_COUNTERS_EX c;
  return GetProcessMemoryInfo(GetCurrentProcess(), (PROCESS_MEMORY_COUNTERS*)&c, sizeof c) ? (int64_t)(c.PrivateUsage / 1024) : 0;
}

struct slf_thread { HANDLE h; void (*body)(void*); void* arg; };
static DWORD WINAPI thread_main(LPVOID p) { slf_thread* t = (slf_thread*)p; t->body(t->arg); return 0; }
slf_thread* slf_thread_start(void (*body)(void*), void* arg) {
  slf_thread* t = (slf_thread*)calloc(1, sizeof *t);
  if (!t) return NULL;
  t->body = body; t->arg = arg;
  t->h = CreateThread(NULL, 0, thread_main, t, 0, NULL);
  if (!t->h) { free(t); return NULL; }
  return t;
}
void slf_thread_join(slf_thread* t) {
  if (!t) return;
  WaitForSingleObject(t->h, INFINITE); CloseHandle(t->h); free(t);
}

#ifndef CREATE_WAITABLE_TIMER_HIGH_RESOLUTION
#define CREATE_WAITABLE_TIMER_HIGH_RESOLUTION 0x00000002
#endif
struct slf_sleeper { HANDLE timer; int period; };
slf_sleeper* slf_sleeper_new(void) {
  slf_sleeper* s = (slf_sleeper*)calloc(1, sizeof *s);
  if (!s) return NULL;
  // Windows 10 1803 以降。使えなければシステムタイマーの粒度を 1 ms に上げる
  s->timer = CreateWaitableTimerExW(NULL, NULL, CREATE_WAITABLE_TIMER_HIGH_RESOLUTION, TIMER_ALL_ACCESS);
  if (!s->timer) s->period = timeBeginPeriod(1) == TIMERR_NOERROR;
  return s;
}
void slf_sleeper_wait_us(slf_sleeper* s, int64_t us) {
  if (us <= 0) return;
  if (s->timer) {
    LARGE_INTEGER due; due.QuadPart = -us * 10; // 100 ns 単位、負は相対時間
    if (SetWaitableTimer(s->timer, &due, 0, NULL, NULL, FALSE)) { WaitForSingleObject(s->timer, INFINITE); return; }
  }
  Sleep((DWORD)((us + 999) / 1000));
}
void slf_sleeper_free(slf_sleeper* s) {
  if (!s) return;
  if (s->timer) CloseHandle(s->timer);
  if (s->period) timeEndPeriod(1);
  free(s);
}

#else
#include <errno.h>
#include <pthread.h>
#include <time.h>
#include <unistd.h>

int64_t slf_now_ns(void) {
  struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t);
  return (int64_t)t.tv_sec * 1000000000LL + t.tv_nsec;
}
// 自分で確保して使っている量 (匿名メモリ。スワップへ出された分も含む)。
// 常駐量 (RSS) は、実行ファイルや .cwasm のようにファイルから読み直せるページを含み、そこは OS がいつでも手放すので使えない
int64_t slf_memory_kb(void) {
  FILE* f = fopen("/proc/self/status", "r"); char line[256]; long long sum = 0, v;
  if (!f) return 0;
  while (fgets(line, sizeof line, f))
    if (sscanf(line, "RssAnon: %lld", &v) == 1 || sscanf(line, "VmSwap: %lld", &v) == 1) sum += v;
  fclose(f);
  return sum;
}

struct slf_thread { pthread_t th; void (*body)(void*); void* arg; };
static void* thread_main(void* p) { slf_thread* t = (slf_thread*)p; t->body(t->arg); return NULL; }
slf_thread* slf_thread_start(void (*body)(void*), void* arg) {
  slf_thread* t = (slf_thread*)calloc(1, sizeof *t);
  if (!t) return NULL;
  t->body = body; t->arg = arg;
  if (pthread_create(&t->th, NULL, thread_main, t) != 0) { free(t); return NULL; }
  return t;
}
void slf_thread_join(slf_thread* t) {
  if (!t) return;
  pthread_join(t->th, NULL); free(t);
}

struct slf_sleeper { int unused; };
slf_sleeper* slf_sleeper_new(void) { return (slf_sleeper*)calloc(1, sizeof(slf_sleeper)); }
void slf_sleeper_wait_us(slf_sleeper* s, int64_t us) {
  (void)s;
  if (us <= 0) return;
  struct timespec t = {us / 1000000, (us % 1000000) * 1000};
  while (nanosleep(&t, &t) != 0 && errno == EINTR) {}
}
void slf_sleeper_free(slf_sleeper* s) { free(s); }
#endif
