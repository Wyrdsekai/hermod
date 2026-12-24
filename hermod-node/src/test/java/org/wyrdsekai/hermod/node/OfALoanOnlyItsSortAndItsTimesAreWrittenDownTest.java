package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Of a loan, what is written down, in the log of the service or in a file, is what sort of device it was and when.
 * Never who had it, nor the name that it is lent under, nor how the machine finds it, nor the keys of the loan.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class OfALoanOnlyItsSortAndItsTimesAreWrittenDownTest {

    @TempDir Path dir;
    private LendingDesk d;
    private final ByteArrayOutputStream logged = new ByteArrayOutputStream();
    private PrintStream before;

    @BeforeEach
    void kimMayHaveTheReader() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.allow("Kim", "desk/reader");
        before = System.err;
        System.setErr(new PrintStream(logged, true, StandardCharsets.UTF_8)); // where the service's log goes
    }

    @AfterEach
    void stop() {
        System.setErr(before);
        if (d != null) d.close();
    }

    @Test
    void the_log_and_the_files_of_the_machine_hold_nothing_of_a_loan_but_its_sort() throws Exception {
        d.use("kid", "1111");
        var certificates = List.of(Files.readString(d.way.last(true).file("cert")).strip(), Files.readString(d.way.last(false).file("cert")).strip());
        d.desk.says("kid", "use", "name", "reader", "stop", "yes");
        d.use("kid", "1111", "for", "5");
        d.carrier.fails = "take back"; // so that something is said
        d.pass(Duration.ofMinutes(6));
        d.look();
        d.carrier.fails = "";
        d.look(); // what was not taken back counts as lent until a look has taken it back, as what is left of a loan
        d.use("kid", "1111");
        d.way.last(false).process().destroyForcibly().waitFor();
        d.carrier.fails = "give up";
        d.look();

        var log = logged.toString(StandardCharsets.UTF_8);
        assertThat(log).as("something was said, so that it can be read").contains("hermod: a loan of a device (usb) was not taken back in full")
            .contains("hermod: a device (usb) that was borrowed was not given up in full");
        for (var never : List.of(d.kim, d.kim.substring(0, 8), "Kim", "reader", "1d6b:0002", "BEGIN CERTIFICATE", certificates.get(0).substring(40, 80), certificates.get(1).substring(40, 80))) {
            assertThat(log).as(never).doesNotContain(never);
        }

        // On the disk: what it lends is in its settings, in the ids that its offers keep, and in the house's list, whose
        // grants name it. Nothing else holds a word of it.
        try (var all = Files.walk(dir)) {
            for (var f : all.filter(Files::isRegularFile).toList()) {
                var text = new String(Files.readAllBytes(f), StandardCharsets.ISO_8859_1);
                for (var c : certificates) assertThat(text).as(f.toString()).doesNotContain(c.substring(40, 80));
                if (f.getFileName().toString().equals("settings.json")) continue;
                assertThat(text).as(f.toString()).doesNotContain("1d6b:0002");
                if (List.of("offers.json", "house.json").contains(f.getFileName().toString())) continue;
                assertThat(text).as(f.toString()).doesNotContain("reader");
            }
        }
    }
}
