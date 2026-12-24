// solfege-gfx の描画 (SPEC §6)。Scene が詰めたインスタンスデータを送り、バッチごとに 1 回ずつ描く。
//
//  - 呼ぶ順序は upload (レンダーパスの外) → draw (パスの中) → sg_commit。毎フレーム書き直す頂点バッファ
//    (write_transient) を使うので、画面が変わらないフレームでも upload は要る
//  - 失敗は 0 以外の戻り値で返し、理由は slf_gfx_error で読む。sokol 自身の検査の報告は sg_setup に渡された log に出る
//  - sokol の枠 (sg_desc の image_pool_size など) は、ゲームと分け合っている。使う分は slf_gfx_new ですべて取り、最後まで
//    持ち続ける。足りなければそこで断るので、UI が画像を何枚出しても、途中で足りなくなることがない
#include "slf_sokol.h"
#include "slf_ui.glsl.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

// ---- Scene.scala と同じ並び ----
#define STRIDE_WORDS 14
#define BATCH_WORDS 8
#define KIND_SHAPE 0
#define KIND_TEXT 1
#define ATLAS_SLOTS 256

// ---- GlyphPages.scala と同じ値 ----
#define PAGE_SIZE 1024
#define PAGE_MAX 16

// ---- SokolGfx.scala の PassFormat と同じ値 ----
_Static_assert(SG_PIXELFORMAT_NONE == 1 && SG_PIXELFORMAT_RGBA8 == 23 && SG_PIXELFORMAT_BGRA8 == 28 &&
               SG_PIXELFORMAT_DEPTH == 44 && SG_PIXELFORMAT_DEPTH_STENCIL == 45, "PassFormat を sokol の値に合わせること");

typedef struct slf_texture {
  sg_image image;
  sg_view view;
  int ready;                 // 中身が入っているか
} slf_texture;

// 2 種類のシェーダは、画像とサンプラを同じ番号で受け取る
_Static_assert(VIEW_slf_atlas == VIEW_slf_glyphs && SMP_slf_atlas_sampler == SMP_slf_glyphs_sampler, "slf_ui.glsl の binding をそろえること");

typedef struct slf_gfx {
  sg_shader shape_shader;
  sg_shader text_shader;
  sg_pipeline shape_pipeline;
  sg_pipeline text_pipeline;
  sg_sampler linear;
  sg_buffer instances;
  int32_t capacity;          // instances に入る図形の数。0 なら中身は空
  slf_texture blank;         // 透明な 1 画素。画像を使わない図形と、登録されていない画像に使う
  slf_texture atlases[ATLAS_SLOTS];
  int32_t atlas_count;       // atlases のうち、枠を取った数
  slf_texture glyphs;        // 字形の板 (R8 の配列テクスチャ)。最初の文字が来るまで中身は空
  int32_t glyph_slices;      // その枚数
  sg_buffer staging;         // 板へ送る前に画素を置く所
  size_t staging_size;       // 0 なら中身は空
  int staged;                // 今の sokol フレームで staging から写したか
  int uploaded;              // 今の sokol フレームで upload を済ませたか
  int drawn;                 // 今の sokol フレームで描いたか
  char error[160];
} slf_gfx;

static void slf_gfx_on_commit(void* p) {
  slf_gfx* g = p;
  g->staged = 0;
  g->uploaded = 0;
  g->drawn = 0;
}

static int slf_gfx_fail(slf_gfx* g, const char* what) {
  snprintf(g->error, sizeof g->error, "%s", what);
  return 1;
}

const char* slf_gfx_error(const slf_gfx* g) {
  return g->error;
}

// 枠だけを取る。0 = 成功
static int slf_texture_hold(slf_texture* t) {
  t->image = sg_alloc_image();
  t->view = sg_alloc_view();
  return !t->image.id || !t->view.id;
}

// 中身を捨てる。枠は残る
static void slf_texture_clear(slf_texture* t) {
  t->ready = 0;
  sg_uninit_view(t->view);
  sg_uninit_image(t->image);
}

// 中身を入れ替える。0 = 成功。失敗したら空になる
static int slf_texture_fill(slf_texture* t, const sg_image_desc* desc) {
  slf_texture_clear(t);
  sg_init_image(t->image, desc);
  // できていない画像の view を作ろうとすると、sokol の検査に掛かる
  if (sg_query_image_state(t->image) == SG_RESOURCESTATE_VALID)
    sg_init_view(t->view, &(sg_view_desc){.texture.image = t->image, .label = desc->label});
  t->ready = sg_query_view_state(t->view) == SG_RESOURCESTATE_VALID;
  if (!t->ready) slf_texture_clear(t);
  return !t->ready;
}

