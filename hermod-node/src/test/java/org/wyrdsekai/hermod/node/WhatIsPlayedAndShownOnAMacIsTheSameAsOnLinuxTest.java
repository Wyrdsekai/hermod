package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What plays and shows on a Mac ({@code carry-mac.sh}) takes exactly the kinds that the one of Linux takes, opens nothing but its
 * input, and answers in the same words: played to its end, ended by a key there, or nothing where the loan was ended. A
 * screen that sleeps is woken and sleeps again, but not where somebody at the Mac ended it; and over a locked one nothing is shown.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatIsPlayedAndShownOnAMacIsTheSameAsOnLinuxTest {

    @TempDir Path dir;
    private Path ran;

    @BeforeEach
    void aPlayerAndTheProgramsOfAMac() throws Exception {
        ran = dir.resolve("ran");
        stand("mpv", "echo \"mpv $*\" >> \"$DIR/ran\"\ncat > \"$DIR/read\"\necho 'Video  --vid=1  (h264)'\nprintf '%s\\n' \"$(cat \"$DIR/says\")\"\necho 'named /Users/kid' >&2\nexit \"$(cat \"$DIR/ends\")\"\n");
        stand("osascript", "[ -e \"$DIR/asleep\" ] && echo 1 || echo 0\n");
        stand("caffeinate", "echo \"caffeinate $*\" >> \"$DIR/ran\"\nrm -f \"$DIR/asleep\"\n");
        stand("pmset", "echo \"pmset $*\" >> \"$DIR/ran\"\n");
        stand("ioreg", "echo '      \"IOConsoleLocked\" = No'\necho \"      \\\"IOConsoleUsers\\\" = ($(cat \"$DIR/sessions\"))\"\n");
        ends(0, "Exiting... (End of file)");
        Files.writeString(dir.resolve("sessions"), one(true, false));
    }

    private void stand(String name, String body) throws IOException { MacRig.stand(dir.resolve(name), body); }

    private void ends(int with, String says) throws IOException {
        Files.writeString(dir.resolve("ends"), "" + with);
        Files.writeString(dir.resolve("says"), says);
    }

    /** One session as ioreg shows it: whether it is in front, and whether it is locked. */
    private static String one(boolean front, boolean locked) {
        return "{\"kCGSSessionOnConsoleKey\"=" + (front ? "Yes" : "No") + ",\"kCGSessionLoginDoneKey\"=Yes" + (locked ? ",\"CGSSessionScreenIsLocked\"=Yes" : "") + ",\"kCGSSessionUserIDKey\"=501}";
    }

    private record Said(String out, int code) {}

    private Said carry(String does) throws Exception {
        var b = new ProcessBuilder("/bin/sh", Path.of("src/main/dist/carry-mac.sh").toAbsolutePath().toString(), does, dir.resolve("mpv").toString(), dir.toString());
        b.environment().put("DIR", dir.toString());
        var p = b.start();
        try (var in = p.getOutputStream()) { in.write("a film".getBytes()); } catch (IOException ended) { /* it did not want it */ }
        var out = Ends.said(p, 30);
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
        return new Said(out, p.exitValue());
    }

    private List<String> ran() throws IOException {
        var all = Files.exists(ran) ? Files.readAllLines(ran) : List.<String>of();
        Files.deleteIfExists(ran);
        return all;
    }

    @Test
    void the_player_takes_only_what_the_one_of_linux_takes() throws Exception {
        assertThat(carry("show")).isEqualTo(new Said("ok\n", 0));
        assertThat(dir.resolve("read")).hasContent("a film");
        var words = List.of(ran().get(0).split(" "));
        var linux = Files.readString(Path.of("src/main/dist/carry.sh"));
        // Whatever holds the player of Linux to its few kinds, and keeps it from opening anything else, the one of a Mac is told as well.
        var held = Pattern.compile("--(?:no-config|no-input-default-bindings|no-input-terminal|ytdl|load-scripts|autoload-files|sid|demuxer-lavf-format|demuxer|vd|ad)\\b(?:=[^ \\\\]+)?").matcher(linux.substring(linux.indexOf("\"$mpv\" --no-config"), linux.indexOf("here=yes' HUP") + 900));
        int n = 0;
        while (held.find()) { assertThat(words).contains(held.group()); n++; }
        assertThat(n).as("the words of the player in carry.sh are found").isEqualTo(11);
        assertThat(words).contains("--input-media-keys=no", "--fs", "--input-conf=" + dir.resolve("show-keys.conf")).endsWith("-");
        assertThat(carry("play")).isEqualTo(new Said("ok\n", 0));
        assertThat(ran().get(0)).contains("--no-config", "--no-video", "--demuxer=rawaudio", "--demuxer-rawaudio-format=s16le", "--demuxer-rawaudio-rate=48000", "--demuxer-rawaudio-channels=2", "--ytdl=no", "--load-scripts=no");
    }

    @Test
    void a_key_or_the_menu_of_the_mac_the_end_of_the_loan_and_a_fault_are_told_apart() throws Exception {
        var somebody = new Said("hermod: somebody at that machine ended it\n", 0);
        ends(9, "Exiting... (Quit)");
        assertThat(carry("show")).isEqualTo(somebody);
        assertThat(carry("play")).isEqualTo(somebody);
        ends(0, "Exiting... (Quit)");
        assertThat(carry("show")).as("quit from the menu ends with 0, as a film does").isEqualTo(somebody);
        for (int signal : List.of(4, 137, 143)) {
            ends(signal, "Exiting... (Quit)");
            assertThat(carry("show")).as("" + signal).isEqualTo(new Said("", 0));
            assertThat(carry("play")).as("" + signal).isEqualTo(new Said("", 0));
        }
        ends(2, "Failed to recognize file format.\nExiting... (Errors when loading file)");
        for (var does : List.of("show", "play")) assertThat(carry(does)).as("and nothing of what the player said").isEqualTo(new Said("hermod: it could not be played or shown there\n", 1));
        // A film that says of itself that it was quit, before the player says how it ended.
        ends(0, "Exiting... (Quit)\nExiting... (End of file)");
        assertThat(carry("show")).isEqualTo(new Said("ok\n", 0));
        var linux = Files.readString(Path.of("src/main/dist/carry.sh"));
        assertThat(linux).contains("hermod: somebody at that machine ended it").contains("hermod: it could not be played or shown there");
    }

    @Test
    void a_screen_that_sleeps_is_woken_and_sleeps_again_unless_somebody_there_ended_it() throws Exception {
        assertThat(carry("show").out()).isEqualTo("ok\n");
        assertThat(ran()).as("one that is awake is left alone").hasSize(1);
        Files.writeString(dir.resolve("asleep"), "");
        assertThat(carry("show").out()).isEqualTo("ok\n");
        var all = ran();
        assertThat(all).hasSize(3);
        assertThat(all.get(0)).isEqualTo("caffeinate -u -t 5");
        assertThat(all.get(1)).startsWith("mpv ");
        assertThat(all.get(2)).isEqualTo("pmset displaysleepnow");
        for (int by : List.of(9, 4)) {
            Files.writeString(dir.resolve("asleep"), "");
            ends(by, "Exiting... (Quit)");
            carry("show");
            assertThat(ran()).as("" + by).noneMatch(l -> l.startsWith("pmset"));
        }
        ends(0, "Exiting... (End of file)");
        Files.writeString(dir.resolve("asleep"), "");
        carry("play");
        assertThat(ran()).as("sound wakes nothing").hasSize(1);
    }

    /** Measured on a real Mac that asks for no password after sleep: "locked" while its display sleeps, and until a fifth of a second after it is awake. */
    @Test
    void a_screen_that_only_slept_is_not_called_locked_because_the_system_says_so_for_a_moment() throws Exception {
        Files.writeString(dir.resolve("sessions"), one(true, true));
        Files.writeString(dir.resolve("open"), one(true, false));
        stand("ioreg", "n=$(($(cat \"$DIR/n\" 2>/dev/null || echo 0) + 1)); echo $n > \"$DIR/n\"\n[ $n -le 3 ] || cp \"$DIR/open\" \"$DIR/sessions\"\necho \"\\\"IOConsoleUsers\\\" = ($(cat \"$DIR/sessions\"))\"\n");
        Files.writeString(dir.resolve("asleep"), "");
        assertThat(carry("show")).isEqualTo(new Said("ok\n", 0));
        assertThat(ran()).hasSize(3).last().isEqualTo("pmset displaysleepnow");
        assertThat(dir.resolve("read")).as("nothing of the film was lost meanwhile").hasContent("a film");
    }

    @Test
    void over_a_locked_screen_nothing_is_shown_and_that_is_said() throws Exception {
        Files.writeString(dir.resolve("sessions"), one(true, true));
        Files.writeString(dir.resolve("asleep"), "");
        assertThat(carry("show")).isEqualTo(new Said("hermod: the screen of that machine is locked, and nothing can be shown on it until somebody there unlocks it\n", 1));
        assertThat(ran()).as("and it sleeps again").containsExactly("caffeinate -u -t 5", "pmset displaysleepnow");
        assertThat(carry("play").out()).as("sound is heard all the same").isEqualTo("ok\n");
        for (var other : List.of("", "{\"kCGSSessionUserIDKey\"=501}")) {
            Files.writeString(dir.resolve("sessions"), other);
            assertThat(carry("show").code()).as("where the system does not say that it is open, it is not said that a film was shown").isEqualTo(1);
        }
        // Somebody else's session behind this one is theirs to lock.
        for (var both : List.of(one(false, true) + "," + one(true, false), one(true, false) + "," + one(false, true))) {
            Files.writeString(dir.resolve("sessions"), both);
            assertThat(carry("show").out()).as(both).isEqualTo("ok\n");
        }
    }

    /** With HERMOD_TEST_MPV, on a Mac alone, whose player knows the words for a Mac. Nothing is seen and nothing is heard (--vo=null --ao=null). */
    @Test
    void the_real_player_of_a_mac_shows_a_film_to_its_end_and_refuses_another_kind_and_says_that_somebody_quit() throws Exception {
        var mpv = System.getenv("HERMOD_TEST_MPV");
        org.junit.jupiter.api.Assumptions.assumeTrue(OnAMac.here() && mpv != null && Files.isExecutable(Path.of(mpv)), "HERMOD_TEST_MPV is not set, or this is no Mac");
        var talk = Files.createTempDirectory(Path.of(System.getenv().getOrDefault("HERMOD_TEST_PLACE", "/tmp")), "hm").resolve("s"); // short: it is a socket
        stand("mpv", "exec '" + mpv + "' --vo=null --ao=null --input-ipc-server='" + talk + "' \"$@\"\n");
        var ts = made("mpegts", "film.ts", 2);
        assertThat(given("show", ts)).isEqualTo(new Said("ok\n", 0));
        assertThat(given("show", made("matroska", "film.mkv", 1))).as("another container").isEqualTo(new Said("hermod: it could not be played or shown there\n", 1));
        assertThat(given("show", Files.writeString(dir.resolve("list.m3u"), "#EXTM3U\n" + ts + "\n"))).as("a list of other files").isEqualTo(new Said("hermod: it could not be played or shown there\n", 1));
        assertThat(given("play", Files.write(dir.resolve("raw"), new byte[96_000]))).isEqualTo(new Said("ok\n", 0));
        // As the menu of the Mac quits it: with 'quit' and no number.
        var quits = Thread.ofVirtual().start(() -> {
            for (int i = 0; i < 100; i++) try (var c = java.nio.channels.SocketChannel.open(java.net.UnixDomainSocketAddress.of(talk))) {
                Thread.sleep(700);
                c.write(java.nio.ByteBuffer.wrap("{\"command\":[\"quit\"]}\n".getBytes()));
                Thread.sleep(200);
                return;
            } catch (Exception notYet) { try { Thread.sleep(50); } catch (InterruptedException e) { return; } }
        });
        Files.deleteIfExists(talk);
        assertThat(given("show", made("mpegts", "long.ts", 20))).isEqualTo(new Said("hermod: somebody at that machine ended it\n", 0));
        quits.join();
        Files.deleteIfExists(talk);
        Files.delete(talk.getParent());
    }

    private Path made(String kind, String name, int seconds) throws Exception {
        var at = dir.resolve(name);
        var p = new ProcessBuilder("ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc=size=160x120:rate=25:duration=" + seconds, "-f", "lavfi", "-i", "sine=440:duration=" + seconds, "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-f", kind, at.toString())
            .redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null"))).redirectErrorStream(true).start();
        var said = Ends.said(p, 30);
        assertThat(p.waitFor()).as(said).isZero();
        return at;
    }

    private Said given(String does, Path film) throws Exception {
        var b = new ProcessBuilder("/bin/sh", Path.of("src/main/dist/carry-mac.sh").toAbsolutePath().toString(), does, dir.resolve("mpv").toString(), dir.toString()).redirectInput(film.toFile());
        b.environment().put("DIR", dir.toString());
        Files.writeString(dir.resolve("show-keys.conf"), Files.readString(Path.of("src/main/dist/show-keys.conf")));
        var p = b.start();
        var out = Ends.said(p, 40);
        assertThat(p.waitFor(40, TimeUnit.SECONDS)).isTrue();
        return new Said(out, p.exitValue());
    }
}
