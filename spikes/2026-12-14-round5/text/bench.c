// HarfBuzz 15.1.0 + FreeType 2.15.0 bench (C10 timing part, C13 text portion). Quality images: render.c.
#include <ft2build.h>
#include FT_FREETYPE_H
#include <hb.h>
#include <hb-ft.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
static double now_ms(void){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return t.tv_sec*1e3+t.tv_nsec/1e6;}
static int cmpd(const void*a,const void*b){double x=*(double*)a,y=*(double*)b;return x<y?-1:x>y;}
static void stats(const char*n,double*v,int k,double scale,const char*unit){qsort(v,k,sizeof(double),cmpd);printf("%-46s p50 %8.3f  p99 %8.3f %s\n",n,v[k/2]*scale,v[k*99/100]*scale,unit);}
static const char* lines[]={"スコア 12,345 / ハイスコア 99,999","HP 120/150  MP 30/80","クエスト「森の奥へ」を受注しました","Lv.42 勇者アリス","アイテムを手に入れた！ ×3","設定 / 音量 80% / 言語: 日本語","Press [Enter] to continue","ゲームを保存しますか？ はい いいえ"};
int main(int argc,char**argv){
  const char* path=argv[1]; FT_Library ft; FT_Init_FreeType(&ft);
  double t0=now_ms(); FT_Face face; if(FT_New_Face(ft,path,0,&face)){fprintf(stderr,"face fail\n");return 1;}
  double tload=now_ms()-t0; printf("FT_New_Face %s: %.2f ms, glyphs=%ld\n",path,tload,face->num_glyphs);
  FT_Set_Pixel_Sizes(face,0,16); hb_font_t* font=hb_ft_font_create_referenced(face);
  static double v[200000]; int N=20000;
  // shaping one line (uncached)
  hb_buffer_t* buf=hb_buffer_create();
  for(int i=0;i<N;i++){ const char*s=lines[i%8]; hb_buffer_clear_contents(buf); hb_buffer_add_utf8(buf,s,-1,0,-1); hb_buffer_guess_segment_properties(buf);
    double a=now_ms(); hb_shape(font,buf,NULL,0); v[i]=now_ms()-a; }
  stats("hb_shape 1 line (~15 chars, ja+latin)",v,N,1000,"us");
  // HUD: 100 lines shaped in one frame (all changed)
  for(int f=0;f<2000;f++){ double a=now_ms(); for(int k=0;k<100;k++){ const char*s=lines[(f+k)%8]; hb_buffer_clear_contents(buf); hb_buffer_add_utf8(buf,s,-1,0,-1); hb_buffer_guess_segment_properties(buf); hb_shape(font,buf,NULL,0);} v[f]=now_ms()-a; }
  stats("100 lines shaped per frame (all changed)",v,2000,1,"ms");
  // collect unique glyph ids
  unsigned gids[4096]; int ng=0;
  for(int l=0;l<8;l++){ hb_buffer_clear_contents(buf); hb_buffer_add_utf8(buf,lines[l],-1,0,-1); hb_buffer_guess_segment_properties(buf); hb_shape(font,buf,NULL,0);
    unsigned n; hb_glyph_info_t* gi=hb_buffer_get_glyph_infos(buf,&n); for(unsigned j=0;j<n;j++){int dup=0;for(int q=0;q<ng;q++)if(gids[q]==gi[j].codepoint)dup=1; if(!dup)gids[ng++]=gi[j].codepoint;} }
  printf("unique glyphs in sample: %d\n",ng);
  int sizes[]={12,16,20,24,32,48};
  for(int si=0;si<6;si++){ FT_Set_Pixel_Sizes(face,0,sizes[si]); int k=0;
    for(int rep=0;rep<20;rep++) for(int g=0;g<ng;g++){ double a=now_ms(); FT_Load_Glyph(face,gids[g],FT_LOAD_DEFAULT); FT_Render_Glyph(face->glyph,FT_RENDER_MODE_NORMAL); v[k++]=now_ms()-a; }
    char nm[64]; snprintf(nm,64,"raster AA %2dpx per glyph",sizes[si]); stats(nm,v,k,1000,"us");
    k=0; for(int rep=0;rep<5;rep++) for(int g=0;g<ng;g++){ double a=now_ms(); FT_Load_Glyph(face,gids[g],FT_LOAD_DEFAULT); int e=FT_Render_Glyph(face->glyph,FT_RENDER_MODE_SDF); if(e){printf("sdf err %d\n",e);break;} v[k++]=now_ms()-a; }
    snprintf(nm,64,"raster SDF %2dpx per glyph",sizes[si]); if(k) stats(nm,v,k,1000,"us"); }
  hb_buffer_destroy(buf); hb_font_destroy(font); FT_Done_FreeType(ft); return 0; }