static int slf_texture_fill_rgba(slf_texture* t, int w, int h, const void* rgba) {
  return slf_texture_fill(t, &(sg_image_desc){
    .width = w, .height = h, .pixel_format = SG_PIXELFORMAT_RGBA8,
    .data = {.ptr = rgba, .size = (size_t)w * (size_t)h * 4}, .label = "solfege-atlas"});
}

static void slf_texture_free(slf_texture* t) {
  sg_destroy_view(t->view);
  sg_destroy_image(t->image);
}

// バッファを作り直す。枠はそのまま使う。0 = 成功
static int slf_buffer_fill(sg_buffer b, const sg_buffer_desc* desc) {
  sg_uninit_buffer(b);
  sg_init_buffer(b, desc);
  return sg_query_buffer_state(b) != SG_RESOURCESTATE_VALID;
}

void slf_gfx_free(slf_gfx* g) {
  if (!g) return;
  if (sg_isvalid()) {
    sg_remove_commit_listener((sg_commit_listener){.func = slf_gfx_on_commit, .user_data = g});
    for (int i = 0; i < g->atlas_count; i++) slf_texture_free(&g->atlases[i]);
    slf_texture_free(&g->blank);
    slf_texture_free(&g->glyphs);
    sg_destroy_buffer(g->staging);
    sg_destroy_buffer(g->instances);
    sg_destroy_sampler(g->linear);
    sg_destroy_pipeline(g->shape_pipeline);
    sg_destroy_pipeline(g->text_pipeline);
    sg_destroy_shader(g->shape_shader);
    sg_destroy_shader(g->text_shader);
  }
  free(g);
}

static int slf_gfx_reserve(slf_gfx* g, int32_t count) {
  if (count <= g->capacity) return 0;
  int32_t n = g->capacity ? g->capacity : 1024;
  while (n < count) n *= 2;
  g->capacity = 0;
  if (slf_buffer_fill(g->instances, &(sg_buffer_desc){
        .size = (size_t)n * STRIDE_WORDS * 4, .usage = {.vertex_buffer = true, .write_transient = true}, .label = "solfege-instances"}))
    return slf_gfx_fail(g, "頂点バッファを作れません");
  g->capacity = n;
  return 0;
}

