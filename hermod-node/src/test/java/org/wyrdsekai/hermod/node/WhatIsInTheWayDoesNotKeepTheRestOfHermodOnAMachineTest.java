package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Taking hermod off a Linux machine stopped at the first thing that did not go, as it did on a Mac where that was
 * found: a disk mounted in the service's folder, say, left the account and the group behind, and nobody was told. Now
 * the rest is taken away all the same, and what stays is said at the end, also to whoever does it from another machine.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatIsInTheWayDoesNotKeepTheRestOfHermodOnAMachineTest {

    @TempDir Path dir;

    private RootScriptRig machine(String name) throws Exception {
        RootScriptRig.assumeItCanRun();
        var rig = new RootScriptRig(dir.resolve(name), "uninstall.sh");
        rig.account = "hermod";
        rig.standIns("systemctl");
        rig.accountsGo();
        Files.writeString(rig.at("etc/passwd"), "root:x:0:0:root:/root:/bin/bash\nhermod:x:990:990::/var/lib/hermod:/usr/sbin/nologin\n");
        Files.writeString(rig.at("etc/group"), "root:x:0:\nhermod:x:990:\n");
        rig.file("opt/hermod/bin/hermod", "");
        rig.file("etc/hermod/settings.json", "{}");
        rig.file("var/lib/hermod/house.json", "{}");
        rig.file("etc/systemd/system/hermod.service", "");
        return rig;
    }

    @Test
    void everything_else_goes_the_account_too_and_what_stays_is_named() throws Exception {
        var rig = machine("held");
        rig.file("opt/hermod/firewall.sh", "exit 1\n");
        rig.stand("rm", "for f in \"$@\"; do case \"$f\" in */var/lib/hermod) echo stuck >> \"$RAN\"; echo \"rm: $f: busy\" >&2; exit 1 ;; esac; done\nexec /usr/bin/rm \"$@\"\n");
        var said = rig.root();
        assertThat(said.code()).isEqualTo(1);
        assertThat(said.last()).matches("hermod: taken off .*, but this could not be removed: all of its rules in the firewall, /var/lib/hermod");
        for (var gone : List.of("opt/hermod", "etc/hermod", "run/hermod", "etc/systemd/system/hermod.service")) assertThat(rig.at(gone)).as(gone).doesNotExist();
        assertThat(Files.readString(rig.at("etc/passwd")) + Files.readString(rig.at("etc/group"))).as("the account does not stay because a folder was in the way").doesNotContain("hermod");
        assertThat(rig.ran().stream().filter("stuck"::equals).count()).as("tried more than once").isGreaterThan(1);
    }

    @Test
    void an_account_that_does_not_go_is_named_and_one_without_anything_in_the_way_is_gone() throws Exception {
        var held = machine("account");
        held.says("keeps-passwd");
        var said = held.root();
        assertThat(said.code()).isEqualTo(1);
        assertThat(said.last()).endsWith("this could not be removed: the user hermod");
        assertThat(held.at("var/lib/hermod")).doesNotExist();
        var free = machine("free").root();
        assertThat(free.code()).as(free.out()).isZero();
        assertThat(free.last()).startsWith("hermod: gone from ");
    }

    /** Also where the helper that made it is gone, or could not: nothing here would know of it afterwards. */
    @Test
    void a_stick_that_was_lent_is_let_go_or_named_and_no_rule_for_it_stays() throws Exception {
        for (var goes : List.of(true, false)) {
            var rig = machine("stick-" + goes);
            var mount = "/run/hermod-seats/12345.abcdefghij/box/files";
            rig.file("etc/udev/rules.d/90-hermod-storage.rules", "");
            rig.file("run/udev/rules.d/00-hermod-lent-12345.rules", "");
            rig.file("etc/udev/rules.d/90-somebody-elses.rules", "");
            rig.file("proc/1/mountinfo", "22 1 0:21 / / rw - ext4 /dev/x rw\n99 1 8:17 / /media/kim/OTHER rw - vfat /dev/sdb1 rw\n98 1 8:33 / " + mount + " rw - vfat /dev/sdc1 rw\n");
            rig.folder("run/hermod-seats/12345.abcdefghij/box/files");
            rig.standIns("udevadm", "sync");
            rig.stand("umount", "echo \"umount $*\" >> \"$RAN\"\nexit " + (goes ? 0 : 32) + "\n");
            var said = rig.root();
            assertThat(said.code()).as(said.out()).isEqualTo(goes ? 0 : 1);
            if (!goes) assertThat(said.last()).contains("a stick that was lent, which is still mounted (do not pull it out before: umount " + mount + ")");
            assertThat(rig.ran()).containsSubsequence("systemctl stop hermod-files-* hermod-scan-*", "sync -f " + mount, "umount -- " + mount).contains("udevadm control --reload").noneMatch(l -> l.contains("OTHER"));
            for (var gone : List.of("etc/udev/rules.d/90-hermod-storage.rules", "run/udev/rules.d/00-hermod-lent-12345.rules", "run/hermod-seats", "opt/hermod")) assertThat(rig.at(gone)).as(gone).doesNotExist();
            assertThat(rig.at("etc/udev/rules.d/90-somebody-elses.rules")).exists();
        }
    }

    @Test
    void with_the_house_key_and_the_paper_it_goes_the_same_way() throws Exception {
        var rig = machine("key");
        rig.file("var/lib/hermod/owner-secret.json", "{}");
        assertThat(rig.root().code()).isEqualTo(1);
        assertThat(rig.at("opt/hermod")).as("without the word nothing is touched").exists();
        rig.says("keeps-group");
        assertThat(rig.root("--with-the-house-key").last()).endsWith("this could not be removed: the group hermod");
        assertThat(rig.at("var/lib/hermod")).doesNotExist();
    }

    /** What is mounted there is somebody's other disk. In a space of its own the test can mount something. */
    @Test
    void what_is_mounted_below_is_not_emptied() throws Exception {
        var rig = machine("mounted");
        var disk = Files.createDirectories(rig.at("var/lib/hermod/disk"));
        var script = Path.of("src/main/dist/uninstall.sh").toAbsolutePath();
        var b = new ProcessBuilder("unshare", "-r", "-m", "/bin/sh", "-c", "/usr/bin/mount -t tmpfs none '" + disk + "' || exit 77; echo mine > '" + disk + "/file'; /bin/sh '" + script + "'; echo \"ended $?\"; /usr/bin/cat '" + disk + "/file'").redirectErrorStream(true);
        b.environment().clear();
        b.environment().putAll(rig.environment());
        var p = b.start();
        p.getOutputStream().close();
        var out = Ends.said(p, 45);
        org.junit.jupiter.api.Assumptions.assumeTrue(p.waitFor() != 77, "something can be mounted here");
        assertThat(out).contains("this could not be removed: /var/lib/hermod\nended 1\nmine\n");
        assertThat(rig.at("var/lib/hermod/house.json")).as("what is hermod's own goes").doesNotExist();
        assertThat(Files.readString(rig.at("etc/passwd"))).doesNotContain("hermod");
    }

    @Test
    void from_another_machine_all_that_was_said_there_is_shown_and_what_stays_is_the_reason() throws Exception {
        var said = new ArrayList<String>();
        for (var there : Map.of("hermod: your copies stay: /mnt/pool\nhermod: taken off tv, but this could not be removed: /var/lib/hermod\nended=1\n", "taken off tv, but this could not be removed: /var/lib/hermod",
            "hermod: your copies stay: /mnt/pool\nhermod: gone from tv\nended=0\n", "").entrySet()) {
            said.clear();
            var ran = new ArrayList<String>();
            var install = new Install((command, in) -> { ran.add(command); return command.contains("uninstall") ? there.getKey() : ""; }, (what, args) -> LocalSocket.JSON.readTree(switch (what) {
                case "carriers" -> "{\"carriers\":[]}";
                case "plan" -> "{\"says\":[],\"plan\":\"1\"}";
                case "sign" -> "{}";
                default -> throw new IOException(what);
            }), q -> "the passphrase", said::add, Map.of());
            if (there.getValue().isEmpty()) install.uninstall("tv", false, "");
            else assertThatThrownBy(() -> install.uninstall("tv", false, "")).isInstanceOf(IOException.class).hasMessage(there.getValue());
            assertThat(said.toString()).contains("hermod: your copies stay: /mnt/pool").doesNotContain("ended=");
            assertThat(said.toString().contains("gone from tv")).isEqualTo(there.getValue().isEmpty());
            assertThat(ran).as("the same script as on the machine itself").anyMatch(c -> c.contains("cp /opt/hermod/uninstall*.sh $d/ && sudo -n sh $d/uninstall.sh"));
        }
    }

    /** A stick or a card that was lent, as the machine shows it: the disk sdc in the reader at 1-2, which is hidden from the desktop. */
    private RootScriptRig lent(String name, String cardNow) throws Exception {
        var rig = machine(name);
        var box = "/run/hermod-seats/12345.abcdefghij";
        var usb = "sys/devices/pci0000:00/0000:00:14.0/usb1/1-2/";
        rig.file(usb + "busnum", "1\n");
        rig.file(usb + "devnum", "7\n");
        var disk = usb + "1-2:1.0/host6/target6:0:0/6:0:0:0/block/sdc/";
        rig.file(disk + "device/state", "running\n");
        rig.file(disk + "size", "9000\n");
        rig.file(disk + "diskseq", cardNow + "\n");
        rig.folder("sys/class/block");
        rig.folder("sys/bus/usb/devices");
        Files.createSymbolicLink(rig.at("sys/class/block/sdc"), rig.at(disk));
        Files.createSymbolicLink(rig.at("sys/bus/usb/devices/1-2"), rig.at(usb));
        rig.file("run/hermod-devices/working/card", "hermod-files-12345 " + box + " 1-2 1-7 sdc 41 -1\n");
        rig.file(disk + "events_poll_msecs", "100\n");
        rig.file("etc/udev/rules.d/90-hermod-storage.rules", "# one\nSUBSYSTEM==\"block\", DEVPATH==\"*/0000:00:14.0/usb*-2/*\", ATTRS{idVendor}==\"0781\", ENV{UDISKS_IGNORE}=\"1\"\n");
        rig.file("run/udev/rules.d/00-hermod-lent-12345.rules", "SUBSYSTEM==\"block\", DEVPATH==\"/devices/x\", ENV{DISK_MEDIA_CHANGE}==\"1\", ATTR{device/state}=\"offline\"\n");
        rig.file("proc/1/mountinfo", "98 1 8:33 / " + box + "/box/files rw - vfat /dev/sdc1 rw\n");
        rig.folder("run/hermod-seats/12345.abcdefghij/box/files");
        rig.standIns("udevadm", "sync");
        var state = rig.at(disk + "device/state");
        rig.file(disk + "sdc1/partition", "1\n");
        rig.stand("blockdev", "echo \"blockdev $* while the disk is $(cat " + state + ")$(ls \"$HERMOD_TREE\"/run/udev/rules.d/00-hermod-lent-* >/dev/null 2>&1 && echo ' and has a rule')\" >> \"$RAN\"\n");
        rig.stand("umount", "echo \"unmounted while the disk is $(cat " + state + ")\" >> \"$RAN\"\n");
        rig.stand("systemctl", "echo \"systemctl $*\" >> \"$RAN\"\ncase \"$1 $2\" in 'stop hermod-files-*') echo \"ended while the disk is $(cat " + state + ")\" >> \"$RAN\" ;; 'list-units --plain') cat \"$DIR/still\" 2>/dev/null ;; esac\nexit 0\n");
        return rig;
    }

    @Test
    void the_card_that_is_in_the_reader_now_is_not_written_to_and_the_reader_works_afterwards() throws Exception {
        var rig = lent("exchanged", "42");
        assertThat(rig.root().code()).isZero();
        assertThat(rig.ran()).containsSubsequence("ended while the disk is offline", "unmounted while the disk is offline", "blockdev --flushbufs /dev/sdc while the disk is running", "blockdev --flushbufs /dev/sdc1 while the disk is running");
        assertThat(rig.at("sys/class/block/sdc/device/rescan")).content().as("the kernel is told to look what is in it").isEqualTo("1\n");
        assertThat(rig.at("sys/class/block/sdc/device/state")).content().isEqualTo("running\n");
        assertThat(rig.at("sys/class/block/sdc/events_poll_msecs")).content().as("asked as often as before the loan").isEqualTo("-1\n");
        // The helper had stopped the disk before it gave up, and the card is the one that was lent.
        rig = lent("stopped", "41");
        Files.writeString(rig.at("sys/class/block/sdc/device/state"), "offline\n");
        assertThat(rig.root().code()).isZero();
        assertThat(rig.at("sys/class/block/sdc/device/state")).content().isEqualTo("running\n");
        rig = lent("same", "41");
        assertThat(rig.root().code()).isZero();
        assertThat(rig.ran()).contains("unmounted while the disk is running");
        // Where the disk cannot be stopped, nothing is unmounted onto the other card, and that is said.
        rig = lent("cannot", "42");
        Files.delete(rig.at("sys/class/block/sdc/device/state"));
        var said = rig.root();
        assertThat(said.code()).isEqualTo(1);
        assertThat(said.last()).contains("a card that was lent, which is still mounted, and another is in its reader now (pull the reader out");
        assertThat(rig.ran()).noneMatch(l -> l.startsWith("unmounted"));
    }

    @Test
    void the_desktop_has_its_stick_back_at_once() throws Exception {
        var rig = lent("shown", "41");
        rig.root();
        assertThat(rig.ran()).containsSubsequence("udevadm control --reload", "udevadm trigger --action=change " + rig.at("sys/class/block/sdc"));
    }

    @Test
    void where_the_helper_gave_up_what_is_said_to_stay_is_what_is_there() throws Exception {
        var rig = lent("slow", "41");
        rig.file("opt/hermod/devices.sh", "rm -rf \"${HERMOD_TREE:?}/etc/hermod-devices\"\nexit 1\n"); // it came to its end, and one unit was still sweeping
        rig.folder("etc/hermod-devices");
        var said = rig.root();
        assertThat(said.code()).as(said.out()).isZero();
        assertThat(said.last()).startsWith("hermod: gone from ");
        rig = lent("runs", "41");
        rig.file("opt/hermod/devices.sh", "exit 1\n");
        Files.writeString(rig.dir.resolve("still"), "hermod-files-12345.service loaded deactivating stop-sigterm Hermod\n");
        assertThat(rig.root().last()).contains("what works with a device here, and may still run (hermod-files-12345.service)").doesNotContain("all that was put here");
        rig = lent("early", "41");
        rig.file("opt/hermod/devices.sh", "exit 1\n");
        rig.folder("etc/hermod-devices");
        assertThat(rig.root().last()).contains("all that was put here for devices");
    }
}
