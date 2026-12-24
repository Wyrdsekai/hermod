package org.wyrdsekai.hermod.phone

import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/** A signature looked at by the JVM's own code, or by Android's, which goes by the same names. */
object JdkChecks : Checks {
    override fun isGood(spki: ByteArray, message: ByteArray, signature: ByteArray): Boolean = try {
        val key = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(spki))
        Signature.getInstance("Ed25519").run { initVerify(key); update(message); verify(signature) }
    } catch (e: GeneralSecurityException) {
        false
    }
}
