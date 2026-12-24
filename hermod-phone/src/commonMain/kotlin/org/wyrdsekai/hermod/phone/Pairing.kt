package org.wyrdsekai.hermod.phone

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * What a QR code of the house leads to, as the machine with the page tells it before anything is answered.
 *
 * @property kind `phone` for a further phone of somebody who is in the house, `person` for somebody new, `confirm` where the house asks whether this is the phone of somebody who is in it already
 * @property name for somebody new, the name that they were invited under; else whom the house asks for
 * @property isForAnApp whether the picture is one that no browser opens. Somebody who joins by one is confirmed from the beginning
 * @property house the name of the house, and [houseId] its id
 * @property machineId the machine that serves the page
 * @property personId who showed the code, and [person] their name
 */
class Slot internal constructor(val id: String, internal val code: String, val kind: String, val name: String, val house: String, val houseId: String,
                                val machineId: String, val personId: String, val person: String, val isForAnApp: Boolean = false) {
    /** Who invites somebody new, and as whom. A picture for an app can be drawn by anybody who invites: it is no proof, and the app looks afterwards. */
    val invites: String get() = (if (isForAnApp) "This picture says that the house itself invites you, as " else "$person invites you, as ") + name + "." + if (isForAnApp) " When you are in, this app says whether it has confirmed you." else ""
}

/**
 * A phone becomes a phone of a house: it reads the code that somebody of the house shows, makes a key that it never
 * gives away, and says that the key is theirs. Somebody at a computer then signs for it, or the person on a phone
 * that is theirs already.
 *
 * The code itself never travels: the machine with the page is asked by the hash of it, and the answer is sealed with
 * it. So whoever only listens, or serves the page, cannot put a key of their own in this phone's place.
 */
object Pairing {

    private const val CODE = "([A-Za-z0-9_-]{22})(?:\\.([A-Za-z0-9_-]{43}))?"
    private val END = Regex(CODE)
    private val LINK = Regex("(https://.*#)?$CODE")
    /** What only an app reads: no browser opens it, so no page that the machine with the page wrote ever has the code. */
    private val PICTURE = Regex("hermod:(invite|confirm):((?:[A-Za-z0-9.-]+|\\[[0-9A-Fa-f:.]+])(?::[0-9]{1,5})?)/([0-9a-f]{64})#$CODE")
    internal const val INVITE = "invite"
    internal const val CONFIRM = "confirm"

    /** Which of the two pictures for an app that is, by the picture itself; empty where it is none. */
    internal fun kind(text: String): String = PICTURE.matchEntire(text.trim())?.groupValues?.get(1).orEmpty()

    /** The house whose screen showed such a picture: it says so itself, and the machine with the page is not asked. */
    internal fun house(text: String): String = PICTURE.matchEntire(text.trim())?.groupValues?.get(3).orEmpty()

    /**
     * For a phone that is in no house yet: a picture that asks somebody of the house for their own phone is no invitation, and is said to be what it is before anything else.
     */
    @Throws(Exception::class)
    fun toJoin(text: String): String {
        if (kind(text) == CONFIRM) throw IllegalArgumentException("This picture is for a phone that is in the house already. Scan it with the one with which you joined")
        return text
    }

    internal fun isLink(text: String): Boolean = LINK.matches(text.trim())

    /**
     * A link that somebody typed, or that another app handed over. A picture that is for an app alone is taken from this phone's
     * own camera and from nowhere else: its code stood on one screen, and whatever wrote it down since could be anybody.
     */
    @Throws(Exception::class)
    fun typed(link: String): String {
        if (link.trim().startsWith("hermod:")) throw IllegalArgumentException("That picture is scanned with the camera, in this app, from the screen that shows it")
        return link
    }

    private fun end(link: String): List<String> {
        val t = link.trim()
        if (t.startsWith("hermod:")) return PICTURE.matchEntire(t)?.groupValues?.drop(4) ?: throw IllegalArgumentException(not(link))
        return END.matchEntire(t.substringAfterLast('#'))?.groupValues?.drop(1) ?: throw IllegalArgumentException(not(link))
    }

