package org.wyrdsekai.hermod.phone

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One of this person's cameras or microphones, as the machine with the page tells it: to be shown, and nothing is signed by it. */
class Sense internal constructor(val name: String, val sort: String, val machine: String, val state: String, val person: String, val personsMachine: String, val until: String) {
    /** In a line, as the page for phones says it. */
    val words: String get() = "$name, a $sort of $machine"
    val now: String get() = if (person.isEmpty()) state else "$person has it now, at $personsMachine, until $until"
}

/** The same, with all that its name in the house's list is worked out from, and with its machine named by the house's own key. */
class Own internal constructor(val name: String, val sort: String, val machine: String, internal val machineId: String, internal val seed: String, internal val data: String) {
    internal val verb: String get() = if (sort == "camera") "see through" else "hear through"
}

/**
 * Whom a person let see through which camera of theirs, or hear through which microphone, for how long and at which hours,
 * as they chose it on the screen of their phone.
 */
class Given internal constructor(internal val own: Own, internal val to: Somebody, internal val lasts: Lasting, internal val once: Boolean, internal val hours: Hours) {
    val sentence: String get() = to.whom + " may " + own.verb + " your " + own.sort + " " + own.name + " of " + own.machine + " for " + lasts.words + " from now" + hours.words

    /** The one line for the house's list that this is. */
    internal fun line(owner: String, now: Long): Line = Line.grant(owner, to, "", "data", listOf("read"), lasts.seconds, now, mapOf("data" to own.data), hours = hours.windows)
}

/**
 * One thing that this phone's person gave.
 *
 * @property id       its first digits
 * @property words    what the machine with the page says of it; empty where that shows no such thing
 * @property mine     what this phone itself signed, in its own words; empty where it was given elsewhere
 * @property tookBack how long ago this phone signed that it ends, in words; empty where it did not
 */
class Gave internal constructor(val id: String, val words: String, val mine: String, val tookBack: String) {
    /** This phone signed it, and the machine with the page does not show it. */
    val isMissing: Boolean get() = words.isEmpty() && tookBack.isEmpty()
}

/**
 * Somebody to choose from a list. The list is what the machine with the page says, and nothing rests on it: who is chosen
 * is looked up afterwards, by [said], and must then be called [name].
 *
 * @property said      whom, as the library and the house take it
 * @property words     the name as it is shown; with some digits where somebody else has the same
 * @property mayHave   whether a camera or a microphone can be given to them: the house has confirmed them
 * @property forCamera the same as [words], with what is to be known where a camera or a microphone is given
 * @property isMe      whether this is the person of this phone
 */
class Whom internal constructor(val said: String, val name: String, val words: String, val mayHave: Boolean, val forCamera: String, val isMe: Boolean, val groups: List<String>)

/**
 * What comes before a change is signed, on a screen by itself.
 *
 * Where a name moved, it is a sentence to read and a yes. Where another phone has answered, its person says first how that
 * one read the code. In the app it shows a code of its own, which this phone scans and compares whole
 * ([Giving.Planned.scanned]), or sixteen digits. In a browser there is nothing to compare: whatever such a page shows, the
 * machine that serves it wrote, a picture too.
 *
 * @property says    what there is to know, or to ask
 * @property yes     what its person says to go on; for another phone, once the digits are the same
 * @property digits  sixteen digits of another phone's new key; empty where nothing is compared
 * @property then    against what they are held, and what it means if they are others
 * @property browser why there is nothing to compare where the other phone uses a browser. Its person may go on then
 * @property scan    how the code of the other phone is scanned
 */
class Look internal constructor(val says: String, val yes: String, val digits: String = "", val then: String = "", val browser: String = "", val scan: String = "", internal val code: String = "")

/**
 * Every change to the house's list that a phone signs. A browser takes the word of the machine with the page for what it
 * signs. Here the phone makes the lines itself, from what its person chose, and signs those and no others: whom a name
 * stands for and which machine, it reads in lines that the house's key vouches for ([Vouched]); which camera, it works out
 * itself ([Things]); and the sentence that the person reads is made from the same. A change of which it cannot make the
 * lines is not signed in an app.
 *
 * @param phone  this phone
 * @param checks how the phone's system looks at a signature
 * @param keeps  where the app keeps what this phone knows by itself
 */
class Giving(private val phone: Phone, private val checks: Checks, keeps: Keeps) {

    private val memory = Memory(keeps)

    /**
     * A change that was thought through and is not signed yet.
     *
     * @property says what it is, for the person to read before they say yes
     * @property look what must be looked at before that; nothing where there is nothing. Until its person has answered it, nothing is signed
     */
    class Planned internal constructor(val says: List<String>, internal val plan: String, internal val lines: List<Line>, val look: Look? = null, internal val seen: () -> Unit = {}, internal val accepts: () -> Unit = {}) {
        internal var isLooked = look == null
        internal var isSigned = false

        /** Another code was scanned than this is about: then nobody goes on by saying yes to something else. */
        internal var isAnother = false

        /** Whether nothing can be signed for this any more, because another code was scanned. */
        val isOver: Boolean get() = isAnother

        /** Its person has read it and says yes; or the digits are the same on both phones. */
        fun looked() { if (!isLooked && !isAnother) { isLooked = true; accepts() } }

