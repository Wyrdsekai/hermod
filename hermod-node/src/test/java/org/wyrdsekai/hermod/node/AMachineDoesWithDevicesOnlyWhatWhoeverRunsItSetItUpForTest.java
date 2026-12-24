package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The service that asks the helper as root may have been taken over, and serves whatever it likes at a socket of its
 * own. So what the helper does for it is what whoever runs the machine said when they set it up, written where root
 * alone writes: a machine set up only to lend attaches nothing, one set up only to borrow binds nothing, and a device of
 * any kind is taken only where root said so as well as the person who borrows. The service alone cannot say it.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class AMachineDoesWithDevicesOnlyWhatWhoeverRunsItSetItUpForTest {

    @TempDir Path dir;
    private DevicesRig m;
    private Path way;

    @BeforeEach
    void aMachineWithAReaderAndAWayOfALoan() throws Exception {
        DevicesRig.assumeItCanRun();
        m = new DevicesRig(dir);
        m.plug("3-3.5", "1234:0204", 0, 8);
        m.listed("reader", "usb 1234:0204");
        way = m.way("loan1");
        m.arrives(DevicesRig.descriptors(0, 8));
    }

    @AfterEach
    void close() { if (m != null) m.close(); }

    private void nothingWasAttachedOrLoaded() throws Exception {
        assertThat(m.ran()).noneMatch(l -> l.startsWith("modprobe") || l.startsWith("systemd-run") || l.startsWith("usbip"));
        assertThat(m.sys.resolve(DevicesRig.VHCI)).doesNotExist();
    }

    @Test
    void a_machine_set_up_only_to_lend_attaches_nothing_whatever_its_service_serves() throws Exception {
        m.setUpFor("borrow", null);
        for (var kind : List.of("known", "any")) {
            assertThat(m.asked("usb-take " + way + " 1-1 " + kind)).isEqualTo("hermod: this machine was not set up to borrow devices");
            assertThat(m.asked("usb-give " + way)).isEqualTo("hermod: this machine was not set up to borrow devices");
        }
        nothingWasAttachedOrLoaded();
        assertThat(m.asked("usb-lend reader")).as("and it lends what it was set up to lend").startsWith("3-3.5 ");
    }

    @Test
    void a_machine_set_up_only_to_borrow_binds_nothing() throws Exception {
        m.setUpFor("lend", null);
        assertThat(m.asked("usb-lend reader")).isEqualTo("hermod: this machine was not set up to lend devices");
        assertThat(m.asked("usb-back reader")).isEqualTo("hermod: this machine was not set up to lend devices");
        assertThat(m.ran()).noneMatch(l -> l.startsWith("usbip") || l.startsWith("modprobe") || l.startsWith("systemd-run"));
        assertThat(m.sys.resolve("bus/usb/drivers/usbip-host/3-3.5")).doesNotExist();
        assertThat(m.asked("usb-take " + way + " 1-1 known")).as("and it borrows").isEqualTo("7-1");
    }

    @Test
    void a_device_of_any_kind_is_taken_only_where_root_said_so_and_the_request_alone_is_not_enough() throws Exception {
        m.arrives(DevicesRig.descriptors(0, 0xff));
        assertThat(m.asked("usb-take " + way + " 1-1 any")).isEqualTo("hermod: a device of any kind " + UsbCarrier.ONLY_WHERE_SET_UP);
        nothingWasAttachedOrLoaded();

        m.setUpFor("borrow", "any");
        assertThat(m.asked("usb-take " + way + " 1-1 any")).as("where root said so, and the person too").isEqualTo("7-1");
    }

    @Test
    void what_arrives_of_a_kind_that_is_taken_only_when_it_was_said_is_refused_in_words_that_say_who_can_say_it() throws Exception {
        m.arrives(DevicesRig.descriptors(0, 0xff));
        assertThat(m.asked("usb-take " + way + " 1-1 known")).as("root did not say it: the person's word would not be enough")
            .isEqualTo("hermod: what arrived says that it is of a kind that only its maker knows (class ff), which " + UsbCarrier.ONLY_WHERE_SET_UP);
        m.setUpFor("borrow", "any");
        assertThat(m.asked("usb-take " + way + " 1-1 known")).as("root said it: the person may")
            .isEqualTo("hermod: what arrived says that it is of a kind that only its maker knows (class ff), " + UsbCarrier.ONLY_WHEN_SAID);
    }

    @Test
    void what_it_was_set_up_for_is_written_down_by_root_and_nothing_that_another_wrote_is_believed() throws Exception {
        m.setUpFor("lend", null);
        m.setUpFor("borrow", null);
        for (var no : List.of(List.of("setup"), List.of("setup", "any"), List.of("setup", "lend", "any"), List.of("setup", "borrow", "all"), List.of("setup", "borrow", "any", "more"))) {
            var said = m.root(no.toArray(String[]::new));
            assertThat(said.code()).as(String.join(" ", no)).isNotZero();
            assertThat(said.last()).as(String.join(" ", no)).isEqualTo("hermod: devices.sh setup lend, or devices.sh setup borrow [any]");
        }
        assertThat(m.root("setup", "lend").last()).startsWith("ok");
        assertThat(m.list.resolve(".lend")).content().isEqualTo("yes\n");
        assertThat(m.list.resolve(".borrow")).as("lending says nothing of borrowing").doesNotExist();
        assertThat(m.root("setup", "borrow", "any").last()).startsWith("ok");
        assertThat(m.list.resolve(".borrow")).content().isEqualTo("any\n");
        assertThat(m.root("setup", "borrow").last()).startsWith("ok");
        assertThat(m.list.resolve(".borrow")).as("said again without it, it is narrowed again").content().isEqualTo("known\n");
        assertThat(m.root("setup", "lend").last()).startsWith("ok");
        assertThat(m.list.resolve(".borrow")).as("and lending leaves it as it is").content().isEqualTo("known\n");
        assertThat(Files.getPosixFilePermissions(m.list.resolve(".borrow"))).isEqualTo(PosixFilePermissions.fromString("rw-r--r--"));

        // Written by somebody else, or in words that are not its own: not believed.
        m.ran();
        m.arrives(DevicesRig.descriptors(0, 0xff));
        Files.setPosixFilePermissions(m.list.resolve(".borrow"), PosixFilePermissions.fromString("rw-rw-rw-"));
        Files.writeString(m.list.resolve(".borrow"), "any\n");
        assertThat(m.asked("usb-take " + way + " 1-1 any")).isEqualTo("hermod: this machine was not set up to borrow devices");
        Files.setPosixFilePermissions(m.list.resolve(".borrow"), PosixFilePermissions.fromString("rw-r--r--"));
        for (var not : List.of("any more", "ANY", "yes", "")) {
            Files.writeString(m.list.resolve(".borrow"), not + "\n");
            assertThat(m.asked("usb-take " + way + " 1-1 known")).as("'%s'", not).isEqualTo("hermod: this machine was not set up to borrow devices");
        }
        Files.delete(m.list.resolve(".borrow"));
        Files.createSymbolicLink(m.list.resolve(".borrow"), dir.resolve("elsewhere"));
        Files.writeString(dir.resolve("elsewhere"), "any\n");
        assertThat(m.asked("usb-take " + way + " 1-1 any")).isEqualTo("hermod: this machine was not set up to borrow devices");
        Files.writeString(m.list.resolve(".lend"), "no\n");
        assertThat(m.asked("usb-lend reader")).isEqualTo("hermod: this machine was not set up to lend devices");
        nothingWasAttachedOrLoaded();
    }
}
