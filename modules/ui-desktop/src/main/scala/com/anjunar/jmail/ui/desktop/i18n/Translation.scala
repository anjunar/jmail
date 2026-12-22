package com.anjunar.jmail.ui.desktop.i18n

import com.anjunar.scalaee.ui.i18n.{I18nLocale, RuntimeMessage, i18n}

/** One UI language: the English `i18n"..."` messages with their translation.
  *
  * A new language is one more `object` like [[German]], listed in [[Languages.all]]. Messages it leaves
  * out fall back to English.
  */
trait Translation:
  def locale: I18nLocale

  /** The language's own name, as the menu lists it ("Deutsch", "Français"). */
  def languageName: String

  def entries: Seq[(RuntimeMessage, String)]

/** English is the language of the source texts: it only needs entries where a count chooses the
  * singular (`{count|# message|# messages}`).
  */
object English extends Translation:
  override val locale: I18nLocale = I18nLocale.En
  override val languageName: String = "English"

  // Placeholder names of the messages below; only their names matter.
  private val count, query, reason = ()

  override val entries: Seq[(RuntimeMessage, String)] = Seq(
    i18n"The server refused to mark $count messages ($reason). The change has been undone." -> "The server refused to mark {count|# message|# messages} ({reason}). The change has been undone.",
    i18n"The server refused to move $count messages ($reason). The change has been undone." -> "The server refused to move {count|# message|# messages} ({reason}). The change has been undone.",
    i18n"The server refused to delete $count messages ($reason). The change has been undone." -> "The server refused to delete {count|# message|# messages} ({reason}). The change has been undone.",
    i18n"$count new emails" -> "{count|# new email|# new emails}",
    i18n"$count unread emails" -> "{count|# unread email|# unread emails}",
    i18n"$count results for “$query”" -> "{count|# result|# results} for “{query}”",
    i18n"$count messages in the outbox have not been sent yet. They will be lost." -> "{count|# message in the outbox has not been sent yet. It|# messages in the outbox have not been sent yet. They} will be lost."
  )
