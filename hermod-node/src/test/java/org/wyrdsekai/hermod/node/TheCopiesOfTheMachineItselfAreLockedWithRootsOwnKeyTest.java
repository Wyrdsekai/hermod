package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Found by a reader who had not built it, and traced to the end (2026-12-21): {@code sudo hermod keep /etc} had root
 * keep the machine's settings under the key that the program on the machine handed over, and where it said. The program
 * has no rights of its own, and one that was taken over could name a place of its own and read all of it, the hashes of
 * the passwords and the machine's own keys among it; and what root had back from there was whatever it said. Now the key
 * of the machine's own copies is root's: made the first time, kept where only root reads it, and never taken from what
 * the program says. The program still says where; a place that it names holds what it cannot read, and cannot change.
 */
class TheCopiesOfTheMachineItselfAreLockedWithRootsOwnKeyTest {

    @TempDir Path dir;
    private final List<String> said = new ArrayList<>();
    private final List<Map<String, String>> asked = new ArrayList<>();

    /** The program on the machine, taken over: it answers with a place and a key of its own. */
    private JsonNode service(String what, Map<String, String> args) throws IOException {
        asked.add(Map.copyOf(args));
        return switch (what) {
            case "status" -> LocalSocket.JSON.readTree("{\"machines\":[{\"here\":true,\"name\":\"desk\"}]}");
            case "keep-open" -> LocalSocket.JSON.readTree("{\"url\":\"https://127.0.0.1:9/\",\"pass\":\"a pass\",\"key\":\"the services own key\",\"certificate\":\"\",\"machine\":\"tank\",\"kept\":0,\"may\":1000000,\"free\":1000000,\"arrived\":{}}");
            default -> throw new IllegalArgumentException("not asked of it here: " + what);
        };
    }

    /** A restic that writes down where and with which key it was run, and answers as an empty place does. */
    private Path restic() throws IOException {
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")));
        var f = dir.resolve("restic");
        Files.writeString(f, """
            #!/bin/sh
            [ "$1" = version ] && { echo "restic 0.20.0 compiled with go1.25 on linux/amd64"; exit 0; }
            printf '%s|%s|%s\\n' "$RESTIC_REPOSITORY" "$RESTIC_PASSWORD" "$*" >> "RAN"
            case "$1" in
              cat) [ -e "BEGUN" ] || exit 10 ;;
              init) : > "BEGUN" ;;
              backup) echo '{"message_type":"summary","data_added_packed":10,"snapshot_id":"0123456789abcdef","total_files_processed":1,"total_bytes_processed":5}' ;;
              snapshots) echo '[]' ;;
            esac
            exit 0
            """.replace("RAN", dir.resolve("ran").toString()).replace("BEGUN", dir.resolve("begun").toString()));
        Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rwx------"));
        return f;
    }

    private Keeping root(Path restic) {
        return new Keeping(dir.resolve("root"), restic, this::service, said::add, Clock.systemUTC(), command -> true, "sam", dir.resolve("system"));
    }

    private List<String[]> ran() throws IOException {
        var f = dir.resolve("ran");
        return Files.exists(f) ? Files.readAllLines(f).stream().map(l -> l.split("\\|", 3)).toList() : List.of();
    }

    @Test
    void roots_copies_are_locked_with_a_key_of_roots_own_and_never_the_one_that_the_service_hands_over() throws Exception {
        var etc = Files.createDirectories(dir.resolve("etc"));
        Files.writeString(etc.resolve("shadow"), "root:the hash of root's password");
        root(restic()).add(etc.toString(), "");
        var all = ran();
        assertThat(all).as("restic ran for it").hasSizeGreaterThan(3);
        assertThat(all).as("and never with the key that the service handed over").noneMatch(r -> r[1].equals("the services own key"));
        assertThat(asked).as("asked as sam, whose place it is").anyMatch(a -> "sam".equals(a.get("for-user")));
        var file = dir.resolve("root/.config/hermod/keep.key");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).as("for root's eyes alone").isEqualTo("rw-------");
        var key = Files.readString(file).strip();
        assertThat(key).matches("[A-Za-z0-9_-]{43}");
        assertThat(said.toString()).contains("locked with a key of its own, which only root can read: " + file, "Keep a copy of that file somewhere else");
        for (var r : all) {
            assertThat(r[1]).as("with root's key, for " + r[2]).isEqualTo(key).isNotEqualTo("the services own key");
            assertThat(r[0]).as("in a place of the machine's own, within the place that the service names").isEqualTo("rest:https://127.0.0.1:9/" + Keeping.placeOf(key) + "/");
        }
        assertThat(Keeping.placeOf(key)).matches("machine-[0-9a-f]{32}");

