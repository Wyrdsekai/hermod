package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.nats.client.Connection;
import io.nats.client.NKey;
import io.nats.client.Nats;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.nats.Carriers;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A carrier can carry on a second address (such as Tailscale) without binding 0.0.0.0: {@link Forwarder} passes raw
 * TCP bytes to the primary address and retries binding if the second address comes up late; {@link Install} accepts
 * comma-separated {@code --carry} addresses or {@code --tailscale}; and {@code firewall.sh} opens both while keeping
 * inter-carrier traffic on the primary address alone.
 */
class ACarrierAnswersAtASecondAddressTest {

    @Test
    void forwarder_passes_bytes_both_ways_and_retries_binding_when_address_appears_late() throws Exception {
        try (var backend = new ServerSocket(0, 8, InetAddress.getLoopbackAddress())) {
            int backendPort = backend.getLocalPort();
            var echo = new Thread(() -> {
                try (var s = backend.accept()) {
                    var buf = new byte[1024];
                    int n = s.getInputStream().read(buf);
                    if (n > 0) s.getOutputStream().write(("echo:" + new String(buf, 0, n, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
                } catch (IOException ignored) { /* done */ }
            });
            echo.setDaemon(true);
            echo.start();

            // Hold the secondary port briefly to simulate Tailscale not yet having its address up at boot.
            var blocker = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            int secondaryPort = blocker.getLocalPort();
            try (var forwarder = new Forwarder("127.0.0.1:" + secondaryPort, "127.0.0.1:" + backendPort, Duration.ofMillis(50))) {
                Thread.sleep(120);
                assertThat(forwarder.isBound()).isFalse();

                // Now the secondary address comes up: Forwarder binds automatically without a restart.
                blocker.close();
                long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
                while (!forwarder.isBound() && System.nanoTime() < until) Thread.sleep(20);
                assertThat(forwarder.isBound()).isTrue();

                try (var client = new Socket(InetAddress.getLoopbackAddress(), secondaryPort)) {
                    client.setSoTimeout(3000);
                    client.getOutputStream().write("hello-outside".getBytes(StandardCharsets.UTF_8));
                    client.shutdownOutput();
                    var reply = new String(client.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                    assertThat(reply).isEqualTo("echo:hello-outside");
                }
            }
        }
    }

    @Test
    void install_accepts_dual_carry_and_tailscale_flag_and_opens_both_firewall_rules(@TempDir Path tmp) throws Exception {
        var dist = Path.of(System.getProperty("hermod.dist"));
        var cache = Files.createDirectories(tmp.resolve("cache"));
        Files.writeString(cache.resolve("nats-server-linux-amd64"), "fake-nats");

        var ran = new ArrayList<String>();
        var said = new ArrayList<String>();
        var signedChanges = new ArrayList<Map<String, String>>();
        var carrierRecord = new String[]{""};

        Install.Shell remote = (cmd, in) -> {
            ran.add(cmd);
            if (cmd.equals("sh -s")) {
                return """
                    system=Linux
                    processor=x86_64
                    name=north
                    user=sam
                    service=systemd
                    java=25
                    root=yes
                    hermod=yes
                    runtime=yes
                    kind=java
                    firewall=active
                    addresses=eth0:10.0.0.2/24 tailscale0:100.64.0.2/32
                    free=5000
                    """;
            }
            if (cmd.contains("tailscale status --json")) {
                return "{\"BackendState\":\"Running\",\"Self\":{\"TailscaleIPs\":[\"100.64.0.2\",\"fd7a::2\"]},\"CertDomains\":[\"north.example.ts.net\"]}";
            }
            if (cmd.equals("mktemp -d")) return "/tmp/hermod-test";
            if (cmd.contains("install.sh")) return "hermod: installed\nended=0\n";
            if (cmd.contains("id -un")) return "sam";
            if (cmd.contains("keys --machine")) return "{\"key\":\"KEY1\",\"natsKey\":\"UKEY1\",\"house\":\"\",\"cert\":\"CERT1\"}";
            if (cmd.contains("join")) return "this machine is in the house";
            if (cmd.contains("firewall.sh add")) return "4222/tcp ALLOW # hermod";
            return "";
        };

        Install.Ask here = (what, args) -> switch (what) {
            case "me" -> LocalSocket.JSON.createObjectNode().put("house", "house1").put("person", "p1");
            case "carriers" -> {
                ObjectNode o = LocalSocket.JSON.createObjectNode();
                var a = o.putArray("carriers");
                if (!carrierRecord[0].isEmpty()) {
                    a.addObject().put("name", "north").put("at", carrierRecord[0]).put("host", "north").put("here", false);
                }
                a.addObject().put("name", "south").put("at", "10.0.0.3:4222").put("host", "south").put("here", false);
                yield o;
            }
            case "plan" -> {
                signedChanges.add(new LinkedHashMap<>(args));
                carrierRecord[0] = args.getOrDefault("at", "");
                ObjectNode o = LocalSocket.JSON.createObjectNode().put("plan", "plan1");
                o.putArray("says").add("north will carry at " + args.get("at"));
                yield o;
            }
            case "sign" -> {
                ObjectNode o = LocalSocket.JSON.createObjectNode();
                o.putObject("given").put("owner", "house1");
                yield o;
            }
            default -> LocalSocket.JSON.createObjectNode();
        };

        var southRan = new ArrayList<String>();
        Install.Shell south = (cmd, in) -> { southRan.add(cmd); return "ok"; };

        var install = new Install(remote, here, q -> q.contains("Go on?") ? "yes" : "passphrase1234", said::add, Map.of("north", remote, "south", south), cache, Kind.JAVA);
        install.install(dist, Map.of("carry", "10.0.0.2", "tailscale", "yes"), "north", false);

        assertThat(signedChanges).hasSize(1);
        assertThat(signedChanges.get(0).get("at")).isEqualTo("10.0.0.2:4222,100.64.0.2:4222");
        assertThat(ran).anyMatch(c -> c.contains("keys --machine 'north' --carry 10.0.0.2:4222,100.64.0.2:4222"));
        assertThat(ran).anyMatch(c -> c.contains("firewall.sh add 10.0.0.2,100.64.0.2 4222 10.0.0.3"));
        // South's inter-carrier peer rule still uses only north's primary LAN address.
        assertThat(southRan).anyMatch(c -> c.contains("firewall.sh add 10.0.0.3 4222 10.0.0.2"));
    }

    @Test
    void install_rejects_tailscale_without_carry_and_hints_when_tailscale_is_present(@TempDir Path tmp) throws Exception {
        var dist = Path.of(System.getProperty("hermod.dist"));
        var cache = Files.createDirectories(tmp.resolve("cache"));
        Files.writeString(cache.resolve("nats-server-linux-amd64"), "fake-nats");

        Install.Shell remote = (cmd, in) -> """
            system=Linux
            processor=x86_64
            name=north
            user=sam
            service=systemd
            java=25
            root=yes
            hermod=yes
            runtime=yes
            kind=java
            firewall=active
            addresses=eth0:10.0.0.2/24 tailscale0:100.64.0.2/32
            free=5000
            """;

        var said = new ArrayList<String>();
        var install = new Install(remote, (w, a) -> LocalSocket.JSON.createObjectNode(), q -> "no", said::add, Map.of(), cache, Kind.JAVA);

        assertThatThrownBy(() -> install.install(dist, Map.of("tailscale", "yes"), "north", false))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("--carry");

        // Without --tailscale, it hints that Tailscale is available.
        install.install(dist, Map.of("carry", "10.0.0.2"), "north", false);
        assertThat(said).anyMatch(s -> s.contains("100.64.0.2") && s.contains("--tailscale"));
    }

    @Test
    void firewall_script_opens_both_carrier_addresses_and_keeps_cluster_port_on_primary(@TempDir Path tmp) throws Exception {
        var bin = Files.createDirectories(tmp.resolve("bin"));
        var log = tmp.resolve("ufw.log");
        var ufw = bin.resolve("ufw");
        Files.writeString(ufw, """
            #!/bin/sh
            echo "$*" >> "$UFW_LOG"
            case "$1" in
              status) echo "4222/tcp on 10.0.0.2 ALLOW Anywhere # hermod" ;;
            esac
            """);
        ufw.toFile().setExecutable(true);

        var script = Path.of("src/main/dist/firewall.sh").toAbsolutePath();
        var pb = new ProcessBuilder("/bin/sh", script.toString(), "add", "10.0.0.2,100.64.0.2", "4222", "10.0.0.3");
        pb.environment().put("PATH", bin + ":" + System.getenv("PATH"));
        pb.environment().put("UFW_LOG", log.toString());
        pb.redirectErrorStream(true);
        var p = pb.start();
        var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(p.waitFor()).as(out).isEqualTo(0);

        var rules = Files.readAllLines(log);
        assertThat(rules).contains(
            "allow proto tcp to 10.0.0.2 port 4222 comment hermod",
            "allow proto tcp to 100.64.0.2 port 4222 comment hermod",
            "allow proto tcp from 10.0.0.3 to 10.0.0.2 port 6222 comment hermod");
        assertThat(rules).noneMatch(r -> r.contains("to 100.64.0.2 port 6222"));

        // Malformed address lists are refused before changing anything.
        var bad = new ProcessBuilder("/bin/sh", script.toString(), "add", "10.0.0.2,", "4222");
        bad.environment().put("PATH", bin + ":" + System.getenv("PATH"));
        bad.environment().put("UFW_LOG", log.toString());
        assertThat(bad.start().waitFor()).isEqualTo(2);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HERMOD_TEST_NATS_SERVER", matches = ".+")
    void a_machine_reaches_a_real_message_server_through_its_second_address(@TempDir Path tmp) throws Exception {
        var natsBin = Path.of(System.getenv("HERMOD_TEST_NATS_SERVER"));
        int primaryPort = freePair();
        int secondaryPort = freePort();
        var primary = "127.0.0.1:" + primaryPort;
        var secondary = "127.0.0.1:" + secondaryPort;

        var now = Instant.now();
        var clock = Clock.fixed(now.plusSeconds(1), ZoneOffset.UTC);
        var houseKey = SigningKey.generate();
        var carrierKey = SigningKey.generate();
        var lanKey = SigningKey.generate();
        var outsideKey = SigningKey.generate();
        var carrierNats = NKey.createUser(new SecureRandom());
        var lanNats = NKey.createUser(new SecureRandom());
        var outsideNats = NKey.createUser(new SecureRandom());

        var list = new HouseList(houseKey.publicKey());
        list.add(list.next(new RecordBody.House(houseKey.publicKey(), "home", ZoneOffset.UTC), houseKey, Duration.ofDays(30), now), now);
        var cert = ServerCertificate.loadOrCreate(tmp.resolve("carrier"), List.of(primary, secondary));
        list.add(list.next(new RecordBody.Machine(carrierKey.publicKey(), new String(carrierNats.getPublicKey()), "north", list.houseId(), true, true, true, List.of(Offer.MODEL), List.of())
            .carrying(List.of(primary, secondary), cert.der()), houseKey, Duration.ofDays(30), now), now);
        list.add(list.next(new RecordBody.Machine(lanKey.publicKey(), new String(lanNats.getPublicKey()), "lan-box", list.houseId(), true, true, true, List.of(Offer.MODEL), List.of()), houseKey, Duration.ofDays(30), now), now);
        list.add(list.next(new RecordBody.Machine(outsideKey.publicKey(), new String(outsideNats.getPublicKey()), "outside-box", list.houseId(), true, true, true, List.of(Offer.MODEL), List.of()), houseKey, Duration.ofDays(30), now), now);

        // Give the outside machine a list pointing ONLY at the secondary address to prove traffic crosses the Forwarder.
        var outsideOnly = new HouseList(houseKey.publicKey());
        outsideOnly.add(outsideOnly.next(new RecordBody.House(houseKey.publicKey(), "home", ZoneOffset.UTC), houseKey, Duration.ofDays(30), now), now);
        outsideOnly.add(outsideOnly.next(new RecordBody.Machine(carrierKey.publicKey(), new String(carrierNats.getPublicKey()), "north", outsideOnly.houseId(), true, true, true, List.of(Offer.MODEL), List.of())
            .carrying(List.of(secondary), cert.der()), houseKey, Duration.ofDays(30), now), now);
        outsideOnly.add(outsideOnly.next(new RecordBody.Machine(outsideKey.publicKey(), new String(outsideNats.getPublicKey()), "outside-box", outsideOnly.houseId(), true, true, true, List.of(Offer.MODEL), List.of()), houseKey, Duration.ofDays(30), now), now);

        try (var server = new MessageServer(natsBin, tmp.resolve("carrier"), list, carrierKey.id(), cert, clock)) {
            server.update();
            // Wait until both nats-server and the Forwarder accept connections.
            Connection lanConn = null;
            Connection outConn = null;
            long until = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < until) {
                try {
                    if (lanConn == null) lanConn = Nats.connect(Carriers.toOne(list, lanKey.id(), lanNats, clock, carrierKey.id()).build());
                    if (outConn == null) outConn = Nats.connect(Carriers.toOne(outsideOnly, outsideKey.id(), outsideNats, clock, carrierKey.id()).build());
                    break;
                } catch (Exception notYet) {
                    Thread.sleep(100);
                }
            }
            assertThat(lanConn).isNotNull();
            assertThat(outConn).isNotNull();
            try (var a = lanConn; var b = outConn) {
                var gotOnLan = new AtomicReference<String>();
                var lanLatch = new CountDownLatch(1);
                var gotOutside = new AtomicReference<String>();
                var outLatch = new CountDownLatch(1);
                var h = "hermod3." + list.houseId() + ".";
                a.createDispatcher(m -> { gotOnLan.set(new String(m.getData(), StandardCharsets.UTF_8)); lanLatch.countDown(); }).subscribe(h + "announce." + outsideKey.id());
                b.createDispatcher(m -> { gotOutside.set(new String(m.getData(), StandardCharsets.UTF_8)); outLatch.countDown(); }).subscribe(h + "announce." + lanKey.id());
                a.flush(Duration.ofSeconds(5));
                b.flush(Duration.ofSeconds(5));

                // Bidirectional: outside -> LAN and LAN -> outside, both authenticated over TLS + NKey.
                b.publish(h + "announce." + outsideKey.id(), "from-outside".getBytes(StandardCharsets.UTF_8));
                a.publish(h + "announce." + lanKey.id(), "from-lan".getBytes(StandardCharsets.UTF_8));
                assertThat(lanLatch.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(outLatch.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(gotOnLan.get()).isEqualTo("from-outside");
                assertThat(gotOutside.get()).isEqualTo("from-lan");
            }
        }
    }

    private static int freePort() throws IOException {
        try (var s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { return s.getLocalPort(); }
    }

    private static int freePair() throws IOException {
        for (int i = 0; i < 50; i++) {
            try (var a = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                if (a.getLocalPort() + Carriers.BETWEEN_CARRIERS > 65_000) continue;
                try (var b = new ServerSocket(a.getLocalPort() + Carriers.BETWEEN_CARRIERS, 1, InetAddress.getLoopbackAddress())) { return a.getLocalPort(); } catch (IOException taken) { /* try another */ }
            }
        }
        throw new IOException("no free port pair");
    }
}
