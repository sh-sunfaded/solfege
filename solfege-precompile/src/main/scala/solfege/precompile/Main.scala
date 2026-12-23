package solfege.precompile

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}

import solfege.host.*

/** UI の `.wasm` を、ゲームの実行ファイルに入れる形にする (SPEC §10)。動かした OS 用のものができる。
  *
  * 使い方: solfege-precompile <main.wasm> <出力先>
  *
  * 出力先に 3 つのファイルを書く:
  *  - solfege_ui.cwasm: 事前コンパイル済みのコード。x86-64 ならどの CPU でも動く
  *  - solfege_ui.wasm: 元のモジュール。.cwasm が使えないときに、その場でコンパイルする
  *  - scala-native/solfege_ui.c: 上の 2 つを取り込む C のソース。このフォルダを resources に加えてゲームをリンクすると、
  *    `Launcher.startEmbedded` で起動できる
  */
object Main:
  def main(args: Array[String]): Unit = args.toList match
    case List(wasm, out) =>
      val done =
        try run(Paths.get(wasm), Paths.get(out).toAbsolutePath.normalize).left.map(_.message)
        catch case e: IOException => Left(e.toString)
      done match
        case Right(line) => println(line)
        case Left(e) =>
          System.err.println(s"solfege-precompile: $e")
          sys.exit(1)
    case _ =>
      System.err.println("usage: solfege-precompile <main.wasm> <out dir>")
      sys.exit(2)

  private def run(src: Path, out: Path): Result[SolfegeError, String] =
    val wasm = Files.readAllBytes(src)
    for
      code <- compile(wasm)
      sha = Sha256.hex(code)
      _ = {
        Files.createDirectories(out.resolve("scala-native"))
        Files.write(out.resolve("solfege_ui.wasm"), wasm)
        Files.write(out.resolve("solfege_ui.cwasm"), code)
        Files.write(out.resolve("scala-native/solfege_ui.c"), source(out, Sha256.hex(wasm), sha).getBytes(UTF_8))
      }
    yield s"$sha  ${code.length} バイト (元の .wasm は ${wasm.length} バイト)"

  private def compile(wasm: Array[Byte]): Result[SolfegeError, Array[Byte]] =
    WasmEngine.create(EngineConfig.baseline(HostConfig())).flatMap { engine =>
      val code = WasmModule.compile(engine, wasm).flatMap { m =>
        val bytes = m.serialize()
        m.close()
        bytes
      }
      engine.close()
      code
    }

  /** 中身が変われば必ずこのソースも変わる (SHA-256 を書いておく) ので、ビルドの道具が作り直しに気づける。 */
  private def source(dir: Path, wasmSha: String, cwasmSha: String): String =
    val at = dir.toString.replace('\\', '/').replace("\"", "\\\"")
    s"""// solfege-precompile が作ったファイル。UI の .wasm と、事前コンパイル済みの .cwasm を実行ファイルに入れる。
       |//   wasm  $wasmSha
       |//   cwasm $cwasmSha
       |#include <stddef.h>
       |
       |#if defined(_WIN32)
       |#define CONSTANTS ".section .rdata,\\"dr\\"\\n"
       |#else
       |#define CONSTANTS ".section .rodata,\\"a\\",@progbits\\n"
       |#endif
       |#define FILE_BYTES(name, path) \\
       |  ".balign 16\\n" ".globl " name "\\n" name ":\\n" ".incbin \\"" path "\\"\\n" ".globl " name "_end\\n" name "_end:\\n" ".byte 0\\n"
       |
       |__asm__(CONSTANTS
       |        FILE_BYTES("slf_embedded_wasm_bytes", "$at/solfege_ui.wasm")
       |        FILE_BYTES("slf_embedded_cwasm_bytes", "$at/solfege_ui.cwasm")
       |        ".text\\n");
       |
       |#if defined(_WIN32)
       |#define LOCAL
       |#else
       |#define LOCAL __attribute__((visibility("hidden")))
       |#endif
       |extern LOCAL const unsigned char slf_embedded_wasm_bytes[], slf_embedded_wasm_bytes_end[];
       |extern LOCAL const unsigned char slf_embedded_cwasm_bytes[], slf_embedded_cwasm_bytes_end[];
       |
       |const void* slf_embedded_wasm(size_t* len) {
       |  *len = (size_t)(slf_embedded_wasm_bytes_end - slf_embedded_wasm_bytes);
       |  return slf_embedded_wasm_bytes;
       |}
       |const void* slf_embedded_cwasm(size_t* len) {
       |  *len = (size_t)(slf_embedded_cwasm_bytes_end - slf_embedded_cwasm_bytes);
       |  return slf_embedded_cwasm_bytes;
       |}
       |const char* slf_embedded_sha256(void) { return "$cwasmSha"; }
       |""".stripMargin
