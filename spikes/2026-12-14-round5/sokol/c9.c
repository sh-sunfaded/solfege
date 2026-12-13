// C9 spike: sokol_gfx @2d763a0 GL core backend, headless via EGL surfaceless (Mesa llvmpipe).
// Measures CPU-side cost of: staging-buffer atlas uploads (N sub-region copies/frame),
// transient vertex buffer write, batched quad draw with K scissor changes.
// GPU timings on llvmpipe are NOT representative of a real GPU.
#define SOKOL_IMPL
#define SOKOL_GLCORE
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include "sokol_gfx.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

static int nlog=0; static void lg(const char* tag,uint32_t lvl,uint32_t id,const char* msg,uint32_t line,const char* fn,void* ud){(void)tag;(void)ud;(void)fn; if(nlog++<20) fprintf(stderr,"[sokol lvl%u id%u line%u] %s\n",lvl,id,line,msg?msg:"");}
static double now_ms(void){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return t.tv_sec*1e3+t.tv_nsec/1e6;}
static int cmpd(const void*a,const void*b){double x=*(double*)a,y=*(double*)b;return x<y?-1:x>y;}
static void pct(const char*tag,double*v,int n){qsort(v,n,sizeof(double),cmpd);printf("%-44s p50 %.4f  p99 %.4f  max %.4f ms\n",tag,v[n/2],v[(int)(n*0.99)],v[n-1]);}

static const char* vs =
"#version 410\nlayout(location=0) in vec2 pos; layout(location=1) in vec2 uv0; layout(location=2) in vec4 col0;\n"
"out vec2 uv; out vec4 col; void main(){ gl_Position=vec4(pos,0,1); uv=uv0; col=col0; }\n";
static const char* fs =
"#version 410\nuniform sampler2D tex_smp; in vec2 uv; in vec4 col; out vec4 frag;\n"
"void main(){ frag = col * texture(tex_smp, uv).r; }\n";

typedef struct { float x,y,u,v; uint32_t c; } vtx_t;

