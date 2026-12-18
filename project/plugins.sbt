// JMail: the shared core is a projectMatrix for the JVM and Scala Native, the domain also for Scala.js (ARCHITECTURE.md 19.2).
addSbtPlugin("org.scala-js"     % "sbt-scalajs"      % "1.23.0")
addSbtPlugin("org.scala-native" % "sbt-scala-native" % "0.5.13")
// CDI and Reflection of the family (18.1, 18.2): every module with beans enables ScalaEeCdiPlugin, only app modules set
// cdiApplication := true. The plugin brings Reflection's plugin with it.
addSbtPlugin("com.anjunar" % "sbt-scala-ee-cdi" % "1.1.0")
// The same release as reflectionVersion in build.sbt (the libraries of the family resolve its api and runtime).
addSbtPlugin("com.anjunar" % "sbt-scala-ee-reflection" % "1.1.0")
