// 検査・計測ランナー用の「画面のないゲーム」。GPU の文脈と sokol を用意し、画面の代わりの画像 1 枚に描いて画素を読み返す。
//
//   Linux:   EGL (surfaceless) + OpenGL 4.3 core。GPU がなければ Mesa の llvmpipe (CPU 描画) になる
//   Windows: Direct3D 11。既定は WARP (CPU 描画)、hardware を指定すると GPU
//
// CPU 描画のドライバは、描画命令を出した時点で頂点の計算まで済ませる。命令を出す費用だけを測るには、Linux で
// GALLIUM_NOOP=1 GALLIUM_THREAD=0 (命令を捨てるドライバ) を使う。データの写しも省かれるので、アップロードの時間は
// ふつうのドライバで見る。GALLIUM_THREAD=0 が要るのは、Mesa 25.2.8 のこのドライバが、転送用の領域を 56 バイトで確保して
// 80 バイトの構造体を書き、落ちることがあるため (docs/increments の I2 の記録)
#define _DEFAULT_SOURCE // setenv
#include "slf_sokol.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int g_w, g_h;
static sg_image g_target;
static sg_view g_view;
static char g_renderer[256];
static char g_log[8192];
static int g_log_count; // 警告以上の件数

static void stage_logger(const char* tag, uint32_t level, uint32_t item, const char* msg, uint32_t line, const char* file, void* user) {
  (void)file; (void)user;
  if (level > 2) return; // 3 = info
  g_log_count++;
  const size_t used = strlen(g_log);
  snprintf(g_log + used, sizeof g_log - used, "[%s] level %u item %u line %u: %s\n", tag, level, item, line, msg ? msg : "");
}

#if defined(SOKOL_D3D11)
#define COBJMACROS
#include <d3d11.h>
#include <dxgi.h>
#pragma comment(lib, "dxguid") // IID_IDXGIDevice

static ID3D11Device* g_dev;
static ID3D11DeviceContext* g_ctx;

static int stage_gpu_open(int hardware, char* err, int cap) {
  const D3D_FEATURE_LEVEL want[] = {D3D_FEATURE_LEVEL_11_1, D3D_FEATURE_LEVEL_11_0};
  D3D_FEATURE_LEVEL got;
  const HRESULT hr = D3D11CreateDevice(NULL, hardware ? D3D_DRIVER_TYPE_HARDWARE : D3D_DRIVER_TYPE_WARP, NULL, 0, want, 2,
                                       D3D11_SDK_VERSION, &g_dev, &got, &g_ctx);
  if (FAILED(hr)) {
    snprintf(err, (size_t)cap, "D3D11CreateDevice 0x%08lx", (unsigned long)hr);
    return 1;
  }
  IDXGIDevice* dxgi = NULL;
  IDXGIAdapter* adapter = NULL;
  DXGI_ADAPTER_DESC desc;
  if (SUCCEEDED(ID3D11Device_QueryInterface(g_dev, &IID_IDXGIDevice, (void**)&dxgi)) &&
      SUCCEEDED(IDXGIDevice_GetAdapter(dxgi, &adapter)) && SUCCEEDED(IDXGIAdapter_GetDesc(adapter, &desc))) {
    char name[128];
    WideCharToMultiByte(CP_UTF8, 0, desc.Description, -1, name, sizeof name, NULL, NULL);
    snprintf(g_renderer, sizeof g_renderer, "%s (Direct3D %d.%d)", name, (int)got >> 12, ((int)got >> 8) & 15);
  }
  if (adapter) IDXGIAdapter_Release(adapter);
  if (dxgi) IDXGIDevice_Release(dxgi);
  return 0;
}

static sg_environment stage_environment(void) {
  return (sg_environment){
    .defaults = {.color_format = SG_PIXELFORMAT_RGBA8, .depth_format = SG_PIXELFORMAT_NONE, .sample_count = 1},
    .d3d11 = {.device = g_dev, .device_context = g_ctx}};
}

