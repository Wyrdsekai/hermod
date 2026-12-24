package org.wyrdsekai.hermod.phone

/**
 * A name as a phone shows it. Whoever lets somebody in chooses the name, and it stands in the middle of a sentence that is
 * read before something is signed: so it can bring no brackets and nothing that looks as if the phone had said it, it is not
 * long, and where it is written in letters of several alphabets that is said, because one letter can look like another.
 */
internal object Names {
    private const val MOST = 40

    fun shown(name: String): String {
        val s = plain(name).map { if (it.isLetter() || it in '0'..'9' || it in "._'-" || it.category in MARKS) it else if (it.isWhitespace()) ' ' else '_' }.joinToString("").trim()
        return if (s.length <= MOST) s.ifEmpty { "somebody without a name" } else s.take(MOST).trimEnd() + "\u2026"
    }

    /** Whether letters of more than one alphabet are in it. A letter of none that is known here counts as one of another. */
    fun isMixed(name: String): Boolean = plain(name).filter { it.isLetter() }.map(::alphabet).distinct().size > 1

    private val MARKS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK)

    private fun alphabet(c: Char): String = when (c.code) {
        in 0x41..0x24F, in 0x1E00..0x1EFF -> "Latin"
        in 0x370..0x3FF, in 0x1F00..0x1FFF -> "Greek"
        in 0x400..0x52F, in 0x1C80..0x1C8F, in 0x2DE0..0x2DFF, in 0xA640..0xA69F -> "Cyrillic"
        in 0x3040..0x30FF, in 0x3400..0x4DBF, in 0x4E00..0x9FFF, in 0xF900..0xFAFF, 0x3005 -> "Japanese or Chinese"
        in 0x1100..0x11FF, in 0x3130..0x318F, in 0xAC00..0xD7AF -> "Korean"
        else -> "block " + (c.code shr 8)
    }
}
