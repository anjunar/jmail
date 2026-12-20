package com.anjunar.jmail.mime

import java.nio.charset.StandardCharsets.UTF_8

import org.scalatest.funsuite.AnyFunSuite

import com.anjunar.jmail.domain.Address

final class SenderCheckSpec extends AnyFunSuite:
  import SenderDoubt.*

  private val own = Seq("ada@example.org")

  private def message(head: String*): MimeMessage =
    MimeParser.parse((head.mkString("\r\n") + "\r\n\r\nText\r\n").getBytes(UTF_8), MimeCharsets.builtin)

  private def check(trusted: Seq[String], head: String*): Vector[SenderDoubt] =
    val m = message(head*)
    SenderCheck.check(m.from, m.replyTo, Some(m.headers), own, trusted)

  private def results(value: String, from: String = "Bank <service@bank.example>", more: Seq[String] = Nil) =
    check(Nil, Seq("Received: from x by mx.example.org", s"Authentication-Results: $value", "Received: from y by x", s"From: $from") ++ more*)

  test("Authentication-Results as Gmail, Microsoft and others write them"):
    val google = AuthResults.parse("mx.google.com; dkim=pass header.i=@Shop.example header.s=s1 header.b=\"a;b\"; " +
      "spf=pass (google.com: domain of a@m.shop.example; ok) smtp.mailfrom=a@m.shop.example; dmarc=pass (p=REJECT sp=REJECT dis=NONE) header.from=shop.example")
    assert(google.server == "mx.google.com")
    assert(google.verdicts.map(v => v.method -> v.result) == Vector("dkim" -> "pass", "spf" -> "pass", "dmarc" -> "pass"))
    assert(google.of("dkim").head.domain("header.i").contains("shop.example"))
    assert(google.of("spf").head.domain("smtp.mailfrom").contains("m.shop.example"))
    val microsoft = AuthResults.parse("spf=fail (sender IP is 192.0.2.1) smtp.mailfrom=shop.example; dkim=none (message not signed) " +
      "header.d=none;dmarc=fail action=quarantine header.from=shop.example;compauth=fail reason=000")
    assert(microsoft.server == "" && microsoft.verdicts.map(_.method) == Vector("spf", "dkim", "dmarc", "compauth"))
    assert(AuthResults.parse("example.org 1; none").verdicts.isEmpty)
    assert(AuthResults.parse("example.org; dkim/1 = pass header.d = a.example").verdicts ==
      Vector(AuthVerdict("dkim", "pass", Map("header.d" -> "a.example"))))

  test("only the results of the receiving server count, not those the sender brought along"):
    val found = AuthResults.of(message(
      "Received: from x by mx.example.org", "Authentication-Results: mx.example.org; spf=fail smtp.mailfrom=bank.example",
      "Authentication-Results: mx.example.org; dmarc=fail header.from=bank.example",
      "Authentication-Results: other.example; dkim=pass header.d=bank.example",
      "Received: from y by x", "Authentication-Results: mx.example.org; dmarc=pass header.from=bank.example", "From: a@bank.example").headers)
    assert(found.get.verdicts.map(v => v.method -> v.result) == Vector("spf" -> "fail", "dmarc" -> "fail"))
    assert(AuthResults.of(message("From: a@bank.example").headers).isEmpty)

  test("the domain's rule decides; without one, sending server and signature where they speak of the domain"):
    assert(results("mx; dmarc=fail header.from=bank.example; spf=pass smtp.mailfrom=evil.example") == Vector(NotFromDomain("bank.example")))
    assert(results("mx; dmarc=pass header.from=bank.example; spf=fail smtp.mailfrom=bank.example").isEmpty)
    assert(results("mx; spf=fail smtp.mailfrom=x@bank.example; dkim=fail header.d=bank.example") == Vector(ChecksFailed("bank.example", both = true)))
    assert(results("mx; spf=softfail smtp.mailfrom=x@bank.example; dkim=none") == Vector(ChecksFailed("bank.example", both = false)))
    assert(results("mx; spf=fail smtp.mailfrom=x@bank.example; dkim=pass header.d=mail.bank.example").isEmpty, "forwarded, signature intact")
    assert(results("mx; spf=fail smtp.mailfrom=bounce@list.example; dkim=none").isEmpty, "says nothing about this domain")
    assert(!NotFromDomain("x").equals(ChecksFailed("x", both = true)) && NotFromDomain("x").forged)

  test("a newsletter over a service, with a return path and a reply address elsewhere, is no doubt once proven"):
    assert(results("mx; dkim=pass header.d=bank.example; spf=pass smtp.mailfrom=b@sender.example; dmarc=pass header.from=bank.example",
      more = Seq("Return-Path: <b@sender.example>", "Reply-To: hilfe@support.example")).isEmpty)
    assert(results("mx; dkim=none; spf=pass smtp.mailfrom=b@sender.example", more = Seq("Reply-To: x@elsewhere.example")) ==
      Vector(RepliesElsewhere("x@elsewhere.example")))
    assert(check(Nil, "From: Bank <service@bank.example>", "Reply-To: x@elsewhere.example").isEmpty, "a server that checks nothing")

  test("the user's own address, without proof"):
    assert(results("mx; spf=fail smtp.mailfrom=ada@example.org", from = "Ada <Ada@Example.org>") == Vector(OwnAddress("Ada@Example.org", failed = true)))
    assert(results("mx; spf=none; dkim=none", from = "ada@example.org") == Vector(OwnAddress("ada@example.org", failed = false)))
    assert(results("mx; auth=pass smtp.auth=ada", from = "ada@example.org").isEmpty)
    assert(check(Nil, "From: ada@example.org").isEmpty, "delivered within the own server, which checks nothing")

  test("a name that shows another address"):
    assert(check(Nil, "From: \"service@paypal.com\" <x@evil.example>") == Vector(NameShowsOther("service@paypal.com", "x@evil.example", known = true)))
    assert(check(Nil, "From: \"Bob (bob@firma.example)\" <x@evil.example>") == Vector(NameShowsOther("bob@firma.example", "x@evil.example", known = false)))
    assert(check(Nil, "From: \"ada@mail.example.org\" <noreply@example.org>").isEmpty)
    assert(check(Nil, "From: \"Bob @ Home\" <bob@evil.example>").isEmpty)
    assert(results("mx; dmarc=pass header.from=groups.example", from = "\"'ada@example.org' via Team\" <team@groups.example>") ==
      Vector(NameShowsOther("ada@example.org", "team@groups.example", known = false)))

  test("a domain that looks like a known one"):
    def like(domain: String, trusted: String*) = check(trusted, s"From: x@$domain")
    assert(like("paypa1.com") == Vector(LooksLike("paypa1.com", "paypal.com", same = true)))
    assert(like("mail.paypai.de") == Vector(LooksLike("mail.paypai.de", "paypal.com", same = true)))
    assert(like("rnicrosoft.com") == Vector(LooksLike("rnicrosoft.com", "microsoft.com", same = true)))
    assert(like("xn--pypal-4ve.com") == Vector(LooksLike("xn--pypal-4ve.com", "paypal.com", same = true)), "with a Cyrillic а")
    assert(like("exarnple.net") == Vector(LooksLike("exarnple.net", "example.org", same = true)), "the user's own domain")
    assert(like("amazom.com") == Vector(LooksLike("amazom.com", "amazon.com", same = false)))
    assert(like("verein-nord.example").isEmpty)
    assert(like("kunde1.de", "bob@kundel.de") == Vector(LooksLike("kunde1.de", "kundel.de", same = true)))
    assert(Seq("paypal.com", "amazon.de", "mail.amazon.co.uk", "example.com", "klara.de", "ymail.com", "sparkasse-koeln.de").forall(like(_).isEmpty))

  test("two From fields"):
    assert(check(Nil, "From: a@bank.example", "From: b@evil.example") == Vector(SeveralSenders))

  test("domains: the registered one, punycode, one slip"):
    assert(Domains.registered("a.b.Example.org.") == "example.org" && Domains.registered("www.shop.co.uk") == "shop.co.uk")
    assert(Domains.punycode("bcher-kva").contains("bücher") && Domains.punycode("mnchen-3ya").contains("münchen"))
    assert(Domains.punycode("!!").isEmpty && Domains.punycode("a-99999999999").isEmpty)
    assert(Domains.skeleton("раураl") == Domains.skeleton("pay-pal"))
    assert(Domains.oneSlip("amazon", "amaozn") && Domains.oneSlip("amazon", "amazn") && !Domains.oneSlip("amazon", "amzaone"))
