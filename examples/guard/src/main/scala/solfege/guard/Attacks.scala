package solfege.guard

import solfege.game.Input
import solfege.ir.*

/** 部品ごとに、いちばん手間のかかるものを選んだもの。上限のすぐ下で動き続けるものと、上限を超えて断られるものがある。 */
object Attacks:
  private val Nodes   = 9_990 // 層の根と合わせて、要素の数の上限まで
  private val Patches = 19_990
  private val Bytes   = Limits().maxStringBytes
  private val Texts   = Limits().maxTextBytes / Bytes
  /** 1 フレームに書き換えられる、いちばん長い文字列の数。 */
  private val Rewrites = Patches / (Bytes / 24 + 3)
  private val Red = Color.rgb(0xc04040)

  private def one(p: Patch): Iterator[Patch] = Iterator(p)
  private def grey(n: Int): Color = Color.rgb(0x101010 + (n % 200) * 0x010101)
  private def many(n: Int)(f: Int => Iterator[Patch]): Iterator[Patch] = Iterator.range(0, n).flatMap(f)

  /** 設定で許される中でいちばん長い文字列を、できるだけたくさん、毎フレーム書き換える。どれも、番号の後は同じ字の繰り返し。 */
  private class Long(name: String, c: Char) extends Attack(name):
    private val bytes = 65_536
    override def limits = Limits(maxStringBytes = bytes)
    private def text(s: String) = s + c.toString * ((bytes - s.length) / c.toString.getBytes("UTF-8").length)
    def build(p: Pen) = pages(p, limits.maxTextBytes / bytes, 16f)(_ => text(""))
    override def each(p: Pen, n: Int) = many(Patches / (bytes / 24 + 3))(i => one(p.write(i, text(f"$n%04d$i%04d"))))

  /** 重ねた文字。i 番目は text(i)。 */
  private def pages(p: Pen, n: Int, size: Float)(text: Int => String): Iterator[Patch] = many(n)(i =>
    one(p.add(i, p.base, i, NodeKind.Text)) ++ Iterator(
      p.set(i, Props.PositionType, Position.Absolute), p.set(i, Props.Width, Dim.px(1280f)), p.set(i, Props.FontSize, size), p.write(i, text(i))
    )
  )
  /** i 番目の画像を、左から x の所に置く。 */
  private def picture(p: Pen, i: Int, x: Int): Iterator[Patch] =
    one(p.add(i, p.base, i, NodeKind.Image)) ++ p.place(i, x, 0, 20, 20) ++ Iterator(p.set(i, Props.ImageAtlas, AtlasRef.of(i)), p.set(i, Props.ImageSrcSize, Vec2.of(512f, 512f)))
  private def repeat(s: String): String = s * (Bytes / s.getBytes("UTF-8").length)

  val all: Vector[Attack] = Vector(
    // ---- 文字 ----
    new Attack("改行だけの文字"):
      def build(p: Pen) = pages(p, Texts, 16f)(_ => "\n" * Bytes)
      override def each(p: Pen, n: Int) = many(Texts)(i => one(p.set(i, Props.FontSize, 16f + n % 2)))
    ,
    new Attack("用字系が 1 字ごとに変わる文字"):
      def build(p: Pen) = pages(p, Texts, 16f)(i => repeat("aあ"))
      override def each(p: Pen, n: Int) = many(Rewrites)(i => one(p.write(i, f"$n%04d$i%04d" + repeat("aあ").drop(8))))
    ,
    // 用字系ごとの準備は、使った順の一覧から探される。種類が多いほど、1 字ごとに一覧の奥まで探すことになる
    new Attack("用字系が 1 字ごとに、何十種類も変わる文字"):
      private val scripts = Vector(
        0x3b1, 0x3e2, 0x431, 0x561, 0x5d0, 0x627, 0x710, 0x780, 0x7ca, 0x800, 0x840, 0x905, 0x985, 0xa05, 0xa85, 0xb05, 0xb85, 0xc05, 0xc85, 0xd05, 0xd85,
        0xe01, 0xe81, 0xf40, 0x1000, 0x10d0, 0x1100, 0x1200, 0x13a0, 0x1401, 0x1681, 0x16a0, 0x1700, 0x1720, 0x1740, 0x1760, 0x1780, 0x1820, 0x1900, 0x1950,
        0x1980, 0x1a00, 0x1a20, 0x1b05, 0x1b83, 0x1bc0, 0x1c00, 0x1c5a, 0x2c00, 0x2d30, 0x3105, 0xa000, 0xa4d0, 0xa500, 0xa6a0, 0xa800, 0xa840, 0xa882,
        0xa90a, 0xa930, 0xa984, 0xaa00, 0xaa80, 0xaae0
      ).map(_.toChar).mkString
      def build(p: Pen) = pages(p, Texts, 16f)(i => repeat(scripts))
      override def each(p: Pen, n: Int) = many(Rewrites)(i => one(p.write(i, f"$n%04d$i%04d" + repeat(scripts).drop(8))))
    ,
    new Attack("結合文字だけの文字"):
      def build(p: Pen) = pages(p, Texts, 16f)(i => repeat("か\u3099"))
      override def each(p: Pen, n: Int) = many(Rewrites)(i => one(p.write(i, f"$n%04d$i%04d" + repeat("か\u3099").drop(8))))
    ,
    // 任意のハイフンは、前の字に付いて働くが、どれも 1 つのまとまりになる。行を分けてよいかを決めるときに見る「前の字」は、ずっと前にある
    new Long("任意のハイフンだけの文字", '\u00ad'),
    // 字詰めの表にハイフンが載っていると、HarfBuzz は、1 つごとに、続くハイフンを飛ばして次の字を探す
    new Long("任意のハイフンだけの文字を、字詰めのあるフォントで", '\u00ad'):
      override def kerned = true
    ,
    // 改行は字形にならない。前に出した文字列を覚えておく量を、字形の数だけで決めていると、いくらでも長いものを覚えることになる
    new Long("毎フレーム変わる、改行だけの長い文字", '\n'):
      override def frames = 200
    ,
    new Attack("1 px の字で画面を埋める"):
      def build(p: Pen) = pages(p, Texts, 1f)(_ => repeat("x"))
      override def each(p: Pen, n: Int) = one(p.set(0, Props.Opacity, 0.5f + n % 2 * 0.1f))
    ,
    new Attack("毎フレーム、見たことのない大きさの字"):
      def build(p: Pen) = pages(p, 20, 16f)(i => String(Array.tabulate(1000)(k => (0x4e00 + i * 1000 + k).toChar)))
      override def each(p: Pen, n: Int) = many(20)(i => one(p.set(i, Props.FontSize, 9f + n * 0.25f)))
    ,
    new Attack("毎フレーム、見たことのない大きさの大きな字"):
      def build(p: Pen) = pages(p, 20, 100f)(i => String(Array.tabulate(1000)(k => (0x4e00 + i * 1000 + k).toChar)))
      override def each(p: Pen, n: Int) = many(20)(i => one(p.set(i, Props.FontSize, 100f + n * 0.25f)))
    ,
    // 消えた要素のために覚えたものを残していると、要素の番号を変えるたびに溜まっていく
    new Attack("消えては、別の番号で現れる文字"):
      private val turn = Rewrites - 5
      override def frames = 60
      private def show(p: Pen, n: Int) = many(turn) { k =>
        val i = (n * turn + k) % Nodes
        val s = n * turn / Nodes
        Iterator(p.add(i, p.base, k, NodeKind.Text, s), Patch.text(p.id(i, s), Props.TextContent, "\n" * Bytes))
      }
      def build(p: Pen) = show(p, 0)
      override def each(p: Pen, n: Int) = many(turn)(k => one(Patch.Remove(p.id((n * turn + k) % Nodes, n * turn / Nodes)))) ++ show(p, n + 1)
    ,
    // 開いているモーダルは、開く前にフォーカスのあった要素を覚えている。それが消えても持ち続けると、モーダルを重ねるたびに溜まっていく
    new Attack("モーダルを重ねるたびに、前のモーダルの中身が消える"):
      private val inner = 9_000
      private val first = Nodes - inner
      override def frames = 200
      private def show(p: Pen, n: Int) =
        Iterator(p.add(n, p.popup, n), p.set(n, Props.Modal, true), p.add(first, p.id(n), 0, slot = n)) ++
          many(inner - 1)(k => one(p.add(first + 1 + k, p.id(first, n), k, slot = n))) ++
          Iterator(Patch.set(p.id(first + 1, n), Props.Focusable, true), Patch.SetFocus(p.id(first + 1, n)))
      def build(p: Pen) = show(p, 0)
      override def each(p: Pen, n: Int) = one(Patch.Remove(p.id(first, n))) ++ show(p, n + 1)
    ,
    new Attack("文字の総量を超える"):
      def build(p: Pen) = pages(p, Texts + 1, 16f)(_ => "x" * Bytes)
      override def refused = Some(PatchError.describe(PatchError.TooMuchText))
    ,
    // ---- レイアウト ----
    new Attack("計算が深さの指数で増える入れ子を、たくさん"):
      private val (chains, depth) = (60, 12)
      def build(p: Pen) = many(chains)(c => many(depth)(d =>
        val i = c * depth + d
        Iterator(p.add(i, if d == 0 then p.base else p.id(i - 1), if d == 0 then c else 0), p.set(i, Props.FlexDirection, FlexDirection.Row), p.set(i, Props.MarginLeft, Dim.percent(33f)))
      ))
      override def each(p: Pen, n: Int) = many(chains)(c => one(p.set(c * depth + depth - 1, Props.Height, Dim.px(1f + n % 2))))
    ,
    new Attack("計算が深さの指数で増える入れ子を、深く"):
      def build(p: Pen) = many(40)(i =>
        Iterator(p.add(i, if i == 0 then p.base else p.id(i - 1), 0), p.set(i, Props.FlexDirection, FlexDirection.Row), p.set(i, Props.MarginLeft, Dim.percent(33f)))
      )
      override def refused = Some("レイアウトの手間")
    ,
    new Attack("文字を書き換えながら、終わらない計算をさせる"):
      def build(p: Pen) = pages(p, 1, 16f)(_ => "はじめ")
      override def each(p: Pen, n: Int) = one(p.write(0, "次の文字")) ++ many(40)(i =>
        Iterator(p.add(i + 1, if i == 0 then p.base else p.id(i), if i == 0 then 1 else 0), p.set(i + 1, Props.FlexDirection, FlexDirection.Row), p.set(i + 1, Props.MarginLeft, Dim.percent(33f)))
      )
      override def refused = Some("レイアウトの手間")
    ,
    new Attack("折り返す箱に文字を詰めて、幅を変え続ける"):
      def build(p: Pen) = one(p.add(0, p.base, 0)) ++ Iterator(p.set(0, Props.FlexDirection, FlexDirection.Row), p.set(0, Props.FlexWrap, Wrap.Wrap)) ++
        many(Nodes - 1)(i => Iterator(p.add(i + 1, p.id(0), i, NodeKind.Text), p.write(i + 1, s"文字 $i")))
      override def each(p: Pen, n: Int) = one(p.set(0, Props.Width, Dim.px(1000f + n % 200)))
    ,
    new Attack("すべての要素の位置の知らせを頼み、動かし続ける"):
      def build(p: Pen) = one(p.add(0, p.base, 0)) ++ p.place(0, 0, 0, 100, 100) ++ many(Nodes - 1)(i =>
        val d = i % 60 // 深いほど、画面上の位置を求めるのに手間がかかる
        Iterator(p.add(i + 1, if d == 0 then p.id(0) else p.id(i), if d == 0 then i / 60 else 0), Patch.SubscribeLayout(p.id(i + 1), true))
      )
      override def each(p: Pen, n: Int) = one(p.set(0, Props.Left, Dim.px((n % 100).toFloat)))
    ,
    // ---- 木 ----
    new Attack("並びの端から端への移動"):
      def build(p: Pen) = many(Nodes)(i => one(p.add(i, p.base, i)))
      override def each(p: Pen, n: Int) = Iterator.range(0, 16_000).map(k => Patch.Move(p.id((k + n * 7) % Nodes), p.base, if k % 2 == 0 then 0 else Nodes - 1))
    ,
    new Attack("並びの端から端への移動を、上限を超えて"):
      def build(p: Pen) = many(Nodes)(i => one(p.add(i, p.base, i)))
      override def each(p: Pen, n: Int) = Iterator.range(0, Patches).map(k => Patch.Move(p.id(k % Nodes), p.base, if k % 2 == 0 then 0 else Nodes - 1))
      override def refused = Some(PatchError.describe(PatchError.TooMuchWork))
    ,
    new Attack("大きな部分木の移動"):
      private val size = Nodes - 2
      def build(p: Pen) = Iterator(p.add(0, p.base, 0), p.add(1, p.base, 1), p.add(2, p.id(0), 0)) ++ many(size - 1)(i => one(p.add(i + 3, p.id(2), i, NodeKind.Text)))
      override def each(p: Pen, n: Int) = Iterator.range(0, Limits().maxTreeWork / (size + 1)).map(k => Patch.Move(p.id(2), p.id((k + 1) % 2), 0))
    ,
    // 子の並びは、増えると倍に伸びる。子が抜けても縮まないと、渡し歩くだけで、空の入れ物がどれも大きな並びを抱えることになる
    new Attack("たくさんの子を、入れ物から入れ物へ渡し歩く"):
      private val kids  = 1_025 // 伸びた直後の数
      private val boxes = Nodes - kids
      private val hops  = Patches / kids
      def build(p: Pen) = many(boxes)(i => one(p.add(i, p.base, i))) ++ many(kids)(i => one(p.add(boxes + i, p.id(0), i)))
      override def each(p: Pen, n: Int) = Iterator.range(n * hops, (n + 1) * hops).flatMap(h =>
        Iterator.range(0, kids).map(i => Patch.Move(p.id(boxes + i), p.id((h + 1) % boxes), i))
      )
      override def frames  = 480
      override def seconds = 60
      override def memory  = 96 // 木とレイアウトの、どちらか片方だけが縮まなくても超える
    ,
    new Attack("すべて消して、すべて足す"):
      def build(p: Pen) = many(Nodes)(i => one(p.add(i, p.base, 0)))
      override def each(p: Pen, n: Int) =
        Iterator.range(0, Nodes).map(i => Patch.Remove(p.id(i, n))) ++ Iterator.range(0, Nodes).map(i => p.add(i, p.base, 0, slot = n + 1))
    ,
    new Attack("表の 1 か所に集まる安定キー"):
      private val clash = 1_700
      def build(p: Pen) = many(Nodes)(i => Iterator(p.add(i, p.base, i), p.set(i, Props.Key, NodeKey.of(if i < clash then Clash(i) else i.toLong))))
      override def resend = true
    ,
    new Attack("表の 1 か所に集まる安定キーを、上限を超えて"):
      def build(p: Pen) = many(Nodes)(i => Iterator(p.add(i, p.base, i), p.set(i, Props.Key, NodeKey.of(Clash(i)))))
      override def resend = true
      override def refused = Some(PatchError.describe(PatchError.TooMuchWork))
    ,
    // ---- 描画 ----
    new Attack("画面いっぱいの箱を重ねる"):
      def build(p: Pen) = many(1_500)(i => one(p.add(i, p.base, i)) ++ (if i < 290 then p.place(i, 0, 0, 1280, 720) else p.place(i, i % 1200, i % 700, 20, 20)) ++ one(p.set(i, Props.BackgroundColor, Red)))
      override def each(p: Pen, n: Int) = one(p.set(0, Props.BackgroundColor, grey(n)))
    ,
    new Attack("画面いっぱいの箱を重ねて、上限を超える"):
      def build(p: Pen) = many(300)(i => one(p.add(i, p.base, i)) ++ p.place(i, 0, 0, 1280, 720) ++ one(p.set(i, Props.BackgroundColor, Red)))
      override def refused = Some("描ける量")
    ,
    new Attack("箱と文字を交互に重ねて、描画命令を増やす"):
      def build(p: Pen) = many(4_000)(i =>
        one(p.add(i, p.base, i, if i % 2 == 0 then NodeKind.Box else NodeKind.Text)) ++ p.place(i, 0, 0, 20, 20) ++ one(if i % 2 == 0 then p.set(i, Props.BackgroundColor, Red) else p.write(i, "字"))
      )
      override def each(p: Pen, n: Int) = one(p.set(0, Props.BackgroundColor, grey(n)))
    ,
    new Attack("すべての要素の色を、毎フレーム別の色へ移り変わらせる"):
      def build(p: Pen) = many(Nodes)(i =>
        one(p.add(i, p.base, i)) ++ Iterator(
          p.set(i, Props.Height, Dim.px(3f)), p.set(i, Props.BorderWidth, 1f), p.set(i, Props.BackgroundColor, Red),
          Patch.transition(p.id(i), Props.BackgroundColor, 60_000, Easing.EaseInOut), Patch.transition(p.id(i), Props.BorderColor, 60_000, Easing.EaseInOut),
          Patch.transition(p.id(i), Props.Opacity, 60_000, Easing.EaseInOut), Patch.transition(p.id(i), Props.CornerRadius, 60_000, Easing.EaseInOut)
        ))
      override def each(p: Pen, n: Int) = many(Nodes)(i => Iterator(p.set(i, Props.BackgroundColor, grey(n + i)), p.set(i, Props.BorderColor, grey(n * 3 + i))))
    ,
    new Attack("画面の画像を、上限いっぱいまで、毎フレーム入れ替える"):
      private val most = 64
      override def images = 256
      def build(p: Pen) = many(most)(i => picture(p, i, i * 20 % 1280))
      override def each(p: Pen, n: Int) = many(most)(i => one(p.set(i, Props.ImageAtlas, AtlasRef.of(i + n * most))))
    ,
    // 重ねて、番号を 1 つごとに変えると、どれも別の描画命令になる
    new Attack("GPU に置けない画像を、描画命令の数だけ重ねる"):
      override def images = 256
      override def unplaceable = true
      def build(p: Pen) = many(4_000)(i => picture(p, i, 0))
      override def each(p: Pen, n: Int) = one(p.set(0, Props.ImageTint, grey(n)))
    ,
    // ---- 操作 ----
    new Attack("フォーカスできる要素を敷き詰めて、キーを押し続ける"):
      private val keys = Vector(KeyCode.Tab, KeyCode.Down, KeyCode.Right, KeyCode.Tab, KeyCode.Up, KeyCode.Left)
      def build(p: Pen) = many(Nodes)(i => one(p.add(i, p.base, i)) ++ Iterator(p.set(i, Props.Focusable, true), p.set(i, Props.Height, Dim.px(1f))))
      override def input(n: Int) = Vector.tabulate(1_024)(k => if k % 2 == 0 then Input.KeyDown(keys(k / 2 % keys.length)) else Input.KeyUp(keys(k / 2 % keys.length)))
    ,
    new Attack("要素を重ねて、ポインタとホイールを動かし続ける"):
      def build(p: Pen) = many(Nodes)(i =>
        val d = i % 60
        one(p.add(i, if d == 0 then p.base else p.id(i - 1), if d == 0 then i / 60 else 0)) ++ (if d == 0 then p.place(i, 0, 0, 1280, 720) else Iterator.empty)
      )
      override def input(n: Int) = Vector.tabulate(1_024)(k =>
        if k % 8 == 0 then Input.Wheel(k.toFloat, 300f, 0f, 1f) else Input.Move((k * 7 % 1280).toFloat, (k % 720).toFloat))
    ,
    new Attack("すべての入れ物を、何度もスクロールさせる"):
      def build(p: Pen) = many(Nodes / 2)(i =>
        Iterator(p.add(i * 2, p.base, i), p.set(i * 2, Props.ScrollAxis, ScrollAxis.Both), p.set(i * 2, Props.Height, Dim.px(10f)), p.add(i * 2 + 1, p.id(i * 2), 0), p.set(i * 2 + 1, Props.Height, Dim.px(1000f)))
      )
      override def each(p: Pen, n: Int) = Iterator.range(0, Patches).map(k => Patch.SetScroll(p.id(k % (Nodes / 2) * 2), 0f, ((k * 31 + n * 17) % 900).toFloat, k % 3 != 0))
    ,
    // ---- 設定できる上限まで ----
    new Attack("いちばん深い入れ子"):
      override def limits = Limits(maxDepth = 256)
      def build(p: Pen) = many(30)(c => many(255)(d =>
        val i = c * 255 + d
        Iterator(p.add(i, if d == 0 then p.base else p.id(i - 1), if d == 0 then c else 0)) ++ (if d == 0 then p.place(i, c * 10, 0, 1000, 700) else Iterator(p.set(i, Props.PositionType, Position.Absolute)))
          ++ Iterator(p.set(i, Props.ScrollAxis, ScrollAxis.Both), p.set(i, Props.Focusable, true)) ++ (if d == 254 then one(p.set(i, Props.BackgroundColor, Red)) else Iterator.empty)
      ))
      override def each(p: Pen, n: Int) = Iterator.tabulate(30)(c => p.set(c * 255, Props.Left, Dim.px((c * 10 + n % 5).toFloat)))
      override def input(n: Int) = Vector(Input.Move((n * 13 % 1000).toFloat, 300f), Input.Wheel(500f, 300f, 0f, -1f), Input.KeyDown(KeyCode.Tab), Input.KeyUp(KeyCode.Tab))
  )

/** `LongMap` の同じ場所に集まる安定キー。表はキーを混ぜて場所を決めるが、混ぜ方が分かっていれば逆算できる。 */
object Clash:
  private def inverse(m: Long): Long = (1 to 6).foldLeft(m)((x, _) => x * (2L - m * x))
  private def unshift(z: Long, s: Int): Long = Iterator.iterate(z)(x => z ^ (x >>> s)).drop(64 / s + 1).next()
  private val m1 = inverse(0x94d049bb133111ebL)
  private val m2 = inverse(0xbf58476d1ce4e5b9L)
  private def unmix(v: Long): Long = unshift(unshift(unshift(v, 31) * m1, 27) * m2, 30) - 0x9e3779b97f4a7c15L
  private val scope = LongMap.mix(Layer.Base.code.toLong)
  def apply(i: Int): Long = unmix(unmix(unmix((i.toLong << 20) | 5L)) ^ scope)
