package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a stream from another machine is for, {@code carry.sh}: a document goes to one queue of the printers under a title
 * that says nothing, sound to one player and a picture to another, each started with fixed words. Nothing of what
 * arrives is a word of a command, a document that is too large is not printed, and none is kept. Every program is a
 * stand-in, and the script runs in a space of its own ({@code unshare -r}), where it takes them.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatArrivesIsPrintedPlayedOrShownAndIsNeverAWordOfACommandTest {

    private static final Path SCRIPT = Path.of("src/main/dist/carry.sh").toAbsolutePath();
    private static final Path KEYS = Path.of("src/main/dist/show-keys.conf").toAbsolutePath();
    private static final byte[] NASTY = "$(reboot) `reboot` ; reboot\n-d other -t secret\n".getBytes(StandardCharsets.UTF_8);

    @TempDir Path dir;
    private Path folder, ran;
    private String most = "1000", least = "1", lpTime = "60";
    /** What the screen of the machine is said to be, by a stand-in of xset; null where the session has none. */
    private String screen;

    @BeforeEach
    void standIns() throws Exception {
        DevicesRig.assumeItCanRun();
        folder = Files.createDirectories(dir.resolve("loan"));
        ran = dir.resolve("ran");
        // Each writes down its words, one a line, and what it was given: lp the file that it was named, the players their input.
        stand("lp", "for a; do echo \"$a\"; last=$a; done > '" + ran + "'\ncp \"$last\" '" + dir.resolve("got") + "'\nstat -c %a \"$last\" > '" + dir.resolve("mode") + "'\necho 'request id is queue_1-7 (1 file(s))'\necho 'lp: about tank' >&2\n"
            + "n=0; while [ -e '" + dir.resolve("slow") + "' ] && [ $n -lt 400 ]; do sleep 0.05; n=$((n + 1)); done\n[ ! -e '" + dir.resolve("refuses") + "' ]\n");
        for (var p : List.of("pw-cat", "mpv")) stand(p, "{ echo " + p + "; for a; do echo \"$a\"; done; } > '" + ran + "'\ncat > '" + dir.resolve("got") + "'\necho 'playing on tank'\necho 'its error' >&2\n");
    }

    private void stand(String name, String body) throws IOException {
        Files.writeString(dir.resolve(name), "#!/bin/sh\n" + body);
        Files.setPosixFilePermissions(dir.resolve(name), PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private Process start(String... words) throws IOException {
        var all = new ArrayList<>(List.of("setsid", "unshare", "-r", "/bin/sh", SCRIPT.toString()));
        all.addAll(List.of(words));
        var b = new ProcessBuilder(all).directory(dir.toFile()).redirectErrorStream(true);
        b.environment().put("HERMOD_LP", dir.resolve("lp").toString());
        b.environment().put("HERMOD_PWCAT", dir.resolve("pw-cat").toString());
        b.environment().put("HERMOD_MPV", dir.resolve("mpv").toString());
        b.environment().put("HERMOD_MOST", most);
        b.environment().put("HERMOD_LEAST", least);
        b.environment().put("HERMOD_LP_TIME", lpTime);
        b.environment().put("HERMOD_KEYS", KEYS.toString());
        // A screen is asked after only where a test says that there is one.
        b.environment().put("HERMOD_XSET", dir.resolve("xset").toString());
        if (screen == null) b.environment().remove("DISPLAY"); else b.environment().put("DISPLAY", ":9");
        return b.start();
    }

    private String sent(byte[] what, String... words) throws Exception {
        var p = start(words);
        Ends.fed(p, what);
        var said = Ends.said(p, 30);
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
        return said;
    }

    /** A document as it is sent: how much it is, and then all of it. */
    private static byte[] doc(byte[] what) { return doc(Integer.toString(what.length), what); }

    private static byte[] doc(String size, byte[] what) {
        var o = new java.io.ByteArrayOutputStream();
        o.writeBytes((size + "\n").getBytes(StandardCharsets.US_ASCII));
        o.writeBytes(what);
        return o.toByteArray();
    }

    private void nothingIsKept() throws IOException {
        try (var left = Files.list(folder)) { assertThat(left.map(f -> f.getFileName().toString()).filter(n -> !n.equals("count"))).isEmpty(); }
    }

    @Test
    void a_document_goes_to_the_queue_under_a_title_that_says_nothing_and_is_not_kept() throws Exception {
        assertThat(sent(doc(NASTY), "print", "queue_1", folder.toString())).as("one word comes back, and nothing of what lp said").isEqualTo("ok\n");
        var words = Files.readAllLines(ran);
        assertThat(words.subList(0, 4)).containsExactly("-d", "queue_1", "-t", "hermod");
        assertThat(words).hasSize(5);
        assertThat(words.get(4)).startsWith(folder + "/document.");
        assertThat(dir.resolve("got")).as("byte for byte").hasBinaryContent(NASTY);
        assertThat(dir.resolve("mode")).as("nobody else reads it meanwhile").content().isEqualTo("600\n");
        nothingIsKept();
        assertThat(sent(doc("two".getBytes(StandardCharsets.UTF_8)), "print", "queue_1", folder.toString())).isEqualTo("ok\n");
        assertThat(folder.resolve("count")).as("a line for each document, that says nothing").content().isEqualTo("\n\n");
    }

    @Test
    void one_byte_more_than_a_printer_takes_and_nothing_is_printed() throws Exception {
        assertThat(sent(doc(new byte[1000]), "print", "queue_1", folder.toString())).isEqualTo("ok\n");
        Files.delete(ran);
        assertThat(sent(doc(new byte[1001]), "print", "queue_1", folder.toString())).isEqualTo("hermod: that is more than a printer here takes at once\n");
        assertThat(sent(doc(new byte[3_000_000]), "print", "queue_1", folder.toString())).isEqualTo("hermod: that is more than a printer here takes at once\n");
        assertThat(sent(new byte[0], "print", "queue_1", folder.toString())).isEqualTo("hermod: nothing came to be printed\n");
        assertThat(sent(doc(new byte[0]), "print", "queue_1", folder.toString())).isEqualTo("hermod: nothing came to be printed\n");
        assertThat(ran).doesNotExist();
        assertThat(folder.resolve("count")).content().isEqualTo("\n");
        nothingIsKept();
        assertThat(Files.readString(SCRIPT)).as("on a machine it is 100 MB, as the command that sends has it").contains("most=${HERMOD_MOST:-" + Sending.MOST + "}");
    }

    @Test
    void the_document_goes_also_when_the_printer_does_not_take_it_and_when_the_loan_is_ended_in_the_middle() throws Exception {
        Files.writeString(dir.resolve("refuses"), "");
        assertThat(sent(doc(NASTY), "print", "queue_1", folder.toString())).isEqualTo("hermod: the printer there did not take it\n");
        nothingIsKept();
        assertThat(folder.resolve("count")).doesNotExist();
        Files.delete(ran);

        // Ended while it still arrives: as Pipes.stop ends it, all of the group at once.
        var p = start("print", "queue_1", folder.toString());
        p.getOutputStream().write(doc("500", NASTY));
        p.getOutputStream().flush();
        assertThat(DevicesRig.soon(() -> { try (var all = Files.list(folder)) { return all.findAny().isPresent(); } })).isTrue();
        Pipes.stop(p);
        assertThat(DevicesRig.soon(() -> { try (var all = Files.list(folder)) { return all.findAny().isEmpty(); } })).as("nothing of it is left").isTrue();
        assertThat(ran).as("and half a document is not printed").doesNotExist();
    }

    @Test
    void a_queue_that_is_no_name_is_refused_and_nothing_is_printed() throws Exception {
        for (var no : List.of("", "a b", "a;reboot", "$(reboot)", "../x", "a.b", "a/b", "x".repeat(65), "a\nb", "*")) {
            assertThat(sent(NASTY, "print", no, folder.toString())).as("'%s'", no).isEqualTo("hermod: that is not the name of a queue\n");
        }
        for (var no : List.of("loan", folder + " x", folder + ";x")) assertThat(sent(NASTY, "print", "queue_1", no)).as(no).isEqualTo("hermod: it cannot be printed there now\n");
        for (var no : List.of(List.of("print"), List.of("print", "a", "/b", "c"), List.of("play", "x"), List.of("show", "x"), List.of("sh"), List.of(""))) assertThat(sent(NASTY, no.toArray(String[]::new))).as(no.toString()).startsWith("hermod: ");
        assertThat(ran).doesNotExist();
        nothingIsKept();
    }

    @Test
    void sound_and_pictures_go_to_a_player_with_fixed_words_and_only_that_it_came_to_its_end_is_written_back() throws Exception {
        assertThat(sent(NASTY, "play")).isEqualTo("ok\n");
        assertThat(Files.readAllLines(ran)).containsExactly("pw-cat", "--playback", "--raw", "--format", "s16", "--rate", "48000", "--channels", "2", "-");
        assertThat(dir.resolve("got")).hasBinaryContent(NASTY);
        assertThat(sent(NASTY, "show")).isEqualTo("ok\n");
        assertThat(Files.readAllLines(ran)).containsExactly("mpv", "--no-config", "--no-terminal", "--fs", "--no-osc", "--no-input-default-bindings", "--input-conf=" + KEYS, "--no-input-terminal",
            "--ytdl=no", "--load-scripts=no", "--autoload-files=no", "--sid=no", "--demuxer=lavf", "--demuxer-lavf-format=mpegts", "--vd=h264,-", "--ad=aac,mp3,opus,-", "--profile=low-latency", "-");
        assertThat(dir.resolve("got")).hasBinaryContent(NASTY);
    }

    @Test
    void on_a_machine_as_it_is_no_word_of_the_environment_puts_another_program_in_the_place_of_one() throws Exception {
        // Only the beginning of it, which finds the programs, and never the rest: here it would print, play and show in earnest.
        var script = Files.readString(SCRIPT);
        var head = script.substring(0, script.indexOf("no() {"));
        assertThat(head).contains("mpv=");
        var p = new ProcessBuilder("/bin/sh", "-c", head + "echo $lp $pwcat $mpv $most $least $lp_time $keys $xset").redirectErrorStream(true);
        for (var v : List.of("HERMOD_LP", "HERMOD_PWCAT", "HERMOD_MPV", "HERMOD_MOST", "HERMOD_LEAST", "HERMOD_LP_TIME", "HERMOD_KEYS", "HERMOD_XSET")) p.environment().put(v, "/tmp/other");
        var run = p.start();
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.readString(Path.of("/proc/self/uid_map")).strip().split("\\s+")[2].equals("4294967295"), "the tests do not run in a space of their own themselves");
        assertThat(Ends.said(run, 30)).isEqualTo("/usr/bin/lp /usr/bin/pw-cat /usr/bin/mpv 100000000 1000000 120 /opt/hermod/show-keys.conf /usr/bin/xset\n");
    }

    @Test
    void a_document_is_printed_only_when_exactly_as_much_came_as_was_said() throws Exception {
        var ten = "0123456789".getBytes(StandardCharsets.UTF_8);
        for (var size : List.of("11", "500")) assertThat(sent(doc(size, ten), "print", "queue_1", folder.toString())).as(size).isEqualTo("hermod: it did not come to its end\n");
        assertThat(sent("10".getBytes(StandardCharsets.UTF_8), "print", "queue_1", folder.toString())).as("nothing but the size, and not even that whole").isEqualTo("hermod: it did not come to its end\n");
        assertThat(sent(doc("9", ten), "print", "queue_1", folder.toString())).isEqualTo("hermod: more came than was said\n");
        for (var no : List.of("ten", "-5", "1e3", " 10", "10 ", "0x10", "$(reboot)", "1".repeat(21))) assertThat(sent(doc(no, ten), "print", "queue_1", folder.toString())).as(no).isEqualTo("hermod: what came did not say first how much it is\n");
        for (var much : List.of("1001", "9".repeat(20))) assertThat(sent(doc(much, ten), "print", "queue_1", folder.toString())).as(much).isEqualTo("hermod: that is more than a printer here takes at once\n");
        assertThat(ran).as("nothing of any of them was printed").doesNotExist();
        assertThat(folder.resolve("count")).doesNotExist();
        nothingIsKept();
        assertThat(sent(doc("0010", ten), "print", "queue_1", folder.toString())).isEqualTo("ok\n");
        assertThat(dir.resolve("got")).hasBinaryContent(ten);
    }

    @Test
    void nothing_is_taken_while_too_little_room_is_left_where_the_service_keeps_its_own() throws Exception {
        least = "999999999999";
        assertThat(sent(doc(NASTY), "print", "queue_1", folder.toString())).isEqualTo("hermod: there is too little room on that machine to hold a document now\n");
        assertThat(ran).doesNotExist();
        nothingIsKept();
        assertThat(Files.readString(SCRIPT)).as("a gigabyte, and ten minutes for a document to come").contains("least=${HERMOD_LEAST:-1000000}").contains("timeout --foreground -k 5 600 head -c \"$size\"");
    }

    @Test
    void a_printer_that_does_not_answer_is_given_up_and_what_hands_it_over_ends_with_the_loan() throws Exception {
        Files.writeString(dir.resolve("slow"), "");
        lpTime = "1";
        assertThat(sent(doc(NASTY), "print", "queue_1", folder.toString())).isEqualTo("hermod: the printer there did not take it\n");
        nothingIsKept();
        lpTime = "60";
        stand("lp", "echo $$ > '" + dir.resolve("pid") + "'\nexec sleep 31\n");
        var p = start("print", "queue_1", folder.toString());
        p.getOutputStream().write(doc(NASTY));
        p.getOutputStream().close();
        assertThat(DevicesRig.soon(() -> Files.exists(dir.resolve("pid")) && !Files.readString(dir.resolve("pid")).isBlank())).isTrue();
        long lp = ProcessHandle.current().descendants().filter(h -> h.info().commandLine().orElse("").contains("sleep 31")).mapToLong(ProcessHandle::pid).findFirst().orElseThrow();
        Pipes.stop(p);
        assertThat(DevicesRig.soon(() -> ProcessHandle.of(lp).filter(ProcessHandle::isAlive).isEmpty())).as("it is not left to print what was taken back").isTrue();
        assertThat(DevicesRig.soon(() -> { try (var all = Files.list(folder)) { return all.findAny().isEmpty(); } })).isTrue();
    }

    @Test
    void when_a_player_fails_that_is_said_in_the_log_of_its_machine_and_not_whose_it_was() throws Exception {
        for (var p : List.of("pw-cat", "mpv")) stand(p, "echo 'cannot reach tank' >&2\nexit 3\n");
        for (var what : List.of("play", "show")) {
            var b = start(what);
            b.getOutputStream().close();
            // Both of its outputs are read here: the first line goes into the log of its machine, the second to whoever sent it.
            assertThat(Ends.said(b, 30)).isEqualTo("hermod: what plays or shows here ended with an error\nhermod: it could not be played or shown there\n");
        }
        assertThat(Files.readString(SCRIPT)).contains("ended with an error\" >&2; ended_early \"hermod: it could not be played or shown there\"; exit 1");
    }

    @Test
    void whoever_is_at_the_machine_ends_a_picture_with_a_key_or_by_closing_its_window() throws Exception {
        assertThat(Files.readAllLines(KEYS).stream().filter(l -> !l.startsWith("#"))).containsExactly("CLOSE_WIN quit 9", "ESC quit 9", "q quit 9");
        assertThat(Install.PARTS).contains("show-keys.conf");
    }

    // ── a screen that sleeps ──

    /** A stand-in of xset: it writes down what it was asked, and says of the screen what the test says. */
    private Path aScreenThatIs(String state) throws IOException {
        screen = state;
        var asked = dir.resolve("asked");
        Files.deleteIfExists(asked);
        stand("xset", "echo \"$*\" >> '" + asked + "'\n[ \"$1\" != q ] || printf 'DPMS (Display Power Management Signaling):\\n  Standby: 1200    Suspend: 0    Off: 3600\\n  DPMS is Enabled\\n  Monitor is " + state + "\\n'\n");
        // The player says in the same list when it began and ended, so that the order can be read.
        stand("mpv", "echo 'the picture begins' >> '" + asked + "'\ncat > /dev/null\necho 'the picture is over' >> '" + asked + "'\n[ ! -e '" + dir.resolve("ends") + "' ] || exit \"$(cat '" + dir.resolve("ends") + "')\"\n");
        return asked;
    }

    @Test
    void a_screen_that_sleeps_is_woken_before_the_picture_and_sleeps_again_as_it_did_when_the_picture_is_over() throws Exception {
        var asked = aScreenThatIs("Off");
        assertThat(sent(NASTY, "show")).isEqualTo("ok\n");
        assertThat(Files.readAllLines(asked)).containsExactly("q", "dpms force on", "the picture begins", "the picture is over", "dpms force off");
        for (var how : List.of("Standby", "Suspend")) {
            asked = aScreenThatIs("in " + how);
            assertThat(sent(NASTY, "show")).isEqualTo("ok\n");
            assertThat(Files.readAllLines(asked)).as(how).containsExactly("q", "dpms force on", "the picture begins", "the picture is over", "dpms force " + how.toLowerCase());
        }
    }

    @Test
    void a_screen_that_is_lit_is_left_alone_and_where_the_session_has_none_nothing_is_asked_of_one() throws Exception {
        var asked = aScreenThatIs("On");
        assertThat(sent(NASTY, "show")).isEqualTo("ok\n");
        assertThat(Files.readAllLines(asked)).containsExactly("q", "the picture begins", "the picture is over");
        asked = aScreenThatIs("Off");
        screen = null;
        assertThat(sent(NASTY, "show")).isEqualTo("ok\n");
        assertThat(Files.readAllLines(asked)).containsExactly("the picture begins", "the picture is over");
        asked = aScreenThatIs("Off");
        assertThat(sent(NASTY, "play")).as("sound wakes no screen").isEqualTo("ok\n");
        assertThat(asked).doesNotExist();
    }

    @Test
    void a_picture_that_somebody_at_the_machine_ended_leaves_the_screen_lit_for_them() throws Exception {
        var asked = aScreenThatIs("Off");
        Files.writeString(dir.resolve("ends"), "9"); // a key of show-keys.conf
        assertThat(sent(NASTY, "show")).as("no error of the player, and whoever sent it is told who ended it").isEqualTo("hermod: somebody at that machine ended it\n");
        assertThat(Files.readAllLines(asked)).containsExactly("q", "dpms force on", "the picture begins", "the picture is over");
        // The loan is ended, as 'hermod mine' ends it: everything of it is told to end, and the player with it.
        asked = aScreenThatIs("Off");
        stand("mpv", "echo 'the picture begins' >> '" + asked + "'\nexec sleep 31\n");
        var p = start("show");
        var list = asked;
        assertThat(DevicesRig.soon(() -> Files.exists(list) && Files.readString(list).contains("the picture begins"))).isTrue();
        Pipes.stop(p);
        assertThat(Ends.said(p, 30)).as("ended with the loan, it says nothing: that is how whoever sent it knows").isEmpty();
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
        assertThat(Files.readAllLines(asked)).containsExactly("q", "dpms force on", "the picture begins");
    }

    @Test
    void a_screen_that_was_woken_for_a_picture_that_the_player_did_not_take_sleeps_again() throws Exception {
        var asked = aScreenThatIs("Off");
        Files.writeString(dir.resolve("ends"), "2");
        var p = start("show");
        p.getOutputStream().close();
        assertThat(Ends.said(p, 30)).isEqualTo("hermod: what plays or shows here ended with an error\nhermod: it could not be played or shown there\n");
        assertThat(Files.readAllLines(asked)).containsExactly("q", "dpms force on", "the picture begins", "the picture is over", "dpms force off");
    }

    // ── with a real mpv, which shows and plays nothing: its outputs are null ──

    private static void made(Path into, String... codecs) throws Exception {
        var words = new ArrayList<>(List.of("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc=duration=0.5:size=128x96:rate=10", "-f", "lavfi", "-i", "sine=duration=0.5"));
        words.addAll(List.of(codecs));
        words.addAll(List.of("-f", "mpegts", into.toString()));
        var p = new ProcessBuilder(words).redirectErrorStream(true).redirectInput(new java.io.File("/dev/null")).start();
        var said = Ends.said(p, 30);
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
        assertThat(p.exitValue()).as(said).isZero();
    }

    /** What a real mpv did with a stream, started by the script with the script's own words: what its log says. */
    private String shown(Path stream) throws Exception {
        var log = dir.resolve(stream.getFileName() + ".log");
        stand("mpv", "unset DISPLAY WAYLAND_DISPLAY\nexec '" + System.getenv("HERMOD_TEST_MPV") + "' --vo=null --ao=null --log-file='" + log + "' \"$@\"\n");
        sent(Files.readAllBytes(stream), "show");
        // All of its log: under load it was once read while the player's last lines were still on their way into it.
        assertThat(DevicesRig.soon(() -> Files.exists(log) && Files.readString(log).contains("Exiting..."))).as("the player wrote that it ended").isTrue();
        return Files.readString(log);
    }

    @Test
    void a_real_player_takes_one_kind_of_picture_and_three_of_sound_and_refuses_every_other() throws Exception {
        var mpv = System.getenv("HERMOD_TEST_MPV");
        org.junit.jupiter.api.Assumptions.assumeTrue(mpv != null && Files.isExecutable(Path.of(mpv)), "HERMOD_TEST_MPV is not set");
        var h264 = List.of("-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p");
        for (var sound : List.of("aac", "libmp3lame", "libopus")) {
            var words = new ArrayList<>(h264);
            words.addAll(List.of("-c:a", sound));
            if (sound.equals("libopus")) words.addAll(List.of("-ar", "48000"));
            var f = dir.resolve(sound + ".ts");
            made(f, words.toArray(String[]::new));
            assertThat(shown(f)).as(sound).contains("Selected decoder: h264").containsPattern("\\[ad] Selected decoder: (aac|mp3|mp3float|opus|libopus)").contains("VO: [null]").contains("AO: [null]");
        }
        made(dir.resolve("mpeg2.ts"), "-c:v", "mpeg2video", "-c:a", "ac3");
        assertThat(shown(dir.resolve("mpeg2.ts"))).contains("Failed to initialize a decoder for codec 'mpeg2video'").contains("Failed to initialize a decoder for codec 'ac3'").doesNotContain("Selected decoder").doesNotContain("VO: [null]").doesNotContain("AO: [null]");
        made(dir.resolve("hevc.ts"), "-c:v", "libx265", "-x265-params", "log-level=none", "-c:a", "aac");
        assertThat(shown(dir.resolve("hevc.ts"))).contains("Failed to initialize a decoder for codec 'hevc'").doesNotContain("[vd] Selected decoder").doesNotContain("VO: [null]");
        var half = new ArrayList<>(h264);
        half.addAll(List.of("-c:a", "ac3"));
        made(dir.resolve("ac3.ts"), half.toArray(String[]::new));
        assertThat(shown(dir.resolve("ac3.ts"))).contains("Selected decoder: h264").contains("Failed to initialize a decoder for codec 'ac3'").doesNotContain("[ad] Selected decoder");
        made(dir.resolve("matroska.ts"), h264.toArray(String[]::new));
        Files.write(dir.resolve("no.ts"), "ffconcat version 1.0\nfile matroska.ts\n".getBytes(StandardCharsets.UTF_8));
        assertThat(shown(dir.resolve("no.ts"))).as("nor any other container").doesNotContain("Selected decoder");
    }
}
