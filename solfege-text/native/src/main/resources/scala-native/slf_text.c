// solfege-text のフォント処理 (SPEC §7)。整形は HarfBuzz、絵は FreeType。
//
//  - 関数はすべて 1 つのスレッドから呼ぶ。距離の絵 (SDF) だけは 1 字に 0.5〜1 ms かかるので、専用のスレッドで作る
//  - 専用のスレッドは自分の FT_Library と FT_Face だけを使い、Scala のヒープには触れない
//  - 失敗は 0 以外の戻り値で返し、理由は slf_text_error で読む
#include "slf_font_builtin.h"
#include "slf_freetype.h"
#include <freetype/freetype.h>
#include <freetype/ftmm.h>
#include <freetype/ftmodapi.h>
#include <freetype/ftoutln.h>
#include <freetype/internal/ftobjs.h>
#include <hb-ot.h>
#include <hb.h>
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

// ---- FontEngine.scala / GlyphStore.scala と同じ値 ----
#define BUILTIN 256
#define SLOTS 257
#define SDF_SIZE 48  // 距離の絵を描く大きさ (px)
#define SDF_SPREAD 2 // 線の縁から何 px までの距離を持つか

// 字形の単位。1em をこの値にして HarfBuzz に計算させ、Scala へは 1em = 1 の小数で渡す
#define EM 65536

// 距離の絵にすると痩せる字を見分ける境目。濃さの総和がこの割合を下回ったら使わない
#define MIN_INK 0.95f

// ---- 排他とスレッド ----
#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <process.h>
typedef SRWLOCK slf_mutex;
typedef CONDITION_VARIABLE slf_cond;
typedef HANDLE slf_worker_thread;
#define SLF_WORKER unsigned __stdcall
#define mutex_init(m) InitializeSRWLock(m)
#define mutex_lock(m) AcquireSRWLockExclusive(m)
#define mutex_unlock(m) ReleaseSRWLockExclusive(m)
#define mutex_free(m) ((void)(m))
#define cond_init(c) InitializeConditionVariable(c)
#define cond_wait(c, m) SleepConditionVariableSRW(c, m, INFINITE, 0)
#define cond_wake(c) WakeAllConditionVariable(c)
#define cond_free(c) ((void)(c))
static int worker_start(slf_worker_thread* t, unsigned(__stdcall* body)(void*), void* arg) {
  *t = (HANDLE)_beginthreadex(NULL, 0, body, arg, 0, NULL);
  return *t != NULL;
}
static void worker_join(slf_worker_thread t) {
  WaitForSingleObject(t, INFINITE);
  CloseHandle(t);
}
#else
#include <pthread.h>
typedef pthread_mutex_t slf_mutex;
typedef pthread_cond_t slf_cond;
typedef pthread_t slf_worker_thread;
#define SLF_WORKER void*
#define mutex_init(m) pthread_mutex_init(m, NULL)
#define mutex_lock(m) pthread_mutex_lock(m)
#define mutex_unlock(m) pthread_mutex_unlock(m)
#define mutex_free(m) pthread_mutex_destroy(m)
#define cond_init(c) pthread_cond_init(c, NULL)
#define cond_wait(c, m) pthread_cond_wait(c, m)
#define cond_wake(c) pthread_cond_broadcast(c)
#define cond_free(c) pthread_cond_destroy(c)
static int worker_start(slf_worker_thread* t, void* (*body)(void*), void* arg) {
  return pthread_create(t, NULL, body, arg) == 0;
}
static void worker_join(slf_worker_thread t) {
  pthread_join(t, NULL);
}
#endif

typedef struct slf_font {
  uint8_t* data; // フォントファイルの写し。hb と FreeType が読み続ける
  hb_font_t* hb;
  FT_Face face;     // 呼び出し側のスレッド用
  FT_Face sdf_face; // 距離の絵を作るスレッド用
  FT_F26Dot6 size;  // face に設定してある大きさ
} slf_font;

typedef struct slf_job {
  int32_t font, glyph;
} slf_job;

typedef struct slf_sdf {
  struct slf_sdf* next;
  int32_t font, glyph, usable;
  int32_t w, h, left, top;
  uint8_t px[];
} slf_sdf;

