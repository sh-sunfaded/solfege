;; 線形メモリを持つモジュール (host は InitFailed にする)
(module
  (memory (export "memory") 1)
  (func (export "solfege_abi_version") (result i32) (i32.const 0x00010000)))