        /**
         * The code of the other phone was read. It is compared whole, with what would be signed.
         *
         * @throws NotSigned if it is another, or no such code. After another one of the right kind this change is not signed any more
         */
        @Throws(Exception::class)
        fun scanned(text: String) {
            val code = look?.code.orEmpty()
            if (isAnother) throw NotSigned("another code was scanned for this before. Begin anew")
            if (code.isEmpty()) throw NotSigned("there is no code that belongs to this")
            Codes.isOther(text, code)?.let { throw NotSigned(it) }
            if (text.trim() != code) {
                isAnother = true
                throw NotSigned("That is not the phone that answered: the code that you scanned stands for another key than the one that this would be signed for. Somebody may have put a key of their own in its place. Do not go on, and tell whoever looks after the house")
            }
            looked()
        }

        /** The other phone uses a browser, and its person goes on without having compared anything. */
        fun lookedWithoutComparing() { if (!isLooked && !isAnother && !look?.browser.isNullOrEmpty()) { isLooked = true; accepts() } }
    }

    // ── what the house is asked ──

    /**
     * Ask something of one machine of the house, named by what stands under `machine`. Which machine that is, the phone
     * reads in the house's list, and what it then signs goes to that one and to no other. See [Phone.call].
     */
    @Throws(Exception::class)
    fun call(what: String, args: Map<String, String>): String = phone.call(what, args, null, target(args)) { }

    private fun target(args: Map<String, String>): String? = args["machine"]?.ifEmpty { null }?.let { vouched(mapOf("machine" to it)).machine(it).first }

    private fun ask(what: String, args: Map<String, String>): JsonObject = Json.parseToJsonElement(phone.call(what, args)).jsonObject

    private fun JsonObject.text(name: String): String = try { this[name]?.jsonPrimitive?.content.orEmpty() } catch (e: IllegalArgumentException) { "" }

