// フレックスボックスの計算 (SPEC §6.1)。Yoga の木を持ち、Scala からは `TreeNode.index` の番号で操作する。
//
//  - 関数はすべて 1 つのスレッドから呼ぶ。番号 0〜roots-1 は層の根で、最初からある
//  - Yoga の検査の失敗とメモリ不足は例外で届く。ここですべて受け止めて 1 を返し、理由は slf_layout_error で読む。
//    失敗した後の木は途中まで変わっていることがあるので、slf_layout_reset で空にして作り直すこと
//  - 計算の手間には上限がある (spend を見よ)。超えたら途中でやめて 2 を返す
//  - 画素への丸めは Yoga にさせない。丸めた値が木に残ると、変わった所だけを計算し直した結果が、
//    全体を計算した結果とずれる。丸めるのは結果を読む側 (YogaLayout.scala)
#include <yoga/Yoga.h>
#include <yoga/algorithm/Align.h>
#include <yoga/algorithm/Baseline.h>
#include <yoga/event/event.h>
#include <yoga/node/Node.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <exception>
#include <new>
#include <stdexcept>
#include <vector>

extern "C" {
// どちらも、かかった手間 (spend の単位) を返す。0 以下は失敗で、計算をそこでやめる。
// 中身の大きさ。width は折り返す幅 (無限大なら制限なし)。size に幅と高さを書く。枠と余白は含まない
typedef int (*slf_measure_fn)(int node, float width, float* size);
// 中身の上端から 1 行目のベースラインまでを out に書く
typedef int (*slf_baseline_fn)(int node, float width, float* out);
}

