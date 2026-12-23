// Yoga v3.0.2 の本体 (SPEC §18)。CMake は使わず、1 つにまとめて Scala Native と一緒にコンパイルする。
#include <yoga/YGConfig.cpp>
#include <yoga/YGEnums.cpp>
#include <yoga/YGNode.cpp>
#include <yoga/YGNodeLayout.cpp>
#include <yoga/YGNodeStyle.cpp>
#include <yoga/YGPixelGrid.cpp>
#include <yoga/YGValue.cpp>
#include <yoga/algorithm/AbsoluteLayout.cpp>
#include <yoga/algorithm/Baseline.cpp>
#include <yoga/algorithm/FlexLine.cpp>
#include <yoga/algorithm/PixelGrid.cpp>
#include <yoga/config/Config.cpp>
#include <yoga/debug/AssertFatal.cpp>
#include <yoga/debug/Log.cpp>
#include <yoga/node/LayoutResults.cpp>
#include <yoga/node/Node.cpp>

// 計算の本体では、大きさが同じかどうかを厳密に比べさせる。元のままだと、差が 1e-4 に満たない大きさで計算した結果を使い回す。
// すると、ちょうど入る行が折り返すかどうかなどが、前に何を計算したかによって変わってしまう。
// 小数の誤差で文字が折り返さないようにする遊びは、文字を測る側が持っている
namespace facebook::yoga {
inline bool exactlyEquals(float a, float b) {
  return a == b || (isUndefined(a) && isUndefined(b));
}
} // namespace facebook::yoga
#define inexactEquals exactlyEquals
#include <yoga/algorithm/CalculateLayout.cpp>
#undef inexactEquals

// 文字を測った結果を使い回してよいかは、Yoga の algorithm/Cache.cpp の代わりに、ここで決める。元のものは、前に使えた大きさ
// からだけ余白を引き忘れている。使える幅が文字の余白より小さい分だけ増えると、狭いときに折り返した結果を使い回してしまう
#include <yoga/algorithm/Cache.h>
namespace facebook::yoga {
namespace {
/** 前に条件 (last_mode, last) で測って computed になったものを、条件 (mode, size) で測り直しても同じになるか。
  * 大きさはどれも、外側の余白を除いたもの。 */
bool same_result(SizingMode mode, float size, SizingMode last_mode, float last, float computed) {
  if (mode == last_mode && exactlyEquals(size, last)) return true;
  switch (mode) {
    case SizingMode::StretchFit:
      return size == computed;
    case SizingMode::FitContent:
      // 前より狭くても、前の結果が収まるなら、行の分け方は変わらない
      return computed <= size && (last_mode == SizingMode::MaxContent || (last_mode == SizingMode::FitContent && size < last));
    default:
      return false;
  }
}
} // namespace

bool canUseCachedMeasurement(
    SizingMode widthMode, float availableWidth, SizingMode heightMode, float availableHeight,
    SizingMode lastWidthMode, float lastAvailableWidth, SizingMode lastHeightMode, float lastAvailableHeight,
    float lastComputedWidth, float lastComputedHeight, float marginRow, float marginColumn, const Config*) {
  // 負の大きさは、まだ測っていない印
  if (lastComputedWidth < 0 || lastComputedHeight < 0) return false;
  return same_result(widthMode, availableWidth - marginRow, lastWidthMode, lastAvailableWidth - marginRow, lastComputedWidth) &&
      same_result(heightMode, availableHeight - marginColumn, lastHeightMode, lastAvailableHeight - marginColumn, lastComputedHeight);
}
} // namespace facebook::yoga
