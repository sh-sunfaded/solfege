// 見本のゲーム (examples/i6) の森の描画。sokol_gfx を直接使い、Solfege とは何も共有しない。
#include "slf_sokol.h"
#include "world.glsl.h"
#include <stdio.h>
#include <stdlib.h>

#define STRIDE 32 // Canvas.scala と同じ並び

typedef struct world {
  sg_shader shader;
  sg_pipeline pipeline;
  sg_buffer shapes;
  int32_t capacity;
  int32_t count;
} world;

void world_free(world* w) {
  if (!w) return;
  if (sg_isvalid()) {
    sg_destroy_buffer(w->shapes);
    sg_destroy_pipeline(w->pipeline);
    sg_destroy_shader(w->shader);
  }
  free(w);
}

static int world_reserve(world* w, int32_t count) {
  if (count <= w->capacity) return 0;
  int32_t n = w->capacity ? w->capacity : 1024;
  while (n < count) n *= 2;
  sg_destroy_buffer(w->shapes);
  w->shapes = sg_make_buffer(&(sg_buffer_desc){
    .size = (size_t)n * STRIDE, .usage = {.vertex_buffer = true, .write_transient = true}, .label = "world-shapes"});
  w->capacity = sg_query_buffer_state(w->shapes) == SG_RESOURCESTATE_VALID ? n : 0;
  return w->capacity == 0;
}

world* world_new(char* err, int32_t cap) {
  world* w = calloc(1, sizeof *w);
  if (!w) {
    snprintf(err, (size_t)cap, "メモリが足りません");
    return NULL;
  }
  w->shader = sg_make_shader(world_shape_shader_desc(sg_query_backend()));
  w->pipeline = sg_make_pipeline(&(sg_pipeline_desc){
    .shader = w->shader,
    .layout = {
      .buffers[0] = {.stride = STRIDE, .step_func = SG_VERTEXSTEP_PER_INSTANCE},
      .attrs = {
        [ATTR_world_shape_i_rect] = {.offset = 0, .format = SG_VERTEXFORMAT_FLOAT4},
        [ATTR_world_shape_i_look] = {.offset = 16, .format = SG_VERTEXFORMAT_FLOAT3},
        [ATTR_world_shape_i_color] = {.offset = 28, .format = SG_VERTEXFORMAT_UBYTE4N}}},
    // 描く先の形式は sg_setup に渡した既定に合わせる
    .depth = {.compare = SG_COMPAREFUNC_ALWAYS, .write_enabled = false},
    .colors[0].blend = {
      .enabled = true,
      .src_factor_rgb = SG_BLENDFACTOR_ONE, .dst_factor_rgb = SG_BLENDFACTOR_ONE_MINUS_SRC_ALPHA,
      .src_factor_alpha = SG_BLENDFACTOR_ONE, .dst_factor_alpha = SG_BLENDFACTOR_ONE_MINUS_SRC_ALPHA},
    .primitive_type = SG_PRIMITIVETYPE_TRIANGLE_STRIP, .label = "world-shape"});
  if (sg_query_pipeline_state(w->pipeline) != SG_RESOURCESTATE_VALID || world_reserve(w, 1)) {
    snprintf(err, (size_t)cap, "森の描画を用意できません (理由は sokol のログ)");
    world_free(w);
    return NULL;
  }
  return w;
}

int32_t world_upload(world* w, const int32_t* shapes, int32_t count) {
  w->count = 0;
  if (count == 0) return 0;
  if (world_reserve(w, count)) return 1;
  sg_write_buffer_transient(&(sg_write_buffer_desc){
    .src.data = {.ptr = shapes, .size = (size_t)count * STRIDE}, .dst.buffer = w->shapes});
  w->count = count;
  return 0;
}

void world_draw(world* w, float view_w, float view_h, float light, int32_t width, int32_t height) {
  if (w->count == 0) return;
  sg_apply_viewport(0, 0, width, height, true);
  sg_apply_pipeline(w->pipeline);
  sg_apply_bindings(&(sg_bindings){.vertex_buffers[0] = w->shapes});
  const world_view_t view = {.to_clip = {2.0f / view_w, -2.0f / view_h, -1.0f, 1.0f}};
  const world_tone_t tone = {.light = {light, 0.0f, 0.0f, 0.0f}};
  sg_apply_uniforms(UB_world_view, &SG_RANGE(view));
  sg_apply_uniforms(UB_world_tone, &SG_RANGE(tone));
  sg_draw(0, 4, w->count);
}