namespace {

using namespace facebook::yoga;

// NodeKind の番号
constexpr int KindText = 2;
constexpr int KindImage = 3;

/** まだ並べていない要素の見積もり (likely_height と likely_baseline)。1 回の計算の間は、大きさが同じなら同じ値になる。 */
struct Guess {
  uint64_t tall = 0; // 高さを求めた計算
  float width = 0.0f;
  float height = 0.0f;
  uint64_t lined = 0; // ベースラインを求めた計算
  float line_width = 0.0f;
  float line_height = 0.0f;
  float baseline = 0.0f;
};

struct Layout {
  YGConfigRef config = nullptr;
  slf_measure_fn measure = nullptr;
  slf_baseline_fn baseline = nullptr;
  int roots = 0;
  std::vector<YGNodeRef> nodes; // 番号 → ノード。空きは nullptr
  // Yoga が前の結果を使い回してはいけない値を持っているか (プロパティごとに 1 ビット)。割合で書かれた余白と最小・最大の
  // 大きさ、flexBasis、それにベースライン揃え。親の大きさだけが変わったことなどに Yoga は気づかないので、毎回計算し直す。
  // ほかに、余りを子の両側に配るか (Spread。settle を見よ)
  std::vector<uint32_t> relative;
  std::vector<int> watched; // relative が 0 でないノード。0 に戻ったものは次の計算のときに外す
  std::vector<uint8_t> lined; // 子を行に分けて並べる入れ物か (lost_margin を見よ)。結果を読むときに書く
  std::vector<uint64_t> touched; // touch_line が最後に見た計算
  std::vector<Guess> guesses;
  uint64_t pass = 0; // 何回目の計算か
  int64_t work = 0;  // いまの計算でかかった手間
  int64_t most = 0;  // その上限
  char error[160] = "";
};

constexpr uint32_t Listed = 1u << 31; // watched に入っている
constexpr uint32_t Spread = 1u << 4;  // justifyContent が SpaceAround

int index_of(YGNodeConstRef n) {
  return static_cast<int>(reinterpret_cast<intptr_t>(YGNodeGetContext(n)));
}
Layout& layout_of(YGNodeConstRef n) {
  return *static_cast<Layout*>(YGConfigGetContext(YGNodeGetConfig(const_cast<YGNodeRef>(n))));
}

/** 手間が上限を超えた。 */
struct TooMuch {};
/** 文字を測る側が失敗した。 */
struct NotMeasured {};

/** 手間を数える。1 は、要素 1 つを 1 回見るくらいの量。
  *
  * Yoga は 1 つの入れ物のために、子をいくつもの大きさで計算し直すことがある。結果を覚えておけるのは 1 つの要素につき 8 通りまで
  * なので、割合の余白などが入れ子になっていると、計算の回数が深さの指数で増える。そういう木で止まってしまわないように、上限を
  * 超えたら途中でやめる。時間ではなく回数で数えるので、やめるかどうかは機械の速さによらない。 */
void spend(Layout& l, int64_t n) {
  l.work += n;
  if (l.work > l.most) throw TooMuch{};
}

/** 自分と子孫の数。 */
int64_t family(const Node* n) {
  int64_t k = 1;
  for (size_t i = 0; i < n->getChildCount(); i++) k += family(n->getChild(i));
  return k;
}
/** 入れ物を 1 回計算するときに見る要素の数。消えている子は、その子孫まで毎回見て回る。 */
int64_t span(const Node* n) {
  int64_t k = 1;
  for (size_t i = 0; i < n->getChildCount(); i++) {
    const Node* c = n->getChild(i);
    k += c->style().display() == Display::None ? family(c) : 1;
  }
  return k;
}

/** Yoga が要素 1 つの計算を終えるたびに呼ばれる。 */
void on_event(YGNodeConstRef ref, Event::Type type, Event::Data data) {
  if (type != Event::NodeLayout) return;
  const LayoutType done = data.get<Event::NodeLayout>().layoutType;
  spend(layout_of(ref), done == LayoutType::kLayout || done == LayoutType::kMeasure ? span(resolveRef(ref)) : 1);
}

/** 文字を測る。 */
void measure(const Node* n, float width, float* size) {
  Layout& l = layout_of(n);
  const int cost = l.measure(index_of(n), width, size);
  if (cost <= 0) throw NotMeasured{};
  spend(l, cost);
}

int quiet(YGConfigConstRef, YGNodeConstRef, YGLogLevel, const char*, va_list) {
  return 0;
}

/** 親の流れの中に並ぶか。 */
bool flows(const Node* n) {
  return n->style().display() != Display::None && n->style().positionType() != PositionType::Absolute;
}
/** 枠と内側の余白の幅 (計算した結果)。 */
float edges(const Node* n, PhysicalEdge e) {
  return n->getLayout().border(e) + n->getLayout().padding(e);
}

/** 文字の大きさを測る。最小・最大の幅が決まっていれば、その中で折り返す。
  *
  * 測った結果を Yoga が使い回すときの前提 (返した幅で組めば同じ行になる) を守ること。守らないと、変わった所だけを
  * 計算し直した結果が、全体を計算した結果とずれる。 */
YGSize on_measure(YGNodeConstRef ref, float width, YGMeasureMode mode, float, YGMeasureMode) {
  const Node* n = resolveRef(ref);
  const auto limit = [&](Style::Length d, float otherwise) {
    return d.unit() == Unit::Point ? std::fmax(0.0f, d.value().unwrap() - edges(n, PhysicalEdge::Left) - edges(n, PhysicalEdge::Right)) : otherwise;
  };
  const float least = limit(n->style().minDimension(Dimension::Width), 0.0f);
  const float most = limit(n->style().maxDimension(Dimension::Width), INFINITY);
  const float room = std::fmax(least, std::fmin(most, mode == YGMeasureModeUndefined ? INFINITY : width));
  float size[2] = {0.0f, 0.0f};
  measure(n, room, size);
  // 折り返せない語が入りきらなければ、その幅まで広がる。広がった幅で組み直す
  const float wide = std::fmin(size[0], most);
  if (mode != YGMeasureModeExactly && wide > room) measure(n, wide, size);
  return {size[0], size[1]};
}

/** 文字の、中身の上端から 1 行目のベースラインまで。 */
float first_line(const Node* n, float width) {
  Layout& l = layout_of(n);
  float at = 0.0f;
  const int cost = l.baseline(index_of(n), width, &at);
  if (cost <= 0) throw NotMeasured{};
  spend(l, cost);
  return at;
}
/** 文字のノードの上端から 1 行目のベースラインまで。width は枠と余白を含む幅。 */
float text_baseline(const Node* n, float width) {
  const float inner = std::fmax(0.0f, width - edges(n, PhysicalEdge::Left) - edges(n, PhysicalEdge::Right));
  return edges(n, PhysicalEdge::Top) + first_line(n, inner);
}
float on_text_baseline(YGNodeConstRef n, float width, float) {
  return text_baseline(resolveRef(n), width);
}

/** 1 行目のベースラインを決める子。ベースラインで揃える子がいればそれ、いなければ最初の子。placed は、行に分け終えたか。 */
const Node* baseline_child(const Node* n, bool placed) {
  const Node* first = nullptr;
  for (size_t i = 0; i < n->getChildCount(); i++) {
    const Node* c = n->getChild(i);
    if (!flows(c)) continue;
    if (placed && c->getLineIndex() > 0) break;
    if (resolveChildAlignment(n, c) == Align::Baseline) return c;
    if (first == nullptr) first = c;
  }
  return first;
}

/** 並べ終えた箱の、上端から 1 行目のベースラインまで。 */
float placed_baseline(const Node* n) {
  spend(layout_of(n), 1 + n->getChildCount());
  if (n->hasMeasureFunc()) return text_baseline(n, n->getLayout().dimension(Dimension::Width));
  const Node* c = baseline_child(n, true);
  if (c == nullptr) return n->getLayout().dimension(Dimension::Height);
  return c->getLayout().position(PhysicalEdge::Top) + placed_baseline(c);
}

// ---- まだ並べていない箱の見積もり。伸び縮みと折り返しは数えない ----
float margin_of(const Node* n, float owner) {
  return n->style().computeFlexStartMargin(FlexDirection::Column, Direction::LTR, owner);
}
float inner_width(const Node* n, float width) {
  return std::fmax(0.0f, width - n->style().computeFlexStartPaddingAndBorder(FlexDirection::Row, Direction::LTR, width) -
      n->style().computeFlexEndPaddingAndBorder(FlexDirection::Row, Direction::LTR, width));
}

float likely_height(const Node* n, float width);
float likely_baseline(const Node* n, float width, float height);

float find_height(const Node* n, float width) {
  const auto& style = n->style();
  const float around = style.computeFlexStartPaddingAndBorder(FlexDirection::Column, Direction::LTR, width) +
      style.computeFlexEndPaddingAndBorder(FlexDirection::Column, Direction::LTR, width);
  const float inner = inner_width(n, width);
  float height = 0.0f;
  if (style.dimension(Dimension::Height).unit() == Unit::Point) {
    height = style.dimension(Dimension::Height).value().unwrap();
  } else if (n->hasMeasureFunc()) {
    float size[2] = {0.0f, 0.0f};
    measure(n, inner, size);
    height = size[1] + around;
  } else {
    const bool row = isRow(style.flexDirection());
    int count = 0;
    for (size_t i = 0; i < n->getChildCount(); i++) {
      const Node* c = n->getChild(i);
      if (!flows(c)) continue;
      const float h = likely_height(c, inner) + c->style().computeMarginForAxis(FlexDirection::Column, inner);
      height = row ? std::fmax(height, h) : height + h + (count > 0 ? style.computeGapForAxis(FlexDirection::Column) : 0.0f);
      count++;
    }
    height += around;
  }
  const auto max = style.maxDimension(Dimension::Height), min = style.minDimension(Dimension::Height);
  if (max.unit() == Unit::Point) height = std::fmin(height, max.value().unwrap());
  if (min.unit() == Unit::Point) height = std::fmax(height, min.value().unwrap());
  return std::fmax(height, around);
}

float find_baseline(const Node* n, float width, float height) {
  const auto& style = n->style();
  const float top = style.computeFlexStartPaddingAndBorder(FlexDirection::Column, Direction::LTR, width);
  const float bottom = style.computeFlexEndPaddingAndBorder(FlexDirection::Column, Direction::LTR, width);
  const float inner = inner_width(n, width);
  if (n->hasMeasureFunc()) return top + first_line(n, inner);
  const Node* child = baseline_child(n, false);
  if (child == nullptr) return height;
  const auto outer = [inner](const Node* c) {
    return likely_height(c, inner) + c->style().computeMarginForAxis(FlexDirection::Column, inner);
  };
  float free = height - top - bottom; // 余った高さ
  float lead = 0.0f;                  // そのうち、基準の子の前に入る分
  const Align align = resolveChildAlignment(n, child);
  // 同じ子のベースラインを 2 度求めないこと。1 段ごとに倍になる
  if (isRow(style.flexDirection()) && align == Align::Baseline) {
    for (size_t i = 0; i < n->getChildCount(); i++) {
      const Node* c = n->getChild(i);
      if (flows(c) && resolveChildAlignment(n, c) == Align::Baseline)
        lead = std::fmax(lead, margin_of(c, inner) + likely_baseline(c, inner, likely_height(c, inner)));
    }
    return top + lead;
  }
  const float own = likely_baseline(child, inner, likely_height(child, inner));
  if (isRow(style.flexDirection())) {
    free -= outer(child);
    lead = align == Align::Center ? free / 2.0f : align == Align::FlexEnd ? free : 0.0f;
    return top + lead + margin_of(child, inner) + own;
  }
  float grow = 0.0f, shrink = 0.0f;
  int count = 0;
  for (size_t i = 0; i < n->getChildCount(); i++) {
    const Node* c = n->getChild(i);
    if (!flows(c)) continue;
    free -= outer(c) + (count > 0 ? style.computeGapForAxis(FlexDirection::Column) : 0.0f);
    grow += c->resolveFlexGrow();
    shrink += c->resolveFlexShrink();
    count++;
  }
  if (free > 0.0f ? grow > 0.0f : shrink > 0.0f) free = 0.0f; // 伸び縮みする子が使い切る
  switch (style.justifyContent()) {
    case Justify::Center: lead = free / 2.0f; break;
    case Justify::FlexEnd: lead = free; break;
    case Justify::SpaceAround: lead = free / static_cast<float>(count * 2); break;
    case Justify::SpaceEvenly: lead = free / static_cast<float>(count + 1); break;
    default: break;
  }
  if (style.flexDirection() == FlexDirection::ColumnReverse)
    return height - bottom - lead - outer(child) + margin_of(child, inner) + own;
  return top + lead + margin_of(child, inner) + own;
}

/** 幅 width の中に置いたときの高さ。枠と余白を含み、外側の余白は含まない。 */
float likely_height(const Node* n, float width) {
  Layout& l = layout_of(n);
  Guess& g = l.guesses[index_of(n)]; // 計算の間は番号が増えないので、置き場所も動かない
  if (g.tall != l.pass || g.width != width) {
    spend(l, 1 + n->getChildCount());
    g.height = find_height(n, width);
    g.tall = l.pass;
    g.width = width;
  }
  return g.height;
}

/** 大きさ width × height の箱の、上端から 1 行目のベースラインまで。 */
float likely_baseline(const Node* n, float width, float height) {
  Layout& l = layout_of(n);
  Guess& g = l.guesses[index_of(n)];
  if (g.lined != l.pass || g.line_width != width || g.line_height != height) {
    spend(l, 1 + n->getChildCount());
    g.baseline = find_baseline(n, width, height);
    g.lined = l.pass;
    g.line_width = width;
    g.line_height = height;
  }
  return g.baseline;
}

/** 箱の上端から 1 行目のベースラインまで。
  *
  * Yoga 自身は、前に並べたときの子の位置からこれを求める。大きさだけを測っている段階では、その位置がまだ無いか古いので、
  * 最初の計算と 2 回目とで行の高さが変わってしまう。ここでは、この大きさで並べ終えているときだけ子の位置を使う。 */
float on_box_baseline(YGNodeConstRef ref, float width, float height) {
  const Node* n = resolveRef(ref);
  const auto& done = n->getLayout().cachedLayout;
  return done.computedWidth == width && done.computedHeight == height ? placed_baseline(n) : likely_baseline(n, width, height);
}

/** Yoga を呼ぶ所はすべてこれで包む。例外が Scala のフレームへ漏れないように。 */
template <class F>
int guarded(Layout* l, F&& f) noexcept {
  try {
    f();
    return 0;
  } catch (const TooMuch&) {
    std::snprintf(l->error, sizeof l->error, "too much work");
    return 2;
  } catch (const NotMeasured&) {
    std::snprintf(l->error, sizeof l->error, "text not measured");
  } catch (const std::exception& e) {
    std::snprintf(l->error, sizeof l->error, "%s", e.what());
  } catch (...) {
    std::snprintf(l->error, sizeof l->error, "unknown error");
  }
  return 1;
}

void create(Layout& l, int node, int kind) {
  if (static_cast<size_t>(node) >= l.nodes.size()) {
    l.nodes.resize(node + 1, nullptr);
    l.relative.resize(node + 1, 0u);
    l.lined.resize(node + 1, 0);
    l.touched.resize(node + 1, 0);
    l.guesses.resize(node + 1);
  }
  YGNodeRef n = YGNodeNewWithConfig(l.config);
  l.nodes[node] = n;
  YGNodeSetContext(n, reinterpret_cast<void*>(static_cast<intptr_t>(node)));
  if (kind == KindText) {
    YGNodeSetMeasureFunc(n, on_measure);
    YGNodeSetBaselineFunc(n, on_text_baseline);
  } else if (kind != KindImage) {
    YGNodeSetBaselineFunc(n, on_box_baseline);
  }
}

void clear(Layout& l) {
  for (YGNodeRef n : l.nodes) {
    if (n != nullptr) YGNodeFinalize(n);
  }
  l.nodes.clear();
  l.relative.clear();
  l.watched.clear();
  l.lined.clear();
  l.touched.clear();
  l.guesses.clear();
}

/** 子の並びから at 番目を抜く (`TreeNode.removeKid` と同じやり方)。`Node::removeChild` は、並びが長いと遅いことがあり、抜けても縮めない。 */
void take(Node* owner, size_t at) {
  constexpr size_t Step = 128; // 1 度に写す数。理由は `TreeNode.ShiftStep`
  auto& kids = const_cast<std::vector<Node*>&>(owner->getChildren());
  Node** p = kids.data();
  const size_t last = kids.size() - 1;
  for (size_t i = at; i < last; i += Step) std::memmove(p + i, p + i + 1, std::min(Step, last - i) * sizeof *p);
  kids.pop_back();
  if (kids.capacity() > 4 && kids.size() <= kids.capacity() / 4) kids.shrink_to_fit();
}
/** 親の at 番目にいる n を外す。YGNodeRemoveChild は、親の子を先頭から探すので、子が多いと遅い。 */
void detach(YGNodeRef ref, int at) {
  Node* n = resolveRef(ref);
  Node* owner = n->getOwner();
  if (static_cast<size_t>(at) >= owner->getChildCount() || owner->getChild(at) != n) throw std::out_of_range("child index");
  take(owner, static_cast<size_t>(at));
  n->setLayout({});
  n->setOwner(nullptr);
  owner->markDirtyAndPropagate();
}
/** parent の at 番目に n を入れる。 */
void attach(YGNodeRef n, YGNodeRef parent, int at) {
  if (static_cast<size_t>(at) > YGNodeGetChildCount(parent)) throw std::out_of_range("child index");
  YGNodeInsertChild(parent, n, at);
}

void drop(Layout& l, YGNodeRef n) {
  for (size_t i = YGNodeGetChildCount(n); i-- > 0;) drop(l, YGNodeGetChild(n, i));
  const int node = index_of(n);
  l.nodes[node] = nullptr;
  l.relative[node] &= Listed;
  YGNodeFinalize(n);
}

// ---- 値の指定。長さは `f32 のビット列 | 単位<<32` (SPEC §17.3) ----
enum Unit { Px = 0, Percent = 1, Auto = 2 };

struct Dim {
  float value;
  int unit;
};
float f32_of(int64_t raw) {
  const auto bits = static_cast<uint32_t>(raw);
  float v;
  std::memcpy(&v, &bits, sizeof v);
  return v;
}
Dim dim_of(int64_t raw) {
  return {f32_of(raw), static_cast<int>(raw >> 32)};
}

using Set = void (*)(YGNodeRef, float);
using SetAuto = void (*)(YGNodeRef);
using SetEdge = void (*)(YGNodeRef, YGEdge, float);

void size(YGNodeRef n, Dim d, Set px, Set percent, SetAuto automatic) {
  if (d.unit == Auto) automatic(n);
  else (d.unit == Percent ? percent : px)(n, d.value);
}
/** 最小・最大。auto は制限なし。 */
void bound(YGNodeRef n, Dim d, Set px, Set percent) {
  if (d.unit == Auto) px(n, YGUndefined);
  else (d.unit == Percent ? percent : px)(n, d.value);
}
void padding(YGNodeRef n, Dim d, YGEdge e) {
  (d.unit == Percent ? YGNodeStyleSetPaddingPercent : YGNodeStyleSetPadding)(n, e, d.value);
}
void margin(YGNodeRef n, Dim d, YGEdge e) {
  if (d.unit == Auto) YGNodeStyleSetMarginAuto(n, e);
  else (d.unit == Percent ? YGNodeStyleSetMarginPercent : YGNodeStyleSetMargin)(n, e, d.value);
}
void position(YGNodeRef n, Dim d, YGEdge e) {
  if (d.unit == Auto) YGNodeStyleSetPosition(n, e, YGUndefined);
  else (d.unit == Percent ? YGNodeStyleSetPositionPercent : YGNodeStyleSetPosition)(n, e, d.value);
}

// 列挙の番号は solfege-ir と Yoga で同じ (Position だけ 1 つずれる)
static_assert(YGDisplayNone == 1 && YGFlexDirectionRowReverse == 3 && YGJustifySpaceEvenly == 5);
static_assert(YGAlignFlexStart == 1 && YGAlignStretch == 4 && YGAlignSpaceEvenly == 8);
static_assert(YGWrapWrapReverse == 2 && YGPositionTypeRelative == 1 && YGPositionTypeAbsolute == 2);
static_assert(YGOverflowHidden == 1 && YGOverflowScroll == 2);

/** 使える値が 1 つずつ違うので、当てはまらない値は既定と同じに扱う (CSS で無効な値を書いたときと同じ)。 */
YGAlign align(int code, YGAlign fallback) {
  const bool spaced = code > YGAlignBaseline; // 行を並べるとき (alignContent) だけの値
  const bool usable = fallback == YGAlignFlexStart ? code != YGAlignAuto && code != YGAlignBaseline // alignContent
                                                   : !spaced && (code != YGAlignAuto || fallback == YGAlignAuto);
  return usable ? static_cast<YGAlign>(code) : fallback;
}

/** prop は propId (SPEC §17.4)。34 (Overflow) だけは、スクロールする入れ物を 2 で表す。 */
void set(Layout& l, int node, int prop, int64_t raw) {
  YGNodeRef n = l.nodes[node];
  const Dim d = dim_of(raw);
  const int code = static_cast<int>(raw);
  switch (prop) {
    case 1: YGNodeStyleSetDisplay(n, static_cast<YGDisplay>(code)); break;
    case 2: YGNodeStyleSetPositionType(n, static_cast<YGPositionType>(code + 1)); break;
    case 3: YGNodeStyleSetFlexDirection(n, static_cast<YGFlexDirection>(code)); break;
    case 4: YGNodeStyleSetJustifyContent(n, static_cast<YGJustify>(code)); break;
    case 5: YGNodeStyleSetAlignItems(n, align(code, YGAlignStretch)); break;
    case 6: YGNodeStyleSetAlignSelf(n, align(code, YGAlignAuto)); break;
    case 7: YGNodeStyleSetAlignContent(n, align(code, YGAlignFlexStart)); break;
    case 8: YGNodeStyleSetFlexWrap(n, static_cast<YGWrap>(code)); break;
    case 9: YGNodeStyleSetFlexGrow(n, d.value); break;
    case 10: YGNodeStyleSetFlexShrink(n, d.value); break;
    case 11: size(n, d, YGNodeStyleSetFlexBasis, YGNodeStyleSetFlexBasisPercent, YGNodeStyleSetFlexBasisAuto); break;
    case 12: size(n, d, YGNodeStyleSetWidth, YGNodeStyleSetWidthPercent, YGNodeStyleSetWidthAuto); break;
    case 13: size(n, d, YGNodeStyleSetHeight, YGNodeStyleSetHeightPercent, YGNodeStyleSetHeightAuto); break;
    case 14: bound(n, d, YGNodeStyleSetMinWidth, YGNodeStyleSetMinWidthPercent); break;
    case 15: bound(n, d, YGNodeStyleSetMinHeight, YGNodeStyleSetMinHeightPercent); break;
    case 16: bound(n, d, YGNodeStyleSetMaxWidth, YGNodeStyleSetMaxWidthPercent); break;
    case 17: bound(n, d, YGNodeStyleSetMaxHeight, YGNodeStyleSetMaxHeightPercent); break;
    case 18: YGNodeStyleSetAspectRatio(n, d.value > 0.0f ? d.value : YGUndefined); break;
    case 19: YGNodeStyleSetGap(n, YGGutterRow, d.value); break;
    case 20: YGNodeStyleSetGap(n, YGGutterColumn, d.value); break;
    case 21: padding(n, d, YGEdgeLeft); break;
    case 22: padding(n, d, YGEdgeTop); break;
    case 23: padding(n, d, YGEdgeRight); break;
    case 24: padding(n, d, YGEdgeBottom); break;
    case 25: margin(n, d, YGEdgeLeft); break;
    case 26: margin(n, d, YGEdgeTop); break;
    case 27: margin(n, d, YGEdgeRight); break;
    case 28: margin(n, d, YGEdgeBottom); break;
    case 29: position(n, d, YGEdgeLeft); break;
    case 30: position(n, d, YGEdgeTop); break;
    case 31: position(n, d, YGEdgeRight); break;
    case 32: position(n, d, YGEdgeBottom); break;
    case 33: YGNodeStyleSetBorder(n, YGEdgeAll, d.value); break;
    case 34: YGNodeStyleSetOverflow(n, static_cast<YGOverflow>(code)); break;
    default: return;
  }
  if ((prop >= 4 && prop <= 6) || prop == 11 || (prop >= 14 && prop <= 17) || (prop >= 21 && prop <= 28)) {
    uint32_t& bits = l.relative[node];
    // flexBasis は px でも、親の大きさが決まっていないときには使われない
    const bool on = prop == 4 ? code == YGJustifySpaceAround : prop < 11 ? code == YGAlignBaseline : prop == 11 ? d.unit != Auto : d.unit == Percent;
    bits = on ? bits | 1u << prop : bits & ~(1u << prop);
    if (bits != 0 && (bits & Listed) == 0) {
      l.watched.push_back(node);
      bits |= Listed;
    }
  }
}

/** 計算し直す対象に加える。 */
void touch(YGNodeRef n) {
  resolveRef(n)->markDirtyAndPropagate();
}

/** ベースラインで揃える入れ物の子を、計算し直す対象に加える。子のベースラインは、並べ終えたかどうかで求め方が違うので、
  * 前の結果が残っていてはいけない。子のそれぞれから呼ばれるので、1 回の計算につき 1 度だけ見る。 */
void touch_line(Layout& l, Node* container) {
  uint64_t& seen = l.touched[index_of(container)];
  if (seen == l.pass) return;
  seen = l.pass;
  if (!isBaselineLayout(container)) return;
  for (size_t i = 0; i < container->getChildCount(); i++) {
    if (flows(container->getChild(i))) container->getChild(i)->markDirtyAndPropagate();
  }
}

/** 余りを子の両側に配る入れ物の、寄せ方を決める。Yoga 3.0.2 は余りを並ぶ子の数で割るので、子がどれも流れから外れているか
  * 消えていると、最小の大きさのある入れ物が無限に大きくなる。並ぶ子がいなければ中央寄せにする。流れから外れた子の
  * 置き場所は、どちらでも同じ。 */
void settle(YGNodeRef ref) {
  const Node* n = resolveRef(ref);
  bool any = false;
  for (size_t i = 0; i < n->getChildCount() && !any; i++) any = flows(n->getChild(i));
  YGNodeStyleSetJustifyContent(ref, any ? YGJustifySpaceAround : YGJustifyCenter);
}

/** 計算の前に手当てのいるノードを見る。前の結果を使い回してはいけないものは、計算し直す対象に加える。 */
void touch_relative(Layout& l) {
  size_t kept = 0;
  for (int node : l.watched) {
    const uint32_t why = l.relative[node] & ~Listed;
    if (why != 0) {
      Node* n = resolveRef(l.nodes[node]);
      if ((why & Spread) != 0) settle(l.nodes[node]);
      if ((why & ~Spread) != 0) n->markDirtyAndPropagate();
      if ((why & 1u << 5) != 0) touch_line(l, n);
      if ((why & 1u << 6) != 0) touch_line(l, n->getOwner());
      l.watched[kept++] = node;
    } else {
      l.relative[node] = 0;
    }
  }
  l.watched.resize(kept);
}

/** Yoga 3.0.2 は、子を行に分けて並べる入れ物 (折り返すものと、ベースラインで揃えるもの) の中で、交差軸の余白の一部を
  * 置き忘れる。入れ物の大きさには入っているのに、子の位置に入らない。その分を返す。row は主軸が横のとき。 */
float lost_margin(YGNodeRef n, YGNodeRef owner, bool row) {
  const float top = YGNodeLayoutGetMargin(n, row ? YGEdgeTop : YGEdgeLeft);
  const float bottom = YGNodeLayoutGetMargin(n, row ? YGEdgeBottom : YGEdgeRight);
  // 逆向きに折り返すときは、下 (右) が始まりになる。Yoga は順向きで並べてから上下を裏返す
  const bool reversed = YGNodeStyleGetFlexWrap(owner) == YGWrapWrapReverse;
  const float start = reversed ? bottom : top;
  const float end = reversed ? top : bottom;
  float lost = 0.0f;
  switch (resolveChildAlignment(resolveRef(owner), resolveRef(n))) {
    case Align::FlexStart: lost = start; break;
    case Align::Center: lost = (start - end) / 2.0f; break;
    case Align::FlexEnd: lost = bottom - end; break;
    case Align::Stretch: lost = start - top; break;
    default: break;
  }
  return reversed ? -lost : lost;
}

} // namespace

