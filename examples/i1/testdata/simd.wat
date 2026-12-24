;; SIMD を使うモジュール (host は compile で断る)
(module
  (func (export "solfege_abi_version") (result i32)
    (i32x4.extract_lane 0 (v128.const i32x4 0x00010000 0 0 0))))
