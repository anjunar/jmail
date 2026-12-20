package com.anjunar.jmail.mime

import com.anjunar.jmail.domain.Address
import com.anjunar.jmail.spi.CharsetLabels.lower

/** What speaks against the sender a message shows. `forged`: the sender is probably not who wrote it; otherwise a
  * reason to look twice.
  */
enum SenderDoubt(val forged: Boolean):
  /** The domain's own rule (DMARC) says that the message is not from there. */
  case NotFromDomain(domain: String) extends SenderDoubt(true)
  /** Neither sending server nor signature fit the domain, which has no rule of its own for that. */
  case ChecksFailed(domain: String, both: Boolean) extends SenderDoubt(both)
  /** The user's own address, and nothing proves that the message came from their account. */
  case OwnAddress(address: String, failed: Boolean) extends SenderDoubt(failed)
  /** The name shows an address of somebody else. `known`: of a domain the user knows or one often imitated. */
  case NameShowsOther(shown: String, actual: String, known: Boolean) extends SenderDoubt(known)
  /** The domain looks like a known one. `same`: the eye cannot tell them apart. */
  case LooksLike(domain: String, known: String, same: Boolean) extends SenderDoubt(same)
  /** More than one `From` field: programs disagree about which one they show. */
  case SeveralSenders extends SenderDoubt(true)
  /** Answers go to another domain, and nothing proves the sender. */
  case RepliesElsewhere(address: String) extends SenderDoubt(false)

/** Recognises forged senders from the head of a message (17.4). It only ever warns: no finding means that nothing was
  * found, not that the sender is genuine. A return path or reply address elsewhere is normal for newsletters and shops
  * and is no doubt by itself.
  */
object SenderCheck:
  /** Names that are often imitated; each is compared with the sender's domain. */
  val Imitated: Seq[String] = Seq("paypal.com", "amazon.com", "apple.com", "microsoft.com", "google.com", "netflix.com",
    "facebook.com", "instagram.com", "sparkasse.de", "volksbank.de", "postbank.de", "commerzbank.de", "deutsche-bank.de",
    "comdirect.de", "targobank.de", "klarna.com", "ebay.com", "gmail.com", "outlook.com")

  /** `headers`: the message's head, None while only the envelope is known. `own`: the user's addresses; `trusted`:
    * addresses they trust.
    */
  def check(from: Seq[Address], replyTo: Seq[Address], headers: Option[Headers], own: Seq[String], trusted: Seq[String]): Vector[SenderDoubt] =
    from.headOption.filter(_.domain.nonEmpty).fold(Vector.empty) { sender =>
      val out    = Vector.newBuilder[SenderDoubt]
      val domain = lower(sender.domain)
      val mine   = own.exists(a => lower(a.trim) == lower(sender.mailbox))
      val known  = (own ++ trusted).flatMap(domainOf).distinct

      if headers.exists(_.all("From").size > 1) then out += SenderDoubt.SeveralSenders

      val auth   = headers.flatMap(AuthResults.of).filter(_.verdicts.nonEmpty)
      val proof  = auth.map(judge(_, domain))
      proof.foreach {
        case Proof.Refused                     => out += SenderDoubt.NotFromDomain(domain)
        case Proof.Failed(_) if mine           => out += SenderDoubt.OwnAddress(sender.mailbox, failed = true)
        case Proof.Failed(both)                => out += SenderDoubt.ChecksFailed(domain, both)
        case Proof.Unproven if mine            => out += SenderDoubt.OwnAddress(sender.mailbox, failed = false)
        case Proof.Unproven | Proof.Proven     =>
      }

      sender.name.flatMap(addressIn).foreach { shown =>
        domainOf(shown).filterNot(Domains.sameOwner(_, domain)).foreach { d =>
          // "bob@example.org via Group" is how lists and services write for somebody, when they say truly who they are.
          val onBehalf = proof.contains(Proof.Proven) && lower(sender.name.getOrElse("")).contains(" via ")
          out += SenderDoubt.NameShowsOther(shown, sender.mailbox, !onBehalf && (known ++ Imitated).exists(Domains.sameOwner(_, d)))
        }
      }

      lookalike(domain, own.flatMap(domainOf) ++ Imitated, known ++ Imitated).foreach(out += _)

      val doubts = out.result()
      val elsewhere = replyTo.find(r => r.domain.nonEmpty && !Domains.sameOwner(r.domain, domain))
        .filter(_ => doubts.nonEmpty || proof.exists(_ != Proof.Proven))
        .map(r => SenderDoubt.RepliesElsewhere(r.mailbox))
      (doubts ++ elsewhere).sortBy(d => if d.forged then 0 else 1)
    }

  private enum Proof:
    case Proven, Unproven, Refused
    case Failed(both: Boolean)

  /** What the server's verdicts mean for the domain the user sees. SPF and DKIM count only where they speak of that
    * domain: passed for another one they prove nothing about this one.
    */
  private def judge(auth: AuthResults, domain: String): Proof =
    def about(v: AuthVerdict, properties: String*): Boolean =
      properties.flatMap(v.domain(_)).headOption.exists(Domains.sameOwner(_, domain))
    val dmarc = auth.of("dmarc").find(v => v.domain("header.from").forall(Domains.sameOwner(_, domain)))
    val spf   = auth.of("spf").filter(about(_, "smtp.mailfrom", "smtp.mail", "smtp.helo"))
    val dkim  = auth.of("dkim").filter(about(_, "header.d", "header.i"))
    if dmarc.exists(_.result == "fail") then Proof.Refused
    else if dmarc.exists(_.passed) || (spf ++ dkim ++ auth.of("auth")).exists(_.passed) then Proof.Proven
    else
      val noServer    = spf.exists(v => v.result == "fail" || v.result == "softfail" || v.result == "hardfail")
      val noSignature = dkim.exists(_.result == "fail")
      if noServer || noSignature then Proof.Failed(noServer && noSignature) else Proof.Unproven

  /** `near` are compared with one slip of the pen too, `all` only by their looks. */
  private def lookalike(domain: String, near: Seq[String], all: Seq[String]): Option[SenderDoubt] =
    val name = Domains.name(domain)
    if all.exists(Domains.name(_) == name) then None
    else
      val looks = Domains.skeleton(name)
      all.find(k => Domains.name(k).length >= 4 && Domains.skeleton(Domains.name(k)) == looks)
        .map(k => SenderDoubt.LooksLike(domain, Domains.registered(k), same = true))
        .orElse(near.find(k => name.length >= 6 && Domains.name(k).length >= 6 && Domains.oneSlip(Domains.name(k), name))
          .map(k => SenderDoubt.LooksLike(domain, Domains.registered(k), same = false)))

  private def domainOf(address: String): Option[String] =
    val at = address.lastIndexOf('@')
    if at < 0 || at == address.length - 1 then None else Some(lower(address.substring(at + 1).trim))

  /** An e-mail address inside a display name, such as `"service@bank.example" <x@elsewhere.example>`. */
  private[mime] def addressIn(name: String): Option[String] =
    def part(c: Char) = Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_' || c == '+'
    val at = name.indexOf('@')
    if at <= 0 then None
    else
      var from = at
      while from > 0 && part(name.charAt(from - 1)) do from -= 1
      var to = at + 1
      while to < name.length && part(name.charAt(to)) do to += 1
      while to > at + 1 && (name.charAt(to - 1) == '.' || name.charAt(to - 1) == '-') do to -= 1
      val domain = name.substring(at + 1, to)
      if from < at && domain.indexOf('.') > 0 then Some(name.substring(from, to)) else None
