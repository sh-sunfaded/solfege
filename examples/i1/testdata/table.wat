;; 表を持つモジュール (host は InitFailed にする)
(module
  (table 1 funcref)
  (func (export "solfege_abi_version") (result i32) (i32.const 0x00010000)))
