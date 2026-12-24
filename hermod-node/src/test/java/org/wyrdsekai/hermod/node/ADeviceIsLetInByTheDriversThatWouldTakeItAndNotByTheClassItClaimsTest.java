package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The kernel gives a part of a USB device to a driver by the class that the part claims, and also by the maker and
 * product of the device: many drivers for network cards, remote controls and touch screens are written so. A lending
 * machine that lies could present the maker and product of such a device and parts that say they are storage. So at
 * the borrowing machine the helper holds back each part as well as the device, asks the kernel's own lists which drivers
 * would take each part, and lets a part in only if every one of them is a driver for what is taken: storage, printers,
 * sound. Where any kind is taken, the list is not asked, but a driver for keyboards, mice and the like, and the driver
 * for hubs, never take one. A device of which one part is not let in is let go altogether.
 *
 * <p>And what is let in is what was read: a device that changes while it is let in is let go; and one that keeps the
 * helper waiting while it is let in is let go within the time that a request has.</p>
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ADeviceIsLetInByTheDriversThatWouldTakeItAndNotByTheClassItClaimsTest {

    @TempDir Path dir;
    private DevicesRig m;
    private Path way;

    @BeforeEach
    void aMachineThatBorrowsDevicesOfAnyKindWhereThePersonSaysSo() throws Exception {
        DevicesRig.assumeItCanRun();
        m = new DevicesRig(dir);
        m.setUpFor("borrow", "any");
        way = m.way("loan1");
    }

    @AfterEach
    void close() { if (m != null) m.close(); }

    private String take(String kind) throws Exception { return m.asked("usb-take " + way + " 3-3.5 " + kind); }

    /** Let go, and no part of it, nor itself, was ever listened to. */
    private void neverLetIn() throws Exception {
        assertThat(m.arrived("7-1")).doesNotExist();
        assertThat(m.letGo("7-1").resolve("7-1:1.0/authorized")).as("its part was never let in").content().isEqualTo("0\n");
        assertThat(m.letGo("7-1").resolve("authorized")).as("and nor is the device").content().isEqualTo("0\n");
        assertThat(m.sys.resolve("bus/usb/drivers_probe")).as("no driver was asked to take anything").content().isEmpty();
        assertThat(m.active("hermod-usb-take-loan1")).isFalse();
    }

    @Test
    void storage_is_let_in_part_by_part_once_the_drivers_that_would_take_it_were_looked_at() throws Exception {
        m.arrives(DevicesRig.descriptors(0, 8, 8));
        assertThat(take("known")).isEqualTo("7-1");
        assertThat(Files.readString(dir.resolve("parts-held-when-attached")).strip()).as("both hubs let no part of anything new in when it was attached").isEqualTo("0 0");
        assertThat(m.arrived("7-1").resolve("authorized")).content().isEqualTo("1\n");
        assertThat(m.part("7-1", 0).resolve("authorized")).content().isEqualTo("1\n");
        assertThat(m.part("7-1", 1).resolve("authorized")).content().isEqualTo("1\n");
        assertThat(m.sys.resolve("bus/usb/drivers_probe")).as("and then its drivers were asked, the last part last").content().isEqualTo("7-1:1.1\n");
    }

    @Test
    void storage_that_a_driver_for_network_cards_would_take_by_its_maker_is_let_go_unless_any_kind_is_taken() throws Exception {
        m.arrives(DevicesRig.of(0x0b95, 0x1790, 0, 8)); // the maker and product of a network card, and a part that says it is storage
        assertThat(take("known")).isEqualTo("hermod: what arrived would be taken here by a driver for something else than storage, printers and sound (asix), " + UsbCarrier.ONLY_WHEN_SAID);
        neverLetIn();

        // A device of any kind is what was said, by root and by the person: then it is what they said yes to.
        m.ran();
        assertThat(take("any")).isEqualTo("7-1");
        assertThat(m.part("7-1", 0).resolve("authorized")).content().isEqualTo("1\n");
    }

    @Test
    void what_a_driver_for_keyboards_mice_or_remote_controls_would_take_is_never_let_in_whoever_said_what() throws Exception {
        m.aliases("alias usb:v0609p031Dd*dc*dsc*dp*ic*isc*ip*in* mceusb");
        m.module("kernel/drivers/media/rc/mceusb.ko.zst");
        for (var kind : List.of("known", "any")) {
            for (var device : List.of(List.of(0x0471, 0x0602, "ati_remote2"), List.of(0x0609, 0x031d, "mceusb"), List.of(0x0d49, 0x7010, "ums_onetouch"))) {
                m.arrives(DevicesRig.of((Integer) device.get(0), (Integer) device.get(1), 0, 8));
                assertThat(take(kind)).as(kind + " " + device.get(2))
                    .isEqualTo("hermod: what arrived would be taken here by a driver for keyboards, mice or the like (" + device.get(2) + "): it was let go at once, and is not what was lent");
                neverLetIn();
            }
        }
    }

    @Test
    void what_the_kernels_own_driver_for_hubs_would_take_by_its_maker_is_never_let_in() throws Exception {
        // That driver is built into the kernel: its list of what it takes is the kernel's own, and modprobe does not say it.
        m.arrives(DevicesRig.of(0x0424, 0x4915, 0, 8));
        assertThat(take("any")).isEqualTo("hermod: what arrived would be taken here as a hub (usbcore): it was let go at once, and is not what was lent");
        neverLetIn();
    }

    @Test
    void a_part_that_no_driver_here_would_take_is_let_in_and_nothing_takes_it() throws Exception {
        m.arrives(DevicesRig.descriptors(0, 6)); // pictures: a program reads them, and no driver of the kernel
        assertThat(take("known")).isEqualTo("7-1");
        assertThat(m.part("7-1", 0).resolve("authorized")).content().isEqualTo("1\n");
    }

    @Test
    void a_part_is_judged_by_what_the_kernel_says_of_it_also_where_that_is_not_what_was_read_before() throws Exception {
        m.arrives(DevicesRig.descriptors(0, 8));
        m.arrivesWithParts("0 usb:v1234p0204d0100dc00dsc00dp00ic03isc01ip01in00");
        assertThat(take("any")).isEqualTo("hermod: what arrived says that it is a keyboard, a mouse or the like (class 03): it was let go at once, and is not what was lent");
        neverLetIn();
        for (var unread : List.of("0 usb:v1234p0204d0100dc00dsc00dp00ic08isc06ip50", "0 usb:v1234p0204d0100dc00dsc00dp00ic08isc06ip50in00;reboot", "0 something else", "0")) {
            m.arrives(DevicesRig.descriptors(0, 8));
            m.arrivesWithParts(unread);
            assertThat(take("any")).as(unread).isEqualTo("hermod: what arrived could not be read, and was let go");
            neverLetIn();
        }
        m.arrives(DevicesRig.descriptors(0, 8));
        m.arrivesWithParts();
        assertThat(take("any")).isEqualTo("hermod: what arrived shows no part of itself here, and was let go");
    }

    @Test
    void where_the_drivers_of_the_kernel_cannot_be_looked_up_nothing_is_borrowed() throws Exception {
        m.arrives(DevicesRig.of(0x0b95, 0x1790, 0, 8));
        Files.delete(m.modules.resolve("modules.dep"));
        assertThat(take("known")).isEqualTo("hermod: the drivers of this machine's kernel cannot be looked up, so nothing is borrowed");
        Files.writeString(m.modules.resolve("modules.dep"), "");
        Files.delete(m.modules.resolve("modules.alias"));
        assertThat(take("known")).isEqualTo("hermod: the drivers of this machine's kernel cannot be looked up, so nothing is borrowed");
        assertThat(m.ran()).noneMatch(l -> l.startsWith("modprobe") || l.startsWith("systemd-run"));
    }

    @Test
    void where_the_kernel_will_not_hold_back_the_parts_of_what_comes_nothing_is_attached() throws Exception {
        m.standIn("modprobe", "vhci-hcd");
        var hub = m.sys.resolve(DevicesRig.VHCI).resolve("usb8/interface_authorized_default");
        Files.delete(hub);
        Files.createSymbolicLink(hub, Path.of("/proc/version"));
        m.ran();
        m.arrives(DevicesRig.descriptors(0, 8));
        assertThat(take("known")).isEqualTo("hermod: the kernel here cannot be told to hold back what is borrowed, so nothing is borrowed");
        assertThat(m.ran()).noneMatch(l -> l.startsWith("systemd-run"));
    }

    @Test
    void a_device_that_changes_while_it_is_let_in_is_let_go() throws Exception {
        m.says("changing-device");
        m.arrives(DevicesRig.descriptors(0, 8));
        // Its number is read through a pipe: before it was let in it says one, afterwards another, as a device would that
        // went away and another came at its place.
        var serves = new Thread(() -> {
            var number = m.arrived("7-1").resolve("devnum");
            var authorized = m.arrived("7-1").resolve("authorized");
            try {
                for (int i = 0; i < 400 && !Files.exists(number); i++) Thread.sleep(25);
                if (Files.isRegularFile(number)) return; // not the device that this test makes
                try (var out = new FileOutputStream(number.toFile())) { out.write("2\n".getBytes(StandardCharsets.US_ASCII)); }
                // Once it was let in, and not before: the one who read the first has closed it by then.
                for (int i = 0; i < 400 && !Files.readString(authorized).strip().equals("1"); i++) Thread.sleep(25);
                try (var out = new FileOutputStream(number.toFile())) { out.write("3\n".getBytes(StandardCharsets.US_ASCII)); }
            } catch (Exception gone) { /* the test says what it found */ }
        });
        serves.setDaemon(true);
        serves.start();
        try {
            assertThat(take("known")).isEqualTo("hermod: what arrived changed while it was let in, and was let go");
            assertThat(m.letGo("7-1").resolve("authorized")).as("and it is not listened to any more").content().isEqualTo("0\n");
            assertThat(m.letGo("7-1").resolve("7-1:1.0/authorized")).content().isEqualTo("0\n");
            assertThat(m.sys.resolve("bus/usb/drivers_probe")).content().isEmpty();
        } finally {
            serves.join(5000);
            if (serves.isAlive()) { try (var unblock = new FileInputStream(m.letGo("7-1").resolve("devnum").toFile())) { unblock.readAllBytes(); } }
        }
    }

    @Test
    void a_device_that_keeps_the_helper_waiting_while_it_is_let_in_is_let_go_within_the_time_of_a_request() throws Exception {
        m.patience = 3;
        m.says("slow-device"); // letting it in does not end: the kernel would be at it as long as the device answers slowly
        m.arrives(DevicesRig.descriptors(0, 8));
        long began = System.nanoTime();
        try {
            assertThat(take("known")).isEqualTo("hermod: what arrived took too long to be let in, and was let go");
            assertThat(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - began)).as("within the time, and what it is at does not hold it").isLessThan(10);
            assertThat(m.arrived("7-1")).doesNotExist();
            assertThat(m.active("hermod-usb-take-loan1")).isFalse();
            assertThat(m.part("7-1", 0)).doesNotExist();
            assertThat(m.letGo("7-1").resolve("7-1:1.0/authorized")).content().isEqualTo("0\n");
        } finally {
            // What it left at work, waiting for the device, ends when the device answers at last.
            var p = new ProcessBuilder("timeout", "5", "cat", m.letGo("7-1").resolve("authorized").toString()).redirectErrorStream(true).start();
            Ends.said(p, 30);
            p.waitFor(10, TimeUnit.SECONDS);
        }
        // And the next request is not held by it.
        m.saysNoMore("slow-device");
        m.patience = 20;
        assertThat(take("known")).isEqualTo("7-1");
    }
}