// atlases は登録する画像の数 (0 から atlases - 1 までの番号を使える)。形式は描く先のレンダーパスのもので、sg_pixel_format の値。
// 0 は sg_setup に渡された既定
slf_gfx* slf_gfx_new(int32_t atlases, int32_t color_format, int32_t depth_format, int32_t sample_count, char* errbuf, int32_t errcap) {
  if (!sg_isvalid()) {
    snprintf(errbuf, (size_t)errcap, "sg_setup の前です");
    return NULL;
  }
  if (atlases < 0 || atlases > ATLAS_SLOTS) {
    snprintf(errbuf, (size_t)errcap, "画像は %d 枚まで (指定: %d)", ATLAS_SLOTS, atlases);
    return NULL;
  }
  slf_gfx* g = calloc(1, sizeof *g);
  if (!g) {
    snprintf(errbuf, (size_t)errcap, "メモリが足りません");
    return NULL;
  }
  g->instances = sg_alloc_buffer();
  g->staging = sg_alloc_buffer();
  int missing = !g->instances.id || !g->staging.id || slf_texture_hold(&g->blank) || slf_texture_hold(&g->glyphs);
  while (!missing && g->atlas_count < atlases) missing = slf_texture_hold(&g->atlases[g->atlas_count++]);
  if (missing) {
    snprintf(errbuf, (size_t)errcap,
             "sokol の枠が足りません (sg_desc の image_pool_size と view_pool_size には %d、buffer_pool_size には 2 を、ゲームが使う数に足すこと)", atlases + 2);
    slf_gfx_free(g);
    return NULL;
  }
  g->shape_shader = sg_make_shader(slf_shape_shader_desc(sg_query_backend()));
  g->text_shader = sg_make_shader(slf_text_shader_desc(sg_query_backend()));
  // 色は premultiplied。depth は使わず、書かない
  const sg_blend_state over = {
    .enabled = true,
    .src_factor_rgb = SG_BLENDFACTOR_ONE, .dst_factor_rgb = SG_BLENDFACTOR_ONE_MINUS_SRC_ALPHA,
    .src_factor_alpha = SG_BLENDFACTOR_ONE, .dst_factor_alpha = SG_BLENDFACTOR_ONE_MINUS_SRC_ALPHA};
  sg_pipeline_desc desc = {
    .shader = g->shape_shader,
    .layout = {
      .buffers[0] = {.stride = STRIDE_WORDS * 4, .step_func = SG_VERTEXSTEP_PER_INSTANCE},
      .attrs = {
        [ATTR_slf_shape_i_rect] = {.offset = 0, .format = SG_VERTEXFORMAT_FLOAT4},
        [ATTR_slf_shape_i_uv] = {.offset = 16, .format = SG_VERTEXFORMAT_FLOAT4},
        [ATTR_slf_shape_i_fill] = {.offset = 32, .format = SG_VERTEXFORMAT_UBYTE4N},
        [ATTR_slf_shape_i_border] = {.offset = 36, .format = SG_VERTEXFORMAT_UBYTE4N},
        [ATTR_slf_shape_i_param] = {.offset = 40, .format = SG_VERTEXFORMAT_FLOAT4}}},
    .depth = {.pixel_format = (sg_pixel_format)depth_format, .compare = SG_COMPAREFUNC_ALWAYS, .write_enabled = false},
    .colors[0] = {.pixel_format = (sg_pixel_format)color_format, .blend = over},
    .primitive_type = SG_PRIMITIVETYPE_TRIANGLE_STRIP,
    .cull_mode = SG_CULLMODE_NONE,
    .sample_count = sample_count,
    .label = "solfege-shape"};
  g->shape_pipeline = sg_make_pipeline(&desc);
  desc.shader = g->text_shader;
  desc.label = "solfege-text";
  memset(desc.layout.attrs, 0, sizeof desc.layout.attrs);
  desc.layout.attrs[ATTR_slf_text_i_rect] = (sg_vertex_attr_state){.offset = 0, .format = SG_VERTEXFORMAT_FLOAT4};
  desc.layout.attrs[ATTR_slf_text_i_uv] = (sg_vertex_attr_state){.offset = 16, .format = SG_VERTEXFORMAT_FLOAT4};
  desc.layout.attrs[ATTR_slf_text_i_fill] = (sg_vertex_attr_state){.offset = 32, .format = SG_VERTEXFORMAT_UBYTE4N};
  desc.layout.attrs[ATTR_slf_text_i_param] = (sg_vertex_attr_state){.offset = 40, .format = SG_VERTEXFORMAT_FLOAT4};
  g->text_pipeline = sg_make_pipeline(&desc);
  g->linear = sg_make_sampler(&(sg_sampler_desc){
    .min_filter = SG_FILTER_LINEAR, .mag_filter = SG_FILTER_LINEAR,
    .wrap_u = SG_WRAP_CLAMP_TO_EDGE, .wrap_v = SG_WRAP_CLAMP_TO_EDGE, .label = "solfege-linear"});
  static const uint8_t transparent[4] = {0, 0, 0, 0};
  if (slf_texture_fill_rgba(&g->blank, 1, 1, transparent) ||
      sg_query_pipeline_state(g->shape_pipeline) != SG_RESOURCESTATE_VALID ||
      sg_query_pipeline_state(g->text_pipeline) != SG_RESOURCESTATE_VALID ||
      sg_query_sampler_state(g->linear) != SG_RESOURCESTATE_VALID) {
    snprintf(errbuf, (size_t)errcap, "シェーダかパイプラインを作れません (理由は sokol のログ)");
    slf_gfx_free(g);
    return NULL;
  }
  if (slf_gfx_reserve(g, 1)) {
    snprintf(errbuf, (size_t)errcap, "%s", g->error);
    slf_gfx_free(g);
    return NULL;
  }
  if (!sg_add_commit_listener((sg_commit_listener){.func = slf_gfx_on_commit, .user_data = g})) {
    snprintf(errbuf, (size_t)errcap, "sg_add_commit_listener の上限を超えています (sg_desc.max_commit_listeners)");
    slf_gfx_free(g);
    return NULL;
  }
  return g;
}

