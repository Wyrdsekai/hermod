package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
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
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Found by a reader who had not seen the reasoning (2026-12-17). Each of these went wrong once. */
class NothingThatIsKeptIsLostTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private final List<String> said = new ArrayList<>();
    private Trial desk;
    private Path folder;

    static final String RESTIC = System.getenv("HERMOD_TEST_RESTIC");

    @BeforeEach
    void start() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        desk.makeHouse();
        desk.says("sam", "share-space", "in", dir.resolve("pool").toString(), "up-to", "3G", "at", "127.0.0.1:0", "pin", "2468");
        clock.pass(Duration.ofMinutes(1));
        folder = Files.createDirectories(dir.resolve("home/docs"));
        Files.writeString(folder.resolve("a.txt"), "hello");
        Files.writeString(folder.resolve("b.txt"), "again");
    }

    @AfterEach void stop() { desk.close(); }

    private Keeping keeping(String user) {
        return new Keeping(dir.resolve("home"), Path.of(RESTIC), (what, args) -> {
            try { return desk.ask.answer(user, what, args); } catch (RuntimeException | IOException e) { throw e; } catch (Exception e) { throw new IOException(e); }
        }, said::add, clock, command -> true);
    }

    /** restic, run by a program of the person, with what keep-open gives without a PIN. */
    private record Out(int code, String out) {}

    private Out restic(JsonNode way, String... args) throws Exception {
        var cert = dir.resolve("c.pem");
        Files.writeString(cert, way.path("certificate").asText());
        var command = new ArrayList<>(List.of(RESTIC));
        command.addAll(List.of(args));
        var b = new ProcessBuilder(command).redirectErrorStream(true);
        b.environment().put("RESTIC_REPOSITORY", "rest:" + way.path("url").asText());
        b.environment().put("RESTIC_REST_USERNAME", "hermod");
        b.environment().put("RESTIC_REST_PASSWORD", way.path("pass").asText());
        b.environment().put("RESTIC_PASSWORD", way.path("key").asText());
        b.environment().put("RESTIC_CACERT", cert.toString());
        var p = b.start();
        var out = Ends.said(p, 60);
        return new Out(p.waitFor(), out);
    }

    private static HttpClient trusting(String pem) throws Exception {
        var trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        trusted.setCertificateEntry("it", CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII))));
        var t = TrustManagerFactory.getInstance("PKIX");
        t.init(trusted);
        var tls = SSLContext.getInstance("TLS");
        tls.init(null, t.getTrustManagers(), null);
        return HttpClient.newBuilder().sslContext(tls).version(HttpClient.Version.HTTP_1_1).build();
    }

    private static SSLContext context(String pem) throws Exception {
        var trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        trusted.setCertificateEntry("it", CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII))));
        var t = TrustManagerFactory.getInstance("PKIX");
        t.init(trusted);
        var tls = SSLContext.getInstance("TLS");
        tls.init(null, t.getTrustManagers(), null);
        return tls;
    }

    private static int post(HttpClient http, String url, String pass, String path, byte[] body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url + path)).header("Authorization", "Basic " + Base64.getEncoder().encodeToString(("hermod:" + pass).getBytes(StandardCharsets.UTF_8)))
            .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static String sha(byte[] b) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); }


    @Test
    @EnabledIfEnvironmentVariable(named = "HERMOD_TEST_RESTIC", matches = ".+")
    void copies_that_say_they_are_of_the_future_push_out_no_real_ones() throws Exception {
        var k = keeping("sam");
        k.add(folder.toString(), "");
        Files.writeString(folder.resolve("a.txt"), "changed");
        Thread.sleep(1100);
        k.now();
        var way = desk.says("sam", "keep-open"); // what any program of sam's may ask for, without the PIN
        var empty = Files.createDirectories(dir.resolve("empty"));
        for (int y = 2101; y <= 2115; y++) assertThat(restic(way, "backup", "-q", "--host", "desk", "--tag", "hermod", "--time", y + "-01-01 00:00:00", empty.toString()).code()).isZero();
        said.clear();
        assertThat(restic(way, "backup", "-q", "--host", "desk", "--tag", "hermod", "--time", "2201-01-01 00:00:00", folder.toString()).code()).isZero();
        k.tidy(() -> "2468");
        assertThat(said.get(0)).as("it says what goes before it asks").matches("[0-9]+ copies go, from .* to .*; [0-9]+ stay:");
        said.clear();
        k.list();
        assertThat(said).as("the first of sam's, and the last that came").filteredOn(l -> l.contains(folder.toString())).hasSize(2);
        k.back(folder.toString(), "", dir.resolve("back").toString(), "");
        assertThat(Files.readString(dir.resolve("back/docs/a.txt"))).isEqualTo("changed");
    }


    @Test
    @EnabledIfEnvironmentVariable(named = "HERMOD_TEST_RESTIC", matches = ".+")
    void no_second_key_comes_into_a_place_without_the_pin() throws Exception {
        var k = keeping("sam");
        k.add(folder.toString(), "");
        var way = desk.says("sam", "keep-open");
        var http = trusting(way.path("certificate").asText());
        for (int i = 0; i < 2; i++) {
            var other = dir.resolve("other" + i);
            var b = new ProcessBuilder(RESTIC, "-r", other.toString(), "init", "-q").redirectErrorStream(true);
            b.environment().put("RESTIC_PASSWORD", way.path("key").asText());
            assertThat(Ends.code(b.start(), 60)).isZero();
            try (var keys = Files.list(other.resolve("keys"))) {
                for (var f : keys.toList()) assertThat(post(http, way.path("url").asText(), way.path("pass").asText(), "keys/" + f.getFileName(), Files.readAllBytes(f))).isEqualTo(403);
            }
        }
        said.clear();
        k.list();
        assertThat(said).hasSize(1);
        k.back(folder.toString(), "", dir.resolve("back").toString(), "");
    }


    @Test
    void a_space_that_is_full_still_lets_in_whoever_keeps_something_there() throws Exception {
        assertThat(desk.says("sam", "keep-open").path("pass").asText()).isNotEmpty();
        desk.says("sam", "share-space", "in", dir.resolve("pool").toString(), "up-to", "1G", "at", "127.0.0.1:0", "pin", "2468");
        clock.pass(Duration.ofMinutes(1));
        assertThat(desk.says("sam", "status").toString()).contains("space, 1.0 GB");
        assertThat(desk.says("sam", "keep-open").path("pass").asText()).isNotEmpty();
        var small = dir.resolve("full");
        Space.make(small);
        desk.program.home.keep(desk.program.home.settings().withSpace(new Home.SharedSpace(small.toString(), 1, "127.0.0.1", 0, 0)));
        desk.restart();
        clock.pass(Duration.ofMinutes(1));
        assertThat(desk.says("sam", "status").toString()).contains("space, 0.0 MB");
        assertThat(desk.says("sam", "keep-open", "removes", "yes", "pin", "2468").path("pass").asText()).isNotEmpty();
    }


    @Test
    void a_limit_together_holds_for_what_is_still_on_its_way() throws Exception {
        long limit = 1_000_000;
        var pool = dir.resolve("small");
        Space.make(pool);
        Space.Rights together = (p, kept) -> Math.max(0, limit - kept.entrySet().stream().filter(x -> !x.getKey().equals(p)).mapToLong(Map.Entry::getValue).sum()); // HouseList.roomToKeep with 'together'
        var a = "aa".repeat(32);
        var b = "bb".repeat(32);
        try (var s = new Space(pool, 100_000_000, "127.0.0.1", 0, PageCertificate.own(dir.resolve("c"), "127.0.0.1"), together, clock)) {
            var pem = PageCertificate.own(dir.resolve("c"), "127.0.0.1").pem();
            var url = "https://127.0.0.1:" + s.port() + "/";
            var passA = s.pass(a, true, false);
            var passB = s.pass(b, true, false);
            var bodyA = new byte[600_000];
            new Random(1).nextBytes(bodyA);
            var bodyB = new byte[600_000];
            new Random(2).nextBytes(bodyB);
            try (var sock = (SSLSocket) context(pem).getSocketFactory().createSocket("127.0.0.1", s.port())) {
                var out = sock.getOutputStream();
                out.write(("POST /data/" + sha(bodyA) + " HTTP/1.1\r\nHost: x\r\nAuthorization: Basic " + Base64.getEncoder().encodeToString(("hermod:" + passA).getBytes()) + "\r\nContent-Length: " + bodyA.length + "\r\n\r\n").getBytes());
                out.write(bodyA, 0, 300_000);
                out.flush();
                Thread.sleep(500); // A is on its way
                int forB = post(trusting(pem), url, passB, "data/" + sha(bodyB), bodyB);
                out.write(bodyA, 300_000, 300_000);
                out.flush();
                var answer = new String(sock.getInputStream().readNBytes(12));
                assertThat(s.kept().values().stream().mapToLong(Long::longValue).sum()).isEqualTo(600_000);
                assertThat(List.of(forB, answer)).isEqualTo(List.of(507, "HTTP/1.1 200"));
            }
        }
    }


    @Test
    void not_even_a_lock_is_written_where_a_disk_should_be() throws Exception {
        var way = desk.says("sam", "keep-open");
        var pool = dir.resolve("pool");
        Files.move(pool, dir.resolve("unplugged"));
        Files.createDirectories(pool); // what a mount leaves behind
        var lock = "a lock".getBytes();
        int status = post(trusting(way.path("certificate").asText()), way.path("url").asText(), way.path("pass").asText(), "locks/" + sha(lock), lock);
        try (var all = Files.walk(pool)) { assertThat(all.filter(Files::isRegularFile).count()).isZero(); }
        assertThat(status).isEqualTo(507);
    }


    @Test
    @EnabledIfEnvironmentVariable(named = "HERMOD_TEST_RESTIC", matches = ".+")
    void the_weekly_tests_find_in_a_few_weeks_what_is_spoiled_in_a_large_file() throws Exception {
        var big = new byte[60_000_000];
        new Random(3).nextBytes(big);
        Files.delete(folder.resolve("a.txt"));
        Files.delete(folder.resolve("b.txt"));
        Files.write(folder.resolve("film.mp4"), big);
        var k = keeping("sam");
        k.add(folder.toString(), "");
        var data = dir.resolve("pool").resolve(desk.says("sam", "me").path("person").asText()).resolve("data");
        List<Path> first;
        try (var s = Files.walk(data)) { first = s.filter(Files::isRegularFile).filter(f -> { try { return Files.size(f) > 1_000_000; } catch (IOException e) { return false; } }).toList(); }
        Files.writeString(folder.resolve("a.txt"), "hello");
        Files.writeString(folder.resolve("b.txt"), "again");
        Thread.sleep(1100);
        k.now();
        for (var f : first) { // the lender's disk spoils what is on it, and the sizes stay
            var b = Files.readAllBytes(f);
            for (int i = 1000; i < b.length - 1000; i += 50) b[i] ^= 1;
            Files.write(f, b);
        }
        said.clear();
        assertThatThrownBy(() -> { for (int week = 0; week < 4; week++) k.test(); }).hasMessageContaining("is spoiled in part");
        assertThat(k.worry()).contains("spoiled in part");
    }


    @Test
    @EnabledIfEnvironmentVariable(named = "HERMOD_TEST_RESTIC", matches = ".+")
    void what_was_kept_of_this_machine_comes_back_and_not_of_another() throws Exception {
        var k = keeping("sam");
        k.add(folder.toString(), "");
        // sam's laptop has a folder at the same path, and keeps it on the same lender
        Files.writeString(folder.resolve("a.txt"), "the laptop's");
        Thread.sleep(1100);
        assertThat(restic(desk.says("sam", "keep-open"), "backup", "-q", "--host", "laptop", "--tag", "hermod", folder.toString()).code()).isZero();
        Files.writeString(folder.resolve("a.txt"), "hello");
        said.clear();
        k.back(folder.toString(), "", dir.resolve("back").toString(), "");
        assertThat(Files.readString(dir.resolve("back/docs/a.txt"))).isEqualTo("hello");
        k.back(folder.toString(), "", dir.resolve("back2").toString(), "laptop");
        assertThat(Files.readString(dir.resolve("back2/docs/a.txt"))).isEqualTo("the laptop's");
        assertThat(said.get(said.size() - 1)).contains(", on laptop: ");
    }


    @Test
    @EnabledIfEnvironmentVariable(named = "HERMOD_TEST_RESTIC", matches = ".+")
    void copies_that_are_gone_are_missed() throws Exception {
        var k = keeping("sam");
        k.add(folder.toString(), "");
        for (int i = 0; i < 2; i++) { Files.writeString(folder.resolve("n.txt"), "" + i); Thread.sleep(1100); k.now(); }
        var place = dir.resolve("pool").resolve(desk.says("sam", "me").path("person").asText());
        try (var s = Files.walk(place)) { for (var f : s.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(f); } // a new disk, or whoever administers it
        assertThatThrownBy(k::now).hasMessageContaining("everything that you kept on desk is gone");
        assertThat(k.worry()).contains("is gone");
        k.now(true);
        assertThat(k.worry()).isEmpty();
        Files.writeString(folder.resolve("n.txt"), "more");
        try (var s = Files.walk(place.resolve("snapshots"))) { for (var f : s.filter(Files::isRegularFile).toList()) Files.delete(f); }
        k.now();
        assertThat(k.worry()).contains("is not on desk any more, and nobody here let it go");
    }


    @Test
    @EnabledIfEnvironmentVariable(named = "HERMOD_TEST_RESTIC", matches = ".+")
    void a_folder_is_found_again_by_the_name_that_it_was_given() throws Exception {
        var link = Files.createSymbolicLink(dir.resolve("home/Documents"), folder);
        var k = keeping("sam");
        k.add(link.toString(), "");
        k.back(link.resolve("a.txt").toString(), "", dir.resolve("back").toString(), "");
        assertThat(dir.resolve("back/a.txt")).hasContent("hello");
        k.stop(link.toString());
        assertThatThrownBy(k::now).hasMessageContaining("nothing is kept yet");
    }


    @Test
    @EnabledIfEnvironmentVariable(named = "HERMOD_TEST_RESTIC", matches = ".+")
    void a_lock_that_was_left_behind_stops_nothing() throws Exception {
        var k = keeping("sam");
        k.add(folder.toString(), "");
        var big = Files.createDirectories(dir.resolve("big"));
        var b = new byte[200_000_000];
        new Random(5).nextBytes(b);
        Files.write(big.resolve("f"), b);
        var way = desk.says("sam", "keep-open");
        Files.writeString(dir.resolve("c.pem"), way.path("certificate").asText());
        var pb = new ProcessBuilder(RESTIC, "backup", "-q", "--host", "desk", big.toString()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
        pb.environment().put("RESTIC_REPOSITORY", "rest:" + way.path("url").asText());
        pb.environment().put("RESTIC_REST_USERNAME", "hermod");
        pb.environment().put("RESTIC_REST_PASSWORD", way.path("pass").asText());
        pb.environment().put("RESTIC_PASSWORD", way.path("key").asText());
        pb.environment().put("RESTIC_CACERT", dir.resolve("c.pem").toString());
        var locks = dir.resolve("pool").resolve(desk.says("sam", "me").path("person").asText()).resolve("locks");
        var p = pb.start();
        for (int i = 0; i < 200 && (!Files.isDirectory(locks) || Files.list(locks).findAny().isEmpty()); i++) Thread.sleep(20);
        p.destroyForcibly().waitFor(); // a laptop that lost its power or its network
        try (var l = Files.list(locks)) { assertThat(l.count()).isPositive(); }
        for (int i = 0; i < 3; i++) {
            Files.writeString(folder.resolve("n.txt"), "" + i);
            Thread.sleep(1100);
            k.now();
        }
        k.tidy(() -> "2468");
        assertThat(said.get(said.size() - 1)).startsWith("now ");
        said.clear();
        k.tidy(() -> { throw new IOException("not asked"); });
        assertThat(said).singleElement().asString().startsWith("nothing to let go: 2 copies");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HERMOD_TEST_RESTIC", matches = ".+")
    void whoever_comes_back_has_the_key_of_their_copies_also_with_nothing_but_the_paper() throws Exception {
        var words = new ArrayList<String>();
        desk.says("kid", "hello", "name", "Kim", "pin", "1111").path("words").forEach(w -> words.add(w.asText()));
        desk.change("sam", "2468", "let-in", "name", "Kim");
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/storage", "up-to", "1G");
        var k = keeping("kid");
        k.add(folder.toString(), "");
        var keyFile = desk.home.state().resolve("people/kid-storage-key");
        var before = Files.readString(keyFile);
        desk.change("sam", "2468", "put-out", "person", "Kim");
        assertThatThrownBy(() -> desk.says("kid", "hello", "name", "Kim", "pin", "9999")).as("not somebody else at Kim's keyboard").hasMessage("that is not your PIN");
        assertThat(desk.says("kid", "hello", "name", "Kim", "pin", "1111").has("words")).as("no new ones").isFalse();
        assertThat(Files.readString(keyFile)).isEqualTo(before);
        assertThat(desk.change("sam", "2468", "let-in", "name", "Kim").toString()).contains("Kim will be in the house again", "Kim may use desk's storage");
        k.list();
        // And at another computer, where there is nothing of Kim's.
        assertThatThrownBy(() -> desk.says("kim", "keep-open")).hasMessageContaining("does not know you");
        assertThatThrownBy(() -> desk.says("kim", "hello", "name", "Kim", "pin", "3333")).hasMessageContaining("--paper");
        assertThatThrownBy(() -> desk.says("kim", "hello", "words", String.join(" ", java.util.Collections.nCopies(23, "abandon")) + " art", "pin", "3333")).hasMessageContaining("does not know whoever");
        assertThat(desk.says("kim", "hello", "words", String.join(" ", words), "pin", "3333").path("text").asText()).isEqualTo("welcome back, Kim");
        said.clear();
        keeping("kim").back(folder.toString(), "", dir.resolve("back").toString(), "");
        assertThat(dir.resolve("back/docs/a.txt")).hasContent("hello");
        desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Kim", "lost", "yes");
        assertThatThrownBy(() -> desk.says("lee", "hello", "words", String.join(" ", words), "pin", "3333")).hasMessageContaining("never count again");
    }

    @Test
    void the_words_of_the_house_do_not_belong_on_another_computer() throws Exception {
        try (var other = new Trial(dir.resolve("other"), clock)) {
            var words = other.makeHouse();
            assertThatThrownBy(() -> other.says("kid", "hello", "words", words, "pin", "3333")).hasMessageContaining("the words of the house itself");
        }
    }
}
