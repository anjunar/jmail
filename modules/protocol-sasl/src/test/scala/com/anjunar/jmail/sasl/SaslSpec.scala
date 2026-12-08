package com.anjunar.jmail.sasl

import java.nio.charset.StandardCharsets.UTF_8

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.domain.{MailError, MailException}
import com.anjunar.jmail.spi.Credential
import com.anjunar.jmail.spi.testkit.TestCrypto

class SaslSpec extends AnyFunSuite:
  private val password = Credential.Password("user", "pencil")
  private val token    = Credential.Token("ada@example.org", "ya29.token")
  private val all      = Seq(PlainMechanism(), LoginMechanism(), XOAuth2Mechanism(), OAuthBearerMechanism(), ScramSha256Mechanism(TestCrypto()))

  private def text(b: Array[Byte]) = String(b, UTF_8)

  test("SHA-256 of the test kit matches FIPS 180-4") {
    val hex = TestCrypto.sha256("abc".getBytes(UTF_8)).map(b => f"${b & 0xff}%02x").mkString
    assert(hex == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
  }

  test("SCRAM-SHA-256 follows the exchange of RFC 7677 3") {
    val exchange = ScramSha256Mechanism(TestCrypto()).exchange(password, "rOprNGfwEbeRWgbNEkqO")
    assert(text(exchange.initial.get) == "n,,n=user,r=rOprNGfwEbeRWgbNEkqO")
    val serverFirst = "r=rOprNGfwEbeRWgbNEkqO%hvYDpWUa2RaTCAfuxFIlj)hNlF$k0,s=W22ZaJ0SNY7soEsUEjb6gQ==,i=4096"
    assert(text(exchange.respond(serverFirst.getBytes(UTF_8))) ==
      "c=biws,r=rOprNGfwEbeRWgbNEkqO%hvYDpWUa2RaTCAfuxFIlj)hNlF$k0,p=dHzbZapWIk4jUhN+Ute9ytag9zjfMHgsqmmiz7AndVQ=")
    assert(exchange.respond("v=6rriTRBi23WpRR/wtup+mMhUZUn/dB5nLTJRsjl95G4=".getBytes(UTF_8)).isEmpty)
    exchange.success(Array.emptyByteArray) // verified already
  }

  test("SCRAM refuses a server that does not know the password") {
    val exchange = ScramSha256Mechanism(TestCrypto()).exchange(password, "rOprNGfwEbeRWgbNEkqO")
    exchange.initial
    exchange.respond("r=rOprNGfwEbeRWgbNEkqO%hvYDpWUa2RaTCAfuxFIlj)hNlF$k0,s=W22ZaJ0SNY7soEsUEjb6gQ==,i=4096".getBytes(UTF_8))
    val e = intercept[MailException](exchange.respond("v=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=".getBytes(UTF_8)))
    assert(e.error.isInstanceOf[MailError.AuthenticationFailed])
    val replay = ScramSha256Mechanism(TestCrypto()).exchange(password, "abc")
    replay.initial
    assert(intercept[MailException](replay.respond("r=xyz,s=QUJD,i=4096".getBytes(UTF_8))).error.isInstanceOf[MailError.AuthenticationFailed])
  }

  test("PLAIN and LOGIN, the bearer mechanisms") {
    assert(text(PlainMechanism().start(password, "h", 993).initial.get) == "\u0000user\u0000pencil")
    val login = LoginMechanism().start(password, "h", 993)
    assert(login.initial.isEmpty)
    assert(text(login.respond("Username:".getBytes(UTF_8))) == "user")
    assert(text(login.respond("Password:".getBytes(UTF_8))) == "pencil")
    assert(text(XOAuth2Mechanism().start(token, "h", 993).initial.get) == "user=ada@example.org\u0001auth=Bearer ya29.token\u0001\u0001")
    assert(text(OAuthBearerMechanism().start(token, "imap.example.org", 993).initial.get) ==
      "n,a=ada@example.org,\u0001host=imap.example.org\u0001port=993\u0001auth=Bearer ya29.token\u0001\u0001")
  }

  test("the choice: strongest offered, passwords in clear text only over TLS, never PLAIN without it") {
    def chosen(offered: Set[String], c: Credential, tls: Boolean) = Sasl.choose(all, offered, c, tls).map(_.name)
    assert(chosen(Set("PLAIN", "LOGIN", "SCRAM-SHA-256"), password, tls = true).contains("SCRAM-SHA-256"))
    assert(chosen(Set("plain", "login"), password, tls = true).contains("PLAIN"))
    assert(chosen(Set("PLAIN", "LOGIN"), password, tls = false).isEmpty)
    assert(chosen(Set("PLAIN", "SCRAM-SHA-256"), password, tls = false).contains("SCRAM-SHA-256"))
    assert(chosen(Set("XOAUTH2", "OAUTHBEARER", "PLAIN"), token, tls = true).contains("OAUTHBEARER"))
    assert(chosen(Set("XOAUTH2", "PLAIN"), token, tls = true).contains("XOAUTH2"))
    assert(chosen(Set("PLAIN"), token, tls = true).isEmpty)
    assert(Sasl.saslName("a=b,c") == "a=3Db=2Cc")
  }
