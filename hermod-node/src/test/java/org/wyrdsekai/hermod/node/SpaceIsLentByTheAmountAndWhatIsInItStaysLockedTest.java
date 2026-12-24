package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A machine that lends space, asked in the way that restic asks. */
class SpaceIsLentByTheAmountAndWhatIsInItStaysLockedTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;
    private Path pool;

    @BeforeEach
    void start() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        desk.makeHouse();
        pool = dir.resolve("pool");
        desk.says("sam", "share-space", "in", pool.toString(), "up-to", "3G", "at", "127.0.0.1:0", "pin", "2468");
        clock.pass(Duration.ofMinutes(1));
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim");
    }

    @AfterEach void stop() { desk.close(); }

    /** restic, as far as a lender sees it. */
    private final class Keeper {
        final HttpClient http;
        final String url;
        final String auth;
        Keeper(JsonNode way) throws Exception {
            url = way.path("url").asText();
            auth = "Basic " + Base64.getEncoder().encodeToString(("hermod:" + way.path("pass").asText()).getBytes(StandardCharsets.UTF_8));
            var trusted = KeyStore.getInstance("PKCS12");
            trusted.load(null, null);
            trusted.setCertificateEntry("it", CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(way.path("certificate").asText().getBytes(StandardCharsets.US_ASCII))));
            var t = TrustManagerFactory.getInstance("PKIX");
            t.init(trusted);
            var tls = SSLContext.getInstance("TLS");
            tls.init(null, t.getTrustManagers(), null);
            http = HttpClient.newBuilder().sslContext(tls).version(HttpClient.Version.HTTP_1_1).build();
        }

        HttpResponse<byte[]> ask(String method, String path, byte[] body, String... headers) throws Exception {
            var b = HttpRequest.newBuilder(URI.create(url + path)).header("Authorization", auth).header("Accept", "application/vnd.x.restic.rest.v2")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
            for (int i = 0; i < headers.length; i += 2) b.setHeader(headers[i], headers[i + 1]);
            return http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
        }

        int status(String method, String path, byte[] body) throws Exception { return ask(method, path, body).statusCode(); }

        String put(int size, int expected) throws Exception {
            var b = new byte[size];
            new Random().nextBytes(b);
            var name = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
            assertThat(status("POST", "data/" + name, b)).isEqualTo(expected);
            return "data/" + name;
        }
    }

    private Keeper keeper(String user, String... args) throws Exception { return new Keeper(desk.says(user, "keep-open", args)); }

    @Test
    void what_restic_asks_for_is_answered_as_restic_wants_it() throws Exception {
        var sam = keeper("sam");
        assertThat(sam.status("HEAD", "config", null)).isEqualTo(404);
        assertThat(sam.status("POST", "?create=true", new byte[0])).isEqualTo(200);
        assertThat(sam.status("POST", "config", "locked".getBytes())).isEqualTo(200);
        assertThat(sam.status("POST", "config", "another".getBytes())).as("there is one, and it stays").isEqualTo(403);
        assertThat(sam.ask("GET", "config", null).body()).isEqualTo("locked".getBytes());
        assertThat(new String(sam.ask("GET", "data/", null).body())).isEqualTo("[]");
        var name = sam.put(100_000, 200);
        var all = sam.ask("GET", name, null);
        assertThat(all.body()).hasSize(100_000);
        var part = sam.ask("GET", name, null, "Range", "bytes=10-19");
        assertThat(part.statusCode()).isEqualTo(206);
        assertThat(part.body()).isEqualTo(java.util.Arrays.copyOfRange(all.body(), 10, 20));
        assertThat(sam.ask("GET", name, null, "Range", "bytes=99990-").body()).hasSize(10);
        assertThat(sam.ask("GET", name, null, "Range", "bytes=100000-100001").statusCode()).isEqualTo(416);
        var head = sam.ask("HEAD", name, null);
        assertThat(head.statusCode()).isEqualTo(200);
        assertThat(head.headers().firstValueAsLong("Content-Length")).hasValue(100_000);
        var list = LocalSocket.JSON.readTree(sam.ask("GET", "data/", null).body());
        assertThat(list).singleElement().satisfies(f -> {
            assertThat("data/" + f.path("name").asText()).isEqualTo(name);
            assertThat(f.path("size").asLong()).isEqualTo(100_000);
        });
        assertThat(new String(sam.ask("GET", "data/", null, "Accept", "x").body())).as("the older form").isEqualTo("[\"" + name.substring(5) + "\"]");
        assertThat(sam.status("POST", name, all.body())).as("sent again because the answer was lost").isEqualTo(200);
        assertThat(sam.status("POST", "data/" + "0".repeat(64), "changed on the way".getBytes())).isEqualTo(400);
        for (var odd : new String[]{"data/../../../../etc/passwd", "data/" + "0".repeat(63), "elsewhere/", "data/%2e%2e"}) assertThat(sam.status("GET", odd, null)).as(odd).isEqualTo(404);
        assertThat(desk.says("sam", "kept").path("kept").get(0).path("bytes").asLong()).as("what was refused took no room").isEqualTo(100_006);
    }

    /** As the real restic begins: it does not say how long nothing is. */
    @Test
    void a_body_may_come_in_pieces_and_the_next_request_is_found_after_it() throws Exception {
        var sam = keeper("sam");
        var pieces = HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.noBody());
        for (var body : java.util.List.of(pieces, HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[70_000])))) {
            assertThat(sam.http.send(HttpRequest.newBuilder(URI.create(sam.url + "?create=true")).header("Authorization", sam.auth).POST(body).build(), HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
            assertThat(sam.status("HEAD", "config", null)).as("on the same connection").isEqualTo(404);
        }
        var name = "data/" + "0".repeat(64);
        assertThat(sam.http.send(HttpRequest.newBuilder(URI.create(sam.url + name)).header("Authorization", sam.auth).POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[10]))).build(), HttpResponse.BodyHandlers.discarding()).statusCode())
            .as("but nothing is kept whose size was not said").isEqualTo(411);
    }

    @Test
    void what_is_kept_is_not_changed_or_removed_without_the_pin() throws Exception {
        var sam = keeper("sam");
        var name = sam.put(1000, 200);
        assertThat(sam.status("DELETE", name, null)).isEqualTo(403);
        assertThat(sam.status("DELETE", "", null)).isEqualTo(403);
        var lock = "locks/" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest("l".getBytes()));
        assertThat(sam.status("POST", lock, "l".getBytes())).isEqualTo(200);
        assertThat(sam.status("DELETE", lock, null)).as("a lock is for the moment").isEqualTo(200);
        assertThatThrownBy(() -> keeper("sam", "removes", "yes")).hasMessage("that is not your PIN");
        assertThat(keeper("sam", "removes", "yes", "pin", "2468").status("DELETE", name, null)).isEqualTo(200);
        assertThat(desk.says("sam", "kept").path("kept")).isEmpty();
    }

    @Test
    void each_has_a_place_of_their_own_and_no_more_than_they_were_given() throws Exception {
        assertThatThrownBy(() -> keeper("kid")).hasMessageContaining("may not ask that of desk");
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/storage", "up-to", "1G");
        assertThat(desk.can("kid")).singleElement().asString().startsWith("Kim may use desk's storage, 1 GB kept there, until");
        assertThatThrownBy(() -> desk.change("sam", "2468", "allow", "who", "Kim", "what", "storage", "up-to", "1G")).hasMessageContaining("for one machine");
        var sam = keeper("sam");
        var kim = keeper("kid");
        var name = sam.put(1000, 200);
        assertThat(kim.status("GET", name, null)).isEqualTo(404);
        assertThat(new String(kim.ask("GET", "data/", null).body())).isEqualTo("[]");
        kim.put(5000, 200);
        var id = desk.program.house().list().records(clock.instant()).stream().filter(r -> r.type().equals("grant") && !r.inNameOf().equals(r.houseId())).findFirst().orElseThrow().id();
        desk.change("sam", "2468", "stop", "id", id.substring(0, 8));
        kim.put(5000, 507); // the pass is still good, and what it was for is over
        assertThatThrownBy(() -> keeper("kid")).hasMessageContaining("may not ask that of desk");
        var fetch = keeper("kid", "fetch", "yes");
        assertThat(LocalSocket.JSON.readTree(fetch.ask("GET", "data/", null).body())).as("what is theirs can still be fetched").hasSize(1);
        fetch.put(10, 403);
        assertThatThrownBy(() -> keeper("sam", "fetch", "yes", "machine", "tank")).hasMessageContaining("no machine 'tank'");
        assertThat(desk.says("sam", "kept").path("kept").toString()).contains("\"name\":\"Kim\",\"bytes\":5000", "\"may\":false");
        assertThatThrownBy(() -> desk.says("sam", "drop-kept", "person", "sam", "pin", "2468")).as("not while they may").hasMessageContaining("take that back first");
        desk.says("sam", "drop-kept", "person", "Kim", "pin", "2468");
        assertThat(desk.says("sam", "kept").path("kept").toString()).doesNotContain("Kim");
        assertThat(fetch.status("GET", "data/", null)).isEqualTo(401);
    }

    @Test
    void a_limit_holds_while_several_things_come_at_once() throws Exception {
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/storage", "up-to", "1G");
        var rights = new java.util.concurrent.atomic.AtomicLong(1_000_000);
        var other = dir.resolve("small");
        Space.make(other);
        var person = "ab".repeat(32);
        try (var small = new Space(other, 1_500_000, "127.0.0.1", 0, PageCertificate.own(dir.resolve("c"), "127.0.0.1"), (p, kept) -> rights.get(), clock)) {
            var way = LocalSocket.JSON.createObjectNode().put("url", "https://127.0.0.1:" + small.port() + "/").put("pass", small.pass(person, true, false)).put("certificate", PageCertificate.own(dir.resolve("c"), "127.0.0.1").pem());
            var k = new Keeper(way);
            var jobs = new java.util.ArrayList<java.util.concurrent.CompletableFuture<Integer>>();
            for (int i = 0; i < 12; i++) {
                var b = new byte[300_000];
                new Random().nextBytes(b);
                var name = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
                jobs.add(java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return k.status("POST", "data/" + name, b); } catch (Exception e) { return -1; } }));
            }
            assertThat(jobs.stream().map(java.util.concurrent.CompletableFuture::join).filter(s -> s == 200).count()).isEqualTo(3);
            assertThat(jobs.stream().map(java.util.concurrent.CompletableFuture::join).filter(s -> s == 507).count()).isEqualTo(9);
            assertThat(small.kept()).containsEntry(person, 900_000L);
            rights.set(Long.MAX_VALUE);
            var other2 = new Keeper(way.put("pass", small.pass("cd".repeat(32), true, false)));
            other2.put(500_000, 200);
            other2.put(500_000, 507); // the house has no more of it than was lent
            assertThat(small.free()).isEqualTo(100_000);
        }
        try (var again = new Space(other, 1_500_000, "127.0.0.1", 0, PageCertificate.own(dir.resolve("c"), "127.0.0.1"), (p, kept) -> 0, clock)) {
            assertThat(again.kept()).as("it counts again after a restart").containsEntry(person, 900_000L);
        }
    }

    @Test
    void what_somebody_keeps_here_by_another_way_counts_as_theirs_too() throws Exception {
        var other = dir.resolve("shared");
        Space.make(other);
        var kim = "ab".repeat(32);
        var lee = "cd".repeat(32);
        var folders = new java.util.concurrent.ConcurrentHashMap<String, Long>();
        try (var small = new Space(other, 1_500_000, "127.0.0.1", 0, PageCertificate.own(dir.resolve("c"), "127.0.0.1"), (p, kept) -> p.equals(kim) ? 1_000_000 : Long.MAX_VALUE, clock)) {
            small.also(() -> folders);
            var way = LocalSocket.JSON.createObjectNode().put("url", "https://127.0.0.1:" + small.port() + "/").put("pass", small.pass(kim, true, false)).put("certificate", PageCertificate.own(dir.resolve("c"), "127.0.0.1").pem());
            var hers = new Keeper(way);
            folders.put(kim, 600_000L);
            hers.put(300_000, 200);
            hers.put(300_000, 507); // 600,000 in her folders, 300,000 in her copies, and she may keep a million
            assertThat(small.kept()).containsEntry(kim, 900_000L);
            assertThat(small.free()).isEqualTo(600_000);
            folders.put(kim, 100_000L); // she took something out of a folder
            hers.put(300_000, 200);
            folders.put(lee, 700_000L);
            var his = new Keeper(way.put("pass", small.pass(lee, true, false)));
            his.put(200_000, 507); // the house has no more of the disk than was lent, however it is used
            his.put(100_000, 200);
            assertThat(small.free()).isZero();
        }
    }

    @Test
    void a_pass_ends_and_nobody_comes_in_without_one() throws Exception {
        var sam = keeper("sam");
        sam.put(1000, 200);
        assertThat(sam.ask("GET", "data/", null, "Authorization", "Basic " + Base64.getEncoder().encodeToString("hermod:guess".getBytes())).statusCode()).isEqualTo(401);
        assertThat(sam.ask("GET", "data/", null, "Authorization", "Bearer x").statusCode()).isEqualTo(401);
        clock.pass(Duration.ofHours(13));
        assertThat(sam.status("GET", "data/", null)).isEqualTo(401);
    }

    @Test
    void a_disk_that_is_not_there_is_not_lent_and_nothing_is_written_where_it_should_be() throws Exception {
        assertThat(desk.says("sam", "status").toString()).contains("\"kind\":\"storage\",\"what\":\"space, ");
        var sam = keeper("sam");
        Files.move(pool, dir.resolve("unplugged"));
        Files.createDirectories(pool); // what a mount leaves behind
        sam.put(1000, 507);
        assertThatThrownBy(() -> keeper("sam")).hasMessageContaining("not there now");
        desk.restart();
        clock.pass(Duration.ofMinutes(1));
        assertThat(desk.says("sam", "status").toString()).doesNotContain("storage");
        assertThat(desk.program.spaceProblem()).contains("Is its disk there?");
        assertThat(Files.list(pool)).isEmpty();
    }

    @Test
    void the_same_24_words_give_the_same_key_and_another_machine_of_theirs_is_given_it() throws Exception {
        var key = desk.says("sam", "keep-open").path("key").asText();
        assertThat(key).matches("[0-9a-f]{64}");
        assertThat(desk.says("sam", "keep-open").path("key").asText()).isEqualTo(key);
        assertThat(OwnerSecret.fromWords(String.join(" ", java.util.Collections.nCopies(23, "abandon")) + " art").storageKey()).isEqualTo(OwnerSecret.fromWords(String.join(" ", java.util.Collections.nCopies(23, "abandon")) + " art").storageKey()).isNotEqualTo(key);
        try (var files = Files.walk(desk.home.state().resolve("people"))) {
            for (var f : files.filter(Files::isRegularFile).toList()) assertThat(Files.getPosixFilePermissions(f)).as(f.toString()).hasSize(2);
        }
    }
}