// 画素は R, G, B, A の順。ここで alpha を掛ける (拡大縮小したときに縁の色がにじまないように)
int32_t slf_gfx_load_atlas(slf_gfx* g, int32_t slot, int32_t w, int32_t h, const uint8_t* rgba) {
  if (slot < 0 || slot >= g->atlas_count) return slf_gfx_fail(g, "画像の番号が、始めに決めた枚数の外です");
  if (sg_query_pass_state() != SG_PASSSTATE_NONE) return slf_gfx_fail(g, "画像の登録はレンダーパスの外で行うこと");
  if (w > sg_query_limits().max_image_size_2d || h > sg_query_limits().max_image_size_2d)
    return slf_gfx_fail(g, "画像がこの GPU の上限より大きい");
  const size_t n = (size_t)w * (size_t)h;
  uint8_t* px = malloc(n * 4);
  if (!px) return slf_gfx_fail(g, "メモリが足りません");
  for (size_t i = 0; i < n; i++) {
    const uint32_t a = rgba[i * 4 + 3];
    for (int k = 0; k < 3; k++) px[i * 4 + k] = (uint8_t)((rgba[i * 4 + k] * a + 127) / 255);
    px[i * 4 + 3] = (uint8_t)a;
  }
  const int failed = slf_texture_fill_rgba(&g->atlases[slot], w, h, px);
  free(px);
  return failed ? slf_gfx_fail(g, "画像を GPU に置けません") : 0;
}

void slf_gfx_unload_atlas(slf_gfx* g, int32_t slot) {
  if (slot >= 0 && slot < g->atlas_count) slf_texture_clear(&g->atlases[slot]);
}

// 字形の板を n 枚にする。作り直したら *fresh を 1 にする (中身は送り直しになる)
static int slf_gfx_reserve_glyphs(slf_gfx* g, int32_t n, int* fresh) {
  if (n <= g->glyph_slices) return 0;
  // 作り直すと全部の板を送り直すことになるので、4 枚で足りなければいきなり上限まで増やす
  const int32_t slices = n <= 4 ? 4 : PAGE_MAX;
  g->glyph_slices = 0;
  if (slf_texture_fill(&g->glyphs, &(sg_image_desc){
        .type = SG_IMAGETYPE_ARRAY, .width = PAGE_SIZE, .height = PAGE_SIZE, .num_slices = slices,
        .pixel_format = SG_PIXELFORMAT_R8, .usage.copy_dst = true, .label = "solfege-glyphs"}))
    return slf_gfx_fail(g, "字形の板を GPU に置けません");
  g->glyph_slices = slices;
  *fresh = 1;
  return 0;
}

// 字形の板のうち、書き換わった行を送る。ranges は板ごとの始まりと終わり。レンダーパスの外で、draw より前に呼ぶ
int32_t slf_gfx_upload_glyphs(slf_gfx* g, int32_t n, const int32_t* ranges, const uint8_t* const* pages) {
  if (sg_query_pass_state() != SG_PASSSTATE_NONE) return slf_gfx_fail(g, "upload はレンダーパスの外で行うこと (endFrame は sg_begin_pass の前に呼ぶ)");
  int fresh = 0;
  if (slf_gfx_reserve_glyphs(g, n, &fresh)) return 1;
  size_t total = 0;
  for (int32_t i = 0; i < n; i++)
    if (fresh || ranges[i * 2] < ranges[i * 2 + 1]) total += (size_t)(fresh ? PAGE_SIZE : ranges[i * 2 + 1] - ranges[i * 2]) * PAGE_SIZE;
  if (total == 0) return 0;
  // 同じフレームでは、写し始めた後の staging に書き足せない。2 度目なら作り直す
  if (total > g->staging_size || g->staged) {
    size_t size = g->staging_size ? g->staging_size : 256 * 1024;
    while (size < total) size *= 2;
    g->staging_size = 0;
    if (slf_buffer_fill(g->staging, &(sg_buffer_desc){
          .size = size, .usage = {.staging_buffer = true, .write_transient = true, .copy_src = true}, .label = "solfege-staging"}))
      return slf_gfx_fail(g, "字形を送るバッファを作れません");
    g->staging_size = size;
  }
  // 書き込みをすべて済ませてから、板へ写す
  for (int step = 0; step < 2; step++) {
    size_t at = 0;
    for (int32_t i = 0; i < n; i++) {
      const int32_t y0 = fresh ? 0 : ranges[i * 2], y1 = fresh ? PAGE_SIZE : ranges[i * 2 + 1];
      if (y0 >= y1) continue;
      const size_t bytes = (size_t)(y1 - y0) * PAGE_SIZE;
      if (step == 0)
        sg_write_buffer_transient(&(sg_write_buffer_desc){
          .src.data = {.ptr = pages[i] + (size_t)y0 * PAGE_SIZE, .size = bytes}, .dst = {.buffer = g->staging, .offset = (int)at}, .size = bytes});
      else
        sg_copy_buffer_to_image(&(sg_copy_buffer_to_image_desc){
          .src = {.buffer = g->staging, .offset = (int)at, .bytes_per_row = PAGE_SIZE, .bytes_per_slice = (int)bytes},
          .dst = {.image = g->glyphs.image, .y = y0, .slice = i}, .size = {.width = PAGE_SIZE, .height = y1 - y0, .num_slices = 1}});
      at += bytes;
    }
  }
  g->staged = 1;
  return 0;
}

