package solfege.game

import solfege.gfx.{PassFormat, SokolGfx}
import solfege.host.*
import solfege.layout.YogaLayout
import solfege.text.{NativeFontEngine, TextEngine}

/** ゲームへの組み込みの入口。wasm の UI と sokol の描画で Solfege を組み立てる。 */
object Launcher:
  /** UI を起動する。`sg_setup` の後に呼び、`Solfege.shutdown` を `sg_shutdown` の前に呼ぶこと。
    *
    * sokol の画像と view の枠を、`HostConfig.atlases` の数 + 2 ずつ取り、`Solfege.shutdown` まで持ち続ける。`sg_desc` の
    * `image_pool_size` (既定 128) と `view_pool_size` (既定 256) は、ゲームが使う数にこれを足しても足りるようにすること。
    * 足りなければ、ここで理由を返す。
    *
    * @param wasm        UI モジュール
    * @param precompiled 事前コンパイル済みの `.cwasm`。照合に失敗したら wasm をその場でコンパイルする (SPEC §9)
    * @param pass        UI を描くレンダーパスの形式。`sg_setup` に渡した既定と違うときだけ指定する
    */
  def start(
      cfg: HostConfig,
      wasm: Array[Byte],
      precompiled: Option[Precompiled] = None,
      pass: PassFormat = PassFormat()
  ): Result[SolfegeError, Solfege] = launch(cfg, pass)(WasmModule.load(_, precompiled, wasm))

  /** 実行ファイルに入れた UI を起動する (配布用)。入れ方は README の「配布する」。そのほかは `start` と同じ。 */
  def startEmbedded(cfg: HostConfig, pass: PassFormat = PassFormat()): Result[SolfegeError, Solfege] =
    launch(cfg, pass)(WasmModule.embedded(_))

  private def launch(cfg: HostConfig, pass: PassFormat)(load: WasmEngine => Result[SolfegeError, WasmModule]): Result[SolfegeError, Solfege] =
    for
      engine <- WasmEngine.create(EngineConfig.of(cfg))
      module <- load(engine).left.map(closing(engine.close()))
      close = () =>
        module.close()
        engine.close()
      fonts <- NativeFontEngine.create().left.map(e => closing(close())(SolfegeError.InitFailed(e)))
      text = TextEngine(fonts)
      layout <- YogaLayout.create(TextMeasure(text)).left.map(e => closing { text.close(); close() }(SolfegeError.LayoutFailed(e)))
      gfx <- SokolGfx.create(cfg.atlases.length, pass).left.map(e => closing { layout.close(); text.close(); close() }(SolfegeError.GfxFailed(e)))
      ui = Solfege(SolfegeHost(module, cfg, () => Clock.nowNs()), layout, text, gfx, () => Clock.nowNs(), close)
      _ <- ui.init().left.map { e =>
        ui.shutdown(): Unit
        e
      }
    yield ui

  private def closing(f: => Unit)(e: SolfegeError): SolfegeError =
    f
    e
