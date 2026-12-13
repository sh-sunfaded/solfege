// C10 sample images: one line at several sizes, AA bitmap (hinted, per-size) vs SDF (generated once at BASE px, scaled + smoothstep).
#include <ft2build.h>
#include FT_FREETYPE_H
#include FT_MODULE_H
#include <hb.h>
#include <hb-ft.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#define W 620
#define H 760
static unsigned char canvas[H][W];
typedef struct { int w,h,left,top,pitch; unsigned char* buf; } Gl;
static Gl sdfc[65536]; static int have[65536];
static const char* TXT="クエスト「森の奥へ」を受注しました 鬱 驚 Lv.42 HP 120";
static int BASE=32, SPREAD=4;
static void blit_aa(int x,int y,FT_Bitmap*b){ for(unsigned r=0;r<b->rows;r++)for(unsigned c=0;c<b->width;c++){int X=x+c,Y=y+r;if(X<0||Y<0||X>=W||Y>=H)continue;int v=b->buffer[r*b->pitch+c];int o=canvas[Y][X]; canvas[Y][X]= o<v?v:o; } }
static float samp(Gl*g,float u,float v){ // bilinear, outside = 0 distance-coded
  int x0=(int)floorf(u),y0=(int)floorf(v); float fx=u-x0,fy=v-y0; float s=0; for(int dy=0;dy<2;dy++)for(int dx=0;dx<2;dx++){int X=x0+dx,Y=y0+dy;float val=(X<0||Y<0||X>=g->w||Y>=g->h)?0:g->buf[Y*g->pitch+X]; s+=val*(dx?fx:1-fx)*(dy?fy:1-fy);} return s/255.0f; }
int main(int argc,char**argv){ FT_Library ft; FT_Init_FreeType(&ft); FT_Face face; FT_New_Face(ft,argv[1],0,&face); FT_Int sp=SPREAD; FT_Property_Set(ft,"bsdf","spread",&sp);
  hb_font_t*font=hb_ft_font_create_referenced(face); int sizes[]={12,14,16,20,24,28,32}; int ys=10;
  // SDF cache at BASE
  FT_Set_Pixel_Sizes(face,0,BASE);
  for(int si=0;si<7;si++){ int px=sizes[si]; FT_Set_Pixel_Sizes(face,0,px); hb_ft_font_changed(font);
    hb_buffer_t*b=hb_buffer_create(); hb_buffer_add_utf8(b,TXT,-1,0,-1); hb_buffer_guess_segment_properties(b); hb_shape(font,b,NULL,0);
    unsigned n; hb_glyph_info_t*gi=hb_buffer_get_glyph_infos(b,&n); hb_glyph_position_t*gp=hb_buffer_get_glyph_positions(b,&n);
    int base=ys+px; float pen=10;
    // left half: AA bitmap
    for(unsigned j=0;j<n;j++){ FT_Load_Glyph(face,gi[j].codepoint,FT_LOAD_DEFAULT); FT_Render_Glyph(face->glyph,FT_RENDER_MODE_NORMAL);
      blit_aa((int)(pen+gp[j].x_offset/64.0f)+face->glyph->bitmap_left, base-face->glyph->bitmap_top,&face->glyph->bitmap); pen+=gp[j].x_advance/64.0f; }
    // right half: SDF scaled
    pen=10; base+=px+px/3+4; float sc=(float)px/BASE;
    for(unsigned j=0;j<n;j++){ unsigned g=gi[j].codepoint; if(!have[g]){ FT_Set_Pixel_Sizes(face,0,BASE); FT_Load_Glyph(face,g,FT_LOAD_DEFAULT|FT_LOAD_NO_HINTING); FT_Render_Glyph(face->glyph,FT_RENDER_MODE_NORMAL); FT_Render_Glyph(face->glyph,FT_RENDER_MODE_SDF);
        FT_Bitmap*bm=&face->glyph->bitmap; Gl*q=&sdfc[g]; q->w=bm->width;q->h=bm->rows;q->pitch=bm->pitch;q->left=face->glyph->bitmap_left;q->top=face->glyph->bitmap_top; q->buf=malloc(bm->rows*bm->pitch); memcpy(q->buf,bm->buffer,bm->rows*bm->pitch); have[g]=1; FT_Set_Pixel_Sizes(face,0,px);}
      Gl*q=&sdfc[g]; float ox=pen+gp[j].x_offset/64.0f+q->left*sc, oy=base-q->top*sc; int gw=(int)ceilf(q->w*sc)+1, gh=(int)ceilf(q->h*sc)+1;
      float aaw=0.5f/(SPREAD*sc)*0.5f; // ~0.5px in distance units (dist mapped over 2*spread)
      for(int r=0;r<gh;r++)for(int c=0;c<gw;c++){ int X=(int)floorf(ox)+c,Y=(int)floorf(oy)+r; if(X<0||Y<0||X>=W||Y>=H)continue; float u=(X+0.5f-ox)/sc-0.5f, v=(Y+0.5f-oy)/sc-0.5f; float d=samp(q,u,v);
        float t=(d-(0.5f-aaw))/(2*aaw); if(t<0)t=0; if(t>1)t=1; t=t*t*(3-2*t); int val=(int)(t*255); if(canvas[Y][X]<val)canvas[Y][X]=val; }
      pen+=gp[j].x_advance/64.0f; }
    ys+=2*(px+px/3+4)+6; hb_buffer_destroy(b); }
  FILE*f=fopen(argv[2],"wb"); fprintf(f,"P5 %d %d 255\n",W,H); for(int y=0;y<H;y++)for(int x=0;x<W;x++)fputc(255-canvas[y][x],f); fclose(f); return 0; }
