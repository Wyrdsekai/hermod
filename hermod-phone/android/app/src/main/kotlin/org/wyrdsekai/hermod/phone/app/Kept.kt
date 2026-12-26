package org.wyrdsekai.hermod.phone.app

import android.content.Context
import android.util.Base64
import org.wyrdsekai.hermod.phone.Endpoint
import org.wyrdsekai.hermod.phone.Identity
import org.wyrdsekai.hermod.phone.Keeps

/**
 * What the app keeps from one start to the next: who this phone is to the house, where the page is, and which
 * authority it believes there. None of it is secret; the key is in the phone's keystore.
 */
class Kept(context: Context) : Keeps {

    private val file = context.getSharedPreferences("house", Context.MODE_PRIVATE)

    fun who(): Identity? = file.getString("who", null)?.let { runCatching { Identity.from(it) }.getOrNull() }

    fun base(): String = file.getString("base", "") ?: ""

    /** The authority of the house, or nothing where the page has a certificate that everybody believes. */
    fun authority(): ByteArray? = file.getString("authority", null)?.let { Base64.decode(it, Base64.NO_WRAP) }

    /** Every known page endpoint (home and optional outside), falling back to the single paired base URL. */
    fun endpoints(): List<Endpoint> {
        val saved = Endpoint.fromKept(file.getString("endpoints", "") ?: "")
        if (saved.isNotEmpty()) return saved
        val b = base()
        if (b.isEmpty()) return emptyList()
        return listOf(Endpoint(b, file.getString("authority", null)))
    }

    fun keepEndpoints(endpoints: List<Endpoint>) {
        if (endpoints.isEmpty()) return
        file.edit().putString("endpoints", Endpoint.kept(endpoints)).apply()
    }

    /** Whether somebody has signed for this phone yet, as far as it knows. */
    fun known(): Boolean = file.getBoolean("known", false)

    /** The key of somebody who has only this phone, locked ([SeedKeys.locked]); nothing for a phone whose key is in the keystore. */
    fun lockedKey(): String? = file.getString("key", null)

    /** @param lockedKey for somebody who has only this phone, their key, locked; nothing for a key that the keystore holds */
    fun keep(who: Identity, base: String, authority: ByteArray?, lockedKey: String? = null) {
        file.edit().putString("who", who.kept()).putString("base", base).putBoolean("known", false).remove("endpoints").apply {
            if (authority == null) remove("authority") else putString("authority", Base64.encodeToString(authority, Base64.NO_WRAP))
            if (lockedKey == null) remove("key") else putString("key", lockedKey)
        }.apply()
    }

    fun isKnown() { file.edit().putBoolean("known", true).apply() }

    /** What the library knows by itself: whom it has looked at, and what this phone signed. It goes with the house. */
    override fun kept(): String = file.getString("knows", "") ?: ""

    override fun keep(text: String) { file.edit().putString("knows", text).commit() } // written before the signature leaves the phone

    fun forget() { file.edit().clear().apply() }
}
