package org.wyrdsekai.hermod.phone

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What an app shows before it answers a picture of `hermod confirm`.
 *
 * @property says what is asked, or why this phone cannot answer
 * @property yes   what its person says to answer; empty where this phone cannot
 */
class Asking internal constructor(val says: String, val yes: String) {
    val isAnswerable: Boolean get() = yes.isNotEmpty()
}

/**
 * What a phone has seen of whether the house confirmed its person, each in a line by the house's own key ([Giving.looks]).
 *
 * @property name the name in that line
 * @property day  on which day the house signed it, by its own clock, in words
 */
class Seen internal constructor(internal val what: What, internal val name: String, internal val day: String) {
    internal enum class What {
        /** This phone's own key, and after its answer where it gave one. */
        CONFIRMED,
        /** This phone's own key, before its answer: the house may have taken that back since. */
        CONFIRMED_BEFORE,
        /** Another key, by the very name of this person or the one that the picture asked for. In a line from after this phone's answer: then that one was confirmed in its place, unless both are the same person's. */
        ANOTHER,
        /** Another key, by a name that is only like it: it can be somebody honest. */
        ALIKE,
        /** Another key by this very name, in a line that is no answer to a picture: perhaps the phone that this person had before. Only they know, so they are asked. */
        OLDER,
        /** Nothing, which proves nothing. */
        NOTHING
    }

    val isConfirmed: Boolean get() = what == What.CONFIRMED

    /** Whether there is no reason to look on. */
    val isSettled: Boolean get() = what == What.CONFIRMED || what == What.ANOTHER || what == What.ALIKE
}

/**
 * The house confirms somebody: whoever has its key has a picture shown on their computer, and the phone with which that
 * person joined answers it with the person's own first key. The computer looks for itself whether that is right. Nobody
 * compares anything, and the machine with the page only passes the answer on. PROTOCOL.md §8, "Confirming somebody".
 */
object Confirming {

    /** How somebody is confirmed, for whoever looks for it in an app. */
    const val HOW = "A camera or a microphone is given only to somebody whom the house itself has confirmed. No app can do that. At the computer with the key of the house, somebody types hermod confirm and that person's name, and it shows a picture. " +
        "That person scans it with this app, on the phone with which they joined, and taps yes. That is all."

    /** Where the house was not reached. */
    val NOTHING = Seen(Seen.What.NOTHING, "", "")

    /** After the answer, while nothing is there yet. */
    const val WAITS = "This phone has answered. It is not confirmed yet: whoever showed the picture types the passphrase now. This phone looks again every few seconds."

    const val WAITS_HEADING = "Not confirmed yet"
    const val REFUSED_HEADING = "Another may have been first"

    /** The answer was not taken, after the yes: that may be the only sign that somebody else answered. The machine with the page could also word it otherwise, or say nothing. */
    internal fun refused(e: Refused): String = late(e) + " This phone goes on looking whether it is confirmed."

    /** The same where the picture is not known at all, and before anything was asked of its person. */
    internal fun late(e: Refused): String = "Another phone or computer may have answered this picture before yours. If you did not do that yourself, tell whoever has the passphrase of the house not to type it. " +
        "The picture can also have run out: it is good for ten minutes. What the house said: " + plain(e.message.orEmpty()) + "."

    /** The same for somebody new, who is not in the house yet and cannot read its list. */
    fun invitationRefused(e: Refused): String = "Another phone may have used this invitation before yours. If you did not do that yourself, tell whoever invited you not to sign for it. What the house said: " + plain(e.message.orEmpty()) + ". This phone waits all the same. " +
        "If the invitation had only run out, forget this house and scan a new one. The words that you wrote down are then good for nothing."

    /** While somebody new waits: the long wait is the only other sign that they get. */
    const val STILL_WAITING = "If the computer says that a phone has answered, or that you are in, and this phone still waits, another phone answered. Then tell whoever invited you."

    /**
     * What an app says after the answer, once it has looked: the heading, and what goes below.
     *
     * No sentence sends anybody to take something back or to end a key. Of another key it asks whose that is, because one person
     * can have two: one here and one in an account on a computer. What is to be done says the computer. That nothing was seen
     * proves nothing: a phone can be offline, and the machine with the page can keep the list back.
     */
    fun heading(seen: Seen): String = when (seen.what) {
        Seen.What.CONFIRMED -> "Confirmed by the house"
        Seen.What.ANOTHER -> "Another phone or computer was confirmed"
        Seen.What.ALIKE -> "Somebody with a name like yours"
        else -> WAITS_HEADING
    }

    fun says(seen: Seen): String = when (seen.what) {
        Seen.What.CONFIRMED -> line(seen) + " This phone has read that itself, in a line signed by the key of the house."
        Seen.What.NOTHING -> "This phone has not seen yet that the house has confirmed it. It may be offline, or may not have been shown the list of the house. Look again in a while."
        else -> line(seen)
    }

