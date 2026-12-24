package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A printer is lent by the service itself: something listens for the loan, in a folder that is the service's alone, and
 * starts one command with fixed words and the name of the queue. Speakers and a screen are lent by the helper as root,
 * which is handed a name and nothing else, and whose words never reach another machine as something else. With a real
 * socat ({@code HERMOD_TEST_SOCAT}) a document goes the whole way, and the word of a slow printer comes back.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatCarriesAPrinterSpeakersOrAScreenStartsOnlyFixedWordsTest {

    private static final Home.SharedDevice PAPER = new Home.SharedDevice("paper", "printer", "queue_1", "10.0.0.5", 22900);
    private static final Home.SharedDevice SOUND = new Home.SharedDevice("sound", "speakers", "", "10.0.0.5", 22901);
    private static final Home.SharedDevice TV = new Home.SharedDevice("tv", "screen", "", "10.0.0.5", 22902);

    @TempDir Path dir;
    private final PretendWay way = new PretendWay();
    private final List<String> asked = new ArrayList<>();
    private String answer = "ok";

    @AfterEach
    void stop() { way.close(); }

    private PrinterCarrier printer() { return new PrinterCarrier(dir.resolve("printing"), () -> Path.of("/opt/hermod/carry.sh"), way::pipes, () -> LetIn.HERE); }

    private SeatCarrier seat() { return new SeatCarrier(line -> { asked.add(line); return answer; }, () -> LetIn.HERE); }

    // ── a printer ──

    @Test
    void a_printer_is_lent_at_a_socket_of_the_services_own_behind_which_one_command_prints_to_that_queue() throws Exception {
        way.makesSockets = true;
        var carrier = printer();
        var lent = carrier.lend(PAPER);
        var folder = lent.socket().getParent();
        assertThat(way.started).hasSize(1);
        assertThat(way.started.get(0).words()).containsExactly("/usr/bin/socat", "-t", "600", "UNIX-LISTEN:" + folder + "/in,mode=600,unlink-early,fork,max-children=4",
            "EXEC:/bin/sh /opt/hermod/carry.sh print queue_1 " + folder);
        assertThat(folder.getParent()).isEqualTo(dir.resolve("printing"));
        assertThat(Files.getPosixFilePermissions(folder)).as("what arrives is the service's alone").isEqualTo(PosixFilePermissions.fromString("rwx------"));
        assertThat(lent.once()).isFalse();
        assertThat(lent.told()).as("the borrower is told what it takes, and not which printer it is").isEqualTo(Map.of("takes", "document"));

        assertThat(carrier.documents(PAPER)).isZero();
        Files.writeString(folder.resolve("count"), "\n\n\n");
        assertThat(carrier.documents(PAPER)).isEqualTo(3);
        carrier.takeBack(PAPER);
        assertThat(way.anyRuns()).isFalse();
        assertThat(folder).doesNotExist();
        assertThat(carrier.documents(PAPER)).isZero();
        carrier.takeBack(PAPER); // and again, with nothing lent
    }

    @Test
    void a_queue_that_is_no_name_is_not_lent_and_what_does_not_begin_leaves_nothing() throws Exception {
        for (var no : List.of("", "a b", "q,exec=sh", "$(reboot)", "a.b", "x".repeat(65))) {
            assertThatThrownBy(() -> printer().lend(new Home.SharedDevice("paper", "printer", no, "10.0.0.5", 22900))).as(no).hasMessage(PrinterCarrier.WHICH_QUEUE);
        }
        assertThat(way.started).isEmpty();
        assertThatThrownBy(() -> printer().lend(PAPER)).as("no socket comes").hasMessage("what takes a document for the printer did not start");
        assertThat(way.anyRuns()).isFalse();
        assertThat(LendingDesk.empty(dir.resolve("printing"))).isTrue();
        way.fails = "UNIX-LISTEN";
        assertThatThrownBy(() -> printer().lend(PAPER)).isInstanceOf(IOException.class);
        assertThat(LendingDesk.empty(dir.resolve("printing"))).isTrue();
        // What a service that ended in the middle left of somebody's document is not kept.
        Files.writeString(Files.createDirectories(dir.resolve("printing/loan1")).resolve("document.x"), "secret");
        printer();
        assertThat(LendingDesk.empty(dir.resolve("printing"))).isTrue();
    }

    @Test
    void a_word_that_socat_would_take_apart_is_no_word_of_a_command() {
        for (var no : List.of("a b", "a,b", "a:b", "a\"b", "", "a;b", "$x")) {
            assertThatThrownBy(() -> Pipes.listening(Path.of("/usr/bin/socat"), Path.of("/run/in"), 4, List.of("/bin/sh", no))).as(no).hasMessage("that cannot be a word of a command here");
        }
    }

    @Test
    void a_printer_that_is_taken_back_stops_before_the_way_does_so_that_half_a_document_is_not_taken_for_all_of_it() throws Exception {
        try (var d = new LendingDesk(dir.resolve("desk"))) {
            d.share("paper", "printer", "22901");
            d.allow("Kim", "desk/paper");
            d.desk.program.carriers.put("printer", d.carrier);
            d.carrier.lends = Devices.Carrier.Lent.atSocket(Path.of("/run/x/in"), false, Map.of("takes", "document"));
            d.desk.says("kid", "use", "name", "paper", "pin", "1111");
            var lending = d.way.last(true).process();
            d.carrier.holdsTakeBack = new java.util.concurrent.CountDownLatch(1);
            var ending = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return d.desk.program.devices().close("printer:paper", d.kim).toString(); } catch (IOException e) { return e.getMessage(); } });
            assertThat(d.carrier.takeBackReached.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(lending.isAlive()).as("the way still stands while the printer is stopped").isTrue();
            d.carrier.holdsTakeBack.countDown();
            ending.get(20, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(lending.isAlive()).as("and ends then").isFalse();
        }
    }

    // ── speakers and a screen ──

    @Test
    void speakers_and_a_screen_are_asked_for_by_their_name_alone() throws Exception {
        answer = "/run/hermod-seats/sound/in";
        var lent = seat().lend(SOUND);
        assertThat(lent.socket()).isEqualTo(Path.of("/run/hermod-seats/sound/in"));
        assertThat(lent.once()).isFalse();
        assertThat(lent.told()).isEqualTo(Map.of("takes", "pcm"));
        assertThat(seat().lend(TV).told()).isEqualTo(Map.of("takes", "mpegts"));
        answer = "ok";
        seat().takeBack(SOUND);
        seat().leftOver(TV);
        assertThat(asked).containsExactly("seat-lend sound", "seat-lend tv", "seat-back sound", "seat-back tv");
        assertThatThrownBy(() -> seat().lend(new Home.SharedDevice("a b", "speakers", "", "10.0.0.5", 22901))).isInstanceOf(IllegalArgumentException.class);
        assertThat(asked).hasSize(4);
    }

    @Test
    void a_refusal_of_the_helper_is_one_and_a_strange_answer_is_not_passed_on() {
        answer = "hermod: nobody is logged in at this machine, and its screen and its sound are theirs";
        assertThatThrownBy(() -> seat().lend(TV)).isInstanceOf(IllegalArgumentException.class).hasMessage(answer.substring(8));
        assertThatThrownBy(() -> seat().takeBack(TV)).as("what was not ended counts as lent").isInstanceOf(IllegalStateException.class);
        for (var said : List.of("", "ok", "run/in", "/run/x;reboot", "/run/x extra", "/run/x,fork")) {
            answer = said;
            assertThatThrownBy(() -> seat().lend(TV)).as(said).isInstanceOf(IOException.class).hasMessage(UsbCarrier.STRANGE);
        }
    }

    @Test
    void why_nothing_could_be_shown_is_for_whoever_runs_the_machine_and_not_for_whoever_asked() throws Exception {
        try (var d = new LendingDesk(dir.resolve("desk"))) {
            d.share("tv", "screen", "22902");
            d.allow("Kim", "desk/tv");
            d.desk.program.letIn = new LetIn(Path.of("/bin/sh"), c -> true);
            d.desk.program.devicesHelper = line -> line.startsWith("seat-back ") ? "ok" : "hermod: nobody is logged in at this machine, and its screen and its sound are theirs";
            assertThatThrownBy(() -> d.desk.says("kid", "use", "name", "tv", "pin", "1111")).hasMessageContaining("this device cannot be lent now").satisfies(e -> assertThat(e.getMessage()).doesNotContain("logged"));
            assertThat(d.desk.program.devices().lent()).isEmpty();
        }
    }

    // ── with a real socat ──

    private static int free() throws IOException { try (var s = new java.net.ServerSocket(0)) { return s.getLocalPort(); } }

    /** The whole way of a loan on one machine: the end that borrows, the end that lends, and what listens for the device. */
    @Test
    void through_a_real_one_a_document_arrives_whole_and_the_word_of_a_slow_printer_comes_back() throws Exception {
        var where = System.getenv("HERMOD_TEST_SOCAT");
        Assumptions.assumeTrue(where != null && Files.isExecutable(Path.of(where)), "HERMOD_TEST_SOCAT is not set");
        var pipes = new Pipes(Path.of(where), Pipes.REAL);
        // In the place of carry.sh: it takes longer to answer than socat waits by itself, and says what it was started with.
        var carry = Files.writeString(dir.resolve("carry.sh"), "n=$(wc -c)\nsleep 1.5\necho >> \"$3/count\"\necho \"ok $1 $2 $n\"\n");
        var carrier = new PrinterCarrier(dir.resolve("printing"), () -> carry, () -> pipes, () -> LetIn.HERE);
        var lender = LoanKeys.make(dir.resolve("lender"), "127.0.0.1");
        var borrower = LoanKeys.make(dir.resolve("borrower"), "").trusting(lender.shown());
        lender.trusting(borrower.shown());
        int port = free();
        var at = Files.createDirectory(dir.resolve("reached")).resolve("way");
        Process a = null, b = null;
        try {
            var lent = carrier.lend(PAPER);
            assertThat(Files.getPosixFilePermissions(lent.socket())).isEqualTo(PosixFilePermissions.fromString("rw-------"));
            a = pipes.lend(lender, "127.0.0.1", port, lent);
            b = pipes.borrow(borrower, "127.0.0.1", port, false, at);
            assertThat(LetIn.listens(at, b)).isTrue();
            var said = "";
            for (int i = 0; i < 100 && said.isEmpty(); i++) { // until the lending end listens too
                try (var c = SocketChannel.open(StandardProtocolFamily.UNIX)) {
                    c.connect(UnixDomainSocketAddress.of(at));
                    for (var all = ByteBuffer.allocate(3_000_000); all.hasRemaining(); ) c.write(all);
                    c.shutdownOutput();
                    var back = ByteBuffer.allocate(100);
                    while (c.read(back) >= 0) { }
                    said = new String(back.array(), 0, back.position(), StandardCharsets.UTF_8).strip();
                } catch (IOException notYet) { Thread.sleep(50); }
            }
            assertThat(said).isEqualTo("ok print queue_1 3000000");
            assertThat(carrier.documents(PAPER)).isGreaterThanOrEqualTo(1);
        } finally {
            Pipes.stop(a);
            Pipes.stop(b);
            carrier.takeBack(PAPER);
        }
        assertThat(LendingDesk.empty(dir.resolve("printing"))).isTrue();
    }

    @Test
    void through_real_ones_a_sender_that_ends_in_the_middle_has_nothing_printed_and_a_refusal_comes_back_whole() throws Exception {
        var where = System.getenv("HERMOD_TEST_SOCAT");
        Assumptions.assumeTrue(where != null && Files.isExecutable(Path.of(where)), "HERMOD_TEST_SOCAT is not set");
        DevicesRig.assumeItCanRun();
        var pipes = new Pipes(Path.of(where), Pipes.REAL);
        // The real carry.sh, in a space of its own where it takes a stand-in for lp and a smaller limit.
        var lp = Files.writeString(dir.resolve("lp"), "#!/bin/sh\nfor last; do :; done\nwc -c < \"$last\" >> '" + dir.resolve("printed") + "'\n");
        Files.setPosixFilePermissions(lp, PosixFilePermissions.fromString("rwxr-xr-x"));
        var carry = Files.writeString(dir.resolve("carry.sh"), "HERMOD_LP='" + lp + "' HERMOD_MOST=2500000 HERMOD_LEAST=1 exec unshare -r /bin/sh '" + Path.of("src/main/dist/carry.sh").toAbsolutePath() + "' \"$@\"\n");
        var carrier = new PrinterCarrier(dir.resolve("printing"), () -> carry, () -> pipes, () -> LetIn.HERE);
        var lender = LoanKeys.make(dir.resolve("lender"), "127.0.0.1");
        var borrower = LoanKeys.make(dir.resolve("borrower"), "").trusting(lender.shown());
        lender.trusting(borrower.shown());
        int port = free();
        var at = Files.createDirectory(dir.resolve("reached")).resolve("way");
        Process a = null, b = null;
        try {
            var lent = carrier.lend(PAPER);
            a = pipes.lend(lender, "127.0.0.1", port, lent);
            b = pipes.borrow(borrower, "127.0.0.1", port, false, at);
            assertThat(LetIn.listens(at, b)).isTrue();
            var said = "";
            for (int i = 0; i < 100 && said.isEmpty(); i++) { said = sent(at, "5\nhello", 0); if (said.isEmpty()) Thread.sleep(50); }
            assertThat(said).isEqualTo("ok");
            assertThat(dir.resolve("printed")).content().isEqualTo("5\n");

            assertThat(sent(at, "3000000\n", 3_000_000)).as("why not comes back also where all of it was still on its way").isEqualTo("hermod: that is more than a printer here takes at once");

            // The sender is gone in the middle; and then the borrowing end itself is stopped in the middle.
            try (var c = SocketChannel.open(StandardProtocolFamily.UNIX)) {
                c.connect(UnixDomainSocketAddress.of(at));
                for (var some = ByteBuffer.wrap(("2000000\n" + "x".repeat(400_000)).getBytes(StandardCharsets.UTF_8)); some.hasRemaining(); ) c.write(some);
            }
            try (var c = SocketChannel.open(StandardProtocolFamily.UNIX)) {
                c.connect(UnixDomainSocketAddress.of(at));
                for (var some = ByteBuffer.wrap(("2000000\n" + "x".repeat(400_000)).getBytes(StandardCharsets.UTF_8)); some.hasRemaining(); ) c.write(some);
                Thread.sleep(300);
                Pipes.stop(b);
                Thread.sleep(1500);
            }
            assertThat(dir.resolve("printed")).as("half a document is not printed").content().isEqualTo("5\n");
            assertThat(carrier.documents(PAPER)).isEqualTo(1);
        } finally {
            Pipes.stop(a);
            Pipes.stop(b);
            carrier.takeBack(PAPER);
        }
    }

    /** Sends this, and so many bytes more, and what comes back once it has said all. */
    private static String sent(Path at, String first, int more) {
        try (var c = SocketChannel.open(StandardProtocolFamily.UNIX)) {
            c.connect(UnixDomainSocketAddress.of(at));
            c.write(ByteBuffer.wrap(first.getBytes(StandardCharsets.UTF_8)));
            for (var all = ByteBuffer.allocate(more); all.hasRemaining(); ) c.write(all);
            c.shutdownOutput();
            var back = ByteBuffer.allocate(300);
            while (c.read(back) >= 0) { }
            return new String(back.array(), 0, back.position(), StandardCharsets.UTF_8).strip();
        } catch (IOException notYet) { return ""; }
    }

    @Test
    void through_a_real_one_what_hands_a_document_to_the_printer_ends_when_the_loan_does() throws Exception {
        var where = System.getenv("HERMOD_TEST_SOCAT");
        Assumptions.assumeTrue(where != null && Files.isExecutable(Path.of(where)), "HERMOD_TEST_SOCAT is not set");
        DevicesRig.assumeItCanRun();
        var pipes = new Pipes(Path.of(where), Pipes.REAL);
        // A printer that takes its time: a shell with a child that sleeps, under the real timeout, started by the real carry.sh.
        var lp = Files.writeString(dir.resolve("lp"), "#!/bin/sh\n: > '" + dir.resolve("began") + "'\nn=0\nwhile [ $n -lt 20 ]; do sleep 1; n=$((n + 1)); done\n: > '" + dir.resolve("printed") + "'\n");
        Files.setPosixFilePermissions(lp, PosixFilePermissions.fromString("rwxr-xr-x"));
        var carry = Files.writeString(dir.resolve("carry.sh"), "HERMOD_LP='" + lp + "' HERMOD_LEAST=1 exec unshare -r /bin/sh '" + Path.of("src/main/dist/carry.sh").toAbsolutePath() + "' \"$@\"\n");
        var carrier = new PrinterCarrier(dir.resolve("printing"), () -> carry, () -> pipes, () -> LetIn.HERE);
        var lent = carrier.lend(PAPER);
        try (var c = SocketChannel.open(StandardProtocolFamily.UNIX)) {
            c.connect(UnixDomainSocketAddress.of(lent.socket()));
            c.write(ByteBuffer.wrap("5\nhello".getBytes(StandardCharsets.UTF_8)));
            c.shutdownOutput();
            assertThat(DevicesRig.soon(() -> Files.exists(dir.resolve("began")))).isTrue();
            assertThat(ofThisTest()).as("the script, timeout and the printer's program run").hasSizeGreaterThanOrEqualTo(3);
        } finally {
            carrier.takeBack(PAPER);
        }
        assertThat(DevicesRig.soon(() -> ofThisTest().isEmpty())).as("nothing of it is left").isTrue();
        assertThat(dir.resolve("printed")).doesNotExist();
        assertThat(LendingDesk.empty(dir.resolve("printing"))).isTrue();
    }

    /** Whatever runs on this machine with this test's folder in its words. */
    private List<String> ofThisTest() { return ProcessHandle.allProcesses().map(h -> h.info().commandLine().orElse("")).filter(l -> l.contains(dir.toString())).toList(); }
}
