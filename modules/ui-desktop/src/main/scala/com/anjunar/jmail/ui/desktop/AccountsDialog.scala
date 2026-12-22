package com.anjunar.jmail.ui.desktop

import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.input.{KeyCode, MouseButton}
import javafx.scene.layout.{HBox, Priority, Region, VBox}
import javafx.scene.shape.Circle
import javafx.stage.Stage

import com.anjunar.jmail.presentation.{AccountDetails, AccountForm, AccountsModel, FolderRow, WorkspaceModel}
import com.anjunar.jmail.state.{Security, ServerSettings}
import com.anjunar.jmail.ui.desktop.i18n.RuntimeTexts.now
import com.anjunar.scalaee.property.Subscription
import com.anjunar.scalaee.ui.i18n.{I18nRuntime, i18n}

/** "Manage accounts": the accounts with their state, and what can be done with them: add, edit, remove. */
final class AccountsDialog(owner: Stage, theme: Theme, workspace: WorkspaceModel)(using I18nRuntime):
  import AccountsDialog.*

  private val dialog = Dialog[ButtonType]()
  dialog.initOwner(owner)
  Dialogs.dress(dialog, theme)
  dialog.setTitle(i18n"Manage accounts".now)
  dialog.setHeaderText(i18n"Your email accounts".now)
  dialog.setResizable(true)

  private val model = workspace.accountsModel

  private[desktop] val list = ListView[FolderRow.Account]()
  list.getStyleClass.add("account-list")
  list.setCellFactory(_ => AccountCell())
  list.setPlaceholder(Label(i18n"No account yet".now))
  list.setPrefSize(460, 220)
  VBox.setVgrow(list, Priority.ALWAYS)

  private def button(text: String)(action: => Unit): Button =
    val b = Button(text)
    b.setOnAction(_ => action)
    b
  private[desktop] val add    = button(i18n"Add…".now)(Dialogs.account(window, theme).foreach(addAccount))
  private[desktop] val edit   = button(i18n"Edit…".now)(selected.foreach { a =>
    editAccount(window, theme, model, a.account)
    list.refresh()
  })
  private[desktop] val remove = button(i18n"Remove…".now)(selected.foreach(a => removeAccount(window, theme, model, a.account)))
  private val gap = Region()
  HBox.setHgrow(gap, Priority.ALWAYS)
  private val commands = HBox(8, add, gap, edit, remove)
  private val content  = VBox(10, list, commands)
  if !model.editable then
    val note = Label(i18n"JMail cannot save its settings right now, so accounts can only be viewed.".now)
    note.setWrapText(true)
    note.setMaxWidth(460)
    content.getChildren.add(0, note)
  dialog.getDialogPane.setContent(content)
  dialog.getDialogPane.getButtonTypes.add(ButtonType(i18n"Close".now, ButtonBar.ButtonData.CANCEL_CLOSE))

  list.setOnKeyPressed { e =>
    e.getCode match
      case KeyCode.ENTER  => edit.fire(); e.consume()
      case KeyCode.DELETE => remove.fire(); e.consume()
      case _              => ()
  }
  list.getSelectionModel.selectedItemProperty().addListener((_, _, _) => enable())
  private val follow: Subscription = workspace.folders.rows.onChange(_ => show())
  show()
  javafx.application.Platform.runLater(() => list.requestFocus())

  def pane: DialogPane = dialog.getDialogPane

  def showAndWait(): Unit =
    try { val _ = dialog.showAndWait() }
    finally close()

  def close(): Unit = follow.close()

  private def window: Stage = pane.getScene.getWindow match
    case s: Stage => s
    case _        => owner

  private def selected: Option[FolderRow.Account] = Option(list.getSelectionModel.getSelectedItem)

  private def addAccount(form: AccountForm): Unit =
    val id = workspace.addAccount(form)
    select(id)

  private def select(id: String): Unit =
    list.getItems.toArray.indexWhere { case a: FolderRow.Account => a.account == id; case _ => false } match
      case -1 => if !list.getItems.isEmpty then list.getSelectionModel.select(0)
      case i  => list.getSelectionModel.select(i)

  /** The rows anew: the chosen account stays chosen; if it is gone, the first is. */
  private def show(): Unit =
    val chosen = selected.map(_.account)
    val rows   = workspace.folders.rows.snapshot.collect { case a: FolderRow.Account => a }
    if rows != list.getItems.toArray.toSeq then
      list.getItems.setAll(rows*)
      select(chosen.getOrElse(""))
    enable()

  private def enable(): Unit =
    add.setDisable(!model.editable)
    Seq(edit, remove).foreach(_.setDisable(!model.editable || selected.isEmpty))

  private final class AccountCell extends ListCell[FolderRow.Account]:
    ListRows.fit(this)
    setText(null)
    setOnMouseClicked(e => if !isEmpty && e.getButton == MouseButton.PRIMARY && e.getClickCount == 2 then edit.fire())

    override def updateItem(row: FolderRow.Account, empty: Boolean): Unit =
      super.updateItem(row, empty)
      setText(null)
      if empty || row == null then setGraphic(null)
      else
        val mark = Circle(4)
        mark.getStyleClass.addAll("account-mark", s"account-${getIndex % 6 + 1}")
        val name = Label(row.name)
        name.getStyleClass.add("account-name")
        val address = Label(model.get(row.account).fold("")(_.address))
        address.getStyleClass.add("account-address")
        val space = Region()
        HBox.setHgrow(space, Priority.ALWAYS)
        val (word, tone) = MailWindow.stateWord(row.status)
        val dot = Circle(4)
        dot.getStyleClass.addAll("state-dot", tone)
        val state = HBox(6, dot, Label(word))
        state.setAlignment(Pos.CENTER_RIGHT)
        val box = HBox(10, mark, VBox(2, name, address), space, state)
        box.setAlignment(Pos.CENTER_LEFT)
        setGraphic(box)

