package com.anjunar.jmail.ui.desktop

import org.scalatest.funsuite.AnyFunSuite

final class UnreadBadgeSpec extends AnyFunSuite:

  test("the number: as it is up to 99, then 99+"):
    assert(Seq(1, 42, 99, 100, 12345).map(UnreadBadge.label) == Seq("1", "42", "99", "99+", "99+"))

  test("the picture: a disc with clear corners and the number within, at every scale"):
    OnFx {
      for scale <- Seq(1.0, 1.5, 2.0); count <- Seq(1, 42, 100) do
        val p = UnreadBadge.picture(count, scale)
        def alpha(x: Int, y: Int) = p.bgra(4 * (y * p.size + x) + 3) & 0xff
        assert(p.size == (16 * scale).toInt && alpha(0, 0) == 0 && alpha(p.size - 1, p.size - 1) == 0)
        assert(alpha(p.size / 2, 1) == 255)
        val light = p.bgra.grouped(4).count(c => c.forall(b => (b & 0xff) > 200))
        assert(light > p.size, s"$count at $scale")
    }

  test("the taskbar takes the number and gives it back"):
    assume(System.getProperty("os.name").startsWith("Windows"))
    OnFx(UnreadBadge.probe())
