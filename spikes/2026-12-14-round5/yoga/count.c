#include <yoga/Yoga.h>
#include <stdio.h>
static long mc=0;
static YGSize measure(YGNodeConstRef n,float w,YGMeasureMode wm,float h,YGMeasureMode hm){(void)h;(void)hm;mc++;int len=(int)(long)YGNodeGetContext(n);float tw=len*8.0f;
 if(wm!=YGMeasureModeUndefined&&tw>w){YGSize s={w,((int)(tw/w)+1)*16.0f};return s;}YGSize s={tw,16.0f};return s;}
int main(void){ for(int wrap=0;wrap<2;wrap++) for(int grow=0;grow<2;grow++){
 YGNodeRef root=YGNodeNew();YGNodeStyleSetWidth(root,1280);YGNodeStyleSetHeight(root,720);YGNodeRef lv[100];int k=0;
 for(int r=0;r<10;r++){YGNodeRef row=YGNodeNew();YGNodeStyleSetFlexDirection(row,YGFlexDirectionRow);if(wrap)YGNodeStyleSetFlexWrap(row,YGWrapWrap);YGNodeInsertChild(root,row,r);
  for(int c=0;c<10;c++){YGNodeRef b=YGNodeNew();YGNodeStyleSetPadding(b,YGEdgeAll,4);if(grow)YGNodeStyleSetFlexGrow(b,1);YGNodeRef t=YGNodeNew();YGNodeSetContext(t,(void*)(long)(5+(r*7+c)%20));YGNodeSetMeasureFunc(t,measure);YGNodeInsertChild(b,t,0);YGNodeInsertChild(row,b,c);lv[k++]=t;}}
 mc=0;YGNodeCalculateLayout(root,1280,720,YGDirectionLTR);long full=mc;mc=0;YGNodeSetContext(lv[42],(void*)(long)9);YGNodeMarkDirty(lv[42]);YGNodeCalculateLayout(root,1280,720,YGDirectionLTR);
 printf("wrap=%d grow=%d: measure calls full=%ld (100 texts), 1-dirty=%ld\n",wrap,grow,full,mc);YGNodeFreeRecursive(root);} }
