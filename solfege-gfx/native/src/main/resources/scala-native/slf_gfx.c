// solfege-gfx の描画 (SPEC §6)。Scene が詰めたインスタンスデータを送り、バッチごとに 1 回ずつ描く。
//
//  - 呼ぶ順序は upload (レンダーパスの外) → draw (パスの中) → sg_commit。毎フレーム書き直す頂点バッファ
//    (write_transient) を使うので、画面が変わらないフレームでも upload は要る
//  - 失敗は 0 以外の戻り値で返し、理由は slf_gfx_error で読む。sokol 自身の検査の報告は sg_setup に渡された log に出る
#include "slf_sokol.h"
#include "slf_ui.glsl.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

// ---- Scene.scala と同じ並び ----
#define STRIDE_WORDS 14
#define BATCH_WORDS 8
#define KIND_SHAPE 0
#define ATLAS_SLOTS 256

// ---- SokolGfx.scala の PassFormat と同じ値 ----
_Static_assert(SG_PIXELFORMAT_NONE == 1 && SG_PIXELFORMAT_RGBA8 == 23 && SG_PIXELFORMAT_BGRA8 == 28 &&
               SG_PIXELFORMAT_DEPTH == 44 && SG_PIXELFORMAT_DEPTH_STENCIL == 45, "PassFormat を sokol の値に合わせること");

typedef struct slf_texture {
  sg_image image;
  sg_view view;
} slf_texture;

typedef struct slf_gfx {
  sg_shader shape_shader;
  sg_pipeline shape_pipeline;
  sg_sampler linear;
  sg_buffer instances;
  int32_t capacity;          // instances に入る図形の数
  slf_texture blank;         // 透明な 1 画素。画像を使わない図形と、登録されていない画像に使う
  slf_texture atlases[ATLAS_SLOTS];
  int uploaded;              // 今の sokol フレームで upload を済ませたか
  int drawn;                 // 今の sokol フレームで描いたか
  char error[160];
} slf_gfx;

