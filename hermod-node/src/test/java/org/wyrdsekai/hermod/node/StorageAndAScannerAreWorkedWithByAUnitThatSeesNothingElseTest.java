package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Storage and a scanner are lent by what is done with them. The helper as root mounts a stick for the time of a loan, where
 * no account of the machine reaches it, for reading unless the loan may write, and starts what works with it as a unit that
 * sees the programs of the system and that one mount and nothing else of the machine. It is the very device that was set
 * up. One that is in use here is not lent, nor one that is lent another way; and a machine that cannot close such a unit off
 * lends none.
 */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class StorageAndAScannerAreWorkedWithByAUnitThatSeesNothingElseTest {

    /** What they are to root's list, and to the service's settings: the place, maker and product, serial number. */
    private static final String STICK = "0000:00:14.0-usbv2-3.5/0781:5581/ABC123/0", GLASS = "0000:00:14.0-usbv2-4/04a9:190e/-/0";
    /** The two numbers by which what works with it sees that the card is the same. */
    private static final String CARD = "BindReadOnlyPaths=%s/class/block/sda/diskseq:/card/diskseq %s/class/block/sda/size:/card/size";
    private static final String NOT_HERE = "hermod: it is not plugged in now, or not where it was when it was set up";

    @TempDir Path dir;
    private DevicesRig m;

    @BeforeEach
    void aMachineWithAStickAndAScanner() throws Exception {
        DevicesRig.assumeItCanRun();
        m = new DevicesRig(dir);
        m.plug("3-3.5", "0781:5581", 0, 8);
        m.plugged("3-3.5", "ABC123", 7);
        m.disk("3-3.5", "sda", 1);
        m.holds("sda1", "TYPE=vfat", "USAGE=filesystem");
        m.medium("sda", "41", 125_000);
        Files.writeString(m.sys.resolve("class/block/sda1/size"), "124000\n");
        m.plug("3-4", "04a9:190e", 0, 255);
        m.plugged("3-4", "", 9);
        Files.writeString(Files.createDirectories(dir.resolve("dev/bus/usb/003")).resolve("009"), "");
        m.listed("stick", "storage " + STICK);
        m.listed("glass", "scanner " + GLASS);
        for (var s : WorkCarrier.SORTS) m.tried(s);
        m.aSocket();
    }

    @AfterEach
    void close() { if (m != null) m.close(); }

    private String lend(String how) throws Exception { return m.asked("work-lend stick " + STICK + " " + how); }

    /** The folder of a loan, by the helper's answer. */
    private Path at(String said) {
        assertThat(said).matches(java.util.regex.Pattern.quote(m.seats + "/") + "[0-9]{2,20}\\.[A-Za-z0-9]{10}/in 3-(3\\.5 3-7 [a-z]+ ([0-9]+|-)|4 3-9 - -)");
        return Path.of(said.substring(0, said.indexOf(" "))).getParent();
    }

    private static String digits(Path at) { return at.getFileName().toString().replaceFirst("\\..*", ""); }

    private List<String> mounts() throws Exception { return Files.readAllLines(m.proc.resolve("1/mountinfo")).stream().filter(l -> l.contains(m.seats.toString())).toList(); }

    private void nothingIsLeft() throws Exception {
        assertThat(mounts()).isEmpty();
        assertThat(LendingDesk.empty(m.seats)).isTrue();
        assertThat(m.run.resolve("working")).isEmptyDirectory();
        try (var all = Files.list(dir.resolve("active"))) { assertThat(all.map(f -> f.getFileName().toString())).noneMatch(u -> u.startsWith("hermod-files-") || u.startsWith("hermod-scan-")); }
    }

    /** The unit of a kind that was started last, word by word. */
    private List<String> started(String kind) throws Exception {
        try (var all = Files.list(dir.resolve("units"))) {
            var one = all.filter(f -> f.getFileName().toString().startsWith("hermod-" + kind + "-")).max(java.util.Comparator.comparing(f -> f.toFile().lastModified())).orElseThrow();
            return Files.readAllLines(one);
        }
    }

    /** Everything that keeps it in, word by word: a property more or less is another unit. */
    private List<String> boxed(String unit, Path box, String group, String speaks, String memory, String tasks, String stops) {
        return new ArrayList<>(List.of("--quiet", "--collect", "--unit=" + unit, "--description=Hermod: what another machine of the house does with storage or a scanner of this one",
            "-p", "RootDirectory=" + box + "/root", "-p", "MountAPIVFS=yes", "-p", "BindReadOnlyPaths=/usr /bin /lib -/lib64 /opt/hermod/lent.pl:/lent.pl", "-p", "PrivateDevices=yes",
            "-p", "DynamicUser=yes", "-p", "SupplementaryGroups=" + group, "-p", "DevicePolicy=closed", "-p", "PrivateNetwork=yes", "-p", "ProtectSystem=strict", "-p", "InaccessiblePaths=-+/dev/shm -+/run/systemd/journal", "-p", "ReadOnlyPaths=+/run",
            "-p", "ProtectHome=yes", "-p", "PrivateTmp=yes", "-p", "NoNewPrivileges=yes", "-p", "CapabilityBoundingSet=",
            "-p", "ProtectProc=invisible", "-p", "ProtectKernelTunables=yes", "-p", "ProtectKernelModules=yes", "-p", "ProtectControlGroups=yes", "-p", "PrivateIPC=yes",
            "-p", "RestrictNamespaces=yes", "-p", "LockPersonality=yes", "-p", "RestrictAddressFamilies=" + speaks, "-p", "StandardError=null",
            "-p", "MemoryMax=" + memory, "-p", "TasksMax=" + tasks, "-p", "TimeoutStopSec=" + stops, "-p", "RuntimeMaxSec=12h10min", "-p", "SuccessExitStatus=143 40"));
    }

    private List<String> socket(Path at) {
        return List.of("--socket-property=ListenStream=" + at + "/in", "--socket-property=SocketUser=root", "--socket-property=SocketGroup=root", "--socket-property=SocketMode=0660", "--socket-property=RemoveOnStop=yes");
    }

    @Test
    void a_stick_is_mounted_for_reading_and_read_by_a_unit_that_sees_nothing_else() throws Exception {
        var at = at(lend("ro"));
        var unit = boxed("hermod-files-" + digits(at), at.resolve("box"), "", "AF_UNIX", "256M", "32", "3");
        unit.addAll(socket(at));
        unit.addAll(List.of("-p", "BindReadOnlyPaths=" + at + "/box/files:/files", "-p", CARD.formatted(m.sys, m.sys), "/usr/bin/perl", "/lent.pl", "files", "ro", "vfat", "41"));
        assertThat(started("files")).isEqualTo(unit);
        assertThat(started("mount")).endsWith("/usr/bin/mount", "-i", "-t", "vfat", "-o", "ro,nosuid,nodev,noexec,noatime,fmask=0111,dmask=0000,shortname=mixed,utf8=1", "--", dir.resolve("dev") + "/sda1", at + "/box/files");
        assertThat(Files.getPosixFilePermissions(at.resolve("box"))).as("no account comes as far as the stick, the service's neither").isEqualTo(PosixFilePermissions.fromString("rwx------"));
        assertThat(Files.getPosixFilePermissions(at)).as("the service comes as far as the socket").isEqualTo(PosixFilePermissions.fromString("rwxr-x---"));
        assertThat(m.asked("work-back stick")).isEqualTo("ok");
        nothingIsLeft();
        assertThat(m.asked("work-back stick")).as("and again, with nothing there").isEqualTo("ok");
    }

    @Test
    void only_a_loan_that_may_write_has_it_mounted_so_that_it_can_be_written_to() throws Exception {
        var at = at(lend("rw"));
        assertThat(started("mount")).anyMatch(w -> w.startsWith("rw,nosuid,nodev,noexec,"));
        assertThat(started("files")).containsSequence("-p", "BindPaths=" + at + "/box/files:/files", "-p", "ReadWritePaths=+/files", "-p", CARD.formatted(m.sys, m.sys), "/usr/bin/perl", "/lent.pl", "files", "rw", "vfat", "41").as("what is being written, and what is left of a copy, has time to go").contains("TimeoutStopSec=60");
        // The next one is for reading: nothing of the one before is taken over.
        at(lend("ro"));
        assertThat(mounts()).hasSize(1);
        assertThat(started("files")).contains("ro").noneMatch(w -> w.startsWith("BindPaths=") || w.startsWith("ReadWritePaths="));
        for (var no : List.of("", " x", " RW", " ro rw", " ro,exec")) assertThat(m.asked("work-lend stick " + STICK + no)).as(no).startsWith("hermod: ");
    }

    @Test
    void a_scanner_by_one_that_has_that_one_device() throws Exception {
        Files.writeString(dir.resolve("bin/getent"), "#!/bin/sh\n[ \"$2\" != scanner ]\n");
        var at = at(m.asked("work-lend glass " + GLASS + " ro"));
        var node = dir.resolve("dev/bus/usb/003/009").toString();
        var now = started("scan");
        assertThat(now).containsSequence("-p", "BindPaths=" + node, "-p", "DeviceAllow=" + node + " rw", "-p", "BindReadOnlyPaths=-/etc/sane.d:/etc/sane.d -/etc/hp", "/usr/bin/perl", "/lent.pl", "scan");
        assertThat(now).contains("RestrictAddressFamilies=AF_UNIX AF_NETLINK", "RootDirectory=" + at + "/box/root", "PrivateNetwork=yes", "DynamicUser=yes").noneMatch(w -> w.contains("/files"));
        assertThat(m.asked("work-lend glass " + GLASS + " rw")).isEqualTo("hermod: nothing is written to a scanner");
        assertThat(m.asked("work-back glass")).isEqualTo("ok");
        nothingIsLeft();
        // One that a program here has open is theirs.
        Files.createSymbolicLink(Files.createDirectories(m.proc.resolve("77/fd")).resolve("5"), Path.of(node));
        assertThat(m.asked("work-lend glass " + GLASS + " ro")).isEqualTo("hermod: a program of this machine is using it now");
    }

    @Test
    void it_is_the_device_that_was_set_up_where_it_was_and_no_other() throws Exception {
        m.unplug("3-3.5");
        assertThat(lend("ro")).isEqualTo(NOT_HERE);
        // The same make elsewhere, another serial number, another make in the same place.
        m.plug("3-6", "0781:5581", 0, 8);
        m.plugged("3-6", "ABC123", 8);
        assertThat(lend("ro")).as("elsewhere").isEqualTo(NOT_HERE);
        var d = m.device("3-3.5");
        Files.createSymbolicLink(m.sys.resolve("bus/usb/devices/3-3.5"), d);
        Files.writeString(d.resolve("serial"), "ABC124\n");
        assertThat(lend("ro")).as("another number").isEqualTo(NOT_HERE);
        Files.writeString(d.resolve("serial"), "ABC123\n");
        Files.writeString(d.resolve("idProduct"), "5580\n");
        assertThat(lend("ro")).as("another make").isEqualTo(NOT_HERE);
        Files.writeString(d.resolve("idProduct"), "5581\n");
        at(lend("ro"));
        // What the service takes the name for is what root wrote down, or nothing is lent.
        assertThat(m.asked("work-lend stick " + GLASS + " ro")).isEqualTo("hermod: what the service takes that name for is not what root wrote down: set it up again");
        assertThat(m.asked("work-lend other " + STICK + " ro")).isEqualTo("hermod: it is not lent from this machine");
        for (var verb : List.of("usb-lend stick", "seat-lend stick", "sense-lend stick " + STICK)) assertThat(m.asked(verb)).as(verb).startsWith("hermod: ");
    }

    @Test
    void one_that_was_changed_for_another_while_it_was_mounted_is_not_lent() throws Exception {
        m.says("pulled-meanwhile");
        assertThat(lend("ro")).isEqualTo("hermod: it was pulled out");
        nothingIsLeft();
    }

    @Test
    void one_that_is_in_use_at_the_machine_is_not_lent() throws Exception {
        var inUse = "hermod: a disk in it is in use here: something on it is mounted or swapped to, or something is built on it. Unmount it first";
        var before = Files.readString(m.proc.resolve("self/mountinfo"));
        m.mounted("90 22 8:17 / /media/kim/STICK rw - vfat /dev/sda1 rw");
        assertThat(lend("ro")).as("mounted").isEqualTo(inUse);
        Files.writeString(m.proc.resolve("self/mountinfo"), before);
        m.openIn(4242, "sda1");
        assertThat(lend("ro")).as("open").isEqualTo("hermod: a disk in it is open in a program here, such as a virtual machine. Close it first");
        Files.delete(m.proc.resolve("4242/fd/7"));
        Files.createDirectories(m.device("3-3.5").resolve("3-3.5:1.0/host6/target6:0:0/6:0:0:0/block/sda/sda1/holders/dm-0"));
        assertThat(lend("ro")).as("something is built on it").isEqualTo(inUse);
        assertThat(m.ran()).noneMatch(l -> l.startsWith("systemd-run"));
        nothingIsLeft();
    }

    @Test
    void one_device_is_not_lent_two_ways_at_once() throws Exception {
        // As root wrote it down by hand: setting it up refuses it, and so does each loan.
        m.listed("whole", "usb 0781:5581");
        at(lend("ro"));
        assertThat(m.asked("usb-lend whole")).isEqualTo("hermod: it is lent another way now: by what is done with it");
        assertThat(m.asked("work-back stick")).isEqualTo("ok");
        assertThat(m.asked("usb-lend whole")).startsWith("3-3.5 ");
        assertThat(lend("ro")).isEqualTo("hermod: it is lent another way now: as the USB device that it is");
        assertThat(m.asked("usb-back whole")).isEqualTo("ok");
        at(lend("ro"));
        m.listed("second", "storage " + STICK);
        assertThat(m.asked("work-lend second " + STICK + " ro")).isEqualTo("hermod: it is lent under another name now");
    }

    @Test
    void setting_one_up_refuses_what_is_lent_another_way_or_under_another_name() throws Exception {
        assertThat(m.root("add", "again", "storage", "0781:5581").last()).isEqualTo("hermod: this machine lends that already, under the name stick; stop that first");
        assertThat(m.root("add", "whole", "usb", "0781:5581").last()).isEqualTo("hermod: this machine lends that device already by what is done with it, as storage, under the name stick; stop that first");
        assertThat(m.root("drop", "stick").last()).isEqualTo("ok");
        assertThat(m.root("add", "whole", "usb", "0781:5581").last()).isEqualTo("ok");
        assertThat(m.root("add", "stick", "storage", "0781:5581").last()).isEqualTo("hermod: this machine lends that device already as the USB device that it is, under the name whole; stop that first");
        assertThat(m.root("drop", "whole").last()).isEqualTo("ok");
        assertThat(m.root("add", "stick", "storage", "0781:5581").last()).isEqualTo("ok " + STICK);
        assertThat(m.list.resolve("stick")).content().isEqualTo("storage " + STICK + "\n");
        assertThat(Files.getPosixFilePermissions(m.list.resolve("stick"))).isEqualTo(PosixFilePermissions.fromString("rw-------"));
        m.plug("3-6", "0781:5581", 0, 8);
        m.plugged("3-6", "XYZ", 8);
        assertThat(m.root("add", "stick", "storage", "0781:5581").last()).startsWith("hermod: two devices here have that maker and product");
        assertThat(m.root("add", "other", "storage", "1111:2222").last()).startsWith("hermod: it is not plugged in now");
        for (var no : List.of(List.of("add", "x1", "storage"), List.of("add", "x1", "storage", "0781:5581", "all"), List.of("add", "x1", "scanner", "04a9:190e", "any"), List.of("add", "Stick", "storage", "0781:5581"), List.of("add", "storage", "storage", "0781:5581"))) {
            assertThat(m.root(no.toArray(String[]::new)).code()).as(String.join(" ", no)).isNotZero();
        }
    }

    @Test
    void only_the_file_systems_of_sticks_are_read_unless_root_said_otherwise() throws Exception {
        for (var system : List.of("ntfs", "ext4", "hfsplus", "squashfs")) {
            m.holds("sda1", "TYPE=" + system, "USAGE=filesystem");
            assertThat(lend("ro")).isEqualTo("hermod: its file system (" + system + ") is not one that is read here without more (vfat, exfat), which is lent only when whoever runs this machine says so");
        }
        assertThat(m.root("add", "other", "storage", "0781:5581").last()).as("not under a second name").contains("under the name stick");
        assertThat(m.root("drop", "stick").last()).isEqualTo("ok");
        m.holds("sda1", "TYPE=ext4");
        assertThat(m.root("add", "stick", "storage", "0781:5581").last()).endsWith("which is lent only when whoever runs this machine says so");
        assertThat(m.root("add", "stick", "storage", "0781:5581", "any").last()).isEqualTo("ok " + STICK);
        at(lend("ro"));
        assertThat(started("mount")).as("looking writes nothing to its journal").containsSequence("-t", "ext4", "-o", "ro,nosuid,nodev,noexec,noatime,errors=remount-ro,noload");
        m.asked("work-back stick");
        m.holds("sda1", "TYPE=ntfs");
        at(lend("rw"));
        assertThat(started("mount")).contains("ntfs3");
        m.asked("work-back stick");
        // What a machine uses without mounting it is not lent, whatever root said.
        for (var held : List.of("crypto_LUKS", "LVM2_member", "swap", "zfs_member")) {
            m.holds("sda1", "TYPE=" + held);
            assertThat(lend("ro")).as(held).contains("holds what this machine may use without mounting it there");
        }
        nothingIsLeft();
    }

    @Test
    void the_part_with_the_files_is_found_and_none_is_guessed() throws Exception {
        m.disk("3-3.5", "sdb", 2);
        Files.writeString(m.sys.resolve("class/block/sda/size"), "0\n"); // a slot of a reader without a card
        Files.writeString(m.sys.resolve("class/block/sda1/size"), "0\n");
        m.holds("sdb1", "TYPE=vfat", "PART_ENTRY_TYPE=c12a7328-f81f-11d2-ba4b-00a0c93ec93b"); // from which a computer starts
        m.holds("sdb2", "TYPE=exfat");
        at(lend("ro"));
        assertThat(started("mount")).containsSequence("-t", "exfat", "-o", "ro,nosuid,nodev,noexec,noatime,fmask=0111,dmask=0000,iocharset=utf8", "--", dir.resolve("dev") + "/sdb2");
        m.asked("work-back stick");
        for (var d : List.of("sdb", "sdb1", "sdb2")) Files.writeString(m.sys.resolve("class/block/" + d + "/size"), "0\n");
        assertThat(lend("ro")).startsWith("hermod: nothing is on it now that can be read here");
        nothingIsLeft();
    }

    @Test
    void of_several_parts_with_files_the_one_is_lent_that_was_said() throws Exception {
        m.root("drop", "stick");
        Files.createDirectories(m.sys.resolve("class/block/sda").toRealPath().resolve("sda2"));
        Files.writeString(m.sys.resolve("class/block/sda").toRealPath().resolve("sda2/partition"), "2\n");
        Files.createSymbolicLink(m.sys.resolve("class/block/sda2"), m.sys.resolve("class/block/sda").toRealPath().resolve("sda2"));
        Files.writeString(m.sys.resolve("class/block/sda2/size"), "60000000\n");
        m.holds("sda2", "TYPE=exfat", "LABEL=private");
        assertThat(m.root("add", "stick", "storage", "0781:5581").last()).as("by number and size, and not by what it is called").isEqualTo("hermod: more than one part of it holds files, and which is meant was not said: slot 1 part 1 (63 MB), slot 1 part 2 (30.7 GB). Say it like this: --part 2");
        assertThat(m.list.resolve("stick")).doesNotExist();
        assertThat(m.root("add", "stick", "storage", "0781:5581", "part", "3").last()).isEqualTo("ok " + STICK.replaceFirst("0$", "0.3")); // it may come: what is on it now is said
        assertThat(m.asked("work-lend stick " + STICK.replaceFirst("0$", "0.3") + " ro")).isEqualTo("hermod: part 3 is not on it now, or holds no files that can be read here");
        var second = STICK.replaceFirst("0$", "0.2");
        assertThat(m.root("add", "stick", "storage", "0781:5581", "part", "2").last()).isEqualTo("ok " + second);
        at(m.asked("work-lend stick " + second + " ro"));
        assertThat(started("mount")).containsSequence("-t", "exfat").contains(dir.resolve("dev") + "/sda2");
        assertThat(m.root("add", "first", "storage", "0781:5581", "part", "1").last()).isEqualTo("ok " + STICK.replaceFirst("0$", "0.1"));
        assertThat(m.asked("work-lend first " + STICK.replaceFirst("0$", "0.1") + " ro")).as("one device, one borrower").isEqualTo("hermod: it is lent under another name now");
        for (var no : List.of("0", "100", "x", "-1", "")) assertThat(m.root("add", "other", "storage", "0781:5581", "part", no).code()).as(no).isNotZero();
        assertThat(m.root("add", "glass2", "scanner", "04a9:190e", "part", "1").code()).isNotZero();
    }

    @Test
    void a_card_that_was_exchanged_is_not_lent_for_the_one_before_it_and_nothing_of_that_is_written_to_it() throws Exception {
        m.says("exchanged-meanwhile"); // between the look at it and the mount
        assertThat(lend("rw")).isEqualTo("hermod: it was pulled out");
        nothingIsLeft();
        m.saysNoMore("exchanged-meanwhile");
        // During a loan the service sees it, and asks for it back: the disk takes nothing until the first card's file system is let go.
        var said = lend("rw");
        assertThat(said).endsWith(" sda 99");
        m.ran();
        m.medium("sda", "100", 125_000);
        assertThat(m.asked("work-back stick")).isEqualTo("ok");
        assertThat(m.ran()).as("before what works with it is ended, because that deletes what is left of a copy").containsSubsequence("ended while the disk is offline", "unmounted while the disk is offline").doesNotContain("ended while the disk is running");
        assertThat(m.sys.resolve("class/block/sda/device/state")).content().as("and then it is there for whoever comes").isEqualTo("running\n");
        nothingIsLeft();
        at(lend("rw"));
        m.ran();
        m.asked("work-back stick");
        assertThat(m.ran()).as("with the same card in it, what was written goes to it").contains("unmounted while the disk is running");
        // A kernel that does not number them cannot tell.
        m.medium("sda", null, 125_000);
        assertThat(lend("rw")).isEqualTo("hermod: the system here is too old to see that a card was exchanged for another, so what can be taken out is lent for reading only");
        assertThat(lend("ro")).endsWith(" sda -");
    }

    @Test
    void of_a_reader_with_two_slots_the_one_is_lent_that_was_said() throws Exception {
        m.root("drop", "stick");
        m.slot("3-3.5", 2, "sdb"); // with a card that is not divided
        m.holds("sdb", "TYPE=exfat");
        assertThat(m.root("add", "stick", "storage", "0781:5581").last()).isEqualTo("hermod: more than one part of it holds files, and which is meant was not said: slot 1 part 1 (63 MB), slot 2 part 1 (30.7 GB). Say it like this: --slot 2");
        assertThat(m.root("add", "stick", "storage", "0781:5581", "part", "1").last()).as("both have one").endsWith("Say it like this: --slot 2 --part 1");
        var second = STICK.replaceFirst("0$", "2.0");
        assertThat(m.root("add", "stick", "storage", "0781:5581", "slot", "2").last()).isEqualTo("ok " + second);
        assertThat(m.asked("work-lend stick " + second + " rw")).endsWith(" sdb -");
        assertThat(started("mount")).contains(dir.resolve("dev") + "/sdb");
        m.asked("work-back stick");
        Files.writeString(m.sys.resolve("class/block/sdb/size"), "0\n");
        assertThat(m.asked("work-lend stick " + second + " ro")).as("the card of the other slot is not lent for it").isEqualTo("hermod: slot 2 is not on it now, or holds no files that can be read here");
        // The eleventh part of the first slot is not the first part of the second.
        assertThat(m.root("add", "stick", "storage", "0781:5581", "part", "11").last()).isEqualTo("ok " + STICK.replaceFirst("0$", "0.11"));
        assertThat(m.asked("work-lend stick " + STICK.replaceFirst("0$", "0.11") + " ro")).isEqualTo("hermod: part 11 is not on it now, or holds no files that can be read here");
        for (var no : List.of(List.of("slot", "0"), List.of("slot", "2;id"), List.of("part", "1", "slot", "2"))) {
            var all = new ArrayList<>(List.of("add", "other", "storage", "0781:5581"));
            all.addAll(no);
            assertThat(m.root(all.toArray(String[]::new)).code()).as(no.toString()).isNotZero();
        }
    }

    @Test
    void the_other_card_is_safe_also_while_what_is_left_of_a_copy_is_still_being_deleted() throws Exception {
        at(lend("rw"));
        m.ran();
        m.says("sweeps");
        m.medium("sda", "100", 125_000);
        var state = m.sys.resolve("class/block/sda/device/state");
        assertThat(m.asked("work-back stick")).startsWith("hermod: it could not be given back yet");
        assertThat(state).content().as("what works with it is not down, and the disk takes nothing already").isEqualTo("offline\n");
        assertThat(mounts()).hasSize(1);
        m.ran();
        long began = System.nanoTime();
        assertThat(m.asked("work-back stick")).startsWith("hermod: it could not be given back yet");
        assertThat(java.time.Duration.ofNanos(System.nanoTime() - began)).as("one that is known to be ending is not waited for: whoever asks for a camera waits behind this").isLessThan(java.time.Duration.ofSeconds(3));
        assertThat(m.ran()).anyMatch(l -> l.startsWith("systemctl stop --no-block hermod-files-"));
        assertThat(m.asked("work-free stick")).isEqualTo("lent");
        m.saysNoMore("sweeps");
        assertThat(m.asked("work-back stick")).isEqualTo("ok");
        assertThat(state).content().isEqualTo("running\n");
        nothingIsLeft();
    }

    @Test
    void where_the_disk_cannot_be_stopped_nothing_is_unmounted_onto_the_other_card() throws Exception {
        at(lend("rw"));
        m.ran();
        m.medium("sda", "100", 125_000);
        Files.delete(m.sys.resolve("class/block/sda/device/state"));
        assertThat(m.asked("work-back stick")).startsWith("hermod: it could not be given back yet");
        assertThat(m.ran()).noneMatch(l -> l.contains("hermod-umount-")).anyMatch(l -> l.startsWith("systemctl stop hermod-files-"));
        assertThat(mounts()).hasSize(1);
        // Once the reader is pulled out there is nothing left that could be written to.
        Files.writeString(m.device("3-3.5").resolve("devnum"), "8\n");
        assertThat(m.asked("work-back stick")).isEqualTo("ok");
        nothingIsLeft();
    }

    @Test
    void a_disk_that_does_not_hang_at_that_device_is_never_stopped() throws Exception {
        at(lend("rw"));
        // The name of the disk is another disk's by now, such as the machine's own.
        var own = Files.createDirectories(m.sys.resolve("devices/pci0000:00/0000:00:17.0/ata1/block/sda"));
        Files.writeString(Files.createDirectories(own.resolve("device")).resolve("state"), "running\n");
        Files.writeString(own.resolve("size"), "9000000\n");
        Files.writeString(own.resolve("diskseq"), "3\n");
        Files.delete(m.sys.resolve("class/block/sda"));
        Files.createSymbolicLink(m.sys.resolve("class/block/sda"), own);
        m.ran();
        assertThat(m.asked("work-back stick")).isEqualTo("ok");
        assertThat(m.ran()).contains("unmounted while the disk is running").noneMatch(l -> l.contains("offline"));
        nothingIsLeft();
    }

    private Path lasting() { return m.rules.resolve("90-hermod-storage.rules"); }

    /** Whether a rule of udev is for what lies there, as udev compares: a star is for anything, a slash too, as in a shell. */
    private boolean isFor(String rule, String path) throws Exception {
        var pattern = rule.replaceFirst("(?s).*DEVPATH==\"([^\"]*)\".*", "$1");
        return new ProcessBuilder("/bin/sh", "-c", "case \"$1\" in " + pattern + ") exit 0 ;; esac; exit 1", "sh", path).start().waitFor() == 0;
    }

    @Test
    void for_as_long_as_it_is_set_up_the_desktop_does_not_see_it_and_it_alone() throws Exception {
        m.hasUdev();
        assertThat(m.root("add", "stick", "storage", "0781:5581").last()).isEqualTo("ok " + STICK);
        assertThat(m.isHidden()).as("from then on, and not only when it is plugged in anew").isTrue();
        var rule = Files.readString(lasting());
        assertThat(rule.lines().skip(1)).containsExactly("SUBSYSTEM==\"block\", DEVPATH==\"*/0000:00:14.0/usb*-3.5/*\", ATTRS{idVendor}==\"0781\", ATTRS{idProduct}==\"5581\", ATTRS{speed}==\"?|??|???\", ATTRS{serial}==\"ABC123\", TEST!=\"" + m.run + "/own/shown/stick\", ENV{UDISKS_IGNORE}=\"1\"");
        assertThat(Files.getPosixFilePermissions(lasting())).as("a serial number is nobody's to read").isEqualTo(PosixFilePermissions.fromString("rw-------"));
        try (var all = Files.list(m.rules)) { assertThat(all).hasSize(1); }
        var at = "/devices/pci0000:00/0000:00:14.0/usb";
        assertThat(isFor(rule, at + "3/3-3/3-3.5/3-3.5:1.0/host6/target6:0:0/6:0:0:0/block/sda/sda1")).isTrue();
        assertThat(isFor(rule, at + "1/1-3/1-3.5/1-3.5:1.0/host9/target9:0:0/9:0:0:0/block/sdq")).as("after a start the bus can have another number").isTrue();
        for (var other : List.of("3/3-5/3-5:1.0/host6/block/sdb", "3/3-3/3-3.4/3-3.4:1.0/block/sdb", "3/3-3/3-3.5.1/3-3.5.1:1.0/block/sdb", "3/3-1/3-1.3/3-1.3.5/3-1.3.5:1.0/block/sdb")) assertThat(isFor(rule, at + other)).as("one of that model in another port: " + other).isFalse();
        assertThat(isFor(rule, "/devices/pci0000:00/0000:0a:00.0/usb3/3-3.5/3-3.5:1.0/block/sdb")).as("at another controller").isFalse();
        // One without a serial number, and in the faster half of a port.
        m.listed("stick", "storage 0000:00:14.0-usbv3-2/0781:5581/-/0");
        m.root("add", "gone", "usb", "0951:1666");
        assertThat(Files.readString(lasting())).contains("/usb*-2/*").contains("ATTRS{speed}==\"????*\", TEST!=").doesNotContain("serial");
    }

    @Test
    void a_loan_sees_to_it_that_it_is_hidden_and_does_not_begin_where_it_is_not() throws Exception {
        m.hasUdev();
        m.root("add", "stick", "storage", "0781:5581");
        assertThat(m.asked("work-show stick")).isEqualTo("free");
        assertThat(m.isHidden()).isFalse();
        m.says("rule-while-mounted");
        at(lend("rw"));
        assertThat(m.isHidden()).isTrue();
        assertThat(dir.resolve("rule-while-mounted")).as("before it was mounted; and udev stops the disk when its card is exchanged").content()
            .isEqualTo("SUBSYSTEM==\"block\", DEVPATH==\"/devices/pci0000:00/0000:00:14.0/usb3/3-3.5/3-3.5:1.0/host6/target6:0:0/6:0:0:0/block/sda\", ENV{DISK_MEDIA_CHANGE}==\"1\", PROGRAM==\"/bin/sh -c 'echo offline > " + m.sys.toRealPath() + "/devices/pci0000:00/0000:00:14.0/usb3/3-3.5/3-3.5:1.0/host6/target6:0:0/6:0:0:0/block/sda/device/state'\"\nhidden\n");
        try (var all = Files.list(m.rulesNow())) { assertThat(all.toList()).singleElement().satisfies(f -> assertThat(f.getFileName().toString()).matches("00-hermod-lent-[0-9]+\\.rules")); }
        assertThat(m.asked("work-show stick")).as("not while it is lent").isEqualTo("lent");
        assertThat(m.isHidden()).isTrue();
        assertThat(m.asked("work-back stick")).isEqualTo("ok");
        assertThat(m.rulesNow()).isEmptyDirectory();
        assertThat(m.isHidden()).as("the desktop does not open the card that is in it now").isTrue();
        at(lend("ro"));
        assertThat(m.rulesNow()).as("what only reads writes to no card").isEmptyDirectory();
        m.asked("work-back stick");
        m.medium("sda", null, 125_000);
        // Not where the cards have no numbers: nothing would let the disk work again.
        Files.writeString(m.sys.resolve("class/block/sda/removable"), "0\n");
        at(lend("rw"));
        assertThat(m.rulesNow()).isEmptyDirectory();
        m.asked("work-back stick");
        m.says("udev-is-deaf");
        m.root("add", "stick", "storage", "0781:5581");
        assertThat(lend("ro")).isEqualTo("hermod: it could not be hidden from what opens sticks for whoever is at the screen here");
        nothingIsLeft();
    }

    @Test
    void for_a_loan_that_writes_the_kernel_asks_much_more_often_whether_the_card_is_there_and_afterwards_as_before() throws Exception {
        var often = Files.writeString(m.sys.resolve("class/block/sda").toRealPath().resolve("events_poll_msecs"), "-1\n");
        for (var before : List.of("-1", "5000")) {
            Files.writeString(often, before + "\n");
            at(lend("rw"));
            assertThat(often).content().isEqualTo("100\n");
            assertThat(m.asked("work-back stick")).isEqualTo("ok");
            assertThat(often).content().isEqualTo(before + "\n");
        }
        at(lend("ro"));
        assertThat(often).content().as("nothing is written, and so nothing is lost").isEqualTo("5000\n");
        m.asked("work-back stick");
        // One that was never set back, because the machine that did it was in the way: it is not taken for how it was.
        Files.writeString(often, "100\n");
        at(lend("rw"));
        m.medium("sda", "100", 250_081_280); // straight from one card to the other
        assertThat(m.asked("work-back stick")).isEqualTo("ok");
        assertThat(often).content().isEqualTo("-1\n");
        assertThat(m.ran()).containsSubsequence("ended while the disk is offline", "unmounted while the disk is offline");
    }

    @Test
    void the_moment_that_the_card_leaves_the_disk_is_stopped_by_a_word_that_the_kernel_takes() throws Exception {
        at(lend("rw"));
        m.exchanged("41", 0);
        assertThat(m.sys.resolve("class/block/sda/device/state")).content().as("by the rule of the loan, before anybody has looked").isEqualTo("offline\n");
        m.asked("work-back stick");
    }

    @Test
    void after_an_exchange_the_reader_is_looked_at_again_and_nothing_is_remembered_of_the_first_card() throws Exception {
        at(lend("rw"));
        m.exchanged("41", 0);
        m.exchanged("42", 250_081_280);
        m.ran();
        assertThat(m.asked("work-back stick")).isEqualTo("ok");
        assertThat(m.sys.resolve("class/block/sda/device/rescan")).content().as("the kernel takes the reader for empty until then").isEqualTo("1\n");
        assertThat(m.ran()).as("the rule goes first: that the disk works again is a change too").containsSubsequence("unmounted while the disk is offline", "blockdev --flushbufs sda while it is running", "blockdev --flushbufs sda1 while it is running");
        assertThat(m.sys.resolve("class/block/sda/device/state")).content().isEqualTo("running\n");
    }

    @Test
    void before_each_mount_the_kernel_forgets_what_was_in_the_disk_before() throws Exception {
        for (var how : List.of("ro", "rw")) {
            m.ran();
            at(lend(how));
            assertThat(m.ran().stream().filter(l -> l.startsWith("blockdev") || l.startsWith("systemd-run hermod-mount")).map(l -> l.replaceFirst("(mount).*|( while).*", "$1"))).as(how).containsExactly("blockdev --flushbufs sda", "blockdev --flushbufs sda1", "systemd-run hermod-mount");
            m.asked("work-back stick");
        }
    }

    @Test
    void whoever_was_first_keeps_it() throws Exception {
        m.says("opened-meanwhile"); // somebody at the screen, in the moment before it was hidden
        assertThat(lend("ro")).isEqualTo("hermod: somebody at this machine has opened it just now");
        assertThat(LendingDesk.empty(m.seats)).isTrue();
    }

    @Test
    void whoever_is_at_the_machine_has_it_for_themselves_until_they_let_it_go() throws Exception {
        m.hasUdev();
        m.root("add", "stick", "storage", "0781:5581");
        assertThat(m.asked("work-show stick")).isEqualTo("free");
        assertThat(m.isHidden()).as("the desktop shows it like any stick").isFalse();
        var before = Files.readString(m.proc.resolve("self/mountinfo"));
        m.mounted("90 22 8:17 / /media/kim/STICK rw - vfat /dev/sda1 rw");
        assertThat(m.asked("work-hide stick")).as("it is open").isEqualTo("used");
        assertThat(m.isHidden()).isFalse();
        assertThat(lend("ro")).startsWith("hermod: a disk in it is in use here");
        assertThat(m.isHidden()).as("and a borrower does not take it from them").isFalse();
        Files.writeString(m.proc.resolve("self/mountinfo"), before);
        assertThat(m.asked("work-hide stick")).isEqualTo("ok");
        assertThat(m.isHidden()).isTrue();
        // And one that is open when it is set up stays there, until it is closed.
        m.mounted("90 22 8:17 / /media/kim/STICK rw - vfat /dev/sda1 rw");
        var said = m.root("add", "stick", "storage", "0781:5581");
        assertThat(said.out().strip()).as("one statement").isEqualTo("ok " + STICK + " used");
        assertThat(m.isHidden()).isFalse();
    }

    @Test
    void that_it_can_be_pulled_out_is_said_only_when_nobody_has_it_by_what_is_found_now() throws Exception {
        assertThat(m.asked("work-free stick")).isEqualTo("free");
        var before = Files.readString(m.proc.resolve("self/mountinfo"));
        m.mounted("90 22 8:17 / /media/kim/STICK rw - vfat /dev/sda1 rw");
        assertThat(m.asked("work-free stick")).as("mounted").isEqualTo("used");
        Files.writeString(m.proc.resolve("self/mountinfo"), before);
        m.openIn(4242, "sda");
        assertThat(m.asked("work-free stick")).as("open in a program").isEqualTo("used");
        Files.delete(m.proc.resolve("4242/fd/7"));
        Files.writeString(m.proc.resolve("4242/mountinfo"), "90 22 8:17 / /data rw - vfat /dev/sda1 rw\n");
        assertThat(m.asked("work-free stick")).as("in a program's own space, and nowhere else").isEqualTo("used");
        Files.delete(m.proc.resolve("4242/mountinfo"));
        at(lend("rw"));
        assertThat(m.asked("work-free stick")).isEqualTo("lent");
        m.asked("work-back stick");
        assertThat(m.asked("work-free stick")).isEqualTo("free");
        m.unplug("3-3.5");
        assertThat(m.asked("work-free stick")).isEqualTo("gone");
        assertThat(m.asked("work-free glass")).startsWith("hermod: ");
        assertThat(m.asked("work-free other")).startsWith("hermod: ");
    }

    @Test
    void the_rule_goes_by_the_list_whatever_else_cannot_be_done() throws Exception {
        m.hasUdev();
        m.root("add", "stick", "storage", "0781:5581");
        assertThat(m.root("drop", "stick").last()).isEqualTo("ok");
        assertThat(lasting()).doesNotExist();
        assertThat(m.isHidden()).as("the desktop has it back at once").isFalse();
        m.root("add", "stick", "storage", "0781:5581");
        at(lend("rw"));
        m.says("umount-fails");
        assertThat(m.root("drop", "stick").last()).isEqualTo("hermod: what works with it could not be ended");
        assertThat(lasting()).as("it is off the list, and so is its rule").doesNotExist();
        m.saysNoMore("umount-fails");
        assertThat(m.root("drop", "stick").last()).isEqualTo("ok");
        assertThat(m.isHidden()).isFalse();
        // A camera that was set up under its name and refused elsewhere: the stick is on the list again, and hidden.
        m.root("add", "stick", "storage", "0781:5581");
        Files.move(m.list.resolve("stick"), m.list.resolve(".stick.before"));
        m.listed("stick", "camera 0000:00:14.0-usbv2-0:3:1.0/046d:0825/-/0");
        Files.delete(lasting());
        assertThat(m.root("undo", "stick").last()).isEqualTo("ok");
        assertThat(lasting()).content().contains("own/shown/stick");
        assertThat(m.isHidden()).isTrue();
        assertThat(m.root("remove").last()).isEqualTo("ok: nothing of it is left here");
        assertThat(lasting()).doesNotExist();
        assertThat(m.isHidden()).isFalse();
    }

    @Test
    void a_trial_that_passed_says_nothing_of_another_program_in_its_place() throws Exception {
        at(lend("ro"));
        m.asked("work-back stick");
        m.ran();
        Files.writeString(dir.resolve("scripts/lent.pl"), "# another\n");
        Files.writeString(dir.resolve("could"), "48");
        assertThat(lend("ro")).endsWith("It could see what others have in /run");
        assertThat(m.ran()).anyMatch(l -> l.startsWith("systemd-run hermod-try-"));
    }

    @Test
    void what_does_not_begin_is_undone() throws Exception {
        for (var fails : List.of("mount-fails", "sender-fails", "no-socket")) {
            m.says(fails);
            assertThat(lend("rw")).as(fails).startsWith("hermod: ");
            nothingIsLeft();
            m.saysNoMore(fails);
        }
        at(lend("rw"));
    }

    @Test
    void a_stick_that_cannot_be_let_go_yet_counts_as_lent() throws Exception {
        at(lend("rw"));
        m.says("umount-fails");
        assertThat(m.asked("work-back stick")).isEqualTo("hermod: it could not be given back yet: what was written may still be on its way to it");
        assertThat(lend("ro")).as("nor is it lent anew").isEqualTo("hermod: what was done with it before could not be ended: what was written may still be on its way to it");
        assertThat(mounts()).hasSize(1);
        var gone = m.root("remove");
        assertThat(gone.code()).isNotZero();
        assertThat(gone.last()).contains("is still mounted here");
        assertThat(mounts()).as("nothing under it was touched").hasSize(1);
        m.saysNoMore("umount-fails");
        assertThat(m.root("remove").last()).isEqualTo("ok: nothing of it is left here");
        assertThat(mounts()).isEmpty();
        assertThat(m.run).doesNotExist();
    }

    @Test
    void a_machine_that_cannot_close_it_off_lends_none_and_one_that_was_not_set_up_neither() throws Exception {
        Files.delete(m.run.resolve("own/closed-off-storage"));
        Files.writeString(dir.resolve("could"), "44");
        assertThat(lend("ro")).isEqualTo("hermod: what works with storage or a scanner cannot be closed off on this machine, so none is lent. It could write outside its own folder");
        assertThat(m.root("setup", "lend", "storage").last()).contains("cannot be closed off on this machine");
        Files.writeString(dir.resolve("could"), "40");
        assertThat(lend("ro")).as("it is not tried again because somebody asks again").contains("devices.sh setup lend storage");
        assertThat(m.root("setup", "lend", "storage").last()).startsWith("ok");
        at(lend("ro"));
        var tried = started("try");
        assertThat(tried).contains("--wait", "RuntimeMaxSec=20", "DynamicUser=yes", "PrivateNetwork=yes", "MountAPIVFS=yes").containsSubsequence("/usr/bin/perl", "/lent.pl", "tried", dir.resolve("dev/fuse").toString(), "net:[4026531840]");
        m.asked("work-back stick");
        m.setUpFor("lend", null);
        assertThat(lend("ro")).isEqualTo("hermod: this machine was not set up to lend devices");
    }

    @Test
    void the_machines_log_says_the_sort_and_no_more() throws Exception {
        at(lend("rw"));
        m.asked("work-back stick");
        at(m.asked("work-lend glass " + GLASS + " ro"));
        m.asked("work-back glass");
        assertThat(m.journalSays().lines()).containsExactly("hermod: storage of this machine begins to be lent", "hermod: storage of this machine is lent no more", "hermod: a scanner of this machine begins to be lent", "hermod: a scanner of this machine is lent no more");
    }

    @Test
    void what_scanning_needs_is_brought_and_storage_needs_nothing_more() throws Exception {
        Files.delete(m.bin.resolve("scanimage"));
        assertThat(m.root("setup", "lend", "storage").last()).isEqualTo("ok: the way in is there");
        assertThat(m.root("setup", "lend", "scanner").last()).isEqualTo("ok: the way in is there; brought from the archive: sane-utils");
        assertThat(m.root("remove").last()).isEqualTo("ok: nothing of it is left here");
        assertThat(dir.resolve("purged")).content().contains("sane-utils");
    }
}
