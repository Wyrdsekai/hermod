package org.wyrdsekai.hermod.phone

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * A phone of a house. It asks the machine that serves the page, and signs each question itself: the house, the
 * machine, who it is, the moment, a number used once, and what is asked. What the house then wants signed along the
 * way, it reads first ([Signs]).
 *
 * One at a time: an app that asks from several places keeps them in a row.
 *
 * @param identity who this phone is, from [Pairing.answer]
 * @param key      its key
 * @param transport the way to the machine with the page
 * @param now      this phone's clock, in milliseconds since 1970; the house refuses one that is wrong by more than two minutes
 * @param random   so many bytes that nobody can guess
 * @param pause    wait so many milliseconds
 * @param signs    what an app has to say to something that is to be signed, beside the library's own rules ([Signs.careful]), which always hold
 */
class Phone(val identity: Identity, private val key: PhoneKey, private val transport: Transport, internal val now: () -> Long, private val random: (Int) -> ByteArray,
            private val pause: (Long) -> Unit, private val signs: Signs = Signs { null }) {

    /** What an app shows while this phone waits before it asks the same once more. */
    fun interface Waits { fun says(text: String) }

    /** Told each time before the phone waits; on whatever thread something was asked on. */
    var waits: Waits = Waits { }

    init {
        require(Ids.of(key.spki) == identity.key) { "that is not the key of this phone" }
    }

    /** Whether the key that this phone signs with is its person's first one: worked out from the key, and not from what it was told. */
    internal val isOfItsPerson: Boolean get() = Ids.of(key.spki) == identity.person

    /** This phone's answer to a picture for confirming: [Confirming.answer] with the key that it signs with. */
    internal fun answer(transport: Transport, slot: Slot) = Confirming.answer(transport, slot, identity, key)
    internal fun check(slot: Slot) = Confirming.cannot(slot, identity, key.spki)?.let { throw NotSigned(it) }

    /**
     * Ask something of the house.
     *
     * @param what such as `me`, `status`, `mine`, `sign`
     * @param args what it is asked with; an option that counts by being there is given with any value
     * @return the answer, as the text of a JSON object
     * @throws Refused     if the house says no
     * @throws NotSigned   if the phone was asked to sign what does not belong to this
     * @throws Unreachable if the machine with the page is not reached
     */
    @Throws(Exception::class)
    fun call(what: String, args: Map<String, String> = emptyMap()): String = call(what, args) { }

    /**
     * Ask something of the house, and read the answer as it is written. The phone asks for that itself, by saying
     * `pieces` with what it asks (`ask` and `say` take it); the house then gives what was written since the phone
     * last asked, a few words at a time. The answer that is returned at the end is the whole, and is what counts:
     * show it in the place of what was read along.
     *
     * @param more takes what was written since it was last called, in order; on whatever thread this was called on
     */
    @Throws(Exception::class)
    fun call(what: String, args: Map<String, String>, more: (String) -> Unit): String = call(what, args, null, null, more)

    /**
     * A machine that has just started takes nothing for half a minute, and the machine with the page then wants another
     * request signed for the same question. One question is one request: so the phone asks the question itself once more,
     * with a signature of its own, a few times and no longer than that half minute takes.
     *
     * @param expected the lines for the house's list that belong to this; without them none is signed
     * @param target   the id of the machine that is named in what is said, as the house's list has it ([Giving.call])
     */
    internal fun call(what: String, args: Map<String, String>, expected: Expected?, target: String?, more: (String) -> Unit): String {
        for (n in 1..AGAIN) {
            try { return once(what, args, expected, target, more) } catch (e: AskAnew) {
                // The first signature may have been used all the same. What must not happen twice, its person asks for again.
                if (what in ONCE) throw SignedAlready("That machine may have just started, and wants to be asked again. What this phone signed may count all the same: look first whether it was done, and tap again if not")
                waits.says("That machine takes nothing yet: it may have just started. This phone asks it again in a few seconds, for half a minute (" + n + " of " + AGAIN + ")")
                pause(AFTER)
            }
        }
        return once(what, args, expected, target, more)
    }

    private fun once(what: String, args: Map<String, String>, expected: Expected?, target: String?, more: (String) -> Unit): String {
        if (!Bytes.isWhole(what) || args.any { !Bytes.isWhole(it.key) || !Bytes.isWhole(it.value) }) throw IllegalArgumentException("that text cannot be sent as it is")
        // The arguments are signed as the text that is sent, so the house hashes the very bytes that this did.
        val a = buildJsonObject { for ((name, value) in args) put(name, value) }.toString()
        val at = now()
        val nonce = Bytes.hex(random(16))
        val signature = key.sign(callBytes(identity, at, nonce, what, a))
        var reply = Pairing.said(transport.post("/call", buildJsonObject {
            put("person", identity.person); put("key", identity.key); put("what", what); put("args", a); put("at", at); put("nonce", nonce); put("signature", Bytes.base64(signature))
        }.toString()))
        var same: ByteArray? = null
        var times = 0
        val before = mutableListOf<Asked>()
        while (true) {
            reply["more"]?.jsonPrimitive?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }?.let(more)
            reply["data"]?.let {
                val text = it.toString()
                if (what == "me" && transport is FailoverTransport) {
                    val fresh = Endpoint.fromMe(text)
                    if (fresh.isNotEmpty()) transport.update(fresh)
                }
                return text
            }
            val talk = reply["talk"]?.jsonPrimitive?.content ?: throw Unreachable("what came from the machine with the page is not understood")
            val toSign = reply["sign"]?.jsonPrimitive?.content
            val next = if (toSign == null) buildJsonObject { put("talk", talk) } else {
                val bytes = try { Bytes.fromBase64(toSign) } catch (e: IllegalArgumentException) { throw NotSigned("what was to be signed did not come whole") }
                // The same bytes again mean that the signature was not taken. Twice is the house being slow; more is something else.
                times = if (same != null && same.contentEquals(bytes)) times + 1 else 0
                same = bytes
                if (times > 3) throw Unreachable("the machine with the page does not take what this phone signs")
                if (times == 0) { // the same bytes once more are the same yes
                    val asked = Asked.read(bytes)
                    val q = Question(what, args, asked, identity, now(), before.toList(), expected, target)
                    (Signs.careful.refuses(q) ?: signs.refuses(q))?.let { throw if (it == Signs.tooMany(what)) AskAnew(it) else NotSigned(it) }
                    before += asked
                    if (asked is Asked.Record) expected?.signed?.invoke(asked)
                }
                val made = key.sign(bytes)
                buildJsonObject { put("talk", talk); put("signature", Bytes.base64(made)) }
            }
            reply = again { Pairing.said(transport.post("/talk", next.toString())) }
        }
    }

    /**
     * Answer a question that a program of the house asked this phone's person, in the program's own words. The phone
     * signs what it showed: those words, the answers that were offered and the one chosen, with the moment. The
     * program is handed that, and checks it against this phone's key. Nothing in the house changes by it.
     *
     * Give it what `told` said of the question, as it was shown: an answer to other words than were shown is none.
     *
     * @param machine   the machine on which the question waits, by its name, and [target] its id
     * @param id        the question's id
     * @param programId who asks
     * @param words     the question, as it was shown
     * @param answers   the answers that were offered, in their order
     * @param chosen    the one of them that the person chose
     * @return what the house said, as the text of a JSON object
     */
    internal fun answer(machine: String, target: String, id: String, programId: String, words: String, answers: List<String>, chosen: String): String {
        if (chosen !in answers) throw IllegalArgumentException("that is not one of the answers")
        val at = now()
        val signature = key.sign(answerBytes(identity, programId, id, words, answers, chosen, at))
        return call("answer", mapOf("machine" to machine, "id" to id, "chosen" to chosen, "at" to at.toString(), "signature" to Bytes.base64(signature)), null, target) { }
    }

    /** Whether the house knows this phone now. It does not before somebody has signed for it, and no more once it was removed or its person put out. */
    @Throws(Exception::class)
    fun isKnown(): Boolean = try { call("me"); true } catch (e: Refused) { if (e.message.orEmpty().contains("does not know this phone")) false else throw e }

    /** What was begun is asked for again when the way was lost for a moment: the house keeps an answer for two minutes. */
    private fun <T> again(ask: () -> T): T {
        var last: Unreachable? = null
        repeat(10) {
            try { return ask() } catch (e: Unreachable) { last = e; pause(2000) }
        }
        throw last!!
    }

    companion object {
        /** So often it asks once more, and so long it waits before each: a little over half a minute together, with what each question takes. */
        internal const val AGAIN = 5
        private const val AFTER = 6000L
        /** What does something each time it is asked. All else is the same done twice, or only looks. */
        private val ONCE = setOf("restart", "update", "say")

        /** The bytes that a question is signed over. */
        internal fun callBytes(me: Identity, at: Long, nonce: String, what: String, args: String): ByteArray = Bytes.joined(
            Bytes.text("hermod/3"), Bytes.text("page"), Bytes.text(me.house), Bytes.text(me.machine), Bytes.text(me.person), Bytes.text(me.key),
            Bytes.number(at), Bytes.text(nonce), Bytes.text(what), Bytes.field(Sha256.of(args.encodeToByteArray())))

        /** The bytes that an answer to a program's question is signed over: in the usual form, so that they can be taken for nothing else. */
        internal fun answerBytes(me: Identity, programId: String, id: String, words: String, answers: List<String>, chosen: String, at: Long): ByteArray = Bytes.joined(
            Bytes.text("hermod/3"), Bytes.text("answer"), Bytes.text(me.house), Bytes.text(programId), Bytes.text(me.person), Bytes.text(me.key),
            Bytes.text(id), Bytes.text(words), Bytes.text(answers.joinToString("\n")), Bytes.text(chosen), Bytes.number(at))
    }
}
