package org.wyrdsekai.hermod.phone

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Whether a signature is good: the phone's own system looks, as it does for signing. */
interface Checks {
    /**
     * @param spki      the public key, in the 44 bytes in which keys travel
     * @param message   what was signed
     * @param signature 64 bytes
     */
    fun isGood(spki: ByteArray, message: ByteArray, signature: ByteArray): Boolean
}

/** A name as it can be shown: what moves the cursor, turns the line round or cannot be seen is no part of anybody's name. */
internal fun plain(name: String): String = name.filter {
    it.category !in setOf(CharCategory.CONTROL, CharCategory.FORMAT, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR, CharCategory.PRIVATE_USE, CharCategory.UNASSIGNED)
}

/**
 * Somebody of the house, or a program, by a line of its list that this phone has checked.
 *
 * @property called  the name that the line gives, letter by letter
 * @property letInBy who let them in, where that was not the house itself
 */
class Somebody internal constructor(internal val id: String, internal val called: String, val program: Boolean, val letInBy: String, internal val ofTheHouse: Boolean, internal val signedAt: Long = 0) {

    /** Whether the house's own key says that they are called so, which is what a camera or a microphone takes. This phone has read that line itself. */
    val isConfirmed: Boolean get() = ofTheHouse

    /** The name as it can be shown ([Names]). */
    val name: String get() = Names.shown(called)

    /** With the first digits of who it is, which tell two people of one name apart in a sentence. They prove nothing. */
    val words: String get() = name + " (" + digits(id) + ")" + (if (Names.isMixed(called)) ", a name in letters of more than one alphabet" else "") + (if (!program) "" else if (ofTheHouse) ", a program of the house" else ", a program in somebody's account") + if (letInBy.isEmpty()) "" else ", let in by $letInBy"

    /** The same, where the sentence goes on after it. */
    internal val whom: String get() = words + if (words.endsWith(")")) "" else ","

    internal companion object {
        fun digits(id: String): String = id.take(4) + " " + id.substring(4, 8)
    }
}

/**
 * Lines of the house's list, by which this phone sees for itself whom a name stands for. A phone has no copy of the
 * list, and the machine with the page could say that anybody is Kim. So it is asked for the lines that say it, and they
 * are read from the house's own key down. That key is known by the house's id, which this phone was told when it was
 * paired: on that day it took the word of the machine with the page for it, and from then on it takes no other.
 *
 * What cannot be seen from here is what is missing: that one of these was taken back since, or that somebody or a machine
 * has another name by now. It is good for as long as each line itself says.
 */
internal class Vouched(said: JsonObject, private val me: Identity, private val now: Long, private val checks: Checks) {

    private class Read(val bytes: ByteArray, val signature: ByteArray, val says: Asked.Record)

    private val lines: List<Read> = try {
        ((said["records"] as? JsonArray) ?: throw NotSigned(NOTHING)).map { x ->
            val o = x.jsonObject
            val bytes = Bytes.fromBase64(o.getValue("signed").jsonPrimitive.content)
            Read(bytes, Bytes.fromBase64(o.getValue("signature").jsonPrimitive.content), Asked.read(bytes) as? Asked.Record ?: throw NotSigned(NOTHING))
        }
    } catch (e: IllegalArgumentException) { throw NotSigned(NOTHING) } catch (e: NoSuchElementException) { throw NotSigned(NOTHING) }

    /** The house's own line: nobody can bring another key with this hash, and nobody but that key can have signed it. */
    private val home: Read = lines.firstOrNull { l ->
        val r = l.says
        val spki = key(r)
        r.type == "house" && spki != null && Ids.of(spki) == me.house && r.id == me.house && r.houseId == me.house && r.signerId == me.house && r.inNameOf == me.house
            && r.signedAt <= now + AHEAD && r.validForSeconds == 0L && isGood(l, spki)
    } ?: throw NotSigned(NOTHING)
    private val house: ByteArray = key(home.says)!!

    /** By which clock the house counts hours, such as `Europe/Berlin`. */
    val zone: String = plain(home.says.one("zone").orEmpty())

    private fun key(r: Asked.Record): ByteArray? = try { r.one("key")?.let { Bytes.fromBase64(it) }?.also { Ids.of(it) } } catch (e: IllegalArgumentException) { null }

    private fun isGood(l: Read, by: ByteArray) = l.signature.size == 64 && checks.isGood(by, l.bytes, l.signature)

    /** In this house, signed with this key, and good now by its own word. */
    private fun holds(l: Read, by: ByteArray, inNameOf: String): Boolean {
        val r = l.says
        return r.houseId == me.house && r.signerId == Ids.of(by) && r.inNameOf == inNameOf && r.since <= r.signedAt && r.signedAt <= now + AHEAD
            && (r.validForSeconds in 1..Line.LONGEST) && now <= r.signedAt + r.validForSeconds * 1000 + SLACK && isGood(l, by)
    }

    private fun byTheHouse(l: Read) = holds(l, house, me.house)

