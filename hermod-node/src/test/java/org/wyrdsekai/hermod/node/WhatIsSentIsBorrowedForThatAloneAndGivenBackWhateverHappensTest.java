package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code hermod print}, {@code hermod play} and {@code hermod show}: which programs of this machine they start and with
 * which words, that a device which the command borrowed goes back whatever the end was, and that one which the person had
 * borrowed already stays theirs. The program on the machine, the way and ffmpeg are stand-ins.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatIsSentIsBorrowedForThatAloneAndGivenBackWhateverHappensTest {

    private static final List<String> ONLY = List.of("-protocol_whitelist", "file,pipe", "-format_whitelist", "mov,mp4,matroska,webm,mpegts,avi,ogg,flac,mp3,wav,aac");
    private static final List<String> H264 = List.of("-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2", "-c:v", "libx264", "-preset", "veryfast", "-tune", "zerolatency", "-pix_fmt", "yuv420p", "-g", "50", "-c:a", "aac", "-f", "mpegts", "-");

    @TempDir Path dir;
    private Path bin, ran, way;
    private ServerSocketChannel listens;
    /** What arrived at the way, one entry for each connection; and what is answered, and after how many bytes the other end hangs up. */
    private final List<byte[]> arrived = Collections.synchronizedList(new ArrayList<>());
    private volatile String answers = "ok\n";
    private volatile int hangsUpAfter = Integer.MAX_VALUE;
    /** What the program on the machine was asked, and what it says. */
    private final List<String> asked = new java.util.concurrent.CopyOnWriteArrayList<>(); // it is looked through while it still grows
    private final List<ObjectNode> had = new ArrayList<>();
    private String takes = "document";
    private volatile CountDownLatch holdsUse;
    private final CountDownLatch useReached = new CountDownLatch(1);
    private RuntimeException useRefuses;
    private final List<String> said = Collections.synchronizedList(new ArrayList<>());
    private final List<String> prompts = new ArrayList<>();
    private final Map<String, String> env = new HashMap<>();

    @BeforeEach
    void aWayAndPrograms() throws Exception {
        bin = Files.createDirectories(dir.resolve("bin"));
        ran = dir.resolve("ran");
        way = dir.resolve("way");
        env.put("PATH", bin.toString()); // and nothing else of this machine
        env.put("XDG_RUNTIME_DIR", dir.toString());
        stand("ffmpeg", "printf 'made by ffmpeg'\n");
        stand("pw-cat", "printf 'what plays here'\n");
        stand("ffprobe", "echo video\n");
        listens = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        listens.bind(UnixDomainSocketAddress.of(way));
        Thread.ofVirtual().start(() -> {
            while (listens.isOpen()) {
                try (var c = listens.accept()) {
                    var got = new ByteArrayOutputStream();
                    var b = ByteBuffer.allocate(4096);
                    while (got.size() < hangsUpAfter && c.read(b) >= 0) { got.write(b.array(), 0, b.position()); b.clear(); }
                    arrived.add(got.toByteArray());
                    c.write(ByteBuffer.wrap(answers.getBytes(StandardCharsets.UTF_8)));
                } catch (IOException over) { /* closed */ }
            }
        });
    }

    @AfterEach
    void close() throws IOException { listens.close(); }

    private void stand(String name, String body) throws IOException {
        Files.writeString(bin.resolve(name), "#!/bin/sh\n{ echo " + name + "; for a; do echo \"$a\"; done; } >> '" + ran + "'\n" + body);
        Files.setPosixFilePermissions(bin.resolve(name), PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private JsonNode ask(String what, Map<String, String> args) {
        asked.add(what + " " + new TreeMap<>(args));
        var o = LocalSocket.JSON.createObjectNode();
        switch (what) {
            case "devices" -> had.forEach(o.putArray("borrowed")::add);
            case "which-device" -> o.put("name", "paper").put("machine", "tank").put("pin", true);
            case "use" -> {
                if (args.containsKey("stop")) return o;
                useReached.countDown();
                if (holdsUse != null) try { holdsUse.await(30, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                if (useRefuses != null) throw useRefuses;
                o.put("name", "paper").put("machine", "tank").put("way", way.toString()).put("takes", takes);
            }
            default -> throw new AssertionError(what);
        }
        return o;
    }

    private Sending sending() { return new Sending(this::ask, q -> { prompts.add(q); return "1111"; }, said::add, env); }

    private ObjectNode borrowed(String name, String sort, String machine) {
        return LocalSocket.JSON.createObjectNode().put("name", name).put("sort", sort).put("machine", machine).put("way", way.toString()).put("takes", StreamCarrier.KINDS.get(sort));
    }

    private String file(String name, String content) throws IOException { return Files.writeString(dir.resolve(name), content).toString(); }

    @SafeVarargs
    private static List<String> words(List<String>... parts) { return java.util.stream.Stream.of(parts).flatMap(List::stream).toList(); }

    private static final String GIVEN_BACK = "use {machine=tank, name=paper, stop=yes}";

    /** A Mac, whose helper is there, and a script in the place of from-mac.sh that does this when it is asked whether it may, and when it sends. */
    private Sending onAMac(String ready, String sends) throws IOException {
        stand("app", "");
        stand("from-mac.sh", "case $1 in ready) " + ready + " ;; send) " + sends + " ;; esac\n");
        var s = new Sending(this::ask, q -> { prompts.add(q); return "1111"; }, said::add, env);
        s.mac = true;
        s.app = bin.resolve("app");
        s.fromMac = bin.resolve("from-mac.sh");
        s.theirs = said::add;
        return s;
    }

    @Test
    void a_mac_sends_its_own_screen_and_what_plays_there_only_after_macos_allowed_it() throws Exception {
        takes = "mpegts";
        onAMac("echo 'hermod: Click there' >&2", "printf 'its screen'").showThisScreen(new HashMap<>(Map.of("display", "2")));
        assertThat(Files.readAllLines(ran)).containsExactly("from-mac.sh", "ready", "screen", "from-mac.sh", "send", "screen", "2");
        assertThat(arrived).singleElement().isEqualTo("its screen".getBytes(StandardCharsets.UTF_8));
        assertThat(said.get(0)).as("what to click is said before anything else").isEqualTo("hermod: Click there");
        assertThat(asked).last().asString().contains("stop=yes");
        takes = "pcm";
        Files.delete(ran);
        onAMac(":", "printf 'its sound'").playWhatPlaysHere(new HashMap<>());
        assertThat(Files.readAllLines(ran)).containsExactly("from-mac.sh", "ready", "sound", "from-mac.sh", "send", "sound", "1");
        asked.clear();
        assertThatThrownBy(() -> onAMac("echo 'hermod: macOS does not allow it' >&2; exit 1", "printf x").showThisScreen(new HashMap<>())).hasMessage("nothing was sent, and nothing was borrowed for it");
        assertThat(said).contains("hermod: macOS does not allow it");
        assertThat(asked).as("nothing is borrowed for what cannot be sent").isEmpty();
        assertThatThrownBy(() -> onAMac(":", "exit 1").playWhatPlaysHere(new HashMap<>())).hasMessage("what is sent from this Mac could not go on to the end");
        takes = "mpegts";
        assertThatThrownBy(() -> onAMac(":", "printf x; exit 3").showThisScreen(new HashMap<>())).as("not: sent to its end").hasMessageStartingWith("it was ended at this Mac, in the menu of macOS");
        assertThatThrownBy(() -> onAMac(":", "printf x; exit 4").showThisScreen(new HashMap<>())).hasMessageContaining("somebody else is at the screen of this Mac now");
        assertThatThrownBy(() -> onAMac(":", ":").showThisScreen(new HashMap<>(Map.of("display", "x; id")))).hasMessage("displays are numbered from 1");
        var none = onAMac(":", ":");
        Files.delete(bin.resolve("app"));
        assertThatThrownBy(() -> none.showThisScreen(new HashMap<>())).hasMessage(OnAMac.NO_HELPER);
    }

    @Test
    void a_document_is_sent_as_it_is_and_what_was_borrowed_for_it_goes_back() throws Exception {
        var one = file("one.txt", "the first");
        var two = file("two.txt", "the second");
        sending().print(List.of(one, two), Map.of());
        assertThat(arrived).extracting(b -> new String(b, StandardCharsets.UTF_8)).as("each file a connection of its own").containsExactly("9\nthe first", "10\nthe second");
        assertThat(asked).containsExactly("devices {}", "which-device {sort=printer}", "devices {}", "use {for=30, machine=tank, name=paper, pin=1111}", GIVEN_BACK);
        assertThat(prompts).containsExactly("Your PIN, to borrow paper of tank: ");
        assertThat(said).containsExactly(one + " is with the printer paper of tank", two + " is with the printer paper of tank");
        assertThat(ran).as("no program is needed for that").doesNotExist();

        asked.clear();
        sending().print(List.of(one), Map.of("to", "paper", "on", "tank", "for", "2h"));
        assertThat(asked).contains("which-device {machine=tank, name=paper, sort=printer}", "use {for=120, machine=tank, name=paper, pin=1111}");
    }

    @Test
    void what_they_had_borrowed_already_is_used_and_stays_theirs() throws Exception {
        had.add(borrowed("reader", "usb", "tank"));
        had.add(borrowed("paper", "printer", "tank"));
        var one = file("one.txt", "x");
        sending().print(List.of(one), Map.of());
        assertThat(arrived).hasSize(1);
        assertThat(asked).as("borrowed by nobody and given back by nobody").containsOnly("devices {}");
        assertThat(prompts).isEmpty();
        answers = "hermod: the printer there did not take it\n";
        assertThatThrownBy(() -> sending().print(List.of(one), Map.of())).hasMessageContaining("the printer there did not take it");
        var s = sending();
        s.over();
        assertThat(asked).as("nor when it fails").noneMatch(a -> a.startsWith("use"));

        had.add(borrowed("paper", "printer", "north"));
        assertThatThrownBy(() -> sending().print(List.of(one), Map.of())).hasMessage("you have borrowed more than one; say which: --to paper --on tank, or --to paper --on north");
        answers = "ok\n";
        sending().print(List.of(one), Map.of("on", "north"));
        had.clear();
        var elsewhere = borrowed("paper", "printer", "tank");
        elsewhere.remove("way");
        had.add(elsewhere);
        assertThatThrownBy(() -> sending().print(List.of(one), Map.of())).hasMessage("you have borrowed paper from another account of this machine, and only that one can use it");
    }

    @Test
    void it_goes_back_also_when_it_fails_and_whatever_the_other_machine_says_is_shown_only_if_it_is_letters() throws Exception {
        var one = file("one.txt", "x");
        answers = "hermod: that is more than a printer here takes at once\n";
        assertThatThrownBy(() -> sending().print(List.of(one), Map.of())).hasMessage(one + " was not printed: that is more than a printer here takes at once");
        assertThat(asked).contains(GIVEN_BACK);
        for (var strange : List.of("", "ok\u001b[2J", "\u00e4", "ok\nok", "a\u0007")) {
            asked.clear();
            answers = strange;
            assertThatThrownBy(() -> sending().print(List.of(one), Map.of())).as(strange).hasMessage(one + ": it is not known whether it was printed. tank said nothing of it");
            assertThat(asked).contains(GIVEN_BACK);
        }
        answers = "x".repeat(5000);
        assertThatThrownBy(() -> sending().print(List.of(one), Map.of())).as("no more of it is read").satisfies(e -> assertThat(e.getMessage()).hasSizeLessThan(one.length() + 330));
    }

    @Test
    void a_kind_that_this_version_does_not_know_is_not_sent_and_what_was_borrowed_goes_back() throws Exception {
        takes = "opus";
        assertThatThrownBy(() -> sending().print(List.of(file("one.txt", "x")), Map.of())).hasMessage("this version cannot send what that device takes");
        assertThat(arrived).isEmpty();
        assertThat(asked).contains(GIVEN_BACK);
    }

    @Test
    void when_somebody_ends_the_command_what_it_borrowed_goes_back_also_in_the_middle_of_borrowing() throws Exception {
        // In the middle of sending: what still runs for it is stopped.
        takes = "pcm";
        stand("ffmpeg", "exec sleep 30\n");
        var s = sending();
        var one = file("one.ogg", "x");
        var playing = CompletableFuture.supplyAsync(() -> { try { s.play(one, Map.of()); return "ended"; } catch (Exception e) { return e.getMessage(); } });
        assertThat(DevicesRig.soon(() -> Files.exists(ran))).isTrue();
        s.over();
        assertThat(asked).contains(GIVEN_BACK);
        assertThat(playing.get(20, TimeUnit.SECONDS)).isNotEqualTo("ended");
        assertThat(Collections.frequency(asked, GIVEN_BACK)).as("once").isEqualTo(1);

        // While the machine is still being asked: it waits for the answer, and gives it back.
        asked.clear();
        holdsUse = new CountDownLatch(1);
        var t = sending();
        var other = CompletableFuture.supplyAsync(() -> { try { t.play(one, Map.of()); return "ended"; } catch (Exception e) { return e.getMessage(); } });
        assertThat(DevicesRig.soon(() -> asked.stream().anyMatch(a -> a.startsWith("use")))).isTrue();
        var over = CompletableFuture.runAsync(t::over);
        Thread.sleep(200);
        assertThat(over).isNotDone();
        holdsUse.countDown();
        over.get(20, TimeUnit.SECONDS);
        assertThat(asked).contains(GIVEN_BACK);
        other.get(20, TimeUnit.SECONDS);

        // And after it was ended nothing more is borrowed.
        asked.clear();
        assertThatThrownBy(() -> t.play(one, Map.of())).hasMessage("stopped here");
        assertThat(asked).noneMatch(a -> a.startsWith("use"));
    }

    @Test
    void one_that_is_in_use_is_said_to_be_and_nothing_goes_back_that_was_not_borrowed() throws Exception {
        useRefuses = new IllegalArgumentException("it is in use");
        assertThatThrownBy(() -> sending().print(List.of(file("one.txt", "x")), Map.of())).hasMessage("it is in use");
        assertThat(asked).doesNotContain(GIVEN_BACK);
    }

    @Test
    void files_are_looked_at_before_anything_is_borrowed() throws Exception {
        var large = dir.resolve("large");
        try (var f = new java.io.RandomAccessFile(large.toFile(), "rw")) { f.setLength(Sending.MOST + 1); }
        var good = file("one.txt", "x");
        assertThatThrownBy(() -> sending().print(List.of(good, large.toString()), Map.of())).hasMessage(large + " is more than a printer takes at once, which is 100 MB");
        assertThatThrownBy(() -> sending().print(List.of(good, dir + "/none"), Map.of())).hasMessage("there is no file " + dir + "/none");
        assertThatThrownBy(() -> sending().print(List.of(file("empty", "")), Map.of())).hasMessageStartingWith("there is nothing in ");
        assertThatThrownBy(() -> sending().play(dir.toString(), Map.of())).hasMessage(dir + " is not a file that you can read");
        assertThat(asked).isEmpty();
    }

    @Test
    void sound_is_made_by_ffmpeg_with_the_file_as_one_word_and_what_plays_here_by_pw_cat() throws Exception {
        takes = "pcm";
        var f = file("a song; $(reboot).ogg", "x");
        sending().play(f, Map.of());
        assertThat(Files.readAllLines(ran)).containsExactlyElementsOf(words(List.of("ffmpeg", "-loglevel", "error"), ONLY, List.of("-i", f, "-vn", "-f", "s16le", "-ar", "48000", "-ac", "2", "-")));
        assertThat(arrived.get(0)).asString(StandardCharsets.UTF_8).isEqualTo("made by ffmpeg");
        assertThat(asked).contains(GIVEN_BACK);
        Files.delete(ran);
        sending().playWhatPlaysHere(Map.of());
        assertThat(Files.readAllLines(ran)).containsExactly("pw-cat", "--record", "--raw", "--format", "s16", "--rate", "48000", "--channels", "2", "-P", "{ stream.capture.sink = true }", "-");
        assertThat(arrived.get(1)).asString(StandardCharsets.UTF_8).isEqualTo("what plays here");
    }

    @Test
    void a_picture_is_made_by_ffmpeg_and_a_file_without_one_is_refused() throws Exception {
        takes = "mpegts";
        var f = file("film.mkv", "x");
        sending().show(f, Map.of());
        var words = words(List.of("ffprobe", "-v", "error"), ONLY, List.of("-select_streams", "V:0", "-show_entries", "stream=codec_type", "-of", "csv=p=0", "-i", f, "ffmpeg", "-loglevel", "error"), ONLY, List.of("-i", f), H264);
        assertThat(Files.readAllLines(ran)).containsExactlyElementsOf(words);
        assertThat(arrived.get(0)).asString(StandardCharsets.UTF_8).isEqualTo("made by ffmpeg");
        stand("ffprobe", "true\n");
        asked.clear();
        assertThatThrownBy(() -> sending().show(f, Map.of())).hasMessage("there is no video in " + f + ". To play the sound of a file: hermod play");
        assertThat(asked).isEmpty();
    }

    @Test
    void this_screen_is_sent_where_it_is_one_of_x11_and_under_wayland_that_is_said() throws Exception {
        takes = "mpegts";
        assertThatThrownBy(() -> sending().showThisScreen(Map.of())).hasMessageStartingWith("there is no screen here that can be sent");
        env.put("DISPLAY", ":0");
        sending().showThisScreen(Map.of());
        var words = new ArrayList<>(List.of("ffmpeg", "-loglevel", "error", "-f", "x11grab", "-framerate", "25", "-i", ":0"));
        words.addAll(H264);
        assertThat(Files.readAllLines(ran)).containsExactlyElementsOf(words);
        env.put("DISPLAY", "-y");
        assertThatThrownBy(() -> sending().showThisScreen(Map.of())).hasMessageStartingWith("there is no screen here that can be sent");
        env.put("DISPLAY", ":0");
        env.put("WAYLAND_DISPLAY", "wayland-0");
        assertThatThrownBy(() -> sending().showThisScreen(Map.of())).hasMessageStartingWith("this version cannot send a Wayland screen");
    }

    @Test
    void a_name_that_begins_with_a_dash_is_a_file_and_no_option() {
        assertThat(Sending.named("-y.mkv")).isEqualTo("./-y.mkv");
        assertThat(Sending.named("--help")).isEqualTo("./--help");
        assertThat(Sending.named("concat:a.mp3")).as("nor an address").isEqualTo("./concat:a.mp3");
        assertThat(Sending.named("film.mkv")).isEqualTo("film.mkv");
        assertThat(Sending.named("/home/kim/a:b.mkv")).isEqualTo("/home/kim/a:b.mkv");
    }

    @Test
    void a_file_in_this_folder_whose_name_begins_with_a_dash_reaches_every_program_as_a_file() throws Exception {
        var f = Path.of("-hermod-test-" + ProcessHandle.current().pid() + ".mkv"); // where the tests run: there a name has no folder before it
        Files.writeString(f, "x");
        try {
            takes = "pcm";
            sending().play(f.toString(), Map.of());
            takes = "mpegts";
            sending().show(f.toString(), Map.of());
        } finally {
            Files.delete(f);
        }
        assertThat(Files.readAllLines(ran)).contains("./" + f).doesNotContain(f.toString());
    }

    @Test
    void a_program_that_is_not_here_is_named_before_anything_is_borrowed() throws Exception {
        var f = file("a.ogg", "x");
        for (var p : List.of("ffmpeg", "pw-cat", "ffprobe")) Files.delete(bin.resolve(p));
        env.put("DISPLAY", ":0");
        assertThatThrownBy(() -> sending().play(f, Map.of())).hasMessage("this needs ffmpeg, which is not on this machine. On Debian and Ubuntu: sudo apt install ffmpeg");
        assertThatThrownBy(() -> sending().show(f, Map.of())).hasMessageStartingWith("this needs ffmpeg");
        assertThatThrownBy(() -> sending().showThisScreen(Map.of())).hasMessageStartingWith("this needs ffmpeg");
        assertThatThrownBy(() -> sending().playWhatPlaysHere(Map.of())).hasMessage("this needs pw-cat, which is not on this machine. On Debian and Ubuntu: sudo apt install pipewire-bin");
        assertThat(asked).isEmpty();
    }

    @Test
    void when_the_other_end_hangs_up_it_stops_and_says_so() throws Exception {
        takes = "pcm";
        answers = "";
        hangsUpAfter = 100_000;
        stand("ffmpeg", "exec cat /dev/zero\n");
        assertThatThrownBy(() -> sending().play(file("a.ogg", "x"), Map.of())).hasMessageStartingWith("the connection ended before all of it was sent").hasMessageEndingWith("or it could not be played there");
        assertThat(asked).contains(GIVEN_BACK);
    }

    @Test
    void whoever_waits_long_for_the_machine_that_lends_is_told_once_why_that_may_be_and_nobody_else_is() throws Exception {
        long usual = Sending.waitsFor;
        try {
            Sending.waitsFor = 150;
            sending().print(List.of(file("quick.txt", "x")), Map.of());
            Thread.sleep(400);
            assertThat(said).as("answered at once, nothing is said of waiting").noneMatch(l -> l.contains("waiting"));
            holdsUse = new CountDownLatch(1);
            var slow = CompletableFuture.runAsync(() -> { try { sending().print(List.of(file("slow.txt", "x")), Map.of()); } catch (Exception e) { throw new IllegalStateException(e); } });
            assertThat(DevicesRig.soon(() -> said.contains(Sending.WAITS))).isTrue();
            Thread.sleep(400);
            holdsUse.countDown();
            slow.get(20, TimeUnit.SECONDS);
            assertThat(Collections.frequency(said, Sending.WAITS)).as("once").isEqualTo(1);
            assertThat(Sending.WAITS).contains("half a minute").contains("goes on by itself");
        } finally {
            Sending.waitsFor = usual;
        }
    }

    /** A short film is sent whole long before it is over: that all of it was sent does not say that it was seen. */
    @Test
    void when_all_of_it_was_sent_the_other_end_says_whether_it_came_to_its_end_and_silence_means_that_it_did_not() throws Exception {
        takes = "pcm";
        answers = ""; // as when the loan was ended over there: what played has nothing to say any more
        assertThatThrownBy(() -> sending().play(file("a.ogg", "x"), Map.of())).hasMessage("it ended there before it was over: somebody at that machine may have taken it back or logged out, or its time may be over");
        assertThat(asked).contains(GIVEN_BACK);
        asked.clear();
        answers = "hermod: somebody at that machine ended it\n";
        assertThatThrownBy(() -> sending().play(file("b.ogg", "x"), Map.of())).hasMessage("somebody at that machine ended it");
        assertThat(asked).contains(GIVEN_BACK);
        asked.clear();
        answers = "ok\n";
        sending().play(file("c.ogg", "x"), Map.of());
        assertThat(asked).contains(GIVEN_BACK);
    }

    @Test
    void what_ffmpeg_says_of_their_file_is_passed_on_and_what_it_says_of_being_ended_by_them_is_not() throws Exception {
        takes = "pcm";
        var heard = Collections.synchronizedList(new ArrayList<String>());
        stand("ffmpeg", "echo 'a.ogg: Invalid data found' >&2\nexit 1\n");
        var first = sending();
        first.theirs = heard::add;
        assertThatThrownBy(() -> first.play(file("a.ogg", "x"), Map.of())).hasMessage("ffmpeg could not go on to the end");
        assertThat(DevicesRig.soon(() -> heard.contains("a.ogg: Invalid data found"))).isTrue();
        heard.clear();
        // Ended by whoever sent it: what ffmpeg says of that is nothing that they need to read.
        var began = dir.resolve("began");
        var done = dir.resolve("said-it");
        stand("ffmpeg", "trap 'echo \"Immediate exit requested\" >&2; : > \"" + done + "\"; exit 255' TERM\n: > '" + began + "'\ncat /dev/zero &\nwait\n");
        var second = sending();
        second.theirs = heard::add;
        var runs = Thread.ofVirtual().start(() -> { try { second.play(file("b.ogg", "x"), Map.of()); } catch (Exception ended) { /* by them */ } });
        assertThat(DevicesRig.soon(() -> Files.exists(began))).isTrue();
        second.over();
        assertThat(runs.join(java.time.Duration.ofSeconds(30))).isTrue();
        assertThat(DevicesRig.soon(() -> Files.exists(done))).as("it did say so").isTrue();
        Thread.sleep(300); // for what it said to have been read
        assertThat(heard).isEmpty();
    }

    @Test
    void the_commands_are_read_as_typed_and_the_help_has_them() {
        var words = new ArrayList<String>();
        var options = new TreeMap<String, String>();
        Hermod.read(List.of("play", "--what-plays-here", "--to", "sound", "--on", "tank"), words, options);
        assertThat(words).containsExactly("play");
        assertThat(options).containsEntry("what-plays-here", "yes").containsEntry("to", "sound").containsEntry("on", "tank");
        options.clear();
        Hermod.read(List.of("show", "--this-screen", "--on", "tank"), words, options);
        assertThat(options).containsEntry("this-screen", "yes").containsEntry("on", "tank");
        assertThat(Hermod.HELP).contains("hermod print <file>...").contains("hermod play <file>").contains("hermod show <file>").contains("--what-plays-here").contains("--this-screen")
            .contains("hermod lend <machine> printer <queue>").contains("hermod lend <machine> speakers").contains("hermod lend <machine> screen");
    }

    @Test
    void a_command_waits_until_another_of_the_same_person_is_done_with_that_device_and_neither_cuts_the_other_off() throws Exception {
        var one = file("one.txt", "x");
        var begun = new CountDownLatch(1);
        var goesOn = new CountDownLatch(1);
        // The first has borrowed it and is sending; what it borrowed is there for whoever looks.
        var first = new Sending((what, args) -> {
            if (what.equals("use") && !args.containsKey("stop")) {
                begun.countDown();
                try { goesOn.await(30, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            return ask(what, args);
        }, q -> "1111", said::add, env);
        var a = CompletableFuture.supplyAsync(() -> { try { first.print(List.of(one), Map.of()); return "printed"; } catch (Exception e) { return e.getMessage(); } });
        assertThat(begun.await(20, TimeUnit.SECONDS)).isTrue();
        var b = CompletableFuture.supplyAsync(() -> { try { sending().print(List.of(one), Map.of()); return "printed"; } catch (Exception e) { return e.getMessage(); } });
        Thread.sleep(900);
        assertThat(b).isNotDone();
        assertThat(said).as("said once").containsExactly("another command of yours sends to paper of tank now; this one waits until it is done");
        assertThat(asked).noneMatch(x -> x.startsWith("use"));

        var never = sending();
        never.patience = java.time.Duration.ofMillis(300);
        assertThatThrownBy(() -> never.print(List.of(one), Map.of())).hasMessage("another command of yours still sends to paper of tank; nothing was sent");

        goesOn.countDown();
        assertThat(a.get(20, TimeUnit.SECONDS)).isEqualTo("printed");
        assertThat(b.get(20, TimeUnit.SECONDS)).isEqualTo("printed");
        assertThat(asked.stream().filter(x -> x.startsWith("use")).map(x -> x.contains("stop") ? "back" : "borrowed")).as("one after the other").containsExactly("borrowed", "back", "borrowed", "back");
        assertThat(new Sending((w, q) -> null, q -> "", said::add, env).patience).isEqualTo(java.time.Duration.ofMinutes(10));
    }

    @Test
    void where_that_was_another_commands_loan_and_has_gone_back_by_then_it_borrows_its_own() throws Exception {
        had.add(borrowed("paper", "printer", "tank"));
        var looks = new java.util.concurrent.atomic.AtomicInteger();
        new Sending((what, args) -> { if (what.equals("devices") && looks.incrementAndGet() == 2) had.clear(); return ask(what, args); }, q -> { prompts.add(q); return "1111"; }, said::add, env)
            .print(List.of(file("one.txt", "x")), Map.of());
        assertThat(asked).contains("use {for=30, machine=tank, name=paper, pin=1111}", GIVEN_BACK);
        assertThat(prompts).hasSize(1);
    }

    @Test
    void the_locks_lie_in_a_folder_that_is_the_persons_alone() throws Exception {
        sending().print(List.of(file("one.txt", "x")), Map.of());
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("hermod")))).isEqualTo("rwx------");
        env.remove("XDG_RUNTIME_DIR");
        env.put("HOME", dir.resolve("home").toString());
        sending().print(List.of(file("one.txt", "x")), Map.of());
        assertThat(dir.resolve("home/.cache/hermod/paper_tank.lock")).exists();
    }

    @Test
    void each_command_takes_its_own_word_for_what_is_here_and_shows_how_it_is_typed_for_the_others() {
        for (var no : List.of(List.of("show", "--what-plays-here"), List.of("play", "--this-screen"), List.of("play", "--what-plays-here", "--this-screen"), List.of("show", "film.mkv", "--what-plays-here"),
                List.of("print", "--this-screen", "a.txt"), List.of("print", "a.txt", "--what-plays-here"), List.of("show", "film.mkv", "--this-screen"))) {
            assertThatThrownBy(() -> Hermod.run(no)).as(String.join(" ", no)).hasMessageStartingWith("hermod " + no.get(0) + " <file>");
        }
    }

    @Test
    void root_sends_nothing() {
        var before = System.getProperty("user.name");
        try {
            System.setProperty("user.name", "root");
            for (var what : List.of(List.of("print", "a.txt"), List.of("play", "a.ogg"), List.of("show", "--this-screen"))) {
                assertThatThrownBy(() -> Hermod.run(what)).as(what.get(0)).hasMessage("root borrows nothing: ask as yourself, without sudo");
            }
        } finally {
            System.setProperty("user.name", before);
        }
    }

    // ── with the real ffmpeg of this machine, on files made here; nothing is played ──

    private void real(String... words) throws Exception {
        var p = new ProcessBuilder(words).directory(dir.toFile()).redirectInput(new java.io.File("/dev/null")).redirectErrorStream(true).start();
        var out = Ends.said(p, 30);
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(p.exitValue()).as(out).isZero();
    }

    @Test
    void with_the_real_one_films_and_music_are_taken_and_a_file_that_is_a_list_of_others_is_not() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isExecutable(Path.of("/usr/bin/ffmpeg")) && Files.isExecutable(Path.of("/usr/bin/ffprobe")) && System.getenv("HERMOD_TEST_MPV") != null, "HERMOD_TEST_MPV is not set, or ffmpeg is not here");
        env.put("PATH", "/usr/bin");
        // An odd width and an odd height: the codec that a screen takes knows neither.
        real("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc=duration=0.5:size=127x95:rate=10", "-f", "lavfi", "-i", "sine=duration=0.5", "-c:v", "mpeg4", "-c:a", "aac", "film.mp4");
        real("ffmpeg", "-y", "-loglevel", "error", "-i", "film.mp4", "-c", "copy", "film.mkv");
        for (var music : List.of("a.mp3", "a.flac", "a.wav")) real("ffmpeg", "-y", "-loglevel", "error", "-i", "film.mp4", "-vn", music);
        Files.writeString(dir.resolve("holiday.mp4"), "ffconcat version 1.0\nfile film.mp4\n");
        Files.writeString(dir.resolve("list.m3u8"), "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:1,\n" + dir.resolve("film.ts") + "\n#EXT-X-ENDLIST\n");
        real("ffmpeg", "-y", "-loglevel", "error", "-i", "film.mp4", "-c:v", "libx264", "-vf", "scale=128:96", "-f", "mpegts", "film.ts");

        takes = "mpegts";
        for (var film : List.of("film.mp4", "film.mkv")) {
            arrived.clear();
            sending().show(dir.resolve(film).toString(), Map.of());
            assertThat(arrived.get(0).length).as(film).isGreaterThan(5_000);
            Files.write(dir.resolve("sent.ts"), arrived.get(0));
            var p = new ProcessBuilder("/usr/bin/ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=codec_name,width,height", "-of", "csv=p=0", dir.resolve("sent.ts").toString()).start();
            assertThat(Ends.said(p, 30).lines().findFirst().orElse("")).as(film).startsWith("h264,126,94");
        }
        takes = "pcm";
        for (var music : List.of("a.mp3", "a.flac", "a.wav", "film.mkv")) {
            arrived.clear();
            sending().play(dir.resolve(music).toString(), Map.of());
            assertThat(arrived.get(0).length).as(music).isGreaterThan(80_000); // half a second of raw sound
        }
        for (var list : List.of("holiday.mp4", "list.m3u8")) {
            arrived.clear();
            assertThatThrownBy(() -> sending().show(dir.resolve(list).toString(), Map.of())).as(list).hasMessageStartingWith("there is no video in ");
            assertThatThrownBy(() -> sending().play(dir.resolve(list).toString(), Map.of())).as(list).hasMessage("ffmpeg could not go on to the end");
            assertThat(arrived).as("nothing of another file was sent").allMatch(b -> b.length == 0);
        }
    }
}
