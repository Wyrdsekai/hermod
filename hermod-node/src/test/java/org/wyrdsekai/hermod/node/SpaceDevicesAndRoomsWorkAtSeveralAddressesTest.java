package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Multi-address and {@code --tailscale} support across space (backups/folders), devices, and rooms:
 * {@link Reachable} picks the home address when both answer and the outside address when home does not;
 * {@link PageCertificate} and {@link LoanKeys} cover every address; {@link Space} serves on its secondary address;
 * {@link Install} appends Tailscale automatically; and {@code firewall.sh devices} opens every address.
 */
class SpaceDevicesAndRoomsWorkAtSeveralAddressesTest {

    @Test
    void reachable_prefers_home_when_both_answer_and_picks_outside_when_home_is_closed() throws Exception {
        try (var home = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
             var outside = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.2"))) {
            // Both listening: pickUrl prefers the first (home) URL.
            var u1 = "https://127.0.0.1:" + home.getLocalPort() + "/";
            var u2 = "https://127.0.0.2:" + outside.getLocalPort() + "/";
            assertThat(Reachable.pickUrl(List.of(u1, u2), 150, 1000)).isEqualTo(u1);

            // Home unreachable (closed): immediately picks outside.
            home.close();
            assertThat(Reachable.pickUrl(List.of(u1, u2), 150, 1000)).isEqualTo(u2);

            // Neither answers: falls back cleanly to first entry.
            outside.close();
            assertThat(Reachable.pickUrl(List.of(u1, u2), 50, 200)).isEqualTo(u1);
        }
    }

    @Test
    void space_certificate_and_server_work_on_both_home_and_outside_addresses(@TempDir Path tmp) throws Exception {
        var pool = tmp.resolve("pool");
        Space.make(pool);
        var cert = PageCertificate.own(tmp.resolve("cert"), "127.0.0.1,127.0.0.2");
        var cf = CertificateFactory.getInstance("X.509");
        var ca = (X509Certificate) cf.generateCertificate(new ByteArrayInputStream(cert.authority));
        var ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        ks.setCertificateEntry("ca", ca);
        var tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ks);
        var clientTls = SSLContext.getInstance("TLS");
        clientTls.init(null, tmf.getTrustManagers(), null);

