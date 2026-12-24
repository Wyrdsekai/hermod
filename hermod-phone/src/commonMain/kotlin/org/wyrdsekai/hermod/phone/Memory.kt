package org.wyrdsekai.hermod.phone

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** Where an app keeps a text for the library, from one start to the next, for as long as this phone is of that house. Nothing in it is secret from its person. */
interface Keeps {
    /** What was kept last; empty when there is nothing. */
    fun kept(): String
    fun keep(text: String)
}

/**
 * What this phone knows by itself: who the people were that it has looked at, and what it has signed. The machine with
 * the page can show another Kim tomorrow, or leave something out of what was given; then it is told by this.
 */
internal class Memory(private val keeps: Keeps) {

    /** @property tookBack when this phone signed its end, or nothing */
    class Signed(val id: String, val says: String, val end: Long, val tookBack: Long? = null)

    private val people = linkedMapOf<String, String>() // their names, by id
    private val signed = linkedMapOf<String, Signed>()

    /** By what name the house asked for this phone's person with a picture, and when this phone answered it; until the house has confirmed this phone. */
    class Picture(val name: String, val at: Long)
    private var picture: Picture? = null

    /** What came to nothing in a week is forgotten, or it would be said for as long as a line lasts. The machine with the page tells of it no longer either. */
    fun picture(now: Long): Picture? = picture?.takeIf { now - it.at < 7 * 86_400_000L }

    init {
        val o = try { Json.parseToJsonElement(keeps.kept().ifEmpty { "{}" }).jsonObject } catch (e: IllegalArgumentException) { JsonObject(emptyMap()) }
        (o["people"] as? JsonArray).orEmpty().forEach { val x = it.jsonObject; people[x.getValue("id").jsonPrimitive.content] = x.getValue("name").jsonPrimitive.content }
        (o["signed"] as? JsonArray).orEmpty().forEach { val x = it.jsonObject; val id = x.getValue("id").jsonPrimitive.content; signed[id] = Signed(id, x.getValue("says").jsonPrimitive.content, x.getValue("end").jsonPrimitive.long, x["tookBack"]?.jsonPrimitive?.long) }
        (o["picture"] as? JsonObject)?.let { picture = Picture(it.getValue("name").jsonPrimitive.content, it.getValue("at").jsonPrimitive.long) }
    }

    /** Written down before the answer leaves the phone, or this is null and forgotten. */
    fun answered(name: String?, now: Long) { if (name == null && picture == null) return; picture = name?.let { Picture(it, now) }; write() }

    private fun write() = keeps.keep(buildJsonObject {
        picture?.let { put("picture", buildJsonObject { put("name", it.name); put("at", it.at) }) }
        put("people", buildJsonArray { for ((id, name) in people) add(buildJsonObject { put("id", id); put("name", name) }) })
        put("signed", buildJsonArray { for (s in signed.values) add(buildJsonObject { put("id", s.id); put("says", s.says); put("end", s.end); s.tookBack?.let { put("tookBack", it) } }) })
    }.toString())

    private fun isAlike(a: String, b: String) = NameKey.same(a, b) || Names.shown(a).equals(Names.shown(b), ignoreCase = true)

    private fun others(id: String, name: String) = people.filter { it.key != id && isAlike(it.value, name) }.keys

    /** What is otherwise than this phone knew it, in words; or nothing. Nobody is written down by being looked at. */
    fun moved(id: String, name: String): String? {
        val before = people[id]
        return when {
            before != null && before != name -> "This phone knew whoever this is as " + Names.shown(before) + ". The machine with the page now calls them " + Names.shown(name) + "."
            others(id, name).isNotEmpty() -> "This phone knew somebody else by the name " + Names.shown(name) + " (" + Somebody.digits(others(id, name).first()) + "). This one is " + Somebody.digits(id) + "."
            else -> null
        }
    }

    /** Something was signed about somebody who was new here: from now on it is noticed when their name moves. That says nothing of whether they are who they seem. */
    fun seen(id: String, name: String) { if (people[id] == null && others(id, name).isEmpty()) { people[id] = name; write() } }

    /** Its person has looked, and says that it is so. */
    fun accept(id: String, name: String) {
        others(id, name).forEach { people.remove(it) }
        people[id] = name
        write()
    }

    /** Written down before the signature leaves the phone: what became of it afterwards, the phone may never hear. */
    fun sign(id: String, says: String, end: Long) { signed[id] = Signed(id, says, end); write() }

    /** This phone signed the end of it, which is not to say that the house has heard of that. */
    fun takeBack(id: String, says: String, end: Long, now: Long) { signed[id] = Signed(id, signed[id]?.says ?: says, end, now); write() }

    fun forget(id: String) { if (signed.remove(id) != null) write() }

    fun signed(now: Long): List<Signed> {
        if (signed.values.removeAll { it.end <= now }) write()
        return signed.values.toList()
    }
}
