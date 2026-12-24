package solfege.ir

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}

/** SPEC §17 の数値表を、コードの定数から描く。
  *
  * SPEC.md の `<!-- abi:名前 -->` から `<!-- /abi:名前 -->` までが、ここで描いた表と一字一句同じでなければならない
  * (`AbiTableTest`)。どちらか片方だけを直しても通らないので、表とコードの食い違いが残らない。
  * 書き直すときは `sbt "irJVM/Test/runMain solfege.ir.updateSpecTables"`。
  */
object AbiTables:
  val specFile: Path =
    Iterator.iterate(Paths.get("").toAbsolutePath)(_.getParent).takeWhile(_ != null).map(_.resolve("SPEC.md")).find(Files.exists(_))
      .getOrElse(sys.error("SPEC.md が見つからない"))
  def read(p: Path): String = Files.readString(p, UTF_8).replace("\r\n", "\n")

  /** SPEC の本文にある表 `name` の範囲 (開始, 終わり)。 */
  def span(spec: String, name: String): (Int, Int) =
    val (open, close) = (s"<!-- abi:$name -->\n", s"<!-- /abi:$name -->")
    val (at, end) = (spec.indexOf(open), spec.indexOf(close))
    if at < 0 || end < at then sys.error(s"SPEC.md に <!-- abi:$name --> がない")
    (at + open.length, end)

  private def table(head: String*)(rows: Seq[String]*): String =
    val b = StringBuilder()
    b ++= head.mkString("| ", " | ", " |\n")
    b ++= head.map(_ => "---").mkString("|", "|", "|\n")
    rows.foreach(r => b ++= r.mkString("| ", " | ", " |\n"))
    b.result()

  private def hex(v: Int): String = f"`0x$v%08X`"

  /** `InstanceGen` → `INSTANCE_GEN`。 */
  private def upper(name: String): String =
    val s = name.replace("MiB", "Mib").replace("F32Bits", "F32bits") // 単位と型の名前は途中で切らない
    val b = StringBuilder()
    s.zipWithIndex.foreach { (c, i) =>
      if i > 0 && c.isUpper && !s(i - 1).isUpper then b += '_'
      b += c.toUpper
    }
    b.result()

  // ---- 1 行 = (Scala での定数名, 値, 説明...)。名前は `AbiTableTest` が Abi.scala の定数と突き合わせる ----

  import Abi.{ConfigKey as C, ConfigResult as CR, EventKind as E, NoticeKind as N, Op, StateResult as SR}

  val config: List[(String, Int, String)] = List(
    ("InstanceGen", C.InstanceGen, "インスタンス世代 1〜65535 (Id の上位 16bit)。必須"),
    ("SurfaceW", C.SurfaceW, "UI サーフェスの幅 (論理ピクセル、整数)"),
    ("SurfaceH", C.SurfaceH, "同じく高さ"),
    ("ScaleF32Bits", C.ScaleF32Bits, "scaleFactor の f32 ビット列。v1 は常に 1.0"),
    ("Seed", C.Seed, "`rng` の種"),
    ("MemoryLimitMiB", C.MemoryLimitMiB, "GC ヒープの上限 (参考値。強制は StoreLimiter)"),
    ("FuelPerFrame", C.FuelPerFrame, "1 フレームの命令数の上限。0 = fuel なし"),
    ("EpochIntervalMs", C.EpochIntervalMs, "epoch の刻み"),
    ("AtlasBudgetBytes", C.AtlasBudgetBytes, "アトラスの VRAM 上限"),
    ("Locale", C.Locale, "言語タグ (ASCII 8 文字まで) をリトルエンディアンで詰めた i64。例 `ja-JP`"),
    ("MaxNodes", C.MaxNodes, "§9 の上限"),
    ("MaxDepth", C.MaxDepth, "同上"),
    ("MaxPatches", C.MaxPatches, "同上 (パッチ/フレーム)"),
    ("MaxHostCalls", C.MaxHostCalls, "同上 (import 呼び出し/フレーム)"),
    ("MaxEvents", C.MaxEvents, "同上 (emit_event/フレーム)"),
    ("MaxStringBytes", C.MaxStringBytes, "同上 (UTF-8 バイト)"),
    ("MaxStateBytes", C.MaxStateBytes, "同上 (topic 1 件)"),
    ("InputQueueCap", C.InputQueueCap, "同上 (件)"),
    ("FontBase", C.FontBase, "`0x0100 + fontId` (0〜255) に登録名の FNV-1a64"),
    ("AtlasBase", C.AtlasBase, "`0x0200 + atlasId` (0〜255) に登録名の FNV-1a64")
  )

  val ops: List[(String, Int, String, String, String)] = List(
    ("Add", Op.Add, "ノード", "親 Id", "`index<<8 \\| kind`"),
    ("Remove", Op.Remove, "ノード (子孫ごと消す)", "0", "0"),
    ("Move", Op.Move, "ノード", "新しい親 Id", "index (取り外した後の兄弟列での位置)"),
    ("SetPropBase", Op.SetPropBase, "ノード", "値 (型ごとの詰め方は下)", "bit0 = 既定値へ戻す (state 付きなら上書きを外す)"),
    ("StrBegin", Op.StrBegin, "ノード", "propId", "UTF-8 のバイト数"),
    ("StrChunk", Op.StrChunk, "続きの 8 バイト", "次の 8 バイト", "次の 8 バイト"),
    ("SetScroll", Op.SetScroll, "ノード", "xy (f32×2)", "bit0 = なめらかに動かす"),
    ("SetFocus", Op.SetFocus, "ノード (0 ならフォーカスを外す)", "0", "0"),
    ("Capture", Op.Capture, "ノード", "1 = 捕捉 / 0 = 解放", "0"),
    ("SetTransition", Op.SetTransition, "ノード", "propId (見た目系のみ)", "`duration_ms<<8 \\| easing`。0 で解除"),
    ("SubscribeLayout", Op.SubscribeLayout, "ノード", "1 = 購読 / 0 = 解除", "0"),
    ("SnapshotBegin", Op.SnapshotBegin, "0", "フレーム番号", "ノード数 (レイヤーのルートを除く)"),
    ("SnapshotEnd", Op.SnapshotEnd, "0", "フレーム番号", "0"),
    ("DeltaBegin", Op.DeltaBegin, "0", "フレーム番号", "0")
  )

  private val xy = "xy (f32×2)"
  private val info = "`button \\| buttons<<8 \\| mods<<16 \\| pointerId<<24 \\| clickCount<<32`"
  val events: List[(String, Int, String, String, String)] = List(
    ("PointerDown", E.PointerDown, "ヒットしたノード", xy, info),
    ("PointerUp", E.PointerUp, "同上", xy, "同上"),
    ("PointerMove", E.PointerMove, "同上", xy, "同上"),
    ("PointerEnter", E.PointerEnter, "入ったノード", xy, "同上"),
    ("PointerLeave", E.PointerLeave, "出たノード", xy, "同上"),
    ("Wheel", E.Wheel, "ヒットしたノード", "移動量 xy (論理ピクセル)", "位置 xy"),
    ("KeyDown", E.KeyDown, "フォーカス中のノード (無ければ開いているモーダル。どちらも無ければ送らない)", "`keycode \\| repeat<<32`", "mods"),
    ("KeyUp", E.KeyUp, "同上", "keycode", "mods"),
    ("Char", E.Char, "同上", "codepoint", "0。**予約 (A20)。v1 の host は送らない**"),
    ("Focus", E.Focus, "得たノード", "理由 (FocusReason)", "0"),
    ("Blur", E.Blur, "失ったノード", "理由 (FocusReason)", "0"),
    ("Action", E.Action, "対象のノード", "`action \\| source<<8`", "位置 xy"),
    ("Scroll", E.Scroll, "スクロールしたノード", "オフセット xy (絶対値)", "端の位置 xy"),
    ("Layout", E.Layout, "購読したノード", "矩形の左上 xy (サーフェス座標)", "矩形の大きさ wh"),
    ("Resize", E.Resize, "0", "サーフェスの大きさ wh", "scaleFactor の f32 ビット列"),
    ("AppFocus", E.AppFocus, "0", "1 = 得た / 0 = 失った", "0"),
    ("QueueOverflow", E.QueueOverflow, "0", "畳んだ件数", "0"),
    ("PointerCancel", E.PointerCancel, "捕捉・押下中だったノード", xy, "PointerDown と同じ"),
    ("LayoutContent", E.LayoutContent, "購読したスクロール要素", "中身の大きさ wh", "見えている範囲の大きさ wh")
  )

  /** 戻り値とフラグ。(置き場, 定数名, 値, 意味) */
  val flags: List[(String, String, Int, String)] = List(
    ("solfege_set_config の戻り", "Ok", CR.Ok, "受理"),
    ("同上", "UnknownKey", CR.UnknownKey, "知らない key。host は無視して続ける (key の追加は minor)"),
    ("同上", "InvalidValue", CR.InvalidValue, "値が範囲外。host は InitFailed にする"),
    ("同上", "AfterInit", CR.AfterInit, "`solfege_init` の後"),
    ("solfege_begin_frame の flags", "FullSnapshot", Abi.FrameFlag.FullSnapshot, "全量 (snapshot) を要求"),
    ("solfege_end_frame の戻り", "WantsNextFrame", Abi.EndFrameBit.WantsNextFrame, "次のフレームも呼んでほしい (Ticker など)"),
    ("同上", "SnapshotComplete", Abi.EndFrameBit.SnapshotComplete, "このフレームで全量を出し終えた"),
    ("solfege_event の戻り", "Consumed", Abi.EventResultBit.Consumed, "UI が使った"),
    ("solfege_state_* / push_state の戻り", "Ok", SR.Ok, "受理"),
    ("同上", "Invalid", SR.Invalid, "topic・長さ・手順が不正"),
    ("同上", "StaleVersion", SR.StaleVersion, "受理済みの版以前なので捨てた"),
    ("同上", "NotSubscribed", SR.NotSubscribed, "購読者がいないので捨てた")
  )

  val notices: List[(String, Int, String)] = List(
    ("UiError", N.UiError, "UI コードの例外や規約違反。id = ノード (無ければ 0)、a = `場所<<32 \\| 通し番号` (場所は UiErrorSite)、b = 例外クラス名の FNV-1a64"),
    ("FrameworkLast", N.FrameworkLast, "ここまでフレームワーク予約"),
    ("AppBase", N.AppBase, "アプリ定義の通知はここから `0xFFFF` まで。id/a/b はアプリが決める")
  )

  private val L = Limits()
  val limits: List[(String, Int)] = List(
    "MaxNodes" -> L.maxNodes, "MaxDepth" -> L.maxDepth, "MaxPatches" -> L.maxPatches, "MaxHostCalls" -> L.maxHostCalls,
    "MaxEvents" -> L.maxEvents, "MaxStringBytes" -> L.maxStringBytes, "MaxStateBytes" -> L.maxStateBytes, "InputQueueCap" -> L.inputQueueCap)
  /** host だけが見る上限。UI には渡さないので key がない。 */
  val hostLimits: List[(String, Int)] = List(
    "MaxTextBytes" -> L.maxTextBytes, "MaxTreeWork" -> L.maxTreeWork, "MaxLayoutWork" -> L.maxLayoutWork)

  /** (型の名前, 値の並び)。code が 0 からの連番でなければならないものは `CodedCompanion` 側。 */
  val coded: List[(String, CodedCompanion[?])] = List(
    "Display" -> Display, "Position" -> Position, "FlexDirection" -> FlexDirection, "Justify" -> Justify, "Align" -> Align,
    "Wrap" -> Wrap, "Overflow" -> Overflow, "ScrollAxis" -> ScrollAxis, "TextAlign" -> TextAlign, "TextWrap" -> TextWrap,
    "TextOverflow" -> TextOverflow, "PointerEvents" -> PointerEvents, "Role" -> Role, "Easing" -> Easing)
  val plain: List[(String, Seq[(String, Int)])] = List(
    "Layer" -> Layer.values.toSeq.map(v => v.toString -> v.code),
    "NodeKind" -> NodeKind.values.toSeq.map(v => v.toString -> v.code),
    "StyleState (state)" -> (("Normal" -> StyleState.Normal) +: StyleState.values.toSeq.map(v => v.toString -> v.code)),
    "Dim の単位" -> Seq("px" -> Dim.UnitPx, "percent" -> Dim.UnitPercent, "auto" -> Dim.UnitAuto),
    "FocusReason" -> FocusReason.values.toSeq.map(v => v.toString -> v.code),
    "ActionKind" -> ActionKind.values.toSeq.map(v => v.toString -> v.code),
    "InputSource" -> InputSource.values.toSeq.map(v => v.toString -> v.code),
    "UiErrorSite" -> UiErrorSite.values.toSeq.map(v => v.toString -> v.code),
    "Mods (ビット)" -> Seq("Shift" -> Mods.Shift.value, "Ctrl" -> Mods.Ctrl.value, "Alt" -> Mods.Alt.value, "Super" -> Mods.Super.value))

  // ---- propId 表 ----
  private def num(v: Float): String =
    if v == v.toLong.toFloat then v.toLong.toString else v.toString
  private def enumName(name: String): String = name match
    case "PositionType" => "Position"
    case "JustifyContent" => "Justify"
    case "AlignItems" | "AlignSelf" | "AlignContent" => "Align"
    case "FlexWrap" => "Wrap"
    case n => n
  /** 列挙の既定値の名前。整数プロパティなら数のまま。 */
  private def codeName(prop: String, code: Long): Option[String] =
    coded.collectFirst { case (n, c) if n == enumName(prop) => c.all.lift(code.toInt).map(_.toString) }.flatten

  private def typeText(id: Int): String =
    val (lo, hi) = (num(PropTable.minOf(id)), num(PropTable.maxOf(id)))
    PropTable.typeOf(id) match
      case PropTable.TF32   => s"f32 $lo〜$hi"
      case PropTable.TDim   =>
        val units = if PropTable.allowsUnit(id, Dim.UnitAuto) then "、auto 可" else if PropTable.allowsUnit(id, Dim.UnitPercent) then "" else "、px のみ"
        s"dim ${if PropTable.minOf(id) < 0f then "±" else "0〜"}$hi$units"
      case PropTable.TColor => "color"
      case PropTable.TInt   => codeName(PropTable.nameOf(id), 0L).fold(s"int $lo〜$hi")(_ => s"enum ${enumName(PropTable.nameOf(id))}")
      case PropTable.TBool  => "bool"
      case PropTable.TI64   => "i64"
      case PropTable.TVec2  => s"vec2 $lo〜$hi"
      case PropTable.TStr   => "文字列 (STR_BEGIN)"
      case _                => "?"
  private def defaultText(id: Int): String =
    val d = PropTable.default(id)
    PropTable.typeOf(id) match
      case PropTable.TF32   => num(F32.unpack(d))
      case PropTable.TDim   => if (d >>> 32).toInt == Dim.UnitAuto then "auto" else num(F32.unpack(d))
      case PropTable.TColor => f"`0x${d.toInt}%08X`"
      case PropTable.TInt   => codeName(PropTable.nameOf(id), d).getOrElse(d.toString)
      case PropTable.TBool  => if d == 0L then "false" else "true"
      case PropTable.TVec2  => "(0, 0)"
      case PropTable.TStr   => "空"
      case _                => d.toString
  private def kindText(mask: Int): String =
    val ks = NodeKind.values.toList.filter(k => (mask & (1 << k.code)) != 0)
    if ks.length == NodeKind.values.length then "すべて" else ks.map(_.toString).mkString(" ")
  private def groupText(g: Int): String =
    if (g & PropTable.GPaint) != 0 then "見た目 (state 可)"
    else if (g & PropTable.GText) != 0 then "テキスト"
    else if (g & PropTable.GInteraction) != 0 then "操作"
    else "レイアウト"

  val propIds: List[Int] = (0 until PropTable.MaxId).filter(PropTable.typeOf(_) != PropTable.TUnknown).toList

  /** 目印の名前 → 表。 */
  val rendered: List[(String, String)] = List(
    "version" -> s"ABI 版 **${Abi.Major}.${Abi.Minor}** (`solfege_abi_version` = ${hex(Abi.Version)})。propId ${PropTable.count} 個、topic は 0〜${Abi.MaxTopics - 1}\n",
    "config" -> table("key", "値", "内容 (i64)")(config.map((n, v, d) =>
      Seq(upper(n), if v >= 0x100 then f"`0x$v%04X`" else v.toString, d))*),
    "flags" -> table("場所", "名前", "値", "意味")(flags.map((w, n, v, d) => Seq(w, upper(n), v.toString, d))*),
    "op" -> table("op", "値", "id", "a", "b")(ops.map((n, v, i, a, b) =>
      if n == "SetPropBase" then Seq("SET_PROP", s"${hex(v)}` \\| state<<16 \\| propId`".replace("``", ""), i, a, b) else Seq(upper(n), hex(v), i, a, b))*),
    "props" -> table("propId", "名前", "値", "付けられるノード", "分類", "既定値")(propIds.map(id =>
      Seq(id.toString, PropTable.nameOf(id), typeText(id), kindText(PropTable.kindMask(id)), groupText(PropTable.groupOf(id)), defaultText(id)))*),
    "enum" -> table("型", "値")(((coded.map((n, c) => n -> c.all.toSeq.map(v => v.toString -> v.code)) ++ plain).map((n, vs) =>
      Seq(n, vs.map((k, v) => s"$k=$v").mkString(" / "))))*),
    "event" -> table("kind", "値", "target", "a", "b")(events.map((n, v, t, a, b) => Seq(upper(n), v.toString, t, a, b))*),
    "notice" -> table("kind", "値", "内容")(notices.map((n, v, d) => Seq(upper(n), f"`0x$v%04X`", d))*),
    "limits" -> table("上限", "既定値", "set_config key")((limits.map((n, v) =>
      Seq(upper(n), v.toString, config.collectFirst { case (`n`, k, _) => k.toString }.getOrElse("?"))) ++
      hostLimits.map((n, v) => Seq(upper(n), v.toString, "— (host だけ)")))*)
  )

/** SPEC.md の表をコードに合わせて書き直す。 */
@main def updateSpecTables(): Unit =
  val out = AbiTables.rendered.foldLeft(AbiTables.read(AbiTables.specFile)) { case (spec, (name, body)) =>
    val (a, b) = AbiTables.span(spec, name)
    spec.substring(0, a) + body + spec.substring(b)
  }
  Files.writeString(AbiTables.specFile, out, UTF_8): Unit
