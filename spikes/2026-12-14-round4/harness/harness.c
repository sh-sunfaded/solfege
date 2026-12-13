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
static void refuel(Inst*in){ if(use_epoch) wasmtime_context_set_epoch_deadline(in->ctx, 4); if(use_fuel) wasmtime_context_set_fuel(in->ctx, 100000000ULL); }

static unsigned char* readfile(const char*p,size_t*n){ FILE*f=fopen(p,"rb"); if(!f){perror(p);exit(1);} fseek(f,0,SEEK_END); *n=ftell(f); rewind(f); unsigned char*b=malloc(*n); if(fread(b,1,*n,f)!=*n)exit(1); fclose(f); return b; }

int main(int argc,char**argv){
  if(argc<3){fprintf(stderr,"usage: harness main.wasm mode\n");return 1;}
  const char*mode=argv[2];
  use_fuel = getenv("FUEL")?atoi(getenv("FUEL")):0;
  use_epoch = getenv("EPOCH")?atoi(getenv("EPOCH")):1;
  unchecked_host = getenv("UNCHECKED")?atoi(getenv("UNCHECKED")):1;
  size_t n; unsigned char*wasm=readfile(argv[1],&n);
  wasm_engine_t*e = make_engine(use_fuel,use_epoch); g_engine=e;
  pthread_t th; if(use_epoch) pthread_create(&th,NULL,epoch_thread,NULL);
  double t0=now_s(); wasmtime_module_t*m=NULL; wasmtime_error_t*err=wasmtime_module_new(e,wasm,n,&m); double tc=now_s()-t0;
  if(err) die("compile",err,NULL);
  printf("config: fuel=%d epoch=%d unchecked_host=%d wasm=%zu bytes\n",use_fuel,use_epoch,unchecked_host,n);
  printf("compile (JIT, Cranelift): %.2f ms\n",tc*1e3);
  wasm_byte_vec_t ser; err=wasmtime_module_serialize(m,&ser); if(err) die("serialize",err,NULL);
  int reps=20; double best=1e9; for(int i=0;i<reps;i++){ wasmtime_module_t*m2; double s=now_s(); err=wasmtime_module_deserialize(e,(uint8_t*)ser.data,ser.size,&m2); double d=now_s()-s; if(err) die("deser",err,NULL); if(d<best)best=d; wasmtime_module_delete(m2);}
  printf(".cwasm size: %zu bytes, deserialize best of %d: %.3f ms\n",ser.size,reps,best*1e3);
  FILE*cf=fopen("/tmp/main.cwasm","wb"); fwrite(ser.data,1,ser.size,cf); fclose(cf);
  wasmtime_linker_t*l=make_linker(e);
  Inst in; t0=now_s(); if(!instantiate(e,l,m,&in,getenv("MEMLIM")?atol(getenv("MEMLIM")):(32<<20))) return 1; printf("instantiate (incl. start fn): %.3f ms\n",(now_s()-t0)*1e3);
  wasm_trap_t*trap=NULL;

  if(!strcmp(mode,"scalar")){
    wasmtime_func_t f=getf(&in,"echo"); int N=1000000;
    wasmtime_val_t a,r; a.kind=WASMTIME_I64; a.of.i64=1;
    refuel(&in); double s=now_s(); for(int i=0;i<N;i++){ if(i%10000==0) refuel(&in); a.of.i64=i; err=wasmtime_func_call(in.ctx,&f,&a,1,&r,1,&trap); if(err||trap) die("echo",err,trap);} double d=now_s()-s;
    printf("scalar round-trip (wasmtime_func_call): %.1f ns/call (N=%d)\n",d/N*1e9,N);
    wasmtime_val_raw_t raw[1]; s=now_s(); for(int i=0;i<N;i++){ if(i%10000==0) refuel(&in); raw[0].i64=i; err=wasmtime_func_call_unchecked(in.ctx,&f,raw,1,&trap); if(err||trap) die("echo_u",err,trap); if(raw[0].i64!=i+1){printf("mismatch\n");return 1;}} d=now_s()-s;
    printf("scalar round-trip (wasmtime_func_call_unchecked): %.1f ns/call (N=%d)\n",d/N*1e9,N);
    wasmtime_func_t ev=getf(&in,"solfege_event"); wasmtime_val_raw_t r4[4]; s=now_s(); for(int i=0;i<N;i++){ if(i%10000==0) refuel(&in); r4[0].i32=1;r4[1].i64=i;r4[2].i64=3;r4[3].i64=4; err=wasmtime_func_call_unchecked(in.ctx,&ev,r4,4,&trap); if(err||trap) die("ev",err,trap);} d=now_s()-s;
    printf("solfege_event(i32,i64,i64,i64)->i32 unchecked: %.1f ns/call\n",d/N*1e9);
  }
  else if(!strcmp(mode,"routea")){
    wasmtime_func_t f=getf(&in,"solfege_end_frame_n");
    int sizes[]={1000,8192,20000};
    for(int k=0;k<3;k++){ int np=sizes[k]; int R=200; double best=1e9, tot=0;
      for(int r=0;r<R;r++){ refuel(&in); wasmtime_val_raw_t raw[1]; raw[0].i32=np; patch_count=0; double s=now_s(); err=wasmtime_func_call_unchecked(in.ctx,&f,raw,1,&trap); double d=now_s()-s; if(err||trap) die("endframe",err,trap); if(patch_count!=np){printf("count mismatch\n");return 1;} if(d<best)best=d; tot+=d; }
      printf("route(a) %d patches/frame: best %.4f ms, mean %.4f ms (%.1f ns/patch)\n",np,best*1e3,tot/R*1e3,tot/R/np*1e9); }
  }
  else if(!strcmp(mode,"routeb")){
    const char* names[]={"take_patches","take_bytes"};
    for(int w=0;w<2;w++){ wasmtime_func_t f=getf(&in,names[w]); int np=8192; int R=200; double best=1e9,tot=0; long long chk=0;
      for(int r=0;r<R;r++){ refuel(&in); wasmtime_val_t a,res; a.kind=WASMTIME_I32; a.of.i32=np; double s=now_s();
        err=wasmtime_func_call(in.ctx,&f,&a,1,&res,1,&trap); if(err||trap) die(names[w],err,trap);
        wasmtime_arrayref_t arr; if(res.kind!=WASMTIME_ANYREF||!wasmtime_anyref_as_array(in.ctx,&res.of.anyref,&arr)){printf("not array (kind=%d)\n",res.kind);return 1;}
        uint32_t len; err=wasmtime_arrayref_len(in.ctx,&arr,&len); if(err) die("len",err,NULL);
        for(uint32_t i=0;i<len;i++){ wasmtime_val_t v; err=wasmtime_arrayref_get(in.ctx,&arr,i,&v); if(err) die("get",err,NULL); if(r==0&&i<3) printf("  %s[%u] kind=%d i32=%d i64=%lld\n",names[w],i,v.kind,v.of.i32,(long long)v.of.i64); chk += (w==0? v.of.i64 : v.of.i32); }
        double d=now_s()-s; if(d<best)best=d; tot+=d; wasmtime_arrayref_unroot(&arr); wasmtime_val_unroot(&res); }
      printf("route(b) %s %d elems (call + len + per-element get): best %.4f ms, mean %.4f ms (%.1f ns/elem) chk=%lld\n",names[w],np,best*1e3,tot/R*1e3,tot/R/np*1e9,chk); }
  }
  else if(!strcmp(mode,"host2wasm")){
    wasmtime_func_t f=getf(&in,"sum_longs");
    wasmtime_field_type_t fld; fld.mutable_=true; fld.storage.kind=WASMTIME_STORAGE_TYPE_KIND_VALTYPE; fld.storage.valtype=wasm_valtype_new(WASM_I64);
    wasmtime_array_type_t*at=wasmtime_array_type_new(e,&fld);
    wasmtime_array_ref_pre_t*pre=wasmtime_array_ref_pre_new(in.ctx,at);
    int sizes[]={4,256,8192};
    for(int k=0;k<3;k++){ int np=sizes[k]; int R=200; double best=1e9,tot=0; long long out=0;
      for(int r=0;r<R;r++){ refuel(&in); double s=now_s(); wasmtime_val_t z; z.kind=WASMTIME_I64; z.of.i64=0; wasmtime_arrayref_t arr;
        err=wasmtime_arrayref_new(in.ctx,pre,&z,np,&arr); if(err) die("arr new",err,NULL);
        for(int i=0;i<np;i++){ wasmtime_val_t v; v.kind=WASMTIME_I64; v.of.i64=i; err=wasmtime_arrayref_set(in.ctx,&arr,i,&v); if(err) die("set",err,NULL);}
        wasmtime_val_t a,res; a.kind=WASMTIME_ANYREF; wasmtime_arrayref_to_anyref(&arr,&a.of.anyref);
        err=wasmtime_func_call(in.ctx,&f,&a,1,&res,1,&trap); if(err||trap){ describe("sum_longs call",err,trap); return 1;} out=res.of.i64;
        double d=now_s()-s; if(d<best)best=d; tot+=d; wasmtime_arrayref_unroot(&arr); wasmtime_val_unroot(&a); }
      printf("host->wasm Array[Long] %d elems (new + per-element set + call): best %.4f ms, mean %.4f ms, result=%lld (expect %lld)\n",np,best*1e3,tot/R*1e3,out,(long long)np*(np-1)/2); }
    // 比較: 同じデータを solfege_state_chunk 相当 (4 x i64 / 呼び出し) のスカラー呼び出しで送った場合
    wasmtime_func_t ev=getf(&in,"solfege_event"); int np=8192; int calls=np/3+1; double s=now_s(); int R=200;
    for(int r=0;r<R;r++){ refuel(&in); for(int i=0;i<calls;i++){ wasmtime_val_raw_t r4[4]; r4[0].i32=1;r4[1].i64=i;r4[2].i64=i;r4[3].i64=i; err=wasmtime_func_call_unchecked(in.ctx,&ev,r4,4,&trap); if(err||trap) die("chunk",err,trap);} }
    printf("scalar-chunk equivalent for %d i64 (%d calls x 3 i64 payload): mean %.4f ms\n",np,calls,(now_s()-s)/R*1e3);
  }
  else if(!strcmp(mode,"traps")){
    wasmtime_func_t ev=getf(&in,"solfege_event"); int kinds[]={99,96,95,98,97}; const char*desc[]={"Scala throw IllegalStateException","ArrayIndexOutOfBounds","NullPointerException","infinite loop","unbounded GC allocation"};
    wasmtime_func_t init=getf(&in,"solfege_init");
    for(int k=0;k<5;k++){
      if(kinds[k]==98 && !use_epoch && !use_fuel){ printf("  skip infinite loop (no epoch/fuel)\n"); continue; }
      refuel(&in); wasmtime_val_t a[4],r; a[0].kind=WASMTIME_I32;a[0].of.i32=kinds[k]; for(int j=1;j<4;j++){a[j].kind=WASMTIME_I64;a[j].of.i64=0;}
      double s=now_s(); trap=NULL; err=wasmtime_func_call(in.ctx,&ev,a,4,&r,1,&trap); double d=now_s()-s;
      char buf[128]; snprintf(buf,sizeof buf,"%s (%.2f ms, rss %ld KiB)",desc[k],d*1e3,rss_kb()); describe(buf,err,trap);
      // 復旧: Store/Instance を作り直す (Module 再利用、§15.3)
      double s2=now_s(); wasmtime_store_delete(in.store); if(!instantiate(e,l,m,&in,getenv("MEMLIM")?atol(getenv("MEMLIM")):(32<<20))) return 1; ev=getf(&in,"solfege_event"); init=getf(&in,"solfege_init");
      wasmtime_val_t rr; refuel(&in); trap=NULL; err=wasmtime_func_call(in.ctx,&init,NULL,0,&rr,1,&trap); if(err||trap) die("reinit",err,trap);
      printf("    recovery (new Store+Instance+solfege_init): %.3f ms\n",(now_s()-s2)*1e3);
    }
  }
  else if(!strcmp(mode,"soak")){
    wasmtime_func_t f=getf(&in,"soak_frame"); long N= argc>3?atol(argv[3]):1000000; long r0=0;
    double s=now_s();
    for(long i=0;i<N;i++){ if(i%1000==0) refuel(&in); wasmtime_val_raw_t raw[1]; err=wasmtime_func_call_unchecked(in.ctx,&f,raw,1,&trap); if(err||trap){ char b[64]; snprintf(b,sizeof b,"soak frame %ld",i); describe(b,err,trap); return 1;}
      if(i==N/10) r0=rss_kb(); if(i%(N/10)==0) printf("  frame %ld rss %ld KiB\n",i,rss_kb()); }
    printf("soak %ld frames: %.1f ns/frame, rss@10%%=%ld KiB, rss@end=%ld KiB (%+.1f%%)\n",N,(now_s()-s)/N*1e9,r0,rss_kb(),(rss_kb()-r0)*100.0/r0);
  }
  epoch_run=0; if(use_epoch) pthread_join(th,NULL);
  return 0;
}
