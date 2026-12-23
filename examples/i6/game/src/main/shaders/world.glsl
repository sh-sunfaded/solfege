// 見本のゲーム (examples/i6) の森を描くシェーダ。角丸の箱と、外へ向かって消えていく光を、1 種類のインスタンスで描く。
// 直したら scripts/shaders.sh を実行すること。
@module world

@vs vs
layout(binding=0) uniform view {
  vec4 to_clip; // 画面の座標 → クリップ座標 (xy = 倍率, zw = ずらし)
};

in vec4 i_rect;  // 中心の x, y と、半分の幅, 高さ
in vec3 i_look;  // 角の半径, 縁をぼかす幅, 光として足す割合
in vec4 i_color;

out vec2 v_pos;       // 中心からの位置
flat out vec4 v_box;  // 半分の幅, 高さ, 角の半径, ぼかす幅
flat out vec4 v_color;

void main() {
  vec2 corner = vec2(float(gl_VertexIndex & 1), float(gl_VertexIndex >> 1)) * 2.0 - 1.0;
  v_pos = corner * (i_rect.zw + i_look.y + 1.0);
  gl_Position = vec4((i_rect.xy + v_pos) * to_clip.xy + to_clip.zw, 0.0, 1.0);
  v_box = vec4(i_rect.zw, min(i_look.x, min(i_rect.z, i_rect.w)), i_look.y);
  // premultiplied。alpha を減らした分だけ、下の色を消さずに足される
  v_color = vec4(i_color.rgb * i_color.a, i_color.a * (1.0 - i_look.z));
}
@end

@fs fs
layout(binding=1) uniform tone {
  vec4 light; // x = 明るさ
};

in vec2 v_pos;
flat in vec4 v_box;
flat in vec4 v_color;

out vec4 frag;

void main() {
  vec2 q = abs(v_pos) - v_box.xy + v_box.z;
  float d = min(max(q.x, q.y), 0.0) + length(max(q, vec2(0.0))) - v_box.z;
  // ぼかさないなら 1px の幅で、ぼかすなら縁から外へ、なめらかに消す
  float sharp = clamp(0.5 - d, 0.0, 1.0);
  float soft = clamp(1.0 - d / max(v_box.w, 1.0), 0.0, 1.0);
  float a = v_box.w > 0.0 ? soft * soft : sharp;
  frag = vec4(v_color.rgb * light.x, v_color.a) * a;
}
@end

@program shape vs fs
