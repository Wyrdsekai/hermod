package org.wyrdsekai.hermod.phone

import kotlin.math.abs
import kotlin.time.Instant

/** The names of the private data that stand for cameras and microphones. */
object Things {
    internal const val BEGINS = "thing-"

    /**
     * What stands for a camera or a microphone in the house's list. It is worked out from all that it stands for, so a
     * name that is given for another machine, or another camera there, is another name.
     *
     * @param sort `camera` or `microphone`
     * @param seed 32 hex digits, made by its machine when it was set up
     */
    fun name(house: String, machine: String, owner: String, sort: String, name: String, seed: String): String =
        BEGINS + Bytes.hex(Sha256.of(Bytes.joined(*listOf("hermod", "thing", house, machine, owner, sort, name, seed).map(Bytes::text).toTypedArray()))).take(26)
}

/**
 * One line for the house's list, as this phone's person meant it. The machine with the page writes the line, and the
 * phone signs it only if it says this, in every field, and nothing besides.
 *
 * @param fields  every field that such a line has, with what it must say; but for [begins] and [key], which are not known word for word
 * @param seconds how long it lasts
 * @param begins  for a grant, from when it holds, to within two minutes
 * @param key     for a line about a key, the id of the key, which the person compared; [proves] says whether the key itself says that it is theirs
 * @param until   for a taking back, the moment until which it must last, or what is taken back would come back; it may last longer
 */
internal class Line(val type: String, val fields: Map<String, List<String>>, val seconds: Long, val begins: Long? = null, val key: String? = null, val proves: ((ByteArray, ByteArray) -> Boolean)? = null, val until: Long? = null) {

    /** In what a line for the list differs from this one, or nothing. */
    fun differs(r: Asked.Record, now: Long): String? {
        if (r.type != type) return "a " + r.type + " was to be signed, and what was chosen is a " + type
        val open = listOfNotNull("start".takeIf { begins != null }, "key".takeIf { key != null }, "proof".takeIf { proves != null }).toSet()
        for ((name, values) in fields) if (r.body[name] != values) return OTHER[type to name] ?: OTHER[type to ""] ?: "that says something else than was chosen"
        if (r.body.keys != fields.keys + open) return "that says more than was chosen"
        if (key != null) {
            val spki = try { r.one("key")?.let { Bytes.fromBase64(it) } } catch (e: IllegalArgumentException) { null }
            val id = try { spki?.let { Ids.of(it) } } catch (e: IllegalArgumentException) { null }
            if (spki == null || id != key) return "that is another key than the one whose digits were compared"
            val proof = try { r.one("proof")?.let { Bytes.fromBase64(it) } } catch (e: IllegalArgumentException) { null }
            if (proves != null && (proof == null || !proves.invoke(spki, proof))) return "the new key has not said that it is this person's"
        }
        if (if (until != null) r.validForSeconds !in 1..LONGEST || r.validForSeconds < LONGEST && r.signedAt + r.validForSeconds * 1000 < until else r.validForSeconds != seconds) return "that would last for another time than was chosen"
        if (abs(r.signedAt - now) > APART || r.since != r.signedAt) return "that would begin at another time than now"
        if (begins != null && moment(r.one("start"))?.let { abs(it - begins) <= APART } != true) return "that would begin at another time than was chosen"
        return null
    }

    companion object {
        /** As far as two clocks of a house may be apart. */
        const val APART = 2 * 60 * 1000L
        /** Nothing lasts longer. */
        const val LONGEST = 366 * 86_400L
        const val YEAR = 365 * 86_400L

        fun moment(iso: String?): Long? = try { iso?.let { Instant.parse(it).toEpochMilliseconds() } } catch (e: IllegalArgumentException) { null }

        /** What it means that a field says something else, in words for whoever holds the phone. */
        private val OTHER = mapOf(
            ("grant" to "owner") to "that would give what is somebody else's",
            ("grant" to "who") to "that would give it to somebody else than was chosen",
            ("grant" to "called") to "that calls them otherwise than you read it", ("membership" to "called") to "that calls them otherwise than you read it",
            ("grant" to "may") to "that would let them do something else than was chosen",
            ("grant" to "when") to "that would hold at other hours than were chosen",
            ("grant" to "limits") to "that would have another limit than was chosen",
            ("grant" to "renews") to "that says more than was chosen", ("grant" to "holds") to "that says more than was chosen", ("grant" to "counted") to "that says more than was chosen",
            ("grant" to "noticeSeconds") to "that says more than was chosen", ("grant" to "longestSeconds") to "that says more than was chosen",
            ("grant" to "") to "that would give something else than was chosen",
            ("membership" to "") to "that is another group, or somebody else, than was chosen",
            ("revocation" to "") to "that would take back something else than was chosen",
            ("person" to "") to "that would let in somebody else than was chosen",
            ("key" to "") to "that is for another phone than was chosen")

        /**
         * A grant with all that nobody chose left empty.
         *
         * @param to the one person whom it is for, by the name that stood on the screen, letter by letter: by it the machine that lends sees whether this person was shown another; or nothing, and then [who] is a group or everyone
         */
        fun grant(owner: String, to: Somebody?, who: String, on: String, may: List<String>, seconds: Long, begins: Long, target: Map<String, String> = emptyMap(), limits: List<String> = emptyList(), hours: List<String> = emptyList(), notice: Long = 0): Line {
            // First whose, what and to whom: so a line that differs in several is refused for the gravest.
            val fields = linkedMapOf("owner" to listOf(owner), "on" to listOf(on))
            for (f in listOf("data", "kind", "what", "machine", "offer", "group")) fields[f] = listOf(target[f].orEmpty())
            fields += linkedMapOf("who" to listOf(if (to == null) who else "person " + to.id), "may" to may, "limits" to limits, "when" to hours, "counted" to listOf("each"), "holds" to listOf("no"), "noticeSeconds" to listOf(notice.toString()), "longestSeconds" to listOf("0"), "renews" to listOf(""))
            if (to != null) fields["called"] = listOf(name(to))
            return Line("grant", fields, seconds, begins)
        }

        fun membership(group: String, person: String, called: String) = Line("membership", mapOf("group" to listOf(group), "person" to listOf(person), "called" to listOf(called)), YEAR)

        fun membership(group: String, who: Somebody) = membership(group, who.id, name(who))

        /** What is given to somebody says what they are called, and so they need a name that has a letter or a digit in it. */
        private fun name(to: Somebody): String {
            if (!NameKey.isName(to.called)) throw NotSigned("'" + to.name + "' is no name with a letter or a digit in it, and what is given to somebody says by name whom it is for. They need another first, at a computer: hermod rename id:" + to.id.take(12) + " <name>")
            return to.called
        }

        /** Taking back one thing that was given, until that would have ended by itself. */
        fun ending(it: Asked.Record) = Line("revocation", mapOf("ofKey" to listOf(""), "ofRecord" to listOf(it.contentId()), "ofType" to listOf(it.type)), 0, until = it.signedAt + it.validForSeconds * 1000)
    }
}

/**
 * What this phone's person chose, as the lines that belong to it: each is signed once, and nothing else is.
 *
 * @param signed takes each line in the moment in which it is signed
 */
internal class Expected(val lines: List<Line>, val signed: (Asked.Record) -> Unit = {})
