package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The certificate that the lending end lets in is the one that the borrower sent in the request that it signed, and the
 * one that the borrowing end lets in is the one that came back in the answer. socat is told so at both ends, and is
 * told where each end waits: the lending one at the address that whoever runs that machine said, the borrowing one on
 * its own machine alone.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class EachEndOfALoanLetsInTheOtherAndNoOneElseTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void kimBorrowsTheReader() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.allow("Kim", "desk/reader");
        d.use("kid", "1111");
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    @Test
    void the_lending_end_lets_in_the_borrowers_certificate_and_the_borrowing_end_the_lenders() throws Exception {
        var lending = d.way.last(true);
        var borrowing = d.way.last(false);
        assertThat(lending.file("cafile")).as("the lending end lets in what the borrowing end proves itself with").content().isEqualTo(Files.readString(borrowing.file("cert")));
        assertThat(borrowing.file("cafile")).as("and the other way round").content().isEqualTo(Files.readString(lending.file("cert")));
        assertThat(Files.readString(lending.file("cert"))).isNotEqualTo(Files.readString(borrowing.file("cert")));
        assertThat(lending.file("key").getParent()).isEqualTo(lending.file("cafile").getParent()).startsWith(d.lending());
        assertThat(borrowing.file("key").getParent()).startsWith(d.borrowing());

        // What came back in the answer is the lending end's own; what was handed to what carries it here is the socket of the way.
        assertThat(d.carrier.socket).isEqualTo(borrowing.file("cafile").resolveSibling("way"));
        assertThat(d.carrier.told).as("and what the carrier there said, and nothing else of the answer").isEqualTo(java.util.Map.of("bus", "1-1"));
    }

    @Test
    void the_lending_end_waits_where_it_was_said_and_passes_on_to_this_machine_alone_and_the_borrowing_end_waits_at_a_socket_for_the_service_alone() throws Exception {
        var lending = d.way.last(true).words();
        assertThat(lending.get(1)).startsWith("OPENSSL-LISTEN:22900,bind=10.0.0.5,").contains("verify=1").contains("openssl-min-proto-version=TLS1.3");
        assertThat(lending.get(2)).isEqualTo("TCP:127.0.0.1:" + PretendCarrier.AT);
        var borrowing = d.way.last(false);
        var socket = d.carrier.socket;
        assertThat(socket.getParent()).as("in the loan's own directory").startsWith(d.borrowing()).isEqualTo(borrowing.file("cafile").getParent());
        assertThat(borrowing.words().get(1)).isEqualTo("UNIX-LISTEN:" + socket + ",mode=600,unlink-early,fork,max-children=" + Pipes.AT_ONCE);
        assertThat(String.join(" ", borrowing.words())).as("no port of the machine").doesNotContain("TCP");
        assertThat(borrowing.words().get(2)).startsWith("OPENSSL:10.0.0.5:22900,").contains("verify=1").contains("openssl-min-proto-version=TLS1.3");
        assertThat(java.nio.file.Files.getPosixFilePermissions(socket.getParent())).allMatch(p -> p.name().startsWith("OWNER_"));

        // Nothing that is said to a person names a port or a path of it.
        assertThat(d.desk.says("kid", "devices").toString()).doesNotContain(socket.toString()).doesNotContain("\"port\"");
        assertThat(d.desk.says("kid", "use", "name", "reader", "stop", "yes").toString()).doesNotContain("port");
    }

    @Test
    void a_device_that_needs_one_connection_has_a_way_for_one() throws Exception {
        d.desk.says("kid", "use", "name", "reader", "stop", "yes");
        d.carrier.lends = Devices.Carrier.Lent.atPort(PretendCarrier.AT, true, java.util.Map.of());
        d.use("kid", "1111");
        assertThat(d.way.last(false).words().get(1)).doesNotContain("fork").endsWith(",mode=600,unlink-early");
        assertThat(d.way.last(true).words().get(1)).as("the lending end takes what comes, and lets in only the one").contains("fork");
        assertThat(d.carrier.told).isEmpty();
    }
}
