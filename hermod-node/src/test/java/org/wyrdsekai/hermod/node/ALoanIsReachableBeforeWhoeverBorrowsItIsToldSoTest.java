package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Found on a real Mac on 2026-12-24: a picture that was sent some seconds after a sound failed eight times out of nine, and what
 * was to show it was gone after half a second. The machine that lends had started its end of the protected way and answered at
 * once; on that Mac it takes eighty milliseconds until that end takes a connection. Whoever borrowed was there before, found
 * nobody, and gave the loan back. So the answer waits until that end listens. Tried with the whole way: the door, both ends by real
 * socats, and the command that sends; the lending end is made to begin late.
 */
@Timeout(value = 120, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ALoanIsReachableBeforeWhoeverBorrowsItIsToldSoTest {

    private static final Path SOCAT = Path.of(System.getenv().getOrDefault("HERMOD_TEST_SOCAT", "/usr/bin/socat"));

    @TempDir Path dir;
    private LendingDesk d;
    private Path short_;
    private final List<Process> seats = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<String> asked = new java.util.concurrent.CopyOnWriteArrayList<>();

    @BeforeEach
    void aDeskThatLendsItsSoundAndItsScreenByRealWays() throws Exception {
        Assumptions.assumeTrue(Files.isExecutable(SOCAT), "a socat");
        short_ = Files.createTempDirectory(Path.of(System.getenv().getOrDefault("HERMOD_TEST_PLACE", "/tmp")), "hm");
        var system = System.getProperty("os.name");
        System.setProperty("os.name", "Linux"); // a desk lends a USB device from its first moment, and a Mac does not; from here on it is what it is
        try { d = new LendingDesk(short_.resolve("d")); } finally { System.setProperty("os.name", system); }
        var tools = Files.createDirectories(dir.resolve("tools"));
        MacRig.stand(tools.resolve("socat"), "case \"$*\" in *OPENSSL-LISTEN*) sleep \"$(cat '" + dir.resolve("late") + "')\" || exit 1 ;; esac\nexec '" + SOCAT + "' \"$@\"\n");
        late("0");
        d.desk.program.pipes = new Pipes(tools.resolve("socat"), Pipes.REAL);
        d.desk.program.letIn = new LetIn(Path.of("/bin/sh"), c -> true);
        MacRig.stand(tools.resolve("ffmpeg"), "head -c 300000 /dev/zero\n");
        MacRig.stand(tools.resolve("ffprobe"), "echo video\n");
        var carry = Files.writeString(dir.resolve("carry.sh"), "wc -c > '" + dir.resolve("got") + "'\necho ok\n");
        var gives = Files.writeString(dir.resolve("gives.sh"), "echo on >> '" + dir.resolve("came") + "'\nhead -c 300000 /dev/zero\n"); // in the place of a camera
        var seat = new Pipes(SOCAT, Pipes.REAL);
        d.desk.program.devicesHelper = line -> {
            asked.add(line);
            if (!line.startsWith("seat-lend") && !line.startsWith("sense-lend")) return "ok";
            var in = Files.createTempDirectory(short_, "s").resolve("in");
            var p = seat.listen(in, 1, List.of("/bin/sh", (line.startsWith("seat") ? carry : gives).toString()), dir.resolve("log"));
            seats.add(p);
            assertThat(LetIn.listens(in, p)).isTrue();
            return in.toString();
        };
        // An address of this machine by which another one could reach it: it plays both.
        var at = java.net.NetworkInterface.networkInterfaces().flatMap(java.net.NetworkInterface::inetAddresses).map(java.net.InetAddress::getHostAddress).filter(Pipes::isReachable).findFirst();
        Assumptions.assumeTrue(at.isPresent(), "an address that is not this machine's alone");
        for (var one : List.of(List.of("sound", "speakers", free()), List.of("tv", "screen", free()))) d.desk.says("root", "share-device", "name", one.get(0), "sort", one.get(1), "at", at.get(), "port", one.get(2));
        d.pass(java.time.Duration.ofSeconds(40));
        for (var who : List.of("Kim", "Lee")) for (var what : List.of("desk/sound", "desk/tv")) d.allow(who, what);
    }

    private final List<Integer> taken = new ArrayList<>();

    /** A port of those for devices that nobody here has: another test may be at work on this machine. */
    private String free() {
        for (int p = Devices.LAST_PORT; p > Devices.FIRST_PORT; p--) if (!taken.contains(p)) try (var s = new java.net.ServerSocket(p)) { taken.add(p); return Integer.toString(p); } catch (IOException has) { /* the next one */ }
        throw new AssertionError("no port for a device is free here");
    }

    @AfterEach
    void stop() throws Exception {
        if (d != null) d.close();
        seats.forEach(Pipes::stop);
        if (short_ != null) try (var all = Files.walk(short_)) { for (var p : all.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p); }
    }

    private void late(String seconds) throws IOException { Files.writeString(dir.resolve("late"), seconds); }

    /** As 'hermod play' and 'hermod show' send, in the account of whoever types them; and what they are told. */
    private String sends(boolean picture) throws Exception { return sends("kid", "1111", picture); }

    private String sends(String user, String pin, boolean picture) throws Exception {
        var sends = new Sending((what, args) -> { var a = new ArrayList<String>(); args.forEach((k, v) -> { a.add(k); a.add(v); }); try { return d.desk.says(user, what, a.toArray(String[]::new)); } catch (IOException | RuntimeException e) { throw e; } catch (Exception e) { throw new IOException(e); } },
            q -> pin, s -> { }, Map.of("PATH", dir.resolve("tools") + ":/usr/bin:/bin", "XDG_RUNTIME_DIR", dir.toString(), "HOME", user));
        var file = Files.writeString(dir.resolve("a.ts"), "x").toString();
        try { if (picture) sends.show(file, Map.of()); else sends.play(file, Map.of()); return "played"; } catch (IOException | IllegalArgumentException no) { return no.getMessage(); }
    }

    @Test
    void what_is_sent_at_once_arrives_though_the_lending_end_begins_late() throws Exception {
        for (var how : List.of("0", "0.05", "0.6")) {
            late(how);
            var told = new ArrayList<String>();
            for (boolean picture : new boolean[]{false, true, true, false, true}) told.add(sends(picture));
            assertThat(told).as(how + " s late: a sound, a picture, and so on, one after the other").allMatch("played"::equals);
        }
    }

    @Test
    void where_the_lending_end_does_not_begin_that_is_said_and_nothing_is_lent() throws Exception {
        late("never"); // sleep knows no such time, and it ends
        assertThat(sends(true)).as("why is for whoever runs that machine, in its log").isEqualTo("this device cannot be lent now");
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThat(d.desk.program.devices().isFree("screen:tv")).isTrue();
        assertThat(asked).last().isEqualTo("seat-back tv");
        late("0");
        assertThat(sends(true)).isEqualTo("played");
    }

    /** Two people have one each. That is as it is meant: a machine lends its sound to one and its screen to another, and what ends for the one goes on for the other. */
    @Test
    void sound_and_screen_are_lent_to_two_people_at_once_and_end_each_by_itself() throws Exception {
        var tv = d.desk.says("lee", "use", "name", "tv", "pin", "3333");
        assertThat(tv.path("borrowed").asBoolean()).isTrue();
        asked.clear();
        for (int i = 0; i < 3; i++) {
            assertThat(sends(false)).as("Kim plays while Lee has the screen").isEqualTo("played");
            d.look();
            assertThat(d.desk.program.devices().lent().keySet()).as("and Lee has it still").containsExactly("screen:tv");
        }
        assertThat(sends("lee", "3333", true)).as("and it still shows").isEqualTo("played");
        assertThat(asked).doesNotContain("seat-back tv");
        assertThat(sends(true)).as("Kim is told that somebody has it").contains("in use");
    }

    /** What a camera sees and a microphone hears comes the other way, and by the same protected way: with the same wait, by which the device is not switched on. */
    @Test
    void a_camera_and_a_microphone_are_reached_at_once_too_and_the_wait_itself_switches_nothing_on() throws Exception {
        d.desk.change("sam", Trial.PASSPHRASE, "confirm", "person", "Kim");
        var at = d.desk.program.devices().settings().stream().filter(x -> x.name().equals("tv")).findFirst().orElseThrow().address();
        for (var one : List.of(List.of("eye", "camera", SenseDesk.CAMERA), List.of("ear", "microphone", SenseDesk.MICROPHONE))) d.desk.says("root", "share-device", "name", one.get(0), "sort", one.get(1), "which", one.get(2), "whose", "Kim", "at", at, "port", free());
        d.pass(java.time.Duration.ofSeconds(40));
        ((SenseCarrier) d.desk.program.carriers.get("camera")).mac = false; // the socket here is no helper's
        MacRig.stand(dir.resolve("tools/mpv"), "cat > '" + dir.resolve("seen") + "'\n");
        MacRig.stand(dir.resolve("tools/pw-cat"), "cat > '" + dir.resolve("seen") + "'\n");
        for (var how : List.of("0", "0.05", "0.6")) {
            late(how);
            for (var name : List.of("eye", "ear", "eye")) {
                Files.deleteIfExists(dir.resolve("seen"));
                Files.deleteIfExists(dir.resolve("came"));
                var sends = kims(new ArrayList<>());
                if (name.equals("eye")) sends.see(name, Map.of("on", "desk")); else sends.hear(name, Map.of("on", "desk"));
                assertThat(Files.size(dir.resolve("seen"))).as(name + ", " + how + " s late").isEqualTo(300_000);
                assertThat(Files.readAllLines(dir.resolve("came"))).as("it was on once, for whoever looked").hasSize(1);
            }
        }
    }

    @Test
    void what_a_person_sends_of_their_own_screen_and_sound_at_a_mac_arrives_too() throws Exception {
        MacRig.stand(dir.resolve("tools/app"), "");
        MacRig.stand(dir.resolve("tools/from-mac.sh"), "[ \"$1\" != send ] || head -c 300000 /dev/zero\n");
        for (var how : List.of("0", "0.05", "0.6")) {
            late(how);
            for (boolean screen : new boolean[]{true, false, true}) {
                var said = new ArrayList<String>();
                var sends = kims(said);
                sends.mac = true;
                sends.app = dir.resolve("tools/app");
                sends.fromMac = dir.resolve("tools/from-mac.sh");
                if (screen) sends.showThisScreen(Map.of()); else sends.playWhatPlaysHere(Map.of());
                assertThat(said).last().asString().as(how + " s late").endsWith("to its end");
                assertThat(Files.readString(dir.resolve("got")).strip()).isEqualTo("300000");
            }
        }
    }

    private Sending kims(List<String> said) {
        return new Sending((what, args) -> { var a = new ArrayList<String>(); args.forEach((k, v) -> { a.add(k); a.add(v); }); try { return d.desk.says("kid", what, a.toArray(String[]::new)); } catch (IOException | RuntimeException e) { throw e; } catch (Exception e) { throw new IOException(e); } },
            q -> "1111", said::add, Map.of("PATH", dir.resolve("tools") + ":/usr/bin:/bin", "XDG_RUNTIME_DIR", dir.toString(), "HOME", "kid"));
    }
}
