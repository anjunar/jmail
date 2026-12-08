package com.anjunar.jmail.imap

import com.anjunar.jmail.spi.SyncToken

/** How far the IMAP backend has told the core about a mailbox (10.3, 10.4). Everything below `next` that is not in
  * `pending` has been reported. `pending` holds UID ranges not yet reported (their UIDs may not exist): above `history`
  * mail that arrived after the first contact, below it the older history; both are reported newest first, new mail
  * before history. `modSeq` is the HIGHESTMODSEQ of the last pass over flags and expunges (CONDSTORE, QRESYNC).
  * `known` is the set of reported UIDs that still exist, kept only where the server cannot report expunges itself (no
  * QRESYNC). `sweep` is where a windowed pass continues (servers without CONDSTORE), `swept` that this round's pass is
  * done; it is cleared when a round ends.
  */
final case class ImapToken(
    uidValidity: Long,
    next: Long,
    history: Long,
    pending: UidSet,
    modSeq: Option[Long],
    known: Option[UidSet],
    sweep: Option[Long],
    swept: Boolean):

  def encode: SyncToken =
    val parts = Vector(
      s"v=$uidValidity", s"n=$next", s"h=$history", s"p=${pending.render}") ++
      modSeq.map(m => s"m=$m") ++ known.map(k => s"k=${k.render}") ++ sweep.map(s => s"s=$s") ++
      (if swept then Vector("d=1") else Vector.empty)
    SyncToken("imap1;" + parts.mkString(";"))

object ImapToken:
  /** None for a token of another form: the backend then starts over as on first contact. */
  def decode(token: SyncToken): Option[ImapToken] =
    val s = token.value
    if !s.startsWith("imap1;") then None
    else
      val fields = scala.collection.mutable.Map[Char, String]()
      var from   = 6
      while from < s.length do
        val semi = s.indexOf(';', from) match
          case -1 => s.length
          case k  => k
        if semi - from >= 2 && s.charAt(from + 1) == '=' then fields(s.charAt(from)) = s.substring(from + 2, semi)
        from = semi + 1
      for
        v <- fields.get('v').flatMap(_.toLongOption)
        n <- fields.get('n').flatMap(_.toLongOption)
        h <- fields.get('h').flatMap(_.toLongOption)
      yield ImapToken(
        uidValidity = v,
        next = n,
        history = h,
        pending = fields.get('p').map(UidSet.parse).getOrElse(UidSet.empty),
        modSeq = fields.get('m').flatMap(_.toLongOption),
        known = fields.get('k').map(UidSet.parse),
        sweep = fields.get('s').flatMap(_.toLongOption),
        swept = fields.get('d').contains("1"))
