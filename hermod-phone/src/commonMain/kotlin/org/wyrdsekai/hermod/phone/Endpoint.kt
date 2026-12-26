package org.wyrdsekai.hermod.phone

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * One HTTPS address where the machine serves the page, with the base64-encoded DER of its self-signed authority
 * (or null when served under a publicly trusted certificate such as Tailscale HTTPS).
 */
data class Endpoint(val base: String, val authorityBase64: String? = null) {

    init {
        require(base.startsWith("https://")) { "a page is reached over https" }
    }

    fun normalized(): Endpoint = Endpoint(base.trimEnd('/'), authorityBase64?.takeIf { it.isNotEmpty() })

    companion object {
        private const val MOST = 8

        /**
         * Reads the `ways` array that an authenticated `me` call returns when the page listens on multiple networks
         * (for example, home LAN and Tailscale). Malformed or non-HTTPS entries are ignored.
         */
        fun fromMe(json: String): List<Endpoint> {
            val root = runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonObject ?: return emptyList()
            val ways = root["ways"] as? JsonArray ?: return emptyList()
            val out = mutableListOf<Endpoint>()
            val seen = mutableSetOf<String>()
            for (item in ways) {
                if (out.size >= MOST) break
                val o = item as? JsonObject ?: continue
                val url = o["url"]?.jsonPrimitive?.takeIf { it.isString }?.content?.trimEnd('/') ?: continue
                if (!url.startsWith("https://") || !seen.add(url)) continue
                val auth = o["authority"]?.jsonPrimitive?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }
                if (auth != null && runCatching { Bytes.fromBase64(auth) }.isFailure) continue
                out += Endpoint(url, auth)
            }
            return out
        }

        /** Serializes a list of endpoints for local app storage. */
        fun kept(endpoints: List<Endpoint>): String = buildJsonArray {
            for (e in endpoints.take(MOST)) {
                val n = e.normalized()
                add(buildJsonObject {
                    put("url", n.base)
                    n.authorityBase64?.let { put("authority", it) }
                })
            }
        }.toString()

        /** Reads back a list written by [kept]. Returns empty on invalid input. */
        fun fromKept(text: String): List<Endpoint> {
            if (text.isBlank()) return emptyList()
            val arr = runCatching { Json.parseToJsonElement(text).jsonArray }.getOrNull() ?: return emptyList()
            val out = mutableListOf<Endpoint>()
            val seen = mutableSetOf<String>()
            for (item in arr) {
                if (out.size >= MOST) break
                val o = item as? JsonObject ?: continue
                val url = o["url"]?.jsonPrimitive?.takeIf { it.isString }?.content?.trimEnd('/') ?: continue
                if (!url.startsWith("https://") || !seen.add(url)) continue
                val auth = o["authority"]?.jsonPrimitive?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }
                out += Endpoint(url, auth)
            }
            return out
        }
    }
}

/**
 * Tries a phone's known page endpoints (home LAN first, then outside such as Tailscale) and remembers whichever one
 * just worked so subsequent calls do not stall on an unreachable network while away from home or back at home.
 *
 * Only switches endpoints on [Unreachable]; a refusal or HTTP error from a reachable page is returned directly.
 */
class FailoverTransport(
    initial: List<Endpoint>,
    private val connect: (Endpoint) -> Transport,
    private val onUpdated: (List<Endpoint>) -> Unit = {},
    preferredBase: String? = null,
    private val onReached: (Endpoint) -> Unit = {},
) : Transport {

    constructor(
        initial: List<Endpoint>,
        connect: (Endpoint) -> Transport,
        onUpdated: (List<Endpoint>) -> Unit,
    ) : this(initial, connect, onUpdated, null, {})

    private var list: List<Endpoint>
    private var currentIndex: Int = 0
    private val cache = mutableMapOf<Endpoint, Transport>()

    init {
        val cleaned = deduplicate(initial)
        require(cleaned.isNotEmpty()) { "at least one page endpoint is needed" }
        list = cleaned
        if (!preferredBase.isNullOrBlank()) {
            val wanted = preferredBase.trimEnd('/')
            val idx = list.indexOfFirst { it.base == wanted }
            if (idx >= 0) currentIndex = idx
        }
    }

    fun endpoints(): List<Endpoint> = list

    fun current(): Endpoint = list[currentIndex]

    /**
     * Updates the known endpoints (typically from an authenticated `me` answer) while keeping [current] pointing at
     * whichever endpoint is currently working if it is still listed.
     */
    fun update(fresh: List<Endpoint>) {
        val cleaned = deduplicate(fresh)
        if (cleaned.isEmpty() || cleaned == list) return
        val activeBase = list[currentIndex].base
        list = cleaned
        val idx = list.indexOfFirst { it.base == activeBase }
        currentIndex = if (idx >= 0) idx else 0
        cache.keys.retainAll(list.toSet())
        onUpdated(list)
    }

    override fun post(path: String, json: String): Reply {
        val snapshot = list
        val first = currentIndex.coerceIn(0, snapshot.lastIndex)
        var lastError: Unreachable? = null
        val order = buildList(snapshot.size) {
            add(first)
            for (i in snapshot.indices) if (i != first) add(i)
        }
        for (i in order) {
            val ep = snapshot[i]
            val t = cache.getOrPut(ep) { connect(ep) }
            try {
                val reply = t.post(path, json)
                val nowIdx = list.indexOfFirst { it.base == ep.base }
                if (nowIdx >= 0) currentIndex = nowIdx
                onReached(ep)
                return reply
            } catch (e: Unreachable) {
                lastError = e
            }
        }
        throw lastError ?: Unreachable("the machine with the page was not reached")
    }

    private fun deduplicate(raw: List<Endpoint>): List<Endpoint> {
        val out = mutableListOf<Endpoint>()
        val seen = mutableSetOf<String>()
        for (e in raw) {
            val n = e.normalized()
            if (seen.add(n.base)) out += n
        }
        return out
    }
}
