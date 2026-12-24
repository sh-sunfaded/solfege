;; 何もしない、正しい UI (host は受け付ける)。part と書いた所に線形メモリなどを 1 つ足すと、それだけが理由で断られる
(module
  (;part;)
  (func (export "solfege_abi_version") (result i32) (i32.const 0x00010000))
  (func (export "solfege_set_config") (param i32 i64) (result i32) (i32.const 0))
  (func (export "solfege_init") (result i32) (i32.const 0))
  (func (export "solfege_shutdown"))
  (func (export "solfege_begin_frame") (param i64 i32) (result i32) (i32.const 0))
  (func (export "solfege_event") (param i32 i64 i64 i64) (result i32) (i32.const 0))
  (func (export "solfege_state_begin") (param i32 i32 i32) (result i32) (i32.const 0))
  (func (export "solfege_state_chunk") (param i64 i64 i64 i64) (result i32) (i32.const 0))
  (func (export "solfege_state_commit") (result i32) (i32.const 0))
  (func (export "solfege_push_state") (param i32 i32 i64 i64 i64) (result i32) (i32.const 0))
  (func (export "solfege_end_frame") (result i32) (i32.const 0)))
