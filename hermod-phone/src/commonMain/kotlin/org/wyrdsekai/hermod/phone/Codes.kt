package org.wyrdsekai.hermod.phone

/**
 * What a phone that was just given a key shows as a picture, for the phone that signs for it to read, so that nobody has to
 * compare digits by eye. A phone makes it from what it keeps itself, and the other holds the whole of it against what the
 * machine with the page said. It holds the house too, lets nobody in, and is no secret.
 */
object Codes {
    private val KEY = Regex("hermod:key/([0-9a-f]{64})/([0-9a-f]{64})")
    private val DEVICE = Regex("([A-Z2-7]{7}-){7}[A-Z2-7]{7}")

    /** The key that this phone has just made, for whoever signs for it. */
    fun ofKey(me: Identity): String = key(me.house, me.key)

    internal fun key(house: String, id: String) = "hermod:key/$house/$id"

    /** What a code is, in words for whoever read it with the wrong screen open. */
    internal fun what(text: String): String = when {
        KEY.matches(text.trim()) -> "the code of a phone that is just being paired, which shows its new key"
        Pairing.kind(text) == Pairing.CONFIRM -> "a picture by which the house confirms somebody who is in it"
        Pairing.kind(text) == Pairing.INVITE || Pairing.isLink(text) -> "a code by which a phone, or somebody new, comes into a house"
        DEVICE.matches(text.trim()) -> "the code of a device or a machine, for the app that carries folders"
        else -> "no code of Hermod's"
    }

    /** What was read is of another kind than what is wanted here, or of another house: in words; or nothing. Then it says which key, and that is to be compared. */
    internal fun isOther(read: String, wanted: String): String? {
        val m = KEY.matchEntire(read.trim())
        return when {
            m == null -> "That is " + what(read) + ". The phone that is being paired shows the right one while it waits"
            m.groupValues[1] != KEY.matchEntire(wanted)!!.groupValues[1] -> "That is the code of another house"
            else -> null
        }
    }
}
