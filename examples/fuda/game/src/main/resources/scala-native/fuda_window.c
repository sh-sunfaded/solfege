// 「祓い札」のウィンドウ。sokol_app を組み込み、出来事を Scala の関数へ渡す。
//
// sokol_app はふつう main を自分で持つが、ここでは SOKOL_NO_ENTRY で外し、Scala の main から fuda_run を呼ぶ。
// ウィンドウが閉じて片付けが済むと戻ってくる。
#define _GNU_SOURCE // sokol_app が使う clock_gettime など
#include "slf_sokol.h" // sokol_gfx の宣言。実体は Solfege が持っている
#define SOKOL_APP_IMPL
#define SOKOL_GLUE_IMPL
#define SOKOL_NO_ENTRY
#include "sokol_app.h"
#include "sokol_glue.h"
#include <stdio.h>

typedef void (*fuda_fn)(void);
typedef void (*fuda_event_fn)(int32_t kind, int32_t key, int32_t repeat, int32_t button, int32_t mods,
                              float x, float y, float scroll_x, float scroll_y);

static fuda_event_fn g_event;

static void fuda_log(const char* tag, uint32_t level, uint32_t item, const char* msg, uint32_t line, const char* file, void* user) {
  (void)file; (void)user;
  if (level <= 1) fprintf(stderr, "[%s] level %u item %u line %u: %s\n", tag, level, item, line, msg ? msg : ""); // 0 = panic, 1 = error
}

static void fuda_on_event(const sapp_event* e) {
  g_event((int32_t)e->type, (int32_t)e->key_code, e->key_repeat, (int32_t)e->mouse_button, (int32_t)e->modifiers,
          e->mouse_x, e->mouse_y, e->scroll_x, e->scroll_y);
}

void fuda_run(const char* title, int32_t width, int32_t height, fuda_fn init, fuda_fn frame, fuda_fn cleanup, fuda_event_fn event) {
  g_event = event;
  sapp_run(&(sapp_desc){
    .init_cb = init, .frame_cb = frame, .cleanup_cb = cleanup, .event_cb = fuda_on_event,
    .width = width, .height = height, .window_title = title, .logger.func = fuda_log});
}

void fuda_open_gfx(void) { sg_setup(&(sg_desc){.environment = sglue_environment(), .logger.func = fuda_log}); }
void fuda_close_gfx(void) { if (sg_isvalid()) sg_shutdown(); }

int32_t fuda_width(void) { return sapp_width(); }
int32_t fuda_height(void) { return sapp_height(); }
// 前のフレームからの時間 (秒)
double fuda_dt(void) { return sapp_frame_duration(); }
void fuda_quit(void) { sapp_quit(); }

// 夜の色で塗り、ウィンドウに描くレンダーパスを始める。0 なら、このフレームは描く先がない
int32_t fuda_begin(void) {
  const sg_swapchain target = sglue_swapchain();
  if (target.invalid) return 0;
  sg_begin_pass(&(sg_pass){
    .action.colors[0] = {.load_action = SG_LOADACTION_CLEAR, .clear_value = {0.03f, 0.04f, 0.10f, 1.0f}},
    .swapchain = target});
  return 1;
}
void fuda_end(void) {
  sg_end_pass();
}
void fuda_commit(void) { sg_commit(); }
