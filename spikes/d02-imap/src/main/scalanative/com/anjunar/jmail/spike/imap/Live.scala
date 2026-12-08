package com.anjunar.jmail.spike.imap

object Runtime:
  val name: String = "Scala Native"

/** On Scala Native the transport comes from the operating system through a C shim (ARCHITECTURE.md 13.2, iOS); that
  * is D0.8, not this spike.
  */
object Live:
  def run(args: Seq[String]): Unit =
    println("! live: no TLS transport on Scala Native yet (platform-ios, D0.8)")