static int stage_gpu_read(uint8_t* out) {
  ID3D11Texture2D* src = (ID3D11Texture2D*)sg_d3d11_query_image_info(g_target).tex2d;
  D3D11_TEXTURE2D_DESC d;
  ID3D11Texture2D_GetDesc(src, &d);
  d.Usage = D3D11_USAGE_STAGING;
  d.BindFlags = 0;
  d.CPUAccessFlags = D3D11_CPU_ACCESS_READ;
  d.MiscFlags = 0;
  ID3D11Texture2D* copy = NULL;
  if (FAILED(ID3D11Device_CreateTexture2D(g_dev, &d, NULL, &copy))) return 1;
  ID3D11DeviceContext_CopyResource(g_ctx, (ID3D11Resource*)copy, (ID3D11Resource*)src);
  D3D11_MAPPED_SUBRESOURCE m;
  const HRESULT hr = ID3D11DeviceContext_Map(g_ctx, (ID3D11Resource*)copy, 0, D3D11_MAP_READ, 0, &m);
  if (SUCCEEDED(hr)) {
    for (int y = 0; y < g_h; y++) memcpy(out + (size_t)y * g_w * 4, (const uint8_t*)m.pData + (size_t)y * m.RowPitch, (size_t)g_w * 4);
    ID3D11DeviceContext_Unmap(g_ctx, (ID3D11Resource*)copy, 0);
  }
  ID3D11Texture2D_Release(copy);
  return FAILED(hr);
}

// 出した命令が終わるまで待つ
void stage_finish(void) {
  const D3D11_QUERY_DESC qd = {D3D11_QUERY_EVENT, 0};
  ID3D11Query* q = NULL;
  if (FAILED(ID3D11Device_CreateQuery(g_dev, &qd, &q))) return;
  ID3D11DeviceContext_End(g_ctx, (ID3D11Asynchronous*)q);
  BOOL done = FALSE;
  while (ID3D11DeviceContext_GetData(g_ctx, (ID3D11Asynchronous*)q, &done, sizeof done, 0) == S_FALSE) SwitchToThread();
  ID3D11Query_Release(q);
}

static void stage_gpu_close(void) {
  if (g_ctx) ID3D11DeviceContext_Release(g_ctx);
  if (g_dev) ID3D11Device_Release(g_dev);
  g_ctx = NULL;
  g_dev = NULL;
}

const char* stage_backend(void) { return "d3d11"; }
static int stage_gpu_errors(void) { return 0; }

#else
#define GL_GLEXT_PROTOTYPES
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GL/gl.h>
#include <GL/glext.h>

static EGLDisplay g_dpy;
static EGLContext g_egl;

static int stage_gpu_open(int hardware, char* err, int cap) {
  if (!hardware) setenv("LIBGL_ALWAYS_SOFTWARE", "1", 0);
  const PFNEGLGETPLATFORMDISPLAYEXTPROC get_display = (PFNEGLGETPLATFORMDISPLAYEXTPROC)eglGetProcAddress("eglGetPlatformDisplayEXT");
  g_dpy = get_display ? get_display(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, NULL) : EGL_NO_DISPLAY;
  if (g_dpy == EGL_NO_DISPLAY || !eglInitialize(g_dpy, NULL, NULL) || !eglBindAPI(EGL_OPENGL_API)) {
    snprintf(err, (size_t)cap, "EGL を初期化できません (0x%x)", eglGetError());
    return 1;
  }
  const EGLint want[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_BIT, EGL_NONE};
  EGLConfig cfg;
  EGLint n = 0;
  eglChooseConfig(g_dpy, want, &cfg, 1, &n);
  const EGLint attrs[] = {EGL_CONTEXT_MAJOR_VERSION, 4, EGL_CONTEXT_MINOR_VERSION, 3,
                          EGL_CONTEXT_OPENGL_PROFILE_MASK, EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT, EGL_NONE};
  g_egl = eglCreateContext(g_dpy, n ? cfg : NULL, EGL_NO_CONTEXT, attrs);
  if (g_egl == EGL_NO_CONTEXT || !eglMakeCurrent(g_dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, g_egl)) {
    snprintf(err, (size_t)cap, "OpenGL 4.3 の文脈を作れません (0x%x)", eglGetError());
    return 1;
  }
  snprintf(g_renderer, sizeof g_renderer, "%s (OpenGL %s)", (const char*)glGetString(GL_RENDERER), (const char*)glGetString(GL_VERSION));
  return 0;
}

static sg_environment stage_environment(void) {
  return (sg_environment){.defaults = {.color_format = SG_PIXELFORMAT_RGBA8, .depth_format = SG_PIXELFORMAT_NONE, .sample_count = 1}};
}

