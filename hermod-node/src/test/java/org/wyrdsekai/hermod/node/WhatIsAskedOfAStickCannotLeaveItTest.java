package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What reads and writes a stick for whoever borrowed it ({@code lent.pl}), asked by somebody who says whatever they like: no
 * path leads out of the stick, by links, by {@code ..}, by a beginning elsewhere or by another spelling; a loan for reading
 * writes nothing; nothing that is there is written over; and a copy that did not come to its end leaves nothing under its
 * name. The unit around it, which sees nothing else of the machine, is a second wall, and is not here.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatIsAskedOfAStickCannotLeaveItTest {

    @TempDir Path dir;
    private StickRig m;

    @BeforeEach
    void aStick() throws Exception {
        StickRig.assumeItCanRun();
        var stick = Files.createDirectories(dir.resolve("stick"));
        Files.writeString(dir.resolve("secret"), "of the machine");
        Files.writeString(stick.resolve("a.txt"), "one");
        Files.createDirectories(stick.resolve("photos/2024"));
        Files.write(stick.resolve("photos/b.bin"), new byte[200_000]);
        Files.createSymbolicLink(stick.resolve("out"), dir);
        Files.createSymbolicLink(stick.resolve("up"), Path.of(".."));
        Files.createSymbolicLink(stick.resolve("secret-link"), dir.resolve("secret"));
        Files.createSymbolicLink(stick.resolve("photos/within"), Path.of("2024"));
    }

    @AfterEach
    void close() throws Exception { if (m != null) m.close(); }

    /** Every spelling that could lead elsewhere. */
    private List<String> astray() {
        return List.of("..", "../secret", "photos/..", "photos/../../secret", "photos/../a.txt", "/" + dir.resolve("secret"), dir.resolve("secret").toString(), "/etc/passwd", "/", "//a.txt", "photos//b.bin", "photos/", ".", "./a.txt", "photos/./b.bin",
            "out/secret", "out", "up", "up/secret", "secret-link", "photos/within", "photos/within/x", "a.txt/..", "a.txt/../../secret", "..\0", "a.txt\0", "photos/..\0/x", "~", "$HOME", "*", "-", "|id", "<a.txt", ">a.txt", "a.txt ", " a.txt", "../stick/a.txt",
            "x".repeat(5000), "x/".repeat(100) + "x");
    }

    private static String refusal(Answering a, String word, String path) throws Exception {
        a.say(word, path);
        try { return "answered: " + a.hear().word(); } catch (Answering.Refused no) { return no.code; }
    }

    /** The same, by somebody who comes for that alone, and goes: a loan that writes has one at a time. */
    private String once(String word, String path) throws Exception { try (var a = m.asks()) { return refusal(a, word, path); } }

    private Copying.Copied put(Path from, String to) throws Exception { try (var a = m.asks()) { return new Copying(a).put(from, to); } }

    @Test
    void no_spelling_of_a_path_reads_what_is_not_on_the_stick() throws Exception {
        m = StickRig.files(dir, "ro");
        for (var p : astray()) {
            assertThat(once("get", p)).as("a file by %s", p).isIn("name", "missing", "kind");
            assertThat(once("look", p)).as("a folder by %s", p).isIn("name", "missing");
        }
        // And one that is there is read, or all of the above would say nothing.
        var out = new ByteArrayOutputStream();
        var a = m.asks();
        a.say("get", "a.txt");
        assertThat(a.hear("file").text()).startsWith("3 ");
        for (Answering.Said s; !(s = a.hear()).word().equals("end"); ) out.write(s.body());
        assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("one");
    }

    @Test
    void nor_does_one_write_what_is_not_on_it() throws Exception {
        m = StickRig.files(dir, "rw");
        for (var p : List.of("..", "../new", "photos/../../new", "out/new", "up/new", "photos/within/new", dir.resolve("new").toString(), "photos//new", "./new", "photos/new/", "", "new\0")) {
            assertThat(once("put", p)).as("to %s", p).isIn("name", "missing", "there");
        }
        // Below what is being copied no more than beside it.
        for (var p : List.of("../new", "..", "in/../../new", "/new", "in//new", "in/./new")) {
            for (var word : List.of("folder", "file")) {
                var a = m.asks();
                a.say("put", "tree");
                a.hear("ok");
                a.say("folder");
                a.hear("ok");
                a.say("folder", "in");
                a.hear("ok");
                assertThat(refusal(a, word, word.equals("file") ? "1 0 " + p : p)).as("%s %s", word, p).isEqualTo("name");
                a.close();
            }
        }
        assertThat(DevicesRig.soon(() -> m.has().equals(List.of("a.txt", "out", "photos", "secret-link", "up")))).as("and nothing of it is left: %s", m.has()).isTrue();
        assertThat(dir.resolve("new")).doesNotExist();
        assertThat(dir.resolve("stick/photos/2024")).isEmptyDirectory();
    }

    @Test
    void a_link_is_shown_as_neither_and_is_not_followed() throws Exception {
        m = StickRig.files(dir, "ro");
        assertThat(new Copying(m.asks()).look("").stream().map(t -> t.kind() + " " + t.shown())).containsExactly("folder photos", "file a.txt", "other out", "other secret-link", "other up");
        var into = Files.createDirectories(dir.resolve("mine"));
        var done = new Copying(m.asks()).fetch("", into, "stick");
        assertThat(done.files).isEqualTo(2);
        assertThat(done.left).isEqualTo(4);
        try (var all = Files.walk(into)) { assertThat(all.map(p -> into.relativize(p).toString()).sorted()).containsExactly("", "stick", "stick/a.txt", "stick/photos", "stick/photos/2024", "stick/photos/b.bin"); }
    }

    @Test
    void what_was_lent_for_reading_is_not_written_to() throws Exception {
        m = StickRig.files(dir, "ro");
        var before = m.has();
        for (var p : List.of("new", "photos/new", "a.txt")) assertThat(once("put", p)).isEqualTo("reading");
        for (var word : List.of("folder", "file", "data", "done", "delete", "rename", "scan")) assertThat(once(word, "x")).as(word).isEqualTo("unknown");
        assertThat(m.has()).isEqualTo(before);
    }

    @Test
    void nothing_that_is_there_is_written_over() throws Exception {
        m = StickRig.files(dir, "rw");
        var mine = Files.writeString(dir.resolve("mine.txt"), "two");
        for (var there : List.of("a.txt", "photos", "out", "secret-link")) {
            assertThatThrownBy(() -> put(mine, there)).as(there).isInstanceOfSatisfying(Answering.Refused.class, no -> assertThat(no.code).isEqualTo("there"));
        }
        // Nor what came there while it was copied.
        var a = m.asks();
        a.say("put", "late");
        a.hear("ok");
        a.say("file", "3 0 ");
        a.hear("go");
        a.say("data", "two");
        a.say("end");
        a.hear("ok");
        Files.writeString(m.stick.resolve("late"), "somebody else's");
        assertThat(refusal(a, "done", "")).isEqualTo("there");
        assertThat(m.stick.resolve("late")).content().isEqualTo("somebody else's");
        assertThat(m.stick.resolve("a.txt")).content().isEqualTo("one");
        assertThat(dir.resolve("secret")).content().isEqualTo("of the machine");
        assertThat(m.has()).noneMatch(n -> n.endsWith(".part"));
    }

    @Test
    void a_copy_has_its_name_only_once_all_of_it_is_there() throws Exception {
        m = StickRig.files(dir, "rw");
        var a = m.asks();
        a.say("put", "tree");
        a.hear("ok");
        a.say("folder");
        a.hear("ok");
        a.say("file", "10 0 half");
        a.hear("go");
        a.say("data", "12345");
        assertThat(DevicesRig.soon(() -> m.has().stream().anyMatch(n -> n.matches("\\.hermod-[0-9a-f]{16}\\.part")))).as("meanwhile it says that it is a part").isTrue();
        assertThat(m.has()).doesNotContain("tree");
        a.close(); // whoever sends it is gone in the middle
        assertThat(DevicesRig.soon(() -> m.has().stream().noneMatch(n -> n.endsWith(".part")))).as("and then it goes").isTrue();
        assertThat(m.has()).doesNotContain("tree");

        // One that ends early, and says that it is all.
        var b = m.asks();
        b.say("put", "short");
        b.hear("ok");
        b.say("file", "10 0 ");
        b.hear("go");
        b.say("data", "12345");
        assertThat(refusal(b, "end", "")).isEqualTo("short");
        // And one that goes on for longer than it said.
        b.say("put", "long");
        b.hear("ok");
        b.say("file", "3 0 ");
        b.hear("go");
        b.say("data", "12345");
        b.say("end");
        assertThatThrownBy(b::hear).isInstanceOf(Answering.Refused.class);
        assertThat(m.has()).doesNotContain("short", "long").noneMatch(n -> n.endsWith(".part"));
    }

    @Test
    void somebody_who_says_mine_in_the_middle_leaves_no_part_and_no_name() throws Exception {
        m = StickRig.files(dir, "rw");
        var a = m.asks();
        a.say("put", "film");
        a.hear("ok");
        a.say("file", "1000000 0 ");
        a.hear("go");
        a.say("data", "12345");
        assertThat(DevicesRig.soon(() -> m.has().stream().anyMatch(n -> n.endsWith(".part")))).isTrue();
        m.ends();
        assertThat(m.has()).containsExactly("a.txt", "out", "photos", "secret-link", "up");
        assertThatThrownBy(a::hear).isInstanceOf(Answering.CutShort.class);
    }

    @Test
    void of_a_large_folder_nothing_stays_also_where_the_end_is_said_while_it_is_swept_away() throws Exception {
        m = StickRig.files(dir, "rw");
        var before = m.has();
        try (var a = m.asks()) {
            a.say("put", "trip");
            a.hear("ok");
            a.say("folder");
            a.hear("ok");
            // As a copy would have made them; made here, because thousands that are each flushed take their time.
            var part = m.stick.resolve(m.has().stream().filter(n -> n.endsWith(".part")).findFirst().orElseThrow());
            for (int i = 0; i < 20_000; i++) Files.createFile(part.resolve("picture-" + i));
        } // whoever borrowed it goes
        Thread.sleep(15);
        assertThat(m.has()).as("it is being swept away").anyMatch(n -> n.endsWith(".part"));
        m.ends();
        assertThat(m.has()).isEqualTo(before);
    }

    @Test
    void after_a_no_in_the_middle_of_a_file_its_end_is_heard_and_then_the_next_question() throws Exception {
        m = StickRig.files(dir, "rw");
        var a = m.asks();
        a.say("put", "long");
        a.hear("ok");
        a.say("file", "3 0 ");
        a.hear("go");
        a.say("data", "12345");
        assertThatThrownBy(a::hear).as("at once").isInstanceOf(Answering.Refused.class);
        a.say("data", "more that was on its way");
        a.say("end");
        assertThat(new Copying(a).look("photos")).as("the same connection goes on").hasSize(3);
        assertThat(m.has()).noneMatch(n -> n.endsWith(".part"));
    }

    @Test
    void what_is_not_understood_ends_the_connection_and_nothing_else() throws Exception {
        m = StickRig.files(dir, "rw");
        for (var said : List.of("look\n", "LOOK 0\n", "look -1\n", "look 00\n", "look 99999999\n", "look 70000\n", "look 1 1\n", "x".repeat(100), "\0\0\0\n")) {
            try (var c = java.nio.channels.SocketChannel.open(java.net.UnixDomainSocketAddress.of(m.socket))) {
                c.write(java.nio.ByteBuffer.wrap(said.getBytes(StandardCharsets.ISO_8859_1)));
                assertThat(c.read(java.nio.ByteBuffer.allocate(100))).as(said).isEqualTo(-1);
            }
        }
        assertThat(new Copying(m.asks()).look("photos")).hasSize(3);
    }

    @Test
    void where_it_says_why_it_names_no_file_and_nothing_is_written_anywhere_else() throws Exception {
        m = StickRig.files(dir, "rw");
        Files.createDirectories(m.stick.resolve("private-name"));
        for (var p : List.of("private-name/x", "private-name/../x", "private-name")) {
            try (var a = m.asks()) {
                a.say("get", p);
                assertThatThrownBy(a::hear).hasMessageNotContaining("private-name");
            }
        }
        assertThat(dir.resolve("said")).as("what a unit says is in the log of the machine").isEmptyFile();
        // Nor does its text open the way for one: what a program that it starts says of an error, which names files, goes the same way.
        assertThat(Files.readString(StickRig.SCRIPT)).contains("open(STDERR, '>', '/dev/null');").doesNotContain("syslog", "print STDERR", "warn ", "die ");
    }

    @Test
    void on_a_machine_as_it_is_no_word_of_the_environment_puts_another_place_in_that_of_the_stick() throws Exception {
        // Without a space of its own there is no pretending: it looks for /files, which this machine has not, and ends.
        var b = new ProcessBuilder("/usr/bin/perl", StickRig.SCRIPT.toString(), "files", "rw", "vfat", "-").redirectErrorStream(true);
        b.environment().putAll(Map.of("HERMOD_FILES", dir.toString()));
        org.junit.jupiter.api.Assumptions.assumeFalse(Files.exists(Path.of("/files")));
        assertThat(Ends.code(b.start(), 20)).isEqualTo(1);
    }

    /** How often it was seen to that all is on the stick, while so many empty folders came: by a stand-in for the program that does it. */
    private int seenTo(Path dir, int folders, String slow) throws Exception {
        Files.createDirectories(dir);
        var sync = Files.writeString(dir.resolve("sync"), "#!/bin/sh\necho x >> " + dir + "/seen\nsleep " + slow + "\n");
        assertThat(sync.toFile().setExecutable(true)).isTrue();
        try (var r = StickRig.files(dir, "rw", "ext4", java.util.Map.of("HERMOD_SYNC", sync.toString())); var a = r.asks()) {
            a.say("put", "many");
            a.hear("ok");
            a.say("folder");
            a.hear("ok");
            for (int i = 0; i < folders; i++) { a.say("folder", "f" + i); a.hear("ok"); }
            return Files.exists(dir.resolve("seen")) ? Files.readAllLines(dir.resolve("seen")).size() : 0; // before the copy is said to be done
        }
    }

    @Test
    void folders_without_a_file_in_them_do_not_wait_in_memory_until_the_end_and_a_slow_stick_has_less_waiting() throws Exception {
        StickRig.assumeItCanRun();
        assertThat(seenTo(dir.resolve("quick"), 100, "0")).as("after 32, and after 64 more, because it was quick").isEqualTo(2);
        assertThat(seenTo(dir.resolve("slow"), 60, "1.1")).as("after 32, and then after 16 and 8, because it was slow").isEqualTo(3);
    }

    @Test
    void once_the_card_is_another_nothing_is_written_read_or_said_to_be_on_it() throws Exception {
        StickRig.assumeItCanRun();
        try (var r = StickRig.card(dir.resolve("reader"), "rw", Map.of())) {
            var card = dir.resolve("reader/card");
            Files.writeString(r.stick.resolve("a.txt"), "of whoever this card belongs to");
            // Exchanged while nothing went on, without that anybody saw the reader empty: from one number and size to another.
            try (var a = r.asks()) {
                StickRig.exchanged(card, "42", "4096");
                for (var asked : List.of("put b.txt", "look ", "get a.txt")) {
                    a.say(asked.split(" ", 2)[0], asked.split(" ", 2)[1]);
                    assertThatThrownBy(a::hear).as(asked).isInstanceOfSatisfying(Answering.Refused.class, no -> assertThat(no.code).isEqualTo("gone"));
                }
            }
            assertThat(r.has()).containsExactly("a.txt");
            // In the middle of a file; and between its last byte and the word that all of it is there; and one that is only taken out.
            for (var when : List.of("in the middle", "before the end", "taken out")) {
                StickRig.exchanged(card, "41", "2048");
                try (var a = r.asks()) {
                    a.say("put", "b.txt");
                    a.hear("ok");
                    a.say("file", "10 0 ");
                    a.hear("go");
                    a.say("data", "12345");
                    assertThat(DevicesRig.soon(() -> r.has().stream().anyMatch(n -> n.startsWith(".hermod-") && r.stick.resolve(n).toFile().length() == 5))).isTrue();
                    if (when.equals("before the end")) { a.say("data", "67890"); a.say("end"); a.hear("ok"); }
                    StickRig.exchanged(card, when.equals("taken out") ? "41" : "42", when.equals("taken out") ? "0" : "4096");
                    if (when.equals("before the end")) a.say("done"); else { a.say("data", "67890"); a.say("end"); }
                    assertThatThrownBy(a::hear).as(when).isInstanceOfSatisfying(Answering.Refused.class, no -> assertThat(no.code).isEqualTo("gone"));
                }
                var left = r.has().stream().filter(n -> n.startsWith(".hermod-")).toList();
                assertThat(left).as(when + ": the part is not deleted either, because that writes").hasSize(1);
                assertThat(Files.size(r.stick.resolve(left.get(0)))).as(when).isEqualTo(when.equals("before the end") ? 10 : 5);
                assertThat(r.stick.resolve("b.txt")).doesNotExist();
                Files.delete(r.stick.resolve(left.get(0)));
            }
        }
    }

    @Test
    void a_file_is_said_to_be_on_the_card_only_when_that_is_still_in_after_all_of_it_was_flushed() throws Exception {
        StickRig.assumeItCanRun();
        var at = Files.createDirectories(dir.resolve("reader"));
        // The last flush, after it has its own name: meanwhile the card is exchanged.
        var sync = Files.writeString(at.resolve("sync"), "#!/bin/sh\n[ ! -e b.txt ] || echo 42 > " + at + "/card/diskseq\n");
        assertThat(sync.toFile().setExecutable(true)).isTrue();
        try (var r = StickRig.card(at, "rw", Map.of("HERMOD_SYNC", sync.toString())); var a = r.asks()) {
            a.say("put", "b.txt");
            a.hear("ok");
            a.say("file", "5 0 ");
            a.hear("go");
            a.say("data", "12345");
            a.say("end");
            a.hear("ok");
            a.say("done");
            assertThatThrownBy(a::hear).isInstanceOfSatisfying(Answering.Refused.class, no -> assertThat(no.code).isEqualTo("gone"));
        }
    }
}