object AccountsDialog:
  def editAccount(owner: Stage, theme: Theme, model: AccountsModel, id: String)(using I18nRuntime): Unit =
    model.get(id).foreach { current =>
      AccountEditor(owner, theme, current).showAndWait().foreach((changed, password) => model.update(changed, password))
    }

  /** Asks first; the question names the messages that wait to be sent, for they go with the account. `modal` runs the
    * question.
    */
  def removeAccount(owner: Stage, theme: Theme, model: AccountsModel, id: String, modal: (=> Boolean) => Boolean = d => d)(using I18nRuntime): Unit =
    model.get(id).foreach { account =>
      model.unsent(id)(waiting => if modal(confirmRemove(owner, theme, account.name, waiting)) then model.remove(id))
    }

  def removalText(waiting: Long)(using I18nRuntime): String =
    val base = i18n"JMail deletes the account, its password and the stored messages on this computer. Everything on the server stays as it is.".now
    waiting match
      case 0     => base
      case count => base + "\n\n" + i18n"$count messages in the outbox have not been sent yet. They will be lost.".now

  private def confirmRemove(owner: Stage, theme: Theme, name: String, waiting: Long)(using I18nRuntime): Boolean =
    val dialog = Dialog[ButtonType]()
    dialog.initOwner(owner)
    Dialogs.dress(dialog, theme)
    dialog.setTitle(i18n"Remove account".now)
    dialog.setHeaderText(i18n"Remove “$name”?".now)
    val text = Label(removalText(waiting))
    text.setWrapText(true)
    text.setPrefWidth(420)
    text.setMinHeight(Region.USE_PREF_SIZE)
    dialog.getDialogPane.setContent(text)
    val yes = ButtonType(i18n"Remove".now, ButtonBar.ButtonData.OK_DONE)
    val no  = ButtonType(i18n"Cancel".now, ButtonBar.ButtonData.CANCEL_CLOSE)
    dialog.getDialogPane.getButtonTypes.addAll(yes, no)
    // Enter keeps the account: removing takes a choice.
    def button(t: ButtonType) = dialog.getDialogPane.lookupButton(t).asInstanceOf[Button]
    button(yes).setDefaultButton(false)
    button(no).setDefaultButton(true)
    val answer = dialog.showAndWait()
    answer.isPresent && answer.get == yes

