import java.io.File
import java.nio.file.{Files, Path}
import java.security.MessageDigest
import scala.sys.process._

/** UI の wasm を事前コンパイルし、ゲームの実行ファイルに入れる C のソースを作る (SPEC §10)。 */
object EmbedUi {
  /** `solfege-precompile` を動かす。道具も wasm も前と同じなら何もしない。 */
  def run(tool: Path, wasm: Path, out: Path): Seq[File] = {
    val source = out.resolve("scala-native").resolve("solfege_ui.c")
    val stamp  = out.resolve("made-from.txt")
    val now    = Seq(tool, wasm, out.toAbsolutePath).map(p => if (Files.isRegularFile(p)) sha256(p) else p.toString).mkString("\n")
    if (!Files.exists(source) || !Files.exists(stamp) || Files.readString(stamp) != now) {
      Files.createDirectories(out)
      Files.deleteIfExists(stamp)
      val rc = Process(Seq(tool.toString, wasm.toString, out.toString)).!
      if (rc != 0) sys.error(s"solfege-precompile が $rc で終わりました")
      Files.writeString(stamp, now)
    }
    Seq(source.toFile)
  }

  private def sha256(p: Path): String =
    MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p)).map(b => f"${b & 0xff}%02x").mkString
}
