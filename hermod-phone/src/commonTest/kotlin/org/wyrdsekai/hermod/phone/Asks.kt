package org.wyrdsekai.hermod.phone

/** The library's rules, asked about one thing by itself: signed in the moment in which it is dated, and for the machine that was named, unless a test says otherwise. */
internal fun Signs.refuses(what: String, said: Map<String, String>, asked: Asked, me: Identity, expected: Expected? = null, before: List<Asked> = emptyList(), target: String? = if ("machine" in said && asked is Asked.Request) asked.targetId else null,
                           now: Long = when (asked) { is Asked.Record -> asked.signedAt; is Asked.Request -> asked.signedAt }): String? = refuses(Question(what, said, asked, me, now, before, expected, target))
