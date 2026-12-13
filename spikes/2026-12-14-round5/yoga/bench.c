// Yoga v3.0.2 layout bench (C11 / C13 layout portion). gcc + libyogacore.a (link with g++).
#include <yoga/Yoga.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
static double now_ms(void){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return t.tv_sec*1e3+t.tv_nsec/1e6;}
static long measure_calls=0;
static YGSize measure(YGNodeConstRef n, float w, YGMeasureMode wm, float h, YGMeasureMode hm){
  (void)h;(void)hm; measure_calls++;
  int len=(int)(long)YGNodeGetContext(n); float tw=len*8.0f; // 8px/char mock text
  if(wm!=YGMeasureModeUndefined && tw>w){ int lines=(int)(tw/w)+1; YGSize s={w,lines*16.0f}; return s;}
  YGSize s={tw,16.0f}; return s;}
static int cmpd(const void*a,const void*b){double x=*(double*)a,y=*(double*)b;return x<y?-1:x>y;}
static void stats(const char*name,double*v,int n){qsort(v,n,sizeof(double),cmpd);printf("%-38s p50 %.4f ms  p99 %.4f ms  max %.4f ms\n",name,v[n/2],v[n*99/100],v[n-1]);}
// build tree: rows x cols, each cell = box(padding) + text leaf
static YGNodeRef leaves[100000]; static int nleaves;
static YGNodeRef build(int rows,int cols){
  YGNodeRef root=YGNodeNew(); YGNodeStyleSetWidth(root,1280); YGNodeStyleSetHeight(root,720);
  YGNodeStyleSetFlexDirection(root,YGFlexDirectionColumn); nleaves=0;
  for(int r=0;r<rows;r++){ YGNodeRef row=YGNodeNew(); YGNodeStyleSetFlexDirection(row,YGFlexDirectionRow); YGNodeStyleSetFlexWrap(row,YGWrapWrap);
    YGNodeStyleSetPadding(row,YGEdgeAll,2); YGNodeInsertChild(root,row,r);
    for(int c=0;c<cols;c++){ YGNodeRef box=YGNodeNew(); YGNodeStyleSetPadding(box,YGEdgeAll,4); YGNodeStyleSetMargin(box,YGEdgeAll,2); YGNodeStyleSetFlexGrow(box,1);
      YGNodeRef t=YGNodeNew(); YGNodeSetContext(t,(void*)(long)(5+(r*7+c)%20)); YGNodeSetMeasureFunc(t,measure);
      YGNodeInsertChild(box,t,0); YGNodeInsertChild(row,box,c); leaves[nleaves++]=t; } }
  return root; }
int main(int argc,char**argv){
  int N=argc>1?atoi(argv[1]):2000; static double v[20000];
  int shapes[][2]={{10,5},{10,10},{20,25},{50,50},{100,100}};
  for(int s=0;s<5;s++){ int R=shapes[s][0],C=shapes[s][1]; int nodes=1+R+R*C*2; char nm[64];
    int iters = nodes>5000? 200 : N;
    // full layout from scratch (build excluded)
    for(int i=0;i<iters;i++){ YGNodeRef root=build(R,C); double t0=now_ms(); YGNodeCalculateLayout(root,1280,720,YGDirectionLTR); v[i]=now_ms()-t0; YGNodeFreeRecursive(root);} 
    snprintf(nm,64,"full layout %d nodes",nodes); stats(nm,v,iters);
    YGNodeRef root=build(R,C); YGNodeCalculateLayout(root,1280,720,YGDirectionLTR);
    // 1 text changes per frame
    for(int i=0;i<iters;i++){ YGNodeRef t=leaves[i%nleaves]; YGNodeSetContext(t,(void*)(long)(5+(i%23))); YGNodeMarkDirty(t);
      double t0=now_ms(); YGNodeCalculateLayout(root,1280,720,YGDirectionLTR); v[i]=now_ms()-t0; }
    snprintf(nm,64,"1 text dirty, %d nodes",nodes); stats(nm,v,iters);
    // 10% of texts change per frame
    for(int i=0;i<iters;i++){ for(int k=0;k<nleaves/10+1;k++){YGNodeRef t=leaves[(i*13+k*7)%nleaves]; YGNodeSetContext(t,(void*)(long)(5+((i+k)%23))); YGNodeMarkDirty(t);} 
      double t0=now_ms(); YGNodeCalculateLayout(root,1280,720,YGDirectionLTR); v[i]=now_ms()-t0; }
    snprintf(nm,64,"10%% text dirty, %d nodes",nodes); stats(nm,v,iters);
    // style-only change on a box (padding)
    for(int i=0;i<iters;i++){ YGNodeRef b=YGNodeGetParent(leaves[i%nleaves]); YGNodeStyleSetPadding(b,YGEdgeAll,(float)(3+i%3));
      double t0=now_ms(); YGNodeCalculateLayout(root,1280,720,YGDirectionLTR); v[i]=now_ms()-t0; }
    snprintf(nm,64,"1 padding change, %d nodes",nodes); stats(nm,v,iters);
    // no change
    for(int i=0;i<iters;i++){ double t0=now_ms(); YGNodeCalculateLayout(root,1280,720,YGDirectionLTR); v[i]=now_ms()-t0; }
    snprintf(nm,64,"no change, %d nodes",nodes); stats(nm,v,iters);
    YGNodeFreeRecursive(root); }
  printf("measure calls total: %ld\n",measure_calls); return 0; }
