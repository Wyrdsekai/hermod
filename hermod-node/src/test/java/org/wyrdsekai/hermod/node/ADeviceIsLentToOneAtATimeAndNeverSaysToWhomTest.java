package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * One person at one machine has a device at a time. Whoever asks while somebody has it is told that it is in use, and
 * not by whom; the first keeps it. Who has it is told to whoever manages it, and to nobody else. It is lent for so long
 * as was asked, two hours when nobody said, and never for more than twelve.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ADeviceIsLentToOneAtATimeAndNeverSaysToWhomTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void bothMayHaveIt() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.allow("Kim", "desk/reader");
        d.allow("Lee", "desk/reader");
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    @Test
    void the_second_asker_is_told_that_it_is_in_use_and_not_by_whom_and_the_first_keeps_it() throws Exception {
        d.use("kid", "1111");
        var hers = d.way.last(true);
        assertThatThrownBy(() -> d.use("lee", "3333")).hasMessageContaining("it is in use").message().doesNotContain("Kim").doesNotContain(d.kim.substring(0, 8));
        // Here his own machine knew it already. At the machine that lends it, the same holds when he asks from another one.
        var his = LoanKeys.make(dir.resolve("his"), "");
        assertThatThrownBy(() -> d.desk.program.devices().asked("usb:reader", d.lee, "cd".repeat(32), java.util.Map.of("open", "", "certificate", his.shown())))
            .hasMessage("it is in use");
        assertThat(d.desk.program.devices().lent().get("usb:reader").personId()).isEqualTo(d.kim);
        assertThat(hers.process().isAlive()).isTrue();
        assertThat(d.carrier.times("lend")).isEqualTo(1);
        assertThat(d.carrier.times("take back")).isZero();
        assertThat(d.desk.program.borrowed().of(d.lee)).isEmpty();

        // Lee may not give back what Kim has, even by asking the door himself.
        assertThat(d.desk.program.devices().close("usb:reader", d.lee).path("lent").asBoolean()).isFalse();
        assertThat(d.desk.program.devices().lent()).containsKey("usb:reader");
        // What he gives back is his own, and he has none: the machine that lends is told, and Kim's stays hers.
        assertThat(d.desk.says("lee", "use", "name", "reader", "stop", "yes").path("told").asBoolean()).isTrue();
        assertThat(d.desk.program.devices().lent().get("usb:reader").personId()).isEqualTo(d.kim);
        assertThat(d.desk.program.borrowed().of(d.kim)).hasSize(1);

        // What Lee sees of it, and what whoever runs the machine sees.
        var seen = d.desk.says("lee", "devices").path("lends").get(0);
        assertThat(seen.path("state").asText()).isEqualTo("in use");
        assertThat(seen.has("person")).isFalse();
        assertThat(d.desk.says("lee", "devices").toString()).doesNotContain("Kim");
        var sams = d.desk.says("sam", "devices").path("lends").get(0);
        assertThat(sams.path("person").asText()).isEqualTo("Kim");
        assertThat(sams.path("machine").asText()).isEqualTo("desk");
        assertThat(Hermod.devices(d.desk.says("sam", "devices"))).startsWith("reader, a usb device: in use, to Kim at desk until ");
        assertThat(Hermod.devices(d.desk.says("lee", "devices"))).isEqualTo("reader, a usb device: in use\n");
    }

    @Test
    void the_same_person_at_another_machine_is_told_that_it_is_in_use_too() throws Exception {
        d.use("kid", "1111");
        var theirs = LoanKeys.make(dir.resolve("theirs"), "");
        assertThatThrownBy(() -> d.desk.program.devices().open("usb:reader", d.kim, "ab".repeat(32), theirs.shown(), 60)).hasMessage("it is in use");
        assertThat(d.carrier.times("lend")).isEqualTo(1);
    }

    @Test
    void the_same_person_asking_again_from_the_same_machine_has_it_anew_and_the_old_loan_is_ended_first() throws Exception {
        d.use("kid", "1111", "for", "30");
        var first = d.way.last(true);
        var again = d.use("kid", "1111", "for", "60");
        assertThat(first.process().isAlive()).isFalse();
        assertThat(d.carrier.said).containsSubsequence("lend reader", "take back reader", "lend reader");
        assertThat(d.carrier.times("give up")).as("and here too, what was had is ended before it is had anew").isEqualTo(1);
        assertThat(d.way.last(true).process().isAlive()).isTrue();
        assertThat(again.path("until").asLong()).isGreaterThan(d.clock.instant().plus(Duration.ofMinutes(59)).toEpochMilli());
        try (var left = java.nio.file.Files.list(d.lending())) { assertThat(left.count()).as("the keys of the old loan are gone").isEqualTo(1); }
        try (var left = java.nio.file.Files.list(d.borrowing())) { assertThat(left.count()).isEqualTo(1); }
    }

    @Test
    void it_is_lent_for_two_hours_unless_said_and_for_a_minute_at_least_and_twelve_hours_at_most() throws Exception {
        var two = d.use("kid", "1111");
        assertThat(two.path("until").asLong()).isBetween(d.clock.instant().plus(Duration.ofMinutes(119)).toEpochMilli(), d.clock.instant().plus(Duration.ofMinutes(120)).toEpochMilli());
        d.desk.says("kid", "use", "name", "reader", "stop", "yes");
        for (var no : new String[]{"0", "721", "-5", "2h", "99999999"}) {
            assertThatThrownBy(() -> d.use("kid", "1111", "for", no)).as(no).hasMessage("a device is lent for a minute at least and for twelve hours at most");
        }
        assertThat(Devices.minutes(null)).isEqualTo(120);
        for (var no : new String[]{"0", "721", "x"}) assertThatThrownBy(() -> Devices.minutes(no)).as(no).isInstanceOf(IllegalArgumentException.class);
        // Also when the asker's machine does not hold to it: the machine that lends does.
        var theirs = LoanKeys.make(dir.resolve("theirs"), "");
        assertThatThrownBy(() -> d.desk.program.devices().asked("usb:reader", d.kim, d.machineId(), java.util.Map.of("open", "", "certificate", theirs.shown(), "for", "721"))).hasMessage("a device is lent for a minute at least and for twelve hours at most");
        assertThatThrownBy(() -> d.desk.program.devices().open("usb:reader", d.kim, d.machineId(), theirs.shown(), 721)).hasMessage("a device is lent for a minute at least and for twelve hours at most");
        assertThatThrownBy(() -> d.desk.program.devices().open("usb:reader", d.kim, d.machineId(), theirs.shown(), 0)).hasMessage("a device is lent for a minute at least and for twelve hours at most");
        assertThat(d.carrier.times("lend")).isEqualTo(1);
        assertThat(d.use("kid", "1111", "for", "720").path("borrowed").asBoolean()).isTrue();
    }
    @Test
    void whoever_has_it_not_is_told_only_whether_it_is_free() throws Exception {
        var lees = d.desk.program.devices().asked("usb:reader", d.lee, d.machineId(), java.util.Map.of());
        assertThat(lees.toString()).isEqualTo("{\"lent\":false,\"free\":true}");
        d.use("kid", "1111");
        assertThat(d.desk.program.devices().asked("usb:reader", d.lee, d.machineId(), java.util.Map.of()).toString()).isEqualTo("{\"lent\":false,\"free\":false}");
        var hers = d.desk.program.devices().asked("usb:reader", d.kim, d.machineId(), java.util.Map.of());
        assertThat(hers.path("lent").asBoolean()).isTrue();
        assertThat(hers.has("certificate") && hers.has("until")).isTrue();
    }

    @Test
    void asked_anew_her_end_here_is_ended_only_once_the_machine_that_lends_has_answered() throws Exception {
        d.use("kid", "1111");
        var before = d.way.last(false).process();
        var seen = new java.util.ArrayList<String>();
        d.desk.program.borrowed().use(d.kim, d.machineId(), "usb:reader", 60, q -> {
            if (q.containsKey("open")) seen.add((before.isAlive() ? "way" : "no way") + ", given up " + d.carrier.times("give up"));
            return d.desk.program.devices().asked("usb:reader", d.kim, d.machineId(), q).toString();
        });
        assertThat(seen).as("while it was asked, what she had here was still there").containsExactly("way, given up 0");
        assertThat(before.isAlive()).isFalse();
        assertThat(d.carrier.said).containsSubsequence("lend reader", "borrow usb:reader", "take back reader", "lend reader", "give up usb:reader", "borrow usb:reader");
        assertThat(d.desk.program.borrowed().of(d.kim)).hasSize(1);
        try (var left = java.nio.file.Files.list(d.borrowing())) { assertThat(left.count()).isEqualTo(1); }
    }
}
