package org.wyrdsekai.hermod.phone

import kotlin.math.abs

/**
 * What a phone is asked to put its signature under, read from the bytes themselves. The machine with the page sends
 * bytes and says "sign these": whoever runs that machine, or stands between, could send others than the person meant.
 * So the bytes are read before they are signed, and only two kinds are known: a record for the house list, and a
 * request that the machine carries to another machine in the person's name.
 */
sealed class Asked {

    /** A line for the house list: somebody is given something, a group changes, a right is taken back. */
    class Record(val type: String, val houseId: String, val id: String, val signerId: String, val inNameOf: String, val signedAt: Long, val since: Long,
                 val validForSeconds: Long, val body: Map<String, List<String>>) : Asked() {

        /** The one text of a field; nothing where it has none, or several. */
        internal fun one(field: String): String? = body[field]?.singleOrNull()

        /** The id that an act must have: the hash of all that it says. So whoever has the whole of one knows which it is. */
        internal fun contentId(): String = Bytes.hex(Sha256.of(Bytes.joined(Bytes.text("hermod/3"), Bytes.text("id of a record"), Bytes.number(VERSION), Bytes.text(type), Bytes.text(houseId), Bytes.text(""),
            Bytes.text(signerId), Bytes.text(inNameOf), Bytes.number(signedAt), Bytes.number(since), Bytes.number(validForSeconds), Bytes.count(body.size),
            *body.flatMap { (name, values) -> listOf(Bytes.text(name), Bytes.count(values.size)) + values.map(Bytes::text) }.toTypedArray())))
    }

    /**
     * Something asked of a machine in the person's name. What it asks with is not in the bytes, only its names: each
     * value is there as its hash.
     */
    class Request(val houseId: String, val envelopeId: String, val personId: String, val personKeyId: String, val machineId: String, val targetId: String,
                  val offerId: String, val taskType: String, val dataDomain: String, val dataAccess: String, val params: List<String>, val tokenBudget: Long,
                  val signedAt: Long, val expiresAt: Long, private val hashes: Map<String, String> = emptyMap()) : Asked() {
        /** Whether what goes under this name is this text. The request holds each value as its hash, so that is all that can be asked of it. */
        fun says(name: String, value: String): Boolean = hashes[name] == Bytes.hex(Sha256.of(value.encodeToByteArray()))
    }

    companion object {
        private const val VERSION = 3L

        /**
         * @throws NotSigned if these are not one of the two kinds, whole and with nothing after them
         */
        @Throws(Exception::class)
        fun read(bytes: ByteArray): Asked {
            val r = Reader(bytes)
            if (r.text() != "hermod/3") throw NotSigned("what was to be signed is nothing of a house")
            return when (val kind = r.text()) {
                "record" -> {
                    r.version()
                    val type = r.text(); val houseId = r.text(); val id = r.text(); val signerId = r.text(); val inNameOf = r.text()
                    val signedAt = r.number(); val since = r.number(); val validFor = r.number()
                    val body = LinkedHashMap<String, List<String>>()
                    repeat(r.count()) { val name = r.text(); if (body.put(name, List(r.count()) { r.text() }) != null) throw NotSigned("what was to be signed is not written as a record is") }
                    r.end()
                    Record(type, houseId, id, signerId, inNameOf, signedAt, since, validFor, body)
                }
                "request by a person" -> {
                    r.version()
                    val houseId = r.text(); val envelopeId = r.text(); val personId = r.text(); val personKeyId = r.text(); val machineId = r.text()
                    val targetId = r.text(); val offerId = r.text(); val taskType = r.text(); val dataDomain = r.text(); val dataAccess = r.text()
                    val hashes = LinkedHashMap<String, String>()
                    val params = List(r.count()) {
                        val name = r.text(); val hash = r.bytes()
                        if (hash.size != 32 || hashes.put(name, Bytes.hex(hash)) != null) throw NotSigned("what was to be signed is not written as a request is")
                        name
                    }
                    val budget = r.number(); val signedAt = r.number(); val expiresAt = r.number()
                    repeat(r.count()) { r.text() }
                    r.end()
                    Request(houseId, envelopeId, personId, personKeyId, machineId, targetId, offerId, taskType, dataDomain, dataAccess, params, budget, signedAt, expiresAt, hashes)
                }
                else -> throw NotSigned("a phone signs no '" + kind.take(40) + "'")
            }
        }
    }