static void slf_gfx_on_commit(void* p) {
  slf_gfx* g = p;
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

static slf_texture slf_texture_new(int w, int h, const void* rgba) {
  slf_texture t;
  t.image = sg_make_image(&(sg_image_desc){
    .width = w, .height = h, .pixel_format = SG_PIXELFORMAT_RGBA8,
    .data = {.ptr = rgba, .size = (size_t)w * (size_t)h * 4}, .label = "solfege-atlas"});
  t.view = sg_make_view(&(sg_view_desc){.texture.image = t.image, .label = "solfege-atlas"});
  return t;
}

static void slf_texture_free(slf_texture* t) {
  if (t->view.id) sg_destroy_view(t->view);
  if (t->image.id) sg_destroy_image(t->image);
  t->view.id = 0;
  t->image.id = 0;
}

static int slf_texture_ok(const slf_texture* t) {
  return sg_query_view_state(t->view) == SG_RESOURCESTATE_VALID;
}

void slf_gfx_free(slf_gfx* g) {
  if (!g) return;
  if (sg_isvalid()) {
    sg_remove_commit_listener((sg_commit_listener){.func = slf_gfx_on_commit, .user_data = g});
    for (int i = 0; i < ATLAS_SLOTS; i++) slf_texture_free(&g->atlases[i]);
    slf_texture_free(&g->blank);
    sg_destroy_buffer(g->instances);
    sg_destroy_sampler(g->linear);
    sg_destroy_pipeline(g->shape_pipeline);
    sg_destroy_shader(g->shape_shader);
  }
  free(g);
}

static int slf_gfx_reserve(slf_gfx* g, int32_t count) {
  if (count <= g->capacity) return 0;
  int32_t n = g->capacity ? g->capacity : 1024;
  while (n < count) n *= 2;
  sg_destroy_buffer(g->instances);
  g->instances = sg_make_buffer(&(sg_buffer_desc){
    .size = (size_t)n * STRIDE_WORDS * 4, .usage = {.vertex_buffer = true, .write_transient = true}, .label = "solfege-instances"});
  if (sg_query_buffer_state(g->instances) != SG_RESOURCESTATE_VALID) {
    g->capacity = 0;
    return slf_gfx_fail(g, "頂点バッファを作れません");
  }
  g->capacity = n;
  return 0;
}

// 描く先のレンダーパスの形式を渡す。0 は sg_setup に渡された既定。どちらも sg_pixel_format の値。
slf_gfx* slf_gfx_new(int32_t color_format, int32_t depth_format, int32_t sample_count, char* errbuf, int32_t errcap) {
  if (!sg_isvalid()) {
    snprintf(errbuf, (size_t)errcap, "sg_setup の前です");
    return NULL;
  }
  slf_gfx* g = calloc(1, sizeof *g);
  if (!g) {
    snprintf(errbuf, (size_t)errcap, "メモリが足りません");
    return NULL;
  }
  g->shape_shader = sg_make_shader(slf_shape_shader_desc(sg_query_backend()));
  // 色は premultiplied。depth は使わず、書かない
  const sg_blend_state over = {
    .enabled = true,
    .src_factor_rgb = SG_BLENDFACTOR_ONE, .dst_factor_rgb = SG_BLENDFACTOR_ONE_MINUS_SRC_ALPHA,
    .src_factor_alpha = SG_BLENDFACTOR_ONE, .dst_factor_alpha = SG_BLENDFACTOR_ONE_MINUS_SRC_ALPHA};
  g->shape_pipeline = sg_make_pipeline(&(sg_pipeline_desc){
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
    .label = "solfege-shape"});
  g->linear = sg_make_sampler(&(sg_sampler_desc){
    .min_filter = SG_FILTER_LINEAR, .mag_filter = SG_FILTER_LINEAR,
    .wrap_u = SG_WRAP_CLAMP_TO_EDGE, .wrap_v = SG_WRAP_CLAMP_TO_EDGE, .label = "solfege-linear"});
  static const uint8_t transparent[4] = {0, 0, 0, 0};
  g->blank = slf_texture_new(1, 1, transparent);
  if (sg_query_pipeline_state(g->shape_pipeline) != SG_RESOURCESTATE_VALID ||
      sg_query_sampler_state(g->linear) != SG_RESOURCESTATE_VALID || !slf_texture_ok(&g->blank)) {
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
  slf_texture t = slf_texture_new(w, h, px);
  free(px);
  if (!slf_texture_ok(&t)) {
    slf_texture_free(&t);
    return slf_gfx_fail(g, "画像を GPU に置けません");
  }
  slf_texture_free(&g->atlases[slot]);
  g->atlases[slot] = t;
  return 0;
}

void slf_gfx_unload_atlas(slf_gfx* g, int32_t slot) {
  slf_texture_free(&g->atlases[slot]);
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
  sg_apply_pipeline(g->shape_pipeline);
  const slf_shape_screen_t screen = {.to_clip = {2.0f / (float)surface_w, -2.0f / (float)surface_h, -1.0f, 1.0f}};
  sg_apply_uniforms(UB_slf_shape_screen, &SG_RANGE(screen));
  // UI の論理ピクセルと描画先の画素は、v1 では 1 対 1 (SPEC §1 DPR=1)。違う大きさに描くときだけ拡大縮小になる
  const float sx = (float)width / (float)surface_w, sy = (float)height / (float)surface_h;
  int32_t calls = 0;
  int clip[4] = {-1, -1, -1, -1};
  for (int32_t b = 0; b < n; b++) {
    const int32_t* t = batches + (size_t)b * BATCH_WORDS;
    const int32_t texture = t[1], first = t[2], count = t[3];
    if (count == 0 || t[0] != KIND_SHAPE) continue;
    if (memcmp(clip, t + 4, sizeof clip) != 0) {
      memcpy(clip, t + 4, sizeof clip);
      sg_apply_scissor_rectf((float)clip[0] * sx, (float)clip[1] * sy, (float)clip[2] * sx, (float)clip[3] * sy, true);
    }
    const slf_texture* tex = texture >= 0 && texture < ATLAS_SLOTS && g->atlases[texture].view.id ? &g->atlases[texture] : &g->blank;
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
