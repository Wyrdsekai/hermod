package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Folders with the real Syncthing: one that this program runs as a machine of the house does, and others that stand for
 * somebody's phone and tablet.
 */
@EnabledIfEnvironmentVariable(named = "HERMOD_TEST_SYNCTHING", matches = ".+")
class APersonsDevicesCarryTheirFoldersHereLockedTest {

    private static final String KIM = "ab".repeat(32);
    private static final String LEE = "cd".repeat(32);
    private static final String WORDS = "what only kim knows";

    @TempDir Path dir;
    private final Path program = Path.of(System.getenv().getOrDefault("HERMOD_TEST_SYNCTHING", "none"));
    private final Set<String> inTheHouse = ConcurrentHashMap.newKeySet();
    private final Map<String, Long> mayKeep = new ConcurrentHashMap<>();
    private final List<AutoCloseable> open = new ArrayList<>();
    private final AtomicInteger marks = new AtomicInteger();
    private Syncthing house;
    private Folders folders;
    private int port;

    /** A device of somebody: a Syncthing of its own, which is told what an app would be told by its owner. */
    private final class Device {
        final Syncthing it;
        final Path files;
        Device(String name) throws IOException {
            files = Files.createDirectories(dir.resolve(name + "-files"));
            it = Syncthing.start(program, dir.resolve(name + "-keys"), dir.resolve(name + "-index"), "127.0.0.1", free());
            open.add(it);
            var d = LocalSocket.JSON.createObjectNode().put("deviceID", house.id()).put("name", "house");
            d.putArray("addresses").add("tcp://127.0.0.1:" + port);
            it.tell("POST", "/rest/config/devices", d);
        }
        /** Share a folder with the house, locked with a password or not. */
        void share(String id, String label, String password) throws IOException {
            var f = LocalSocket.JSON.createObjectNode().put("id", id).put("label", label).put("path", files.toString()).put("type", "sendreceive").put("fsWatcherEnabled", false);
            var with = f.putArray("devices").addObject().put("deviceID", house.id());
            if (password != null) with.put("encryptionPassword", password);
            it.tell("POST", "/rest/config/folders", f);
        }
        void put(String name, int size) throws IOException {
            var b = new byte[size];
            new Random().nextBytes(b);
            Files.write(files.resolve(name), b);
        }
        void looked(String id) throws IOException { it.tell("POST", "/rest/db/scan?folder=" + id, null); }
    }

    private static int free() throws IOException { try (var s = new ServerSocket(0)) { return s.getLocalPort(); } }

