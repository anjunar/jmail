package com.anjunar.jmail.presentation

import java.util.Locale

import com.anjunar.jmail.mime.{Addresses, MimeCharsets}
import com.anjunar.jmail.state.StateStore
import com.anjunar.scalaee.property.{ReadOnlyListProperty, Subscription}

/** The senders whose external content JMail shows without asking (11.8): to look at, add and remove. Trust means only
  * that; a warning about a forged sender never asks this list. Whoever changes the list, the reading pane's "Absender
  * vertrauen" too, the change is saved. On the app thread.
  */
final class TrustedSendersModel(store: StateStore, charsets: MimeCharsets):
  private val senders = store.state.trustedSenders

  private val saving: Subscription = senders.onChange(_ => store.scheduleSave())

  /** The addresses as they were added. */
  val addresses: ReadOnlyListProperty[String] = senders

  /** False when `config.json` is not saved: a change would be gone with the next start. */
  def editable: Boolean = !store.startupWarning.exists(m => m.key == "state.secondInstance" || m.key == "state.readFailed")

  /** Trusts what was typed or pasted: one address or several, with or without names. Left is the first part that is no
    * address; then nothing is added. Right are the addresses, none if there was nothing to read.
    */
  def add(text: String): Either[String, Seq[String]] =
    val parts = Quoting.splitRecipients(text).map(p => p -> Addresses.parse(p, charsets))
    parts.find((_, found) => found.size != 1 || found.exists(a => a.local.isEmpty || !a.domain.contains('.'))) match
      case Some((part, _)) => Left(part)
      case None =>
        val found = parts.flatMap(_._2).map(_.mailbox)
        if editable then found.foreach(a => if !TrustedSendersModel.covers(senders.snapshot, a) then senders.add(a))
        Right(found)

  /** Their external content is blocked again, in the open message too. */
  def remove(gone: Seq[String]): Unit =
    if editable && senders.iterator.exists(gone.contains) then senders.setAll(senders.snapshot.filterNot(gone.contains))

  def close(): Unit = saving.close()

object TrustedSendersModel:
  /** Whether the address is among the trusted ones. Upper and lower case do not matter. */
  def covers(trusted: Seq[String], mailbox: String): Boolean =
    val wanted = key(mailbox)
    trusted.exists(t => key(t) == wanted)

  private def key(address: String): String = address.trim.toLowerCase(Locale.ROOT)
