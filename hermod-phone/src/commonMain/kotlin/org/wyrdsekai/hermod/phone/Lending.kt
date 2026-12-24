package org.wyrdsekai.hermod.phone

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * The model that a phone has, if it has one. The library knows of none: an app brings what its kind of phone offers.
 */
interface PhoneModel {
    /** What it is called in the house: small letters, digits, dots and dashes, 48 at most, such as `gemini-nano`. */
    val name: String

    /**
     * Answer a question.
     *
     * @param system     what the model is told about how to answer; may be empty
     * @param prompt     the question
     * @param mostTokens the most that it may write
     * @throws Exception if it cannot now; what the exception says is told to whoever asked
     */
    @Throws(Exception::class)
    fun answer(system: String, prompt: String, mostTokens: Int): Answered
}

/**
 * What a model wrote.
 *
 * @param tokens how many it read and wrote together, or below zero if it does not say: then the whole of what it was
 *               allowed is counted
 */
class Answered(val text: String, val tokens: Long = -1)

/**
 * Lends the phone's own model to the house, through the machine that serves the page. That machine offers the model for
 * the phone and lets in whoever may ask it: the phone's own person, and whom they gave it to. The phone decides one
 * thing only, and that alone: whether it lends at all. It does while [round] is called again and again, and no longer.
 *
 * It signs nothing for this but its own questions.
 *
 * @param phone a phone of its own for this, apart from the one that the screen asks with: a round waits
 */
class Lending(private val phone: Phone, private val model: PhoneModel) {

    /**
     * One round: say that the phone lends, wait some seconds for a question, and answer it if one came.
     *
     * @return whether a question was answered, or was tried and failed
     * @throws Refused     if the house says no, such as to a phone that it does not know any more
     * @throws Unreachable if the machine with the page is not reached
     */
    @Throws(Exception::class)
    fun round(): Boolean {
        val asked = Json.parseToJsonElement(phone.call("lend", mapOf("model" to model.name))).jsonObject
        val job = asked["job"]?.jsonPrimitive?.content ?: return false
        val most = (asked["tokens"]?.jsonPrimitive?.longOrNull ?: 256L).coerceIn(1L, MOST.toLong()).toInt()
        val said = try {
            val a = model.answer(asked["system"]?.jsonPrimitive?.content.orEmpty(), asked["prompt"]?.jsonPrimitive?.content.orEmpty(), most)
            if (Bytes.isWhole(a.text)) mapOf("job" to job, "text" to a.text, "tokens" to a.tokens.toString()) else mapOf("job" to job, "failed" to "what the model wrote cannot be sent as it is")
        } catch (e: Exception) {
            // Why it failed is for whoever asked, and it is the model's own words: never a path or anything of this phone.
            mapOf("job" to job, "failed" to (e.message ?: "the model failed").take(160).let { if (Bytes.isWhole(it)) it else "the model failed" })
        }
        phone.call("lent", said)
        return true
    }

    /** Say that the phone lends no more. Without this the house notices by itself, within a minute. */
    @Throws(Exception::class)
    fun stop() { phone.call("lend", mapOf("model" to model.name, "stop" to "yes")) }

    companion object {
        /** The most that a phone writes for one question, whatever it is asked for. */
        const val MOST = 1024
    }
}