    @BeforeEach
    void start() throws Exception {
        port = free();
        house = Syncthing.start(program, dir.resolve("keys"), dir.resolve("space/folders.index"), "127.0.0.1", port);
        // Counts how often the part is told a new mark: each time it begins the folder anew.
        var counted = (Folders.Part) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Folders.Part.class, AutoCloseable.class}, (p, m, a) -> {
            if (m.getName().equals("hold")) marks.incrementAndGet();
            try { return m.invoke(house, a); } catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
        });
        inTheHouse.add(KIM);
        inTheHouse.add(LEE);
        folders = new Folders(counted, dir.resolve("space/folders"), dir.resolve("known.json"), new Folders.Rights() {
            @Override public boolean isIn(String person) { return inTheHouse.contains(person); }
            @Override public long room(String person) { return inTheHouse.contains(person) ? mayKeep.getOrDefault(person, 0L) - folders.kept().getOrDefault(person, 0L) : -1; }
        }, Clock.systemUTC());
        open.add(folders);
    }

    @AfterEach
    void stop() throws Exception { for (var c : open) c.close(); }

    private void soon(String what, BooleanSupplier done) throws Exception {
        long until = System.nanoTime() + 90_000_000_000L;
        while (true) {
            folders.look();
            if (done.getAsBoolean()) return;
            if (System.nanoTime() > until) throw new AssertionError("not within a minute and a half: " + what + "; " + folders.of(KIM));
            Thread.sleep(300);
        }
    }

    /** For a while nothing is to happen. */
    private void aWhile() throws Exception {
        for (int i = 0; i < 20; i++) { folders.look(); Thread.sleep(300); }
    }

    /** The bytes of the files that somebody has here. Files come and go while it looks. */
    private long here(String person) throws IOException {
        var at = dir.resolve("space/folders").resolve(person);
        long[] sum = new long[1];
        if (!Files.exists(at)) return 0;
        Files.walkFileTree(at, new java.nio.file.SimpleFileVisitor<>() {
            @Override public java.nio.file.FileVisitResult visitFile(Path f, java.nio.file.attribute.BasicFileAttributes a) {
                if (a.isRegularFile() && !f.toString().contains(".stfolder")) sum[0] += a.size();
                return java.nio.file.FileVisitResult.CONTINUE;
            }
            @Override public java.nio.file.FileVisitResult visitFileFailed(Path f, IOException e) { return java.nio.file.FileVisitResult.CONTINUE; }
            @Override public java.nio.file.FileVisitResult postVisitDirectory(Path d, IOException e) { return java.nio.file.FileVisitResult.CONTINUE; }
        });
        return sum[0];
    }

    private ObjectNode kims() { return folders.of(KIM); }

    @Test
    void a_device_is_answered_once_somebody_has_said_that_it_is_theirs_and_what_it_brings_cannot_be_read_here() throws Exception {
        mayKeep.put(KIM, 50_000_000L);
        var phone = new Device("phone");
        Files.writeString(phone.files.resolve("letter-to-the-bank.txt"), "the number of the account is 12345678, " + "and more of it. ".repeat(2000));
        phone.put("holiday.jpg", 400_000);
        phone.share("abcde-fghij", "Papers", WORDS);
        aWhile();
        assertThat(house.received()).as("nobody has said whose it is, so it is not answered").isEmpty();
        assertThat(kims().path("folders")).isEmpty();

        folders.mine(KIM, phone.it.id().toLowerCase().replace("-", " "));
        assertThatThrownBy(() -> folders.mine(LEE, phone.it.id())).hasMessageContaining("somebody else");
        soon("the folder is here", () -> kims().path("folders").size() == 1 && kims().path("folders").get(0).path("wants").asLong() == 0 && kims().path("folders").get(0).path("bytes").asLong() > 400_000);
        assertThat(kims().path("folders").get(0).path("label").asText()).isEqualTo("Papers");
        assertThat(folders.of(LEE).path("folders")).as("and only its owner is told of it").isEmpty();
        assertThat(here(KIM)).as("the two files, locked").isBetween(430_000L, 440_000L);
        assertThat(folders.kept().get(KIM)).as("counted with the directories that they lie in, and with what is written down of them").isBetween(here(KIM) + 2 * Folders.A_DIRECTORY, here(KIM) + 40 * Folders.A_DIRECTORY);

        // What lies on this machine's disk says neither what the files are called nor what is in them.
        try (Stream<Path> all = Files.walk(dir.resolve("space"))) {
            for (var f : all.filter(Files::isRegularFile).toList()) {
                assertThat(f.toString()).doesNotContain("letter").doesNotContain("holiday").doesNotContain("Papers").doesNotContain("abcde");
                assertThat(new String(Files.readAllBytes(f), StandardCharsets.ISO_8859_1)).doesNotContain("number of the account").doesNotContain("letter-to-the-bank");
            }
        }
        assertThat(Files.readString(dir.resolve("known.json"))).as("what its owner calls it is kept, for them").contains("Papers");
    }

    /** The files that somebody has here, by what they are called on this disk. */
    private List<String> files(String person) {
        var at = dir.resolve("space/folders").resolve(person);
        if (!Files.exists(at)) return List.of();
        try (Stream<Path> all = Files.walk(at)) { return all.filter(Files::isRegularFile).filter(f -> !f.toString().contains(".stfolder")).map(f -> f.getFileName().toString()).sorted().toList(); }
        catch (IOException | java.io.UncheckedIOException e) { return List.of("not read: " + e.getMessage()); } // files come and go while it looks
    }

    /** What carries the folders ends and begins anew, as when the machine is started again, and is told again what it carries. */
    private void startedAgain(boolean atOnce) throws Exception {
        folders.close();
        if (atOnce) house.endAtOnce(); else house.close();
        house = Syncthing.start(program, dir.resolve("keys"), dir.resolve("space/folders.index"), "127.0.0.1", port);
        open.add(house);
        folders = new Folders(house, dir.resolve("space/folders"), dir.resolve("known.json"), new Folders.Rights() {
            @Override public boolean isIn(String person) { return inTheHouse.contains(person); }
            @Override public long room(String person) { return inTheHouse.contains(person) ? mayKeep.getOrDefault(person, 0L) - folders.kept().getOrDefault(person, 0L) : -1; }
        }, Clock.systemUTC());
        open.add(folders);
    }

    @Test
    void when_what_carries_the_folders_is_started_again_nothing_is_there_twice() throws Exception {
        mayKeep.put(KIM, 50_000_000L);
        var phone = new Device("phone");
        phone.put("holiday.jpg", 400_000);
        phone.put("another.jpg", 300_000);
        phone.share("abcde-fghij", "Papers", WORDS);
        folders.mine(KIM, phone.it.id());
        soon("the folder is here", () -> kims().path("folders").size() == 1 && kims().path("folders").get(0).path("wants").asLong() == 0 && kims().path("folders").get(0).path("bytes").asLong() > 700_000);
        var before = files(KIM);
        long bytes = here(KIM);
        assertThat(before).hasSize(2);

        for (boolean atOnce : new boolean[]{false, true, true}) { // ended as it should be, and as a fault or a power cut ends it
            startedAgain(atOnce);
            soon("the device is back", () -> kims().path("devices").size() == 1 && kims().path("devices").get(0).path("here").asBoolean() && kims().path("folders").size() == 1);
            aWhile();
            phone.looked("abcde-fghij");
            aWhile();
            assertThat(files(KIM)).as("ended " + (atOnce ? "at once" : "as it should be")).isEqualTo(before);
            assertThat(here(KIM)).isEqualTo(bytes);
        }
        phone.put("a-third.jpg", 200_000);
        phone.looked("abcde-fghij");
        soon("and what is new still comes", () -> files(KIM).size() == 3);
    }

    @Test
    void a_second_device_of_the_same_person_gets_the_folder_through_here_and_somebody_elses_device_does_not() throws Exception {
        mayKeep.put(KIM, 50_000_000L);
        mayKeep.put(LEE, 50_000_000L);
        var phone = new Device("phone");
        phone.put("holiday.jpg", 300_000);
        phone.share("abcde-fghij", "Camera", WORDS);
        folders.mine(KIM, phone.it.id());
        soon("the folder is here", () -> kims().path("folders").size() == 1 && kims().path("bytes").asLong() > 300_000);

        var tablet = new Device("tablet");
        tablet.share("abcde-fghij", "Camera", WORDS);
        folders.mine(KIM, tablet.it.id());
        soon("the tablet has the picture", () -> Files.exists(tablet.files.resolve("holiday.jpg")));
        assertThat(Files.readAllBytes(tablet.files.resolve("holiday.jpg"))).isEqualTo(Files.readAllBytes(phone.files.resolve("holiday.jpg")));

        // Lee's device says that it has the same folder, and even knows the password.
        var other = new Device("other");
        other.share("abcde-fghij", "Camera", WORDS);
        folders.mine(LEE, other.it.id());
        soon("Lee is told why not", () -> folders.of(LEE).path("refused").size() == 1);
        aWhile();
        assertThat(folders.of(LEE).path("refused").get(0).path("why").asText()).contains("somebody else has a folder with the same id");
        assertThat(Files.exists(other.files.resolve("holiday.jpg"))).as("a folder belongs to whoever brought it").isFalse();
        assertThat(house.folders().get("abcde-fghij").devices()).containsExactlyInAnyOrder(phone.it.id(), tablet.it.id());
    }

    @Test
    void a_folder_that_is_not_locked_is_not_taken_and_its_owner_is_told_why() throws Exception {
        mayKeep.put(KIM, 50_000_000L);
        var phone = new Device("phone");
        phone.put("holiday.jpg", 300_000);
        phone.share("abcde-fghij", "Camera", null);
        folders.mine(KIM, phone.it.id());
        soon("Kim is told why not", () -> kims().path("refused").size() == 1);
        aWhile();
        assertThat(kims().path("refused").get(0).path("why").asText()).contains("not locked");
        assertThat(kims().path("refused").get(0).path("label").asText()).isEqualTo("Camera");
        assertThat(kims().path("folders")).isEmpty();
        assertThat(here(KIM)).isZero();
        assertThat(house.folders()).isEmpty();

        // A folder whose id is "..": the part reads that as a way out of where it stands, and every look after it failed.
        var odd = LocalSocket.JSON.createObjectNode().put("id", "..").put("label", "Odd").put("path", Files.createDirectories(dir.resolve("odd")).toString()).put("type", "sendreceive").put("fsWatcherEnabled", false);
        odd.putArray("devices").addObject().put("deviceID", house.id()).put("encryptionPassword", WORDS);
        phone.it.tell("POST", "/rest/config/folders", odd);
        soon("Kim is told of that one too", () -> kims().path("refused").size() == 2);
        aWhile();
        assertThat(kims().path("refused").toString()).contains("an id of letters, digits and dashes");
        assertThat(house.folders()).isEmpty();
    }

    @Test
    void what_does_not_fit_does_not_come_at_all_and_comes_once_it_fits() throws Exception {
        mayKeep.put(KIM, 2_200_000L);
        var phone = new Device("phone");
        for (int i = 0; i < 6; i++) phone.put("film" + i + ".bin", 1_000_000);
        phone.share("abcde-fghij", "Films", WORDS);
        folders.mine(KIM, phone.it.id());
        soon("Kim is told that it does not fit", () -> kims().has("waiting"));
        aWhile();
        assertThat(here(KIM)).as("six million bytes want to come where two may be kept, and none of them has").isZero();
        assertThat(kims().path("waiting").path("wants").asLong()).isBetween(6_000_000L, 6_100_000L);
        assertThat(kims().path("waiting").path("room").asLong()).isBetween(2_100_000L, 2_200_000L);

        for (int i = 2; i < 6; i++) Files.delete(phone.files.resolve("film" + i + ".bin"));
        phone.looked("abcde-fghij");
        soon("the two that are left have come", () -> { try { return here(KIM) > 2_000_000 && !kims().has("waiting") && kims().path("folders").get(0).path("wants").asLong() == 0; } catch (IOException e) { return false; } });
        assertThat(here(KIM)).isLessThan(2_100_000L);

        phone.put("one-more.bin", 500_000);
        phone.looked("abcde-fghij");
        soon("Kim is told again", () -> kims().has("waiting"));
        aWhile();
        assertThat(here(KIM)).as("and what is here stays as it is").isBetween(2_000_000L, 2_100_000L);

        mayKeep.put(KIM, 3_200_000L); // she is given more
        soon("it comes", () -> { try { return here(KIM) > 2_500_000 && !kims().has("waiting"); } catch (IOException e) { return false; } });
    }

    /** A folder is open by what was seen to fit, and not by all the room that its owner has. */
    @Test
    void what_a_device_thinks_of_between_two_looks_waits_for_the_next() throws Exception {
        mayKeep.put(KIM, 100_000_000L);
        var phone = new Device("phone");
        phone.put("first.bin", 1_000_000);
        phone.share("abcde-fghij", "Films", WORDS);
        folders.mine(KIM, phone.it.id());
        soon("the first is here", () -> { try { return here(KIM) > 1_000_000 && kims().path("folders").get(0).path("wants").asLong() > 0 == false && !house.received().isEmpty(); } catch (IOException e) { return false; } });
        // Something small wants to come, and it is looked at once: now the folder is open. Then much more comes, and nobody looks.
        phone.put("second.bin", 500_000);
        phone.looked("abcde-fghij");
        for (int i = 0; house.wants("abcde-fghij").bytes() == 0; i++) { assertThat(i).isLessThan(300); Thread.sleep(100); }
        folders.look();
        for (int i = 0; here(KIM) < 1_500_000; i++) { assertThat(i).isLessThan(300); Thread.sleep(100); }
        for (int i = 0; i < 30; i++) phone.put("more" + i + ".bin", 2_000_000);
        phone.looked("abcde-fghij");
        Thread.sleep(8_000);
        assertThat(here(KIM)).as("sixty million bytes more would fit, but nobody has seen them yet").isLessThan(40_000_000L);
        soon("after a look, all of it", () -> { try { return here(KIM) > 61_000_000; } catch (IOException e) { return false; } });
    }

    @Test
    void much_comes_without_being_begun_anew_all_the_time_and_others_who_write_to_the_disk_do_not_hold_it_up() throws Exception {
        mayKeep.put(KIM, 400_000_000L);
        var phone = new Device("phone");
        for (int i = 0; i < 40; i++) phone.put("film" + i + ".bin", 5_000_000);
        phone.share("abcde-fghij", "Films", WORDS);
        folders.mine(KIM, phone.it.id());
        var others = new Thread(() -> { // somebody else's copies arrive on the same disk meanwhile
            try {
                for (int i = 0; i < 40 && !Thread.currentThread().isInterrupted(); i++) { Files.write(dir.resolve("space/other" + i), new byte[2_000_000]); Thread.sleep(150); }
            } catch (IOException | InterruptedException e) { /* the test is over */ }
        });
        others.start();
        soon("all of it is here", () -> { try { return here(KIM) > 200_000_000 && kims().path("folders").get(0).path("wants").asLong() == 0; } catch (IOException e) { return false; } });
        others.interrupt();
        others.join();
        assertThat(marks.get()).as("how often the part was told a new mark").isLessThan(12);
    }

    @Test
    void who_is_put_out_of_the_house_has_no_device_here_from_that_moment() throws Exception {
        mayKeep.put(KIM, 50_000_000L);
        var phone = new Device("phone");
        phone.put("holiday.jpg", 300_000);
        phone.share("abcde-fghij", "Camera", WORDS);
        folders.mine(KIM, phone.it.id());
        soon("the folder is here", () -> { try { return here(KIM) > 300_000 && house.received().containsKey(phone.it.id()); } catch (IOException e) { return false; } });

        inTheHouse.remove(KIM);
        folders.look();
        assertThat(house.devices()).isEmpty();
        Thread.sleep(1500);
        assertThat(house.received()).as("its connection is gone").isEmpty();
        phone.put("after.jpg", 300_000);
        phone.looked("abcde-fghij");
        aWhile();
        assertThat(here(KIM)).as("nothing more comes, and what was here is still here for whoever owns the machine to decide").isBetween(300_000L, 310_000L);
        assertThatThrownBy(() -> folders.mine(KIM, phone.it.id())).hasMessageContaining("does not know you");

        folders.dropAll(KIM);
        assertThat(here(KIM)).isZero();
        assertThat(folders.kept()).doesNotContainKey(KIM);
        assertThat(house.folders()).isEmpty();
    }

    @Test
    void it_does_not_begin_where_devices_could_not_reach_it() throws Exception {
        try (var taken = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            assertThatThrownBy(() -> Syncthing.start(program, dir.resolve("other-keys"), dir.resolve("other-index"), "127.0.0.1", taken.getLocalPort()))
                .hasMessageContaining("nothing can listen for devices at 127.0.0.1 port " + taken.getLocalPort()).hasMessageContaining("in use");
        }
        assertThatThrownBy(() -> Syncthing.start(program, dir.resolve("other-keys"), dir.resolve("other-index"), "127.0.0.1</listenAddress><x>", free())).hasMessageContaining("no address");
        assertThat(ProcessHandle.current().descendants().filter(p -> p.info().commandLine().orElse("").contains("other-keys")).count()).as("and nothing of it is left running").isZero();
    }

    /** It answers on this machine only, but so can every program there; without a password each of them could have steered it. */
    @Test
    void no_other_program_on_the_machine_steers_it_without_the_key() throws Exception {
        var settings = Files.readString(dir.resolve("keys/config.xml"));
        var at = "http://127.0.0.1:" + settings.replaceAll("(?s).*<address>127\\.0\\.0\\.1:([0-9]+)</address>.*", "$1");
        var http = HttpClient.newBuilder().cookieHandler(new java.net.CookieManager()).build();
        var page = http.send(HttpRequest.newBuilder(URI.create(at + "/")).build(), HttpResponse.BodyHandlers.ofString());
        var token = page.headers().allValues("set-cookie").stream().filter(c -> c.startsWith("CSRF-Token")).findFirst().orElse("none=none").split(";")[0].split("=", 2);
        // As its own settings page would ask, which needs no key where no password is set.
        var asThePage = http.send(HttpRequest.newBuilder(URI.create(at + "/rest/config")).header("X-" + token[0], token[1]).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(asThePage.statusCode()).isIn(401, 403);
        assertThat(http.send(HttpRequest.newBuilder(URI.create(at + "/rest/config")).header("X-API-Key", "a guess").build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isIn(401, 403);
        assertThat(house.devices()).as("and with the key it answers").isEmpty();
        assertThat(java.nio.file.Files.getPosixFilePermissions(dir.resolve("keys/config.xml"))).as("the key is in a file that only this program reads").containsExactlyInAnyOrder(java.nio.file.attribute.PosixFilePermission.OWNER_READ, java.nio.file.attribute.PosixFilePermission.OWNER_WRITE);
        // And it tells nobody outside anything.
        assertThat(settings).contains("<globalAnnounceEnabled>false</globalAnnounceEnabled>", "<relaysEnabled>false</relaysEnabled>", "<natEnabled>false</natEnabled>", "<urAccepted>-1</urAccepted>", "<autoUpgradeIntervalH>0</autoUpgradeIntervalH>", "<crashReportingEnabled>false</crashReportingEnabled>");
        var options = house.get("/rest/config/options");
        assertThat(options.path("globalAnnounceEnabled").asBoolean()).isFalse();
        assertThat(options.path("relaysEnabled").asBoolean()).isFalse();
        assertThat(options.path("natEnabled").asBoolean()).isFalse();
        assertThat(options.path("urAccepted").asInt()).isEqualTo(-1);
        assertThat(options.path("crashReportingEnabled").asBoolean()).isFalse();
    }
}
