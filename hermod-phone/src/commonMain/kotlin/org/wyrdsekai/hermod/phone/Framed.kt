package org.wyrdsekai.hermod.phone

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * A page of a program's own, as an app shows it. A program of the house may answer with a page: HTML in one piece,
 * handed over as text. It is the program's and not the house's, so an app shows it shut in: in a web view that
 * fetches nothing and goes nowhere, under a bar that the app draws, and never where the app asks its person to sign
 * something or to type a PIN.
 *
 * This is the part of that which is the same on every phone: the rule that is written into the page, the way for the
 * page to say something to its program, and reading what it said. The web view is the app's to set up: no network,
 * no files, nothing kept, every navigation refused.
 */
object Framed {

    /** What a program's page may load: what it brought itself, and nothing from anywhere. */
    const val RULE: String = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:"

    /** On Android the app gives the page an object of this name with one function, `post(text)`. */
    const val BRIDGE: String = "houseBridge"

    /** On iOS the app gives the page a message handler of this name. */
    const val HANDLER: String = "house"

    /** So much a page says at once, and no more. */
    const val MOST: Int = 100_000

    /** Where a page begins: after what says which kind of page it is, so that it stays that kind. */
    private val TOP = Regex("^(?:\\s|<!--[\\s\\S]*?-->)*(?:<!doctype[^>]*>)?", RegexOption.IGNORE_CASE)

    private const val SAYS = """(() => {
  const waits = new Map();
  let n = 0;
  const up = m => {
    const k = window.webkit;
    if (k && k.messageHandlers && k.messageHandlers.house) k.messageHandlers.house.postMessage(m);
    else if (window.houseBridge) window.houseBridge.post(m);
    else throw new Error('there is nobody to tell');
  };
  Object.defineProperty(window, 'house', {value: Object.freeze({
    say: text => new Promise((yes, no) => {
      const id = ++n;
      waits.set(id, [yes, no]);
      try { up(JSON.stringify({say: String(text), id})); } catch (e) { waits.delete(id); no(e); }
    }),
    answered: m => {
      const w = m && waits.get(m.id);
      if (!w) return;
      waits.delete(m.id);
      if (typeof m.failed === 'string') w[1](new Error(m.failed)); else w[0](String(m.text === undefined ? '' : m.text));
    }
  })});
})();"""

    /**
     * The program's page as an app loads it: with the rule put at its top, before anything of the program's, and with
     * `house.say(text)`, by which the page tells its program something and is given the answer.
     */
    fun page(html: String): String {
        val at = TOP.find(html)?.takeIf { it.range.first == 0 }?.let { it.range.last + 1 } ?: 0
        return html.substring(0, at) + "<meta http-equiv=\"Content-Security-Policy\" content=\"$RULE\"><script>$SAYS</script>" + html.substring(at)
    }

    /** Something that a page said: which of its questions it is, and the words. They go to its program as `say` with `frame`. */
    class Said(val id: Int, val text: String)

    /** Read what came over the bridge. Nothing, when it is not something said: an app answers nothing then. */
    fun said(message: String): Said? = try {
        val o = Json.parseToJsonElement(message).jsonObject
        val id = o["id"]?.jsonPrimitive?.takeIf { !it.isString }?.intOrNull
        val text = o["say"]?.jsonPrimitive?.takeIf { it.isString }?.content
        if (id == null || text.isNullOrEmpty() || text.length > MOST || o.size != 2) null else Said(id, text)
    } catch (e: Exception) {
        null
    }

    /** The script by which an app hands the page its program's answer. */
    fun answered(id: Int, text: String): String = "house.answered(" + buildJsonObject { put("id", id); put("text", text) } + ")"

    /** The script by which an app tells the page that there is no answer, and why. */
    fun failed(id: Int, why: String): String = "house.answered(" + buildJsonObject { put("id", id); put("failed", why) } + ")"
}
