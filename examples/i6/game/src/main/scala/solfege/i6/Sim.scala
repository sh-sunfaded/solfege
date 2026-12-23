package solfege.i6

/** 決まった数の枠を使い回す入れ物。`kind` が 0 の枠は空き。 */
final class Slots(val size: Int):
  val kind = new Array[Int](size)
  val x    = new Array[Float](size)
  val y    = new Array[Float](size)
  val dx   = new Array[Float](size)
  val dy   = new Array[Float](size)
  val hp   = new Array[Int](size)
  /** 残りの歩数や、生まれてからの歩数。 */
  val age  = new Array[Int](size)

  /** 空いている枠に入れる。なければ捨てる。 */
  def add(k: Int, px: Float, py: Float, vx: Float, vy: Float, health: Int, life: Int): Unit =
    var i = 0
    while i < size && kind(i) != 0 do i += 1
    if i < size then
      kind(i) = k
      x(i) = px
      y(i) = py
      dx(i) = vx
      dy(i) = vy
      hp(i) = health
      age(i) = life
  inline def each(inline f: Int => Unit): Unit =
    var i = 0
    while i < size do
      if kind(i) != 0 then f(i)
      i += 1
  def count: Int =
    var n = 0
    each(_ => n += 1)
    n

/** 1 歩ぶんの操作。 */
final class Command:
  /** 歩く向き (-1、0、1)。 */
  var walkX = 0
  var walkY = 0
  /** ねらう所 (森の座標)。 */
  var aimX = 0f
  var aimY = 0f
  var shoot = false
  var flare = false
  var drink = false

/** 夜の間に起きたこと。画面のお知らせになる。 */
enum News derives CanEqual:
  case Slain(kind: Int, score: Int)
  case Found(potions: Int)
  case Drunk(healed: Int)
  case FireHurt(left: Int)
  case FlareReady

/** 一晩の進行。1 歩 = 1/60 秒。
  *
  * 種と操作が同じなら、どの環境でも同じ結果になる (小数の計算は四則と平方根だけを使う)。描き方も UI も知らない。
  */
