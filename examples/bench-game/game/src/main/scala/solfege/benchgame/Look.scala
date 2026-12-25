package solfege.benchgame

import solfege.ir.*

/** UI が見せているものを、外から読む。 */
object Look:
  /** 位置を比べる文字。GPUI の側も同じ名前で、同じ要素の矩形を書く。 */
  val Texts: Set[String] = Set(
    "灯守", "影の森で、かがり火を朝まで守る", "歩く", "灯の玉", "休む",
    "守り手", "かがり火", "夜明けまで",
    "ひと休み",
    "灯が消えた", "夜が明けた", "得点", "はらった影"
  )
  /** 位置を比べるボタン (中の文字で呼ぶ)。 */
  val Buttons: Set[String] = Set("はじめる", "終わる", "続ける", "題名へ戻る", "もう一度", "はらい火")

  /** 目印の名前と、画面の上の矩形 (x, y, 幅, 高さ。論理ピクセル)。名前は `text:…` か `button:…`。 */
  def landmarks(g: Game): Vector[(String, Float, Float, Float, Float)] =
    val r   = g.layout.rects
    val out = Vector.newBuilder[(String, Float, Float, Float, Float)]
    // button の中にいるあいだは、そのボタンの矩形
    def walk(n: TreeNode, ox: Float, oy: Float, button: Option[(Float, Float, Float, Float)]): Unit =
      if n.isLayerRoot || n.get(Props.Display) != Display.None then
        val x = ox + r.x(n.index)
        val y = oy + r.y(n.index)
        val here = if n.get(Props.Role) == Role.Button then Some((x, y, r.w(n.index), r.h(n.index))) else button
        if !n.text.isEmpty then
          val t = n.text.toString
          if Texts(t) then out += ((s"text:$t", x, y, r.w(n.index), r.h(n.index)))
          if Buttons(t) then here.foreach((bx, by, bw, bh) => out += ((s"button:$t", bx, by, bw, bh)))
        var i = 0
        while i < n.childCount do
          walk(n.child(i), x, y, here)
          i += 1
    Seq(Layer.Base, Layer.Popup).foreach(l => walk(g.ui.host.tree.root(l), 0f, 0f, None))
    out.result()

  /** ボタンの真ん中 (操作を記録するとき、自動の操作がねらう所)。 */
  def center(g: Game, label: String): Option[(Float, Float)] =
    landmarks(g).collectFirst { case (n, x, y, w, h) if n == s"button:$label" => (x + w / 2f, y + h / 2f) }

  /** このプロセスの常駐量と、そのうち無名のもの (KiB)。/proc/self/status の VmRSS と RssAnon。 */
  def memory(): (Long, Long) =
    try
      val lines = String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("/proc/self/status"))).linesIterator.toVector
      def kib(key: String): Long = lines.find(_.startsWith(key)).map(_.drop(key.length).trim.takeWhile(_.isDigit).toLong).getOrElse(-1L)
      (kib("VmRSS:"), kib("RssAnon:"))
    catch case _: Exception => (-1L, -1L)