typedef struct slf_text {
  struct FT_MemoryRec_ memory;
  FT_Library lib;
  FT_Library sdf_lib;
  slf_font fonts[SLOTS];
  hb_buffer_t* buffer;
  hb_language_t language;
  // 直前に渡した絵
  const uint8_t* px;
  int32_t px_w, px_h, px_pitch;
  slf_sdf* taken;
  // ---- ここから下は lock で守る ----
  slf_mutex lock;
  slf_cond wake; // 仕事が来た / 終わる
  slf_cond idle; // 仕事が 1 つ終わった
  slf_job* jobs; // 輪の形の待ち行列
  int32_t job_head, job_count, job_cap;
  slf_sdf *first, *last; // できあがった絵
  int32_t ready;         // その数。ロックを取らずに読む
  int32_t busy, quit, started;
  slf_worker_thread worker;
  char error[160];
} slf_text;

static int slf_text_fail(slf_text* t, const char* what) {
  snprintf(t->error, sizeof t->error, "%s", what);
  return 1;
}

const char* slf_text_error(const slf_text* t) {
  return t->error;
}

// ---- FreeType の用意 ----
static void* ft_alloc(FT_Memory m, long size) {
  (void)m;
  return malloc((size_t)size);
}
static void ft_free(FT_Memory m, void* p) {
  (void)m;
  free(p);
}
static void* ft_realloc(FT_Memory m, long cur, long size, void* p) {
  (void)m;
  (void)cur;
  return realloc(p, (size_t)size);
}

extern const FT_Module_Class autofit_module_class, psaux_module_class, psnames_module_class, pshinter_module_class, sfnt_module_class;
extern const FT_Driver_ClassRec tt_driver_class, cff_driver_class;
extern const FT_Renderer_Class ft_smooth_renderer_class, ft_sdf_renderer_class, ft_bitmap_sdf_renderer_class;

static int slf_library(FT_Memory memory, FT_Library* out) {
  // 並びは FreeType の ftmodule.h と同じ (先に登録したものほど先に試される)
  const FT_Module_Class* const modules[] = {
    &autofit_module_class, &tt_driver_class.root, &cff_driver_class.root, &psaux_module_class, &psnames_module_class,
    &pshinter_module_class, &sfnt_module_class, &ft_smooth_renderer_class.root, &ft_sdf_renderer_class.root,
    &ft_bitmap_sdf_renderer_class.root};
  if (FT_New_Library(memory, out)) return 1;
  for (size_t i = 0; i < sizeof modules / sizeof *modules; i++)
    if (FT_Add_Module(*out, modules[i])) return 1;
  const FT_Int spread = SDF_SPREAD;
  return FT_Property_Set(*out, "bsdf", "spread", &spread) != 0;
}

// ---- フォント ----
static void slf_font_free(slf_font* f) {
  if (f->hb) hb_font_destroy(f->hb);
  if (f->face) FT_Done_Face(f->face);
  if (f->sdf_face) FT_Done_Face(f->sdf_face);
  free(f->data);
  memset(f, 0, sizeof *f);
}

// 可変フォントなら太さを合わせる。軸の範囲を外れた値は端に寄せる
static int slf_font_weight(FT_Library lib, FT_Face face, int32_t weight, hb_font_t* hb) {
  if (!FT_HAS_MULTIPLE_MASTERS(face)) return 0;
  FT_MM_Var* mm = NULL;
  if (FT_Get_MM_Var(face, &mm)) return 1;
  FT_Fixed at[T1_MAX_MM_AXIS * 4];
  hb_variation_t set[T1_MAX_MM_AXIS * 4];
  FT_UInt n = mm->num_axis;
  int bad = n > sizeof at / sizeof *at;
  if (!bad) {
    for (FT_UInt i = 0; i < n; i++) {
      const FT_Var_Axis* a = &mm->axis[i];
      at[i] = a->def;
      if (a->tag == FT_MAKE_TAG('w', 'g', 'h', 't')) {
        const FT_Fixed w = (FT_Fixed)weight * 65536;
        at[i] = w < a->minimum ? a->minimum : w > a->maximum ? a->maximum : w;
      }
      set[i].tag = (hb_tag_t)a->tag;
      set[i].value = (float)at[i] / 65536.0f;
    }
    bad = FT_Set_Var_Design_Coordinates(face, n, at) != 0;
    if (!bad && hb) hb_font_set_variations(hb, set, n);
  }
  FT_Done_MM_Var(lib, mm);
  return bad;
}

