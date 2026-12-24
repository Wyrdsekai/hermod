package org.wyrdsekai.hermod.phone

/** What the machine with the page said: the number that HTTP gives, and the text. */
class Reply(val status: Int, val body: String)

/**
 * The way to the machine that serves the page. Each kind of machine brings its own, and it decides nothing: it sends,
 * and gives back what came. It has to know whom it speaks with, by the certificate of the house or of a public name.
 */
fun interface Transport {
    /**
     * POST to a path such as `/call`, with `Content-Type: application/json` and a length, never in pieces.
     *
     * @throws Unreachable if nothing came back
     */
    fun post(path: String, json: String): Reply
}
