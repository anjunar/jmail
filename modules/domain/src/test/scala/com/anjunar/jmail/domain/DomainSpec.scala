package com.anjunar.jmail.domain

import org.scalatest.funsuite.AnyFunSuite

/** The domain on its three runtimes (D0.4): the JVM, Scala Native and Scala.js run the same assertions. */
class DomainSpec extends AnyFunSuite:
  test("flags as bits, system flags from their IMAP names") {
    val f = Flags(SystemFlag.Seen.bit | SystemFlag.Draft.bit, Set("$Forwarded"))
    assert(f.has(SystemFlag.Seen) && f.has(SystemFlag.Draft) && !f.has(SystemFlag.Flagged))
    assert(SystemFlag.fromImap("\\seen").contains(SystemFlag.Seen))
    assert(SystemFlag.fromImap("\\Recent").isEmpty)
    assert(Flags.empty.system == 0)
  }

  test("addresses and values compare by content") {
    assert(Address(Some("Ada"), "ada", "example.org").mailbox == "ada@example.org")
    assert(Address(None, "a", "b") == Address(None, "a", "b"))
    assert(Timestamp(1L) != Timestamp(2L))
  }

  test("errors are values; the one exception carries them without a stack trace") {
    val e = intercept[MailException](MailException.raise(MailError.LimitExceeded("depth", 33)))
    assert(e.error == MailError.LimitExceeded("depth", 33))
    assert(e.getStackTrace.isEmpty)
    val c = Cancel()
    c.check()
    c.cancel()
    assert(intercept[MailException](c.check()).error == MailError.Cancelled)
    assert(!Cancel.none.isCancelled)
  }
