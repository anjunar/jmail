package com.anjunar.jmail.core

import com.anjunar.jmail.store.{MailStore, StoreChange, Writing}
import com.anjunar.scalaee.orm.Session
import com.anjunar.scalaee.property.Subscription

/** For the tests that do not sync: any use of the store fails. */
object NoMailStore extends MailStore:
  def read[A](body: Session ?=> A): A                         = throw IllegalStateException("no store in this test")
  def write[A](body: Writing ?=> A): A                        = throw IllegalStateException("no store in this test")
  def observe(listener: StoreChange => Unit): Subscription    = Subscription.empty
  def blob(hash: String): Option[Array[Byte]]                 = throw IllegalStateException("no store in this test")
  def keep(bytes: Array[Byte]): String                        = throw IllegalStateException("no store in this test")
  def drop(hashes: Seq[String]): Unit                         = throw IllegalStateException("no store in this test")
  def close(): Unit                                           = ()
