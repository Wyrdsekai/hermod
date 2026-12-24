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
 * Lending a disk takes it from under whatever uses it here, and lending a network card cuts off what goes through it.
 * Not every use shows where something is mounted or swapped to: a pool of ZFS names the pool and not its disks; RAID,
 * LVM and an encrypted disk hold a disk whether or not they are at work now; btrfs may span disks of which one is
 * named; a loop device reads one; a virtual machine has one open. And a network goes out through a tunnel, or by a
 * route of another table, with no default route to show it. None of them is lent; a network that is at work on a
 * device is lent only where whoever runs the machine said so for it.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ADiskOrANetworkAtWorkHereIsNotLentWhereNoMountShowsItTest {

    @TempDir Path dir;
    private DevicesRig m;
    private static final String HELD = "hermod: a disk in it holds what this machine may use without mounting it there (a pool, an array or a volume of disks, an encrypted disk, or swap), and that is not lent";

    @BeforeEach
    void aMachineWithACardReaderWithADiskInIt() throws Exception {
        DevicesRig.assumeItCanRun();
        m = new DevicesRig(dir);
        m.plug("3-3.5", "1234:0204", 0, 8);
        m.listed("reader", "usb 1234:0204");
        m.disk("3-3.5", "sdb", 2);
    }

    @AfterEach
    void close() { if (m != null) m.close(); }

    private void lentAndBack() throws Exception {
        assertThat(m.asked("usb-lend reader")).startsWith("3-3.5 ");
        m.asked("usb-back reader");
    }

    @Test
    void a_disk_that_the_kernel_holds_without_a_mount_is_not_lent_whatever_is_mounted() throws Exception {
        lentAndBack();
        for (var type : List.of("zfs_member", "linux_raid_member", "LVM2_member", "crypto_LUKS", "swap")) {
            m.holds("sdb2", "DEVNAME=/dev/sdb2", "TYPE=" + type);
            assertThat(m.asked("usb-lend reader")).as(type).isEqualTo(HELD);
            assertThat(m.root("add", "reader", "usb", "1234:0204").last()).as(type).isEqualTo(HELD);
        }
        m.holds("sdb2", "DEVNAME=/dev/sdb2", "TYPE=ext4");
        m.holds("sdb", "DEVNAME=/dev/sdb", "PTTYPE=gpt");
        lentAndBack();
    }

    @Test
    void a_disk_of_btrfs_is_not_lent_while_its_file_system_is_mounted_by_another_of_its_disks() throws Exception {
        var uuid = "0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0";
        m.holds("sdb1", "DEVNAME=/dev/sdb1", "UUID=" + uuid, "TYPE=btrfs");
        lentAndBack();
        Files.createDirectories(m.sys.resolve("fs/btrfs").resolve(uuid)); // mounted, by its first disk, which is not this one
        assertThat(m.asked("usb-lend reader")).isEqualTo(HELD);
        m.holds("sdb1", "DEVNAME=/dev/sdb1", "UUID=../../x", "TYPE=btrfs");
        assertThat(m.asked("usb-lend reader")).as("a name for it that is not one is not looked up").isEqualTo(HELD);
    }

    @Test
    void a_disk_that_a_loop_device_reads_is_not_lent() throws Exception {
        var loop = Files.createDirectories(m.sys.resolve("devices/virtual/block/loop3/loop"));
        Files.createSymbolicLink(m.sys.resolve("class/block/loop3"), loop.getParent());
        Files.writeString(loop.resolve("backing_file"), "/dev/sdc\n");
        lentAndBack();
        Files.writeString(loop.resolve("backing_file"), "/dev/sdb\n");
        assertThat(m.asked("usb-lend reader")).isEqualTo("hermod: a disk in it is read through a loop device here. Take that away first");
    }

    @Test
    void a_disk_that_a_program_has_open_such_as_a_virtual_machine_is_not_lent() throws Exception {
        m.openIn(4242, "sdc1");
        lentAndBack();
        m.ran();
        m.openIn(4343, "sdb1");
        var open = "hermod: a disk in it is open in a program here, such as a virtual machine. Close it first";
        assertThat(m.asked("usb-lend reader")).isEqualTo(open);
        assertThat(m.root("add", "reader", "usb", "1234:0204").last()).isEqualTo(open);
        assertThat(m.ran()).noneMatch(l -> l.startsWith("usbip bind -b 3-3.5"));
    }

    @Test
    void a_device_on_which_a_network_of_this_machine_is_at_work_is_lent_only_where_that_was_said() throws Exception {
        m.plug("3-2", "0b95:1790", 0, 8, 2, 10); // a dock: a disk and a network card in one
        m.networkCard("3-2", "enx2");
        m.listed("dock", "usb 0b95:1790");
        var atWork = "hermod: a network of this machine is at work on it, " + Install.LENT_ONLY_WHEN_SAID;
        assertThat(m.asked("usb-lend dock")).as("a network card is lent only where it was said, in any case")
            .isEqualTo("hermod: it is a modem or a network card (class 02), " + Install.LENT_ONLY_WHEN_SAID);
        m.plug("3-4", "0b95:1791", 0, 8);        // one that says it is a disk alone
        m.networkCard("3-4", "enx4");
        m.listed("dock", "usb 0b95:1791");
        assertThat(m.asked("usb-lend dock")).as("not up").startsWith("3-4 ");
        m.asked("usb-back dock");
        m.ran();
        m.upWithAddress("enx4", "10.9.0.2"); // a tunnel goes out through it, or a route of another table: no default route shows it
        assertThat(m.asked("usb-lend dock")).isEqualTo(atWork);
        assertThat(m.root("add", "dock", "usb", "0b95:1791").last()).isEqualTo(atWork);
        assertThat(m.ran()).noneMatch(l -> l.startsWith("usbip bind"));
        m.listed("dock", "usb 0b95:1791 any");
        assertThat(m.asked("usb-lend dock")).as("where whoever runs it said so").startsWith("3-4 ");
    }
}
