// C shim: Yoga's measure func returns YGSize by value. The shim forwards to a Scala callback that writes w/h through pointers.
#include <yoga/Yoga.h>
typedef void (*sc_measure)(long ctx, float w, int wm, float h, int hm, float* out);
static sc_measure g_cb;
static YGSize shim_measure(YGNodeConstRef n, float w, YGMeasureMode wm, float h, YGMeasureMode hm){
  float o[2]; g_cb((long)YGNodeGetContext(n), w, (int)wm, h, (int)hm, o); YGSize s = {o[0], o[1]}; return s; }
static YGSize c_measure(YGNodeConstRef n, float w, YGMeasureMode wm, float h, YGMeasureMode hm){
  (void)h;(void)hm; int len=(int)(long)YGNodeGetContext(n); float tw=len*8.0f;
  if(wm!=YGMeasureModeUndefined && tw>w){ YGSize s={w,((int)(tw/w)+1)*16.0f}; return s;} YGSize s={tw,16.0f}; return s; }
void ys_set_cb(sc_measure cb){ g_cb = cb; }
void ys_use_scala(YGNodeRef n){ YGNodeSetMeasureFunc(n, shim_measure); }
void ys_use_c(YGNodeRef n){ YGNodeSetMeasureFunc(n, c_measure); }
void ys_set_len(YGNodeRef n, int len){ YGNodeSetContext(n,(void*)(long)len); }
