package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A machine lends and borrows USB devices once whoever runs it set it up for that, which puts the helper's socket
 * there: then what carries a USB device is usbip, through the helper. Until then, whoever borrows is told how it is
 * set up. Through the whole of a loan on one machine that asks its own door, with a stand-in for the helper: the device
 * is handed over at the helper's socket, the lending end of the way passes on to that socket, and the borrowing end
 * asks the helper for what the person allowed.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class AMachineLendsAndBorrowsUsbDevicesOnceItWasSetUpForThemTest {

    @TempDir Path dir;
    private LendingDesk d;
    private final List<String> helped = new CopyOnWriteArrayList<>();
    /** What the helper here answers when a device is to be taken. */
    private volatile String takes = "7-1";

    @BeforeEach
    void deskLendsAReaderAndHasNoCarrierForIt() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.allow("Kim", "desk/reader");
        d.desk.program.carriers.remove("usb");
        d.desk.program.devicesSocket = dir.resolve("hermod-devices.sock");
        d.desk.program.devicesHelper = line -> {
            helped.add(line);
            if (line.startsWith("usb-lend ")) return "3-3.5 /run/hermod-devices/usbipd.sock";
            if (line.startsWith("usb-take ")) return takes;
            return "ok";
        };
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    @Test
    void until_it_was_set_up_whoever_borrows_is_told_how_to_set_it_up() {
        assertThatThrownBy(() -> d.use("kid", "1111")).hasMessage("this machine was not set up to borrow USB devices. At a computer of the house: hermod borrows desk");
        assertThat(d.desk.program.carriers).doesNotContainKey("usb");
        assertThat(helped).isEmpty();
    }

    @Test
    void where_this_machine_was_not_set_up_to_take_a_device_of_any_kind_the_person_is_told_who_can_say_so() throws Exception {
        Files.writeString(d.desk.program.devicesSocket, "");
        d.allow("Kim", "desk/reader");
        takes = "hermod: a device of any kind " + UsbCarrier.ONLY_WHERE_SET_UP;
        assertThatThrownBy(() -> d.use("kid", "1111", "whatever-it-is", "yes")).hasMessage("a device of any kind " + UsbCarrier.ONLY_WHERE_SET_UP
            + ". Whoever runs desk can set it up so, at a computer of the house: hermod borrows desk --whatever-it-is");
        takes = "hermod: what arrived says that it is of a kind that only its maker knows (class ff), which " + UsbCarrier.ONLY_WHERE_SET_UP;
        assertThatThrownBy(() -> d.use("kid", "1111")).hasMessage("what arrived says that it is of a kind that only its maker knows (class ff), which " + UsbCarrier.ONLY_WHERE_SET_UP
            + ". Whoever runs desk can set it up so, at a computer of the house: hermod borrows desk --whatever-it-is; and then: hermod use reader --on desk --whatever-it-is");
        assertThat(d.desk.program.devices().lent()).as("and the machine that lends took it back").isEmpty();
    }

    @Test
    void once_it_was_set_up_a_device_is_carried_by_usbip_through_the_helper_from_end_to_end() throws Exception {
        Files.writeString(d.desk.program.devicesSocket, "");
        assertThat(d.use("kid", "1111").path("borrowed").asBoolean()).isTrue();
        assertThat(d.desk.program.carriers.get("usb")).isInstanceOf(UsbCarrier.class);
        var way = d.way.last(false);
        assertThat(helped).containsSubsequence("usb-lend reader", "usb-take " + way.file("cafile").resolveSibling("way") + " 3-3.5 known");
        assertThat(d.way.last(true).words().get(2)).as("the lending end passes on to the helper's socket, and to no port").isEqualTo("UNIX-CONNECT:/run/hermod-devices/usbipd.sock");
        assertThat(way.words().get(1)).as("one connection, and the way ends with it").doesNotContain("fork");

        d.desk.says("kid", "use", "name", "reader", "stop", "yes");
        assertThat(helped).containsSubsequence("usb-give " + way.file("cafile").resolveSibling("way"), "usb-back reader");
        assertThat(d.desk.program.devices().lent()).isEmpty();
    }
}
