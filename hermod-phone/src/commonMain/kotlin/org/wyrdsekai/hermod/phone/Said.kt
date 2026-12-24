package org.wyrdsekai.hermod.phone

/** For how long something is given, as it is said to the house, such as `3d`; in seconds; and in words. */
internal class Lasting private constructor(val said: String, val seconds: Long, val words: String) {
    companion object {
        private val WRITTEN = Regex("([0-9]{1,5}) *(m|h|d|minutes?|hours?|days?)")
        private val WORDS = mapOf("10m" to "ten minutes", "3h" to "three hours", "1d" to "a day", "3d" to "three days", "7d" to "a week", "30d" to "a month", "365d" to "a year")

        /** @param text nothing for a year, which is as long as the house gives anything when nobody says */
        fun of(text: String): Lasting {
            val m = WRITTEN.matchEntire(text.trim().ifEmpty { "365d" }) ?: throw IllegalArgumentException("A time is written like 30m, 2h or 3d")
            val n = m.groupValues[1].toLong()
            val unit = m.groupValues[2].first()
            val seconds = n * when (unit) { 'm' -> 60L; 'h' -> 3600L; else -> 86_400L }
            require(seconds in 60..Line.YEAR) { "From a minute to a year" }
            val short = "$n$unit"
            return Lasting(short, seconds, WORDS[short] ?: (n.toString() + when (unit) { 'm' -> " minute"; 'h' -> " hour"; else -> " day" } + if (n == 1L) "" else "s"))
        }
    }
}

/** Days and hours as a grant has them, such as `sat,sun 09:00-18:00`, and in words. */
internal class Hours private constructor(val windows: List<String>, val words: String) {
    companion object {
        private val DAYS = linkedMapOf("mon" to "Mondays", "tue" to "Tuesdays", "wed" to "Wednesdays", "thu" to "Thursdays", "fri" to "Fridays", "sat" to "Saturdays", "sun" to "Sundays")
        private const val HOUR = "([01][0-9]|2[0-3]):[0-5][0-9]"
        private val SPAN = Regex("$HOUR-$HOUR")
        val ALWAYS = Hours(emptyList(), "")

        /** From what was chosen on a screen: days such as `sat,sun`, nothing for every day; and from when until when, or neither. */
        fun of(days: String, from: String, till: String, zone: String): Hours {
            require(from.isBlank() == till.isBlank()) { "Say both from when and until when, or neither" }
            if (days.isBlank() && from.isBlank()) return ALWAYS
            return of(days.replace(" ", "").ifEmpty { "daily" } + " " + if (from.isBlank()) "all-day" else from.trim() + "-" + till.trim(), zone)
        }

        /**
         * @param text as the house writes it, several with a semicolon between them
         * @param zone by which clock the house counts; whoever travels reads another on their own phone
         */
        fun of(text: String, zone: String): Hours {
            if (text.isBlank()) return ALWAYS
            val each = text.split(";").map { window ->
                val p = window.trim().split(" ")
                require(p.size == 2) { "Hours are written like sat,sun 09:00-18:00" }
                val named = p[0].split(",")
                require(p[0] == "daily" || named.all { it in DAYS }) { "Those are no days" }
                val days = DAYS.keys.filter { p[0] == "daily" || it in named }
                val all = p[1] == "all-day"
                require(all || SPAN.matches(p[1]) && p[1].substringBefore('-') != p[1].substringAfter('-')) { "An hour is written like 09:00, and the two are not the same" }
                Pair((if (days.size == DAYS.size) "daily" else days.joinToString(",")) + " " + p[1],
                    (if (days.size == DAYS.size) "every day" else "on " + days.joinToString(", ") { DAYS.getValue(it) }) + if (all) "" else ", " + p[1].replace("-", " to "))
            }
            return Hours(each.map { it.first }, ", " + each.joinToString(" and ") { it.second } + " by the clock of the house" + if (zone.isEmpty()) "" else " ($zone)")
        }
    }
}

/** What of the house a change is about, as the house's list names it, and in words. */
internal class Thing(val said: String, val on: String, val target: Map<String, String>, val may: String, val words: String, val notice: Long)
