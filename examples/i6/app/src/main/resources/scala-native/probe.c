// 本物のウィンドウの検査用。画面に出す直前の絵を読み返し、OS の側から操作を送る。
//
//   Linux:   XTEST。本物のマウスやキーボードと同じ道を通って届く (実際のカーソルも動くので、Xvfb で使うこと)。
//            ウィンドウマネージャのいる画面 (KWin など) でも動くが、XTEST を許すかを聞かれることがある
//   Windows: ウィンドウへのメッセージ。誰も座っていない CI の機械でも届く
//
// sokol_app の実体は examples/i6/game の window.c にある。どの関数も、ウィンドウを開いている間に呼ぶこと。
#include "slf_sokol.h"
#include "sokol_app.h"
#include <stdio.h>
#include <string.h>

#if defined(SOKOL_D3D11)
#define COBJMACROS
#include <windows.h>
#include <d3d11.h>
#include <dxgi.h>
#pragma comment(lib, "dxguid") // IID_ID3D11Texture2D

static LPARAM g_at;
static WPARAM g_held;

static HWND window(void) { return (HWND)sapp_win32_get_hwnd(); }
static ID3D11Device* device(void) { return (ID3D11Device*)sg_d3d11_device(); }

const char* probe_backend(void) { return "d3d11"; }

const char* probe_renderer(void) {
  static char name[128];
  IDXGIDevice* dxgi = NULL;
  IDXGIAdapter* adapter = NULL;
  DXGI_ADAPTER_DESC desc;
  if (SUCCEEDED(ID3D11Device_QueryInterface(device(), &IID_IDXGIDevice, (void**)&dxgi)) &&
      SUCCEEDED(IDXGIDevice_GetAdapter(dxgi, &adapter)) && SUCCEEDED(IDXGIAdapter_GetDesc(adapter, &desc)))
    WideCharToMultiByte(CP_UTF8, 0, desc.Description, -1, name, sizeof name, NULL, NULL);
  if (adapter) IDXGIAdapter_Release(adapter);
  if (dxgi) IDXGIDevice_Release(dxgi);
  return name;
}

int32_t probe_read(uint8_t* out, int32_t w, int32_t h) {
  ID3D11DeviceContext* ctx = (ID3D11DeviceContext*)sg_d3d11_device_context();
  ID3D11Texture2D *src = NULL, *copy = NULL;
  if (FAILED(IDXGISwapChain_GetBuffer((IDXGISwapChain*)sapp_d3d11_get_swap_chain(), 0, &IID_ID3D11Texture2D, (void**)&src))) return 1;
  D3D11_TEXTURE2D_DESC d;
  ID3D11Texture2D_GetDesc(src, &d);
  d.Usage = D3D11_USAGE_STAGING;
  d.BindFlags = 0;
  d.CPUAccessFlags = D3D11_CPU_ACCESS_READ;
  d.MiscFlags = 0;
  int ok = (int32_t)d.Width == w && (int32_t)d.Height == h && d.Format == DXGI_FORMAT_B8G8R8A8_UNORM &&
           SUCCEEDED(ID3D11Device_CreateTexture2D(device(), &d, NULL, &copy));
  D3D11_MAPPED_SUBRESOURCE m;
  if (ok) {
    ID3D11DeviceContext_CopyResource(ctx, (ID3D11Resource*)copy, (ID3D11Resource*)src);
    ok = SUCCEEDED(ID3D11DeviceContext_Map(ctx, (ID3D11Resource*)copy, 0, D3D11_MAP_READ, 0, &m));
  }
  if (ok) {
    for (int32_t y = 0; y < h; y++) {
      const uint8_t* s = (const uint8_t*)m.pData + (size_t)y * m.RowPitch;
      for (int32_t x = 0; x < w; x++, s += 4, out += 4) { out[0] = s[2]; out[1] = s[1]; out[2] = s[0]; out[3] = 255; }
    }
    ID3D11DeviceContext_Unmap(ctx, (ID3D11Resource*)copy, 0);
  }
  if (copy) ID3D11Texture2D_Release(copy);
  ID3D11Texture2D_Release(src);
  return !ok;
}

