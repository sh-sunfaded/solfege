// Solfege I0a 前段スパイク: Scala.js bare WasmModule を wasmtime v51 C API で往復させて計測する
// これはフレームワーク本体ではなく、SPEC §21 / C1-C4,C7 の証拠集め用の使い捨てコード。
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <pthread.h>
#include <unistd.h>
#include <wasm.h>
#include <wasmtime.h>

static double now_s(void){ struct timespec t; clock_gettime(CLOCK_MONOTONIC,&t); return t.tv_sec + t.tv_nsec*1e-9; }
static long rss_kb(void){ FILE*f=fopen("/proc/self/statm","r"); long a,b; if(fscanf(f,"%ld %ld",&a,&b)!=2)b=0; fclose(f); return b*sysconf(_SC_PAGESIZE)/1024; }

static void die(const char*what, wasmtime_error_t*err, wasm_trap_t*trap){
  wasm_byte_vec_t msg;
  if(err){ wasmtime_error_message(err,&msg); fprintf(stderr,"%s: error: %.*s\n",what,(int)msg.size,msg.data); wasm_byte_vec_delete(&msg); }
  if(trap){ wasm_trap_message(trap,&msg); fprintf(stderr,"%s: trap: %.*s\n",what,(int)msg.size,msg.data); wasm_byte_vec_delete(&msg); }
  exit(1);
}
// エラー/trap を文字列化して返す (計測用ログ)
static void describe(const char*what, wasmtime_error_t*err, wasm_trap_t*trap){
  wasm_byte_vec_t msg;
  if(err){ wasmtime_error_message(err,&msg); printf("  %s -> error: %.*s\n",what,(int)(msg.size>300?300:msg.size),msg.data); wasm_byte_vec_delete(&msg); wasmtime_error_delete(err);}
  if(trap){ wasmtime_trap_code_t code; bool hc = wasmtime_trap_code(trap,&code);
    wasm_trap_message(trap,&msg); printf("  %s -> trap(code=%d%s): %.*s\n",what,hc?(int)code:-1,hc?"":" none",(int)(msg.size>300?300:msg.size),msg.data); wasm_byte_vec_delete(&msg); wasm_trap_delete(trap);}
  if(!err&&!trap) printf("  %s -> ok\n",what);
}

static long patch_count = 0; static long long patch_sum = 0;
static wasm_trap_t* emit_patch_checked(void*env, wasmtime_caller_t*c, const wasmtime_val_t*args,size_t na, wasmtime_val_t*res,size_t nr){
  patch_count++; patch_sum += args[1].of.i64 + args[2].of.i64 + args[3].of.i64 + args[0].of.i32; return NULL; }
static wasm_trap_t* emit_patch_unchecked(void*env, wasmtime_caller_t*c, wasmtime_val_raw_t*a,size_t n){
  patch_count++; patch_sum += a[1].i64 + a[2].i64 + a[3].i64 + a[0].i32; return NULL; }
static wasm_trap_t* now_ms_unchecked(void*env, wasmtime_caller_t*c, wasmtime_val_raw_t*a,size_t n){ a[0].i64 = 12345; return NULL; }

static wasm_functype_t* ft(int np, wasm_valkind_t*p, int nr, wasm_valkind_t*r){
  wasm_valtype_vec_t ps, rs; wasm_valtype_t* pv[8]; wasm_valtype_t* rv[2];
  for(int i=0;i<np;i++) pv[i]=wasm_valtype_new(p[i]); for(int i=0;i<nr;i++) rv[i]=wasm_valtype_new(r[i]);
  wasm_valtype_vec_new(&ps,np,pv); wasm_valtype_vec_new(&rs,nr,rv); return wasm_functype_new(&ps,&rs);
}

// epoch タイマー: C 側スレッド (SPEC §15.1)
static volatile int epoch_run = 1; static wasm_engine_t* g_engine;
static void* epoch_thread(void*_){ while(epoch_run){ usleep(1000); wasmtime_engine_increment_epoch(g_engine);} return NULL; }

typedef struct { wasmtime_store_t*store; wasmtime_context_t*ctx; wasmtime_instance_t inst; } Inst;
static int use_fuel=0, use_epoch=1, unchecked_host=1;