int32_t slf_gfx_upload(slf_gfx* g, const int32_t* words, int32_t count) {
  if (sg_query_pass_state() != SG_PASSSTATE_NONE) return slf_gfx_fail(g, "upload はレンダーパスの外で行うこと (endFrame は sg_begin_pass の前に呼ぶ)");
  if (g->drawn) return slf_gfx_fail(g, "このフレームではもう描いています (次の endFrame は sg_commit の後に呼ぶ)");
  if (count > 0) {
    if (slf_gfx_reserve(g, count)) return 1;
    sg_write_buffer_transient(&(sg_write_buffer_desc){
      .src.data = {.ptr = words, .size = (size_t)count * STRIDE_WORDS * 4}, .dst.buffer = g->instances});
  }
  g->uploaded = 1;
  return 0;
}

// 戻り値は描画命令の数。失敗なら負
int32_t slf_gfx_draw(slf_gfx* g, const int32_t* batches, int32_t n, int32_t surface_w, int32_t surface_h, int32_t width, int32_t height) {
  if (n == 0) return 0;
  if (!g->uploaded) return -slf_gfx_fail(g, "このフレームではまだ upload していません (draw は endFrame の後、sg_commit の前に呼ぶ)");
  if (sg_query_pass_state() != SG_PASSSTATE_RENDER) return -slf_gfx_fail(g, "draw は描画用のレンダーパスの中で呼ぶこと");
  g->drawn = 1;
  sg_apply_viewport(0, 0, width, height, true);
  const slf_screen_t screen = {.to_clip = {2.0f / (float)surface_w, -2.0f / (float)surface_h, -1.0f, 1.0f}};
  // UI の論理ピクセルと描画先の画素は、v1 では 1 対 1 (SPEC §1 DPR=1)。違う大きさに描くときだけ拡大縮小になる
  const float sx = (float)width / (float)surface_w, sy = (float)height / (float)surface_h;
  int32_t calls = 0, kind = -1;
  int clip[4] = {-1, -1, -1, -1};
  for (int32_t b = 0; b < n; b++) {
    const int32_t* t = batches + (size_t)b * BATCH_WORDS;
    const int32_t texture = t[1], first = t[2], count = t[3];
    if (count == 0 || (t[0] == KIND_TEXT && !g->glyphs.ready)) continue;
    if (t[0] != kind) {
      kind = t[0];
      sg_apply_pipeline(kind == KIND_TEXT ? g->text_pipeline : g->shape_pipeline);
      sg_apply_uniforms(UB_slf_screen, &SG_RANGE(screen));
    }
    if (memcmp(clip, t + 4, sizeof clip) != 0) {
      memcpy(clip, t + 4, sizeof clip);
      sg_apply_scissor_rectf((float)clip[0] * sx, (float)clip[1] * sy, (float)clip[2] * sx, (float)clip[3] * sy, true);
    }
    const slf_texture* tex = kind == KIND_TEXT ? &g->glyphs
      : texture >= 0 && texture < g->atlas_count && g->atlases[texture].ready ? &g->atlases[texture] : &g->blank;
    sg_apply_bindings(&(sg_bindings){
      .vertex_buffers[0] = g->instances, .vertex_buffer_offsets[0] = first * STRIDE_WORDS * 4,
      .views[VIEW_slf_atlas] = tex->view, .samplers[SMP_slf_atlas_sampler] = g->linear});
    sg_draw(0, 4, count);
    calls++;
  }
  // 後に続くゲームの描画が切り取られないように戻す
  sg_apply_scissor_rect(0, 0, width, height, true);
  return calls;
}