void probe_move(int32_t x, int32_t y) {
  // メッセージだけだと、本物のカーソルが外にある限り、すぐ「外へ出た」と知らされる。動かせるなら本物も合わせる
  POINT p = {x, y};
  ClientToScreen(window(), &p);
  SetCursorPos(p.x, p.y);
  g_at = MAKELPARAM(x, y);
  PostMessageW(window(), WM_MOUSEMOVE, g_held, g_at);
}
void probe_button(int32_t down) {
  g_held = down ? MK_LBUTTON : 0;
  PostMessageW(window(), down ? WM_LBUTTONDOWN : WM_LBUTTONUP, g_held, g_at);
}
void probe_wheel(int32_t notches) {
  PostMessageW(window(), WM_MOUSEWHEEL, MAKEWPARAM(0, (WORD)(SHORT)(notches * WHEEL_DELTA)), 0);
}
// code は sokol_app の番号。文字は VK_ と同じ
void probe_key(int32_t code, int32_t down) {
  const UINT vk = code == SAPP_KEYCODE_ESCAPE ? VK_ESCAPE : code == SAPP_KEYCODE_ENTER ? VK_RETURN : (UINT)code;
  const UINT scan = MapVirtualKeyW(vk, MAPVK_VK_TO_VSC); // sokol_app はスキャンコードでキーを見分ける
  PostMessageW(window(), down ? WM_KEYDOWN : WM_KEYUP, vk, (LPARAM)(1u | scan << 16 | (down ? 0u : 3u << 30)));
}
void probe_focus(int32_t on) { PostMessageW(window(), on ? WM_SETFOCUS : WM_KILLFOCUS, 0, 0); }
void probe_resize(int32_t w, int32_t h) {
  RECT r = {0, 0, w, h};
  AdjustWindowRectEx(&r, (DWORD)GetWindowLongW(window(), GWL_STYLE), FALSE, (DWORD)GetWindowLongW(window(), GWL_EXSTYLE));
  SetWindowPos(window(), NULL, 0, 0, r.right - r.left, r.bottom - r.top, SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE);
}
// タイトルバーのボタンと同じ
void probe_minimize(int32_t on) {
  if (on) SetFocus(window()); // ボタンを押すときは、ウィンドウが前に出ている
  PostMessageW(window(), WM_SYSCOMMAND, on ? SC_MINIMIZE : SC_RESTORE, 0);
}
int32_t probe_minimized(void) { return IsIconic(window()) != 0; }
void probe_close(void) { PostMessageW(window(), WM_CLOSE, 0, 0); }

#else
#define GL_GLEXT_PROTOTYPES
#include <GL/gl.h>
#include <GL/glext.h>
#include <X11/Xlib.h>
#include <X11/Xutil.h>
#include <X11/Xatom.h>
#include <X11/extensions/XTest.h>
#include <X11/keysym.h>

static Display* display(void) { return (Display*)sapp_x11_get_display(); }
static Window window(void) { return (Window)(uintptr_t)sapp_x11_get_window(); }

const char* probe_backend(void) { return "gl"; }
const char* probe_renderer(void) { return (const char*)glGetString(GL_RENDERER); }

// 左上から R, G, B, A の順に読む。0 = 成功
int32_t probe_read(uint8_t* out, int32_t w, int32_t h) {
  glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
  glReadBuffer(GL_BACK);
  glPixelStorei(GL_PACK_ALIGNMENT, 1);
  // GL の画像は下の行から始まる
  for (int32_t y = 0; y < h; y++) glReadPixels(0, h - 1 - y, w, 1, GL_RGBA, GL_UNSIGNED_BYTE, out + (size_t)y * w * 4);
  for (size_t i = 3; i < (size_t)w * h * 4; i += 4) out[i] = 255; // ウィンドウの不透明度は意味を持たない
  sg_reset_state_cache();
  return glGetError() != GL_NO_ERROR;
}