        var clock = Clock.fixed(Instant.parse("2026-12-26T12:00:00Z"), ZoneOffset.UTC);
        try (var space = new Space(pool, 1_000_000_000L, "127.0.0.1,127.0.0.2", 0, cert, (p, k) -> 1_000_000_000L, clock)) {
            int port = space.port();
            // Give the Forwarder a brief moment to bind 127.0.0.2.
            for (var host : List.of("127.0.0.1", "127.0.0.2")) {
                Exception last = null;
                boolean connected = false;
                for (int tries = 0; tries < 25; tries++) {
                    try (var s = (SSLSocket) clientTls.getSocketFactory().createSocket(host, port)) {
                        var params = new SSLParameters();
                        params.setEndpointIdentificationAlgorithm("HTTPS"); // enforces SAN + Name Constraints check for host
                        s.setSSLParameters(params);
                        s.setSoTimeout(2000);
                        s.startHandshake();
                        connected = true;
                        break;
                    } catch (Exception e) {
                        last = e;
                        Thread.sleep(50);
                    }
                }
                assertThat(connected).as("TLS with IP SAN check to " + host + ": " + last).isTrue();
            }
        }
    }

    @Test
    void loan_keys_put_every_device_address_in_subject_alt_name(@TempDir Path tmp) throws Exception {
        var keys = LoanKeys.make(tmp, "10.0.0.7,100.64.0.7");
        try {
            var cf = CertificateFactory.getInstance("X.509");
            var cert = (X509Certificate) cf.generateCertificate(new ByteArrayInputStream(keys.shown().getBytes(StandardCharsets.US_ASCII)));
            var sans = cert.getSubjectAlternativeNames().stream().map(e -> e.get(1).toString()).toList();
            assertThat(sans).containsExactlyInAnyOrder("10.0.0.7", "100.64.0.7");
        } finally {
            keys.remove();
        }
    }

    @Test
    void install_space_rooms_and_lend_support_tailscale_flag_and_multi_address_firewall(@TempDir Path tmp) throws Exception {
        var ran = new ArrayList<String>();
        var said = new ArrayList<String>();
        Install.Shell remote = (cmd, in) -> {
            ran.add(cmd);
            if (cmd.equals("uname -s")) return "Linux";
            if (cmd.contains("tailscale status --json")) {
                return "{\"BackendState\":\"Running\",\"Self\":{\"TailscaleIPs\":[\"100.64.0.9\"]}}";
            }
            if (cmd.contains("test -x /opt/hermod/syncthing")) return "yes";
            if (cmd.contains("space.sh")) return "/mnt/pool/hermod";
            if (cmd.contains("share-space")) return "10.0.0.9,100.64.0.9 4244 lent from now on";
            if (cmd.contains("command -v incus")) return "incus";
            if (cmd.contains("rooms.sh setup")) return "user-1000000 10.77.0.1";
            if (cmd.contains("share-rooms")) return "up to 3 rooms";
            if (cmd.contains("firewall.sh")) return "ok";
            return "";
        };
        Install.Ask here = (what, args) -> switch (what) {
            case "carriers" -> {
                ObjectNode o = LocalSocket.JSON.createObjectNode();
                o.putArray("carriers").addObject().put("name", "tank").put("at", "10.0.0.9:4222").put("host", "tank").put("here", false);
                yield o;
            }
            default -> LocalSocket.JSON.createObjectNode();
        };

        var install = new Install(remote, here, q -> "yes", said::add, Map.of());
        install.space("tank", Map.of("in", "/mnt/pool", "up-to", "2T", "folders", "yes", "tailscale", "yes"));
        assertThat(ran).anyMatch(c -> c.contains("share-space") && c.contains("--at 10.0.0.9,100.64.0.9"));
        assertThat(ran).anyMatch(c -> c.contains("firewall.sh space 4244 10.0.0.9 100.64.0.9"));
        assertThat(ran).anyMatch(c -> c.contains("firewall.sh folders 22000 10.0.0.9 100.64.0.9"));

        ran.clear();
        install.rooms("tank", Map.of("up-to", "3", "tailscale", "yes"));
        assertThat(ran).anyMatch(c -> c.contains("rooms.sh setup 3 2 4096 20 10.0.0.9,100.64.0.9 22800"));
        assertThat(ran).anyMatch(c -> c.contains("share-rooms") && c.contains("--at 10.0.0.9 --elsewhere 100.64.0.9"));

        // Verify firewall.sh devices opens rules for every comma-separated address and rejects junk.
        var bin = Files.createDirectories(tmp.resolve("bin"));
        var log = tmp.resolve("ufw.log");
        var ufw = bin.resolve("ufw");
        Files.writeString(ufw, "#!/bin/sh\necho \"$*\" >> \"$UFW_LOG\"\ncase \"$1\" in status) echo \"22900:22915/tcp # hermod-devices\" ;; esac\n");
        ufw.toFile().setExecutable(true);
        var script = Path.of("src/main/dist/firewall.sh").toAbsolutePath();
        var pb = new ProcessBuilder("/bin/sh", script.toString(), "devices", "10.0.0.9,100.64.0.9", "22900", "22915");
        pb.environment().put("PATH", bin + ":" + System.getenv("PATH"));
        pb.environment().put("UFW_LOG", log.toString());
        assertThat(pb.start().waitFor()).isEqualTo(0);
        assertThat(Files.readAllLines(log)).contains(
            "allow proto tcp to 10.0.0.9 port 22900:22915 comment hermod-devices",
            "allow proto tcp to 100.64.0.9 port 22900:22915 comment hermod-devices");

        var bad = new ProcessBuilder("/bin/sh", script.toString(), "devices", "10.0.0.9,", "22900", "22915");
        bad.environment().put("PATH", bin + ":" + System.getenv("PATH"));
        bad.environment().put("UFW_LOG", log.toString());
        assertThat(bad.start().waitFor()).isEqualTo(2);
    }

    @Test
    void room_cli_puts_outside_first_when_only_outside_answers_and_folders_shows_all_addresses() throws Exception {
        try (var closed = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             var live = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.2"))) {
            // Find a port free on 127.0.0.1 and open on 127.0.0.2
            int port = live.getLocalPort();
            closed.close();
            var rooms = LocalSocket.JSON.createObjectNode();
            var m = rooms.putArray("machines").addObject();
            m.put("machine", "tank").put("room", true).put("runs", true).put("cpus", 2).put("megabytes", 4096).put("gigabytes", 20)
                .put("address", "127.0.0.1").put("outside", "127.0.0.2").put("port", port).put("user", "guest");

            // Pure formatting (probe=false) keeps home first; live probe (probe=true) sees only outside answering and puts it first.
            assertThat(Hermod.room(rooms, false)).contains("  to come in:  ssh -p " + port + " guest@127.0.0.1\n  not at home: ssh -p " + port + " guest@127.0.0.2");
            assertThat(Hermod.room(rooms, true)).contains("  to come in:  ssh -p " + port + " guest@127.0.0.2\n  at home:     ssh -p " + port + " guest@127.0.0.1");
        }

        var folders = LocalSocket.JSON.createObjectNode();
        var fm = folders.putArray("machines").addObject();
        fm.put("machine", "tank").put("id", "AAAAAAA-BBBBBBB-CCCCCCC-DDDDDDD-EEEEEEE-FFFFFFF-GGGGGGG-HHHHHHH")
            .put("at", "tcp://10.0.0.9:22000").putArray("also").add("tcp://100.64.0.9:22000");
        fm.putArray("devices");
        fm.putArray("folders");
        assertThat(Hermod.folders(folders)).contains("tcp://10.0.0.9:22000, tcp://100.64.0.9:22000");
    }

    @Test
    void devices_check_accepts_dual_addresses_and_open_returns_all_addresses(@TempDir Path tmp) throws Exception {
        var device = new Home.SharedDevice("tv", "screen", "", "10.0.0.7,100.64.0.7", Devices.FIRST_PORT);
        assertThat(Devices.check(device, List.of())).isEqualTo(device);
        assertThat(device.primary()).isEqualTo("10.0.0.7");
        assertThat(device.addresses()).containsExactly("10.0.0.7", "100.64.0.7");

        var clock = Clock.fixed(Instant.parse("2026-12-26T12:00:00Z"), ZoneOffset.UTC);
        var pipeCmd = new ArrayList<List<String>>();
        Pipes fakePipes = new Pipes(Path.of("/usr/bin/socat"), (cmd, log) -> {
            pipeCmd.add(cmd);
            return new ProcessBuilder("/bin/sleep", "30").start();
        });
        Devices.Carrier fakeCarrier = new Devices.Carrier() {
            @Override public Lent lend(Home.SharedDevice d) { return Lent.atPort(22999, false, Map.of()); }
            @Override public void takeBack(Home.SharedDevice d) {}
            @Override public void borrow(String what, Path socket, Map<String, String> told, Map<String, String> allowed) {}
            @Override public void giveUp(String what, Path socket) {}
        };
        var clientKeys = LoanKeys.make(tmp.resolve("client"), "");
        try (var devices = new Devices(tmp.resolve("lend"), List.of(device), Map.of("screen", fakeCarrier), () -> fakePipes,
            new Devices.Rights() {
                @Override public boolean may(String p, String w) { return true; }
                @Override public boolean mine() { return false; }
            }, clock)) {
            var answer = devices.open("screen:tv", "p1", "m1", clientKeys.shown(), 10);
            assertThat(answer.path("address").asText()).isEqualTo("10.0.0.7");
            var returned = new ArrayList<String>();
            answer.path("addresses").forEach(a -> returned.add(a.asText()));
            assertThat(returned).containsExactly("10.0.0.7", "100.64.0.7");
            // socat itself binds only the primary address while Forwarder handles the second address.
            assertThat(pipeCmd).hasSize(1);
            assertThat(String.join(" ", pipeCmd.get(0))).contains("bind=10.0.0.7").doesNotContain("100.64.0.7");
        } finally {
            clientKeys.remove();
        }
    }
}
