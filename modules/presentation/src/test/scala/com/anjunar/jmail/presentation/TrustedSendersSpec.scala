package com.anjunar.jmail.presentation

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.domain.{MailError, Message}
import com.anjunar.jmail.mime.MimeCharsets
import com.anjunar.jmail.state.{AppState, StateStore}
import com.anjunar.scalaee.property.Property

/** The list of trusted senders: add, remove, and every change saved. The reading pane's side is in PresentationSpec. */
final class TrustedSendersSpec extends AnyFunSuite:

  private final class Store(warning: Option[Message] = None) extends StateStore:
    val state                              = new AppState
    val saveFailure                        = Property(Option.empty[Message])
    var saves                              = 0
    def startupWarning: Option[Message]    = warning
    def initialize(): Unit                 = ()
    def initializeFrom(read: Either[MailError, Option[String]]): Unit = ()
    def scheduleSave(): Unit               = saves += 1
    def saveNow(): Unit                    = ()
    def queueFinalSave(): Unit             = ()
    def close(): Unit                      = ()

  private def model(store: Store) = TrustedSendersModel(store, MimeCharsets.builtin)

  test("addresses are added as typed or pasted, each once, and saved"):
    val store = Store()
    val m     = model(store)
    assert(m.add(" news@example.org ") == Right(Seq("news@example.org")))
    assert(store.saves == 1)
    assert(m.add("\"Beispiel, Bob\" <bob@example.org>; carol@example.org") == Right(Seq("bob@example.org", "carol@example.org")))
    assert(m.add("News@Example.org").isRight)
    assert(m.addresses.snapshot == Vector("news@example.org", "bob@example.org", "carol@example.org"))

  test("what is no address is named, and nothing of it is added"):
    val store = Store()
    val m     = model(store)
    assert(m.add("bob@example.org, carol") == Left("carol"))
    assert(m.add("@example.org").isLeft && m.add("ada@localhost").isLeft)
    assert(m.add("  ") == Right(Nil))
    assert(m.addresses.isEmpty && store.saves == 0)

  test("removing takes the chosen ones and is saved; a change from the reading pane is saved too"):
    val store = Store()
    val m     = model(store)
    store.state.trustedSenders.setAll(Seq("a@example.org", "b@example.org", "c@example.org"))
    val before = store.saves
    m.remove(Seq("a@example.org", "c@example.org"))
    assert(m.addresses.snapshot == Vector("b@example.org") && store.saves > before)
    val after = store.saves
    m.remove(Seq("x@example.org"))
    assert(store.saves == after)
    store.state.trustedSenders.add("d@example.org")
    assert(store.saves == after + 1)
    m.close()

  test("a second instance changes nothing"):
    val store = Store(Some(Message("state.secondInstance")))
    val m     = model(store)
    store.state.trustedSenders.add("a@example.org")
    m.add("b@example.org")
    m.remove(Seq("a@example.org"))
    assert(!m.editable && m.addresses.snapshot == Vector("a@example.org"))

  test("upper and lower case do not matter, another address does"):
    assert(TrustedSendersModel.covers(Seq("News@Example.org"), "news@example.ORG"))
    assert(!TrustedSendersModel.covers(Seq("news@example.org"), "news@example.org.evil.example"))
