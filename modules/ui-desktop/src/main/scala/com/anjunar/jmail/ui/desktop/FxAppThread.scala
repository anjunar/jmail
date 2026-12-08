package com.anjunar.jmail.ui.desktop

import javafx.application.Platform

import com.anjunar.jmail.spi.AppThread
import com.anjunar.scalaee.cdi.context.ApplicationScoped

/** The app thread of the desktop (18.3): the JavaFX application thread. */
@ApplicationScoped
class FxAppThread extends AppThread:
  def isAppThread: Boolean            = Platform.isFxApplicationThread
  def execute(task: () => Unit): Unit = Platform.runLater(() => task())