void probe_move(int32_t x, int32_t y) {
  int rx = 0, ry = 0;
  Window child;
  XTranslateCoordinates(display(), window(), DefaultRootWindow(display()), x, y, &rx, &ry, &child);
  XTestFakeMotionEvent(display(), -1, rx, ry, CurrentTime);
  XFlush(display());
}
void probe_button(int32_t down) {
  XTestFakeButtonEvent(display(), 1, down, CurrentTime);
  XFlush(display());
}
void probe_wheel(int32_t notches) {
  const unsigned button = notches > 0 ? 4 : 5; // X では、ホイールの 1 目盛りがボタン 1 回になる
  for (int32_t i = notches > 0 ? notches : -notches; i > 0; i--) {
    XTestFakeButtonEvent(display(), button, True, CurrentTime);
    XTestFakeButtonEvent(display(), button, False, CurrentTime);
  }
  XFlush(display());
}
// code は sokol_app の番号。文字と空白は keysym と同じ
void probe_key(int32_t code, int32_t down) {
  const KeySym sym = code == SAPP_KEYCODE_ESCAPE ? XK_Escape : code == SAPP_KEYCODE_ENTER ? XK_Return : (KeySym)code;
  XTestFakeKeyEvent(display(), XKeysymToKeycode(display(), sym), down, CurrentTime);
  XFlush(display());
}
// ウィンドウマネージャがいるか (_NET_SUPPORTING_WM_CHECK を出しているか)。Xvfb にはいない
static int has_wm(void) {
  Atom type;
  int format;
  unsigned long n = 0, left;
  unsigned char* data = NULL;
  const Atom check = XInternAtom(display(), "_NET_SUPPORTING_WM_CHECK", False);
  const int ok = XGetWindowProperty(display(), DefaultRootWindow(display()), check, 0, 1, False, XA_WINDOW, &type, &format, &n, &left, &data) == Success &&
                 type == XA_WINDOW && n == 1;
  if (data) XFree(data);
  return ok;
}
// ウィンドウマネージャに、w を前に出してもらう (EWMH の _NET_ACTIVE_WINDOW。2 = 道具からの頼み。KWin はフォーカスを奪う防ぎを当てない)
static void activate(Window w) {
  XEvent e;
  memset(&e, 0, sizeof e);
  e.xclient.type = ClientMessage;
  e.xclient.window = w;
  e.xclient.message_type = XInternAtom(display(), "_NET_ACTIVE_WINDOW", False);
  e.xclient.format = 32;
  e.xclient.data.l[0] = 2;
  e.xclient.data.l[1] = CurrentTime;
  XSendEvent(display(), DefaultRootWindow(display()), False, SubstructureRedirectMask | SubstructureNotifyMask, &e);
}
// フォーカスを移す先にする、小さなウィンドウ。ウィンドウマネージャがいるときだけ作る
static Window g_other;
// ウィンドウマネージャがいないとき (Xvfb) は、自分で XSetInputFocus する。
// いるとき (KWin など) は、クライアントが自分でフォーカスを動かしても通らない。None にしても、すぐ前のウィンドウに戻される。
// そこで、ほかのウィンドウを前に出してもらって外し、自分を前に出してもらって戻す
void probe_focus(int32_t on) {
  if (!has_wm()) {
    XSetInputFocus(display(), on ? window() : None, RevertToNone, CurrentTime);
  } else if (on) {
    activate(window());
    if (g_other) XUnmapWindow(display(), g_other);
  } else {
    if (!g_other) {
      g_other = XCreateSimpleWindow(display(), DefaultRootWindow(display()), 0, 0, 64, 64, 0, 0, 0);
      XStoreName(display(), g_other, "probe: focus");
    }
    XMapRaised(display(), g_other);
    activate(g_other);
  }
  XFlush(display());
}
void probe_resize(int32_t w, int32_t h) {
  XResizeWindow(display(), window(), (unsigned)w, (unsigned)h);
  XFlush(display());
}
// 最小化はウィンドウマネージャの仕事で、Xvfb にはいない
void probe_minimize(int32_t on) { (void)on; }
int32_t probe_minimized(void) { return 0; }
void probe_close(void) {
  if (g_other) {
    XDestroyWindow(display(), g_other);
    g_other = 0;
  }
  XEvent e;
  memset(&e, 0, sizeof e);
  e.xclient.type = ClientMessage;
  e.xclient.window = window();
  e.xclient.message_type = XInternAtom(display(), "WM_PROTOCOLS", False);
  e.xclient.format = 32;
  e.xclient.data.l[0] = (long)XInternAtom(display(), "WM_DELETE_WINDOW", False);
  XSendEvent(display(), window(), False, NoEventMask, &e);
  XFlush(display());
}
#endif
