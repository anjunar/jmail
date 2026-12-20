package com.anjunar.jmail.presentation

/** The words JMail writes around a quoted or forwarded message (11.9), part of the mail and not of the window: `wrote`
  * stands right after the name of who wrote, `forwarded` is the line above a forwarded message, the others name its
  * fields.
  */
final case class QuoteWords(wrote: String, forwarded: String, subject: String, from: String, to: String, cc: String)

object QuoteWords:
  private def words(wrote: String, forwarded: String, subject: String, from: String, to: String, cc: String): QuoteWords =
    QuoteWords(wrote, s"-------- $forwarded --------", subject, from, to, cc)

  val English: QuoteWords = words(" wrote:", "Forwarded message", "Subject", "From", "To", "Cc")

  /** By language tag, in the order of the view's languages. */
  val all: Seq[(String, QuoteWords)] = Seq(
    "en"    -> English,
    "de"    -> words(" schrieb:", "Weitergeleitete Nachricht", "Betreff", "Von", "An", "Kopie"),
    "es"    -> words(" escribió:", "Mensaje reenviado", "Asunto", "De", "Para", "CC"),
    "fr"    -> words(" a écrit :", "Message transféré", "Objet", "De", "À", "Cc"),
    "it"    -> words(" ha scritto:", "Messaggio inoltrato", "Oggetto", "Da", "A", "Cc"),
    "nl"    -> words(" schreef:", "Doorgestuurd bericht", "Onderwerp", "Van", "Aan", "Cc"),
    "pl"    -> words(" pisze:", "Przekazana wiadomość", "Temat", "Od", "Do", "DW"),
    "pt-BR" -> words(" escreveu:", "Mensagem encaminhada", "Assunto", "De", "Para", "Cc"),
    "sv"    -> words(" skrev:", "Vidarebefordrat meddelande", "Ämne", "Från", "Till", "Kopia"),
    "tr"    -> words(" yazdı:", "İletilen ileti", "Konu", "Kimden", "Kime", "Bilgi"),
    "cs"    -> words(" píše:", "Přeposlaná zpráva", "Předmět", "Od", "Komu", "Kopie"),
    "ru"    -> words(" пишет:", "Пересылаемое сообщение", "Тема", "От", "Кому", "Копия"),
    "uk"    -> words(" пише:", "Переслане повідомлення", "Тема", "Від", "Кому", "Копія"),
    "ja"    -> words(" さんのメッセージ:", "転送メッセージ", "件名", "差出人", "宛先", "Cc"),
    "ko"    -> words(" 님이 작성:", "전달된 메시지", "제목", "보낸 사람", "받는 사람", "참조"),
    "zh-CN" -> words(" 写道:", "转发的邮件", "主题", "发件人", "收件人", "抄送"))

  /** The words for a language of the view; English for another. */
  def of(tag: String): QuoteWords = all.find(_._1.equalsIgnoreCase(tag)).fold(English)(_._2)
