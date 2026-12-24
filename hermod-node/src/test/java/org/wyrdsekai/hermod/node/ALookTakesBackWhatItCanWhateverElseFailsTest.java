package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Every few seconds the machine that lends looks at what it lent, and takes back what may last no longer. What it can
 * tell by itself, the time, its settings and whether the way lives, it looks at first. Where it cannot be told whether
 * somebody may still have a device, or whether "mine" holds, as while the house is not open, they may not: the loan
 * ends. A look never throws.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ALookTakesBackWhatItCanWhateverElseFailsTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private final PretendCarrier carrier = new PretendCarrier();
    private final PretendWay way = new PretendWay();
    /** What the house says now: who may, and "mine"; or that it cannot be told. */
    private volatile String house = "open";
    private Devices devices;

    @BeforeEach
    void aMachineThatLendsTwoDevices() {
        var rights = new Devices.Rights() {
            @Override public boolean may(String personId, String what) {
                if (house.equals("closed") || house.equals("may unknown")) throw new IllegalStateException("the house is not open");
                return true;
            }
            @Override public boolean mine() {
                if (house.equals("closed") || house.equals("mine unknown")) throw new IllegalStateException("the house is not open");
                return false;
            }
        };
        devices = new Devices(dir.resolve("lending"), List.of(new Home.SharedDevice("reader", "usb", "1d6b:0002", "10.0.0.5", 22900), new Home.SharedDevice("tv", "screen", "", "10.0.0.5", 22901)),
            Map.of("usb", carrier, "screen", carrier), way::pipes, rights, clock);
    }

    @AfterEach
    void stop() {
        devices.close();
        way.close();
    }

    private void lend(String what, int minutes) throws Exception {
        devices.open(what, "ab".repeat(32), "cd".repeat(32), LoanKeys.make(dir.resolve("theirs"), "").shown(), minutes);
    }

    private void allTakenBack() throws Exception {
        assertThat(devices.lent()).isEmpty();
        assertThat(carrier.times("take back")).isEqualTo(2);
        assertThat(way.anyRuns()).isFalse();
        assertThat(LendingDesk.empty(dir.resolve("lending"))).isTrue();
    }

    @Test
    void while_the_house_is_not_open_what_is_over_and_what_is_not_are_both_taken_back() throws Exception {
        lend("usb:reader", 30);
        lend("screen:tv", 120);
        clock.pass(Duration.ofMinutes(31));
        house = "closed";
        assertThatCode(() -> assertThat(devices.look()).as("and it says why").isNotEmpty()).as("a look never throws").doesNotThrowAnyException();
        allTakenBack();
    }

    @Test
    void when_only_whether_somebody_said_mine_cannot_be_told_it_is_taken_back_too() throws Exception {
        lend("usb:reader", 30);
        lend("screen:tv", 120);
        house = "mine unknown";
        assertThat(devices.look()).isNotEmpty();
        allTakenBack();
    }

    @Test
    void when_only_whether_somebody_may_cannot_be_told_it_is_taken_back_too() throws Exception {
        lend("usb:reader", 30);
        lend("screen:tv", 120);
        house = "may unknown";
        assertThat(devices.look()).isNotEmpty();
        allTakenBack();
    }

    @Test
    void while_all_can_be_told_nothing_is_taken_back_that_may_last() throws Exception {
        lend("usb:reader", 30);
        lend("screen:tv", 120);
        clock.pass(Duration.ofMinutes(31));
        assertThat(devices.look()).isEmpty();
        assertThat(devices.lent()).containsOnlyKeys("screen:tv");
        assertThat(carrier.times("take back")).isEqualTo(1);
    }
}
