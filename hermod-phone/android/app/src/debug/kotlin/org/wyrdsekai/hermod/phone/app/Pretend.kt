package org.wyrdsekai.hermod.phone.app

import org.wyrdsekai.hermod.phone.Answered
import org.wyrdsekai.hermod.phone.PhoneModel

/**
 * In a build for trying out only: a code that is handed over in the place of the camera; and a model that is none, for a phone or an emulator that has no model of its own, so that
 * lending can be walked through. The app takes it when it is started with `--es model pretend`. A build that is given to
 * people has the other file of this name, which knows of no such thing.
 */
internal object Pretend {
    private var next: String? = null

    /** What the camera would read next: an emulator has none that could be pointed at another phone (`--es scanned <text>`). */
    fun willScan(text: String) { next = text }

    fun scanned(): String? = next.also { next = null }

    fun model(asked: Boolean): PhoneModel? = if (!asked) null else object : PhoneModel {
        override val name = "pretend-phone"
        override fun answer(system: String, prompt: String, mostTokens: Int) = Answered("the phone says: $prompt", 9)
    }
}
