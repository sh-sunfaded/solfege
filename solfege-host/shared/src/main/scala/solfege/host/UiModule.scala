package solfege.host

import solfege.ir.PatchSource

/** UI モジュールをどう用意したか。 */
enum LoadPath derives CanEqual:
  /** 事前コンパイル済みの .cwasm をそのまま読んだ。 */
  case Precompiled
  /** .wasm をその場でコンパイルした。 */
  case Compiled
  /** .cwasm が使えなかったので、その場でコンパイルした (SPEC §9 N6)。起動は遅くなるが、動きは変わらない。 */
  case Fallback(reason: String)

/** 読み込み済みの UI モジュール。止まったときに何度でもインスタンスを作り直せる。
  *
  * 本番の実装は wasmtime (`WasmModule`)。JVM のテストは UI 層を直接つなぐ。
  */
trait UiModule:
  def loadedBy: LoadPath = LoadPath.Compiled
  /** 新しいインスタンスを作り、ABI の版と export の形を確かめる。 */
  def instantiate(cfg: HostConfig): Result[SolfegeError, UiInstance]
  def close(): Unit

/** UI の 1 インスタンス。§17 の export をそのまま並べたもの。
  *
  * 呼び出しは成功なら true を返し、戻り値は `value` に入る。false になったインスタンスは二度と使わず、
  * `fault` を読んでから捨てること。
  */
trait UiInstance:
  def setConfig(key: Int, v: Long): Boolean
  def init(): Boolean
  def shutdown(): Unit
  def beginFrame(dtUs: Long, flags: Int): Boolean
  def event(kind: Int, target: Long, a: Long, b: Long): Boolean
  def stateBegin(topic: Int, version: Int, len: Int): Boolean
  def stateChunk(a: Long, b: Long, c: Long, d: Long): Boolean
  def stateCommit(): Boolean
  def pushState(topic: Int, version: Int, a: Long, b: Long, c: Long): Boolean
  def endFrame(): Boolean

  /** 直前に成功した呼び出しの戻り値。 */
  def value: Int
  /** 直前に失敗した呼び出しの理由。 */
  def fault: SolfegeError

  /** フレームの始まり: 出力を空にし、制限時間と命令数を満たし直す。
    *
    * `building` は、作ったばかりのインスタンスがまだ 1 フレームもやり遂げていないとき true。
    * 画面全体をこのフレームで組み立てるので、制限は init と同じにする。
    */
  def arm(building: Boolean): Unit
  /** 溜まったパッチ (end_frame の後に読む)。 */
  def patches: PatchSource
  /** 上限を超えて受け取れなかったパッチの数。 */
  def overflowed: Int
  /** emit_event の列 (op = kind)。 */
  def notices: PatchSource
  /** 購読している topic のビットマスク。 */
  def subscriptions: Int
  /** `now_ms` を固定する (virtualClock のとき)。 */
  def setClock(ms: Long): Unit
  /** 開発ビルドのログを 1 行ずつ渡す。 */
  def drainLogs(f: String => Unit): Unit
  /** このフレームで使った命令数 (fuel を有効にしたときだけ)。 */
  def fuelUsed: Long
  def close(): Unit