static int stage_gpu_read(uint8_t* out) {
  const sg_gl_image_info info = sg_gl_query_image_info(g_target);
  GLuint fbo = 0;
  glGenFramebuffers(1, &fbo);
  glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo);
  glFramebufferTexture2D(GL_READ_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, info.tex[info.active_slot], 0);
  glReadBuffer(GL_COLOR_ATTACHMENT0);
  glPixelStorei(GL_PACK_ALIGNMENT, 1);
  const int ok = glCheckFramebufferStatus(GL_READ_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
  // GL の画像は下の行から始まる。1 行ずつ上下を入れ替えて読む
  for (int y = 0; ok && y < g_h; y++) glReadPixels(0, g_h - 1 - y, g_w, 1, GL_RGBA, GL_UNSIGNED_BYTE, out + (size_t)y * g_w * 4);
  glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
  glDeleteFramebuffers(1, &fbo);
  sg_reset_state_cache();
  return !ok;
}

void stage_finish(void) { glFinish(); }

static void stage_gpu_close(void) {
  // Mesa 25.2.8 の命令を捨てるドライバは、文脈の破棄で自分が実装していない関数 (NULL) を呼んで落ちる。後始末は終了に任せる
  if (g_dpy == EGL_NO_DISPLAY || strncmp(g_renderer, "NOOP", 4) == 0) return;
  eglMakeCurrent(g_dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
  if (g_egl != EGL_NO_CONTEXT) eglDestroyContext(g_dpy, g_egl);
  eglTerminate(g_dpy);
  g_dpy = EGL_NO_DISPLAY;
}

const char* stage_backend(void) { return "gl"; }
static int stage_gpu_errors(void) {
  int n = 0;
  while (glGetError() != GL_NO_ERROR) n++;
  return n;
}
#endif

// validate = 0 なら sokol の検査を切る (計測用)
int32_t stage_open(int32_t w, int32_t h, int32_t hardware, int32_t validate, char* err, int32_t cap) {
  if (stage_gpu_open(hardware, err, cap)) return 1;
  sg_setup(&(sg_desc){.environment = stage_environment(), .logger.func = stage_logger, .disable_validation = !validate});
  if (!sg_isvalid()) {
    snprintf(err, (size_t)cap, "sg_setup に失敗しました: %s", g_log);
    return 1;
  }
  g_w = w;
  g_h = h;
  g_target = sg_make_image(&(sg_image_desc){
    .usage.color_attachment = true, .width = w, .height = h, .pixel_format = SG_PIXELFORMAT_RGBA8, .label = "stage"});
  g_view = sg_make_view(&(sg_view_desc){.color_attachment.image = g_target, .label = "stage"});
  if (sg_query_view_state(g_view) != SG_RESOURCESTATE_VALID) {
    snprintf(err, (size_t)cap, "描画先を作れません: %s", g_log);
    return 1;
  }
  return 0;
}

const char* stage_renderer(void) { return g_renderer; }

// 描画先を rgba (0xRRGGBBAA) で塗り、レンダーパスを始める
void stage_begin(uint32_t rgba) {
  sg_begin_pass(&(sg_pass){
    .action.colors[0] = {.load_action = SG_LOADACTION_CLEAR,
                         .clear_value = {(float)(rgba >> 24) / 255.0f, (float)((rgba >> 16) & 255) / 255.0f,
                                         (float)((rgba >> 8) & 255) / 255.0f, (float)(rgba & 255) / 255.0f}},
    .attachments.colors[0] = g_view, .label = "stage"});
}

void stage_end(void) { sg_end_pass(); }
void stage_commit(void) { sg_commit(); }

// 左上から R, G, B, A の順に読む。0 = 成功
int32_t stage_read(uint8_t* out) { return stage_gpu_read(out); }

// これまでに出た警告とエラーの数 (sokol の報告 + GL のエラー)
int32_t stage_problems(void) {
  g_log_count += stage_gpu_errors();
  return g_log_count;
}
const char* stage_log(void) { return g_log; }
void stage_log_clear(void) {
  g_log[0] = 0;
  g_log_count = 0;
}

void stage_close(void) {
  if (sg_isvalid()) sg_shutdown();
  stage_gpu_close();
}
