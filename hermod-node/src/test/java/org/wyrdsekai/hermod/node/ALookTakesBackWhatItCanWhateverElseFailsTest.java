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
    void a_stick_that_is_slow_to_be_let_go_keeps_nobody_waiting_who_says_that_the_camera_is_off() throws Exception {
        var order = java.util.Collections.synchronizedList(new java.util.ArrayList<String>());
        var socket = java.nio.file.Files.writeString(dir.resolve("in"), "");
        var stick = new Home.SharedDevice("a-stick", "storage", "0000:00:14.0-usbv2-3.5/0781:5581/ABC123/0", "10.0.0.5", 22902);
        var eye = new Home.SharedDevice("eye", "camera", "pci-0/046d:0825/-/0", "10.0.0.5", 22903, "ab".repeat(32), "", "", false);
        // The loan of the stick is over, and what works with it still deletes what is left of a copy.
        var slow = new WorkCarrier(line -> { order.add(line); return line.startsWith("work-lend") ? socket + " 3-3.5 3-7 sda 41" : "hermod: it could not be given back yet"; }, () -> new LetIn(Path.of("/bin/true"), c -> true), dir.resolve("sys"));
        var usb = java.nio.file.Files.createDirectories(dir.resolve("sys/bus/usb/devices/3-3.5"));
        java.nio.file.Files.writeString(usb.resolve("busnum"), "3");
        java.nio.file.Files.writeString(usb.resolve("devnum"), "7");
        var disk = java.nio.file.Files.createDirectories(dir.resolve("sys/class/block/sda"));
        java.nio.file.Files.writeString(disk.resolve("size"), "9");
        java.nio.file.Files.writeString(disk.resolve("diskseq"), "41");
        var mine = new java.util.concurrent.atomic.AtomicBoolean();
        var camera = new Devices.Carrier() {
            @Override public Lent lend(Home.SharedDevice d) { return Lent.atPort(3240, false, Map.of()); }
            @Override public void takeBack(Home.SharedDevice d) { order.add("the camera is off"); }
            @Override public void borrow(String what, Path at, Map<String, String> told, Map<String, String> allowed) { }
            @Override public void giveUp(String what, Path at) { }
            @Override public void leftOver(Home.SharedDevice d) { }
        };
        try (var both = new Devices(dir.resolve("lending-both"), List.of(stick, eye), Map.of("storage", slow, "camera", camera), way::pipes, new Devices.Rights() {
            @Override public boolean may(String personId, String what) { return true; }
            @Override public boolean mine() { return mine.get(); }
        }, clock)) {
            for (var what : List.of("storage:a-stick", "camera:eye")) both.open(what, "ab".repeat(32), "cd".repeat(32), LoanKeys.make(dir.resolve("theirs"), "").shown(), 30);
            order.clear();
            mine.set(true);
            both.look();
            assertThat(order.get(0)).as("the camera before all, and the stick after it").isEqualTo("the camera is off");
            assertThat(order).contains("work-back a-stick");
            // And once more, with a stick that has not come back since the last look.
            mine.set(false);
            both.open("camera:eye", "ab".repeat(32), "cd".repeat(32), LoanKeys.make(dir.resolve("theirs"), "").shown(), 30);
            order.clear();
            mine.set(true);
            both.look();
            assertThat(order).containsExactly("the camera is off", "work-back a-stick");
        }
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
