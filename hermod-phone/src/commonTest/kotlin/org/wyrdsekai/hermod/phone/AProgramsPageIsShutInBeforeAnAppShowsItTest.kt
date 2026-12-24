package org.wyrdsekai.hermod.phone

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * An app is handed a program's page as the program wrote it. Before it is loaded, the rule that lets it fetch nothing
 * is written at its top, ahead of anything of the program's; and what the page then says over the bridge is read as
 * one thing said, or as nothing.
 */
class AProgramsPageIsShutInBeforeAnAppShowsItTest {

    private val top = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:\"><script>"

    @Test
    fun the_rule_is_at_the_top_before_anything_of_the_programs_and_the_page_stays_the_kind_that_it_was() {
        assertEquals("default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:", Framed.RULE)
        val page = Framed.page("<!DOCTYPE html><script>first()</script><p>x")
        assertTrue(page.startsWith("<!DOCTYPE html>$top"), page.take(200))
        assertTrue(page.endsWith("</script><script>first()</script><p>x"))
        assertTrue(page.indexOf("Content-Security-Policy") < page.indexOf("first()"))
        assertTrue(Framed.page("\n <!-- a\nnote --> <!doctype html PUBLIC \"x\">\n<p>x").startsWith("\n <!-- a\nnote --> <!doctype html PUBLIC \"x\">$top"))
        assertTrue(Framed.page("<p>no kind said<!doctype html>").startsWith(top), "a kind said later is not the kind of the page")
        assertTrue(Framed.page("").startsWith(top))
        // The program's own text is all there, after what was put in.
        val own = "<html><body onload=\"go()\">\u8a9e</body></html>"
        assertTrue(Framed.page("<!doctype html>$own").endsWith("</script>$own"))
        assertTrue(Framed.page(own).contains("window, 'house'"))
    }

    @Test
    fun what_a_page_says_is_one_thing_said_or_nothing() {
        val said = Framed.said("{\"say\":\"open 3\",\"id\":7}")!!
        assertEquals(7, said.id)
        assertEquals("open 3", said.text)
        assertNull(Framed.said("not json"))
        assertNull(Framed.said("[1]"))
        assertNull(Framed.said("{\"say\":\"\",\"id\":1}"), "nothing said")
        assertNull(Framed.said("{\"say\":3,\"id\":1}"))
        assertNull(Framed.said("{\"say\":\"x\",\"id\":\"1\"}"))
        assertNull(Framed.said("{\"say\":\"x\"}"))
        assertNull(Framed.said("{\"say\":\"x\",\"id\":1,\"program\":\"another\"}"), "a page does not say to whom")
        assertNull(Framed.said("{\"say\":\"" + "x".repeat(Framed.MOST + 1) + "\",\"id\":1}"), "too much at once")
    }

    @Test
    fun an_answer_is_handed_back_as_words_whatever_is_in_them() {
        assertEquals("house.answered({\"id\":7,\"text\":\"it said \\\"yes\\\"\\n</script>\"})", Framed.answered(7, "it said \"yes\"\n</script>"))
        assertEquals("house.answered({\"id\":7,\"failed\":\"you may not ask that\"})", Framed.failed(7, "you may not ask that"))
    }
}
