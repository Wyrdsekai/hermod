package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.Keys;
import org.wyrdsekai.hermod.Signs;
import org.wyrdsekai.hermod.phone.Endpoint;
import org.wyrdsekai.hermod.phone.FailoverTransport;
import org.wyrdsekai.hermod.phone.HttpsTransport;
import org.wyrdsekai.hermod.phone.Identity;
import org.wyrdsekai.hermod.phone.JdkKeys;
import org.wyrdsekai.hermod.phone.Phone;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end phone roaming against real dual-address {@link PageServer} instances:
 * a phone starts knowing only the home page URL, discovers the outside URL and its authority on its authenticated
 * {@code me} call (never from unauthenticated {@code /about}), and seamlessly fails over when the home listener stops.
 */
class APhoneRoamsBetweenHomeAndOutsidePageAddressesTest {

    @Test
    void paired_phone_learns_outside_url_from_me_and_fails_over_when_home_goes_away(@TempDir Path tmp) throws Exception {
        var clock = Clock.fixed(Instant.parse("2026-12-26T12:00:00Z"), ZoneOffset.UTC);
        var homeCert = PageCertificate.own(tmp.resolve("home-cert"), "127.0.0.1");
        var outsideCert = PageCertificate.own(tmp.resolve("outside-cert"), "127.0.0.2");
        var houseId = org.wyrdsekai.hermod.SigningKey.generate().id();
        var machineId = org.wyrdsekai.hermod.SigningKey.generate().id();
        var personId = org.wyrdsekai.hermod.SigningKey.generate().id();
        var phoneKey = JdkKeys.INSTANCE.fresh();
        var phoneKeyId = Keys.idOf(phoneKey.getSpki());

        var waysRef = new AtomicReference<List<PageServer.PageWay>>(List.of());
        PageServer.Answers answers = new PageServer.Answers() {
            @Override public Optional<byte[]> keyOf(String p, String k) { return p.equals(personId) && k.equals(phoneKeyId) ? Optional.of(phoneKey.getSpki()) : Optional.empty(); }
            @Override public com.fasterxml.jackson.databind.JsonNode answer(String p, Signs phone, String what, java.util.Map<String, String> args, java.util.function.Consumer<String> pieces) {
                return LocalSocket.JSON.createObjectNode().put("person", "sam").put("asked", what);
            }
            @Override public String houseId() { return houseId; }
            @Override public String houseName() { return "home"; }
            @Override public String nameOf(String p) { return "sam"; }
            @Override public List<PageServer.PageWay> ways() { return waysRef.get(); }
        };

        var pairings = new Pairings(clock);
        var seen = new HashMap<String, Instant>();
        var homePage = new PageServer("127.0.0.1", 0, homeCert, machineId, answers, pairings, seen, clock);
        var outsidePage = new PageServer("127.0.0.2", 0, outsideCert, machineId, answers, pairings, seen, clock);
        try {
            var homeUrl = "https://127.0.0.1:" + homePage.port();
            var outsideUrl = "https://127.0.0.2:" + outsidePage.port();
            var b64 = Base64.getEncoder();
            waysRef.set(List.of(
                new PageServer.PageWay(homeUrl, b64.encodeToString(homeCert.authority)),
                new PageServer.PageWay(outsideUrl, b64.encodeToString(outsideCert.authority))));

            // Unauthenticated /about does NOT expose alternate URLs.
            var about = new HttpsTransport(homeUrl, HttpsTransport.Companion.authority(homeCert.authority)).post("/about", "{}");
            assertThat(about.getStatus()).isEqualTo(200);
            assertThat(about.getBody()).doesNotContain("ways").doesNotContain("127.0.0.2");

            // Phone starts knowing ONLY the home URL (as paired on home Wi-Fi).
            var saved = new ArrayList<List<Endpoint>>();
            var initial = new Endpoint(homeUrl, b64.encodeToString(homeCert.authority));
            var transport = new FailoverTransport(
                List.of(initial),
                ep -> HttpsTransport.Companion.forEndpoint(ep, 2_000),
                fresh -> { saved.add(fresh); return kotlin.Unit.INSTANCE; });
            var random = new SecureRandom();
            var phone = new Phone(
                new Identity(personId, phoneKeyId, houseId, machineId, false, false),
                phoneKey,
                transport,
                () -> clock.instant().toEpochMilli(),
                n -> { var b = new byte[n]; random.nextBytes(b); return b; },
                ms -> { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } return kotlin.Unit.INSTANCE; },
                q -> null);

            // First authenticated `me` call discovers both URLs and persists them.
            var me = phone.call("me", java.util.Map.of());
            assertThat(me).contains("127.0.0.2");
            assertThat(saved).hasSize(1);
            assertThat(transport.endpoints()).hasSize(2);
            assertThat(transport.current().getBase()).isEqualTo(homeUrl);

            // Now leave home: stop the home listener completely.
            homePage.close();

            // Next call transparently fails over to the outside HTTPS listener (verifying its pinned CA!).
            var status = phone.call("status", java.util.Map.of());
            assertThat(status).contains("\"asked\":\"status\"");
            assertThat(transport.current().getBase()).isEqualTo(outsideUrl);
        } finally {
            homePage.close();
            outsidePage.close();
        }
    }
}
