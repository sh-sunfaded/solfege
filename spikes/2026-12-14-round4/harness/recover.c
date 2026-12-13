// 最小再現: Store を作り直して solfege_init を呼ぶだけ (trap なし) を繰り返す
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <wasm.h>
#include <wasmtime.h>
static unsigned char* readfile(const char*p,size_t*n){ FILE*f=fopen(p,"rb"); fseek(f,0,SEEK_END); *n=ftell(f); rewind(f); unsigned char*b=malloc(*n); if(fread(b,1,*n,f)!=*n)exit(1); fclose(f); return b; }
static wasm_trap_t* emit_u(void*e, wasmtime_caller_t*c, wasmtime_val_raw_t*a,size_t n){ return NULL; }
static wasm_trap_t* now_u(void*e, wasmtime_caller_t*c, wasmtime_val_raw_t*a,size_t n){ a[0].i64=1; return NULL; }
static void pr(const char*w, wasmtime_error_t*err, wasm_trap_t*t){ wasm_byte_vec_t m; if(err){wasmtime_error_message(err,&m);printf("%s err: %.*s\n",w,(int)m.size,m.data);} if(t){wasm_trap_message(t,&m);printf("%s trap: %.*s\n",w,(int)(m.size>200?200:m.size),m.data);} }
int main(int argc,char**argv){
  size_t n; unsigned char*w=readfile(argv[1],&n); int limit=atoi(argv[2]); int mode=atoi(argv[3]);
  wasm_config_t*cfg=wasm_config_new(); wasmtime_config_wasm_gc_set(cfg,1); wasmtime_config_wasm_function_references_set(cfg,1); wasmtime_config_wasm_exceptions_set(cfg,1); wasmtime_config_wasm_tail_call_set(cfg,1);
  wasm_engine_t*e=wasm_engine_new_with_config(cfg); wasmtime_module_t*m; pr("compile",wasmtime_module_new(e,w,n,&m),NULL);
  wasmtime_linker_t*l=wasmtime_linker_new(e);
  wasm_valtype_t*p[4]={wasm_valtype_new(WASM_I32),wasm_valtype_new(WASM_I64),wasm_valtype_new(WASM_I64),wasm_valtype_new(WASM_I64)}; wasm_valtype_vec_t ps,rs,ps0,rs1; wasm_valtype_vec_new(&ps,4,p); wasm_valtype_vec_new_empty(&rs);
  wasm_valtype_t*r1[1]={wasm_valtype_new(WASM_I64)}; wasm_valtype_vec_new_empty(&ps0); wasm_valtype_vec_new(&rs1,1,r1);
  wasmtime_linker_define_func_unchecked(l,"solfege",7,"emit_patch",10,wasm_functype_new(&ps,&rs),emit_u,0,0);
  wasmtime_linker_define_func_unchecked(l,"solfege",7,"now_ms",6,wasm_functype_new(&ps0,&rs1),now_u,0,0);
  for(int i=0;i<5;i++){
    wasmtime_store_t*s=wasmtime_store_new(e,0,0); wasmtime_context_t*c=wasmtime_store_context(s);
    if(limit) wasmtime_store_limiter(s,(int64_t)limit<<20,-1,-1,-1,-1);
    wasmtime_instance_t in; wasm_trap_t*t=0; wasmtime_error_t*err=wasmtime_linker_instantiate(l,c,m,&in,&t); pr("inst",err,t); if(err||t) return 1;
    wasmtime_extern_t ex; wasmtime_instance_export_get(c,&in,"solfege_event",13,&ex);
    if(mode==1){ wasmtime_val_t a[4],r; a[0].kind=WASMTIME_I32;a[0].of.i32=99; for(int j=1;j<4;j++){a[j].kind=WASMTIME_I64;a[j].of.i64=0;} t=0; err=wasmtime_func_call(c,&ex.of.func,a,4,&r,1,&t); printf("iter %d throw -> %s\n",i,(err||t)?"trapped":"ok"); }
    else { wasmtime_val_t a[4],r; a[0].kind=WASMTIME_I32;a[0].of.i32=1; for(int j=1;j<4;j++){a[j].kind=WASMTIME_I64;a[j].of.i64=0;} t=0; err=wasmtime_func_call(c,&ex.of.func,a,4,&r,1,&t); pr("event",err,t); printf("iter %d ok r=%d\n",i,r.of.i32); }
    wasmtime_store_delete(s);
  }
  return 0;
}
