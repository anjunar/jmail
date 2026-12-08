package com.anjunar.scalaee.json

/** D0.4 probe, not part of scala-ee-json: what a Scala Native row of scala-ee-json would need. The JVM row's
  * `NumbersPlatform` relies on the JDK's shortest digits (`Double.toString`, Schubfach); Scala Native's `Double.toString`
  * does not give the shortest form (1e23 comes out as 9.999999999999999e+22), so here the shared reference algorithm.
  */
private[json] object NumbersPlatform:
  def shortest(d: Double): String = Numbers.exactDouble(d)
