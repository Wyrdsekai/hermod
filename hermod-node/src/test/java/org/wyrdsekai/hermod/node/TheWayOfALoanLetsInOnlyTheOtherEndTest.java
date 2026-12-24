package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A device that is lent is carried by a tool that asks nobody who they are (usbip, a sound server, a queue for a
 * printer). So what it says travels inside a connection of which each end has a key for this one loan and lets in the
 * certificate of the other end and no other. At the borrowing machine the way waits at a socket that only the service
 * can open, not at a port that every account there could reach. With a real socat ({@code HERMOD_TEST_SOCAT=<its
 * path>}) that is tried: what is sent arrives, somebody with another key, or with none, gets nothing, and a way that is
 * stopped ends what goes through it.
 */
class TheWayOfALoanLetsInOnlyTheOtherEndTest {

    @TempDir Path dir;

    private static X509Certificate read(Path file) throws Exception {
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(Files.readAllBytes(file)));
    }

    @Test
    void the_key_of_a_loan_is_for_the_service_alone_and_its_certificate_is_good_for_two_days_and_vouches_for_nothing_else() throws Exception {
        var keys = LoanKeys.make(dir.resolve("loans"), "10.0.0.2");

        assertThat(Files.getPosixFilePermissions(keys.key())).as("nobody else reads the key").containsExactlyInAnyOrder(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
        assertThat(Files.getPosixFilePermissions(keys.dir())).allMatch(p -> p.name().startsWith("OWNER_"));
        var c = read(keys.certificate());
        assertThat(Duration.between(Instant.now(), c.getNotAfter().toInstant())).isBetween(Duration.ofHours(47), Duration.ofHours(49));
        assertThat(c.getBasicConstraints()).as("it is no authority: nothing that it signed is let in").isEqualTo(-1);
        assertThat(c.getCriticalExtensionOIDs()).as("and it says so itself, in a way that may not be passed over").contains("2.5.29.19");
        assertThat(c.getSubjectAlternativeNames().toString()).as("it is for the address at which this end is reached").contains("10.0.0.2");
        assertThat(keys.shown()).startsWith("-----BEGIN CERTIFICATE-----").endsWith("-----END CERTIFICATE-----").doesNotContain("PRIVATE");

        keys.remove();
        assertThat(keys.dir()).as("and when the loan ends nothing of it is left").doesNotExist();
    }

    @Test
    void two_loans_have_two_keys() throws Exception {
        var one = LoanKeys.make(dir.resolve("loans"), "10.0.0.2");
        var two = LoanKeys.make(dir.resolve("loans"), "10.0.0.2");

        assertThat(one.shown()).isNotEqualTo(two.shown());
        assertThat(one.dir()).isNotEqualTo(two.dir());
    }

    @Test
    void only_one_certificate_and_nothing_else_is_taken_for_the_other_end() throws Exception {
        var mine = LoanKeys.make(dir.resolve("loans"), "");
        var theirs = LoanKeys.make(dir.resolve("loans"), "10.0.0.2");

        assertThat(mine.trusting(theirs.shown()).other()).content().contains("BEGIN CERTIFICATE");
        var key = Files.readString(theirs.key());
        for (var no : new String[]{"", "hello", key, theirs.shown() + "\n" + mine.shown(), theirs.shown() + "\n" + key, "x\n" + theirs.shown(),
            "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----", "-----BEGIN CERTIFICATE-----\n" + "A".repeat(LoanKeys.LARGEST) + "\n-----END CERTIFICATE-----",
            theirs.shown() + " ".repeat(LoanKeys.LARGEST)}) { // the last is a certificate, and far longer than one: it is not looked at
            assertThatThrownBy(() -> mine.trusting(no)).as(no.lines().findFirst().orElse("nothing")).isInstanceOf(IllegalArgumentException.class).hasMessage("that is not the certificate of the other end");
        }
        assertThatThrownBy(() -> mine.trusting(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void each_end_is_told_to_prove_itself_to_let_in_the_other_alone_and_to_speak_nothing_older() throws Exception {
        var lender = LoanKeys.make(dir.resolve("loans"), "10.0.0.2");
        var borrower = LoanKeys.make(dir.resolve("loans"), "").trusting(lender.shown());
        lender.trusting(borrower.shown());
        var socat = Path.of("/usr/bin/socat");

        var at = Pipes.lending(socat, lender, "10.0.0.2", 22900, 3240);
        assertThat(at.get(1)).startsWith("OPENSSL-LISTEN:22900,bind=10.0.0.2,").contains("cafile=" + lender.other()).contains("cert=" + lender.certificate()).contains("key=" + lender.key())
            .contains("verify=1").contains("openssl-min-proto-version=TLS1.3").contains("max-children=" + Pipes.AT_ONCE);
        assertThat(at.get(2)).as("the tool that carries the device is reached on this machine alone").isEqualTo("TCP:127.0.0.1:3240");

        var from = Pipes.borrowing(socat, borrower, "10.0.0.2", 22900, false);
        assertThat(from.get(1)).as("what uses the device finds it at a socket in the loan's own directory, which is for its owner alone")
            .isEqualTo("UNIX-LISTEN:" + borrower.dir().resolve("way") + ",mode=600,unlink-early,fork,max-children=" + Pipes.AT_ONCE);
        assertThat(String.join(" ", from)).as("and at no port of the machine").doesNotContain("TCP");
        assertThat(from.get(2)).startsWith("OPENSSL:10.0.0.2:22900,").contains("cafile=" + borrower.other()).contains("verify=1").contains("openssl-min-proto-version=TLS1.3");
        assertThat(Pipes.socket(borrower)).isEqualTo(borrower.dir().resolve("way"));

        var once = Pipes.borrowing(socat, borrower, "10.0.0.2", 22900, true);
        assertThat(once.get(1)).as("one connection, and it ends with it").isEqualTo("UNIX-LISTEN:" + borrower.dir().resolve("way") + ",mode=600,unlink-early");
    }

    @Test
    void a_device_that_answers_at_a_socket_is_reached_at_that_socket_and_at_no_port() throws Exception {
        var lender = LoanKeys.make(dir.resolve("loans"), "10.0.0.2");
        var socat = Path.of("/usr/bin/socat");
        var at = Pipes.lending(socat, lender, "10.0.0.2", 22900, Path.of("/run/hermod-devices/usbipd.sock"));
        assertThat(at.get(1)).startsWith("OPENSSL-LISTEN:22900,bind=10.0.0.2,").contains("verify=1");
        assertThat(at.get(2)).isEqualTo("UNIX-CONNECT:/run/hermod-devices/usbipd.sock");
        assertThat(String.join(" ", at)).doesNotContain("TCP:");
        // The path goes through what the files of the keys go through: nothing in it that socat would read as more.
        for (var no : List.of("/run/x,fork", "/run/x y", "/run/x:TCP:1.2.3.4:1", "/run/x!!", "relative/usbipd.sock")) {
            assertThatThrownBy(() -> Pipes.lending(socat, lender, "10.0.0.2", 22900, Path.of(no))).as(no).isInstanceOf(IllegalArgumentException.class);
        }
        // A carrier says one of the two, and a port that is one.
        var told = java.util.Map.of("busid", "3-3.5");
        assertThat(Devices.Carrier.Lent.atSocket(Path.of("/run/x.sock"), true, told).port()).isZero();
        assertThat(Devices.Carrier.Lent.atPort(3240, false, told).socket()).isNull();
        assertThatThrownBy(() -> new Devices.Carrier.Lent(0, null, false, told)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Devices.Carrier.Lent(3240, Path.of("/run/x.sock"), false, told)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Devices.Carrier.Lent.atPort(70000, false, told)).hasMessage("that is not a port");
    }

    @Test
    void nothing_gets_to_the_tool_that_is_more_than_an_address_and_a_number() throws Exception {
        var keys = LoanKeys.make(dir.resolve("loans"), "").trusting(LoanKeys.make(dir.resolve("loans"), "10.0.0.2").shown());
        var socat = Path.of("/usr/bin/socat");

        for (var no : List.of("10.0.0.2,verify=0", "10.0.0.2:22900", "10.0.0.2 x", "", "-h", "a,exec=sh", "[::1]", "tank!")) {
            assertThatThrownBy(() -> Pipes.borrowing(socat, keys, no, 22900, false)).as(no).hasMessage("that is not an address of a machine");
            assertThatThrownBy(() -> Pipes.lending(socat, keys, no, 22900, 3240)).as(no).hasMessage("that is not an address of a machine");
        }
        for (int no : new int[]{0, -1, 65536}) assertThatThrownBy(() -> Pipes.borrowing(socat, keys, "10.0.0.2", no, false)).hasMessage("that is not a port");
        assertThat(Pipes.host("tank.local")).isEqualTo("tank.local");
        assertThatThrownBy(() -> LoanKeys.make(dir.resolve("loans"), "10.0.0.2,dns:evil")).hasMessage("that is not an address of a machine");
        // What a device is lent at, and what a borrowing machine goes to: another machine, by its address of version 4.
        for (var no : new String[]{"0.0.0.0", "127.0.0.1", "127.1.2.3", "tank.local", "localhost", "999.1.1.1", "10.0.0", "10.0.0.2.1", "01.2.3.4x", "", null}) assertThat(Pipes.isReachable(no)).as(String.valueOf(no)).isFalse();
        assertThat(Pipes.isReachable("10.0.0.2")).isTrue();
        assertThat(Pipes.isReachable("192.0.2.255")).isTrue();
    }

    // ── with a real socat ──

    private static int free() throws IOException {
        try (var s = new ServerSocket()) { s.bind(new InetSocketAddress("127.0.0.1", 0)); return s.getLocalPort(); }
    }

    /** What comes back when a line is sent to a port of this machine, or "" when nothing does. */
    private static String said(int port, String line) {
        try (var s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 2000);
            s.setSoTimeout(3000);
            s.getOutputStream().write((line + "\n").getBytes(StandardCharsets.UTF_8));
            s.getOutputStream().flush();
            var b = s.getInputStream().readNBytes(line.length() + 6);
            return new String(b, StandardCharsets.UTF_8).strip();
        } catch (IOException none) {
            return "";
        }
    }

    /** A connection to the socket of a borrowing end. */
    private static SocketChannel open(Path socket) throws IOException {
        var c = SocketChannel.open(StandardProtocolFamily.UNIX);
        c.connect(UnixDomainSocketAddress.of(socket));
        return c;
    }

    /** A line through a connection, and what comes back within three seconds, or "" when nothing does. */
    private static String talk(SocketChannel c, String line) {
        try {
            c.write(ByteBuffer.wrap((line + "\n").getBytes(StandardCharsets.UTF_8)));
            var back = ByteBuffer.allocate(line.length() + 6);
            var reading = Executors.newVirtualThreadPerTaskExecutor().submit(() -> { while (back.hasRemaining() && c.read(back) >= 0) { } return back.position(); });
            reading.get(3, TimeUnit.SECONDS);
            return new String(back.array(), 0, back.position(), StandardCharsets.UTF_8).strip();
        } catch (Exception none) {
            return "";
        }
    }

    /** The same through a new connection, closed after. */
    private static String said(Path socket, String line) {
        try (var c = open(socket)) { return talk(c, line); } catch (IOException none) { return ""; }
    }

    /** Whether the other side has ended a connection within five seconds. */
    private static boolean ended(SocketChannel c) {
        try {
            var reading = Executors.newVirtualThreadPerTaskExecutor().submit(() -> c.read(ByteBuffer.allocate(64)));
            return reading.get(5, TimeUnit.SECONDS) < 0;
        } catch (Exception still) {
            return false;
        }
    }

    private static boolean listens(int port) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            try (var s = new Socket()) { s.connect(new InetSocketAddress("127.0.0.1", port), 200); return true; } catch (IOException notYet) { Thread.sleep(50); }
        }
        return false;
    }

    private static boolean listens(Path socket) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            try (var c = open(socket)) { return true; } catch (IOException notYet) { Thread.sleep(50); }
        }
        return false;
    }

    @Test
    void through_a_real_one_what_is_sent_arrives_and_another_key_or_none_gets_nothing_and_a_stopped_way_ends_what_goes_through_it() throws Exception {
        var where = System.getenv("HERMOD_TEST_SOCAT");
        Assumptions.assumeTrue(where != null && Files.isExecutable(Path.of(where)), "HERMOD_TEST_SOCAT is not set");
        var pipes = new Pipes(Path.of(where), Pipes.REAL);
        int tool = free(), port = free();
        var lender = LoanKeys.make(dir.resolve("lender"), "127.0.0.1");
        var borrower = LoanKeys.make(dir.resolve("borrower"), "").trusting(lender.shown());
        lender.trusting(borrower.shown());
        var stranger = LoanKeys.make(dir.resolve("stranger"), "").trusting(lender.shown());
        // What stands for the tool that carries a device: it says back each line that it is told, with "got: " before it,
        // for as long as the connection lasts.
        try (var carried = new ServerSocket()) {
            carried.bind(new InetSocketAddress("127.0.0.1", tool));
            var answers = Thread.ofVirtual().start(() -> {
                while (!carried.isClosed()) {
                    try {
                        var s = carried.accept();
                        Thread.ofVirtual().start(() -> {
                            try (s; var in = new java.io.BufferedReader(new java.io.InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))) {
                                for (var line = in.readLine(); line != null; line = in.readLine()) { s.getOutputStream().write(("got: " + line + "\n").getBytes(StandardCharsets.UTF_8)); s.getOutputStream().flush(); }
                            } catch (IOException over) { /* the way ended it */ }
                        });
                    } catch (IOException over) { /* closed */ }
                }
            });
            var a = pipes.lend(lender, "127.0.0.1", port, Devices.Carrier.Lent.atPort(tool, false, java.util.Map.of()));
            var b = pipes.borrow(borrower, "127.0.0.1", port, false);
            var c = pipes.borrow(stranger, "127.0.0.1", port, false);
            Process d = null;
            try {
                assertThat(listens(port) && listens(Pipes.socket(borrower)) && listens(Pipes.socket(stranger))).isTrue();
                assertThat(Files.getPosixFilePermissions(Pipes.socket(borrower))).as("the socket is for its owner alone").containsExactlyInAnyOrder(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
                assertThat(Files.getPosixFilePermissions(borrower.dir())).as("and so is the directory that it is in").allMatch(p -> p.name().startsWith("OWNER_"));

                assertThat(said(Pipes.socket(borrower), "hello")).as("the borrower reaches the tool").isEqualTo("got: hello");
                assertThat(said(Pipes.socket(stranger), "hello")).as("somebody with another key, who knows the lender's certificate").isEmpty();
                assertThat(said(port, "hello")).as("somebody with no key, straight at the port").doesNotContain("got");
                assertThat(said(Pipes.socket(borrower), "again")).as("and the borrower still does").isEqualTo("got: again");

                // A connection that is open when the lending end is stopped is ended with it: what socat began for it goes too.
                try (var open = open(Pipes.socket(borrower))) {
                    assertThat(talk(open, "still here")).isEqualTo("got: still here");
                    Pipes.stop(a);
                    assertThat(a.isAlive()).isFalse();
                    assertThat(ended(open)).as("the connection that was open is closed").isTrue();
                }
                assertThat(said(Pipes.socket(borrower), "after")).as("and nothing arrives after").isEmpty();

                // The same at the borrowing end, with a way for one connection only.
                a = pipes.lend(lender, "127.0.0.1", port, Devices.Carrier.Lent.atPort(tool, false, java.util.Map.of()));
                assertThat(listens(port)).isTrue();
                try (var open = open(Pipes.socket(borrower))) {
                    assertThat(talk(open, "once more")).isEqualTo("got: once more");
                    Pipes.stop(b);
                    assertThat(ended(open)).as("stopped at the borrowing end, it is closed too").isTrue();
                }
                d = pipes.borrow(borrower, "127.0.0.1", port, true);
                SocketChannel first = null;
                for (int i = 0; i < 100 && first == null; i++) { try { first = open(Pipes.socket(borrower)); } catch (IOException notYet) { Thread.sleep(50); } }
                assertThat(first).isNotNull();
                try (var only = first) { assertThat(talk(only, "one")).isEqualTo("got: one"); }
                assertThat(d.waitFor(5, TimeUnit.SECONDS)).as("a way for one connection ends when that one does").isTrue();
            } finally {
                Pipes.stop(a); Pipes.stop(b); Pipes.stop(c); Pipes.stop(d);
                carried.close();
                answers.join(Duration.ofSeconds(2));
            }
        }
        assertThat(Set.of(lender, borrower, stranger)).allSatisfy(k -> { k.remove(); assertThat(k.dir()).doesNotExist(); });
    }

    @Test
    void through_a_real_one_the_lending_end_passes_on_to_a_socket_and_only_the_other_end_gets_there() throws Exception {
        var where = System.getenv("HERMOD_TEST_SOCAT");
        Assumptions.assumeTrue(where != null && Files.isExecutable(Path.of(where)), "HERMOD_TEST_SOCAT is not set");
        var pipes = new Pipes(Path.of(where), Pipes.REAL);
        int port = free();
        var lender = LoanKeys.make(dir.resolve("lender"), "127.0.0.1");
        var borrower = LoanKeys.make(dir.resolve("borrower"), "").trusting(lender.shown());
        lender.trusting(borrower.shown());
        var stranger = LoanKeys.make(dir.resolve("stranger"), "").trusting(lender.shown());
        // What stands for usbipd's socket: it says back each line that it is told, with "got: " before it.
        var tool = dir.resolve("usbipd.sock");
        try (var carried = java.nio.channels.ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
            carried.bind(UnixDomainSocketAddress.of(tool));
            var answers = Thread.ofVirtual().start(() -> {
                while (carried.isOpen()) {
                    try {
                        var s = carried.accept();
                        Thread.ofVirtual().start(() -> {
                            try (s; var in = new java.io.BufferedReader(new java.io.InputStreamReader(java.nio.channels.Channels.newInputStream(s), StandardCharsets.UTF_8))) {
                                for (var line = in.readLine(); line != null; line = in.readLine()) s.write(ByteBuffer.wrap(("got: " + line + "\n").getBytes(StandardCharsets.UTF_8)));
                            } catch (IOException over) { /* the way ended it */ }
                        });
                    } catch (IOException over) { /* closed */ }
                }
            });
            var a = pipes.lend(lender, "127.0.0.1", port, Devices.Carrier.Lent.atSocket(tool, true, java.util.Map.of()));
            var b = pipes.borrow(borrower, "127.0.0.1", port, true);
            var c = pipes.borrow(stranger, "127.0.0.1", port, true);
            try {
                assertThat(listens(port)).isTrue();
                SocketChannel first = null;
                for (int i = 0; i < 100 && first == null; i++) { try { first = open(Pipes.socket(borrower)); } catch (IOException notYet) { Thread.sleep(50); } }
                assertThat(first).isNotNull();
                try (var only = first) { assertThat(talk(only, "hello")).as("the borrower reaches the socket").isEqualTo("got: hello"); }
                assertThat(said(Pipes.socket(stranger), "hello")).as("somebody with another key does not").isEmpty();
                assertThat(said(port, "hello")).as("nor somebody with no key").doesNotContain("got");
            } finally {
                Pipes.stop(a); Pipes.stop(b); Pipes.stop(c);
                carried.close();
                answers.join(Duration.ofSeconds(2));
            }
        }
    }
}
