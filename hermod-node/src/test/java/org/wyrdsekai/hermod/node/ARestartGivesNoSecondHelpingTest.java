package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.AdmissionGate.Why;
import org.wyrdsekai.hermod.DoorLedger.Line;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What a door wrote down is read back, so that today's tokens stay spent. */
class ARestartGivesNoSecondHelpingTest {

    @Test
    void today_is_remembered(@TempDir Path dir) throws Exception {
        var now = Instant.parse("2026-12-16T12:00:00Z");
        var today = LocalDate.parse("2026-12-16");
        var file = dir.resolve("door.log");
        var ledger = FileLedger.open(file, now);
        ledger.write(new Line(now.minus(Duration.ofDays(4)), today, "kid", "desk", "grant", "", "o", "model", 5000, true, Why.ADMITTED));
        ledger.write(new Line(now, today, "kid", "desk", "grant", "", "o", "model", 600, true, Why.ADMITTED));
        ledger.write(new Line(now, today, "kid", "desk", "grant", "", "o", "model", 900, false, Why.OVER_LIMIT));
        Files.writeString(file, "{\"at\":\"2026-12-16T12:0", StandardOpenOption.APPEND); // the power went
        Files.writeString(file, "\n", StandardOpenOption.APPEND);

        assertThatThrownBy(() -> FileLedger.open(file, now)).as("a second door on the same directory").hasMessageContaining("another program is lending");
        ledger.close();
        var again = FileLedger.open(file, now);
        assertThat(again.tokensUnder("grant", "kid", today)).isEqualTo(600);
        again.write(new Line(now, today, "kid", "desk", "grant", "", "o", "model", 1, true, Why.ADMITTED));
        again.close();
        assertThat(FileLedger.open(file, now).tokensUnder("grant", "kid", today)).as("what is older than three days is not read back").isEqualTo(601);
    }

    @Test
    void refusals_cannot_fill_the_disk(@TempDir Path dir) throws Exception {
        var now = Instant.parse("2026-12-16T12:00:00Z");
        var today = LocalDate.parse("2026-12-16");
        var ledger = FileLedger.open(dir.resolve("door.log"), now);
        for (int i = 0; i < 5000; i++) ledger.write(new Line(now, today, "", "", "", "", "", "", 1, false, Why.UNKNOWN_SENDER));
        for (int i = 0; i < 5000; i++) ledger.write(new Line(now, today, "kid", "desk", "", "", "", "", 1, false, Why.SEEN_BEFORE)); // copies of a real one
        for (int i = 0; i < 5000; i++) ledger.write(new Line(now, today, "kid", "desk", "", "", "", "", 1, false, Why.OVER_LIMIT)); // somebody of the house, who does not stop
        ledger.write(new Line(now, today, "kid", "desk", "grant", "", "o", "model", 1, true, Why.ADMITTED));
        try (var lines = Files.lines(dir.resolve("door.log"))) { assertThat(lines.count()).isEqualTo(1101); }
    }
}