int main(int argc,char**argv){
  int frames = argc>1?atoi(argv[1]):2000;
  // --- EGL surfaceless context
  PFNEGLGETPLATFORMDISPLAYEXTPROC gpd=(PFNEGLGETPLATFORMDISPLAYEXTPROC)eglGetProcAddress("eglGetPlatformDisplayEXT");
  EGLDisplay dpy = gpd(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, NULL);
  EGLint maj,min; if(!eglInitialize(dpy,&maj,&min)){fprintf(stderr,"eglInitialize failed\n");return 1;}
  eglBindAPI(EGL_OPENGL_API);
  EGLint cfga[]={EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_BIT,EGL_NONE}; EGLConfig cfg; EGLint n;
  eglChooseConfig(dpy,cfga,&cfg,1,&n);
  EGLint ctxa[]={EGL_CONTEXT_MAJOR_VERSION,4,EGL_CONTEXT_MINOR_VERSION,3,EGL_CONTEXT_OPENGL_PROFILE_MASK,EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT,EGL_NONE};
  EGLContext ctx=eglCreateContext(dpy,n?cfg:NULL,EGL_NO_CONTEXT,ctxa);
  if(!ctx||!eglMakeCurrent(dpy,EGL_NO_SURFACE,EGL_NO_SURFACE,ctx)){fprintf(stderr,"ctx failed\n");return 1;}
  printf("GL: %s | %s\n", glGetString(GL_RENDERER), glGetString(GL_VERSION));

  sg_setup(&(sg_desc){ .logger.func=lg, .environment.defaults={.color_format=SG_PIXELFORMAT_RGBA8,.depth_format=SG_PIXELFORMAT_NONE,.sample_count=1} });
  if(!sg_isvalid()){fprintf(stderr,"sg_setup failed\n");return 1;}

  const int W=1280,H=720, AT=2048, G=32; // glyph cell 32x32 R8
  sg_image rt = sg_make_image(&(sg_image_desc){.usage.color_attachment=true,.width=W,.height=H,.pixel_format=SG_PIXELFORMAT_RGBA8});
  sg_view rtv = sg_make_view(&(sg_view_desc){.color_attachment.image=rt});
  sg_image atlas = sg_make_image(&(sg_image_desc){.usage.copy_dst=true,.width=AT,.height=AT,.pixel_format=SG_PIXELFORMAT_R8});
  sg_view atv = sg_make_view(&(sg_view_desc){.texture.image=atlas});
  sg_sampler smp = sg_make_sampler(&(sg_sampler_desc){.min_filter=SG_FILTER_LINEAR,.mag_filter=SG_FILTER_LINEAR});
  const size_t STG = 4u<<20;
  sg_buffer stg = sg_make_buffer(&(sg_buffer_desc){.usage={.staging_buffer=true,.write_transient=true,.copy_src=true},.size=STG});
  const int MAXQ=20000;
  sg_buffer vb = sg_make_buffer(&(sg_buffer_desc){.usage={.vertex_buffer=true,.write_transient=true},.size=sizeof(vtx_t)*6*MAXQ});
  sg_shader shd = sg_make_shader(&(sg_shader_desc){
    .vertex_func.source=vs,.fragment_func.source=fs,
    .attrs={[0]={.glsl_name="pos"},[1]={.glsl_name="uv0"},[2]={.glsl_name="col0"}},
    .views[0].texture={.stage=SG_SHADERSTAGE_FRAGMENT,.image_type=SG_IMAGETYPE_2D,.sample_type=SG_IMAGESAMPLETYPE_FLOAT},
    .samplers[0]={.stage=SG_SHADERSTAGE_FRAGMENT,.sampler_type=SG_SAMPLERTYPE_FILTERING},
    .texture_sampler_pairs[0]={.stage=SG_SHADERSTAGE_FRAGMENT,.view_slot=0,.sampler_slot=0,.glsl_name="tex_smp"}});
  sg_pipeline pip = sg_make_pipeline(&(sg_pipeline_desc){.shader=shd,
    .layout.attrs={[0].format=SG_VERTEXFORMAT_FLOAT2,[1].format=SG_VERTEXFORMAT_FLOAT2,[2].format=SG_VERTEXFORMAT_UBYTE4N},
    .colors[0]={.pixel_format=SG_PIXELFORMAT_RGBA8,.blend={.enabled=true,.src_factor_rgb=SG_BLENDFACTOR_SRC_ALPHA,.dst_factor_rgb=SG_BLENDFACTOR_ONE_MINUS_SRC_ALPHA}},
    .depth.pixel_format=SG_PIXELFORMAT_NONE});
  if(sg_query_pipeline_state(pip)!=SG_RESOURCESTATE_VALID){fprintf(stderr,"pipeline invalid\n");return 1;}

  uint8_t* glyphs = malloc(STG); for(size_t i=0;i<STG;i++) glyphs[i]=(uint8_t)(i*31);
  vtx_t* verts = malloc(sizeof(vtx_t)*6*MAXQ);
  double *cpu=malloc(sizeof(double)*frames), *tot=malloc(sizeof(double)*frames), *up=malloc(sizeof(double)*frames);

  int uploads_s[]={0,10,50,200}; int quads_s[]={400,2000}; int sc_s[]={1,10,100};
  int slot=0;
  for(int ui=0;ui<4;ui++) for(int qi=0;qi<2;qi++) for(int si=0;si<3;si++){
    int NU=uploads_s[ui], NQ=quads_s[qi], NS=sc_s[si];
    if(qi==0 && si==2) continue;
    for(int f=0; f<frames; f++){
      double t0=now_ms();
      // 1. atlas uploads: one transient write of NU glyph bitmaps, then NU sub-region copies
      if(NU>0){
        sg_write_buffer_transient(&(sg_write_buffer_desc){.src.data={glyphs,(size_t)NU*G*G},.dst.buffer=stg});
        for(int g=0; g<NU; g++){
          int cell=(slot++)%((AT/G)*(AT/G));
          sg_copy_buffer_to_image(&(sg_copy_buffer_to_image_desc){
            .src={.buffer=stg,.offset=(size_t)g*G*G,.bytes_per_row=G,.bytes_per_slice=G*G},
            .dst={.image=atlas,.x=(cell%(AT/G))*G,.y=(cell/(AT/G))*G},
            .size={.width=G,.height=G,.num_slices=1}});
        }
      }
      double t1=now_ms();
      // 2. build + write transient vertices
      for(int q=0;q<NQ;q++){
        float x=-1+(q%100)*0.02f, y=-1+(q/100)*0.02f, w=0.018f;
        vtx_t a={x,y,0,0,0xffffffff},b={x+w,y,1,0,0xffffffff},c={x+w,y+w,1,1,0xffffffff},d={x,y+w,0,1,0xffffffff};
        vtx_t* v=&verts[q*6]; v[0]=a;v[1]=b;v[2]=c;v[3]=a;v[4]=c;v[5]=d;
      }
      sg_write_buffer_transient(&(sg_write_buffer_desc){.src.data={verts,sizeof(vtx_t)*6*NQ},.dst.buffer=vb});
      // 3. pass with NS scissor segments
      sg_begin_pass(&(sg_pass){.action.colors[0]={.load_action=SG_LOADACTION_CLEAR,.clear_value={0,0,0,1}},.attachments.colors[0]=rtv});
      sg_apply_pipeline(pip);
      sg_apply_bindings(&(sg_bindings){.vertex_buffers[0]=vb,.views[0]=atv,.samplers[0]=smp});
      int per=NQ/NS;
      for(int s=0;s<NS;s++){
        sg_apply_scissor_rect((s*37)%W/2,(s*53)%H/2,W/2,H/2,true);
        sg_draw(s*per*6, per*6, 1);
      }
      sg_end_pass();
      sg_commit();
      double t2=now_ms();
      glFinish();
      double t3=now_ms();
      up[f]=t1-t0; cpu[f]=t2-t0; tot[f]=t3-t0;
    }
    char tag[96];
    printf("--- uploads=%d glyphs(32x32 R8)  quads=%d  scissor segments=%d\n",NU,NQ,NS);
    snprintf(tag,sizeof tag,"  upload calls only (CPU)"); pct(tag,up,frames);
    snprintf(tag,sizeof tag,"  sokol CPU submit (upload+verts+draw)"); pct(tag,cpu,frames);
    snprintf(tag,sizeof tag,"  incl. glFinish (llvmpipe, NOT a GPU)"); pct(tag,tot,frames);
  }
  fprintf(stderr,"sokol log lines: %d\n",nlog);
  sg_shutdown();
  return 0;
}
