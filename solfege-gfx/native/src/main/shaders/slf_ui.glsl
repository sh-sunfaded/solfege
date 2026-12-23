// UI の描画に使うシェーダ (SPEC §6)。sokol-shdc で GLSL / HLSL / MSL に変換し、
// resources/scala-native/slf_ui.glsl.h に出力する。直したら scripts/shaders.sh を実行すること。
//
// 座標は UI の論理ピクセル (左上が原点)。色は頂点シェーダで premultiplied にして、以後はずっとその形で扱う。
@module slf

@block common
layout(binding=0) uniform screen {
  vec4 to_clip; // 論理ピクセル → クリップ座標 (xy = 倍率, zw = ずらし)
};

vec4 premultiply(vec4 c, float opacity) {
  float a = c.a * opacity;
  return vec4(c.rgb * a, a);
}

// 頂点の番号 → 三角形の帯の角: 左上, 右上, 左下, 右下
vec2 corner() {
  return vec2(float(gl_VertexIndex & 1), float(gl_VertexIndex >> 1));
}
@end

// ---- 四角・角丸・枠・画像。1 つにつき 1 インスタンス、頂点は番号から作る ----
@vs shape_vs
@include_block common

in vec4 i_rect;   // 左上の x, y と幅, 高さ
in vec4 i_uv;     // 画像の切り出し (画素)。左上と右下
in vec4 i_fill;   // 地の色。画像なら掛ける色
in vec4 i_border; // 枠の色
in vec4 i_param;  // 角の半径, 枠の幅, 不透明度, 画像なら 1

out vec2 v_pos;            // 中心からの位置
out vec2 v_uv;
flat out vec4 v_box;       // 半分の幅と高さ, 角の半径, 枠の幅
flat out vec4 v_fill;
flat out vec4 v_border;
flat out vec4 v_uv_range;
flat out float v_image;

void main() {
  vec2 half_size = i_rect.zw * 0.5;
  // 端が画素の途中に来ても縁をぼかせるように、四方へ 1px 広げて描く
  v_pos = (corner() * 2.0 - 1.0) * (half_size + 1.0);
  gl_Position = vec4((i_rect.xy + half_size + v_pos) * to_clip.xy + to_clip.zw, 0.0, 1.0);
  v_uv = mix(i_uv.xy, i_uv.zw, v_pos / max(i_rect.zw, vec2(0.0001)) + 0.5);
  v_uv_range = i_uv;
  v_box = vec4(half_size, min(i_param.x, min(half_size.x, half_size.y)), i_param.y);
  v_fill = premultiply(i_fill, i_param.z);
  v_border = premultiply(i_border, i_param.z);
  v_image = i_param.w;
}
@end

@fs shape_fs
layout(binding=0) uniform texture2D atlas;
layout(binding=0) uniform sampler atlas_sampler;

in vec2 v_pos;
in vec2 v_uv;
flat in vec4 v_box;
flat in vec4 v_fill;
flat in vec4 v_border;
flat in vec4 v_uv_range;
flat in float v_image;

out vec4 frag;

// 画素のうち角丸の四角が覆う割合。まっすぐな縁は重なった面積そのもの (幅が 1px に満たなくても正しい)、
// 角は、角丸の線までの距離 (内側が負) を 1px の幅でぼかした近似
float coverage(vec2 p, vec2 half_size, float r) {
  vec2 a = abs(p);
  vec2 straight = clamp(min(a + 0.5, half_size) - max(a - 0.5, -half_size), 0.0, 1.0);
  vec2 q = a - half_size + r;
  float d = min(max(q.x, q.y), 0.0) + length(max(q, vec2(0.0))) - r;
  return min(straight.x * straight.y, clamp(0.5 - d, 0.0, 1.0));
}

void main() {
  float outer = coverage(v_pos, v_box.xy, v_box.z);
  float inner = min(outer, coverage(v_pos, v_box.xy - v_box.w, max(v_box.z - v_box.w, 0.0)));
  float ring = v_box.w > 0.0 ? outer - inner : 0.0;
  // 隣の絵がにじまないように、切り出しの内側で止める
  vec2 uv = clamp(v_uv, v_uv_range.xy + 0.5, max(v_uv_range.xy + 0.5, v_uv_range.zw - 0.5));
  vec4 texel = texture(sampler2D(atlas, atlas_sampler), uv / vec2(textureSize(sampler2D(atlas, atlas_sampler), 0)));
  vec4 fill = v_fill * mix(vec4(1.0), texel, v_image);
  // 地は枠の下まで塗り、枠をその上に重ねる (CSS と同じ)
  frag = v_border * ring + fill * (outer - v_border.a * ring);
}
@end

@program shape shape_vs shape_fs

// ---- 文字。1 字につき 1 インスタンス ----
@vs text_vs
@include_block common

in vec4 i_rect;  // 左上の x, y と幅, 高さ
in vec4 i_uv;    // 板の中の切り出し (画素)。左上と右下
in vec4 i_fill;  // 文字の色
in vec4 i_param; // 板の番号, 線の縁にあたる値, 値の差 1 が何 px か, 不透明度

out vec3 v_uvw;
flat out vec4 v_color;
flat out vec2 v_edge;

void main() {
  vec2 c = corner();
  gl_Position = vec4((i_rect.xy + i_rect.zw * c) * to_clip.xy + to_clip.zw, 0.0, 1.0);
  v_uvw = vec3(mix(i_uv.xy, i_uv.zw, c) / 1024.0, i_param.x); // 板の一辺は GlyphPages.Size
  v_color = premultiply(i_fill, i_param.w);
  v_edge = i_param.yz;
}
@end

@fs text_fs
layout(binding=0) uniform texture2DArray glyphs;
layout(binding=0) uniform sampler glyphs_sampler;

in vec3 v_uvw;
flat in vec4 v_color;
flat in vec2 v_edge;

out vec4 frag;

void main() {
  // 濃さの絵は縁 0.5・倍率 1 で値そのまま、距離の絵は縁からの距離を 1px の幅でぼかす
  float v = texture(sampler2DArray(glyphs, glyphs_sampler), v_uvw).r;
  frag = v_color * clamp((v - v_edge.x) * v_edge.y + 0.5, 0.0, 1.0);
}
@end

@program text text_vs text_fs
