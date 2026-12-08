// JMail: the shared core is a projectMatrix for the JVM and Scala Native, the domain also for Scala.js (ARCHITECTURE.md 19.2).
addSbtPlugin("org.scala-js"     % "sbt-scalajs"      % "1.23.0")
addSbtPlugin("org.scala-native" % "sbt-scala-native" % "0.5.13")
// CDI and Reflection of the family (18.1, 18.2): every module with beans enables ScalaEeCdiPlugin, only app modules set
// cdiApplication := true. The plugin brings Reflection's plugin (1.0.0) with it.
addSbtPlugin("com.anjunar" % "sbt-scala-ee-cdi" % "1.0.0-SNAPSHOT")
// The family moved to Reflection 1.0.1 (2026-12-08): its snapshot until Reflection's release, the same as reflectionVersion
// in build.sbt (the libraries of the family resolve its api and runtime).
addSbtPlugin("com.anjunar" % "sbt-scala-ee-reflection" % "1.0.1-SNAPSHOT")
