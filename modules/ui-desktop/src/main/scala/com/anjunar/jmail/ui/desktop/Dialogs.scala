package com.anjunar.jmail.ui.desktop

import java.util.Locale

import javafx.scene.control.*
import javafx.scene.layout.{ColumnConstraints, GridPane, Priority, VBox}
import javafx.stage.Stage

import com.anjunar.jmail.presentation.AccountForm
import com.anjunar.jmail.state.{Security, ServerSettings}
import com.anjunar.jmail.ui.desktop.i18n.RuntimeTexts.now
import com.anjunar.scalaee.ui.i18n.{I18nRuntime, i18n}

/** The dialogs of phase 1: a new IMAP account with a password, the password of an account that needs it, the question
  * before a link leaves JMail (11.8). The assistant of 9.3 with autoconfiguration and OAuth replaces the first.
  */
object Dialogs:
  private final case class Choice(security: Security, port: Int, text: String):
    override def toString: String = text

  /** A kind of encryption with the port that goes with it, as the choices of a server show it. */
  private[desktop] def securityText(security: Security, port: Int)(using I18nRuntime): String = security match
    case Security.Implicit => i18n"SSL/TLS (port $port)".now
    case Security.StartTls => i18n"STARTTLS (port $port)".now
    case Security.Plain    => i18n"Unencrypted (for testing only)".now

  private def choice(security: Security, port: Int)(using I18nRuntime): Choice = Choice(security, port, securityText(security, port))

  def account(owner: Stage, theme: Theme)(using I18nRuntime): Option[AccountForm] =
    val dialog = Dialog[ButtonType]()
    dialog.initOwner(owner)
    dress(dialog, theme)
    dialog.setTitle(i18n"Add account".now)
    dialog.setHeaderText(i18n"An IMAP account with a password".now)

    val name     = TextField()
    val address  = TextField()
    val host     = TextField()
    val security = ComboBox[Choice]()
    security.getItems.addAll(choice(Security.Implicit, 993), choice(Security.StartTls, 143), choice(Security.Plain, 143))
    security.getSelectionModel.select(0)
    val port     = TextField("993")
    val user     = TextField()
    val password = PasswordField()
    val smtpHost = TextField()
    val smtpPort = TextField("465")
    smtpHost.setPromptText("smtp.example.org")
    smtpPort.setTooltip(Tooltip("465: SSL/TLS, 587: STARTTLS"))
    address.setPromptText("name@example.org")
    host.setPromptText("imap.example.org")
    user.setPromptText(i18n"same as the address".now)

    var lastPort = port.getText
    security.valueProperty().addListener((_, _, choice) =>
      if choice != null && port.getText == lastPort then
        port.setText(choice.port.toString)
        lastPort = port.getText)
    address.textProperty().addListener((_, before, now) =>
      if host.getText.isEmpty || host.getText == guessHost(before) then host.setText(guessHost(now))
      if smtpHost.getText.isEmpty || smtpHost.getText == guessHost(before, "smtp.") then smtpHost.setText(guessHost(now, "smtp.")))

    val grid = form(
      i18n"Name".now -> name,
      i18n"Address".now -> address,
      i18n"Server".now -> host,
      i18n"Security".now -> security,
      i18n"Port".now -> port,
      i18n"User name".now -> user,
      i18n"Password".now -> password,
      i18n"Outgoing server".now -> smtpHost,
      i18n"Port (SMTP)".now -> smtpPort)
    dialog.getDialogPane.setContent(grid)
    val add = ButtonType(i18n"Add".now, ButtonBar.ButtonData.OK_DONE)
    dialog.getDialogPane.getButtonTypes.addAll(add, ButtonType(i18n"Cancel".now, ButtonBar.ButtonData.CANCEL_CLOSE))
    val ok = dialog.getDialogPane.lookupButton(add)
    def valid(): Boolean =
      address.getText.trim.contains('@') && host.getText.trim.nonEmpty && portOf(port.getText).isDefined &&
        password.getText.nonEmpty && smtpHost.getText.trim.nonEmpty && portOf(smtpPort.getText).isDefined
    ok.setDisable(true)
    Seq(address.textProperty(), host.textProperty(), port.textProperty(), password.textProperty(), smtpHost.textProperty(),
      smtpPort.textProperty())
      .foreach(_.addListener((_, _, _) => ok.setDisable(!valid())))
    javafx.application.Platform.runLater(() => address.requestFocus())

    val answer = dialog.showAndWait()
    try
      if answer.isPresent && answer.get == add && valid() then
        Some(AccountForm(
          name.getText.trim,
          address.getText.trim,
          host.getText.trim,
          portOf(port.getText).get,
          security.getValue.security,
          if user.getText.trim.nonEmpty then user.getText.trim else address.getText.trim,
          password.getText.toCharArray,
          Some(ServerSettings(smtpHost.getText.trim, portOf(smtpPort.getText).get,
            if portOf(smtpPort.getText).contains(465) then Security.Implicit else Security.StartTls))))
      else None
    finally password.clear()

  /** The outgoing server of an account (8.5): host, port and the security that goes with the port. */
  def outgoing(owner: Stage, theme: Theme, account: String, current: ServerSettings)(using I18nRuntime): Option[ServerSettings] =
    val dialog = Dialog[ButtonType]()
    dialog.initOwner(owner)
    dress(dialog, theme)
    dialog.setTitle(i18n"Outgoing server".now)
    dialog.setHeaderText(i18n"The server that “$account” sends through".now)
    val host     = TextField(current.host)
    host.setPromptText("smtp.example.org")
    val security = ComboBox[Choice]()
    val outChoices = Seq(choice(Security.Implicit, 465), choice(Security.StartTls, 587))
    security.getItems.addAll(outChoices*)
    security.getSelectionModel.select(if current.security == Security.StartTls then 1 else 0)
    val port     = TextField(current.port.toString)
    var lastPort = port.getText
    security.valueProperty().addListener((_, _, choice) =>
      if choice != null && port.getText == lastPort then
        port.setText(choice.port.toString)
        lastPort = port.getText)
    dialog.getDialogPane.setContent(form(i18n"Server".now -> host, i18n"Security".now -> security, i18n"Port".now -> port))
    val save = ButtonType(i18n"Save".now, ButtonBar.ButtonData.OK_DONE)
    dialog.getDialogPane.getButtonTypes.addAll(save, ButtonType(i18n"Cancel".now, ButtonBar.ButtonData.CANCEL_CLOSE))
    val ok = dialog.getDialogPane.lookupButton(save)
    def valid(): Boolean = host.getText.trim.nonEmpty && portOf(port.getText).isDefined
    ok.setDisable(!valid())
    Seq(host.textProperty(), port.textProperty()).foreach(_.addListener((_, _, _) => ok.setDisable(!valid())))
    javafx.application.Platform.runLater(() => host.requestFocus())
    val answer = dialog.showAndWait()
    if answer.isPresent && answer.get == save && valid() then
      Some(ServerSettings(host.getText.trim, portOf(port.getText).get, security.getValue.security))
    else None

  def password(owner: Stage, theme: Theme, account: String, serverText: String)(using I18nRuntime): Option[Array[Char]] =
    val dialog = Dialog[ButtonType]()
    dialog.initOwner(owner)
    dress(dialog, theme)
    dialog.setTitle(i18n"Login".now)
    dialog.setHeaderText(i18n"The account “$account” needs its password.".now)
    val field = PasswordField()
    val note  = Label(Option(serverText).filter(_.nonEmpty).fold("")(text => i18n"The server says: $text".now))
    note.getStyleClass.add("server-text")
    note.setWrapText(true)
    note.setMaxWidth(420)
    val box = VBox(8, note, field)
    dialog.getDialogPane.setContent(box)
    val login = ButtonType(i18n"Log in".now, ButtonBar.ButtonData.OK_DONE)
    dialog.getDialogPane.getButtonTypes.addAll(login, ButtonType(i18n"Cancel".now, ButtonBar.ButtonData.CANCEL_CLOSE))
    val ok = dialog.getDialogPane.lookupButton(login)
    ok.setDisable(true)
    field.textProperty().addListener((_, _, text) => ok.setDisable(text.isEmpty))
    javafx.application.Platform.runLater(() => field.requestFocus())
    val answer = dialog.showAndWait()
    try if answer.isPresent && answer.get == login && field.getText.nonEmpty then Some(field.getText.toCharArray) else None
    finally field.clear()

  /** Only `http` and `https` leave JMail, and only after this question; the address is shown as it is. */
  def confirmLink(owner: Stage, theme: Theme, url: String)(using I18nRuntime): Boolean =
    val web    = url.toLowerCase(Locale.ROOT).startsWith("https://") || url.toLowerCase(Locale.ROOT).startsWith("http://")
    val dialog = Alert(if web then Alert.AlertType.CONFIRMATION else Alert.AlertType.INFORMATION)
    dialog.initOwner(owner)
    dress(dialog, theme)
    dialog.setTitle(i18n"Open link".now)
    dialog.setGraphic(null)
    val shown = TextArea(url)
    shown.getStyleClass.add("link-target")
    shown.setEditable(false)
    shown.setWrapText(true)
    shown.setPrefRowCount(3)
    shown.setPrefColumnCount(48)
    dialog.getDialogPane.setContent(VBox(8,
      Label(if web then i18n"Open this address in the browser?".now else i18n"JMail cannot open this address.".now), shown))
    dialog.setHeaderText(null)
    if web then
      val open = ButtonType(i18n"Open in default browser".now, ButtonBar.ButtonData.OK_DONE)
      dialog.getButtonTypes.setAll(open, ButtonType(i18n"Cancel".now, ButtonBar.ButtonData.CANCEL_CLOSE))
      val answer = dialog.showAndWait()
      answer.isPresent && answer.get == open
    else
      dialog.getButtonTypes.setAll(ButtonType.OK)
      dialog.showAndWait()
      false

  /** A dialog is a window of its own in the frame and the theme of JMail (7.11); it follows a change of the theme while
    * open. Before it is shown.
    */
  private[desktop] def dress(dialog: Dialog[?], theme: Theme): Unit =
    WindowFrame.install(dialog)
    val pane = dialog.getDialogPane
    def onScene(scene: javafx.scene.Scene): Unit =
      if scene != null then
        theme.dress(scene)
        dialog.setOnHidden(_ => theme.forget(scene))
    onScene(pane.getScene)
    pane.sceneProperty().addListener((_, _, scene) => onScene(scene))

  private[desktop] def form(rows: (String, Control)*): GridPane =
    val grid = GridPane()
    grid.setHgap(10)
    grid.setVgap(8)
    val wide = ColumnConstraints()
    wide.setHgrow(Priority.ALWAYS)
    wide.setMinWidth(280)
    grid.getColumnConstraints.addAll(ColumnConstraints(), wide)
    rows.zipWithIndex.foreach { case ((label, control), i) =>
      control.setMaxWidth(Double.MaxValue)
      val text = Label(label)
      text.getStyleClass.add("form-label")
      grid.add(text, 0, i)
      grid.add(control, 1, i)
    }
    grid

  private[desktop] def portOf(text: String): Option[Int] =
    text.trim.toIntOption.filter(p => p > 0 && p < 65536)

  private def guessHost(address: String, prefix: String = "imap."): String =
    val at = address.trim.lastIndexOf('@')
    if at < 0 || at == address.trim.length - 1 then "" else prefix + address.trim.substring(at + 1)
