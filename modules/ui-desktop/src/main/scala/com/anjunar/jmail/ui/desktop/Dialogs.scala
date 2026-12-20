package com.anjunar.jmail.ui.desktop

import java.util.Locale

import javafx.scene.control.*
import javafx.scene.layout.{ColumnConstraints, GridPane, Priority, VBox}
import javafx.stage.Stage

import com.anjunar.jmail.presentation.AccountForm
import com.anjunar.jmail.state.{Security, ServerSettings}

/** The dialogs of phase 1: a new IMAP account with a password, the password of an account that needs it, the question
  * before a link leaves JMail (11.8). The assistant of 9.3 with autoconfiguration and OAuth replaces the first.
  */
object Dialogs:
  private final case class Choice(security: Security, port: Int, text: String):
    override def toString: String = text

  private val choices = Seq(
    Choice(Security.Implicit, 993, "SSL/TLS (Port 993)"),
    Choice(Security.StartTls, 143, "STARTTLS (Port 143)"),
    Choice(Security.Plain, 143, "Unverschlüsselt (nur zum Testen)"))

  def account(owner: Stage, theme: Theme): Option[AccountForm] =
    val dialog = Dialog[ButtonType]()
    dialog.initOwner(owner)
    dress(dialog, theme)
    dialog.setTitle("Konto hinzufügen")
    dialog.setHeaderText("Ein IMAP-Konto mit Passwort")

    val name     = TextField()
    val address  = TextField()
    val host     = TextField()
    val security = ComboBox[Choice]()
    security.getItems.addAll(choices*)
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
    user.setPromptText("wie die Adresse")

    var lastPort = port.getText
    security.valueProperty().addListener((_, _, choice) =>
      if choice != null && port.getText == lastPort then
        port.setText(choice.port.toString)
        lastPort = port.getText)
    address.textProperty().addListener((_, before, now) =>
      if host.getText.isEmpty || host.getText == guessHost(before) then host.setText(guessHost(now))
      if smtpHost.getText.isEmpty || smtpHost.getText == guessHost(before, "smtp.") then smtpHost.setText(guessHost(now, "smtp.")))

    val grid = form(
      "Name"       -> name,
      "Adresse"    -> address,
      "Server"     -> host,
      "Sicherheit" -> security,
      "Port"       -> port,
      "Benutzer"   -> user,
      "Passwort"   -> password,
      "Postausgang" -> smtpHost,
      "Port (SMTP)" -> smtpPort)
    dialog.getDialogPane.setContent(grid)
    val add = ButtonType("Hinzufügen", ButtonBar.ButtonData.OK_DONE)
    dialog.getDialogPane.getButtonTypes.addAll(add, ButtonType("Abbrechen", ButtonBar.ButtonData.CANCEL_CLOSE))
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
  def outgoing(owner: Stage, theme: Theme, account: String, current: ServerSettings): Option[ServerSettings] =
    val dialog = Dialog[ButtonType]()
    dialog.initOwner(owner)
    dress(dialog, theme)
    dialog.setTitle("Postausgang")
    dialog.setHeaderText(s"Der Server, über den „$account“ sendet")
    val host     = TextField(current.host)
    host.setPromptText("smtp.example.org")
    val security = ComboBox[Choice]()
    val outChoices = Seq(Choice(Security.Implicit, 465, "SSL/TLS (Port 465)"), Choice(Security.StartTls, 587, "STARTTLS (Port 587)"))
    security.getItems.addAll(outChoices*)
    security.getSelectionModel.select(if current.security == Security.StartTls then 1 else 0)
    val port     = TextField(current.port.toString)
    var lastPort = port.getText
    security.valueProperty().addListener((_, _, choice) =>
      if choice != null && port.getText == lastPort then
        port.setText(choice.port.toString)
        lastPort = port.getText)
    dialog.getDialogPane.setContent(form("Server" -> host, "Sicherheit" -> security, "Port" -> port))
    val save = ButtonType("Speichern", ButtonBar.ButtonData.OK_DONE)
    dialog.getDialogPane.getButtonTypes.addAll(save, ButtonType("Abbrechen", ButtonBar.ButtonData.CANCEL_CLOSE))
    val ok = dialog.getDialogPane.lookupButton(save)
    def valid(): Boolean = host.getText.trim.nonEmpty && portOf(port.getText).isDefined
    ok.setDisable(!valid())
    Seq(host.textProperty(), port.textProperty()).foreach(_.addListener((_, _, _) => ok.setDisable(!valid())))
    javafx.application.Platform.runLater(() => host.requestFocus())
    val answer = dialog.showAndWait()
    if answer.isPresent && answer.get == save && valid() then
      Some(ServerSettings(host.getText.trim, portOf(port.getText).get, security.getValue.security))
    else None

  def password(owner: Stage, theme: Theme, account: String, serverText: String): Option[Array[Char]] =
    val dialog = Dialog[ButtonType]()
    dialog.initOwner(owner)
    dress(dialog, theme)
    dialog.setTitle("Anmeldung")
    dialog.setHeaderText(s"Das Konto „$account“ braucht sein Passwort.")
    val field = PasswordField()
    val note  = Label(if serverText.nonEmpty then s"Der Server sagt: $serverText" else "")
    note.getStyleClass.add("server-text")
    note.setWrapText(true)
    note.setMaxWidth(420)
    val box = VBox(8, note, field)
    dialog.getDialogPane.setContent(box)
    val login = ButtonType("Anmelden", ButtonBar.ButtonData.OK_DONE)
    dialog.getDialogPane.getButtonTypes.addAll(login, ButtonType("Abbrechen", ButtonBar.ButtonData.CANCEL_CLOSE))
    val ok = dialog.getDialogPane.lookupButton(login)
    ok.setDisable(true)
    field.textProperty().addListener((_, _, text) => ok.setDisable(text.isEmpty))
    javafx.application.Platform.runLater(() => field.requestFocus())
    val answer = dialog.showAndWait()
    try if answer.isPresent && answer.get == login && field.getText.nonEmpty then Some(field.getText.toCharArray) else None
    finally field.clear()

  /** Only `http` and `https` leave JMail, and only after this question; the address is shown as it is. */
  def confirmLink(owner: Stage, theme: Theme, url: String): Boolean =
    val web    = url.toLowerCase(Locale.ROOT).startsWith("https://") || url.toLowerCase(Locale.ROOT).startsWith("http://")
    val dialog = Alert(if web then Alert.AlertType.CONFIRMATION else Alert.AlertType.INFORMATION)
    dialog.initOwner(owner)
    dress(dialog, theme)
    dialog.setTitle("Link öffnen")
    dialog.setGraphic(null)
    val shown = TextArea(url)
    shown.getStyleClass.add("link-target")
    shown.setEditable(false)
    shown.setWrapText(true)
    shown.setPrefRowCount(3)
    shown.setPrefColumnCount(48)
    dialog.getDialogPane.setContent(VBox(8,
      Label(if web then "Diese Adresse im Browser öffnen?" else "Diese Adresse kann JMail nicht öffnen."), shown))
    dialog.setHeaderText(null)
    if web then
      val open = ButtonType("Im Standardbrowser öffnen", ButtonBar.ButtonData.OK_DONE)
      dialog.getButtonTypes.setAll(open, ButtonType("Abbrechen", ButtonBar.ButtonData.CANCEL_CLOSE))
      val answer = dialog.showAndWait()
      answer.isPresent && answer.get == open
    else
      dialog.getButtonTypes.setAll(ButtonType.OK)
      dialog.showAndWait()
      false

  /** A dialog is a window of its own in the theme of JMail (7.11); it follows a change of the theme while open. */
  private[desktop] def dress(dialog: Dialog[?], theme: Theme): Unit =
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
