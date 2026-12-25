package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * {@code hermod files}, {@code fetch}, {@code put} and {@code scan}, at the machine of whoever types them: they borrow for
 * that alone and give back whatever happens; a copy that is cut short is there under no name; nothing here is written over;
 * a stick's own names lead nowhere and move no screen; and where nothing comes any more, they end and say so.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatWorksWithAStickOrAScannerIsSaidPlainlyAndLeavesNoHalfTest {

    /** What the other end does with whoever comes. */
    private interface Lends { void with(SocketChannel c) throws Exception; }

    @TempDir Path dir;
    private Path here;
    private StickRig rig;
    private ServerSocketChannel listens;
    private Path way;
    private final Duration patience = Answering.patience;
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());
    private final List<String> said = Collections.synchronizedList(new ArrayList<>());
    private JsonNode had;
    /** What the machine that lends found when it was given back: that nobody there has it. */
    private boolean unplug = true;

    @BeforeEach
    void aFolder() throws IOException { here = Files.createDirectories(dir.resolve("here")); }

    @AfterEach
    void close() throws Exception {
        Answering.patience = patience;
        if (rig != null) rig.close();
        if (listens != null) listens.close();
    }

    private void lends(Lends does) throws IOException {
        way = dir.resolve("way");
        listens = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        listens.bind(UnixDomainSocketAddress.of(way));
        Thread.ofVirtual().start(() -> {
            while (listens.isOpen()) {
                try (var c = listens.accept()) { does.with(c); } catch (Exception over) { /* closed */ }
            }
        });
    }

    private static void says(SocketChannel c, String word, byte[] body) throws IOException {
        c.write(ByteBuffer.wrap((word + " " + body.length + "\n").getBytes(StandardCharsets.US_ASCII)));
        for (var b = ByteBuffer.wrap(body); b.hasRemaining(); ) c.write(b);
    }

    private static void says(SocketChannel c, String word, String body) throws IOException { says(c, word, body.getBytes(StandardCharsets.UTF_8)); }

    /** The next message from them, as text, whole however it comes; nothing where they have gone. */
    private static String heard(SocketChannel c) throws IOException {
        var line = new StringBuilder();
        var one = ByteBuffer.allocate(1);
        for (; line.isEmpty() || line.charAt(line.length() - 1) != '\n'; one.clear()) { if (c.read(one) < 0) return null; line.append((char) one.get(0)); }
        var body = ByteBuffer.allocate(Integer.parseInt(line.substring(line.indexOf(" ") + 1).strip()));
        while (body.hasRemaining()) if (c.read(body) < 0) return null;
        return line + new String(body.array(), StandardCharsets.UTF_8);
    }

    private Sending sending() {
        return new Sending((what, args) -> {
            asked.add(what + " " + new TreeMap<>(args));
            var o = LocalSocket.JSON.createObjectNode();
            var sort = args.getOrDefault("sort", "");
            switch (what) {
                case "devices" -> { if (had != null) o.putArray("borrowed").add(had); }
                case "which-device" -> o.put("name", sort.equals("scanner") ? "glass" : "stick").put("machine", "tank").put("pin", true);
                case "use" -> { if (args.containsKey("stop")) { if (unplug) o.put("unplug", true); } else o.put("name", args.get("name")).put("machine", "tank").put("way", way.toString()).put("answers", args.get("name").equals("glass") ? "scan1" : "files1"); }
                default -> throw new AssertionError(what);
            }
            return o;
        }, q -> "1111", said::add, Map.of("PATH", "/nowhere", "XDG_RUNTIME_DIR", dir.toString())); // no program is looked for: nothing but Hermod is needed
    }

    private Map<String, String> into() { return Map.of("into", here.toString()); }

    private List<String> isHere() throws IOException { try (var all = Files.list(here)) { return all.map(f -> f.getFileName().toString()).sorted().toList(); } }

    private void aStick(String writes) throws Exception {
        StickRig.assumeItCanRun();
        rig = StickRig.files(dir, writes);
        way = rig.socket;
        Files.writeString(rig.stick.resolve("a.txt"), "one");
        Files.createDirectories(rig.stick.resolve("photos"));
        Files.write(rig.stick.resolve("photos/north.jpg"), new byte[150_000]);
    }

    private static final String GIVEN_BACK = "use {machine=tank, name=stick, stop=yes}";

    @Test
    void what_is_on_it_is_shown_and_the_loan_was_for_that_alone() throws Exception {
        aStick("ro");
        sending().files("", Map.of());
        assertThat(asked).containsExactly("devices {}", "which-device {sort=storage}", "devices {}", "use {for=30, machine=tank, name=stick, pin=1111}", GIVEN_BACK);
        assertThat(said).hasSize(3).startsWith("on stick of tank:");
        assertThat(said.get(1)).matches(" +folder  [0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}  photos/");
        assertThat(said.get(2)).matches(" +3 bytes  .*  a\\.txt");
        said.clear();
        sending().files("/photos/", Map.of("from", "stick", "on", "tank"));
        assertThat(said.get(0)).isEqualTo("in photos on stick of tank:");
        assertThatThrownBy(() -> sending().files("../..", Map.of())).hasMessage("../..: that, or a name in it, is not one that something on stick of tank can have");
        assertThatThrownBy(() -> sending().files("nothing", Map.of())).hasMessage("there is no nothing on stick of tank");
        assertThat(asked.get(asked.size() - 1)).isEqualTo(GIVEN_BACK);
    }

    @Test
    void a_file_and_a_folder_come_and_go_and_nothing_is_written_over_at_either_end() throws Exception {
        aStick("rw");
        sending().fetch(List.of("a.txt", "photos"), into());
        assertThat(isHere()).containsExactly("a.txt", "photos");
        assertThat(here.resolve("photos/north.jpg")).hasSize(150_000);
        assertThatThrownBy(() -> sending().fetch(List.of("a.txt"), into())).hasMessageContaining("already, and it is left as it is");
        Files.writeString(here.resolve("b.txt"), "two");
        sending().put(List.of(here.resolve("b.txt").toString(), here.resolve("photos").toString()), Map.of("into", "photos"));
        assertThat(said.get(said.size() - 1)).as("said once it was given back").isEqualTo("it can be pulled out at tank now");
        assertThat(rig.stick.resolve("photos/b.txt")).content().isEqualTo("two");
        unplug = false;
        sending().put(List.of(here.resolve("b.txt").toString()), Map.of());
        assertThat(said.get(said.size() - 1)).as("where nobody looked, nothing is promised").isEqualTo("whether it can be pulled out at tank is not known here: hermod mine, typed there, says it");
        assertThat(rig.stick.resolve("photos/photos/north.jpg")).hasSize(150_000);
        assertThat(asked).as("only what copies to it asks to write").filteredOn(a -> a.contains("write=yes")).hasSize(2);
        assertThat(said).contains("photos/b.txt is on stick of tank: one file, 3 bytes");
        assertThatThrownBy(() -> sending().put(List.of(here.resolve("a.txt").toString()), Map.of())).hasMessage("there is something called a.txt on stick of tank already, and nothing there is written over");
        assertThatThrownBy(() -> sending().put(List.of(here.resolve("none").toString()), Map.of())).hasMessageStartingWith("there is no file or folder");
    }

    @Test
    void a_folder_of_theirs_is_copied_without_what_its_links_lead_to() throws Exception {
        aStick("rw");
        Files.writeString(dir.resolve("private"), "not meant");
        Files.createDirectories(here.resolve("trip"));
        Files.writeString(here.resolve("trip/a.txt"), "one");
        Files.createSymbolicLink(here.resolve("trip/link"), dir.resolve("private"));
        Files.createSymbolicLink(here.resolve("trip/all"), dir);
        sending().put(List.of(here.resolve("trip").toString()), Map.of());
        try (var all = Files.list(rig.stick.resolve("trip"))) { assertThat(all.map(f -> f.getFileName().toString())).containsExactly("a.txt"); }
        assertThat(said.get(0)).endsWith("2 things in it are neither file nor folder (a link or the like), and were left out");
    }

    @Test
    void one_that_they_borrowed_for_reading_says_how_to_write_and_stays_theirs() throws Exception {
        aStick("ro");
        had = LocalSocket.JSON.createObjectNode().put("name", "stick").put("machine", "tank").put("sort", "storage").put("way", way.toString()).put("answers", "files1");
        Files.writeString(here.resolve("b.txt"), "two");
        assertThatThrownBy(() -> sending().put(List.of(here.resolve("b.txt").toString()), Map.of())).hasMessage("you have borrowed stick of tank for reading only. Give it back (hermod use stick --on tank --stop), and then say this again");
        assertThat(asked).noneMatch(a -> a.startsWith("use"));
    }

    @Test
    void a_copy_that_is_cut_short_is_there_under_no_name_and_is_said_to_be_none() throws Exception {
        lends(c -> {
            heard(c); // look: it is no folder
            says(c, "no", "missing");
            heard(c);
            says(c, "file", "100000 0");
            says(c, "data", new byte[5000]);
            // and then it is pulled out, or the way ends
        });
        assertThatThrownBy(() -> sending().fetch(List.of("film.mkv"), into())).hasMessage("the connection to tank ended before it was done: stick may have been taken back or pulled out there, or its time may be over. What had come of it by then was thrown away");
        assertThat(isHere()).isEmpty();
        assertThat(asked.get(asked.size() - 1)).isEqualTo(GIVEN_BACK);
    }

    @Test
    void where_it_was_pulled_out_the_machine_that_lends_says_so() throws Exception {
        lends(c -> {
            heard(c);
            says(c, "folder", "0 0 in");
            says(c, "file", "9 0 a.txt");
            says(c, "end", "");
            heard(c);
            says(c, "no", "gone");
        });
        assertThatThrownBy(() -> sending().fetch(List.of("trip"), into())).hasMessage("stick of tank cannot be read or written any more: it, or the card in it, may have been pulled out at tank or exchanged for another, or be damaged. What was not finished is not on it");
        assertThat(isHere()).as("a folder of which some had come").isEmpty();
    }

    @Test
    void where_nothing_moves_any_more_it_ends_by_itself() throws Exception {
        Answering.patience = Duration.ofMillis(700);
        lends(c -> { while (heard(c) != null) { } }); // it listens, and says nothing
        long began = System.nanoTime();
        assertThatThrownBy(() -> sending().files("", Map.of())).hasMessageStartingWith("the connection to tank ended before it was done");
        assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(15));
        assertThat(asked.get(asked.size() - 1)).isEqualTo(GIVEN_BACK);
    }

    @Test
    void that_it_is_still_at_work_is_heard_for_as_long_as_it_is_said() throws Exception {
        Answering.patience = Duration.ofMillis(700);
        lends(c -> {
            heard(c);
            for (int i = 0; i < 8; i++) { Thread.sleep(200); says(c, "wait", ""); }
            says(c, "picture", "png 2100 2970");
            says(c, "data", "a picture");
            says(c, "end", "");
        });
        sending().scan(here.resolve("page.png").toString(), Map.of());
        assertThat(here.resolve("page.png")).content().isEqualTo("a picture");
    }

    @Test
    void ended_by_its_person_in_the_middle_nothing_half_is_left_and_it_is_given_back() throws Exception {
        var came = new CompletableFuture<Void>();
        lends(c -> {
            heard(c);
            says(c, "no", "missing");
            heard(c);
            says(c, "file", "100000 0");
            says(c, "data", new byte[5000]);
            came.complete(null);
            while (heard(c) != null) { }
        });
        var s = sending();
        var runs = CompletableFuture.runAsync(() -> { try { s.fetch(List.of("film.mkv"), into()); } catch (IOException e) { throw new RuntimeException(e); } }, r -> Thread.ofVirtual().start(r));
        came.get(20, TimeUnit.SECONDS);
        assertThat(DevicesRig.soon(() -> isHere().stream().anyMatch(n -> n.matches("\\.hermod-[0-9a-f]{16}\\.part")))).as("meanwhile it says that it is a part").isTrue();
        s.over(); // Ctrl-C
        assertThat(isHere()).isEmpty();
        assertThatThrownBy(() -> runs.get(20, TimeUnit.SECONDS)).as("who ended it is known, and nothing is guessed of the other machine").rootCause().hasMessage("stopped here. What was not finished was thrown away");
        assertThat(isHere()).isEmpty();
        assertThat(asked).filteredOn(a -> a.equals(GIVEN_BACK)).hasSize(1);
    }

    @Test
    void a_name_on_a_stick_is_one_name_in_the_folder_of_the_copy_or_it_is_refused() throws Exception {
        for (var name : List.of("../out", "..", ".", "", "/etc/out", "a/b", "a\0b", "in/../../out")) {
            assertThatThrownBy(() -> Copying.named(here, name.getBytes(StandardCharsets.UTF_8))).as(name).isInstanceOf(IOException.class);
        }
        assertThatThrownBy(() -> Copying.named(here, new byte[]{(byte) 0xff, 'a'})).hasMessageContaining("letters that cannot be read here");
        assertThat(Copying.named(here, "größe ..txt".getBytes(StandardCharsets.UTF_8)).getParent()).isEqualTo(here);
        // And so in a copy: whoever wrote the stick, or stands in for the machine that lends, does not choose where it goes.
        lends(c -> {
            heard(c);
            says(c, "file", "3 0 ../out");
            says(c, "end", "");
            heard(c);
            says(c, "file", "3 0");
            says(c, "data", "bad");
            says(c, "end", "");
        });
        assertThatThrownBy(() -> sending().fetch(List.of("trip"), into())).hasMessage("'../out' is a name that no file here can have");
        assertThat(isHere()).isEmpty();
        assertThat(dir.resolve("out")).doesNotExist();
        // Nor does one move the screen that it is shown on.
        assertThat(Copying.shown("a\u001b[2Jb\n\u202ec\u0007 größe")).isEqualTo("a?[2Jb??c? größe");
    }

    @Test
    void a_name_that_cannot_be_written_here_does_not_move_the_screen_when_that_is_said() throws Exception {
        for (var names : List.of(List.of("\u001b[2J" + "x".repeat(300)), List.of("\u001b[2Jtwice", "\u001b[2Jtwice"))) {
            for (var kind : List.of("folder", "file")) {
                if (listens != null) { listens.close(); Files.delete(way); }
                lends(c -> {
                    boolean first = true;
                    for (String asked; (asked = heard(c)) != null; first = false) {
                        if (asked.startsWith("get")) { says(c, "file", "3 0"); says(c, "data", "one"); }
                        else if (first) for (var n : names) says(c, kind, "3 0 " + n);
                        says(c, "end", "");
                    }
                });
                assertThatThrownBy(() -> sending().fetch(List.of("trip"), into())).as("%s %s", kind, names.size()).hasMessageStartingWith("that could not be written or read here: ").hasMessageContaining("?[2J").hasMessageNotContaining("\u001b");
                assertThat(isHere()).isEmpty();
            }
        }
    }

    @Test
    void folders_without_end_end() throws Exception {
        lends(c -> { // a damaged stick, on which a folder is in itself
            while (heard(c) != null) { says(c, "folder", "0 0 in"); says(c, "end", ""); }
        });
        assertThatThrownBy(() -> sending().fetch(List.of("trip"), into())).hasMessage("the folders on it go too deep, as they do on a stick that is damaged");
        assertThat(isHere()).isEmpty();
    }

    @Test
    void more_than_was_said_or_less_is_no_file() throws Exception {
        for (int n : new int[]{2, 4}) {
            if (listens != null) { listens.close(); Files.delete(way); }
            lends(c -> { heard(c); says(c, "no", "missing"); heard(c); says(c, "file", "3 0"); says(c, "data", new byte[n]); says(c, "end", ""); });
            assertThatThrownBy(() -> sending().fetch(List.of("a.txt"), into())).as("%d of 3", n).hasMessageStartingWith("the connection to tank ended before it was done");
            assertThat(isHere()).isEmpty();
        }
    }

    // ── a page ──

    @Test
    void a_page_is_scanned_into_a_new_file_by_the_real_programs_for_scanners() throws Exception {
        var scanimage = System.getenv("HERMOD_TEST_SCANIMAGE");
        assumeTrue(scanimage != null, "HERMOD_TEST_SCANIMAGE");
        StickRig.assumeItCanRun();
        // SANE's own pretend scanner: its glass is 200 by 200 mm.
        var sane = Files.createDirectories(dir.resolve("sane.d"));
        Files.writeString(sane.resolve("dll.conf"), "test\n");
        rig = StickRig.scanner(dir, Path.of(scanimage), Map.of("SANE_CONFIG_DIR", sane.toString()));
        way = rig.socket;
        sending().scan(here.resolve("page.png").toString(), Map.of("dpi", "100"));
        var picture = javax.imageio.ImageIO.read(here.resolve("page.png").toFile());
        assertThat(picture.getWidth()).isEqualTo(787);
        assertThat(picture.getHeight()).isEqualTo(787);
        assertThat(picture.getColorModel().getNumComponents()).isEqualTo(3);
        assertThat(said).containsExactly("scanning at tank ...", "the page is in " + here.resolve("page.png"), "the glass there is smaller than that page: 200 by 200 mm of it were scanned");
        assertThat(asked).contains("use {for=30, machine=tank, name=glass, pin=1111}", "use {machine=tank, name=glass, stop=yes}");
        sending().scan(here.resolve("grey.png").toString(), new HashMap<>(Map.of("dpi", "150", "grey", "yes", "page", "a5")));
        picture = javax.imageio.ImageIO.read(here.resolve("grey.png").toFile());
        assertThat(picture.getColorModel().getNumComponents()).isEqualTo(1);
        assertThat(picture.getWidth()).isEqualTo(874); // 148 mm at 150 dots to an inch
        assertThatThrownBy(() -> sending().scan(here.resolve("page.png").toString(), Map.of())).hasMessageContaining("already, and it is left as it is");
        assertThat(isHere()).containsExactly("grey.png", "page.png");
    }

    @Test
    void what_a_scanner_cannot_do_is_said_with_what_it_can() throws Exception {
        StickRig.assumeItCanRun();
        // One that is asked for what it can, and says it as SANE's program does; and that fails half-way through a page.
        var pretends = Files.writeString(dir.resolve("scanimage"), """
            #!/bin/sh
            echo "$*" >> "%s"
            case "$*" in
              "-f %%d%%n") echo "genesys:libusb:003:009" ;;
              *-A) printf '    --mode Lineart|True Gray|24bit Color [24bit Color]\\n        Selects\\n    --resolution 150|300|600dpi [150]\\n    -x 0..215.9mm (in steps of 0.1) [215.9]\\n    -y 0..297mm [297]\\n' ;;
              *) printf 'half a page'; exit 5 ;;
            esac
            """.formatted(dir.resolve("ran")));
        pretends.toFile().setExecutable(true);
        rig = StickRig.scanner(dir, pretends, Map.of());
        way = rig.socket;
        assertThatThrownBy(() -> sending().scan(here.resolve("page.png").toString(), Map.of("dpi", "100"))).hasMessage("glass of tank does not scan as fine as that, or as coarsely. What it can: 150 300 600 (--dpi)");
        assertThatThrownBy(() -> sending().scan(here.resolve("page.png").toString(), Map.of("page", "legal", "grey", "yes"))).hasMessage("it could not be done at tank (failed)");
        assertThat(Files.readAllLines(dir.resolve("ran"))).endsWith("-d genesys:libusb:003:009 --format=png --mode True Gray --resolution 300 -x 215.9 -y 297");
        assertThat(isHere()).as("half a page is none").isEmpty();
        // What somebody asks who says what they like: numbers and two words, or nothing is started.
        Files.delete(dir.resolve("ran"));
        for (var no : List.of("", "colour", "colour 300", "colour 300 2100 2970 --batch", "colour 300 2100 2970;id", "-d 300 2100 2970", "grey 3000000 1 1", "colour 0 0 0", "lineart 300 2100 2970")) {
            var a = rig.asks();
            a.say("scan", no);
            assertThatThrownBy(a::hear).as(no).isInstanceOfSatisfying(Answering.Refused.class, why -> assertThat(why.code).isEqualTo("order"));
            a.close();
        }
        assertThat(dir.resolve("ran")).doesNotExist();
    }

    @Test
    void what_cannot_be_meant_is_refused_before_anything_is_borrowed() {
        for (var no : List.of(Map.of("page", "a3"), Map.of("dpi", "299"), Map.of("dpi", "300; id"))) assertThatThrownBy(() -> sending().scan(here.resolve("page.png").toString(), no)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sending().scan(here.resolve("page.pdf").toString(), Map.of())).hasMessage("a page comes as a picture of the kind PNG: call the file something.png");
        assertThatThrownBy(() -> sending().fetch(List.of("a"), Map.of("into", dir.resolve("none").toString()))).hasMessageStartingWith("there is no folder");
        assertThat(asked).isEmpty();
    }
}