// data は f が持ち主になる
static const char* slf_font_open(slf_text* t, slf_font* f, uint8_t* owned, const uint8_t* data, int32_t size, int32_t weight) {
  f->data = owned;
  if (FT_New_Memory_Face(t->lib, data, size, 0, &f->face) || !FT_IS_SCALABLE(f->face) || f->face->units_per_EM == 0)
    return "TrueType / OpenType のフォントとして読めません";
  if (FT_New_Memory_Face(t->sdf_lib, data, size, 0, &f->sdf_face)) return "フォントを開けません";
  hb_blob_t* blob = hb_blob_create((const char*)data, (unsigned)size, HB_MEMORY_MODE_READONLY, NULL, NULL);
  hb_face_t* face = hb_face_create(blob, 0);
  hb_blob_destroy(blob);
  f->hb = hb_font_create(face);
  hb_face_destroy(face);
  hb_font_set_scale(f->hb, EM, EM);
  if (slf_font_weight(t->lib, f->face, weight, f->hb) || slf_font_weight(t->sdf_lib, f->sdf_face, weight, NULL))
    return "可変フォントの太さを設定できません";
  if (FT_Set_Char_Size(f->sdf_face, 0, SDF_SIZE * 64, 72, 72)) return "フォントの大きさを設定できません";
  return NULL;
}

static void slf_font_metrics(const slf_font* f, float* out) {
  const float em = (float)f->face->units_per_EM;
  out[0] = (float)f->face->ascender / em;
  out[1] = (float)-f->face->descender / em;
  out[2] = (float)(f->face->height - f->face->ascender + f->face->descender) / em;
  if (out[2] < 0.0f) out[2] = 0.0f;
}

// ---- 距離の絵 ----
static slf_sdf* slf_sdf_make(FT_Face face, slf_job job) {
  slf_sdf* r = NULL;
  FT_GlyphSlot slot = face->glyph;
  int ok = !FT_Load_Glyph(face, (FT_UInt)job.glyph, FT_LOAD_NO_HINTING | FT_LOAD_NO_BITMAP) &&
           slot->format == FT_GLYPH_FORMAT_OUTLINE && !FT_Render_Glyph(slot, FT_RENDER_MODE_NORMAL);
  double ink = 0;
  if (ok) {
    const FT_Bitmap* b = &slot->bitmap;
    for (unsigned y = 0; y < b->rows; y++)
      for (unsigned x = 0; x < b->width; x++) ink += b->buffer[(ptrdiff_t)y * b->pitch + x];
    ink /= 255;
    // 描いた絵から縁までの距離を測る (輪郭から直接作る "sdf" は、輪郭が重なった字で壊れる)
    if (b->width > 0 && b->rows > 0) ok = !FT_Render_Glyph(slot, FT_RENDER_MODE_SDF);
  }
  const int32_t w = ok ? (int32_t)slot->bitmap.width : 0, h = ok ? (int32_t)slot->bitmap.rows : 0;
  r = malloc(sizeof *r + (size_t)w * (size_t)h);
  if (!r) return NULL;
  *r = (slf_sdf){.font = job.font, .glyph = job.glyph, .usable = ok, .w = w, .h = h, .left = slot->bitmap_left, .top = slot->bitmap_top};
  for (int32_t y = 0; y < h; y++) memcpy(r->px + (size_t)y * (size_t)w, slot->bitmap.buffer + (ptrdiff_t)y * slot->bitmap.pitch, (size_t)w);
  // 細い線は、画素の境目に来たときにいちばん痩せる。半画素ずらして描いた濃さの総和を、もとの絵と比べる
  if (ok && ink >= 20) {
    double sum = 0;
    for (int32_t y = -1; y < h; y++)
      for (int32_t x = -1; x < w; x++) {
        int v = 0;
        for (int k = 0; k < 4; k++) {
          const int32_t px = x + (k & 1), py = y + (k >> 1);
          if (px >= 0 && px < w && py >= 0 && py < h) v += r->px[(size_t)py * (size_t)w + (size_t)px];
        }
        const float a = ((float)v / 4.0f - 128.0f) / 127.0f * SDF_SPREAD + 0.5f;
        sum += a < 0.0f ? 0.0f : a > 1.0f ? 1.0f : a;
      }
    r->usable = sum >= ink * MIN_INK;
  }
  return r;
}

