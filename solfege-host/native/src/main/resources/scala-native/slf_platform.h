// OS ごとの差を吸収する層 (時計・スレッド・一定間隔の待ち)。Linux x64 と Windows x64 のみ (SPEC §10)。
#ifndef SLF_PLATFORM_H
#define SLF_PLATFORM_H
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// 単調増加の時計 (ナノ秒)
int64_t slf_now_ns(void);
// プロセスが使っているメモリ (KiB)。増え続けていないかを見るためのもの
int64_t slf_memory_kb(void);

// Scala のヒープに触れない C だけのスレッド (Boehm GC に登録しない)
typedef struct slf_thread slf_thread;
slf_thread* slf_thread_start(void (*body)(void*), void* arg);
void slf_thread_join(slf_thread* t);

// ミリ秒単位で待つ。Windows の既定の粒度 (約 15.6 ms) を避けるため高分解能タイマーを使う
typedef struct slf_sleeper slf_sleeper;
slf_sleeper* slf_sleeper_new(void);
void slf_sleeper_wait_us(slf_sleeper* s, int64_t us);
void slf_sleeper_free(slf_sleeper* s);

#ifdef __cplusplus
}
#endif
#endif