    /** Somebody read another code than one that lets a phone in, such as the one that another phone shows of its key. */
    private fun not(link: String) = if (link.trim().startsWith("hermod:")) "that is " + Codes.what(link) + ", and lets nobody in" else "that is no code of a house: it is the end of the link in the QR code"

    /** The code in a link as the QR code holds it, `https://…/#<code>` or `https://…/#<code>.<print>`, or the code by itself. */
    @Throws(Exception::class)
    fun code(link: String): String = end(link)[0]

    /**
     * By what the house is known at first sight, where the link says it: the print of the authority that the machine
     * with the page shows at that address. It comes from the screen of whoever showed the code, so nobody between the
     * phone and the house can have put it there. Nothing for a page under a name that everybody believes, and for a
     * house that does not say it yet.
     */
    @Throws(Exception::class)
    fun print(link: String): String? = end(link)[1].ifEmpty { null }

    /** Where the page is, as the link begins: `https://10.0.0.2:4243`. */
    @Throws(Exception::class)
    fun base(link: String): String {
        PICTURE.matchEntire(link.trim())?.let { return "https://" + it.groupValues[2] }
        val base = link.trim().substringBefore('#').trimEnd('/')
        if (!base.startsWith("https://")) throw IllegalArgumentException(if (base.startsWith("hermod:")) not(link) else "that is no link of a house")
        return base
    }

    /** What an authority is known by in a link: its SHA-256, in the letters that a link may hold. */
    fun printOf(authority: ByteArray): String = Bytes.forALink(Sha256.of(authority))

    /** Under what the machine with the page knows a code, which is not the code. */
    fun idOf(code: String): String = Bytes.hex(Sha256.of(("hermod pairing $code").encodeToByteArray()))

    /** The same for a picture by which somebody is confirmed. It is another, so that no code is good for both. */
    fun idToConfirm(code: String): String = Bytes.hex(Sha256.of(("hermod confirming $code").encodeToByteArray()))

    /**
     * Ask what a code leads to. Nothing is answered yet, and nothing is used up.
     *
     * @throws Refused if the code is good no more
     */
    @Throws(Exception::class)
    fun look(transport: Transport, link: String): Slot {
        val code = code(link)
        val picture = kind(link)
        val id = if (picture == CONFIRM) idToConfirm(code) else idOf(code)
        // Of a picture for confirming that the house does not know, its person is told what that can mean.
        val p = try { said(transport.post("/pairing", buildJsonObject { put("id", id) }.toString())) } catch (e: Refused) { throw if (picture == CONFIRM) Refused(Confirming.late(e)) else e }
        fun text(name: String) = p[name]?.jsonPrimitive?.content ?: ""
        val slot = Slot(id, code, text("kind"), text("name"), text("house"), text("houseId"), text("machineId"), text("personId"), text("person"), picture.isNotEmpty())
        if (slot.kind != "phone" && slot.kind != "person" && slot.kind != "confirm" || !Ids.isId(slot.houseId) || !Ids.isId(slot.machineId) || !Ids.isId(slot.personId)) throw Unreachable("what the machine with the page said of that code is not understood")
        // What it is for says the picture, which stood on the screen of somebody of the house, and not the machine in between.
        val wanted = when (picture) { INVITE -> listOf("person"); CONFIRM -> listOf("confirm"); else -> listOf("phone", "person") }
        if (slot.kind !in wanted) throw Refused("the machine with the page says that this picture is for something else than the picture itself says. Do not go on, and tell whoever looks after the house")
        // And of which house it is. Else somebody new could be shown a house of that machine's own making.
        if (picture.isNotEmpty() && slot.houseId != house(link)) throw Refused("the machine with the page says another house than the picture does. Do not go on, and tell whoever looks after the house")
        return slot
    }

