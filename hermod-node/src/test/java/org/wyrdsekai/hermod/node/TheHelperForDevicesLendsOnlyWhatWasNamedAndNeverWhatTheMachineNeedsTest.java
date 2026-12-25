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
 * At the machine that lends, the helper as root ({@code devices.sh}) takes from the machine the one device that root
 * wrote down for a name, and gives it back. The service hands it a name and nothing else. Whatever root wrote down, and
 * whatever the service asks, it never lends a keyboard, a mouse or the like, nor a hub, nor a disk that is in use on
 * the machine, nor what the machine's network goes out through; nor a device of which there are two, or none. Each
 * refusal is in words, and nothing is taken from the machine for it.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class TheHelperForDevicesLendsOnlyWhatWasNamedAndNeverWhatTheMachineNeedsTest {

    @TempDir Path dir;
    private DevicesRig m;

    @BeforeEach
    void aMachineWithACardReader() throws Exception {
        DevicesRig.assumeItCanRun();
        m = new DevicesRig(dir);
        m.plug("3-3.5", "1234:0204", 0, 8); // storage, and nothing else
        m.listed("reader", "usb 1234:0204");
    }

    @AfterEach
    void close() { if (m != null) m.close(); }

    /** Nothing was taken from the machine, and nothing was started or loaded for it. */
    private void nothingWasTaken() throws Exception {
        assertThat(m.ran()).noneMatch(l -> l.startsWith("usbip bind") || l.startsWith("modprobe") || l.startsWith("systemd-run"));
        assertThat(m.sys.resolve("bus/usb/drivers/usbip-host/3-3.5")).doesNotExist();
    }

    @Test
    void it_takes_the_one_device_that_a_name_is_from_the_machine_and_hands_it_over_at_a_socket_of_its_own_and_gives_it_back() throws Exception {
        assertThat(m.asked("usb-lend reader")).isEqualTo("3-3.5 " + m.run.resolve("handing/usbipd.sock"));
        assertThat(m.ran()).containsExactly(
            "modprobe usbip-host",
            "systemctl is-active --quiet hermod-usbipd.service",
            "systemd-run hermod-usbipd",
            "usbip bind -b 3-3.5");
        assertThat(m.sys.resolve("bus/usb/drivers/usbip-host/3-3.5")).as("it is bound to what hands it over").exists();
        // What hands it over runs in a network of its own, and is reached only at a socket beside it, for root and the service.
        assertThat(m.unit("hermod-usbipd")).containsSubsequence(m.bin.resolve("unshare").toString(), "-n", "/bin/sh", "-c", "<script>", "sh").contains(m.run.resolve("handing/usbipd.sock").toString(), "root");
        var script = Files.readString(DevicesRig.SCRIPT);
        assertThat(script).contains("\"UNIX-LISTEN:$4,fork,unlink-early,user=root,group=$5,mode=660\" TCP:127.0.0.1:3240");

        assertThat(m.asked("usb-back reader")).isEqualTo("ok");
        assertThat(m.ran()).as("and the part of the kernel that it loaded for it goes again").containsExactly("usbip unbind -b 3-3.5", "systemctl stop hermod-usbipd.service", "modprobe -r usbip-host");
        assertThat(m.sys.resolve("module/usbip_host")).doesNotExist();
        assertThat(m.sys.resolve("bus/usb/drivers/usbip-host/3-3.5")).as("back with the machine").doesNotExist();
        assertThat(m.asked("usb-back reader")).as("said again, nothing more happens").isEqualTo("ok");
        assertThat(m.ran()).doesNotContain("usbip unbind -b 3-3.5");
    }

    @Test
    void what_hands_devices_over_is_stopped_only_when_nothing_is_bound_to_it_any_more() throws Exception {
        m.plug("3-4", "abcd:0001", 0, 1); // speakers
        m.asked("usb-lend reader");
        m.standIn("usbip", "bind", "-b", "3-4"); // bound by hand, by somebody else
        m.ran();
        m.asked("usb-back reader");
        assertThat(m.ran()).as("something else is bound to it still").doesNotContain("systemctl stop hermod-usbipd.service", "modprobe -r usbip-host");
        m.standIn("usbip", "unbind", "-b", "3-4");
        m.asked("usb-back reader");
        assertThat(m.ran()).contains("systemctl stop hermod-usbipd.service", "modprobe -r usbip-host");
    }

    @Test
    void while_one_device_is_bound_no_other_is_lent_whatever_the_service_believes() throws Exception {
        m.plug("3-4", "abcd:0001", 0, 1); // speakers
        m.listed("sound", "usb abcd:0001");
        assertThat(m.asked("usb-lend reader")).startsWith("3-3.5 ");
        m.ran();
        // What hands them over hands any that is bound to whoever asks for it: the service that failed to give the reader
        // back, or never asked, does not make it two.
        assertThat(m.asked("usb-lend sound")).isEqualTo("hermod: another USB device of this machine is lent now");
        assertThat(m.ran()).noneMatch(l -> l.startsWith("usbip bind"));
        assertThat(m.sys.resolve("bus/usb/drivers/usbip-host/3-4")).doesNotExist();
        assertThat(m.asked("usb-lend reader")).as("the same one again is given back first, and lent").startsWith("3-3.5 ");
        m.asked("usb-back reader");
        assertThat(m.asked("usb-lend sound")).as("once it is back").startsWith("3-4 ");
    }

    @Test
    void anything_with_a_keyboard_a_mouse_or_the_like_in_it_is_never_lent_however_it_was_written_down() throws Exception {
        m.plug("3-6", "046d:c52b", 0, 3);        // a receiver for a keyboard and a mouse
        m.plug("3-7", "0d8c:0014", 0, 1, 1, 3);  // speakers with buttons, which are a keyboard of a kind
        m.plug("3-8", "1050:0407", 0, 11, 3);    // a security key
        for (var id : List.of("046d:c52b", "0d8c:0014", "1050:0407")) {
            var said = m.root("add", "pad", "usb", id);
            assertThat(said.code()).isNotZero();
            assertThat(said.last()).as(id).isEqualTo("hermod: it is a keyboard, a mouse or the like (class 03), and that is never lent");
            assertThat(m.list.resolve("pad")).as("and it is not written down").doesNotExist();
            // Written down by hand, or by somebody who got round add: the service asks for it, and it is not lent all the same.
            m.listed("pad", "usb " + id);
            assertThat(m.asked("usb-lend pad")).isEqualTo("hermod: it is a keyboard, a mouse or the like (class 03), and that is never lent");
            Files.delete(m.list.resolve("pad"));
        }
        assertThat(m.ran()).noneMatch(l -> l.startsWith("usbip bind") || l.startsWith("modprobe") || l.startsWith("systemd-run"));
    }

    @Test
    void a_hub_is_never_lent_whether_it_says_so_of_itself_or_of_one_of_its_parts() throws Exception {
        m.plug("3-9", "05e3:0608", 9, 9);
        m.plug("3-10", "05e3:0610", 0, 8, 9);
        m.plug("3-12", "05e3:0612", 9, 8); // a hub by what it says of itself, whatever its part says
        for (var id : List.of("05e3:0608", "05e3:0610", "05e3:0612")) {
            m.listed("hub", "usb " + id);
            assertThat(m.asked("usb-lend hub")).as(id).isEqualTo("hermod: it is a hub (class 09), and that is never lent");
            assertThat(m.root("add", "hub", "usb", id).last()).isEqualTo("hermod: it is a hub (class 09), and that is never lent");
        }
        nothingWasTaken();
    }

    @Test
    void a_disk_in_it_that_is_mounted_or_swapped_to_or_has_something_built_on_it_is_never_lent() throws Exception {
        m.disk("3-3.5", "sdb", 2);
        assertThat(m.root("add", "reader", "usb", "1234:0204").last()).as("nothing on it is in use yet").isEqualTo("ok");

        // Mounted, as the kernel numbers it: from a name that says nothing of which disk it is.
        Files.writeString(m.proc.resolve("self/mountinfo"), "36 22 8:17 / /media/sam/stick rw,nosuid - vfat /dev/root rw\n", java.nio.file.StandardOpenOption.APPEND);
        var inUse = "hermod: a disk in it is in use here: something on it is mounted or swapped to, or something is built on it. Unmount it first";
        assertThat(m.asked("usb-lend reader")).isEqualTo(inUse);
        assertThat(m.root("add", "reader", "usb", "1234:0204").last()).isEqualTo(inUse);
        nothingWasTaken();

        // Mounted by btrfs, which shows numbers of its own: known by the name of what was mounted.
        Files.writeString(m.proc.resolve("self/mountinfo"), "22 1 0:21 / / rw - ext4 /dev/nvme0n1p2 rw\n37 22 0:45 / /data rw - btrfs /dev/sdb2 rw\n");
        assertThat(m.asked("usb-lend reader")).isEqualTo(inUse);

        // Swapped to.
        Files.writeString(m.proc.resolve("self/mountinfo"), "22 1 0:21 / / rw - ext4 /dev/nvme0n1p2 rw\n");
        m.swappedTo("/dev/sdb2                               partition\t8388604\t\t0\t\t-2");
        assertThat(m.asked("usb-lend reader")).isEqualTo(inUse);

        // Something built on it, such as an encrypted disk that is open, or a volume of LVM.
        Files.writeString(m.proc.resolve("swaps"), "Filename\t\t\t\tType\t\tSize\t\tUsed\t\tPriority\n");
        Files.createDirectories(m.sys.resolve("class/block/sdb1/holders/dm-0"));
        assertThat(m.asked("usb-lend reader")).isEqualTo(inUse);
        nothingWasTaken();

        // And when none of that is so any more, it is lent.
        Files.delete(m.sys.resolve("class/block/sdb1/holders/dm-0"));
        assertThat(m.asked("usb-lend reader")).startsWith("3-3.5 ");
    }

    @Test
    void a_disk_of_another_device_in_use_does_not_keep_this_one_from_being_lent() throws Exception {
        m.plug("3-3.50", "abcd:0002", 0, 8);
        m.disk("3-3.50", "sdc", 1);
        m.mounted("36 22 8:17 / /media/sam/other rw - vfat /dev/sdc1 rw");
        assertThat(m.asked("usb-lend reader")).as("3-3.5 is not 3-3.50").startsWith("3-3.5 ");
    }

    @Test
    void what_the_machines_network_goes_out_through_is_never_lent_whatever_was_said() throws Exception {
        m.plug("3-2", "0bda:8153", 0, 2, 10); // a network card, which whoever runs the machine said may be lent
        m.networkCard("3-2", "enx1");
        m.listed("net", "usb 0bda:8153 any");
        assertThat(m.asked("usb-lend net")).as("not while the network goes out elsewhere").startsWith("3-2 ");
        m.asked("usb-back net");
        m.ran();

        m.routeThrough("enx1");
        var never = "hermod: this machine's network goes out through it";
        assertThat(m.asked("usb-lend net")).isEqualTo(never);
        assertThat(m.root("add", "net", "usb", "0bda:8153", "any").last()).isEqualTo(never);

        // Also through a bridge that is made of it, and by the route of the new internet.
        Files.writeString(m.proc.resolve("net/route"), "Iface\tDestination\tGateway\n");
        m.bridge("br0", "enx1");
        m.routeThrough("br0");
        assertThat(m.asked("usb-lend net")).isEqualTo(never);
        Files.writeString(m.proc.resolve("net/route"), "Iface\tDestination\tGateway\n");
        Files.writeString(m.proc.resolve("net/ipv6_route"), "00000000000000000000000000000000 00 00000000000000000000000000000000 00 fe800000000000000000000000000001 00000400 00000001 00000000 00000003     enx1\n");
        assertThat(m.asked("usb-lend net")).isEqualTo(never);
        assertThat(m.ran()).noneMatch(l -> l.startsWith("usbip bind"));
        assertThat(m.asked("usb-lend reader")).as("and the reader is not what the network goes through").startsWith("3-3.5 ");
    }

    @Test
    void of_two_devices_with_one_maker_and_product_or_of_none_nothing_is_lent() throws Exception {
        m.plug("3-11", "1234:0204", 0, 8);
        var two = "hermod: two devices here have that maker and product, and this does not guess which of them is meant";
        assertThat(m.asked("usb-lend reader")).isEqualTo(two);
        assertThat(m.root("add", "reader", "usb", "1234:0204").last()).isEqualTo(two);
        nothingWasTaken();

        m.listed("stick", "usb 0781:5581");
        assertThat(m.asked("usb-lend stick")).isEqualTo("hermod: it is not plugged in now");
        var notThere = m.root("add", "stick", "usb", "0781:5581");
        assertThat(notThere.out()).as("written down all the same, and looked at when it is lent").contains("hermod: it is not plugged in now; what it is, is looked at when it is lent");
        assertThat(notThere.last()).isEqualTo("ok");
        assertThat(m.list.resolve("stick")).content().isEqualTo("usb 0781:5581\n");
    }

    @Test
    void only_a_name_that_root_wrote_down_where_root_alone_writes_is_lent() throws Exception {
        assertThat(m.asked("usb-lend stick")).isEqualTo("hermod: it is not lent from this machine");
        for (var bad : List.of("usb 1234:0204 extra", "usb 1234:020", "printer queue_1", "usb", "usb $(reboot)")) {
            m.listed("bad", bad);
            assertThat(m.asked("usb-lend bad")).as(bad).isEqualTo("hermod: what is written here of that device is not understood");
        }
        // Writable by others, or a link to somewhere else: it is not root's alone, and so not believed.
        Files.setPosixFilePermissions(m.list.resolve("reader"), PosixFilePermissions.fromString("rw-rw-rw-"));
        var notRoots = "hermod: what this machine lends is not written where root alone writes: devices.sh setup, as root";
        assertThat(m.asked("usb-lend reader")).isEqualTo(notRoots);
        Files.delete(m.list.resolve("reader"));
        Files.writeString(dir.resolve("elsewhere"), "usb 1234:0204\n");
        Files.createSymbolicLink(m.list.resolve("reader"), dir.resolve("elsewhere"));
        assertThat(m.asked("usb-lend reader")).isEqualTo(notRoots);
        Files.delete(m.list.resolve("reader"));
        m.listed("reader", "usb 1234:0204");
        Files.setPosixFilePermissions(m.list, PosixFilePermissions.fromString("rwxrwxrwx"));
        assertThat(m.asked("usb-lend reader")).isEqualTo(notRoots);
        nothingWasTaken();
    }

    @Test
    void add_and_drop_write_down_a_name_and_take_it_away_and_drop_gives_back_what_is_lent() throws Exception {
        Files.delete(m.list.resolve("reader"));
        for (var no : List.of(List.of("Reader", "usb", "1234:0204"), List.of("r", "usb", "1234:0204"), List.of("rooms", "usb", "1234:0204"), List.of("../x", "usb", "1234:0204"))) {
            assertThat(m.root(("add " + String.join(" ", no)).split(" ")).last()).as(no.get(0)).startsWith("hermod: a device's name is a small word");
        }
        assertThat(m.root("add", "reader", "printer", "1234:0204").last()).isEqualTo("hermod: root lends USB devices, speakers, a screen, a camera, a microphone, storage and a scanner here, and nothing else");
        assertThat(m.root("add", "reader", "usb", "1234:02041").last()).startsWith("hermod: a USB device is found by its maker and product");
        try (var none = Files.list(m.list)) { assertThat(none).as("no name is written down").allMatch(f -> f.getFileName().toString().startsWith(".")); }

        assertThat(m.root("add", "reader", "usb", "1234:0204").last()).isEqualTo("ok");
        assertThat(m.list.resolve("reader")).content().isEqualTo("usb 1234:0204\n");
        assertThat(Files.getPosixFilePermissions(m.list.resolve("reader"))).isEqualTo(PosixFilePermissions.fromString("rw-r--r--"));
        assertThat(m.asked("usb-lend reader")).startsWith("3-3.5 ");
        m.ran();

        assertThat(m.root("drop", "reader").last()).isEqualTo("ok");
        assertThat(m.ran()).as("what was lent of it comes back to the machine").contains("usbip unbind -b 3-3.5", "systemctl stop hermod-usbipd.service");
        assertThat(m.list.resolve("reader")).doesNotExist();
        assertThat(m.asked("usb-lend reader")).isEqualTo("hermod: it is not lent from this machine");
    }

    @Test
    void a_device_that_is_still_bound_from_a_loan_before_is_given_back_first_and_what_cannot_be_taken_is_said() throws Exception {
        m.asked("usb-lend reader");
        m.ran();
        assertThat(m.asked("usb-lend reader")).startsWith("3-3.5 ");
        assertThat(m.ran()).containsSubsequence("usbip unbind -b 3-3.5", "usbip bind -b 3-3.5");
        m.asked("usb-back reader");

        m.says("bind-fails");
        assertThat(m.asked("usb-lend reader")).isEqualTo("hermod: it could not be taken from this machine");
        assertThat(m.ran()).as("and what hands it over is stopped again").contains("systemctl stop hermod-usbipd.service");
    }

    @Test
    void the_one_line_that_it_answers_names_neither_a_device_nor_anybody() throws Exception {
        m.plug("3-6", "046d:c52b", 0, 3);
        m.listed("pad", "usb 046d:c52b");
        for (var request : List.of("usb-lend pad", "usb-lend reader", "usb-back reader", "usb-lend stick")) {
            assertThat(m.asked(request)).doesNotContain("pad").doesNotContain("stick").doesNotContain("046d").doesNotContain("1234:0204");
        }
    }
}
