package org.wyrdsekai.hermod.phone

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The examples of PROTOCOL.md §1, "The same name", on every kind of phone. That each letter there is, is taken for what the machines of a house take it for, is looked at in `hermod-node`. */
class TwoNamesThatLookAlikeAreOneNameTest {

    @Test
    fun the_examples_of_the_paper() {
        for (same in listOf("KIM", "K. i-m", "Kirn", "\u041a\u0456m", "\u039a\u0399\u039c", "\ud835\udc0a\ud835\udc22\ud835\udc26")) assertTrue(NameKey.same("Kim", same) && NameKey.same(same, "Kim"), same)
        for (same in listOf("PauI", "Pau1")) assertTrue(NameKey.same("Paul", same), same)
        assertTrue(NameKey.same("Jos\u00e9", "Jose")); assertTrue(NameKey.same("Jose\u0301", "Jose"))
        for ((one, another) in listOf("Ella" to "Eila", "Ian" to "Lan", "Kim" to "Kim B.", "Kim" to "")) assertTrue(!NameKey.same(one, another), "$one, $another")
    }

    @Test
    fun a_name_that_is_like_two_others_is_neither() {
        for ((read, between, has) in listOf(Triple("Ian", "lan", "Lan"), Triple("Eva", "E\u03bda", "Ena"), Triple("Vick", "\u03bdick", "Nick"), Triple("Elia", "ElIa", "Ella"))) {
            assertTrue(NameKey.same(read, between) && NameKey.same(between, has) && !NameKey.same(read, has), between)
            assertTrue(!(NameKey.isOf(read, between) && NameKey.isOf(between, has)), "not both ways: $between")
        }
        for (same in listOf("kim", "\u041a\u0456m", "K. i-m")) assertTrue(NameKey.isOf(same, "Kim"), same)
        for (other in listOf("KIM", "Kirn", "", "Lee")) assertTrue(!NameKey.isOf(other, "Kim"), other)
        assertTrue(!NameKey.isOf("\u200b", ""))
    }

    @Test
    fun what_has_no_letter_and_no_digit_is_no_name_and_the_same_as_none() {
        for (none in listOf("", " ", "\u200b", "-.'", "\ud83d\ude00", "\ud800")) { assertTrue(!NameKey.isName(none)); assertTrue(!NameKey.same(none, none)) }
        assertEquals("kim", NameKey.byLetters("K\u202eIM")); assertEquals("klm", NameKey.byLook("K1rn"))
    }
}
