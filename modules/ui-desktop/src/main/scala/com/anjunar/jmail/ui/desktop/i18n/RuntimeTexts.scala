package com.anjunar.jmail.ui.desktop.i18n

import com.anjunar.scalaee.ui.i18n.{I18nRuntime, RuntimeMessage}

/** Messages in the language of the window: plain JavaFX resolves them in the runtime the window holds as a given. */
object RuntimeTexts:
  extension (message: RuntimeMessage)(using runtime: I18nRuntime)
    def now: String = runtime.resolveNow(message)
