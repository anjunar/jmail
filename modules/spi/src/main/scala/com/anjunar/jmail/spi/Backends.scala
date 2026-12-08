package com.anjunar.jmail.spi

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.cdi.inject.Qualifier
import com.anjunar.scalaee.reflection.annotation.{notInherited, reflect}

// Choosing a backend per platform (ARCHITECTURE.md 13.3), as in JCommander: candidates carry a qualifier that hides them
// from ordinary injection points; a producer in the core reads their metadata without creating them, orders them and
// asks the first that answers `probe()`.

/** The system a [[Backend]] is made for. */
@reflect
enum Os:
  case Any, Windows, Linux, MacOs, Android, Ios

  def matches(host: Os): Boolean = this == Os.Any || this == host

/** Marks a platform backend as a candidate: invisible to `@Default` injection, which the core's producer serves. */
@Qualifier
@reflect
@notInherited
final class Candidate extends StaticAnnotation

/** Metadata of a candidate, read at selection without creating the bean. */
@reflect
@notInherited
final class Backend(val id: String, val os: Os, val priority: Int, val native: Boolean = false) extends StaticAnnotation

enum Availability:
  case Available
  case Unavailable(reason: String)

  def isAvailable: Boolean = this == Available

/** What every candidate of a port answers before it is chosen: library loaded, ABI version right, service reachable. */
@reflect
trait PlatformBackend:
  def probe(): Availability = Availability.Available
