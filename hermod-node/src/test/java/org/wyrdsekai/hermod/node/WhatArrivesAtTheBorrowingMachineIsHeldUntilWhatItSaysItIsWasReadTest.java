package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * At the machine that borrows, what the machine that lends says a device is need not be what arrives: a machine that
 * lies could hand over something that types, and the borrowing machine would obey it. So the helper as root tells the
 * kernel to listen to nothing new on the controller for borrowed devices before it attaches anything; reads what
 * arrived says that it is; and lets the kernel listen only if every part of it is of a kind that is taken. Storage,
 * sound, pictures, printers and video are taken; anything else only when the person who borrows said so; a keyboard, a
 * mouse or a hub never, whoever says what. What is not taken is let go at once, and the person is told what it said
 * that it was.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatArrivesAtTheBorrowingMachineIsHeldUntilWhatItSaysItIsWasReadTest {

    @TempDir Path dir;
    private DevicesRig m;
    private Path way;

    @BeforeEach
    void aMachineThatBorrowsDevicesOfAnyKindWhereThePersonSaysSo() throws Exception {
        DevicesRig.assumeItCanRun();
        m = new DevicesRig(dir);
        m.setUpFor("borrow", "any");
        way = m.way("loan1234");
    }

    @AfterEach
    void close() { if (m != null) m.close(); }

    private String take(String kind) throws Exception { return m.asked("usb-take " + way + " 3-3.5 " + kind); }

    @Test
    void storage_is_attached_held_back_read_and_only_then_listened_to_and_let_go_again() throws Exception {
        m.arrives(DevicesRig.descriptors(0, 8));
        assertThat(take("known")).isEqualTo("7-1");
        assertThat(m.ran()).containsSubsequence("modprobe vhci-hcd", "systemd-run hermod-usb-take-loan1234");
        assertThat(Files.readString(dir.resolve("held-when-attached")).strip()).as("both hubs of the controller listened to nothing new when it was attached").isEqualTo("0 0");
        assertThat(m.arrived("7-1").resolve("authorized")).as("and once it was read, the kernel listens to it").content().isEqualTo("1\n");
        // What carries it runs in a network of its own, as the service's account, and goes to the way of this loan alone.
        assertThat(m.unit("hermod-usb-take-loan1234")).containsSubsequence(m.bin.resolve("unshare").toString(), "-n", "/bin/sh", "-c", "<script>", "sh",
            m.bin.resolve("ip").toString(), m.bin.resolve("setpriv").toString(), "root", m.bin.resolve("socat").toString(), way.toString(), m.bin.resolve("usbip").toString(), "3-3.5");
        assertThat(Files.readString(DevicesRig.SCRIPT)).contains("\"$2\" --reuid=\"$3\" --regid=\"$3\" --clear-groups --no-new-privs \"$4\" TCP-LISTEN:3240,bind=127.0.0.1,reuseaddr \"UNIX-CONNECT:$5\" &")
            .contains("\"$6\" attach -r 127.0.0.1 -b \"$7\"");

        assertThat(m.asked("usb-give " + way)).isEqualTo("ok");
        assertThat(m.ran()).containsSubsequence("usbip port", "usbip detach -p 1", "systemctl stop hermod-usb-take-loan1234.service");
        assertThat(m.arrived("7-1")).doesNotExist();
        assertThat(m.active("hermod-usb-take-loan1234")).isFalse();
        assertThat(m.asked("usb-give " + way)).as("said again, nothing is said").isEqualTo("ok");
        assertThat(m.ran()).doesNotContain("usbip detach -p 1");
    }

    @Test
    void a_device_that_says_it_is_a_keyboard_is_let_go_at_once_and_never_listened_to_whatever_the_borrower_allowed() throws Exception {
        for (var kind : List.of("known", "any")) {
            for (var says : List.of(DevicesRig.descriptors(0, 3), DevicesRig.descriptors(0, 8, 3), DevicesRig.descriptors(0, 1, 1, 3))) {
                m.arrives(says);
                assertThat(take(kind)).as(kind).isEqualTo("hermod: what arrived says that it is a keyboard, a mouse or the like (class 03): it was let go at once, and is not what was lent");
                assertThat(m.letGo("7-1").resolve("authorized")).as("the kernel never listened to it").content().isEqualTo("0\n");
                assertThat(m.ran()).containsSubsequence("usbip detach -p 1", "systemctl stop hermod-usb-take-loan1234.service");
                assertThat(m.arrived("7-1")).doesNotExist();
            }
        }
        for (var hub : List.of(DevicesRig.descriptors(9, 9), DevicesRig.descriptors(0, 8, 9), DevicesRig.descriptors(9, 8))) {
            m.arrives(hub);
            assertThat(take("any")).isEqualTo("hermod: what arrived says that it is a hub (class 09): it was let go at once, and is not what was lent");
            assertThat(m.letGo("7-1").resolve("authorized")).content().isEqualTo("0\n");
        }
    }

    @Test
    void what_is_known_is_taken_and_anything_else_only_when_whoever_borrows_it_said_so() throws Exception {
        for (int known : new int[]{0x01, 0x06, 0x07, 0x08}) {
            m.arrives(DevicesRig.descriptors(0, known));
            assertThat(take("known")).as("class %02x", known).isEqualTo("7-1");
            m.asked("usb-give " + way);
        }
        m.arrives(DevicesRig.descriptors(0xef, 0x08, 0x07)); // storage and a printer, as one device of more than one kind
        assertThat(take("known")).isEqualTo("7-1");
        m.asked("usb-give " + way);

        for (var other : List.of(List.of("ff", "of a kind that only its maker knows"), List.of("02", "a modem or a network card"), List.of("0a", "the data of a modem or a network card"),
                List.of("fe", "a device for its own firmware and the like"), List.of("dc", "a device for finding faults"))) {
            m.arrives(DevicesRig.descriptors(0, 0x07, Integer.parseInt(other.get(0), 16))); // a printer, and something else in it
            assertThat(take("known")).as(other.get(0)).isEqualTo("hermod: what arrived says that it is " + other.get(1) + " (class " + other.get(0) + "), " + UsbCarrier.ONLY_WHEN_SAID);
            assertThat(m.letGo("7-1").resolve("authorized")).content().isEqualTo("0\n");
            assertThat(take("any")).as("when the person who borrows said so").isEqualTo("7-1");
            assertThat(m.arrived("7-1").resolve("authorized")).content().isEqualTo("1\n");
            m.asked("usb-give " + way);
        }
    }

    @Test
    void what_says_nothing_of_itself_or_cannot_be_read_is_let_go() throws Exception {
        m.arrives(DevicesRig.descriptors(0));
        assertThat(take("any")).isEqualTo("hermod: what arrived says of itself that it does nothing, and was let go");
        var cut = DevicesRig.descriptors(0, 8);
        m.arrives(java.util.Arrays.copyOf(cut, cut.length - 3));
        assertThat(take("any")).isEqualTo("hermod: what arrived could not be read, and was let go");
        m.arrives(new byte[]{9, 1, 2});
        assertThat(take("any")).isEqualTo("hermod: what arrived could not be read, and was let go");
        assertThat(m.letGo("7-1").resolve("authorized")).content().isEqualTo("0\n");
    }

    @Test
    void what_does_not_come_or_comes_more_than_once_is_not_taken() throws Exception {
        m.says("attach-fails");
        assertThat(take("known")).isEqualTo("hermod: the device did not come: the machine that lends it may have taken it back");
        m.saysNoMore("attach-fails");
        m.arrives(DevicesRig.descriptors(0, 8));
        Files.write(dir.resolve("arrives-too"), DevicesRig.descriptors(0, 8));
        assertThat(take("known")).isEqualTo("hermod: more than one device came, and none of them is taken");
        assertThat(m.letGo("7-1").resolve("authorized")).content().isEqualTo("0\n");
        assertThat(m.letGo("7-2").resolve("authorized")).content().isEqualTo("0\n");
        assertThat(m.active("hermod-usb-take-loan1234")).isFalse();
    }

    @Test
    void only_a_path_that_is_the_way_of_a_loan_is_handed_on_and_only_to_a_socat_that_is_the_service() throws Exception {
        for (var no : List.of(dir.resolve("run/usbipd.sock").toString(), "/run/systemd/private", m.lib.resolve("borrowing/loan1234/../loan1234/way").toString(), m.lib.resolve("borrowing/loanx/way").toString(),
                m.lib.resolve("borrowing/loan/way").toString(), m.lib.resolve("borrowing/loan1234/way2").toString(), m.lib.resolve("borrowing/loan1234").toString(), "way", "loan1234/way",
                m.lib.resolve("borrowing/loan123456789012345678901234567/way").toString(), m.lib.resolve("borrowing/loan-1/way").toString())) {
            m.arrives(DevicesRig.descriptors(0, 8));
            assertThat(m.asked("usb-take " + no + " 3-3.5 known")).as(no).isEqualTo("hermod: that is not the way of a loan");
            assertThat(m.asked("usb-give " + no)).as(no).isEqualTo("hermod: that is not the way of a loan");
        }
        assertThat(m.ran()).as("nothing was loaded or attached for any of them").noneMatch(l -> l.startsWith("modprobe") || l.startsWith("systemd-run") || l.contains("attach"));

        // What lies at a path of that shape is not looked at by root, which never opens it: a link, or a file that is no
        // socket, goes to a socat that runs as the service's account with no right of its own, in a sandbox no wider than
        // the service's, and so reaches nothing that the service could not reach by itself.
        Files.createDirectories(m.lib.resolve("borrowing/loan55"));
        Files.createSymbolicLink(m.lib.resolve("borrowing/loan55/way"), Path.of("/run/systemd/private"));
        m.arrives(DevicesRig.descriptors(0, 8));
        assertThat(m.asked("usb-take " + m.lib.resolve("borrowing/loan55/way") + " 3-3.5 known")).isEqualTo("7-1");
        var words = m.unit("hermod-usb-take-loan55");
        assertThat(words).containsSubsequence(m.bin.resolve("setpriv").toString(), "root", m.bin.resolve("socat").toString(), m.lib.resolve("borrowing/loan55/way").toString());
        assertThat(m.script("hermod-usb-take-loan55")).contains("\"$2\" --reuid=\"$3\" --regid=\"$3\" --clear-groups --no-new-privs \"$4\" TCP-LISTEN:3240,bind=127.0.0.1,reuseaddr \"UNIX-CONNECT:$5\" &");
        assertThat(words).as("the sandbox of the service, but for its capabilities, which the parts as root need and socat has none of")
            .contains("NoNewPrivileges=yes", "ProtectSystem=strict", "ProtectHome=yes", "PrivateTmp=yes", "ProtectKernelModules=yes", "ProtectControlGroups=yes", "RestrictSUIDSGID=yes",
                "RestrictAddressFamilies=AF_UNIX AF_INET AF_INET6 AF_NETLINK", "UMask=0077", "MemoryMax=64M", "ReadWritePaths=" + m.vhciState)
            .noneMatch(w -> w.startsWith("ReadWritePaths=") && !w.equals("ReadWritePaths=" + m.vhciState));
        assertThat(Files.readString(DevicesRig.SCRIPT)).as("and root looks at nothing at that path").doesNotContain("readlink -f \"$1\"").doesNotContain("[ -S \"$1\" ]");
    }

    @Test
    void a_bus_id_that_is_not_one_and_a_kind_that_is_neither_is_refused_and_nothing_is_done() throws Exception {
        for (var no : List.of("3", "-1", "3-", "3-3.", "3-.3", "3.3-1", "3-3-3", "3-3..5", "a-b", "3-3;reboot", "$(reboot)", "../3-3", "1-" + "1.".repeat(20) + "1")) {
            assertThat(m.asked("usb-take " + way + " " + no + " known")).as(no).isEqualTo("hermod: that is not a bus id");
        }
        for (var no : List.of("all", "KNOWN", "known;any", "")) {
            assertThat(m.asked(("usb-take " + way + " 3-3.5 " + no).strip())).as(no).startsWith("hermod: ");
        }
        assertThat(m.ran()).isEmpty();
    }

    @Test
    void a_late_give_up_lets_go_of_its_own_loan_and_never_of_the_next_one_at_the_same_bus() throws Exception {
        m.arrives(DevicesRig.descriptors(0, 8));
        assertThat(take("known")).isEqualTo("7-1");
        // Its way died: the connection with it, and the device went with that. The next loan has the same bus here.
        m.ran();
        m.standIn("systemctl", "stop", "hermod-usb-take-loan1234.service");
        var next = m.way("loan5678");
        assertThat(m.asked("usb-take " + next + " 3-3.5 known")).isEqualTo("7-1");
        m.ran();

        assertThat(m.asked("usb-give " + way)).as("the first loan is given up late").isEqualTo("ok");
        assertThat(m.ran()).noneMatch(l -> l.startsWith("usbip detach")).doesNotContain("systemctl stop hermod-usb-take-loan5678.service");
        assertThat(m.arrived("7-1")).as("the next loan's device stays").exists();
        assertThat(m.active("hermod-usb-take-loan5678")).isTrue();
    }

    @Test
    void a_controller_that_somebody_else_loaded_is_put_back_by_remove_as_it_was_and_stays_loaded() throws Exception {
        m.standIn("modprobe", "vhci-hcd"); // somebody else loaded it, and lets in what comes
        m.ran();
        m.arrives(DevicesRig.descriptors(0, 8));
        assertThat(take("known")).isEqualTo("7-1");
        assertThat(m.ran()).noneMatch(l -> l.startsWith("modprobe"));
        assertThat(m.run.resolve("held/usb7")).content().isEqualTo("1\n");
        assertThat(m.root("remove").last()).startsWith("ok");
        assertThat(m.sys.resolve(DevicesRig.VHCI).resolve("usb7/authorized_default")).content().isEqualTo("1\n");
        assertThat(m.sys.resolve(DevicesRig.VHCI).resolve("usb8/authorized_default")).content().isEqualTo("1\n");
        assertThat(m.ran()).as("and it stays loaded: it was not this that loaded it").noneMatch(l -> l.startsWith("modprobe -r"));
        assertThat(m.letGo("7-1")).as("what was borrowed was let go first").exists();
    }

    @Test
    void where_the_kernel_will_not_be_told_to_hold_back_nothing_is_attached() throws Exception {
        m.standIn("modprobe", "vhci-hcd");
        var hub = m.sys.resolve(DevicesRig.VHCI).resolve("usb8/authorized_default");
        Files.delete(hub);
        Files.createSymbolicLink(hub, Path.of("/proc/version")); // it reads as something else than 0 whatever is written to it
        m.ran();
        m.arrives(DevicesRig.descriptors(0, 8));
        assertThat(take("known")).isEqualTo("hermod: the kernel here cannot be told to hold back what is borrowed, so nothing is borrowed");
        assertThat(m.ran()).noneMatch(l -> l.startsWith("systemd-run"));
    }
}
