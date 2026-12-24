// レイアウトの C++ (slf_layout.cpp) を、でたらめな木と極端な値で動かす。scripts/run-proofs.sh が ASan と UBSan を付けて作り、
// 範囲の外の読み書きと未定義の動きを見張る。Yoga も同じように作るので、渡し方の間違いもここで見つかる。
//
// 呼ぶ側 (YogaLayout.scala) が守る約束は、ここでも守る。番号は木のもの、深さは上限まで、値は検査を通ったもの (範囲は Props.scala)。
//
//   layout <種> <木の数>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <map>
#include <vector>

struct Layout;
extern "C" {
typedef int (*measure_fn)(int, float, float*);
Layout* slf_layout_new(int, measure_fn, measure_fn);
void slf_layout_free(Layout*);
const char* slf_layout_error(Layout*);
int slf_layout_reset(Layout*);
int slf_layout_add(Layout*, int, int, int, int);
int slf_layout_move(Layout*, int, int, int, int);
int slf_layout_remove(Layout*, int, int);
int slf_layout_set(Layout*, int, int, long long);
int slf_layout_touch(Layout*, int);
int slf_layout_run(Layout*, float, float, long long);
long long slf_layout_work(Layout*);
int slf_layout_read(Layout*, int, float*);
}

#define CHECK(ok, ...) do { if (!(ok)) { std::fprintf(stderr, __VA_ARGS__); std::fputc(10, stderr); std::abort(); } } while (0)

static uint64_t state;
static uint64_t next() {
  uint64_t z = (state += 0x9e3779b97f4a7c15ull);
  z = (z ^ (z >> 30)) * 0xbf58476d1ce4e5b9ull;
  z = (z ^ (z >> 27)) * 0x94d049bb133111ebull;
  return z ^ (z >> 31);
}
static int below(int n) { return static_cast<int>((next() >> 1) % static_cast<uint64_t>(n)); }

// ---- 木の写し ----
constexpr int Roots = 3, Box = 1, Text = 2, Image = 3;
struct Item {
  bool live = false;
  int parent = 0, kind = Box, depth = 0, text = 0;
  std::vector<int> kids;
  std::map<int, long long> props;
};
static std::vector<Item> items;

static std::vector<int> pick_from(bool (*want)(int)) {
  std::vector<int> found;
  for (int i = 0; i < static_cast<int>(items.size()); i++) {
    if (items[i].live && want(i)) found.push_back(i);
  }
  return found;
}
static bool is_node(int i) { return i >= Roots; }
static bool holds(int i) { return i < Roots || items[i].kind == Box; }
static int height(int n) {
  int most = 0;
  for (int k : items[n].kids) most = std::max(most, 1 + height(k));
  return most;
}
static void sink(int n, int by) {
  items[n].depth += by;
  for (int k : items[n].kids) sink(k, by);
}
static bool inside(int n, int of) {
  while (n != of && n >= Roots) n = items[n].parent;
  return n == of;
}
static void forget(int n) {
  for (int k : items[n].kids) forget(k);
  items[n] = Item();
}
static void enter(int n, int parent, int at) {
  auto& kids = items[parent].kids;
  kids.insert(kids.begin() + at, n);
  items[n].parent = parent;
}
static int leave(int n) {
  auto& kids = items[items[n].parent].kids;
  const auto at = std::find(kids.begin(), kids.end(), n);
  const int was = static_cast<int>(at - kids.begin());
  kids.erase(at);
  return was;
}

// ---- 文字の大きさ。呼ばれ方も確かめる ----
static bool faulty; // 測るのを、ときどき失敗させる
static int widths(int node, float width) {
  CHECK(node >= Roots && node < static_cast<int>(items.size()) && items[node].live && items[node].kind == Text, "文字でないもの (%d) を測った", node);
  CHECK(width >= 0.0f, "幅 %f で測った", width); // NaN もここで見つかる
  return faulty && below(500) == 0 ? 0 : 1 + items[node].text / 4;
}
static int on_measure(int node, float width, float* size) {
  const int work = widths(node, width);
  const float all = 8.0f * static_cast<float>(items[node].text), room = std::fmax(width, 8.0f);
  size[0] = std::fmin(all, room);
  size[1] = 16.0f * std::fmax(1.0f, std::ceil(all / room));
  return work;
}
static int on_baseline(int node, float width, float* out) {
  *out = 12.0f;
  return widths(node, width);
}