    /** The words that whoever typed the passphrase waits for stand in the first of these, and nowhere else about this phone's person. */
    private fun line(seen: Seen): String {
        val on = "on " + seen.day
        return when (seen.what) {
            Seen.What.CONFIRMED -> "Confirmed by the house, as " + seen.name + ", " + on + "."
            Seen.What.CONFIRMED_BEFORE -> "The house had confirmed this phone before, as " + seen.name + ", " + on + ". Since it answered a picture this phone has seen nothing newer, and it cannot see whether the old word still counts. Look again in a while."
            Seen.What.ANOTHER -> on.replaceFirstChar { it.uppercase() } + " the house confirmed another phone or computer as " + seen.name + ". If that one is your own, all is well. If it is not, tell whoever has the passphrase of the house now."
            Seen.What.ALIKE -> on.replaceFirstChar { it.uppercase() } + " the house confirmed somebody as " + seen.name + ", whose name looks like yours. If that is not somebody you know, tell whoever looks after the house."
            Seen.What.OLDER -> on.replaceFirstChar { it.uppercase() } + " the house confirmed another phone or computer as " + seen.name + ". If that one is your own and you still have it, all is well. If you lost it, or never had another, tell whoever has the passphrase of the house."
            Seen.What.NOTHING -> ""
        }
    }

    private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    /** The day of a moment by the clock of the house, such as `3 March 2027`: whoever has the passphrase reads the same day at the computer. Where the phone does not know that clock, it says by which one it counts. */
    internal fun day(at: Long, zone: String): String {
        val there = dayIn(zone, at)
        val (year, month, day) = (there ?: kotlin.time.Instant.fromEpochMilliseconds(at).toString().substringBefore('T')).split("-").map { it.toInt() }
        return "$day " + MONTHS[month - 1] + " $year" + if (there == null) " by the clock of Greenwich" else ""
    }

    /** What an app says of this on its first screen, to whoever joined with this phone; empty on a further one. */
    fun standing(me: Identity, key: ByteArray, seen: Seen): String = when {
        Ids.of(key) != me.person -> ""
        seen.what != Seen.What.NOTHING -> line(seen)
        me.back == false -> "This phone has not seen that the house has confirmed you, and until it has you can be given no camera and no microphone. It is one scan, and worth doing before a phone is lost. At the computer with the key of the house: hermod confirm <your name>"
        else -> "This phone has not seen that the house has confirmed you, and until it has you can be given no camera and no microphone. Its key may have come back by 24 words. If the house had confirmed you with that key before, one scan is enough: hermod confirm <your name>. Else it takes a new invitation: hermod invite <name> --confirm"
    }

    /**
     * Before the house is asked anything: whether that is a picture for a phone that is in this house already.
     *
     * @throws NotSigned if it is anything else, in words
     */
    @Throws(Exception::class)
    fun check(text: String, me: Identity) {
        when {
            Pairing.kind(text) == Pairing.CONFIRM -> if (Pairing.house(text) != me.house) throw NotSigned("That picture is of another house than the one of this phone")
            Pairing.kind(text) == Pairing.INVITE || Pairing.isLink(text) -> throw NotSigned("That is a code for a phone that joins a house, and this one is in a house already. \"Forget this house\" comes first")
            else -> throw NotSigned("That is " + Codes.what(text) + ". The house shows the right one at a computer: hermod confirm")
        }
    }

    /**
     * What is asked of this phone's person, or why this phone cannot answer. A further phone was told whose it is, and has
     * no first key: whether this is one is worked out from the key that it signs with, and not from what it was told.
     *
     * @param slot what [Pairing.look] said of the picture
     * @param key  the public key that this phone signs with now
     */
    fun asking(slot: Slot, me: Identity, key: ByteArray): Asking {
        val name = Names.shown(slot.name)
        cannot(slot, me, key)?.let { return Asking(it, "") }
        val question = "The house \"" + Names.shown(slot.house) + "\" asks whether this phone is " + name + "'s own."
        val back = when (me.back) {
            false -> return Asking(question, "Yes")
            true -> "This phone's key came back by 24 words."
            null -> "This app does not know whether this phone's key was made here or came back by 24 words."
        }
        return Asking("$question $back The house cannot know where such words were made, or who has seen them, so it will not confirm $name by this phone, unless it had confirmed this same key as $name before. If it had, nothing is lost: answer. If not, $name needs a new invitation from whoever has the passphrase of the house.", "Answer")
    }

    internal fun cannot(slot: Slot, me: Identity, key: ByteArray): String? = when {
        slot.kind != "confirm" -> "That is no picture for confirming somebody"
        slot.houseId != me.house -> "That picture is of another house than the one of this phone"
        Ids.of(key) != me.person -> "This phone cannot answer. It was added to somebody's phones or computers later, and the house takes only the phone with which " + Names.shown(slot.name) + " joined. Scan the picture with that one."
        else -> null
    }

    /**
     * Its person has said yes. What is sealed and signed says which house, who, for which picture, and whether the key was made
     * on this phone; the house and the person from what this phone keeps itself. The code is never sent.
     *
     * @throws NotSigned if this phone cannot answer
     * @throws Refused   if the picture is good no more, or another phone has answered it
     */
    @Throws(Exception::class)
    fun answer(transport: Transport, slot: Slot, me: Identity, key: PhoneKey) {
        cannot(slot, me, key.spki)?.let { throw NotSigned(it) }
        val made = if (me.back == false) "here" else "words"
        val said = said(me.house, me.person, slot.id, made)
        Pairing.said(transport.post("/pair", buildJsonObject {
            put("id", slot.id); put("key", Bytes.base64(key.spki)); put("name", ""); put("made", made)
            put("seal", Bytes.base64(Sha256.hmac(slot.code.encodeToByteArray(), said))); put("proof", Bytes.base64(key.sign(said)))
        }.toString()))
    }

    /** The bytes under the seal and under the signature: no other thing that a phone signs begins so. */
    internal fun said(house: String, person: String, id: String, made: String): ByteArray = Bytes.joined(*listOf("hermod/3", "confirm", house, person, id, made).map(Bytes::text).toTypedArray())
}