static wasm_engine_t* make_engine(int fuel, int epoch){
  wasm_config_t*cfg = wasm_config_new();
  wasmtime_config_wasm_gc_set(cfg,true); wasmtime_config_wasm_function_references_set(cfg,true);
  wasmtime_config_wasm_exceptions_set(cfg,true); wasmtime_config_wasm_tail_call_set(cfg,true);
  wasmtime_config_consume_fuel_set(cfg,fuel); wasmtime_config_epoch_interruption_set(cfg,epoch);
  if(getenv("PULLEY")){ wasmtime_error_t*e=wasmtime_config_target_set(cfg,"pulley64"); if(e) die("pulley target",e,NULL); }
  return wasm_engine_new_with_config(cfg);
}
static wasmtime_linker_t* make_linker(wasm_engine_t*e){
  wasmtime_linker_t*l = wasmtime_linker_new(e);
  wasm_valkind_t p4[4]={WASM_I32,WASM_I64,WASM_I64,WASM_I64}; wasm_valkind_t r1[1]={WASM_I64};
  wasm_functype_t*t1=ft(4,p4,0,NULL), *t2=ft(0,NULL,1,r1);
  wasmtime_error_t*err;
  if(unchecked_host) err=wasmtime_linker_define_func_unchecked(l,"solfege",7,"emit_patch",10,t1,emit_patch_unchecked,NULL,NULL);
  else err=wasmtime_linker_define_func(l,"solfege",7,"emit_patch",10,t1,emit_patch_checked,NULL,NULL);
  if(err) die("define emit_patch",err,NULL);
  err=wasmtime_linker_define_func_unchecked(l,"solfege",7,"now_ms",6,t2,now_ms_unchecked,NULL,NULL); if(err) die("define now_ms",err,NULL);
  wasm_functype_delete(t1); wasm_functype_delete(t2); return l;
}
static int instantiate(wasm_engine_t*e, wasmtime_linker_t*l, wasmtime_module_t*m, Inst*out, int64_t memlimit){
  out->store = wasmtime_store_new(e,NULL,NULL); out->ctx = wasmtime_store_context(out->store);
  if(memlimit>0) wasmtime_store_limiter(out->store, memlimit, -1,-1,-1,-1);
  if(use_epoch) wasmtime_context_set_epoch_deadline(out->ctx, 1000); // init 用の長い deadline (A13)
  if(use_fuel) wasmtime_context_set_fuel(out->ctx, 1000000000ULL);
  wasm_trap_t*trap=NULL; wasmtime_error_t*err=wasmtime_linker_instantiate(l,out->ctx,m,&out->inst,&trap);
  if(err||trap){ describe("instantiate",err,trap); return 0; }
  return 1;
}
static wasmtime_func_t getf(Inst*in,const char*name){
  wasmtime_extern_t ex; if(!wasmtime_instance_export_get(in->ctx,&in->inst,name,strlen(name),&ex)||ex.kind!=WASMTIME_EXTERN_FUNC){fprintf(stderr,"no export %s\n",name);exit(1);} return ex.of.func;
}
static int DEADLINE=4; static void refuel(Inst*in){ if(use_epoch) wasmtime_context_set_epoch_deadline(in->ctx, DEADLINE); if(use_fuel) wasmtime_context_set_fuel(in->ctx, 100000000ULL); }
// ---- C6: 自前リアクティブコアの 1 フレーム時間 ----
static int cmpd(const void*a,const void*b){double x=*(double*)a,y=*(double*)b;return x<y?-1:x>y;}
int main(int argc,char**argv){
  FILE*f=fopen(argv[1],"rb"); fseek(f,0,SEEK_END); long sz=ftell(f); fseek(f,0,SEEK_SET); char*buf=malloc(sz); fread(buf,1,sz,f); fclose(f);
  if(getenv("DEADLINE")) DEADLINE=atoi(getenv("DEADLINE")); use_epoch=1; g_engine=make_engine(0,1); pthread_t th; pthread_create(&th,NULL,epoch_thread,NULL);
  printf("engine is_pulley=%d\n",(int)wasmtime_engine_is_pulley(g_engine));
  wasmtime_module_t*m; wasmtime_error_t*err=wasmtime_module_new(g_engine,(uint8_t*)buf,sz,&m); if(err) die("compile",err,NULL);
  wasmtime_linker_t*l=make_linker(g_engine); Inst in; if(!instantiate(g_engine,l,m,&in,32<<20)) return 1;
  wasmtime_func_t finit=getf(&in,"solfege_init"), fb=getf(&in,"bench_frame"), fs=getf(&in,"stat");
  wasm_trap_t*trap=NULL; wasmtime_val_raw_t a[2];
  double t0=now_s(); err=wasmtime_func_call_unchecked(in.ctx,&finit,a,2,&trap); if(err||trap) die("init",err,trap);
  printf("init (setup 100-node HUD bindings + first flush): %.3f ms, patches=%ld\n",(now_s()-t0)*1e3,patch_count);
  const char* names[]={"0 idle (flush only)","1 one row changes","2 header 2 texts","3 hp -> 100 rows (diamond)","4 all 100 rows change","5 glitch check","6 build 100 strings only","7 build+utf8 100 strings","8 encode+emit 100 fixed str","9 emit 100 numeric patches","10 Rx numeric-only 100 rows","11 fast utf8 emit 100 fixed","12 concat+fast emit 100","13 all 100 rows, fast utf8"};
  int N=argc>2?atoi(argv[2]):20000; double*v=malloc(sizeof(double)*N);
  for(int sc=0;sc<14;sc++){ long p0=patch_count; wasmtime_val_raw_t r[1]; r[0].i32=0; err=wasmtime_func_call_unchecked(in.ctx,&fs,r,1,&trap); long rc0=r[0].i64;
    for(int i=0;i<N;i++){ refuel(&in); a[0].i32=sc; a[1].i32=i+1; double s=now_s(); err=wasmtime_func_call_unchecked(in.ctx,&fb,a,2,&trap); v[i]=(now_s()-s)*1e3; if(err||trap) die("frame",err,trap);} 
    r[0].i32=0; wasmtime_func_call_unchecked(in.ctx,&fs,r,1,&trap); long rc1=r[0].i64;
    qsort(v,N,sizeof(double),cmpd); printf("%-30s p50 %.4f ms  p99 %.4f ms  max %.4f ms  patches/frame %.1f  recomputes/frame %.1f\n",names[sc],v[N/2],v[N*99/100],v[N-1],(patch_count-p0)/(double)N,(rc1-rc0)/(double)N); }
  wasmtime_val_raw_t r[1]; r[0].i32=1; wasmtime_func_call_unchecked(in.ctx,&fs,r,1,&trap); printf("glitches observed: %ld\n",(long)r[0].i64);
  epoch_run=0; pthread_join(th,NULL); return 0; }