// ---- 値 ----
static int wild; // 極端な値を選ぶ割合 (%)
static float number(float least, float most) {
  static const float hard[] = {0.0f, 1e6f, -1e6f, 1e-45f, -1e-45f, 1.17549435e-38f, 1e-30f, 1e5f, 100.0f, 1e3f, 0.1f, 99999.99f, 16777216.0f};
  const float v = below(100) < wild ? hard[below(sizeof hard / sizeof *hard)] : static_cast<float>(below(4000) - 800) / 7.0f;
  return std::fmin(most, std::fmax(least, v));
}
static long long bits(float v) {
  uint32_t u;
  std::memcpy(&u, &v, sizeof u);
  return u;
}
/** px・割合・auto のどれか。units は、そのうち使えるものの数。 */
static long long length(float least, int units) {
  const long long unit = below(units);
  return unit == 2 ? unit << 32 : bits(number(least, 1e6f)) | unit << 32;
}
static bool only_box(int prop) {
  return (prop >= 3 && prop <= 5) || prop == 7 || prop == 8 || prop == 19 || prop == 20 || prop == 34;
}
static long long value(int prop) {
  if (prop <= 2) return below(5) == 0;                          // display, position
  if (prop == 3) return below(4);                               // flexDirection
  if (prop == 4) return below(6);                               // justifyContent
  if (prop <= 7) return below(9);                               // align*
  if (prop == 8 || prop == 34) return below(3);                 // flexWrap, overflow
  if (prop <= 10) return bits(number(0.0f, 1e6f));              // flexGrow, flexShrink
  if (prop <= 17) return length(0.0f, 3);                       // flexBasis, 幅と高さと、その最小・最大
  if (prop == 18) return bits(number(0.0f, 1e4f));              // aspectRatio
  if (prop <= 20) return length(0.0f, 1);                       // gap
  if (prop <= 24) return length(0.0f, 2);                       // padding
  if (prop <= 32) return length(-1e6f, 3);                      // margin, 位置
  return bits(number(0.0f, 1e3f));                              // borderWidth
}

// ---- 1 回の操作。戻り値は C++ の側の戻り値 (l が空なら、写しだけを変える) ----
static int most_nodes, most_depth, deepest;
static bool chain; // 深く入れ子にする

static int add(Layout* l) {
  const auto homes = pick_from([](int i) { return holds(i) && items[i].depth < most_depth; });
  const int parent = chain ? homes.back() : homes[below(static_cast<int>(homes.size()))];
  int n = Roots;
  while (n < static_cast<int>(items.size()) && items[n].live) n++;
  if (n == static_cast<int>(items.size())) items.emplace_back();
  const int at = below(static_cast<int>(items[parent].kids.size()) + 1);
  items[n].live = true;
  items[n].depth = items[parent].depth + 1;
  items[n].kind = chain && below(5) ? Box : Box + below(3);
  items[n].text = below(60);
  enter(n, parent, at);
  deepest = std::max(deepest, items[n].depth);
  return l ? slf_layout_add(l, n, parent, at, items[n].kind) : 0;
}
static int set(Layout* l, int n) {
  int prop;
  do prop = 1 + below(34); while (only_box(prop) && items[n].kind != Box);
  const long long v = items[n].props[prop] = value(prop);
  return l ? slf_layout_set(l, n, prop, v) : 0;
}
static int move(Layout* l, int n) {
  const auto homes = pick_from(holds);
  const int parent = homes[below(static_cast<int>(homes.size()))];
  const int by = items[parent].depth + 1 - items[n].depth;
  if (inside(parent, n) || items[n].depth + height(n) + by > most_depth) return 0;
  const int was = leave(n), at = below(static_cast<int>(items[parent].kids.size()) + 1);
  enter(n, parent, at);
  sink(n, by);
  return l ? slf_layout_move(l, n, was, parent, at) : 0;
}
static int remove(Layout* l, int n) {
  const int was = leave(n);
  forget(n);
  return l ? slf_layout_remove(l, n, was) : 0;
}
static int touch(Layout* l, int n) {
  if (items[n].kind != Text) return 0;
  items[n].text = below(400);
  return l ? slf_layout_touch(l, n) : 0;
}
static int act(Layout* l) {
  const auto nodes = pick_from(is_node);
  const int count = static_cast<int>(nodes.size()), what = below(30);
  if (count == 0 || (what < 9 && count < most_nodes)) return add(l);
  const int n = nodes[below(count)];
  return what < 24 ? set(l, n) : what < 27 ? move(l, n) : what < 28 ? remove(l, n) : touch(l, n);
}

