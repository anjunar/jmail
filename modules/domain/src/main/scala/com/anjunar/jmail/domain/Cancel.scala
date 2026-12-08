package com.anjunar.jmail.domain

/** A cancellation token, passed as an ordinary parameter (13.4). Thread-safe through a volatile flag. */
final class Cancel:
  @volatile private var cancelled = false
  def cancel(): Unit          = cancelled = true
  def isCancelled: Boolean    = cancelled
  def check(): Unit           = if cancelled then MailException.raise(MailError.Cancelled)

object Cancel:
  /** A token nobody cancels. */
  val none: Cancel = Cancel()
