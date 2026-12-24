package org.wyrdsekai.hermod.phone.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.wyrdsekai.hermod.phone.FromSeed
import org.wyrdsekai.hermod.phone.KeyMaker
import org.wyrdsekai.hermod.phone.PhoneKey
import java.security.KeyFactory
import java.security.KeyStore
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The key of somebody whose only device this phone is. It follows from their 24 words, so that the paper brings it
 * back, and so the phone's keystore cannot make it: the keystore makes its own keys and takes none of this kind in.
 * The 32 bytes that the key follows from are kept by the app, locked with a key that the keystore does make and never
 * gives out. Whoever copies the app's files has nothing; whoever has the phone unlocked and the app has the key, as
 * with any key on a phone.
 */
object SeedKeys : KeyMaker {

    private const val LOCK = "hermod-phone-lock"

    class FromWords internal constructor(internal val seed: ByteArray) : PhoneKey {
        override val spki: ByteArray = FromSeed.spki(seed)
        private val private = KeyFactory.getInstance("Ed25519").generatePrivate(PKCS8EncodedKeySpec(FromSeed.pkcs8(seed)))
        override fun sign(message: ByteArray): ByteArray = Signature.getInstance("Ed25519").run { initSign(private); update(message); sign() }
    }

    override fun fresh(): PhoneKey = throw UnsupportedOperationException("a key of this kind follows from words")

    override fun fromSeed(seed: ByteArray): PhoneKey {
        val key = FromWords(seed.copyOf())
        // The public half is worked out apart from the system's signing. If the two did not belong together, nothing that
        // this phone signs would be believed, and its person would learn that only after writing 24 words down.
        val public = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(key.spki))
        val tried = "do they belong together".toByteArray()
        check(Signature.getInstance("Ed25519").run { initVerify(public); update(tried); verify(key.sign(tried)) }) { "this phone makes its keys otherwise" }
        return key
    }

    private fun lock(make: Boolean): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(LOCK, null) as? SecretKey)?.let { return it }
        if (!make) return null
        val maker = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        maker.init(KeyGenParameterSpec.Builder(LOCK, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return maker.generateKey()
    }

    /** The key, locked, as text to keep. */
    fun locked(key: PhoneKey): String {
        val seed = (key as? FromWords)?.seed ?: throw IllegalArgumentException("that key does not follow from words")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, lock(true)) }
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(cipher.doFinal(seed), Base64.NO_WRAP)
    }

    /** The key that was kept, or nothing if the lock is gone or the text is not what was kept. */
    fun opened(kept: String): PhoneKey? = try {
        val (iv, locked) = kept.split(":").map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, lock(false) ?: return null, GCMParameterSpec(128, iv)) }
        FromWords(cipher.doFinal(locked))
    } catch (e: Exception) {
        null
    }

    fun forget() {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(LOCK)) store.deleteEntry(LOCK)
    }
}