    private class Reader(private val b: ByteArray) {
        private var at = 0
        fun count(): Int {
            if (at + 4 > b.size) throw NotSigned("what was to be signed ends in the middle")
            val n = ((b[at].toInt() and 0xff) shl 24) or ((b[at + 1].toInt() and 0xff) shl 16) or ((b[at + 2].toInt() and 0xff) shl 8) or (b[at + 3].toInt() and 0xff)
            at += 4
            if (n < 0 || n > b.size) throw NotSigned("what was to be signed is not written as it says") // no list is longer than everything
            return n
        }
        fun bytes(): ByteArray {
            val n = count()
            if (at + n > b.size) throw NotSigned("what was to be signed ends in the middle")
            return b.copyOfRange(at, at + n).also { at += n }
        }
        fun text(): String = bytes().decodeToString()
        fun number(): Long {
            if (at + 8 > b.size) throw NotSigned("what was to be signed ends in the middle")
            var n = 0L
            repeat(8) { n = (n shl 8) or (b[at++].toLong() and 0xff) }
            return n
        }
        fun version() { if (number() != VERSION) throw NotSigned("what was to be signed is of another version of the protocol") }
        fun end() { if (at != b.size) throw NotSigned("something follows what was to be signed") }
    }
}

/**
 * Something that this phone is to sign, with all by which it is told whether it may be.
 *
 * @property what  what the phone itself asked of the house just now, such as `mine` or `sign`
 * @property said  what it said with that
 * @property asked what it is to sign for that
 * @property me    who this phone is
 * @property now   this phone's clock
 */
class Question internal constructor(val what: String, val said: Map<String, String>, val asked: Asked, val me: Identity, val now: Long,
                                    internal val before: List<Asked> = emptyList(), internal val expected: Expected? = null, internal val target: String? = null)

