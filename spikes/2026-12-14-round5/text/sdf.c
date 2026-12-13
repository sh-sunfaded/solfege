#include <ft2build.h>
#include FT_FREETYPE_H
#include FT_MODULE_H
#include <hb.h>
#include <hb-ft.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
static double now_ms(void){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return t.tv_sec*1e3+t.tv_nsec/1e6;}
static int cmpd(const void*a,const void*b){double x=*(double*)a,y=*(double*)b;return x<y?-1:x>y;}
int main(int argc,char**argv){ FT_Library ft; FT_Init_FreeType(&ft); FT_Face face; FT_New_Face(ft,argv[1],0,&face);
  hb_font_t*font=hb_ft_font_create_referenced(face); hb_buffer_t*buf=hb_buffer_create();
  hb_buffer_add_utf8(buf,"クエスト「森の奥へ」を受注しましたスコア勇者設定音量言語保存",-1,0,-1); hb_buffer_guess_segment_properties(buf); hb_shape(font,buf,NULL,0);
  unsigned n; hb_glyph_info_t*gi=hb_buffer_get_glyph_infos(buf,&n); static double v[10000];
  int spreads[]={2,4,8}; int sizes[]={24,32,48};
  for(int s=0;s<3;s++){ FT_Int sp=spreads[s]; FT_Property_Set(ft,"sdf","spread",&sp); FT_Property_Set(ft,"bsdf","spread",&sp);
   for(int z=0;z<3;z++){ FT_Set_Pixel_Sizes(face,0,sizes[z]);
    for(int mode=0;mode<2;mode++){ int k=0;
     for(unsigned j=0;j<n;j++){ double a=now_ms(); FT_Load_Glyph(face,gi[j].codepoint,FT_LOAD_DEFAULT);
       if(mode==1) FT_Render_Glyph(face->glyph,FT_RENDER_MODE_NORMAL); // bitmap first -> bsdf
       int e=FT_Render_Glyph(face->glyph,FT_RENDER_MODE_SDF); v[k++]=now_ms()-a; if(e){printf("err %d\n",e);} }
     qsort(v,k,sizeof(double),cmpd); printf("spread %d size %2dpx %-12s p50 %8.1f us p99 %8.1f us\n",sp,sizes[z],mode?"bsdf(bitmap)":"sdf(outline)",v[k/2]*1000,v[k*99/100]*1000); } } }
  return 0; }