static SLF_WORKER slf_sdf_worker(void* arg) {
  slf_text* t = arg;
  mutex_lock(&t->lock);
  for (;;) {
    while (!t->quit && t->job_count == 0) cond_wait(&t->wake, &t->lock);
    if (t->quit) break;
    const slf_job job = t->jobs[t->job_head];
    t->job_head = (t->job_head + 1) % t->job_cap;
    t->job_count--;
    t->busy = 1;
    FT_Face face = t->fonts[job.font].sdf_face;
    mutex_unlock(&t->lock);
    slf_sdf* r = slf_sdf_make(face, job);
    mutex_lock(&t->lock);
    if (r) {
      if (t->last) t->last->next = r;
      else t->first = r;
      t->last = r;
      __atomic_store_n(&t->ready, t->ready + 1, __ATOMIC_RELEASE);
    }
    t->busy = 0;
    cond_wake(&t->idle);
  }
  mutex_unlock(&t->lock);
  return 0;
}

// ---- 公開する関数 ----
void slf_text_free(slf_text* t) {
  if (!t) return;
  if (t->started) {
    mutex_lock(&t->lock);
    t->quit = 1;
    cond_wake(&t->wake);
    mutex_unlock(&t->lock);
    worker_join(t->worker);
  }
  for (slf_sdf* r = t->first; r;) {
    slf_sdf* next = r->next;
    free(r);
    r = next;
  }
  free(t->taken);
  free(t->jobs);
  for (int i = 0; i < SLOTS; i++) slf_font_free(&t->fonts[i]);
  if (t->buffer) hb_buffer_destroy(t->buffer);
  if (t->lib) FT_Done_Library(t->lib);
  if (t->sdf_lib) FT_Done_Library(t->sdf_lib);
  cond_free(&t->idle);
  cond_free(&t->wake);
  mutex_free(&t->lock);
  free(t);
}

slf_text* slf_text_new(char* errbuf, int32_t errcap) {
  slf_text* t = calloc(1, sizeof *t);
  if (!t) {
    snprintf(errbuf, (size_t)errcap, "メモリが足りません");
    return NULL;
  }
  mutex_init(&t->lock);
  cond_init(&t->wake);
  cond_init(&t->idle);
  t->memory = (struct FT_MemoryRec_){.alloc = ft_alloc, .free = ft_free, .realloc = ft_realloc};
  t->language = hb_language_from_string("ja", -1);
  t->buffer = hb_buffer_create();
  const char* bad = NULL;
  if (slf_library(&t->memory, &t->lib) || slf_library(&t->memory, &t->sdf_lib) || !hb_buffer_allocation_successful(t->buffer))
    bad = "FreeType / HarfBuzz を初期化できません";
  else bad = slf_font_open(t, &t->fonts[BUILTIN], NULL, slf_font_builtin, (int32_t)sizeof slf_font_builtin, 400);
  if (bad) {
    snprintf(errbuf, (size_t)errcap, "%s", bad);
    slf_text_free(t);
    return NULL;
  }
  return t;
}

void slf_text_metrics(const slf_text* t, int32_t font, float* out) {
  slf_font_metrics(&t->fonts[font], out);
}

