#define _POSIX_C_SOURCE 200809L
#define _DEFAULT_SOURCE
#include <wasmtime.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
typedef void (*patch_cb)(int, long long, long long, long long);
static patch_cb g_cb; static int g_mode; static long long g_buf[65536*4]; static int g_len;
void sh_set_mode(int m){g_mode=m;} long long* sh_buf(void){return g_buf;} int sh_take_len(void){int l=g_len; g_len=0; return l;}
 static wasm_engine_t* eng; static wasmtime_store_t* st; static wasmtime_context_t* cx;
static wasmtime_func_t f_echo, f_end; static volatile int stop_epoch;
static void* epoch_thr(void* a){ (void)a; while(!stop_epoch){ usleep(1000); wasmtime_engine_increment_epoch(eng);} return NULL; }
static wasm_trap_t* emit_patch(void* env, wasmtime_caller_t* c, wasmtime_val_raw_t* a, size_t n){
  (void)env;(void)c;(void)n; if(g_mode==0) g_cb(a[0].i32, a[1].i64, a[2].i64, a[3].i64); else if(g_len<65536){ long long* q=g_buf+g_len*4; q[0]=a[0].i32; q[1]=a[1].i64; q[2]=a[2].i64; q[3]=a[3].i64; g_len++; } return NULL; }
static wasm_trap_t* now_ms(void* env, wasmtime_caller_t* c, wasmtime_val_raw_t* a, size_t n){ (void)env;(void)c;(void)n; a[0].i64=0; return NULL; }
static int fail(const char* w, wasmtime_error_t* e, wasm_trap_t* t){ wasm_byte_vec_t m; if(e){wasmtime_error_message(e,&m);} else {wasm_trap_message(t,&m);} fprintf(stderr,"%s: %.*s\n",w,(int)m.size,m.data); return -1; }
int sh_init(const char* path, patch_cb cb){
  g_cb=cb; wasm_config_t* cfg=wasm_config_new(); wasmtime_config_wasm_gc_set(cfg,1); wasmtime_config_wasm_function_references_set(cfg,1);
  wasmtime_config_wasm_exceptions_set(cfg,1); wasmtime_config_wasm_tail_call_set(cfg,1); wasmtime_config_epoch_interruption_set(cfg,1);
  eng=wasm_engine_new_with_config(cfg);
  FILE* fp=fopen(path,"rb"); if(!fp) return -2; fseek(fp,0,SEEK_END); long sz=ftell(fp); fseek(fp,0,SEEK_SET); wasm_byte_vec_t b; wasm_byte_vec_new_uninitialized(&b,sz); fread(b.data,1,sz,fp); fclose(fp);
  wasmtime_module_t* m; wasmtime_error_t* e=wasmtime_module_new(eng,(uint8_t*)b.data,b.size,&m); if(e) return fail("compile",e,NULL);
  st=wasmtime_store_new(eng,NULL,NULL); cx=wasmtime_store_context(st); wasmtime_context_set_epoch_deadline(cx,1000);
  wasmtime_linker_t* l=wasmtime_linker_new(eng);
  wasm_valtype_t* p4[4]={wasm_valtype_new_i32(),wasm_valtype_new_i64(),wasm_valtype_new_i64(),wasm_valtype_new_i64()}; wasm_valtype_vec_t pv,rv; wasm_valtype_vec_new(&pv,4,p4); wasm_valtype_vec_new_empty(&rv);
  wasm_functype_t* ft=wasm_functype_new(&pv,&rv); e=wasmtime_linker_define_func_unchecked(l,"solfege",7,"emit_patch",10,ft,emit_patch,NULL,NULL); if(e) return fail("def",e,NULL);
  wasm_valtype_vec_t p0,r1; wasm_valtype_vec_new_empty(&p0); wasm_valtype_t* r[1]={wasm_valtype_new_i64()}; wasm_valtype_vec_new(&r1,1,r);
  e=wasmtime_linker_define_func_unchecked(l,"solfege",7,"now_ms",6,wasm_functype_new(&p0,&r1),now_ms,NULL,NULL); if(e) return fail("def2",e,NULL);
  wasmtime_instance_t in; wasm_trap_t* t=NULL; e=wasmtime_linker_instantiate(l,cx,m,&in,&t); if(e||t) return fail("inst",e,t);
  wasmtime_extern_t x; if(!wasmtime_instance_export_get(cx,&in,"echo",4,&x)) return -3; f_echo=x.of.func;
  if(!wasmtime_instance_export_get(cx,&in,"solfege_end_frame_n",19,&x)) return -4; f_end=x.of.func;
  wasmtime_extern_t xi; if(wasmtime_instance_export_get(cx,&in,"solfege_init",12,&xi)){ wasmtime_val_raw_t r0[1]; e=wasmtime_func_call_unchecked(cx,&xi.of.func,r0,1,&t); if(e||t) return fail("init",e,t);} 
  pthread_t th; pthread_create(&th,NULL,epoch_thr,NULL); pthread_detach(th); return 0; }
long long sh_echo(long long v){ wasmtime_val_raw_t r[1]; r[0].i64=v; wasm_trap_t* t=NULL; wasmtime_context_set_epoch_deadline(cx,100); wasmtime_error_t* e=wasmtime_func_call_unchecked(cx,&f_echo,r,1,&t); if(e||t){fail("echo",e,t); return -1;} return r[0].i64; }
int sh_end_frame(int n){ wasmtime_val_raw_t r[1]; r[0].i32=n; wasm_trap_t* t=NULL; wasmtime_context_set_epoch_deadline(cx,100); wasmtime_error_t* e=wasmtime_func_call_unchecked(cx,&f_end,r,1,&t); if(e||t){fail("end",e,t); return -1;} return r[0].i32; }
double sh_now(void){ struct timespec ts; clock_gettime(CLOCK_MONOTONIC,&ts); return ts.tv_sec+ts.tv_nsec*1e-9; }
void sh_stop(void){ stop_epoch=1; }