    /** A machine of the house, by its name or its id: its id, and its name. Only the house's own key says which there are. */
    fun machine(meant: String): Pair<String, String> {
        val m = lines.firstOrNull { l -> l.says.type == "machine" && (l.says.id == meant || l.says.one("name").equals(meant, ignoreCase = true)) && key(l.says)?.let(Ids::of) == l.says.id && byTheHouse(l) }
            ?: throw NotSigned("no line of the house's list that this phone can check says which machine that is")
        return m.says.id to plain(m.says.one("name").orEmpty())
    }

    /**
     * Somebody of the house, or a program.
     *
     * Whoever may let people in could name anybody who is in the house already, and show that line to this phone alone:
     * so they are not believed about themselves, nor about somebody whom another line here calls otherwise.
     *
     * @param meant by this name; or by all the digits of their id, written `id:` before them. Digits alone are a name like another
     */
    fun person(meant: String): Somebody {
        val byId = meant.startsWith(DIGITS)
        for (p in lines) {
            val r = p.says
            val id = idOf(p) ?: continue
            val name = r.one("name").orEmpty()
            if (if (byId) id != meant.substring(DIGITS.length) else !name.equals(meant, ignoreCase = true)) continue
            val own = byTheHouse(p)
            val manager = if (own) null else manager(p) ?: continue
            if (manager != null && manager.says.id == id) throw NotSigned("somebody who lets people in calls themself " + Names.shown(name) + ", and the house does not")
            if (lines.any { idOf(it) == id && it.says.one("name") != name && (byTheHouse(it) || manager(it) != null) }) throw NotSigned("the house's list calls whoever that is by two names, " + Names.shown(name) + " being one")
            return Somebody(id, name, r.one("livesOn") != "", manager?.let { Names.shown(it.says.one("name").orEmpty()) }.orEmpty(), own, r.signedAt)
        }
        throw NotSigned("no line of the house's list that this phone can check says who that is")
    }

    /** The people, and no programs, of whom the house's own key says that they are called so, or so that it could be taken for it. */
    fun confirmedAs(name: String): List<Somebody> = lines.filter { idOf(it) != null && it.says.one("livesOn") == "" && NameKey.same(it.says.one("name").orEmpty(), name) && byTheHouse(it) }
        .map { Somebody(it.says.id, it.says.one("name").orEmpty(), false, "", true, it.says.signedAt) }

    /** Whom a line is about, where it is about somebody and the key in it is the one that its id is made from. */
    private fun idOf(l: Read): String? = if (l.says.type != "person") null else key(l.says)?.let(Ids::of)?.takeIf { it == l.says.id }

    /** Who signed this, where that is somebody who may let people in: the house let them in, and gave them that, or gave it to a group and put them in it, and all that before they signed. */
    private fun manager(p: Read): Read? {
        val r = p.says
        val manager = lines.firstOrNull { idOf(it) == r.inNameOf && it.says.since <= r.signedAt && byTheHouse(it) } ?: return null
        val first = key(manager.says) ?: return null
        // What the house gave them, or the place in a group, is theirs only by the name that it calls them by.
        val called = manager.says.one("name").orEmpty()
        fun isForThem(x: Asked.Record) = NameKey.isOf(x.one("called").orEmpty(), called)
        val keys = listOf(first) + lines.filter { it.says.type == "key" && it.says.since <= r.signedAt && holds(it, first, r.inNameOf) }.mapNotNull { key(it.says) }
        if (keys.none { holds(p, it, r.inNameOf) }) return null
        return manager.takeIf {
            lines.any { g ->
                val x = g.says
                val who = x.one("who").orEmpty()
                val longest = x.one("longestSeconds")?.toLongOrNull() ?: return@any false
                x.type == "grant" && x.one("owner") == me.house && x.body["may"] == listOf("manage") && x.one("on") in setOf("people", "everything")
                    && x.since <= r.signedAt && (Line.moment(x.one("start")) ?: Long.MAX_VALUE) <= r.signedAt && (longest == 0L || r.validForSeconds <= longest) && byTheHouse(g)
                    && (who == "person " + r.inNameOf && isForThem(x) || who.startsWith("group " + me.house + "/") && lines.any { m ->
                        m.says.type == "membership" && "group " + m.says.one("group") == who && m.says.one("person") == r.inNameOf && isForThem(m.says) && m.says.since <= r.signedAt && byTheHouse(m)
                    })
            }
        }
    }

    /** What this person gave, whole. The id of each is the hash of all that it says, so that it needs no signature to be known; and it is taken back only if they gave it, or if it is about what is theirs. */
    fun acts(): List<Asked.Record> = lines.map { it.says }.filter { it.type == "grant" || it.type == "membership" }.onEach {
        if (it.contentId() != it.id) throw NotSigned("what is to be taken back did not come with what it says")
        if (it.houseId != me.house || it.inNameOf != me.person && !(it.type == "grant" && it.one("owner") == me.person)) throw NotSigned("that was not given by this phone's person, and is not theirs to take back")
    }

    companion object {
        /** Before the digits of an id, wherever the house is asked about somebody by them. */
        const val DIGITS = "id:"
        private const val NOTHING = "the machine with the page did not show the lines of the house's list that this is checked by"
        /** By the protocol: so much later than now a line may be signed, and so long it counts after its end. */
        private const val AHEAD = 5 * 60 * 1000L
        private const val SLACK = 2 * 60 * 1000L
    }
}