// 失敗したときは、前のフォントをそのまま残す
int32_t slf_text_load(slf_text* t, int32_t font, const uint8_t* data, int32_t size, int32_t weight) {
  uint8_t* copy = malloc((size_t)size);
  if (!copy) return slf_text_fail(t, "メモリが足りません");
  memcpy(copy, data, (size_t)size);
  // 専用のスレッドの FT_Library にも触るので、手が空くまで待ってから、止めたまま差し替える
  mutex_lock(&t->lock);
  while (t->busy) cond_wait(&t->idle, &t->lock);
  slf_font f = {0};
  const char* bad = slf_font_open(t, &f, copy, copy, size, weight);
  if (bad) slf_font_free(&f);
  else {
    // 前のフォントに頼んだ仕事と、できあがった絵を捨てる
    int32_t kept = 0;
    for (int32_t i = 0; i < t->job_count; i++) {
      const slf_job j = t->jobs[(t->job_head + i) % t->job_cap];
      if (j.font != font) t->jobs[(t->job_head + kept++) % t->job_cap] = j;
    }
    t->job_count = kept;
    slf_sdf** at = &t->first;
    t->last = NULL;
    while (*at) {
      slf_sdf* r = *at;
      if (r->font == font) {
        *at = r->next;
        free(r);
        __atomic_store_n(&t->ready, t->ready - 1, __ATOMIC_RELEASE);
      } else {
        t->last = r;
        at = &r->next;
      }
    }
    slf_font_free(&t->fonts[font]);
    t->fonts[font] = f;
    t->px = NULL; // 直前に描いた絵は、捨てた FT_Face の中にあったかもしれない
    t->px_w = t->px_h = 0;
  }
  mutex_unlock(&t->lock);
  return bad ? slf_text_fail(t, bad) : 0;
}

int32_t slf_text_covers(const slf_text* t, int32_t font, int32_t cp) {
  hb_codepoint_t glyph;
  return hb_font_get_nominal_glyph(t->fonts[font].hb, (hb_codepoint_t)cp, &glyph);
}

int32_t slf_text_script(int32_t cp) {
  return (int32_t)hb_unicode_script(hb_unicode_funcs_get_default(), (hb_codepoint_t)cp);
}

// 戻り値は字形の数。中身は slf_text_glyphs で受け取る
int32_t slf_text_shape(slf_text* t, int32_t font, int32_t script, const uint8_t* text, int32_t length, int32_t from, int32_t until, int32_t ligatures) {
  hb_buffer_t* b = t->buffer;
  hb_buffer_clear_contents(b);
  hb_buffer_set_direction(b, HB_DIRECTION_LTR);
  hb_buffer_set_script(b, (hb_script_t)script);
  hb_buffer_set_language(b, t->language);
  hb_buffer_add_utf8(b, (const char*)text, length, (unsigned)from, until - from);
  unsigned n = 0;
  hb_glyph_info_t* info = hb_buffer_get_glyph_infos(b, &n);
  // 制御文字は、幅のない文字 (復帰) か空白 (タブなど) として扱う
  for (unsigned i = 0; i < n; i++) {
    if (info[i].codepoint == '\r') info[i].codepoint = 0x200b;
    else if (info[i].codepoint < 0x20 || (info[i].codepoint >= 0x7f && info[i].codepoint < 0xa0)) info[i].codepoint = ' ';
  }
  static const hb_feature_t apart[] = {
    {HB_TAG('l', 'i', 'g', 'a'), 0, HB_FEATURE_GLOBAL_START, HB_FEATURE_GLOBAL_END},
    {HB_TAG('c', 'l', 'i', 'g'), 0, HB_FEATURE_GLOBAL_START, HB_FEATURE_GLOBAL_END}};
  hb_shape(t->fonts[font].hb, b, ligatures ? NULL : apart, ligatures ? 0 : 2);
  return (int32_t)hb_buffer_get_length(b);
}

// 直前の slf_text_shape の結果を、それぞれの配列の先頭から書く。長さは 1em = 1
void slf_text_glyphs(slf_text* t, int32_t* glyphs, int32_t* clusters, float* advances, float* dxs, float* dys) {
  unsigned n = 0;
  const hb_glyph_info_t* info = hb_buffer_get_glyph_infos(t->buffer, &n);
  const hb_glyph_position_t* pos = hb_buffer_get_glyph_positions(t->buffer, &n);
  for (unsigned i = 0; i < n; i++) {
    glyphs[i] = (int32_t)info[i].codepoint;
    clusters[i] = (int32_t)info[i].cluster;
    advances[i] = (float)pos[i].x_advance / EM;
    dxs[i] = (float)pos[i].x_offset / EM;
    dys[i] = (float)pos[i].y_offset / EM;
  }
}