final class Sim(seed: Int):
  import Sim.*

  // ---- 守り手 ----
  var x     = FireX
  var y     = FireY + 110f
  var hp    = MaxHp
  /** 向き (長さ 1)。 */
  var faceX = 0f
  var faceY = 1f
  /** 触れられた直後の、続けて傷つかない残りの歩数。 */
  var safe  = 0
  private var cool = 0
  var potions = 3
  /** 「はらい火」のたまり具合 (0〜FlareSteps)。 */
  var charge  = FlareSteps
  /** 「はらい火」が広がっている残りの歩数。 */
  var burst   = 0

  // ---- 森 ----
  var fire  = 100
  var left  = NightSteps
  var steps = 0
  var score = 0
  var slain = 0
  val foes  = Slots(24)
  val balls = Slots(48)
  val sparks = Slots(256)
  /** 当たった所の数字。`hp` に数を入れる (守り手が受けたものは負)。 */
  val hits  = Slots(Contract.Hits)
  private var spawnIn = 60
  private var rng = if seed == 0 then 1 else seed

  /** 起きたことの届け先。 */
  var news: News => Unit = _ => ()

  def over: Boolean = hp <= 0 || fire <= 0
  def dawn: Boolean = left <= 0

  /** 0〜n-1 のでたらめな数 (xorshift32)。 */
  private def dice(n: Int): Int =
    rng ^= rng << 13
    rng ^= rng >>> 17
    rng ^= rng << 5
    (rng & 0x7fffffff) % n

  /** 1 歩進める。crowd は影の多さ (1〜3)。 */
  def step(c: Command, crowd: Int): Unit =
    steps += 1
    left -= 1
    walk(c)
    if cool > 0 then cool -= 1
    if safe > 0 then safe -= 1
    if burst > 0 then burst -= 1
    if charge < FlareSteps then
      charge += 1
      if charge == FlareSteps then news(News.FlareReady)
    if c.shoot && cool == 0 then shoot(c)
    if c.flare && charge == FlareSteps then flare()
    if c.drink then drink()
    spawn(crowd)
    foes.each(chase)
    apart()
    balls.each(fly)
    sparks.each { i =>
      sparks.x(i) += sparks.dx(i)
      sparks.y(i) += sparks.dy(i)
      sparks.dx(i) *= 0.92f
      sparks.dy(i) *= 0.92f
      wane(sparks, i)
    }
    hits.each { i =>
      hits.y(i) -= 0.7f
      wane(hits, i)
    }

  private def wane(s: Slots, i: Int): Unit =
    s.age(i) -= 1
    if s.age(i) <= 0 then s.kind(i) = 0

  private def walk(c: Command): Unit =
    val pace = if c.walkX != 0 && c.walkY != 0 then Pace * 0.70710677f else Pace
    x = within(x + c.walkX * pace, 24f, Width - 24f)
    y = within(y + c.walkY * pace, 24f, Height - 24f)
    val dx = c.aimX - x
    val dy = c.aimY - y
    val d  = length(dx, dy)
    if d > 1f then
      faceX = dx / d
      faceY = dy / d

  private def shoot(c: Command): Unit =
    cool = 11
    balls.add(1, x + faceX * 16f, y + faceY * 16f - 6f, faceX * 9f, faceY * 9f, 0, 80)

  private def flare(): Unit =
    charge = 0
    burst = BurstSteps
    foes.each { i =>
      val dx = foes.x(i) - x
      val dy = foes.y(i) - y
      if dx * dx + dy * dy < FlareReach * FlareReach then hurt(i, 24 + dice(9), dx, dy)
    }
    scatter(x, y, 28, 5.5f)

  private def drink(): Unit =
    if potions > 0 && hp < MaxHp then
      potions -= 1
      val healed = math.min(MaxHp - hp, 35)
      hp += healed
      news(News.Drunk(healed))

  private def spawn(crowd: Int): Unit =
    spawnIn -= 1
    if spawnIn <= 0 && !dawn then
      // 夜がふけるほど短くなる
      spawnIn = math.max(14, (150 - steps / 60) / (crowd * 2 - 1))
      val kind = dice(10) match
        case 0 | 1     => Big
        case 2 | 3 | 4 => Quick
        case _         => Shade
      val along = dice(1000) / 1000f
      val (px, py) = dice(4) match
        case 0 => (along * Width, -30f)
        case 1 => (along * Width, Height + 30f)
        case 2 => (-30f, along * Height)
        case _ => (Width + 30f, along * Height)
      foes.add(kind, px, py, 0f, 0f, Health(kind), 0)

  /** 影は、近くにいる守り手か、かがり火へ向かう。 */
  private def chase(i: Int): Unit =
    foes.age(i) += 1
    val px = x - foes.x(i)
    val py = y - foes.y(i)
    val near = px * px + py * py < 230f * 230f
    val tx = if near then px else FireX - foes.x(i)
    val ty = if near then py else FireY - foes.y(i)
    val d  = math.max(1f, length(tx, ty))
    val v  = Speed(foes.kind(i))
    // 速さは少しずつ変わる。はじかれても、しばらくすると元の向きへ戻る
    foes.dx(i) += (tx / d * v - foes.dx(i)) * 0.08f
    foes.dy(i) += (ty / d * v - foes.dy(i)) * 0.08f
    foes.x(i) += foes.dx(i)
    foes.y(i) += foes.dy(i)
    val touch = Radius(foes.kind(i)) + 12f
    if px * px + py * py < touch * touch && safe == 0 then
      val n = Bite(foes.kind(i)) + dice(4)
      hp = math.max(0, hp - n)
      safe = 45
      hits.add(1, x, y - 34f, 0f, 0f, -n, HitSteps)
      foes.dx(i) -= tx / d * 7f
      foes.dy(i) -= ty / d * 7f
    val fx = FireX - foes.x(i)
    val fy = FireY - foes.y(i)
    if fx * fx + fy * fy < 34f * 34f then
      fire = math.max(0, fire - Bite(foes.kind(i)))
      scatter(foes.x(i), foes.y(i), 10, 3f)
      foes.kind(i) = 0
      news(News.FireHurt(fire))

  /** 影どうしが重ならないように押し合う。 */
  private def apart(): Unit =
    foes.each { i =>
      foes.each { j =>
        if j > i then
          val dx = foes.x(j) - foes.x(i)
          val dy = foes.y(j) - foes.y(i)
          val want = (Radius(foes.kind(i)) + Radius(foes.kind(j))) * 0.9f
          val d2 = dx * dx + dy * dy
          if d2 < want * want && d2 > 0.01f then
            val d = sqrt(d2)
            val push = (want - d) * 0.25f / d
            foes.x(i) -= dx * push
            foes.y(i) -= dy * push
            foes.x(j) += dx * push
            foes.y(j) += dy * push
      }
    }

  private def fly(i: Int): Unit =
    balls.x(i) += balls.dx(i)
    balls.y(i) += balls.dy(i)
    wane(balls, i)
    if balls.age(i) % 3 == 0 then sparks.add(1, balls.x(i), balls.y(i), (dice(7) - 3) * 0.15f, (dice(7) - 3) * 0.15f, 0, 14)
    var j = 0
    while j < foes.size && balls.kind(i) != 0 do
      if foes.kind(j) != 0 then
        val dx = foes.x(j) - balls.x(i)
        val dy = foes.y(j) - balls.y(i)
        val r  = Radius(foes.kind(j)) + 6f
        if dx * dx + dy * dy < r * r then
          balls.kind(i) = 0
          hurt(j, (8 + dice(5)) * (if dice(8) == 0 then 2 else 1), balls.dx(i), balls.dy(i))
      j += 1

  private def hurt(i: Int, n: Int, dx: Float, dy: Float): Unit =
    val d = math.max(1f, length(dx, dy))
    foes.hp(i) -= n
    foes.dx(i) += dx / d * 3f
    foes.dy(i) += dy / d * 3f
    hits.add(1, foes.x(i), foes.y(i) - Radius(foes.kind(i)) - 14f, 0f, 0f, n, HitSteps)
    scatter(foes.x(i), foes.y(i), 5, 2.5f)
    if foes.hp(i) <= 0 then
      val k = foes.kind(i)
      scatter(foes.x(i), foes.y(i), 12, 3.5f)
      foes.kind(i) = 0
      score += Worth(k)
      slain += 1
      news(News.Slain(k, Worth(k)))
      if k == Big && potions < 9 && dice(3) == 0 then
        potions += 1
        news(News.Found(potions))

  /** 火の粉。 */
  private def scatter(px: Float, py: Float, n: Int, v: Float): Unit =
    var i = 0
    while i < n do
      val vx = (dice(201) - 100) / 100f
      val vy = (dice(201) - 100) / 100f
      sparks.add(1, px, py, vx * v, vy * v, 0, 16 + dice(18))
      i += 1

