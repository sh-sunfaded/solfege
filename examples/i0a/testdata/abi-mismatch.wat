;; ABI major が違う (2.0) モジュール。他の export は持たない (host は AbiMismatch にする)
(module
  (func (export "solfege_abi_version") (result i32) (i32.const 0x00020000)))
