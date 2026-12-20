package com.anjunar.jmail.ui.desktop

import java.util.Locale

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.core.AccountStatus
import com.anjunar.jmail.domain.{FolderRole, MailError, Message}
import com.anjunar.jmail.presentation.QuoteWords
import com.anjunar.jmail.state.GeneralSettings
import com.anjunar.jmail.ui.desktop.i18n.{ChineseSimplified, English, French, German, Languages, Portuguese, Russian}
import com.anjunar.jmail.ui.desktop.i18n.RuntimeTexts.now
import com.anjunar.scalaee.ui.i18n.{I18nLocale, I18nRuntime, RuntimeMessage, i18n}
import ember.editor.languages.EditorLanguage

/** The languages of the view (12.9): complete, with the right word forms, and chosen by `general.locale`. */
final class LanguagesSpec extends AnyFunSuite:

  /** Placeholders of a translated pattern: name -> its word forms (empty for a plain `{name}`). */
  private def placeholders(pattern: String): Seq[(String, Seq[String])] =
    """\{([A-Za-z]\w*)(?:\|([^{}]*))?\}""".r
      .findAllMatchIn(pattern)
      .map(m => m.group(1) -> Option(m.group(2)).fold(Seq.empty[String])(_.split("\\|", -1).toSeq))
      .toSeq

  private def keyOf(message: RuntimeMessage) = message.key.source -> message.key.context

  test("every language translates every message, with the placeholders of its English source"):
    val wanted = German.entries.map(entry => keyOf(entry._1)).toSet
    for language <- Languages.all if language != English do
      val code = language.locale.code
      val keys = language.entries.map(entry => keyOf(entry._1))
      assert(keys.distinct.size == keys.size, s"$code lists a message twice")
      assert((wanted -- keys).isEmpty, s"$code misses messages")
      assert((keys.toSet -- wanted).isEmpty, s"$code has messages German does not translate")
      val forms = if Set("ru", "uk", "pl", "cs").contains(code) then 3 else 2
      for (message, pattern) <- language.entries do
        assert(pattern.trim.nonEmpty, s"$code: empty translation of '${message.key.source}'")
        val used = placeholders(pattern)
        assert(used.map(_._1).toSet == message.key.placeholders.toSet, s"$code: the placeholders of '$pattern'")
        for (name, words) <- used if words.nonEmpty do assert(words.size == forms, s"$code: {$name} in '$pattern' needs $forms word forms")

  test("every message in the sources of the view is in the catalog"):
    val root    = java.nio.file.Path.of("modules/ui-desktop/src/main/scala/com/anjunar/jmail/ui/desktop")
    val sources = Seq(root, java.nio.file.Path.of("src/main/scala/com/anjunar/jmail/ui/desktop")).find(java.nio.file.Files.isDirectory(_))
    assume(sources.isDefined, "run beside the sources")
    val known = German.entries.map(_._1.key.source).toSet
    val Used  = """i18nc?"([^"]+)"""".r
    val files = java.nio.file.Files.list(sources.get).toArray.map(_.asInstanceOf[java.nio.file.Path]).filter(_.toString.endsWith(".scala"))
    val used  = files.toSeq.flatMap(f => Used.findAllMatchIn(java.nio.file.Files.readString(f)).map(_.group(1)))
    assert(used.size > 200)
    def plain(source: String) = source.replaceAll("""[$]?\{([a-z]+)\}|[$]([a-z]+)""", "#")
    val missing = used.map(plain).distinct.filterNot(known.map(plain)).filterNot(_ == "...")
    assert(missing.isEmpty, missing.mkString(" | "))

  test("the messages of the model have a text"):
    val keys = Seq("state.corrupt", "state.readFailed", "state.secondInstance", "state.saveFailed", "list.failed", "reader.failed",
      "operation.local", "operation.refused", "compose.noSender", "compose.noRecipient", "compose.badAddress", "compose.noHtml",
      "compose.partly", "account.notMoved", "account.secretStays", "compose.keptHere", "compose.filesGone", "compose.noAccount",
      "compose.failed", "send.refused", "send.partly", "send.login")
    val without = keys.filterNot(k => Languages.catalog.entryFor(Texts.forKey(Message(k)).key).exists(_.value.at(German.locale).isDefined))
    assert(without.isEmpty, without)

  test("a count picks the word form of the language"):
    given runtime: I18nRuntime = Languages.createRuntime(Some("de"))
    def refused(count: Int) = Texts.of(Message("operation.refused", Seq("move", count, "Timeout")))
    assert(refused(1) == "Der Server hat das Verschieben abgelehnt (1 Nachricht, Timeout). Die Änderung ist zurückgenommen.")
    assert(refused(2).contains("(2 Nachrichten, Timeout)"))
    runtime.setLocale(Languages.localeFor("en"))
    assert(refused(1).startsWith("The server refused to move 1 message (Timeout)"))
    assert(AccountsDialog.removalText(1).endsWith("1 message in the outbox has not been sent yet. It will be lost."))
    def news(count: Int) = i18n"$count new emails".now
    runtime.setLocale(Languages.localeFor("ru"))
    assert(Seq(1, 3, 5, 21).map(news).map(_.dropWhile(c => c.isDigit || c == ' ')).distinct.size == 3)
    runtime.setLocale(Languages.localeFor("pl"))
    assert(Seq(1, 4, 21).map(news) == Seq("1 nowa wiadomość", "4 nowe wiadomości", "21 nowych wiadomości"))

  test("the setting: the system's language, a chosen one, a region of it, English for an unknown one"):
    val display = Locale.getDefault(Locale.Category.DISPLAY)
    try
      Locale.setDefault(Locale.Category.DISPLAY, Locale.forLanguageTag("ru-RU"))
      assert(Languages.localeFor(GeneralSettings.SystemLocale) == Russian.locale && Languages.localeFor(null) == Russian.locale)
      Locale.setDefault(Locale.Category.DISPLAY, Locale.forLanguageTag("zh-TW"))
      assert(Languages.systemLocale == I18nLocale.En, "traditional characters are another script")
      Locale.setDefault(Locale.Category.DISPLAY, Locale.forLanguageTag("zh-CN"))
      assert(Languages.systemLocale == ChineseSimplified.locale)
    finally Locale.setDefault(Locale.Category.DISPLAY, display)
    assert(Languages.localeFor("DE") == I18nLocale.De && Languages.localeFor("xx") == I18nLocale.En)
    assert(Languages.localeFor("pt-PT") == Portuguese.locale && Languages.localeFor("fr-CA") == French.locale)
    assert(Languages.all.map(_.languageName).distinct.size == 16)

  test("folders, states and errors are said in the language"):
    given runtime: I18nRuntime = Languages.createRuntime(Some("fr"))
    val roles  = FolderRole.values.toSeq.filter(_ != FolderRole.None)
    def shown  = roles.map(Texts.role(_, "?")) :+ MailWindow.stateWord(AccountStatus.Failed(MailError.Timeout("x")))._1
    val french = shown
    runtime.setLocale(I18nLocale.En)
    assert(french.zip(shown).count(_ == _) <= 1 && Texts.role(FolderRole.None, "Vereine") == "Vereine")

  test("the editor and the words around a quote speak every language too"):
    for language <- Languages.all do
      val code = language.locale.code
      assert(QuoteWords.all.exists(_._1 == code), code)
      assert(language == English || EditorLanguage.text(code) != EditorLanguage.text("en"), code)

  test("the native image carries the date and number formats of every language"):
    val included = Option(System.getProperty("jmail.nativeImageLocales"))
    assume(included.isDefined, "set by build.sbt")
    val locales = included.get.split(',').toSet
    assert(Languages.supported.map(l => Locale.forLanguageTag(l.code).getLanguage).filterNot(locales).isEmpty)