/** The form of an existing account: names, signature, login and both servers. An empty password keeps the stored one. */
final class AccountEditor(owner: Stage, theme: Theme, current: AccountDetails)(using I18nRuntime):
  import AccountEditor.*

  private val dialog = Dialog[ButtonType]()
  dialog.initOwner(owner)
  Dialogs.dress(dialog, theme)
  dialog.setTitle(i18n"Edit account".now)
  dialog.setHeaderText(current.name)

  private[desktop] val name      = TextField(current.name)
  private[desktop] val sender    = TextField(current.sender)
  private[desktop] val address   = TextField(current.address)
  private[desktop] val signature = TextArea(current.signature)
  signature.setPrefRowCount(3)
  signature.setPrefColumnCount(24)
  private[desktop] val user      = TextField(current.user)
  private[desktop] val password  = PasswordField()
  password.setPromptText(i18n"unchanged".now)
  private[desktop] val incoming  = ServerFields(current.incoming, 993, 143)
  private[desktop] val outgoing  = ServerFields(current.outgoing, 465, 587)

  dialog.getDialogPane.setContent(Dialogs.form(
    i18n"Account name".now -> name,
    i18n"Your name".now -> sender,
    i18n"Address".now -> address,
    i18n"Signature".now -> signature,
    i18n"User name".now -> user,
    i18n"Password".now -> password,
    i18n"Incoming server".now -> incoming.host,
    i18n"Security".now -> incoming.security,
    i18n"Port".now -> incoming.port,
    i18n"Outgoing server".now -> outgoing.host,
    i18n"Security".now -> outgoing.security,
    i18n"Port".now -> outgoing.port))

  private val save = ButtonType(i18n"Save".now, ButtonBar.ButtonData.OK_DONE)
  dialog.getDialogPane.getButtonTypes.addAll(save, ButtonType(i18n"Cancel".now, ButtonBar.ButtonData.CANCEL_CLOSE))
  private[desktop] val ok = dialog.getDialogPane.lookupButton(save)
  Seq(address, user, incoming.host, incoming.port, outgoing.host, outgoing.port)
    .foreach(_.textProperty().addListener((_, _, _) => ok.setDisable(result.isEmpty)))
  ok.setDisable(result.isEmpty)
  javafx.application.Platform.runLater(() => name.requestFocus())

  def pane: DialogPane = dialog.getDialogPane

  /** What the form says now; None while something is missing. */
  def result: Option[AccountDetails] =
    for
      in  <- incoming.value
      out <- outgoing.value
      if address.getText.trim.contains('@') && user.getText.trim.nonEmpty
    yield current.copy(name = name.getText.trim, sender = sender.getText.trim, address = address.getText.trim,
      signature = signature.getText, user = user.getText.trim, incoming = in, outgoing = out)

  def showAndWait(): Option[(AccountDetails, Option[Array[Char]])] =
    try
      val answer = dialog.showAndWait()
      if answer.isPresent && answer.get == save then
        result.map(_ -> Option.when(password.getText.nonEmpty)(password.getText.toCharArray))
      else None
    finally password.clear()

object AccountEditor:
  private final case class Choice(security: Security, port: Int, text: String):
    override def toString: String = text

  /** Host, security and port of a server; the port follows the security unless it was typed. A host is needed, unless
    * the account had none: accounts from before JMail could send have no outgoing server.
    */
  final class ServerFields(current: ServerSettings, implicitPort: Int, startTlsPort: Int)(using I18nRuntime):
    val host     = TextField(current.host)
    val port     = TextField(current.port.toString)
    private val box = ComboBox[Choice]()
    def security: Control = box
    box.getItems.addAll(
      Choice(Security.Implicit, implicitPort, Dialogs.securityText(Security.Implicit, implicitPort)),
      Choice(Security.StartTls, startTlsPort, Dialogs.securityText(Security.StartTls, startTlsPort)))
    // Without encryption only where it is so already: nobody should come to it by accident.
    if current.security == Security.Plain then
      box.getItems.add(Choice(Security.Plain, startTlsPort, Dialogs.securityText(Security.Plain, startTlsPort)))
    box.getItems.forEach(c => if c.security == current.security then box.getSelectionModel.select(c))
    box.valueProperty().addListener((_, before, now) =>
      if before != null && now != null && port.getText.trim == before.port.toString then port.setText(now.port.toString))

    def choose(security: Security): Unit =
      box.getItems.forEach(c => if c.security == security then box.getSelectionModel.select(c))

    def value: Option[ServerSettings] =
      Dialogs.portOf(port.getText).filter(_ => host.getText.trim.nonEmpty || current.host.isEmpty)
        .map(p => ServerSettings(host.getText.trim, p, box.getValue.security))