// box は 幅, 高さ, 左, 上。描けない字は大きさ 0 にする
void slf_text_render(slf_text* t, int32_t font, int32_t glyph, float size, int32_t phase, int32_t hinted, int32_t* box) {
  slf_font* f = &t->fonts[font];
  memset(box, 0, 4 * sizeof *box);
  t->px_w = t->px_h = 0;
  const FT_F26Dot6 s = (FT_F26Dot6)lroundf(size * 64.0f);
  if (f->size != s) {
    f->size = 0;
    if (FT_Set_Char_Size(f->face, 0, s, 72, 72)) return;
    f->size = s;
  }
  FT_GlyphSlot slot = f->face->glyph;
  if (FT_Load_Glyph(f->face, (FT_UInt)glyph, FT_LOAD_NO_BITMAP | (hinted ? FT_LOAD_TARGET_LIGHT : FT_LOAD_NO_HINTING)) ||
      slot->format != FT_GLYPH_FORMAT_OUTLINE) return;
  if (phase) FT_Outline_Translate(&slot->outline, phase * 16, 0);
  if (FT_Render_Glyph(slot, FT_RENDER_MODE_NORMAL)) return;
  t->px = slot->bitmap.buffer;
  t->px_pitch = slot->bitmap.pitch;
  t->px_w = box[0] = (int32_t)slot->bitmap.width;
  t->px_h = box[1] = (int32_t)slot->bitmap.rows;
  box[2] = slot->bitmap_left;
  box[3] = slot->bitmap_top;
}

int32_t slf_text_request(slf_text* t, int32_t font, int32_t glyph) {
  int32_t rc = 0;
  mutex_lock(&t->lock);
  if (t->job_count == t->job_cap) {
    const int32_t cap = t->job_cap ? t->job_cap * 2 : 256;
    slf_job* jobs = malloc((size_t)cap * sizeof *jobs);
    if (jobs) {
      for (int32_t i = 0; i < t->job_count; i++) jobs[i] = t->jobs[(t->job_head + i) % t->job_cap];
      free(t->jobs);
      t->jobs = jobs;
      t->job_head = 0;
      t->job_cap = cap;
    } else rc = 1;
  }
  if (!rc) {
    t->jobs[(t->job_head + t->job_count++) % t->job_cap] = (slf_job){font, glyph};
    if (!t->started) t->started = worker_start(&t->worker, slf_sdf_worker, t);
    else cond_wake(&t->wake);
  }
  mutex_unlock(&t->lock);
  return rc;
}

// できあがった絵を 1 つ受け取る。out は フォント, 字形, 使えるか, 幅, 高さ, 左, 上。なければ 0 を返す
int32_t slf_text_take(slf_text* t, int32_t* out) {
  if (__atomic_load_n(&t->ready, __ATOMIC_ACQUIRE) == 0) return 0;
  mutex_lock(&t->lock);
  slf_sdf* r = t->first;
  t->first = r->next;
  if (!t->first) t->last = NULL;
  __atomic_store_n(&t->ready, t->ready - 1, __ATOMIC_RELEASE);
  mutex_unlock(&t->lock);
  free(t->taken);
  t->taken = r;
  t->px = r->px;
  t->px_w = t->px_pitch = r->w;
  t->px_h = r->h;
  const int32_t v[7] = {r->font, r->glyph, r->usable, r->w, r->h, r->left, r->top};
  memcpy(out, v, sizeof v);
  return 1;
}

// 直前の slf_text_render か slf_text_take の絵を、1 行 stride バイトで書く
void slf_text_copy(const slf_text* t, uint8_t* dst, int32_t stride) {
  for (int32_t y = 0; y < t->px_h; y++) memcpy(dst + (ptrdiff_t)y * stride, t->px + (ptrdiff_t)y * t->px_pitch, (size_t)t->px_w);
}