    private fun list(o: JsonObject, name: String): List<JsonObject> = (o[name] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    private fun records(args: Map<String, String>): JsonObject = try { ask("record", args) } catch (e: Refused) {
        if (e.message.orEmpty().contains("does not know 'record'")) throw Refused(EARLIER)
        // Of two people of one name, digits would say which, and those are not looked up for a phone.
        if (e.message.orEmpty().contains(" of the name '")) throw Refused("Two people of the house have that name, and a name does not say which. Choose them from a list, where some digits stand beside such a name; or do it at a computer")
        throw e
    }

    private fun read(said: JsonObject) = Vouched(said, phone.identity, phone.now(), checks)

    private fun vouched(args: Map<String, String>) = read(records(args))

    /**
     * What is to be read before something is signed about this person: that their name stood for somebody else before, or
     * that they had another. Whoever lets people in can give a name to anybody.
     */
    private fun look(p: Somebody): Look? = memory.moved(p.id, p.called)?.let {
        Look(it + (if (Names.isMixed(p.called)) " The name is written in letters of more than one alphabet: it may only look like the name of somebody you know." else "") + " If you know why, go on. If not, say no, and ask whoever looks after the house.", "Yes, that is right")
    }

    /** Who is in the house, to choose one person from. Nobody is told that who may not read it. */
    @Throws(Exception::class)
    fun whom(): List<Whom> = list(ask("people", emptyMap()), "people").filter { it.text("name").isNotEmpty() && Ids.isId(it.text("person")) }.map {
        val name = it.text("name"); val id = it.text("person")
        val words = Names.shown(name) + (if (Names.isMixed(name)) ", a name in letters of more than one alphabet" else "") + if (it.text("twin") == "true") " (" + Somebody.digits(id) + "), and somebody else has this name too" else ""
        val confirmed = it.text("confirmed") == "true"
        val program = it.text("program") == "true"
        Whom(Vouched.DIGITS + id, name, words, confirmed,
            words + (if (program) ", a program" + (if (confirmed) " of the house" else " in somebody's account") else if (confirmed) ", confirmed by the house" else ", not confirmed by the house"),
            id == me, (it["groups"] as? JsonArray).orEmpty().mapNotNull { g -> try { g.jsonPrimitive.content } catch (e: IllegalArgumentException) { null } })
    }

    /**
     * This phone's person said yes to a picture for confirming. By what name the house asked is written down first, with the
     * moment: from then on only a line that the house signed after it counts, until there is one for this phone.
     *
     * @return empty where the answer was taken; else what it means that it was not, for the screen. The app looks on in both cases ([looks])
     * @throws NotSigned if this phone cannot answer
     * @throws Refused   if the house does not take what this phone asks, such as with a wrong clock. Then nothing was answered
     */
    @Throws(Exception::class)
    fun answers(transport: Transport, slot: Slot): String {
        phone.check(slot)
        // The house refuses a phone whose clock is wrong, and then no moment is written down by it. One that it does not know answers all the same: somebody who was put out comes back by such a picture.
        phone.isKnown()
        memory.answered(slot.name, phone.now())
        return try { phone.answer(transport, slot); "" } catch (e: Refused) { Confirming.refused(e) }
    }

    /**
     * What this phone can see of whether the house has confirmed its person. It reads the lines itself, and by the house's own
     * key: what the machine with the page says of it counts for nothing. That machine can keep a line back, and then nothing
     * is seen; it cannot make one, and cannot date one otherwise. But it can show one that the house took back since, and so
     * the day of each is said.
     *
     * @param justNow whether this follows an answer: then a line from before it is no reason to stop looking. Whatever goes wrong, nothing was seen
     */
    fun looks(justNow: Boolean): Seen {
        if (!phone.isOfItsPerson) return Confirming.NOTHING // a further phone was told whose it is, and says nothing of it
        val asked = memory.picture(phone.now())
        fun seen(what: Seen.What, p: Somebody) = Seen(what, p.name, Confirming.day(p.signedAt, try { zone() } catch (e: Exception) { "" }))
        fun isSince(p: Somebody) = asked != null && p.signedAt >= asked.at - CLOCKS
        val mine = try { person(Vouched.DIGITS + me, "") } catch (e: Exception) { null }
        if (mine != null && mine.isConfirmed && (asked == null || isSince(mine))) {
            memory.answered(null, 0)
            return seen(Seen.What.CONFIRMED, mine)
        }
        val others = listOfNotNull(asked?.name, mine?.called).distinct().flatMap { name ->
            val lines = try { vouched(mapOf("confirmed" to name)).confirmedAs(name) } catch (e: Exception) { emptyList() }
            lines.filter { it.id != me }.mapNotNull {
                val what = when {
                    isSince(it) -> if (NameKey.isOf(it.called, name)) Seen.What.ANOTHER else Seen.What.ALIKE
                    justNow || mine == null || mine.isConfirmed -> null
                    else -> if (NameKey.isOf(it.called, name)) Seen.What.OLDER else Seen.What.ALIKE // older than any answer: it can be this person's phone of before
                }
                what?.let { w -> w to it }
            }
        }
        val before = if (mine != null && mine.isConfirmed) seen(Seen.What.CONFIRMED_BEFORE, mine) else null
        fun one(what: Seen.What) = others.filter { it.first == what }.maxByOrNull { it.second.signedAt }?.let { seen(what, it.second) }
        return one(Seen.What.ANOTHER) ?: one(Seen.What.ALIKE) ?: before ?: one(Seen.What.OLDER) ?: Confirming.NOTHING
    }

    // ── cameras and microphones, which are a person's own ──

    /** What this person has in the house, and who has each now. Nobody else is told. */
    @Throws(Exception::class)
    fun senses(): List<Sense> = list(ask("senses", emptyMap()), "senses").filter { NAME.matches(it.text("name")) && it.text("sort") in SORTS }.map {
        Sense(it.text("name"), it.text("sort"), plain(it.text("machine")), plain(it.text("state")), plain(it.text("person")), plain(it.text("personsMachine")), plain(it.text("until")))
    }

    /** The one that somebody pointed at, with what a grant of it says. It is asked for when one is to be given, and not to look. */
    @Throws(Exception::class)
    fun own(shown: Sense): Own {
        val it = list(ask("senses", mapOf("give" to "yes")), "senses").firstOrNull { it.text("name") == shown.name && it.text("sort") == shown.sort && plain(it.text("machine")) == shown.machine }
            ?: throw Refused(shown.machine + " does not say now what " + shown.name + " is")
        val facts = it["args"] as? JsonObject ?: throw NotSigned(APART)
        val own = whole { facts.text(it) }
        // The name of the machine that the person read, and the machine that the grant is about, are one: by the house's own key.
        if (own.name != shown.name || own.sort != shown.sort || own.machine != shown.machine) throw NotSigned("that is " + own.name + ", a " + own.sort + " of " + own.machine + ", and not what was chosen")
        return own
    }

    private fun whole(fact: (String) -> String): Own {
        val name = fact("called"); val sort = fact("sort"); val machine = fact("at"); val seed = fact("seed")
        val data = Things.name(phone.identity.house, machine, phone.identity.person, sort, name, seed)
        if (!NAME.matches(name) || sort !in SORTS || !SEED.matches(seed) || !Ids.isId(machine) || data != fact("what")) throw NotSigned(APART)
        return Own(name, sort, vouched(mapOf("machine" to machine)).machine(machine).second, machine, seed, data)
    }

    /**
     * One person, or one program. A group is nobody to give one's own to, and neither is everybody.
     *
     * @param who   their name; or as [Whom.said] has it
     * @param named the name that stood on the screen where they were chosen; empty where their name was typed. If the house's list calls them otherwise, this phone goes no further
     */
    @Throws(Exception::class)
    fun somebody(who: String, named: String): Somebody = found(who, named)

    private fun found(who: String, named: String): Somebody {
        val it = person(who, named)
        require(it.id != phone.identity.person) { "It is yours already" }
        return it
    }

    /** Digits are digits only where they are written as such, and then all of them are said. */
    private fun person(who: String, named: String): Somebody {
        val meant = who.trim().removePrefix("person:").trim()
        require(!meant.startsWith(Vouched.DIGITS) || Ids.isId(meant.substring(Vouched.DIGITS.length))) { "Here somebody is said by their name, and not by some digits" }
        val it = vouched(mapOf("person" to meant)).person(meant)
        if (named.isNotEmpty() && !NameKey.isOf(named, it.called)) throw NotSigned("whom you read as '" + Names.shown(named) + "' is called '" + it.name + "' in the house's list. Look again whom you mean")
        return it
    }

    /**
     * What this phone's person chose.
     *
     * @param lasts `once` for ten minutes from now; else such as `3h`, `1d` or `7d`
     * @param days  such as `sat,sun`; nothing for every day
     * @param from  such as `09:00`, with `till`; or neither
     */
    @Throws(Exception::class)
    fun given(own: Own, to: Somebody, lasts: String, days: String, from: String, till: String): Given {
        val once = lasts == "once"
        require(!once || days.isBlank() && from.isBlank() && till.isBlank()) { "Ten minutes are from now: leave the days and the hours out" }
        val timed = days.isNotBlank() || from.isNotBlank() || till.isNotBlank()
        return given(own, to, lasts, if (timed) Hours.of(days, from, till, zone()) else Hours.ALWAYS)
    }

    private fun given(own: Own, to: Somebody, lasts: String, hours: Hours): Given {
        require(lasts.isNotBlank()) { "Say for how long" }
        // A program that somebody has in an account of theirs cannot be told from whatever else runs there.
        if (to.program && !to.ofTheHouse) throw NotSigned("that is a program in somebody's account. A camera or a microphone is given to a person or to a program of the house")
        // The machine with the camera would open it to nobody else. This phone has read the house's own line of them, and so says it before.
        if (!to.isConfirmed) throw NotSigned(notConfirmed(to))
        return Given(own, to, Lasting.of(if (lasts == "once") "10m" else lasts), lasts == "once", hours)
    }

    private fun notConfirmed(p: Somebody) = "the house itself has not confirmed " + p.name + ", and a camera or a microphone is given to nobody else. No app can do that. At the computer with the key of the house, somebody types hermod confirm " + Vouched.DIGITS + p.id.take(12) +
        ". It shows a picture, and " + p.name + " scans it with the app, on the phone with which they joined"

    private fun zone(): String = vouched(mapOf("person" to Vouched.DIGITS + me)).zone

    /** The house is asked whether it would take that; and what the person reads is made here, from what they chose. */
    @Throws(Exception::class)
    fun planned(given: Given): Planned {
        val own = given.own
        val asks = mapOf("change" to "allow", "what" to own.data, "called" to own.name, "at" to own.machineId, "sort" to own.sort, "seed" to own.seed) + whose(given.to) +
            (if (given.once) mapOf("once" to "yes") else mapOf("for" to given.lasts.said)) + if (given.hours.windows.isEmpty()) emptyMap() else mapOf("when" to given.hours.windows.joinToString("; "))
        return planned(asks, given.sentence, given.to, listOf(given.line(me, phone.now())))
    }

    /** A person to the house: by all the digits of who they are, and by the name that was read. */
    private fun whose(p: Somebody) = mapOf("who" to "person:" + Vouched.DIGITS + p.id, "named" to p.called)
    private fun whom(p: Somebody) = mapOf("person" to Vouched.DIGITS + p.id, "named" to p.called)

    private val me: String get() = phone.identity.person

    private fun planned(asks: Map<String, String>, sentence: String, about: Somebody?, lines: List<Line>): Planned {
        val plan = ask("plan", asks).text("plan")
        if (about == null) return Planned(listOf(sentence), plan, lines)
        return Planned(listOf(sentence), plan, lines, look(about), { memory.seen(about.id, about.called) }, { memory.accept(about.id, about.called) })
    }

    // ── every other change ──

    /**
     * A change as somebody chose it on a screen, or as a program proposed it, which is thought through as if this phone's
     * person had chosen it: the phone looks at each fact, and makes the lines and the sentence itself.
     *
     * @param args `change` (`allow`, `stop`, `group-add` or `group-remove`) and what goes with it, as the house takes it
     */
    @Throws(Exception::class)
    fun change(args: Map<String, String>): Planned {
        fun need(name: String) = args[name]?.trim()?.ifEmpty { null } ?: throw IllegalArgumentException("Say $name")
        return when (args["change"] ?: "allow") {
            "allow" -> allow(args, ::need)
            "stop" -> ending(need("id"))
            "group-add" -> {
                val who = found(need("person"), args["named"].orEmpty())
                val group = group(need("group"))
                planned(mapOf("change" to "group-add", "group" to group) + whom(who), who.whom + " will be in " + group + " for a year from now, and may do what that group may", who, listOf(Line.membership(phone.identity.house + "/" + group, who)))
            }
            "group-remove" -> {
                val who = found(need("person"), args["named"].orEmpty())
                val group = group(need("group"))
                val places = vouched(mapOf("person" to Vouched.DIGITS + who.id, "group" to group)).acts().filter { it.type == "membership" && it.one("group") == phone.identity.house + "/" + group && it.one("person") == who.id }
                // What ends says itself to whom it was given. If that is another name, somebody else is meant than was read.
                places.firstOrNull { !NameKey.isOf(it.one("called").orEmpty(), who.called) }?.let { throw NotSigned("that place in " + group + " was given to '" + Names.shown(it.one("called").orEmpty()) + "', and you read '" + who.name + "'") }
                if (places.isEmpty()) throw NotSigned("the machine with the page does not show who put " + who.name + " in " + group + ". " + ELSEWHERE)
                planned(mapOf("change" to "group-remove", "group" to group) + whom(who), who.whom + " will not be in $group any more", who, places.map(Line::ending))
            }
            // What ends somebody's place in the house names nobody by their name, and nobody could see afterwards that another was read.
            "put-out" -> throw NotSigned("a phone puts nobody out of the house. $ELSEWHERE")
            else -> throw NotSigned("this phone does not know that change. $ELSEWHERE")
        }
    }

    private fun group(name: String): String { require(NAMED.matches(name)) { "That is no name of a group" }; return name }

    private fun allow(args: Map<String, String>, need: (String) -> String): Planned {
        val unknown = args.keys - KNOWN
        if (unknown.isNotEmpty()) throw NotSigned("this phone does not know what '" + unknown.first() + "' says with that. $ELSEWHERE")
        val what = need("what")
        // Somebody asks for a camera or a microphone of this person's: with all that belongs to it, and for ten minutes.
        if ("seed" in args) {
            val who = need("who").removePrefix("person:")
            if (!who.startsWith(Vouched.DIGITS) || !Ids.isId(who.substring(Vouched.DIGITS.length)) || args["named"].isNullOrEmpty()) throw NotSigned(APART)
            return planned(given(whole { args[it].orEmpty() }, found(who, args.getValue("named")), "once", Hours.ALWAYS))
        }
        val lasts = args["for"].orEmpty()
        val begins = args["from"].orEmpty()
        val hours = if (args["when"].isNullOrBlank()) Hours.ALWAYS else Hours.of(args.getValue("when"), zone())
        val machine = what.substringBefore('/', ""); val named = what.substringAfter('/')
        if (machine.isNotEmpty() && named !in KINDS && named !in SERVICES) {
            val mine = senses().firstOrNull { it.name == named && it.machine.equals(machine, ignoreCase = true) }
            if (mine != null) {
                if (begins.isNotEmpty() || "tokens" in args || "times" in args) throw NotSigned("a camera or a microphone is given with its hours and for how long, and nothing else is said with it")
                return planned(given(own(mine), found(need("who"), args["named"].orEmpty()), lasts, hours))
            }
        }
        val long = Lasting.of(lasts)
        val only = { more: Set<String> -> (args.keys - more - setOf("change", "who", "what", "for", "called", "to", "named")).firstOrNull()?.let { throw NotSigned("'$it' cannot be said with that") } }
        fun data(to: Somebody, name: String, may: List<String>, sentence: String, limits: List<String> = emptyList(), more: Map<String, String> = emptyMap(), rest: String = "") =
            planned(mapOf("change" to "allow", "what" to what, "for" to long.said) + whose(to) + more, to.whom + " may " + sentence + " for " + long.words + " from now" + rest, to,
                listOf(Line.grant(me, to, "", "data", may, long.seconds, phone.now(), mapOf("data" to name), limits)))
        if (what.startsWith("folder:")) {
            val digits = what.substring(7)
            require(FOLDER.matches(digits)) { "That is no folder" }
            only(emptySet())
            val called = plain(args["called"].orEmpty())
            return data(found(need("who"), args["named"].orEmpty()), "folder-$digits", listOf("read", "write"), "read and change your folder " + (if (called.isEmpty()) digits else "$called ($digits)"))
        }
        if (what.startsWith("phone:")) {
            val digits = phone.identity.key.take(16)
            if (what.substring(6) != digits) throw NotSigned("that is the model of another phone. $ELSEWHERE")
            only(emptySet())
            return data(found(need("who"), args["named"].orEmpty()), "phone-$digits", listOf("read"), "ask the model on this phone of yours")
        }
        if (what == "notices") {
            only(setOf("times"))
            val to = found(need("who"), args["named"].orEmpty())
            require(to.program) { "That is given to a program" }
            val times = args["times"]?.also { require(Regex("[1-9][0-9]{0,2}").matches(it)) { "How often in a day is a number from 1 to 999" } }
            return data(to, "notices", listOf("write"), "tell you things and ask you questions" + (times?.let { if (it == "1") ", once a day," else ", $it times a day," } ?: ""), listOfNotNull(times?.let { "times-a-day $it" }), listOfNotNull(times?.let { "times" to it }).toMap())
        }
        // What is the house's: a kind of thing, everywhere or on one machine, which may go to a group and to everybody too.
        if ("times" in args) throw NotSigned("'times' cannot be said with that")
        val thing = thing(what, machine, named)
        if (thing.on == "people") only(setOf("from"))
        val tokens = args["tokens"]?.replace(Regex("[.,_ ]"), "")?.also { require(Regex("[0-9]{1,18}").matches(it)) { "Tokens are a number" } }?.toLong()
        val start = if (begins.isEmpty()) null else Lasting.of(begins)
        val typed = need("who")
        val to = if (typed == "everyone") null else if (typed.startsWith("group:")) null else try { person(typed, args["named"].orEmpty()) } catch (e: Refused) {
            if (typed.startsWith("person:") || typed.startsWith(Vouched.DIGITS) || !e.message.orEmpty().contains("there is no person")) throw e
            null // then it is a group, and the sentence says so
        }
        val who = if (typed == "everyone") Triple(mapOf("who" to "everyone"), "everyone", "Everyone of the house") else if (to != null) Triple(whose(to), "", to.whom)
            else group(typed.removePrefix("group:")).let { Triple(mapOf("who" to "group:$it"), "group " + phone.identity.house + "/" + it, "Whoever is in $it") }
        val asks = who.first + mapOf("change" to "allow", "what" to thing.said, "for" to long.said) + listOfNotNull(tokens?.let { "tokens" to it.toString() }, start?.let { "from" to it.said }) + if (hours.windows.isEmpty()) emptyMap() else mapOf("when" to hours.windows.joinToString("; "))
        val sentence = who.third + " may " + thing.words + (tokens?.let { ", $it tokens a day" + (if (to == null) " each" else "") + "," } ?: "") + " for " + long.words + " from now" + hours.words + (start?.let { ", but not before " + it.words + " from now have gone by" } ?: "")
        return planned(asks, sentence, to, listOf(Line.grant(phone.identity.house, to, who.second, thing.on, listOf(thing.may), long.seconds, phone.now() + (start?.seconds ?: 0) * 1000, thing.target, listOfNotNull(tokens?.let { "tokens-a-day $it" }), hours.windows, thing.notice)))
    }

    private fun thing(what: String, machine: String, named: String): Thing {
        fun offers(kind: String, whatOf: String, words: String, said: String = what, at: String = "") = Thing(said, "offers", mapOf("kind" to kind, "what" to whatOf, "machine" to at), "use", words, NOTICE)
        when (what) {
            "everything" -> return Thing(what, "everything", emptyMap(), "use", "use everything of the house", NOTICE)
            "list" -> return Thing(what, "people", emptyMap(), "read", "read the house's list, who is in the house and who may what,", 0)
            "upkeep" -> return offers("service", "upkeep", "have any machine of the house that was told to bring itself up to date and start again")
            "rooms" -> return offers("service", "rooms", "have a room on any machine of the house")
        }
        KINDS[what]?.let { return offers(it, "", "use any " + (if (it == "storage") "storage" else it) + " of the house") }
        if (what.startsWith("program:")) {
            val name = what.substring(8)
            val program = vouched(mapOf("person" to name)).person(name)
            require(program.program) { "That is no program" }
            return offers("service", "program " + program.called, "talk with " + program.name + " (" + Somebody.digits(program.id) + "), a program of the house,", "program:" + program.called)
        }
        val typed = machine.ifEmpty { what }
        val (id, name) = try { vouched(mapOf("machine" to typed)).machine(typed) } catch (e: Refused) { if (machine.isEmpty()) throw NotSigned("this phone does not know what '$what' is. $ELSEWHERE"); throw e }
        if (machine.isEmpty()) return offers("", "", "use all that $name lends", id, id)
        KINDS[named]?.let { return offers(it, "", "use the $named of $name", "$id/$named", id) }
        SERVICES[named]?.let { return offers("service", named, it.replace("%", name), "$id/$named", id) }
        // A device that the machine lends: its sort is what the machine with the page says, and is read by the person as it is signed.
        val device = list(ask("status", emptyMap()), "machines").filter { it.text("name").equals(name, ignoreCase = true) }.flatMap { list(it, "offers") }.map { it.text("what") }
            .firstOrNull { it.substringAfter(':', "") == named && it.substringBefore(':') in DEVICES } ?: throw NotSigned("this phone does not see that $name lends '$named'. $ELSEWHERE")
        // Of storage, the use of it alone is to read it; that it may be written to is given at a computer, and never from here.
        val does = if (device.startsWith("storage:")) "read what is on " else "use "
        return offers("service", device, does + DEVICES.getValue(device.substringBefore(':')) + " " + named + " of " + name, "$id/$named", id)
    }

    // ── a further phone of one's own, and somebody new ──

    /**
     * A phone has answered the picture that this one showed. The picture came from the machine with the page, which could
     * have answered it itself; so the two phones show the digits of the new key, and the person says that they are the same.
     *
     * @param args   what the picture was asked for with: nothing for a further phone; `invite`, `name`, `groups` and `for` for somebody new
     * @param answer what `paired` said, as the text of a JSON object
     */
    @Throws(Exception::class)
    fun paired(args: Map<String, String>, answer: String): Planned {
        val a = Json.parseToJsonElement(answer).jsonObject
        val key = a.text("key")
        if (!Ids.isId(key)) throw Refused(EARLIER)
        fun compare(more: String) = Look(more + "Another phone has answered. How did it read your code: in the Hermod app, or in a browser? A browser shows an address at its edge, and the app does not.", "Yes, they are the same", Ids.toCompare(key),
            "These are the first digits of its new key. Does the other phone show the same, in the app? If it shows others, somebody has put a key of their own in its place: say no, and tell whoever looks after the house.",
            "A phone in a browser takes the word of the machine with the page for everything. Whatever it shows, digits or a picture to scan, that machine wrote. So there is nothing to compare. Go on only if you trust whoever runs that machine, and the other phone stands before you and has just read your code.",
            "While it waits, the app on the other phone shows a code. Scan it. This phone then looks for itself whether that is the key that it would sign for.", Codes.key(phone.identity.house, key))
        if ("invite" !in args) {
            val name = a.text("name")
            require(name.isNotBlank()) { "That phone has no name" }
            val claim = Bytes.joined(Bytes.text("hermod/3"), Bytes.text("this key belongs to"), Bytes.text(me))
            return Planned(listOf("'" + Names.shown(name) + "' (" + Somebody.digits(key) + ") will be yours for a year from now. Whoever holds it unlocked can do what you can, but for what takes the passphrase"), a.text("plan"),
                listOf(Line("key", mapOf("name" to listOf(name)), Line.YEAR, key = key, proves = { spki, proof -> checks.isGood(spki, claim, proof) })), compare(""))
        }
        // The house brings a name into its usual form before it signs it, and that is what is read here and signed.
        val typed = args["name"].orEmpty().trim()
        val name = a.text("name").ifEmpty { typed }
        if (!NameKey.isOf(name, typed)) throw NotSigned("you invited '" + Names.shown(typed) + "', and the phone that answered is called '" + Names.shown(name) + "'")
        val long = Lasting.of(args["for"].orEmpty())
        val groups = args["groups"].orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.map(::group)
        val says = Names.shown(name) + " (" + Somebody.digits(key) + ") will be in the house for " + long.words + " from now"
        return Planned(listOf(says) + groups.map { Names.shown(name) + " will be in $it" }, a.text("plan"),
            listOf(Line("person", mapOf("name" to listOf(name), "livesOn" to listOf("")), long.seconds, key = key)) + groups.map { Line.membership(phone.identity.house + "/" + it, key, name) },
            compare(memory.moved(key, name)?.let { "$it Is this somebody else of that name? " }.orEmpty()), accepts = { memory.accept(key, name) })
    }

    // ── what was given, and taking it back ──

    /** What this person gave, as the machine with the page shows it; beside each what this phone itself signed; and what it signed and is not shown. */
    @Throws(Exception::class)
    fun gave(): List<Gave> {
        val now = phone.now()
        val signed = memory.signed(now)
        fun ago(s: Memory.Signed?) = s?.tookBack?.let { span((now - it) / 1000) }.orEmpty()
        val shown = list(ask("gave", mapOf("senses" to "yes")), "lines").filter { ACT.matches(it.text("id")) }
        return signed.filter { s -> shown.none { s.id.startsWith(it.text("id")) } }.map { Gave(it.id.take(8), "", it.says, ago(it)) } +
            shown.map { l -> val own = signed.firstOrNull { it.id.startsWith(l.text("id")) }; Gave(l.text("id"), plain(l.text("text")), own?.says.orEmpty(), ago(own)) }
    }

    /** Something that this phone signed, and that is not shown, because it was taken back elsewhere: its person wants to hear of it no more. */
    fun forget(id: String) { memory.signed(phone.now()).filter { it.id.startsWith(id) }.forEach { memory.forget(it.id) } }

    /**
     * To take back something that this person gave, whatever it is. What the person reads is made from the very thing that ends.
     *
     * @param id its first digits, as [gave] says them
     */
    @Throws(Exception::class)
    fun ending(id: String): Planned {
        val said = records(mapOf("gave" to id))
        val it = read(said).acts().singleOrNull() ?: throw NotSigned("what is to be taken back did not come with what it says")
        if (!ACT.matches(id) || !it.id.startsWith(id)) throw NotSigned("that is not what was chosen to be taken back")
        val plan = ask("plan", mapOf("change" to "stop", "id" to it.id)).text("plan")
        val about = who(it)
        return Planned(listOf("This ends: " + words(it, about)), plan, listOf(Line.ending(it)), about?.let { look(it) }, accepts = { about?.let { memory.accept(it.id, it.called) } })
    }

    /** The one person whom something is about, where this phone can read who that is. It can be taken back also where it cannot. */
    private fun who(r: Asked.Record): Somebody? {
        val id = if (r.type == "membership") r.one("person").orEmpty() else r.one("who").orEmpty().removePrefix("person ")
        return if (!Ids.isId(id)) null else try { person(Vouched.DIGITS + id, "") } catch (e: Refused) { null } catch (e: NotSigned) { null }
    }

    /** Something that was given, in words made from itself. */
    private fun words(r: Asked.Record, about: Somebody?): String {
        fun who(id: String) = about?.whom ?: ("somebody whom this phone cannot name (" + id.take(4) + " " + id.drop(4).take(4) + ")")
        // It says whom its signer read; under another name it opens nothing any more.
        val called = r.one("called")
        val other = if (about == null || called == null || NameKey.isOf(called, about.called)) "" else "It was given to '" + Names.shown(called) + "', and the machine with the page now shows them as " + about.name + ". If that is so, it counts no more; end it all the same. "
        val left = other + "It would have lasted another " + span((r.signedAt + r.validForSeconds * 1000 - phone.now()) / 1000)
        if (r.type == "membership") return who(r.one("person").orEmpty()) + " is in " + r.one("group").orEmpty().substringAfter('/') + ". " + left
        val whom = r.one("who").orEmpty()
        val to = if (whom.startsWith("person ") && Ids.isId(whom.substring(7))) who(whom.substring(7)) else if (whom.startsWith("group ")) "whoever is in " + plain(whom.substringAfterLast('/')) else "everyone of the house"
        val data = r.one("data").orEmpty()
        val may = r.body["may"].orEmpty().joinToString(" and ")
        val on = when (r.one("on")) {
            "data" -> when {
                data.startsWith(Things.BEGINS) -> mine(data)?.let { it.verb + " your " + it.sort + " " + it.name + " of " + it.machine } ?: "see or hear through a camera or a microphone of yours; its machine does not say now which"
                data.startsWith("folder-") -> "$may your folder " + data.substring(7)
                data.startsWith("phone-") -> "ask the model on a phone of yours (" + data.substring(6) + ")"
                data == "notices" -> "tell you things and ask you questions"
                else -> "$may your private data" + (if (data.isEmpty()) "" else " $data")
            }
            "people" -> "$may the house's list"
            "offers" -> {
                val machine = r.one("machine").orEmpty()
                val of = if (machine.isEmpty()) "the house" else try { vouched(mapOf("machine" to machine)).machine(machine).second } catch (e: Refused) { "a machine that this phone cannot name" } catch (e: NotSigned) { "a machine that this phone cannot name" }
                may + " " + listOf(r.one("kind").orEmpty().ifEmpty { "all" }, plain(r.one("what").orEmpty())).filter { it.isNotEmpty() }.joinToString(" ") + " of " + of
            }
            else -> may + " " + r.one("on").orEmpty()
        }
        val hours = r.body["when"].orEmpty()
        return "$to may $on" + (if (hours.isEmpty()) "" else try { Hours.of(hours.joinToString("; "), zone()).words } catch (e: IllegalArgumentException) { "" }) + ". " + left
    }

    /** Which camera or microphone of this person's that is, where its machine says it now. */
    private fun mine(data: String): Own? = try {
        list(ask("senses", mapOf("give" to "yes")), "senses").mapNotNull { it["args"] as? JsonObject }.firstOrNull { it.text("what") == data }?.let { x -> whole { x.text(it) } }
    } catch (e: Refused) { null } catch (e: NotSigned) { null }

    private fun span(seconds: Long): String { val s = seconds.coerceAtLeast(0); return if (s >= 172_800) "" + s / 86_400 + " days" else if (s >= 7_200) "" + s / 3_600 + " hours" else "" + (s + 59) / 60 + " minutes" }

    // ── a question of a program ──

    /** An answer to a program's question. Whose question it is, is read in the house's list, and not taken from who brought it. See [Phone.answer]. */
    @Throws(Exception::class)
    fun answer(machine: String, id: String, programId: String, program: String, words: String, answers: List<String>, chosen: String): String {
        if (!Ids.isId(programId)) throw NotSigned("that question comes from nobody")
        val asks = person(Vouched.DIGITS + programId, "")
        if (!asks.program || !asks.called.equals(program, ignoreCase = true)) throw NotSigned("that question is not from " + plain(program) + ": it would be answered to " + asks.words)
        return phone.answer(machine, target(mapOf("machine" to machine)).orEmpty(), id, programId, words, answers, chosen)
    }

    // ── its person has said yes ──

    /**
     * @throws NotSigned     if what the house then wants signed is not this, if it wants nothing signed, or if its person has not looked at what comes first
     * @throws SignedAlready if something went wrong after this phone had signed
     */
    @Throws(Exception::class)
    fun sign(planned: Planned): String {
        if (planned.isAnother) throw NotSigned("another code was scanned for this before. Begin anew")
        if (!planned.isLooked) throw NotSigned("something is to be looked at first")
        if (planned.isSigned) throw NotSigned("that is signed already")
        val says = planned.says.joinToString("; ")
        var signed = 0
        val expected = Expected(planned.lines) { r ->
            signed++
            planned.isSigned = true
            planned.seen()
            if (r.type == "grant" || r.type == "membership") memory.sign(r.contentId(), says, r.signedAt + r.validForSeconds * 1000)
            // What ends is forgotten when that would have ended by itself, and not now: that the house has heard of it, no phone can know.
            if (r.type == "revocation") planned.lines.firstOrNull { it.fields == r.body }?.until?.let { memory.takeBack(r.one("ofRecord").orEmpty(), says, it, phone.now()) }
        }
        val said = try { phone.call("sign", mapOf("plan" to planned.plan), expected, null) { } } catch (e: Exception) {
            // What was signed is out of this phone's hands, and the machine with the page may have used it.
            if (signed > 0) throw SignedAlready((e.message ?: "that did not work") + ". What this phone had signed by then may count. If you do it once more, there may be two: look first at what you gave", e)
            throw e
        }
        if (signed == 0) throw NotSigned("the house asked for no signature. Nothing was signed, and nothing has changed")
        if (signed < planned.lines.size) throw SignedAlready("the house asked for " + signed + " of " + planned.lines.size + " signatures, so that only a part of this was done")
        return said
    }

    private companion object {
        const val EARLIER = "Bring the machine with the page up to date: it is of an earlier version, and does not show what this phone checks by"
        const val ELSEWHERE = "Do it at a computer, or on the page for phones"
        const val APART = "what was said of that camera or microphone does not hold together"
        const val NOTICE = 60L
        /** As far as the clocks of a phone and of the house may be apart, by the protocol. */
        const val CLOCKS = 5 * 60 * 1000L
        val SORTS = setOf("camera", "microphone")
        val NAME = Regex("[a-z][a-z0-9-]{1,30}")
        val NAMED = Regex("[a-z0-9-]{1,32}")
        val SEED = Regex("[0-9a-f]{32}")
        val FOLDER = Regex("[0-9a-f]{8,32}")
        val ACT = Regex("[0-9a-f]{6,64}")
        val KNOWN = setOf("change", "who", "what", "for", "when", "from", "tokens", "times", "to", "called", "at", "sort", "seed", "once", "named")
        val KINDS = mapOf("models" to "model", "cards" to "card", "storage" to "storage", "services" to "service")
        val SERVICES = mapOf("rooms" to "have a room on %", "hand" to "ask % how it is, and keep it for themself or give it back", "upkeep" to "have % bring itself up to date and start again")
        val DEVICES = mapOf("usb" to "the usb device", "printer" to "the printer", "speakers" to "the speakers", "screen" to "the screen", "storage" to "the storage", "scanner" to "the scanner")

    }
}
