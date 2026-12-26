package org.wyrdsekai.hermod.phone

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A phone paired at home learns the page's outside address (such as Tailscale) from its authenticated `me` answer,
 * persists it, switches over automatically when home is unreachable, sticks to what works, and switches back when
 * returning home.
 */
class APhoneSwitchesBetweenHomeAndOutsideAutomaticallyTest {

    @Test
    fun endpoints_parse_from_me_ignore_junk_and_round_trip_storage() {
        val raw = """{
            "person": "sam",
            "ways": [
                {"url": "https://10.0.0.2:4243/", "authority": "AQID"},
                {"url": "https://north.example.ts.net:4243", "authority": ""},
                {"url": "http://insecure.example:4243", "authority": ""},
                {"url": "https://bad-b64.example:4243", "authority": "!!!not-base64!!!"},
                {"url": "https://10.0.0.2:4243", "authority": "BAUG"}
            ]
        }"""
        val parsed = Endpoint.fromMe(raw)
        assertEquals(
            listOf(
                Endpoint("https://10.0.0.2:4243", "AQID"),
                Endpoint("https://north.example.ts.net:4243", null),
            ),
            parsed,
        )
        assertEquals(parsed, Endpoint.fromKept(Endpoint.kept(parsed)))
    }

    @Test
    fun failover_switches_on_unreachable_sticks_to_working_and_does_not_mask_refusals() {
        val home = Endpoint("https://10.0.0.2:4243", "AQID")
        val outside = Endpoint("https://north.example.ts.net:4243", null)
        var homeUp = true
        var outsideUp = true
        val hits = mutableListOf<String>()
        var homeStatus = 200

        val transport = FailoverTransport(listOf(home, outside), connect = { ep ->
            Transport { path, _ ->
                hits += "${ep.base}$path"
                if (ep.base == home.base) {
                    if (!homeUp) throw Unreachable("home down")
                    Reply(homeStatus, """{"data":{"ok":true}}""")
                } else {
                    if (!outsideUp) throw Unreachable("outside down")
                    Reply(200, """{"data":{"ok":true,"via":"outside"}}""")
                }
            }
        })

        // At home: hits home directly.
        assertEquals(200, transport.post("/call", "{}").status)
        assertEquals(home, transport.current())
        assertEquals(listOf("https://10.0.0.2:4243/call"), hits)

        // A refusal (HTTP 400) from a reachable home page is returned as-is, never retried on outside.
        hits.clear()
        homeStatus = 400
        assertEquals(400, transport.post("/call", "{}").status)
        assertEquals(listOf("https://10.0.0.2:4243/call"), hits)
        homeStatus = 200

        // Leave home: home is unreachable -> fails over to outside and sticks there.
        hits.clear()
        homeUp = false
        val r1 = transport.post("/call", "{}")
        assertTrue(r1.body.contains("outside"))
        assertEquals(outside, transport.current())
        assertEquals(listOf("https://10.0.0.2:4243/call", "https://north.example.ts.net:4243/call"), hits)

        // Next call goes straight to outside without trying dead home first.
        hits.clear()
        transport.post("/call", "{}")
        assertEquals(listOf("https://north.example.ts.net:4243/call"), hits)

        // Return home with Tailscale off: outside unreachable -> switches straight back to home.
        hits.clear()
        homeUp = true
        outsideUp = false
        transport.post("/call", "{}")
        assertEquals(home, transport.current())
        assertEquals(listOf("https://north.example.ts.net:4243/call", "https://10.0.0.2:4243/call"), hits)

        // Both unreachable -> throws Unreachable.
        homeUp = false
        assertFailsWith<Unreachable> { transport.post("/call", "{}") }
    }

    @Test
    fun failover_remembers_last_working_endpoint_across_screen_transitions() {
        val home = Endpoint("https://10.0.0.2:4243", "AQID")
        val outside = Endpoint("https://north.example.ts.net:4243", null)
        var remembered: String? = null
        val hits = mutableListOf<String>()

        fun makeTransport() = FailoverTransport(
            initial = listOf(home, outside),
            connect = { ep ->
                Transport { path, _ ->
                    hits += "${ep.base}$path"
                    if (ep.base == home.base) throw Unreachable("LAN blackholed")
                    Reply(200, """{"data":{"ok":true}}""")
                }
            },
            preferredBase = remembered,
            onReached = { remembered = it.base },
        )

        // First screen opens while away from home: probes home once, fails over to outside, remembers it.
        makeTransport().post("/call", "{}")
        assertEquals(outside.base, remembered)
        assertEquals(listOf("https://10.0.0.2:4243/call", "https://north.example.ts.net:4243/call"), hits)

        // Next screen transition starts straight at outside with zero stall on the dead home IP.
        hits.clear()
        makeTransport().post("/call", "{}")
        assertEquals(listOf("https://north.example.ts.net:4243/call"), hits)
    }

    @Test
    fun phone_me_call_automatically_discovers_and_persists_outside_endpoint() {
        val home = Endpoint("https://10.0.0.2:4243", "AQID")
        val persisted = mutableListOf<List<Endpoint>>()
        val prefix = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00)
        val spki = prefix + ByteArray(32) { (it + 1).toByte() }
        val keyId = Ids.of(spki)
        val personId = Ids.of(prefix + ByteArray(32) { (it + 7).toByte() })
        val houseId = Ids.of(prefix + ByteArray(32) { (it + 13).toByte() })
        val machineId = Ids.of(prefix + ByteArray(32) { (it + 19).toByte() })
        val fakeKey = object : PhoneKey {
            override val spki: ByteArray = spki
            override fun sign(message: ByteArray): ByteArray = ByteArray(64)
        }
        val transport = FailoverTransport(
            initial = listOf(home),
            connect = {
                Transport { _, _ ->
                    Reply(
                        200,
                        """{"data":{"person":"sam","ways":[{"url":"https://10.0.0.2:4243","authority":"AQID"},{"url":"https://north.example.ts.net:4243","authority":""}]}}""",
                    )
                }
            },
            onUpdated = { persisted += it },
        )
        val phone = Phone(
            Identity(personId, keyId, houseId, machineId, first = false),
            fakeKey,
            transport,
            now = { 1_700_000_000_000L },
            random = { n -> ByteArray(n) { 1 } },
            pause = {},
        )

        phone.call("me")
        assertEquals(1, persisted.size)
        assertEquals(
            listOf(
                Endpoint("https://10.0.0.2:4243", "AQID"),
                Endpoint("https://north.example.ts.net:4243", null),
            ),
            transport.endpoints(),
        )
    }
}