    /**
     * Answer the code with this phone's key: a further phone of somebody who is in the house. After it, somebody has to
     * sign: until then the house does not know the phone, and [Phone.isKnown] says so.
     *
     * @param key  a key that was made for this and has never been shown to a house: one that a house has heard of is refused
     * @param name what the phone is called among its person's phones, such as "Kim's phone"
     * @throws Refused if the code is good no more, or another phone has used it
     */
    @Throws(Exception::class)
    fun answer(transport: Transport, slot: Slot, key: PhoneKey, name: String): Identity {
        if (slot.kind != "phone") throw IllegalArgumentException("that code is an invitation for somebody new: their key follows from the words that they write down first")
        val called = name.trim()
        if (called.isEmpty() || called.length > 60 || called.any { it.isISOControl() } || !Bytes.isWhole(called)) throw IllegalArgumentException("a phone is called by a name of up to 60 letters")
        return answered(transport, slot, key, slot.personId, called, first = false)
    }

    /**
     * Answer an invitation: somebody new, whose only device this phone is. They are called what they were invited as,
     * and are their own person: their id is that of their key. Whoever invited them signs for it.
     *
     * @param who from [NewPerson.make], after they have written their words down
     */
    @Throws(Exception::class)
    fun answer(transport: Transport, slot: Slot, who: NewPerson): Identity {
        if (slot.kind != "person") throw IllegalArgumentException("that code is for a further phone of somebody who is in the house, and no invitation")
        return answered(transport, slot, who.key, Ids.of(who.key.spki), slot.name, first = true)
    }

    /**
     * Who this phone would be by that invitation. For when the answer was refused: it may have been taken all the same, or somebody
     * else's was, and the phone goes on looking whether the house knows it.
     */
    fun wouldBe(slot: Slot, who: NewPerson): Identity = Ids.of(who.key.spki).let { Identity(it, it, slot.houseId, slot.machineId, true) }

    private fun answered(transport: Transport, slot: Slot, key: PhoneKey, person: String, called: String, first: Boolean): Identity {
        val proof = key.sign(Bytes.joined(Bytes.text("hermod/3"), Bytes.text("this key belongs to"), Bytes.text(person)))
        // Sealed with the code as it is written, which only this phone and whoever showed it know.
        val seal = Sha256.hmac(slot.code.encodeToByteArray(), Bytes.joined(key.spki, byteArrayOf(0), called.encodeToByteArray()))
        said(transport.post("/pair", buildJsonObject {
            put("id", slot.id); put("key", Bytes.base64(key.spki)); put("name", called); put("seal", Bytes.base64(seal)); put("proof", Bytes.base64(proof))
        }.toString()))
        return Identity(person, Ids.of(key.spki), slot.houseId, slot.machineId, first)
    }

    /**
     * Somebody who was let in with only a phone has another phone now, and their paper. Who they are follows from the
     * words; whether the house knows them, [Phone.isKnown] says afterwards.
     *
     * @param typed the 24 words as they typed them
     * @param list  from [Words.list]
     * @return who they are to the house at this address, and their key
     * @throws IllegalArgumentException if a word is wrong, or these are the words of the house itself
     */
    @Throws(Exception::class)
    fun back(transport: Transport, typed: String, list: List<String>, keys: KeyMaker): Pair<Identity, PhoneKey> {
        val root = Words.root(typed, list)
        val about = said(transport.post("/about", "{}"))
        val houseId = about["houseId"]?.jsonPrimitive?.content ?: ""
        val machineId = about["machineId"]?.jsonPrimitive?.content ?: ""
        if (!Ids.isId(houseId) || !Ids.isId(machineId)) throw Unreachable("what the machine with the page said of itself is not understood")
        if (Words.areOfTheHouse(root, keys, houseId)) throw IllegalArgumentException("These are the words of the house itself. They do not belong in a phone")
        val key = Words.person(root, keys)
        val id = Ids.of(key.spki)
        return Identity(id, id, houseId, machineId, first = true, back = true) to key
    }

    internal fun said(reply: Reply): JsonObject {
        val o = try { Json.parseToJsonElement(reply.body).jsonObject } catch (e: Exception) { throw Unreachable("what came from the machine with the page is not understood (" + reply.status + ")") }
        o["error"]?.let { throw Refused(it.jsonPrimitive.content) }
        if (reply.status !in 200..299) throw Unreachable("the machine with the page answered with " + reply.status)
        return o
    }
}
