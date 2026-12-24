package org.wyrdsekai.hermod.phone.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.wyrdsekai.hermod.phone.PhoneKey
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/**
 * This phone's key, in the keystore of the phone itself. It is made there and never leaves: the app can have
 * something signed with it and cannot read it, and neither can anybody who copies the app's files.
 */
object KeystoreKeys {

    private const val KEPT_AS = "hermod-phone"

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private class Held(private val private: PrivateKey, override val spki: ByteArray) : PhoneKey {
        override fun sign(message: ByteArray): ByteArray = Signature.getInstance("Ed25519").run { initSign(private); update(message); sign() }
    }

    /** A new key in the place of any that was there. */
    fun fresh(): PhoneKey {
        forget()
        val maker = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        maker.initialize(KeyGenParameterSpec.Builder(KEPT_AS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("ed25519"))
            .setDigests(KeyProperties.DIGEST_NONE)
            .build())
        maker.generateKeyPair()
        return held() ?: throw IllegalStateException("this phone's keystore did not keep the key")
    }

    /** The key that is there, or nothing. */
    fun held(): PhoneKey? {
        val store = store()
        val private = store.getKey(KEPT_AS, null) as? PrivateKey ?: return null
        val public = store.getCertificate(KEPT_AS)?.publicKey ?: return null
        return Held(private, public.encoded)
    }

    /** What guards the key on this phone, as the phone itself says it, in words for its person. */
    fun guardedBy(): String {
        val private = store().getKey(KEPT_AS, null) as? PrivateKey ?: return "nothing: there is no key"
        return try {
            // The keystore calls this kind of key by a number that its own key factory does not know; it is asked as for any key on a curve.
            val info = java.security.KeyFactory.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").getKeySpec(private, android.security.keystore.KeyInfo::class.java)
            when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> "a chip of its own in this phone, made for keys"
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "the guarded part of this phone's processor"
                KeyProperties.SECURITY_LEVEL_SOFTWARE -> "Android itself, in software"
                KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> "guarded hardware of this phone"
                else -> "this phone's keystore"
            }
        } catch (e: Exception) {
            android.util.Log.w("hermod", "what guards the key is not told", e)
            "this phone's keystore"
        }
    }

    fun forget() {
        val store = store()
        if (store.containsAlias(KEPT_AS)) store.deleteEntry(KEPT_AS)
    }
}