/** 失敗した後の作り直し (`YogaLayout.rebuild`) */
static void rebuild(Layout* l) {
  CHECK(slf_layout_reset(l) == 0, "空にできない: %s", slf_layout_error(l));
  std::vector<int> todo;
  for (int r = 0; r < Roots; r++) todo.push_back(r);
  while (!todo.empty()) {
    const int parent = todo.back();
    todo.pop_back();
    for (size_t at = 0; at < items[parent].kids.size(); at++) {
      const int n = items[parent].kids[at];
      CHECK(slf_layout_add(l, n, parent, static_cast<int>(at), items[n].kind) == 0, "作り直せない: %s", slf_layout_error(l));
      for (const auto& [prop, raw] : items[n].props) CHECK(slf_layout_set(l, n, prop, raw) == 0, "作り直せない: %s", slf_layout_error(l));
      todo.push_back(n);
    }
  }
}
/** 結果を読む。大きな値を掛け合わせると桁があふれるので、有限でないこともある (`Rects.place` が端に寄せる)。その数を返す。 */
static long read(Layout* l, int n) {
  float out[10];
  slf_layout_read(l, n, out);
  long odd = std::all_of(out, out + 10, [](float v) { return std::isfinite(v); }) ? 0 : 1;
  for (int k : items[n].kids) odd += read(l, k);
  return odd;
}

int main(int argc, char** argv) {
  if (argc != 3) return 2;
  state = std::strtoull(argv[1], nullptr, 10);
  long codes[3] = {}, frames = 0, odd = 0;
  for (long k = std::strtol(argv[2], nullptr, 10); k > 0; k--) {
    items.assign(Roots, Item());
    for (Item& r : items) r.live = true;
    most_depth = below(4) ? 64 : 256; // Limits.maxDepth の既定と最大
    most_nodes = 10 + below(150);
    wild = 40 * below(3);
    chain = below(3) == 0;
    faulty = below(8) == 0;
    const long long most_work = below(4) ? 400000 : 1 + below(5000); // Limits.maxLayoutWork の既定と、小さいもの
    Layout* l = slf_layout_new(Roots, on_measure, on_baseline);
    CHECK(l, "作れない");
    for (int f = 0; f < 60; f++, frames++) {
      int rc = 0;
      for (int i = f == 0 ? 3 * most_nodes : below(12); i > 0; i--) {
        if (rc == 0) rc = act(l);
        else act(nullptr); // 失敗した後の木には触らない
        CHECK(rc == 0 || rc == 1, "操作の戻り値が %d", rc);
      }
      if (rc != 0) rebuild(l);
      const bool plain = below(6) != 0;
      rc = slf_layout_run(l, plain ? 800.0f : static_cast<float>(1 + below(16384)), plain ? 600.0f : static_cast<float>(1 + below(16384)), most_work);
      const long long work = slf_layout_work(l);
      CHECK(rc >= 0 && rc <= 2 && (rc == 2) == (work > most_work), "手間 %lld (上限 %lld) で、計算の戻り値が %d", work, most_work, rc);
      CHECK(work <= most_work + 1000, "手間が %lld (上限 %lld)", work, most_work); // 超えるのは、最後の 1 回ぶんだけ
      codes[rc]++;
      if (rc != 0) rebuild(l);
      else for (int r = 0; r < Roots; r++) odd += read(l, r);
    }
    slf_layout_free(l);
  }
  std::printf("計算 %ld 回: 終わった %ld, 失敗 %ld, 手間の上限で止めた %ld。有限でない要素 %ld 個、深さは %d まで\n", frames, codes[0], codes[1], codes[2], odd, deepest);
  return 0;
}
