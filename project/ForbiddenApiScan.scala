import java.io.File
import java.nio.file.Files

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import sbt.IO
import sbt.util.Logger

// After Scala EE JSON Mapper's project/ForbiddenApiScan.scala (itself after Scala EE Property, Prop. 22.4); changed: the
// list, which is that of JMail's ARCHITECTURE.md 5.3, and the report.

/** The forbidden-API scan of ARCHITECTURE.md 5.3 over the class files of a module of the shared core (JVM row). What a
  * module of the core may not use, because one of its three runtimes (HotSpot or the Native Image, ART, Scala Native)
  * lacks it or because it belongs to a platform port. The Scala Native link catches missing symbols; this scan also
  * catches what links but is still wrong there (regular expressions, lazy val, foreign libraries).
  */
object ForbiddenApiScan {

  /** Forbidden classes or packages (internal names; a trailing '/' denotes a package prefix), with the way out. */
  private val forbiddenClasses: Seq[(String, String)] = Seq(
    "java/net/"                   -> "sockets and HTTP: port TransportConnector",
    "javax/net/"                  -> "TLS: port TransportConnector",
    "java/lang/Thread$Builder"    -> "virtual threads: port Tasks",
    "java/lang/foreign/"          -> "FFM: platform module",
    "java/security/"              -> "port Crypto",
    "javax/crypto/"               -> "port Crypto",
    "java/time/"                  -> "own time value type; formatting in the view module",
    "java/text/"                  -> "formatting belongs to the view module",
    "java/util/regex/"            -> "regular expressions: hand-written parsers with fixed limits",
    "scala/util/matching/"        -> "regular expressions: hand-written parsers with fixed limits",
    "java/io/File"                -> "files: port AppFiles",
    "java/io/FileInputStream"     -> "files: port AppFiles",
    "java/io/FileOutputStream"    -> "files: port AppFiles",
    "java/io/RandomAccessFile"    -> "files: port AppFiles",
    "java/nio/file/"              -> "files: port AppFiles",
    "scala/runtime/LazyVals"      -> "lazy val (family rule)",
    "java/lang/reflect/"          -> "runtime reflection: the family's reflection, CDI",
    "scala/reflect/Selectable"    -> "structural selection uses java.lang.reflect",
    "scala/Enumeration"           -> "scala.Enumeration uses java.lang.reflect"
  )

  /** Forbidden members of otherwise allowed classes. */
  private val forbiddenMembers: Seq[(String, Set[String], String)] = Seq(
    ("java/lang/Thread", Set("ofVirtual", "startVirtualThread"), "virtual threads: port Tasks"),
    ("java/util/concurrent/Executors", Set("newVirtualThreadPerTaskExecutor", "newThreadPerTaskExecutor"), "virtual threads: port Tasks"),
    ("java/nio/charset/Charset", Set("forName", "isSupported", "availableCharsets"), "character sets beyond the standard ones: port Charsets"),
    ("java/lang/String", Set("split", "replaceAll", "replaceFirst", "matches"), "regular expressions: hand-written parsers with fixed limits"),
    ("scala/collection/StringOps$", Set("r", "split"), "regular expressions: hand-written parsers with fixed limits"),
    ("java/lang/Class", Set("forName", "getMethods", "getMethod", "getDeclaredMethods", "getDeclaredMethod", "getFields",
      "getField", "getDeclaredFields", "getDeclaredField", "getConstructors", "getConstructor", "getDeclaredConstructors",
      "getDeclaredConstructor", "newInstance"), "runtime reflection: the family's reflection, CDI")
  )

  /** Everything outside these is a foreign library: only platform modules and tests may have one (5.3). */
  private val ownWorld = Seq("java/", "javax/", "scala/", "com/anjunar/")

  private final case class Finding(cls: String, reference: String, reason: String)

  /** Scans `classDirectory`. As a self-test (`selfTest`), the directory is one that must contain violations (a spike,
    * which reads files and prints): the scan fails if it finds none, so that a scanner that checks nothing is noticed.
    * As a survey (`survey`, D0.4: the family's modules) it only reports.
    */
  def run(classDirectory: File, reportFile: File, log: Logger, subject: String, selfTest: Boolean = false,
          survey: Boolean = false): Int = {
    val files =
      if (!classDirectory.isDirectory) Nil
      else {
        val stream = Files.walk(classDirectory.toPath)
        try stream.iterator().asScala.filter(_.toString.endsWith(".class")).map(_.toFile).toList.sortBy(_.getPath)
        finally stream.close()
      }
    if (files.isEmpty) sys.error(s"forbiddenApiCheck: no class files in $classDirectory")
    val findings   = mutable.ArrayBuffer.empty[Finding]
    var refCount   = 0
    val referenced = mutable.TreeSet.empty[String]
    for (f <- files) {
      val read = ClassFileScan.read(Files.readAllBytes(f.toPath))
      val name = read.className()
      val refs = read.references().asScala.toSeq.distinct
      refCount += refs.size
      for (r <- refs) {
        val owner = elementClass(r.takeWhile(_ != '.'))
        if (owner.contains('/') && !owner.startsWith("com/anjunar/jmail/")) referenced += owner.take(owner.lastIndexOf('/'))
        for (reason <- check(r)) findings += Finding(name, r, reason)
      }
    }
    val text = new StringBuilder
    text.append(
      if (selfTest) s"Forbidden-API scanner self-test: $subject, which must contain violations\n"
      else s"Forbidden-API scan (ARCHITECTURE.md 5.3) of $subject\n"
    )
    text.append(s"directory: ${classDirectory.getPath}; ${files.size} class files, $refCount references checked\n")
    text.append(s"packages referenced outside com/anjunar/jmail: ${referenced.mkString(", ")}\n")
    findings.distinct.foreach(f => text.append(s"VIOLATION: ${f.cls} -> ${f.reference}: ${f.reason}\n"))
    val pass = if (selfTest) findings.nonEmpty else findings.isEmpty
    text.append(s"result: ${if (pass) "PASS" else "FAIL"} (${findings.distinct.size} violations${if (selfTest) "; at least one expected" else ""})\n")
    IO.write(reportFile, text.toString)
    if (survey) log.info(s"$subject: ${findings.distinct.size} findings, see $reportFile")
    else text.toString.linesIterator.foreach(l => if (l.startsWith("VIOLATION") && !selfTest) log.error(l) else log.info(l))
    if (!pass && !survey) sys.error(s"forbiddenApiCheck failed for $subject: ${findings.distinct.size} violations; see $reportFile")
    findings.distinct.size
  }

  /** The element class of an array class constant; other names unchanged. */
  private def elementClass(name: String): String = {
    val e = name.dropWhile(_ == '[')
    if (e.length < name.length && e.startsWith("L") && e.endsWith(";")) e.substring(1, e.length - 1) else if (e.length < name.length) "" else name
  }

  private def check(reference: String): Seq[String] = {
    val owner  = elementClass(reference.takeWhile(_ != '.'))
    val member = if (reference.contains('.')) reference.drop(reference.indexOf('.') + 1) else ""
    val byClass = forbiddenClasses.collect {
      case (p, reason) if (p.endsWith("/") && owner.startsWith(p)) || owner == p || owner.startsWith(p + "$") => reason
    }
    val byMember = forbiddenMembers.collect {
      case (o, names, reason) if o == owner && names.contains(member) => reason
    }
    val foreign =
      if (owner.contains('/') && !ownWorld.exists(owner.startsWith)) Seq("a foreign library: only platform modules and tests") else Nil
    byClass ++ byMember ++ foreign
  }
}
