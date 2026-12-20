package com.anjunar.jmail.ui.desktop

import com.anjunar.jmail.core.{AccountSession, Accounts}
import com.anjunar.jmail.domain.Message
import com.anjunar.jmail.mime.MimeCharsets
import com.anjunar.jmail.presentation.{ComposeKind, ComposerModel, DraftKeeper}
import com.anjunar.jmail.spi.testkit.{ManualClock, TestCrypto}
import com.anjunar.jmail.state.{AccountState, ComposeSettings, Identity, PasswordAuth, ServerSettings}
import com.anjunar.scalaee.property.ListProperty

/** A composer without accounts that could send: for the window's picture and its tests. `format`: `compose.format`. */
object ComposerFixture:
  private val states = Seq(
    AccountState.of("a1", "Privat", ServerSettings("imap.example.org"), ServerSettings("smtp.example.org", 465),
      PasswordAuth("ada"), Seq(Identity("Ada Beispiel", "ada@example.org", "Ada"))),
    AccountState.of("a2", "Arbeit", ServerSettings("imap.example.com"), ServerSettings("smtp.example.com", 465),
      PasswordAuth("ada"), Seq(Identity("Ada Beispiel", "ada@example.com", ""))))

  private val accounts = new Accounts:
    def onArrival(listener: com.anjunar.jmail.core.Arrival => Unit) = com.anjunar.scalaee.property.Subscription.onClose(())
    val sessions = ListProperty[AccountSession]()
    def session(id: String) = None
    val notices = ListProperty[Message]()
    def refresh(): Unit = ()
    def setPassword(id: String, password: Array[Char]): Unit = ()
    def remove(id: String): Unit = ()
    def close(): Unit = ()

  def model(format: String, keeper: Option[DraftKeeper] = None): ComposerModel =
    val settings = ComposeSettings()
    settings.format.set(format)
    val m = ComposerModel(accounts, () => states, settings, TestCrypto(), ManualClock(1796720400000L), MimeCharsets.builtin, _ => 60, keeper)
    m.start(ComposeKind.New, None, Some("a1"))
    m
