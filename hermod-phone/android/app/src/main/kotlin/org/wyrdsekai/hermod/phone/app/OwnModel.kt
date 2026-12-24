package org.wyrdsekai.hermod.phone.app

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Feature
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.SystemInstruction
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.runBlocking
import org.wyrdsekai.hermod.phone.Answered
import org.wyrdsekai.hermod.phone.PhoneModel

/**
 * The model that this phone has of its own, where it has one: Google's Gemini Nano, which the system keeps and which
 * runs on the phone itself. Only some phones have it, and the system answers for it only while the app that asks is on
 * the screen. Nothing is fetched from anywhere but what the system fetches for itself.
 *
 * Everything here waits, and is called away from the screen's thread.
 */
internal object OwnModel {

    /** What there is: a model to lend; or one that the system could fetch first; or none, and then why. */
    class Found(val model: PhoneModel?, val fetchable: Boolean, val why: String)

    fun look(): Found = try {
        val client = Generation.getClient()
        when (runBlocking { client.checkStatus() }) {
            FeatureStatus.AVAILABLE -> Found(GeminiNano(client, runBlocking { client.getAvailableFeatures() }.contains(Feature.SYSTEM_PROMPT)), false, "")
            FeatureStatus.DOWNLOADABLE -> Found(null, true, "The system has not fetched it yet.").also { client.close() }
            FeatureStatus.DOWNLOADING -> Found(null, false, "The system is fetching it now. Look again in a while.").also { client.close() }
            else -> Found(null, false, "The system says that this phone has none.").also { client.close() }
        }
    } catch (e: Exception) {
        Found(null, false, inWords(e))
    }

    /** Have the system fetch the model. It is large, and this returns when it is there. */
    fun fetch() {
        val client = Generation.getClient()
        try {
            runBlocking {
                // Until the system says that it is there, or that it failed; what it says of how far it is, nobody is shown.
                client.download().firstOrNull { status ->
                    if (status is DownloadStatus.DownloadFailed) throw IllegalStateException(inWords(status.e))
                    status is DownloadStatus.DownloadCompleted
                }
            }
        } finally {
            client.close()
        }
    }

    private class GeminiNano(private val client: GenerativeModel, private val takesSystem: Boolean) : PhoneModel {
        override val name = "gemini-nano"

        override fun answer(system: String, prompt: String, mostTokens: Int): Answered {
            // Where the model takes no word about how to answer, that word goes before the question.
            val request = if (system.isNotBlank() && takesSystem) generateContentRequest(SystemInstruction(system), TextPart(prompt)) { maxOutputTokens = mostTokens }
                else generateContentRequest(TextPart(if (system.isBlank()) prompt else system + "\n\n" + prompt)) { maxOutputTokens = mostTokens }
            val said = try { runBlocking { client.generateContent(request) } } catch (e: Exception) { throw IllegalStateException(inWords(e)) }
            return Answered(said.candidates.firstOrNull()?.text.orEmpty(), said.usageMetadata?.totalTokenCount?.toLong() ?: -1)
        }
    }

    /** Why not, for whoever asked: the kind of trouble, and nothing of this phone. */
    private fun inWords(e: Exception): String = when ((e as? GenAiException)?.errorCode) {
        null -> "the phone's model could not be asked"
        GenAiException.ErrorCode.BUSY -> "the phone's model is busy"
        GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> "the phone has answered as much as its system lets it for now"
        GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> "the app is not on the phone's screen"
        GenAiException.ErrorCode.REQUEST_TOO_LARGE -> "the question is too long for the phone's model"
        GenAiException.ErrorCode.NOT_AVAILABLE, GenAiException.ErrorCode.FEATURE_NOT_FOUND, GenAiException.ErrorCode.NOT_SUPPORTED -> "this phone has no model of its own, or its system has not made it ready yet"
        GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE, GenAiException.ErrorCode.AICORE_INCOMPATIBLE -> "the phone's system needs an update before its model answers"
        GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE -> "the phone has no room for its model"
        else -> "the phone's model failed (" + (e as GenAiException).errorCode + ")"
    }
}