object Sim:
  /** 森の広さ。 */
  inline val Width  = 1600f
  inline val Height = 1000f
  /** かがり火の場所。 */
  inline val FireX = 800f
  inline val FireY = 500f
  inline val MaxHp = 100
  inline val NightSteps = 90 * 60
  inline val FlareSteps = 6 * 60
  inline val BurstSteps = 24
  inline val FlareReach = 190f
  inline val HitSteps   = 42
  private inline val Pace = 2.7f

  // 影の種類。番号は Contract.Names と同じ
  inline val Shade = 1
  inline val Big   = 2
  inline val Quick = 3
  val Health = Array(0, 22, 64, 12)
  val Radius = Array(0f, 15f, 25f, 11f)
  private val Speed = Array(0f, 1.15f, 0.75f, 2.0f)
  private val Bite  = Array(0, 7, 14, 5)
  private val Worth = Array(0, 10, 30, 20)

  private inline def within(v: Float, lo: Float, hi: Float): Float = math.max(lo, math.min(hi, v))
  private def sqrt(v: Float): Float = math.sqrt(v.toDouble).toFloat
  private def length(x: Float, y: Float): Float = sqrt(x * x + y * y)

/** 話の相手と台本。 */
final case class Person(tag: Int, name: String, x: Float, y: Float, pages: Vector[Page])
/** 1 ページ。答えは (書いてあること, 次のページ)。次が -1 なら話は終わる。`gift` は、着いたときに 1 晩に 1 度だけもらえる薬の数。 */
final case class Page(body: String, answers: Vector[(String, Int)] = Vector.empty, next: Int = -1, gift: Int = 0)

object Story:
  val people: Vector[Person] = Vector(
    Person(4, "薬師ヨモギ", 676f, 424f, Vector(
      Page("よう来たね。影どもは火をいやがる。かがり火を絶やさなければ、朝まで持ちこたえられるよ。", next = 1),
      Page("薬がいるかい？ 今夜の分は、これきりだよ。", Vector("2 本ください" -> 2, "まだ平気です" -> 3)),
      Page("はいよ。傷を負ったら、下の「薬」を押すか、1 のキーで飲むんだよ。", gift = 2),
      Page("そうかい。無理はおしでないよ。")
    )),
    Person(5, "旅人レオン", 934f, 588f, Vector(
      Page("やあ、守り手さん。北から来たんだが、道じゅう影だらけだった。聞きたいことはあるかい？", Vector("戦い方" -> 1, "影のこと" -> 2, "夜明けまで" -> 3, "またあとで" -> -1)),
      Page("ねらってクリックすれば灯の玉が飛ぶ。囲まれたら、スペースの「はらい火」で押し返すんだ。たまるまで 6 秒かかるから、使いどころを選ぶこと。", next = 0),
      Page("小さいのは足が速い。大きいのは遅いが、触れられると痛い。大きな影は、ときどき薬を落とすよ。", next = 0),
      Page("東の空が白むまで、あと少しだ。それまで、火と自分の身を守りきればいい。", next = 0)
    ))
  )
