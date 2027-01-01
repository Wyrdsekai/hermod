package org.wyrdsekai.hermod.node;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.Keys;
import org.wyrdsekai.hermod.SignedNotice;
import org.wyrdsekai.hermod.SigningKey;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The administrator's command line, and not a daemon, is the whole network boundary of release metadata. */
class SignedNoticesAndUpgradesTest {

    private static final Instant NOW = Instant.parse("2027-01-01T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final SigningKey KEY = SigningKey.fromSeed(new byte[]{9, 8, 7, 6, 5, 4, 3, 2, 1, 0, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32});

    @TempDir Path temporary;

    @Test
    void offline_and_disabled_notices_make_no_network_calls() {
        var calls = new AtomicInteger();
        Notices.Fetch fetch = uri -> { calls.incrementAndGet(); throw new AssertionError("network"); };
        var offline = new Notices(temporary, "0.4.2", CLOCK, Map.of("HERMOD_OFFLINE", "1")::get, fetch, KEY.publicKey());
        assertThat(offline.look(true)).isEqualTo(Notices.View.NONE);
        var online = new Notices(temporary, "0.4.2", CLOCK, (Function<String, String>) key -> null, fetch, KEY.publicKey());
        assertThat(online.look(false)).isEqualTo(Notices.View.NONE);
        assertThat(calls).hasValue(0);
        // Embedded release key rejects a test-key-signed notice and writes no cache entry.
        var untrustedEnvelope = envelope("notice-v1\nhermod\n", "{\"id\":\"n0\",\"until\":\"2027-01-02T12:00:00Z\",\"text\":{\"en\":\"Untrusted\"},\"severity\":\"security\"}");
        var wrongKeyDir = temporary.resolve("wrong-key");
        var embedded = new Notices(wrongKeyDir, "0.4.2", CLOCK, (Function<String, String>) key -> null, uri -> untrustedEnvelope, null);
        assertThat(embedded.look(true)).isEqualTo(Notices.View.NONE);
        assertThat(wrongKeyDir.resolve("notice.json")).doesNotExist();
    }

    @Test
    void a_fresh_verified_cache_is_used_and_an_invalid_one_is_quiet() throws Exception {
        var envelope = envelope("notice-v1\nhermod\n", "{\"id\":\"n1\",\"until\":\"2027-01-02T12:00:00Z\",\"text\":{\"en\":\"A routine release\"},\"latest\":\"0.5.0\"}");
        var calls = new AtomicInteger();
        var notices = new Notices(temporary, "0.4.2", CLOCK, (Function<String, String>) key -> null, uri -> { calls.incrementAndGet(); return envelope; }, KEY.publicKey());
        var first = notices.look(true);
        assertThat(first.footer()).contains("0.5.0").contains("hermod upgrade --check");
        assertThat(notices.look(true)).isEqualTo(first);
        assertThat(calls).hasValue(1);
        Files.writeString(temporary.resolve("notice.json"), "not json");
        assertThat(notices.cached(true)).isEqualTo(Notices.View.NONE);
    }

    @Test
    void a_security_notice_is_a_banner_and_an_expired_one_is_not_shown() throws Exception {
        var envelope = envelope("notice-v1\nhermod\n", "{\"id\":\"n2\",\"until\":\"2027-01-02T12:00:00Z\",\"text\":{\"en\":\"Install the signed fix\"},\"severity\":\"security\",\"min_safe\":\"0.5.0\"}");
        var notices = new Notices(temporary, "0.4.2", CLOCK, (Function<String, String>) key -> null, uri -> envelope, KEY.publicKey());
        assertThat(notices.look(true).banner()).startsWith("SECURITY NOTICE:").contains("Install the signed fix");
        var expired = new Notices(temporary.resolve("expired"), "0.4.2", Clock.fixed(NOW.plusSeconds(86401), ZoneOffset.UTC), (Function<String, String>) key -> null, uri -> { throw new IOException("offline"); }, KEY.publicKey());
        assertThat(expired.look(true)).isEqualTo(Notices.View.NONE);
    }

    @Test
    void older_settings_json_without_notices_defaults_to_enabled_and_explicit_false_stays_off() throws Exception {
        var home = Home.under(temporary.resolve("upgrade-home"));
        Files.createDirectories(home.config());
        // 0.4.2 settings.json has no "notices" key at all.
        Files.writeString(home.config().resolve("settings.json"),
            "{\"ownerId\":\"\",\"natsServer\":\"/opt/hermod/nats-server\",\"cards\":[],\"people\":{},\"hosts\":{},\"models\":[],\"wakes\":{},\"upkeep\":false,\"devices\":[]}");
        assertThat(home.settings().notices()).isTrue();
        home.keep(home.settings().withNotices(false));
        assertThat(home.settings().notices()).isFalse();
    }

    @Test
    void cli_option_parsing_and_notice_allowlist_keep_machine_commands_quiet() {
        var words = new ArrayList<String>();
        var options = new TreeMap<String, String>();
        Hermod.read(List.of("upgrade", "--check"), words, options);
        assertThat(words).containsExactly("upgrade");
        assertThat(options).containsEntry("check", "yes");

        words.clear();
        options.clear();
        Hermod.read(List.of("upgrade", "--force", "--native", "--manifest", "/tmp/m.json", "box1"), words, options);
        assertThat(words).containsExactly("upgrade", "box1");
        assertThat(options).containsEntry("force", "yes").containsEntry("native", "yes").containsEntry("manifest", "/tmp/m.json");

        assertThat(Hermod.NOTICE_COMMANDS).contains("status", "upgrade");
        assertThat(Hermod.NOTICE_COMMANDS).doesNotContain("serve", "mcp", "can-read", "ready", "config", "keys", "list",
            "share-device", "share-space", "share-rooms", "serve-page", "help", "program-take");
    }

    @Test
    void upgrade_offline_check_is_before_manifest_or_machine_io() {
        var calls = new AtomicInteger();
        var upgrades = new Upgrades((what, args) -> { calls.incrementAndGet(); throw new AssertionError("socket"); }, question -> "", line -> {}, temporary, "0.4.2", CLOCK, Map.of("HERMOD_OFFLINE", "1")::get, new NoSource(), (machine, staged) -> { throw new AssertionError("install"); }, KEY.publicKey());
        assertThatThrownBy(() -> upgrades.run(List.of(), Map.of())).hasMessageContaining("HERMOD_OFFLINE=1");
        assertThat(calls).hasValue(0);
    }

    @Test
    void carriers_come_first_and_busy_or_away_machines_are_skipped_unless_forced() throws Exception {
        var installed = new ArrayList<String>();
        var upgrades = upgrades(installed, "0.4.2", "0.5.0");
        upgrades.run(List.of(), Map.of());
        assertThat(installed).containsExactly("carrier", "ordinary");
        installed.clear();
        upgrades.run(List.of(), Map.of("force", "yes"));
        assertThat(installed).containsExactly("carrier", "ordinary", "busy");
    }

    @Test
    void downgrade_bad_digest_unreachable_host_and_conflicting_flags_stop_before_any_machine_is_touched() throws Exception {
        var installed = new ArrayList<String>();
        assertThatThrownBy(() -> upgrades(installed, "0.6.0", "0.5.0").run(List.of("ordinary"), Map.of()))
            .hasMessageContaining("downgrade");
        assertThat(installed).isEmpty();

        assertThatThrownBy(() -> upgrades(installed, "0.4.2", "0.5.0").run(List.of(), Map.of("native", "yes", "java", "yes")))
            .hasMessageContaining("--native and --java");
        assertThat(installed).isEmpty();

        // A second machine without a recorded SSH host stops the rollout before even the carrier is touched.
        var installedWhenUnreachable = new ArrayList<String>();
        Install.Ask missingHostAsk = (what, args) -> switch (what) {
            case "status" -> LocalSocket.JSON.readTree("{\"machines\":[" + machine("carrier", "0.4.2", true, false, true, true) + "," + machine("stranger", "0.4.2", false, false, false, true) + "]}");
            case "hosts" -> LocalSocket.JSON.readTree("{\"hosts\":[]}");
            default -> throw new AssertionError(what);
        };
        var unreachable = new Upgrades(missingHostAsk, question -> "", line -> {}, temporary, "0.4.2", CLOCK,
            (Function<String, String>) key -> null, new Source("0.4.2", "0.5.0"),
            (machine, staged) -> installedWhenUnreachable.add(machine.name()), KEY.publicKey());
        assertThatThrownBy(() -> unreachable.run(List.of(), Map.of()))
            .hasMessageContaining("not installed from here");
        assertThat(installedWhenUnreachable).isEmpty();

        var installedBeforeBadDigest = new ArrayList<String>();
        var badSource = new Source("0.4.2", "0.5.0") {
            @Override public Path download(URI uri, Path to, long largest) throws IOException {
                Files.createDirectories(to.getParent());
                Files.writeString(to, "corrupted release");
                return to;
            }
        };
        var bad = new Upgrades((what, args) -> switch (what) {
            case "status" -> LocalSocket.JSON.readTree("{\"machines\":[" + machine("ordinary", "0.4.2", false, false, false, true) + "]}");
            case "hosts" -> LocalSocket.JSON.readTree("{\"hosts\":[{\"name\":\"ordinary\",\"host\":\"ordinary.lan\"}]}");
            default -> throw new AssertionError(what);
        }, question -> "", line -> {}, temporary, "0.4.2", CLOCK, (Function<String, String>) key -> null, badSource,
            (machine, staged) -> installedBeforeBadDigest.add(machine.name()), KEY.publicKey());
        assertThatThrownBy(() -> bad.run(List.of("ordinary"), Map.of()))
            .hasMessageContaining("SHA-256");
        assertThat(installedBeforeBadDigest).isEmpty();
    }

    @Test
    void remote_manifest_urls_and_redirects_enforce_https_and_trusted_hosts() throws Exception {
        assertThatThrownBy(() -> Upgrades.validateMetadataUri("http://evil.example/release"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Upgrades.validateMetadataUri("file:///etc/passwd"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Upgrades.validateMetadataUri("https://user@wyrdsekai.org/hermod/v1/release"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Upgrades.validateMetadataUri("https://wyrdsekai.org/hermod/v1/release#frag"))
            .isInstanceOf(IllegalArgumentException.class);

        var github = URI.create("https://github.com/Wyrdsekai/hermod/releases/download/v0.5.0/hermod-0.5.0-linux-amd64.tar.gz");
        assertThat(Upgrades.trustedRedirect(github, "https://objects.githubusercontent.com/github-production-release-asset/file", false).getHost())
            .isEqualTo("objects.githubusercontent.com");
        assertThatThrownBy(() -> Upgrades.trustedRedirect(github, "http://objects.githubusercontent.com/downgrade", false))
            .isInstanceOf(IOException.class).hasMessageContaining("untrusted");
        assertThatThrownBy(() -> Upgrades.trustedRedirect(github, "https://evil.example/hijack", false))
            .isInstanceOf(IOException.class).hasMessageContaining("untrusted");

        // Exercise real HTTP 302 redirect handling against a loopback server.
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/start", exchange -> {
            exchange.getResponseHeaders().add("Location", "/final");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/final", exchange -> {
            var body = "verified payload".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) { out.write(body); }
        });
        server.createContext("/evil-redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "https://evil.example/release");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/loop", exchange -> {
            exchange.getResponseHeaders().add("Location", "/loop");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
        try {
            var port = server.getAddress().getPort();
            var http = new Upgrades.HttpSource();
            var out = http.download(URI.create("http://127.0.0.1:" + port + "/start"), temporary.resolve("dl/ok.bin"), 1024);
            assertThat(Files.readString(out)).isEqualTo("verified payload");
            assertThatThrownBy(() -> http.download(URI.create("http://127.0.0.1:" + port + "/evil-redirect"), temporary.resolve("dl/evil.bin"), 1024))
                .isInstanceOf(IOException.class).hasMessageContaining("untrusted");
            assertThatThrownBy(() -> http.download(URI.create("http://127.0.0.1:" + port + "/loop"), temporary.resolve("dl/loop.bin"), 1024))
                .isInstanceOf(IOException.class).hasMessageContaining("too many redirects");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void unpack_refuses_symlinks_before_extracting_anything() throws Exception {
        var src = temporary.resolve("bad-tar-src");
        Files.createDirectories(src.resolve("dist"));
        Files.writeString(src.resolve("dist/ok.txt"), "ok");
        Files.createSymbolicLink(src.resolve("dist/link"), Path.of("/etc/passwd"));
        var archive = temporary.resolve("bad.tar.gz");
        Install.output(List.of("tar", "-czf", archive.toString(), "-C", src.toString(), "dist"), new byte[0]);
        var dest = temporary.resolve("unpack-dest");
        assertThatThrownBy(() -> Upgrades.unpack(archive, dest))
            .isInstanceOf(IOException.class).hasMessageContaining("unsafe archive entry");
        // Pre-check stops before creating or extracting into dest.
        assertThat(dest).doesNotExist();
    }

    private Upgrades upgrades(List<String> installed, String ordinaryVersion, String releaseVersion) {
        Install.Ask ask = (what, args) -> switch (what) {
            case "status" -> LocalSocket.JSON.readTree("{\"machines\":["
                + machine("ordinary", ordinaryVersion, false, false, false, true) + ","
                + machine("busy", "0.4.2", false, true, false, true) + ","
                + machine("away", "0.4.2", false, false, false, false) + ","
                + machine("carrier", "0.4.2", true, false, true, true) + "]}");
            case "hosts" -> LocalSocket.JSON.readTree("{\"hosts\":[{\"name\":\"ordinary\",\"host\":\"ordinary.lan\"},{\"name\":\"busy\",\"host\":\"busy.lan\"},{\"name\":\"away\",\"host\":\"away.lan\"}]}");
            default -> throw new AssertionError(what);
        };
        var source = new Source(ordinaryVersion, releaseVersion);
        return new Upgrades(ask, question -> "", line -> {}, temporary, "0.4.2", CLOCK, (Function<String, String>) key -> null, source, (machine, staged) -> installed.add(machine.name()), KEY.publicKey());
    }

    private static String machine(String name, String version, boolean carrier, boolean busy, boolean here, boolean there) {
        return "{\"name\":\"" + name + "\",\"id\":\"" + Keys.idOf(KEY.publicKey()) + "\",\"version\":\"" + version
            + "\",\"carrier\":" + carrier + ",\"busy\":" + busy + ",\"here\":" + here + ",\"there\":" + there + "}";
    }

    private static final class NoSource implements Upgrades.Source {
        @Override public String metadata(URI uri) { throw new AssertionError("metadata"); }
        @Override public Path download(URI uri, Path to, long largest) { throw new AssertionError("download"); }
    }

    /** A source whose manifest is real and verified, with tiny local artifacts. */
    private static class Source implements Upgrades.Source {
        private final String ordinaryVersion;
        private final String releaseVersion;
        private Source(String ordinaryVersion, String releaseVersion) { this.ordinaryVersion = ordinaryVersion; this.releaseVersion = releaseVersion; }
        @Override public String metadata(URI uri) throws IOException {
            var name = "hermod-" + releaseVersion + "-linux-amd64.tar.gz";
            var bytes = "verified release".getBytes(StandardCharsets.UTF_8);
            String sum;
            try { sum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
            catch (Exception e) { throw new IOException(e); }
            var message = "{\"version\":\"" + releaseVersion + "\",\"released_at\":\"2027-01-01T00:00:00Z\",\"assets\":{\"" + name + "\":{\"sha256\":\"" + sum + "\",\"url\":\"https://github.com/Wyrdsekai/hermod/releases/download/v" + releaseVersion + "/" + name + "\"}}}";
            return envelope("release-v1\nhermod\n", message);
        }
        @Override public Path download(URI uri, Path to, long largest) throws IOException {
            Files.createDirectories(to.getParent());
            Files.writeString(to, "verified release");
            return to;
        }
    }

    private static String envelope(String domain, String message) {
        var bytes = message.getBytes(StandardCharsets.UTF_8);
        var signed = new byte[domain.getBytes(StandardCharsets.UTF_8).length + bytes.length];
        System.arraycopy(domain.getBytes(StandardCharsets.UTF_8), 0, signed, 0, domain.getBytes(StandardCharsets.UTF_8).length);
        System.arraycopy(bytes, 0, signed, domain.getBytes(StandardCharsets.UTF_8).length, bytes.length);
        return "{\"message\":\"" + Base64.getEncoder().encodeToString(bytes) + "\",\"signature\":\"" + Base64.getEncoder().encodeToString(KEY.sign(signed)) + "\"}";
    }
}
