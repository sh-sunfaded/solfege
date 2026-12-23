package solfege.text

import solfege.ir.Utf8

class CharsTest extends munit.FunSuite:
  /** 分けてよい所に | を入れる。 */
  private def cut(s: String): String =
    val b = Utf8.encode(s)
    val out = StringBuilder()
    var i = 0
    while i < b.length do
      val cp = Chars.at(b, i)
      if i > 0 && Chars.canBreak(Chars.before(b, 0, i), cp) then out += '|'
      out ++= Character.toString(cp)
      i += Chars.length(b, i)
    out.result()

  test("和文は文字ごと、欧文は空白の後ろで分ける") {
    assertEquals(cut("攻撃力アップ"), "攻|撃|力|アッ|プ")
    assertEquals(cut("Hello brave new world"), "Hello |brave |new |world")
    assertEquals(cut("HPが100回復"), "HP|が|100|回|復")
    assertEquals(cut("a  b"), "a  |b")
    assertEquals(cut("はい　いいえ"), "は|い　|い|い|え")
  }

  test("禁則: 行頭に置かない文字の前と、行末に置かない文字の後ろでは分けない") {
    assertEquals(cut("「勇者」は、強い。"), "「勇|者」|は、|強|い。")
    assertEquals(cut("本当？！（笑）"), "本|当？！|（笑）")
    assertEquals(cut("データーー"), "デー|ターー")
    assertEquals(cut("きゃっと"), "きゃっ|と")
    assertEquals(cut("ｱｯﾌﾟ"), "ｱｯ|ﾌﾟ")
    assertEquals(cut("時々"), "時々")
  }

  test("三点リーダーとダッシュの並びは分けない") {
    assertEquals(cut("え……と"), "え……|と")
    assertEquals(cut("彼は――言う"), "彼|は|――|言|う")
  }

  test("改行しない空白と結合子の前後では分けない") {
    assertEquals(cut("第\u00a0一章"), "第\u00a0一|章")
    assertEquals(cut("漢\u2060字"), "漢\u2060字")
    assertEquals(cut("a\u200bb"), "a\u200b|b")
  }

  test("異体字セレクタの後ろは、付いている先の文字で決まる") {
    assertEquals(cut("葛\udb40\udd00城"), "葛\udb40\udd00|城")
    assertEquals(cut("「\ufe00葛"), "「\ufe00葛")
  }

  test("UTF-8 を前後にたどる") {
    val b = Utf8.encode("aé漢😀")
    assertEquals(List(0, 1, 3, 6).map(Chars.at(b, _)), List('a'.toInt, 0xe9, 0x6f22, 0x1f600))
    assertEquals(List(0, 1, 3, 6).map(Chars.length(b, _)), List(1, 2, 3, 4))
    assertEquals(List(1, 3, 6, 10).map(Chars.before(b, 0, _)), List('a'.toInt, 0xe9, 0x6f22, 0x1f600))
  }
