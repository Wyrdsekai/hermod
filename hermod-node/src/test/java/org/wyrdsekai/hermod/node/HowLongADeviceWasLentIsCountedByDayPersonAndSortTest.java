package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * For how long somebody had a device of a machine is counted there: by the day, the person and the sort of device, and
 * of a printer how many documents. Never a device's name, nor anything of what was sent.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class HowLongADeviceWasLentIsCountedByDayPersonAndSortTest {

    private static final String KIM = "ab".repeat(32), LEE = "cd".repeat(32);

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void kimMayHaveTheReader() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.allow("Kim", "desk/reader");
        // Well away from midnight, so that a test that is not about days stays within one.
        d.pass(Duration.between(d.clock.instant(), LocalDate.ofInstant(d.clock.instant(), ZoneOffset.UTC).plusDays(1).atTime(12, 0).toInstant(ZoneOffset.UTC)));
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    private List<DevicesRan.Total> ran() { return d.desk.program.devices().ran(LocalDate.ofInstant(d.clock.instant(), ZoneOffset.UTC).minusDays(200)); }

    private Path file() { return d.desk.home.state().resolve("devices-ran.json"); }

    @Test
    void a_loan_is_counted_while_it_lasts_and_to_its_end_and_no_longer() throws Exception {
        d.use("kid", "1111", "for", "60");
        d.pass(Duration.ofMinutes(10));
        d.desk.program.devices().look();
        assertThat(ran()).singleElement().satisfies(t -> { assertThat(t.person()).isEqualTo(d.kim); assertThat(t.sort()).isEqualTo("usb"); assertThat(t.seconds()).isBetween(600L, 630L); });
        d.pass(Duration.ofMinutes(10));
        d.desk.says("kid", "use", "name", "reader", "stop", "yes");
        assertThat(ran().get(0).seconds()).isBetween(1200L, 1260L);
        assertThat(Files.readString(file())).as("written down when it ends").contains("\"seconds\":" + ran().get(0).seconds());
        d.pass(Duration.ofMinutes(10));
        d.look();
        assertThat(ran().get(0).seconds()).as("nothing is counted while nobody has it").isBetween(1200L, 1260L);

        long before = ran().get(0).seconds();
        d.use("kid", "1111", "for", "5");
        d.pass(Duration.ofHours(3)); // nobody looked for a while, and the loan was over long before
        d.look();
        assertThat(ran().get(0).seconds() - before).as("no longer than it lasted").isBetween(299L, 300L);
    }

    @Test
    void it_is_shown_by_used_as_time_and_sort_and_holds_no_name_of_a_device() throws Exception {
        d.way.makesSockets = true;
        d.desk.program.letIn = new LetIn(Path.of("/bin/sh"), c -> true);
        d.share("paper", "printer", "22901");
        d.allow("Kim", "desk/paper");
        d.desk.says("kid", "use", "name", "paper", "pin", "1111");
        try (var all = Files.list(d.desk.home.state().resolve("printing"))) { Files.writeString(all.findFirst().orElseThrow().resolve("count"), "\n\n"); }
        d.use("kid", "1111");
        d.pass(Duration.ofMinutes(70));
        d.desk.says("kid", "use", "name", "paper", "stop", "yes");
        d.desk.says("kid", "use", "name", "reader", "stop", "yes");

        assertThat(Files.readString(file())).contains("\"documents\":2").doesNotContain("paper").doesNotContain("reader").doesNotContain("queue_1").doesNotContain("1d6b");
        assertThat(Hermod.used(d.desk.says("kid", "used"))).isEqualTo("Kim: a printer of desk for 1 h 10 min, 2 documents; and a usb device of desk for 1 h 10 min\n");
        assertThat(Hermod.used(d.desk.says("sam", "used"))).as("whoever runs the machine sees whose").contains("Kim: a printer of desk");
        assertThat(d.desk.says("lee", "used").path("used")).as("anybody else only their own").isEmpty();
        assertThat(d.desk.says("sam", "used").toString()).doesNotContain("paper").doesNotContain("reader");
    }

    @Test
    void each_day_person_and_sort_has_its_own_and_it_is_read_again() throws Exception {
        var file = dir.resolve("some/devices-ran.json");
        Files.createDirectories(file.getParent());
        var ran = new DevicesRan(file);
        var today = LocalDate.of(2027, 3, 1);
        var now = Instant.parse("2027-03-01T10:00:00Z");
        ran.add(today.minusDays(93), KIM, "usb", 100, 0);
        ran.add(today.minusDays(92), KIM, "usb", 200, 0);
        ran.add(today, KIM, "usb", 300, 0);
        ran.add(today, KIM, "printer", 30, 2);
        ran.add(today, KIM, "printer", 30, 1);
        ran.add(today, LEE, "usb", 0, 0);
        ran.keep(now, today, true);
        assertThat(new DevicesRan(file).since(today.minusDays(400))).as("three months are kept").containsExactly(new DevicesRan.Total(KIM, today.minusDays(92), "usb", 200, 0),
            new DevicesRan.Total(KIM, today, "printer", 60, 3), new DevicesRan.Total(KIM, today, "usb", 300, 0));
        assertThat(new DevicesRan(file).since(today)).hasSize(2);

        // While a loan lasts it is written down once a minute at most, and at its end at once.
        ran.add(today, LEE, "screen", 5, 0);
        ran.keep(now.plusSeconds(59), today, false);
        assertThat(Files.readString(file)).doesNotContain("screen");
        ran.keep(now.plusSeconds(60), today, false);
        assertThat(Files.readString(file)).contains("screen");
        ran.add(today, LEE, "speakers", 5, 0);
        ran.keep(now.plusSeconds(61), today, true);
        assertThat(Files.readString(file)).contains("speakers");

        Files.writeString(file, "{\"not a day\": 5");
        assertThat(new DevicesRan(file).since(today.minusDays(400))).as("one that cannot be read is begun anew").isEmpty();
    }

    @Test
    void a_loan_across_midnight_counts_to_both_days_and_the_day_is_the_houses() throws Exception {
        // It is midnight in this house five hours after it is in UTC; and nobody looks from before it until long after.
        var zone = java.time.ZoneId.of("-05:00");
        var clock = new Trial.Shifting();
        var midnight = LocalDate.ofInstant(clock.instant(), zone).plusDays(1).atStartOfDay(zone).toInstant();
        clock.pass(Duration.between(clock.instant(), midnight.minusSeconds(3600)));
        var carrier = new PretendCarrier();
        try (var way = new PretendWay(); var devices = new Devices(dir.resolve("lending"), List.of(new Home.SharedDevice("reader", "usb", "1d6b:0002", "10.0.0.5", 22900)), java.util.Map.of("usb", carrier), way::pipes, new Devices.Rights() {
                @Override public boolean may(String personId, String what) { return true; }
                @Override public boolean mine() { return false; }
                @Override public LocalDate today(Instant now) { return LocalDate.ofInstant(now, zone); }
            }, clock)) {
            devices.open("usb:reader", KIM, "ab".repeat(32), LoanKeys.make(dir.resolve("hers"), "").shown(), 600);
            clock.pass(Duration.ofHours(4));
            devices.look();
            var first = LocalDate.ofInstant(midnight, zone).minusDays(1);
            var all = devices.ran(first.minusDays(5));
            assertThat(all).extracting(DevicesRan.Total::day).containsExactly(first, first.plusDays(1));
            assertThat(all.get(0).seconds()).isBetween(3590L, 3600L);
            assertThat(all.get(0).seconds() + all.get(1).seconds()).isBetween(4 * 3600L, 4 * 3600L + 30);
        }
    }

    @Test
    void a_sort_that_this_version_does_not_know_loses_nobody_the_rest_and_is_kept() throws Exception {
        var file = dir.resolve("devices-ran.json");
        Files.writeString(file, "{\"2027-03-01\":{\"" + KIM + "\":{\"hologram\":{\"seconds\":7,\"documents\":0},\"usb\":{\"seconds\":60,\"documents\":0},\"No sort\":{\"seconds\":1}}}}");
        var ran = new DevicesRan(file);
        assertThat(ran.since(LocalDate.of(2027, 1, 1))).extracting(DevicesRan.Total::sort).containsExactly("hologram", "usb");
        ran.add(LocalDate.of(2027, 3, 1), KIM, "usb", 5, 0);
        ran.keep(Instant.parse("2027-03-01T10:00:00Z"), LocalDate.of(2027, 3, 1), true);
        assertThat(Files.readString(file)).as("for when the newer one is back").contains("hologram").contains("\"seconds\":65");
    }
}
