;; solfege 以外の import を持つモジュール (host は InitFailed にする)
(module
  (import "env" "foo" (func $foo (result i32)))
  (func (export "solfege_abi_version") (result i32) (i32.const 1)))
