package org.wyrdsekai.hermod.phone.app

import org.wyrdsekai.hermod.phone.PhoneModel

/** A build that is given to people lends the phone's real model or none, and reads codes with its camera. */
internal object Pretend {
    /** What another app hands over is not taken for what the camera saw: it would say who somebody is. */
    fun willScan(text: String) {}

    fun scanned(): String? = null

    fun model(asked: Boolean): PhoneModel? = null
}
