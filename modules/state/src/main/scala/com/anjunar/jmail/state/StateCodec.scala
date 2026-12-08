package com.anjunar.jmail.state

import com.anjunar.scalaee.cdi.context.ApplicationScoped
import com.anjunar.scalaee.cdi.inject.Instance
import com.anjunar.scalaee.json.Json
import com.anjunar.scalaee.json.mapper.{JsonMapper, PreparedChange, Problem}
import com.anjunar.scalaee.json.mapper.spi.{AccessControl, JsonCodec}
import com.anjunar.scalaee.reflection.annotation.reflect

/** `config.json` written and merged in place (18.5). */
@reflect
trait StateCodec:
  def write(state: AppState): String
  def merge(json: String, into: AppState): Unit

/** A change of the JSON tree from one version of `config.json` to the next, run before the merge (18.5). */
@reflect
trait StateMigration:
  def fromVersion: Int
  def migrate(tree: Json.Obj): Json.Obj

/** [[StateCodec]] on `scala-ee-json-mapper`, as JCommander has it (its §9.3):
  *   - `write` writes every bound member, in declaration order, indented by two.
  *   - `merge` migrates the tree to [[AppState.CurrentVersion]], then merges it into the existing objects in the
  *     mapper's two phases, so bindings and listeners survive.
  *   - Polymorphism through `"kind"` and `@JsonTypeName`, found through Reflection.
  *   - A file of a newer version or one edited by hand loads as far as it can: unknown fields are ignored, and a value
  *     the mapper refuses is dropped with the smallest object around it, which keeps its default. Only a file that is
  *     no JSON object fails as a whole.
  */
@ApplicationScoped
class JsonStateCodec(migrationsInstance: Instance[StateMigration]) extends StateCodec:

  private var givenMigrations: Seq[StateMigration] | Null = null

  /** Without CDI (tests, tools): with these migrations. */
  def this(migrations: Seq[StateMigration]) =
    this(null.asInstanceOf[Instance[StateMigration]])
    givenMigrations = migrations

  /** Without CDI and without migrations. */
  def this() = this(Seq.empty[StateMigration])

  private val mapper: JsonMapper =
    JsonMapper.builder
      .access(AccessControl.permitAll)
      .typeKey(JsonStateCodec.TypeKey)
      .typeKeyEverywhere(true)
      .codec[Security](JsonStateCodec.SecurityCodec)
      .build()

  private def steps: Map[Int, StateMigration] =
    val all =
      if givenMigrations != null then givenMigrations
      else if migrationsInstance == null then Nil
      else migrationsInstance.iterator.toVector
    all.iterator.map(m => m.fromVersion -> m).toMap

  def write(state: AppState): String = mapper.write(state).render(2) + "\n"

  def merge(json: String, into: AppState): Unit =
    Json.parse(json) match
      case tree: Json.Obj => mergeAsFarAsPossible(migrate(tree), into)
      case _              => throw IllegalArgumentException("config.json holds no JSON object")

  private def migrate(tree: Json.Obj): Json.Obj =
    val byVersion = steps
    var current   = tree
    var version   = JsonStateCodec.versionOf(current)
    while version < AppState.CurrentVersion && byVersion.contains(version) do
      current = byVersion(version).migrate(current)
      version += 1
      current = new Json.Obj(current.fields.filterNot(_._1 == "version") :+ ("version" -> Json.Num(version)))
    current

  /** Prepares the merge; while the mapper refuses values, drops them from the document and prepares again. */
  private def mergeAsFarAsPossible(tree: Json.Obj, into: AppState): Unit =
    var document: Json                   = tree
    var change: PreparedChange[AppState] = mapper.prepare(document, into)
    var rounds                           = 0
    while !change.ok do
      val pruned = JsonStateCodec.without(document, change.problems.all)
      if pruned == document || rounds == JsonStateCodec.MaxRounds then change.orThrow()
      document = pruned
      rounds += 1
      change = mapper.prepare(document, into)
    change.apply()

object JsonStateCodec:
  final val TypeKey     = "kind"
  private val MaxRounds = 8

  object SecurityCodec extends JsonCodec[Security]:
    def encode(value: Security): Json = Json.Str(value.id)
    def decode(json: Json): Either[String, Security] = json match
      case Json.Str(id) => Security.fromId(id).toRight(s"unknown security $id")
      case other        => Left(s"expected implicit, starttls or plain, found $other")

  /** The file's `version`; a file without one is version 1. */
  def versionOf(tree: Json.Obj): Int =
    tree.get("version") match
      case Some(n: Json.Num) if n.isIntegerLexeme => n.lexeme.toIntOption.getOrElse(1)
      case _                                      => 1

  /** `document` without the values the problems point at. A problem at the type key, or at a key the document lacks
    * (a required field), drops the object around it. A problem at the root drops nothing.
    */
  private[state] def without(document: Json, problems: Seq[Problem]): Json =
    val targets = problems.iterator.flatMap { problem =>
      val path = problem.path.map(_.toString)
      val at   = if path.lastOption.contains(TypeKey) || !exists(document, path) then path.dropRight(1) else path
      Option.when(at.nonEmpty)(at.toVector)
    }.toSet
    if targets.isEmpty then document else dropped(document, targets, Vector.empty)

  private def child(json: Json, key: String): Option[Json] = json match
    case o: Json.Obj   => o.get(key)
    case Json.Arr(all) => key.toIntOption.flatMap(all.lift)
    case _             => None

  private def exists(document: Json, path: Seq[String]): Boolean =
    path.foldLeft(Option(document))((json, key) => json.flatMap(child(_, key))).isDefined

  private def dropped(json: Json, targets: Set[Vector[String]], at: Vector[String]): Json = json match
    case o: Json.Obj =>
      new Json.Obj(o.fields.collect { case (key, value) if !targets(at :+ key) => key -> dropped(value, targets, at :+ key) })
    case Json.Arr(all) =>
      Json.Arr(all.zipWithIndex.collect { case (value, i) if !targets(at :+ i.toString) => dropped(value, targets, at :+ i.toString) })
    case other => other
