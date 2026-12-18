package com.anjunar.jmail.ui.desktop

import java.util.concurrent.{CompletableFuture, ExecutionException, TimeUnit}

import javafx.application.Platform

/** Runs the body of a test on JavaFX's thread and waits for it; the toolkit starts with the first call and stays. */
object OnFx:
  private lazy val started: Unit =
    val ready = CompletableFuture[Unit]()
    Platform.startup { () =>
      Platform.setImplicitExit(false)
      ready.complete(())
    }
    ready.get(60, TimeUnit.SECONDS)

  def apply[A](body: => A): A =
    started
    val done = CompletableFuture[A]()
    Platform.runLater { () =>
      try done.complete(body)
      catch case e: Throwable => done.completeExceptionally(e)
    }
    try done.get(60, TimeUnit.SECONDS)
    catch case e: ExecutionException => throw e.getCause
