@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.wyrdsekai.hermod.phone

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSThread
import platform.Foundation.create
import platform.Foundation.timeIntervalSince1970
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault
import platform.posix.memcpy

// What an iPhone brings: its own code makes the key, holds it and reaches the page, and hands those in here. Everything
// that the protocol says stays in the common code. Bytes go across as the iPhone's own kind, and nothing that is handed
// in throws: where a machine is not reached, nothing is given back.

/** Bytes as an iPhone's own code has them. */
fun ByteArray.asData(): NSData = if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

/** And back. */
fun NSData.asBytes(): ByteArray = ByteArray(length.toInt()).also { out -> if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), bytes, length) } }

/**
 * A key that the iPhone's own code holds.
 *
 * @param spki  its public half, the 44 bytes in which keys travel
 * @param signs an Ed25519 signature of exactly these bytes
 */
class HeldKey(spki: NSData, private val signs: (NSData) -> NSData) : PhoneKey {
    override val spki: ByteArray = spki.asBytes()
    override fun sign(message: ByteArray): ByteArray = signs(message.asData()).asBytes()
}

/** Whatever makes keys on the iPhone. */
class HeldKeys(private val makes: () -> PhoneKey, private val follows: (NSData) -> PhoneKey) : KeyMaker {
    override fun fresh(): PhoneKey = makes()
    override fun fromSeed(seed: ByteArray): PhoneKey = follows(seed.asData())
}

/** How the iPhone's own code looks at a signature: under this key, of this message, this signature. */
class HeldChecks(private val looks: (NSData, NSData, NSData) -> Boolean) : Checks {
    override fun isGood(spki: ByteArray, message: ByteArray, signature: ByteArray): Boolean = looks(spki.asData(), message.asData(), signature.asData())
}

/** The way to the page, by the iPhone's own code for the network. It gives nothing back where the machine was not reached. */
class HeldTransport(private val posts: (String, String) -> Reply?) : Transport {
    override fun post(path: String, json: String): Reply = posts(path, json) ?: throw Unreachable("the machine with the page was not reached")
}

/** A transport that switches between the house's known page URLs (home LAN and outside) automatically. */
fun failoverTransport(
    endpoints: List<Endpoint>,
    connect: (Endpoint) -> Transport,
    onUpdated: (List<Endpoint>) -> Unit,
    preferredBase: String? = null,
    onReached: (Endpoint) -> Unit = {},
): FailoverTransport = FailoverTransport(endpoints, connect, onUpdated, preferredBase, onReached)

private fun chance(n: Int): ByteArray = ByteArray(n).also { out ->
    if (n > 0) out.usePinned { check(SecRandomCopyBytes(kSecRandomDefault, n.toULong(), it.addressOf(0)) == 0) { "this phone gives no chance" } }
}

/** A phone of a house, with the iPhone's clock and its chance. */
fun phone(identity: Identity, key: PhoneKey, transport: Transport, signs: Signs): Phone =
    Phone(identity, key, transport, now = { (NSDate().timeIntervalSince1970 * 1000).toLong() }, random = ::chance, pause = { ms -> NSThread.sleepForTimeInterval(ms / 1000.0) }, signs = signs)

/** Somebody new, with words made of the iPhone's chance. */
@Throws(Exception::class)
fun somebodyNew(keys: KeyMaker, list: List<String>): NewPerson = NewPerson.make(::chance, keys, list)

/**
 * What the iPhone's own model said, or why it could not.
 *
 * @param tokens how many it read and wrote together, or below zero if the system does not say
 */
class Told(val text: String?, val tokens: Long, val failed: String?)

/** The model that the iPhone has, by its own code. Like everything that is handed in here, it throws nothing: it tells. */
class HeldModel(override val name: String, private val answers: (String, String, Int) -> Told) : PhoneModel {
    override fun answer(system: String, prompt: String, mostTokens: Int): Answered {
        val told = answers(system, prompt, mostTokens)
        return Answered(told.text ?: throw IllegalStateException(told.failed ?: "the phone's model failed"), told.tokens)
    }
}

/**
 * One round of lending, said in a word that an iPhone's code reads without catching anything: `answered`, `nothing`,
 * `unreached` when the machine with the page is not reached, or `refused: ` and why, when the house says no.
 */
fun lendRound(lending: Lending): String = try {
    if (lending.round()) "answered" else "nothing"
} catch (e: Refused) {
    "refused: " + (e.message ?: "the house said no")
} catch (e: Exception) {
    "unreached"
}

/** Say that the phone lends no more. The house notices by itself, within a minute, if this does not reach it. */
fun lendStop(lending: Lending) { try { lending.stop() } catch (e: Exception) { } }

/**
 * Ask, and read the answer as it is written: `more` is handed what was written since it was last called. It gives a
 * text back, any text, because that is what an iPhone's own code can hand in here without ado.
 */
@Throws(Exception::class)
fun callReading(phone: Phone, what: String, args: Map<String, String>, more: (String) -> String): String = phone.call(what, args) { more(it) }

/** Whether the library said no to what somebody chose, such as an hour that is none; the house was not asked then. */
fun isOfWhatWasChosen(thrown: Any?): Boolean = thrown is IllegalArgumentException

/** What an authority is known by in a link. */
fun printOf(authority: NSData): String = Pairing.printOf(authority.asBytes())

/** The lines of a change, or the names in a request, as text for a screen. */
fun inWords(asked: Asked): String = when (asked) {
    is Asked.Record -> "a line for the house list, a " + asked.type + " (" + asked.body.keys.joinToString(", ") + ")"
    is Asked.Request -> "a request to a machine of the house: " + asked.taskType + (if (asked.params.isEmpty()) "" else ", with " + asked.params.joinToString(", "))
}
