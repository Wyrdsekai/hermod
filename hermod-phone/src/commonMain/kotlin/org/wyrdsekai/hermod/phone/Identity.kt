package org.wyrdsekai.hermod.phone

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Who this phone is to a house, as an app keeps it from one start to the next. Nothing in it is secret: the key itself
 * is kept apart, by whatever guards keys on the phone.
 *
 * @property person in whose name it signs: the person who showed the QR code, or itself for somebody who has only a phone
 * @property key    the id of this phone's key
 * @property house  the house
 * @property machine the machine that serves the page, which every request names
 * @property first  whether this key is the person's first one, from which their others follow
 * @property back   whether it came back by 24 words that were typed here, which somebody else can have too; nothing where an earlier app kept nothing of it
 */
data class Identity(val person: String, val key: String, val house: String, val machine: String, val first: Boolean, val back: Boolean? = false) {

    init {
        require(Ids.isId(person) && Ids.isId(key) && Ids.isId(house) && Ids.isId(machine)) { "that is not who a phone is to a house" }
    }

    /** One line of text to keep. */
    fun kept(): String = buildJsonObject { put("person", person); put("key", key); put("house", house); put("machine", machine); put("first", first); back?.let { put("back", it) } }.toString()

    companion object {
        @Throws(Exception::class)
        fun from(kept: String): Identity {
            val o = Json.parseToJsonElement(kept).jsonObject
            fun text(name: String) = o[name]?.jsonPrimitive?.content ?: throw IllegalArgumentException("that is not who a phone is to a house")
            return Identity(text("person"), text("key"), text("house"), text("machine"), text("first") == "true", o["back"]?.jsonPrimitive?.content?.let { it != "false" })
        }
    }
}
