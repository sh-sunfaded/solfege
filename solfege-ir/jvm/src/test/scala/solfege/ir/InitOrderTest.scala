package solfege.ir

import java.net.URLClassLoader

/** 表の初期化順。host は `Props` に触らずに `PropTable` を引くので、どちらから触っても埋まっていること。
  * 同じ JVM では他のテストが先に初期化してしまうため、毎回まっさらなクラスローダーで確かめる。
  */
class InitOrderTest extends munit.FunSuite:
  private def fresh(): ClassLoader =
    val urls = List(classOf[Prop[?, ?]], classOf[scala.Option[?]], classOf[scala.CanEqual[?, ?]])
      .map(_.getProtectionDomain.getCodeSource.getLocation).distinct
    URLClassLoader(urls.toArray, ClassLoader.getPlatformClassLoader)

  private def module(l: ClassLoader, name: String): (Class[?], Object) =
    val c = Class.forName(name, true, l)
    (c, c.getField("MODULE$").get(c))

  test("PropTable を最初に触っても、全プロパティが登録済み") {
    val (c, m) = module(fresh(), "solfege.ir.PropTable$")
    assertEquals(c.getMethod("count").invoke(m).toString.toInt, PropTable.count)
    assert(PropTable.count > 60, PropTable.count.toString)
    assertEquals(c.getMethod("nameOf", classOf[Int]).invoke(m, Integer.valueOf(12)).toString, "Width")
  }

  test("Props を最初に触っても同じ") {
    val l = fresh()
    module(l, "solfege.ir.Props$"): Unit
    val (c, m) = module(l, "solfege.ir.PropTable$")
    assertEquals(c.getMethod("slotCount").invoke(m).toString.toInt, PropTable.slotCount)
  }