        // And again, as the timer of the system runs it: the same key.
        root(restic()).now();
        assertThat(ran()).allMatch(r -> r[1].equals(key));
        assertThat(Files.readString(file).strip()).isEqualTo(key);
    }

    @Test
    void a_persons_own_copies_still_go_by_the_key_from_their_24_words() throws Exception {
        var photos = Files.createDirectories(dir.resolve("photos"));
        Files.writeString(photos.resolve("a.jpg"), "a picture");
        new Keeping(dir.resolve("sam"), restic(), this::service, said::add, Clock.systemUTC(), command -> true).add(photos.toString(), "");
        assertThat(ran()).isNotEmpty().allMatch(r -> r[1].equals("the services own key") && r[0].equals("rest:https://127.0.0.1:9/"));
        assertThat(dir.resolve("sam/.config/hermod/keep.key")).doesNotExist();
    }

    @Test
    void without_its_key_nothing_of_the_machines_own_is_asked_for() throws Exception {
        assertThatThrownBy(() -> root(restic()).list()).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("this machine has no key of its own for its copies at " + dir.resolve("root/.config/hermod/keep.key") + ". To have back what another machine kept, put the key of that one there");
        assertThat(ran()).isEmpty();
    }

    @Test
    void a_key_that_others_may_read_or_that_is_a_link_is_not_used() throws Exception {
        var etc = Files.createDirectories(dir.resolve("etc"));
        Files.writeString(etc.resolve("fstab"), "what is mounted where");
        var file = dir.resolve("root/.config/hermod/keep.key");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "A".repeat(43) + "\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        assertThatThrownBy(() -> root(restic()).add(etc.toString(), "")).isInstanceOf(IOException.class).hasMessageContaining("is open to others");
        Files.delete(file);
        Files.createSymbolicLink(file, dir.resolve("elsewhere"));
        Files.writeString(dir.resolve("elsewhere"), "A".repeat(43) + "\n");
        Files.setPosixFilePermissions(dir.resolve("elsewhere"), PosixFilePermissions.fromString("rw-------"));
        assertThatThrownBy(() -> root(restic()).add(etc.toString(), "")).isInstanceOf(IOException.class).hasMessage(file + " is not root's own, so its key is not used");
        assertThat(ran()).isEmpty();
    }

    /** With the real restic, whose path is in HERMOD_TEST_RESTIC, and a house of one machine that lends space. */
    @Test
    @EnabledIfEnvironmentVariable(named = "HERMOD_TEST_RESTIC", matches = ".+")
    void what_the_service_holds_opens_nothing_of_the_machines_own_copies() throws Exception {
        var clock = new Trial.Shifting();
        var desk = new Trial(dir.resolve("desk"), clock);
        try {
            desk.makeHouse();
            desk.says("sam", "share-space", "in", dir.resolve("pool").toString(), "up-to", "3G", "at", "127.0.0.1:0", "pin", "2468");
            clock.pass(Duration.ofMinutes(1));
            var restic = Path.of(System.getenv("HERMOD_TEST_RESTIC"));
            var photos = Files.createDirectories(dir.resolve("home/photos"));
            Files.writeString(photos.resolve("a.jpg"), "a picture");
            new Keeping(dir.resolve("home"), restic, (what, args) -> ask(desk, "sam", what, args), said::add, clock, command -> true).add(photos.toString(), "");
            var etc = Files.createDirectories(dir.resolve("etc"));
            Files.writeString(etc.resolve("shadow"), "root:the hash of root's password");
            var root = new Keeping(dir.resolve("root"), restic, (what, args) -> ask(desk, "root", what, args), said::add, clock, command -> true, "sam", dir.resolve("system"));
            root.add(etc.toString(), "");
            assertThat(said.toString()).contains("kept on desk: 1 files", "fetched back and compared: 1 files, all the same");

            // All that the service has: the way to sam's place, and sam's key.
            var way = desk.says("sam", "keep-open");
            var own = run(restic, way, way.path("url").asText(), "snapshots", "--json");
            assertThat(own.code()).isZero();
            assertThat(own.out()).as("sam's own place, which the service opens, has nothing of root's in it").contains(photos.toString()).doesNotContain(etc.toString());
            var place = Keeping.placeOf(Files.readString(dir.resolve("root/.config/hermod/keep.key")).strip());
            assertThat(run(restic, way, way.path("url").asText() + place + "/", "cat", "config").code()).as("and root's place does not open with sam's key").isEqualTo(12);
            try (var all = Files.walk(dir.resolve("pool"))) {
                assertThat(all.map(Path::toString).toList()).as("at the machine that lends the space, a place of its own within sam's")
                    .anyMatch(f -> f.endsWith("/" + place + "/config"));
            }

            root.back(etc.toString(), "", dir.resolve("had").toString(), "");
            assertThat(dir.resolve("had/etc/shadow")).hasContent("root:the hash of root's password");
        } finally {
            desk.close();
        }
    }

    private static JsonNode ask(Trial desk, String user, String what, Map<String, String> args) throws IOException {
        try { return desk.ask.answer(user, what, args); } catch (RuntimeException | IOException e) { throw e; } catch (Exception e) { throw new IOException(e); }
    }

    private record Out(int code, String out) {}

    private Out run(Path restic, JsonNode way, String url, String... args) throws Exception {
        var cert = dir.resolve("c.pem");
        Files.writeString(cert, way.path("certificate").asText());
        var command = new ArrayList<>(List.of(restic.toString()));
        command.addAll(List.of(args));
        var b = new ProcessBuilder(command).redirectErrorStream(true);
        b.environment().keySet().removeIf(k -> k.startsWith("RESTIC_"));
        b.environment().put("RESTIC_REPOSITORY", "rest:" + url);
        b.environment().put("RESTIC_REST_USERNAME", "hermod");
        b.environment().put("RESTIC_REST_PASSWORD", way.path("pass").asText());
        b.environment().put("RESTIC_PASSWORD", way.path("key").asText());
        b.environment().put("RESTIC_CACERT", cert.toString());
        b.environment().put("RESTIC_CACHE_DIR", dir.resolve("cache").toString());
        var p = b.start();
        var out = Ends.said(p, 60);
        return new Out(p.waitFor(), out);
    }
}
