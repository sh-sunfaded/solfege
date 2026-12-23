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
#include <yoga/algorithm/Cache.cpp>
#include <yoga/algorithm/CalculateLayout.cpp>
#undef inexactEquals
