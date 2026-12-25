// examples/bench-game のウィンドウ (examples/i6 の window.c の写しに、描画の名前を答える関数を足したもの)。sokol_app を組み込み、出来事を Scala の関数へ渡す。
//
// sokol_app はふつう main を自分で持つが、ここでは SOKOL_NO_ENTRY で外し、Scala の main から window_run を呼ぶ。
// ウィンドウが閉じて片付けが済むと戻ってくる。
#define _GNU_SOURCE // sokol_app が使う clock_gettime など
#include "slf_sokol.h"
#define SOKOL_APP_IMPL
#define SOKOL_GLUE_IMPL
#define SOKOL_NO_ENTRY
#include "sokol_app.h"
#include "sokol_glue.h"
#include <stdio.h>
#include <stdlib.h> // abort
#include <string.h>

// SappInput.scala と同じ番号
_Static_assert(SAPP_EVENTTYPE_KEY_DOWN == 1 && SAPP_EVENTTYPE_KEY_UP == 2 && SAPP_EVENTTYPE_MOUSE_DOWN == 4 &&
               SAPP_EVENTTYPE_MOUSE_UP == 5 && SAPP_EVENTTYPE_MOUSE_SCROLL == 6 && SAPP_EVENTTYPE_MOUSE_MOVE == 7 &&
               SAPP_EVENTTYPE_MOUSE_ENTER == 8 && SAPP_EVENTTYPE_MOUSE_LEAVE == 9 && SAPP_EVENTTYPE_RESIZED == 14 &&
               SAPP_EVENTTYPE_FOCUSED == 17 && SAPP_EVENTTYPE_UNFOCUSED == 18, "SappInput を sokol_app の番号に合わせること");

typedef void (*window_fn)(void);
typedef void (*window_event_fn)(int32_t kind, int32_t key, int32_t repeat, int32_t button, int32_t mods,
                                float x, float y, float scroll_x, float scroll_y);

static window_event_fn g_event;
static int32_t g_problems;

static void window_log(const char* tag, uint32_t level, uint32_t item, const char* msg, uint32_t line, const char* file, void* user) {
  (void)file; (void)user;
  if (level > 2) return; // 3 = info
#if defined(__linux__)
  if (item == SAPP_LOGITEM_LINUX_X11_QUERY_SYSTEM_DPI_FAILED && strcmp(tag, "sapp") == 0) return; // Xvfb など。96 dpi とみなされるだけ
#endif
  g_problems++;
  fprintf(stderr, "[%s] level %u item %u line %u: %s\n", tag, level, item, line, msg ? msg : "");
  // 0 = panic。sokol は、ロガーを渡すと panic の後も先へ進む (渡さなければ abort する)。進むと壊れた状態のまま動いて落ちるので、
  // sokol の既定と同じく、ここで止める
  if (level == 0) abort();
}

static void window_on_event(const sapp_event* e) {
  g_event((int32_t)e->type, (int32_t)e->key_code, e->key_repeat, (int32_t)e->mouse_button, (int32_t)e->modifiers,
          e->mouse_x, e->mouse_y, e->scroll_x, e->scroll_y);
}

// 0 = ウィンドウを開いて、閉じられるまで遊んだ。1 = X の画面につなげないので、開かなかった
// (Wayland だけのセッションで Xwayland が無いときなど。sokol_app は X11 でしか開けず、つなげないと panic になる)
int32_t window_run(const char* title, int32_t width, int32_t height, window_fn init, window_fn frame, window_fn cleanup, window_event_fn event) {
#if defined(__linux__)
  XInitThreads(); // sokol_app より先に Xlib を呼ぶので、sokol_app と同じく最初に呼んでおく (2 度目は何もしない)
  Display* probe = XOpenDisplay(NULL);
  if (!probe) return 1;
  XCloseDisplay(probe);
#endif
  g_event = event;
  sapp_run(&(sapp_desc){
    .init_cb = init, .frame_cb = frame, .cleanup_cb = cleanup, .event_cb = window_on_event,
    .width = width, .height = height, .window_title = title, .logger.func = window_log});
  return 0;
}

// init の中で呼ぶ。validate = 0 なら sokol の検査を切る (GPU の状態の問い合わせも減るので、遊ぶときは切る)
void window_open_gfx(int32_t validate) {
  sg_setup(&(sg_desc){.environment = sglue_environment(), .logger.func = window_log, .disable_validation = !validate});
}
// cleanup の中で呼ぶ
void window_close_gfx(void) { if (sg_isvalid()) sg_shutdown(); }

int32_t window_width(void) { return sapp_width(); }
int32_t window_height(void) { return sapp_height(); }
// 前のフレームからの時間 (秒)
double window_dt(void) { return sapp_frame_duration(); }
void window_quit(void) { sapp_quit(); }
int32_t window_problems(void) { return g_problems; }

// 0xRRGGBBAA で塗り、ウィンドウに描くレンダーパスを始める。0 なら、このフレームは描く先がない
// (OpenGL と Direct3D 11 では起きない。最小化している間も、sokol_app は前の大きさの描く先を答える)
int32_t window_begin(uint32_t rgba) {
  const sg_swapchain target = sglue_swapchain();
  if (target.invalid) return 0;
  sg_begin_pass(&(sg_pass){
    .action.colors[0] = {.load_action = SG_LOADACTION_CLEAR,
                         .clear_value = {(float)(rgba >> 24) / 255.0f, (float)((rgba >> 16) & 255) / 255.0f,
                                         (float)((rgba >> 8) & 255) / 255.0f, (float)(rgba & 255) / 255.0f}},
    .swapchain = target, .label = "window"});
  return 1;
}
void window_end(void) { sg_end_pass(); }
void window_commit(void) { sg_commit(); }

// 描いている GPU の名前 (llvmpipe でないことを確かめるため)。gfx を開いた後に呼ぶ
#if defined(SOKOL_GLCORE)
const char* window_renderer(void) { const char* r = (const char*)glGetString(GL_RENDERER); return r ? r : "?"; }
const char* window_backend(void) { return "gl"; }
#else
const char* window_renderer(void) { return "?"; }
const char* window_backend(void) { return "d3d11"; }
#endif