extern "C" {

Layout* slf_layout_new(int roots, slf_measure_fn measure, slf_baseline_fn baseline) {
  static const bool counting = (Event::subscribe(on_event), true);
  (void)counting;
  Layout* l = new (std::nothrow) Layout();
  if (l == nullptr) return nullptr;
  l->roots = roots;
  l->measure = measure;
  l->baseline = baseline;
  const int failed = guarded(l, [l] {
    l->config = YGConfigNew();
    YGConfigSetContext(l->config, l);
    YGConfigSetLogger(l->config, quiet);
    YGConfigSetPointScaleFactor(l->config, 0.0f);
    for (int i = 0; i < l->roots; i++) create(*l, i, 0);
  });
  if (failed) {
    clear(*l);
    if (l->config != nullptr) YGConfigFree(l->config);
    delete l;
    return nullptr;
  }
  return l;
}

void slf_layout_free(Layout* l) {
  clear(*l);
  YGConfigFree(l->config);
  delete l;
}

const char* slf_layout_error(Layout* l) {
  return l->error;
}

/** 根だけの木に戻す。 */
int slf_layout_reset(Layout* l) {
  return guarded(l, [l] {
    clear(*l);
    for (int i = 0; i < l->roots; i++) create(*l, i, 0);
  });
}

int slf_layout_add(Layout* l, int node, int parent, int at, int kind) {
  return guarded(l, [=] {
    create(*l, node, kind);
    attach(l->nodes[node], l->nodes[parent], at);
  });
}

/** 今の親の from 番目から、parent の at 番目へ移す。at は、外した後の並びで数える。 */
int slf_layout_move(Layout* l, int node, int from, int parent, int at) {
  return guarded(l, [=] {
    detach(l->nodes[node], from);
    attach(l->nodes[node], l->nodes[parent], at);
  });
}

/** 親の from 番目を、子孫ごと消す。 */
int slf_layout_remove(Layout* l, int node, int from) {
  return guarded(l, [=] {
    detach(l->nodes[node], from);
    drop(*l, l->nodes[node]);
  });
}

int slf_layout_set(Layout* l, int node, int prop, long long raw) {
  return guarded(l, [=] { set(*l, node, prop, raw); });
}

/** 中身 (文字列やフォント) が変わったか、結果を読み直したいので、計算し直す対象に加える。 */
int slf_layout_touch(Layout* l, int node) {
  return guarded(l, [=] { touch(l->nodes[node]); });
}

/** 変わった所を計算し直す。大きさは画面 (層の根) のもの。手間が most を超えたら 2。 */
int slf_layout_run(Layout* l, float width, float height, long long most) {
  l->work = 0;
  l->most = most;
  l->pass++;
  return guarded(l, [=] {
    touch_relative(*l);
    for (int i = 0; i < l->roots; i++) {
      YGNodeRef root = l->nodes[i];
      YGNodeStyleSetWidth(root, width);
      YGNodeStyleSetHeight(root, height);
      YGNodeCalculateLayout(root, width, height, YGDirectionLTR);
    }
  });
}

/** 前の計算でかかった手間。 */
long long slf_layout_work(Layout* l) {
  return l->work;
}

/** 計算した結果。out は順に、左・上 (親の左上の角から)・幅・高さ・内側の余白 (左上右下)・外側の余白 (右下)。丸めていない。
  * 前に読んだ後で計算し直していれば 1。0 なら子孫も変わっていない。親から順に読むこと。 */
int slf_layout_read(Layout* l, int node, float* out) {
  YGNodeRef n = l->nodes[node];
  out[0] = YGNodeLayoutGetLeft(n);
  out[1] = YGNodeLayoutGetTop(n);
  l->lined[node] = YGNodeStyleGetFlexWrap(n) != YGWrapNoWrap || isBaselineLayout(resolveRef(n));
  YGNodeRef owner = YGNodeGetOwner(n);
  if (owner != nullptr && l->lined[index_of(owner)] && YGNodeStyleGetPositionType(n) != YGPositionTypeAbsolute) {
    const bool row = YGNodeStyleGetFlexDirection(owner) >= YGFlexDirectionRow;
    out[row ? 1 : 0] += lost_margin(n, owner, row);
  }
  out[2] = YGNodeLayoutGetWidth(n);
  out[3] = YGNodeLayoutGetHeight(n);
  out[4] = YGNodeLayoutGetPadding(n, YGEdgeLeft);
  out[5] = YGNodeLayoutGetPadding(n, YGEdgeTop);
  out[6] = YGNodeLayoutGetPadding(n, YGEdgeRight);
  out[7] = YGNodeLayoutGetPadding(n, YGEdgeBottom);
  out[8] = YGNodeLayoutGetMargin(n, YGEdgeRight);
  out[9] = YGNodeLayoutGetMargin(n, YGEdgeBottom);
  const bool fresh = YGNodeGetHasNewLayout(n);
  YGNodeSetHasNewLayout(n, false);
  return fresh ? 1 : 0;
}

} // extern "C"