/** Whether this phone signs what it was asked to. Asked once for each signature, before it is made. */
fun interface Signs {
    /** @return nothing if it may be signed, or why not */
    fun refuses(q: Question): String?

    companion object {
        /**
         * What a question becomes when the machine with the page carries it on to another machine in the phone's name.
         *
         * @param errand what is asked of that machine
         * @param own    what the phone may say with it, which is then carried word for word; nothing named means whatever it said
         * @param house  what the machine with the page says with it of its own, which a phone cannot check
         * @param always what must be in it, or it would be another errand of the same name
         * @param most   how many requests belong to one question that goes to one machine; nothing where several are asked
         */
        private class Carried(val errand: String, val own: Set<String>? = emptySet(), val house: Set<String> = emptySet(), val always: Set<String> = emptySet(), val most: Int? = null)

        /** Each question that is carried on, and so asks a signature. Any other needs none. */
        private val CARRIED = mapOf(
            "look" to Carried("hermod.look", most = 1),
            "mine" to Carried("hermod.mine", own = null, most = 1),
            // `pieces`: the phone wants to read the answer as it is written, and says so itself.
            "ask" to Carried("inference.chat", own = setOf("prompt", "system", "pieces")),
            "say" to Carried("program.say", own = setOf("text", "frame", "pieces"), most = 1),
            "used" to Carried("hermod.used", house = setOf("days")),
            "folders" to Carried("hermod.folders", own = setOf("device", "forget", "again")),
            "room" to Carried("hermod.room", own = setOf("key", "card", "close")),
            "pair" to Carried("hermod.pair.open", house = setOf("id", "kind", "name"), most = 1),
            "paired" to Carried("hermod.pair.look", house = setOf("id"), most = 1),
            "proposals" to Carried("hermod.proposals"),
            "decline" to Carried("hermod.decline", own = setOf("number", "done", "signed"), most = 1),
            // A machine that was told to brings itself up to date, or starts again, when somebody who was given that asks.
            "update" to Carried("hermod.update", own = setOf("all"), most = 1),
            "restart" to Carried("hermod.restart", most = 1),
            "told" to Carried("hermod.told"),
            "told-done" to Carried("hermod.told.done", own = setOf("id"), most = 1),
            "answer" to Carried("hermod.told.answer", own = setOf("id", "chosen", "at", "signature"), most = 1),
            // Which cameras and microphones of this person's a machine has, and who has them now. Under the same errand one
            // is borrowed, with its name: that is never signed here, because "mine" must be in it, and no name may be.
            "senses" to Carried("hermod.sense", house = setOf("mine", "who"), always = setOf("mine")),
        )
        /** The same, with the numbers by which a grant of one is checked. */
        private val SEEDS = Carried("hermod.sense", house = setOf("mine", "seeds"), always = setOf("mine"))

        /** What a question is carried on as. Some are only when the phone said a further word with them. */
        private fun carried(what: String, said: Map<String, String>): Carried? = when {
            what == "senses" && "give" in said -> SEEDS
            what == "gave" && "senses" in said -> SEEDS // to name what somebody gave of their own cameras
            else -> CARRIED[what]
        }

        /** Each machine is asked first how it is, and then the one that is meant is told what the phone said: that once, and never a second time. */
        private val LOOKS_FIRST = setOf("room", "folders")

        internal fun tooMany(what: String) = "That machine takes nothing yet: it may have just started. Try again in a minute. (A second request was to be signed for '$what', and this phone signs one)"

        /** Whether one request more would be one too many for this question. */
        private fun isTooMany(q: Question, asked: Asked.Request, carried: Carried): Boolean {
            val before = q.before.filterIsInstance<Asked.Request>()
            if (q.what in LOOKS_FIRST) return if (asked.params.isNotEmpty()) before.any { it.params.isNotEmpty() } else q.said["machine"].orEmpty().isNotEmpty() && before.isNotEmpty()
            return carried.most != null && before.size >= carried.most
        }

        /** A line for the house's list is signed only if it is one that the phone's person chose, and each of those once. */
        private fun refusesLine(q: Question, asked: Asked.Record): String? {
            val expected = q.expected ?: return "a line for the house list was to be signed, and nothing was chosen here that it belongs to"
            val left = expected.lines.toMutableList()
            for (b in q.before.filterIsInstance<Asked.Record>()) left.firstOrNull { it.differs(b, b.signedAt) == null }?.let { left.remove(it) }
            if (left.isEmpty()) return "more was to be signed than was chosen: that is signed already"
            val why = left.map { it to (it.differs(asked, q.now) ?: return null) }
            return (why.firstOrNull { it.first.type == asked.type } ?: why.first()).second
        }
        /** The model of somebody's phone, as their private data: a person's id, and digits of the phone's key. */
        private val A_PHONE = Regex("[0-9a-f]{64}/phone-[0-9a-f]{16}")

        /**
         * A request says which private data it touches, and the machine with the page could name any. Only a question to
         * a model names some: the model of a phone is asked for as its person's, to read. Whose phone, the phone that
         * asks cannot check, and need not: the machine that lends for it lets in only whom that person gave it to.
         */
        private fun touchesOnly(what: String, asked: Asked.Request): Boolean =
            asked.dataDomain == "none" && asked.dataAccess == "none" || what == "ask" && asked.dataAccess == "read" && A_PHONE.matches(asked.dataDomain)

        /** Which machine a question is for, or which program, is said by its name and is not carried on: the request goes there. */
        private val WHERE = setOf("machine", "program")
        /** As long as a request lives, by the protocol. */
        private const val LIVES = 2 * 60 * 1000L

        /**
         * Signs only what belongs to what was asked: a record only when the phone said `sign`, in this house, with this
         * key and in this person's name, and only if it is what that person chose; a request only for something that is
         * carried, from this machine, for this person and key, dated now, no longer-lived than a request may be, and no
         * more of them than the question needs. A phone always asks this one; an app may put its own beside it.
         */
        val careful = Signs { q ->
            val what = q.what; val said = q.said; val me = q.me
            when (val asked = q.asked) {
                is Asked.Record -> when {
                    what != "sign" -> "a line for the house list was to be signed, and nothing of the kind was asked"
                    asked.houseId != me.house -> "that is for another house"
                    asked.signerId != me.key || asked.inNameOf != me.person -> "that would be signed in another's name"
                    else -> refusesLine(q, asked)
                }
                // The machine with the page could ask for anything under any question: a room opened with a key of its
                // own, a card kept, a folder given to another device. So a request is signed only if it is the errand
                // that this question becomes, and says nothing but what the phone said itself, word for word, and what
                // the machine with the page is known to add.
                is Asked.Request -> when (val carried = carried(what, said)) {
                    null -> "a request to a machine was to be signed, and '$what' needs none"
                    else -> when {
                        asked.taskType != carried.errand -> "something other was to be signed than what '$what' asks for"
                        asked.params.any { name -> name !in carried.house && (name in WHERE || carried.own?.contains(name) == false) } -> "more was to be signed than '$what' says"
                        asked.params.any { name -> name !in carried.house && said[name]?.let { asked.says(name, it) } != true } -> "what was to be signed is not what this phone said"
                        !asked.params.containsAll(carried.always) -> "something other was to be signed than what '$what' asks for"
                        what == "ask" && said["tokens"]?.toLongOrNull()?.let { asked.tokenBudget > it } == true -> "more tokens were to be signed for than this phone said"
                        !touchesOnly(what, asked) -> "private data was to be touched that '$what' does not ask for"
                        asked.houseId != me.house -> "that is for another house"
                        asked.personId != me.person || asked.personKeyId != me.key -> "that would be asked in another's name"
                        asked.machineId != me.machine -> "that would be sent by another machine than the one with the page"
                        asked.expiresAt - asked.signedAt > LIVES || asked.expiresAt < asked.signedAt -> "that would be good for longer than a request may be"
                        abs(asked.signedAt - q.now) > Line.APART -> "that would be a request of another time than now"
                        // Which machine was named, the phone has looked up in the house's list, and the request says to which it goes.
                        said["machine"].orEmpty().isNotEmpty() && q.target == null -> "this phone has not looked up which machine that is"
                        q.target != null && asked.targetId != q.target -> "that would be asked of another machine than was named"
                        isTooMany(q, asked, carried) -> tooMany(what)
                        else -> null
                    }
                }
            }
        }
    }
}
