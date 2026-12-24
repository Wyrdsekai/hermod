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
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Whoever runs a machine sets it up to lend or borrow devices, as root over SSH ({@code devices.sh setup}): socat,
 * openssl and usbip come from the machine's own archive, only what is missing, and what came with them is written down
 * where root alone writes; the way in for the service is made; no part of the kernel is loaded and nothing is started
 * yet. {@code remove} takes all of it away again: what is borrowed is let go, what is lent comes back, the parts of the
 * kernel that it loaded go if nothing else uses them, and exactly the packages that came with it, if taking them away
 * takes nothing else.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class SettingUpForDevicesBringsOnlyWhatIsMissingAndTakesExactlyThatAwayTest {

    @TempDir Path dir;
    private DevicesRig m;

    @BeforeEach
    void aMachine() throws Exception {
        DevicesRig.assumeItCanRun();
        m = new DevicesRig(dir);
        m.setUpFor("lend", null);
        m.setUpFor("borrow", null);
        Files.delete(m.list);
    }

    @AfterEach
    void close() { if (m != null) m.close(); }

    @Test
    void where_everything_is_there_it_brings_nothing_makes_the_way_in_and_loads_and_starts_nothing() throws Exception {
        var said = m.root("setup", "lend");
        assertThat(said.code()).as(said.out()).isZero();
        assertThat(said.last()).isEqualTo("ok: the way in is there");
        assertThat(m.ran()).containsExactly("usbip version", "modprobe -n -q usbip-host", "modprobe -n -q vhci-hcd", "systemctl daemon-reload", "systemctl enable --quiet --now hermod-devices.socket");
        assertThat(m.units.resolve("hermod-devices.socket")).content().contains("ListenStream=" + dir.resolve("hermod-devices.sock"), "SocketUser=root", "SocketGroup=root", "SocketMode=0660", "Accept=yes");
        assertThat(m.units.resolve("hermod-devices@.service")).content().contains("ExecStart=/bin/sh /opt/hermod/devices.sh serve", "StandardInput=socket", "StandardOutput=socket", "StandardError=journal");
        assertThat(Files.getPosixFilePermissions(m.list)).as("where root alone writes which device a name is").isEqualTo(PosixFilePermissions.fromString("rwx------"));
        assertThat(m.root("setup", "lend").last()).as("and again, as often as it is run").isEqualTo("ok: the way in is there");
    }

    @Test
    void what_is_missing_comes_from_the_archive_and_what_came_with_it_is_written_down_and_nothing_else() throws Exception {
        Files.delete(m.bin.resolve("socat"));
        m.says("no-usbip");
        Files.writeString(dir.resolve("archive-lacks"), "linux-tools-generic\n");
        var said = m.root("setup", "lend");
        assertThat(said.last()).as(said.out()).isEqualTo("ok: the way in is there; brought from the archive: libwrap-like linux-tools-7.0.0-48-generic socat");
        assertThat(m.ran()).contains("apt-get -o DPkg::Lock::Timeout=300 install -y -q --no-install-recommends socat linux-tools-7.0.0-48-generic");
        assertThat(m.list.resolve(".packages")).as("what was there before is not among them, nor what apt only brought up to date").content().isEqualTo("libwrap-like\nlinux-tools-7.0.0-48-generic\nsocat\n");

        // A kernel that the archive has no tools for: the tools of Debian, by their own name.
        Files.writeString(dir.resolve("archive-lacks"), "linux-tools-7.0.0-48-generic\n");
        m.root("setup", "lend");
        assertThat(m.ran()).contains("apt-get -o DPkg::Lock::Timeout=300 install -y -q --no-install-recommends socat usbip");
        assertThat(m.list.resolve(".packages")).content().contains("usbip\n").contains("socat\n");

        // Where nothing can be brought, it says so, and makes nothing.
        Files.delete(m.units.resolve("hermod-devices.socket"));
        Files.writeString(dir.resolve("archive-lacks"), "linux-tools-7.0.0-48-generic\nusbip\n");
        var no = m.root("setup", "lend");
        assertThat(no.code()).isNotZero();
        assertThat(no.last()).isEqualTo("hermod: what lending a device needs cannot be installed here: apt-get install socat usbip");
        assertThat(m.units.resolve("hermod-devices.socket")).doesNotExist();
    }

    @Test
    void the_parts_of_the_kernel_come_with_their_package_where_the_kernel_has_them_not() throws Exception {
        m.says("no-modules");
        m.root("setup", "lend");
        assertThat(m.ran()).contains("apt-get -o DPkg::Lock::Timeout=300 install -y -q --no-install-recommends linux-modules-extra-7.0.0-48-generic");
    }

    @Test
    void a_list_that_is_not_roots_alone_is_not_kept_and_nothing_that_was_put_in_it_is_believed() throws Exception {
        Files.createDirectories(m.list);
        Files.setPosixFilePermissions(m.list, PosixFilePermissions.fromString("rwxrwxrwx"));
        Files.writeString(m.list.resolve("reader"), "usb 1234:0204\n");
        Files.writeString(m.list.resolve(".packages"), "openssh-server\n");
        assertThat(m.root("setup", "lend").last()).startsWith("ok");
        assertThat(Files.getPosixFilePermissions(m.list)).isEqualTo(PosixFilePermissions.fromString("rwx------"));
        try (var left = Files.list(m.list)) { assertThat(left).as("what somebody else put there is gone, and what was said now is there").containsExactly(m.list.resolve(".lend")); }

        // A link where the list is, and a link in it, are not followed.
        Files.delete(m.list.resolve(".lend"));
        Files.delete(m.list);
        var elsewhere = Files.createDirectories(dir.resolve("elsewhere"));
        Files.createSymbolicLink(m.list, elsewhere);
        assertThat(m.root("setup", "lend").last()).startsWith("ok");
        assertThat(m.list).isDirectory().matches(p -> !Files.isSymbolicLink(p));
        Files.writeString(dir.resolve("precious"), "keep me\n");
        Files.createSymbolicLink(m.list.resolve(".packages.new"), dir.resolve("precious"));
        Files.createSymbolicLink(m.list.resolve(".packages"), dir.resolve("precious"));
        Files.delete(m.bin.resolve("socat"));
        assertThat(m.root("setup", "lend").last()).startsWith("ok");
        assertThat(dir.resolve("precious")).content().isEqualTo("keep me\n");
        assertThat(m.list.resolve(".packages")).matches(p -> !Files.isSymbolicLink(p)).content().isEqualTo("libwrap-like\nsocat\n");
    }

    @Test
    void remove_takes_all_of_it_away_and_exactly_the_packages_that_came_with_it() throws Exception {
        Files.delete(m.bin.resolve("socat"));
        m.root("setup", "lend");
        m.root("setup", "borrow");
        // It lends one device and borrows another.
        m.plug("3-3.5", "1234:0204", 0, 8);
        assertThat(m.root("add", "reader", "usb", "1234:0204").last()).isEqualTo("ok");
        assertThat(m.asked("usb-lend reader")).startsWith("3-3.5 ");
        var way = m.way("loan42");
        m.arrives(DevicesRig.descriptors(0, 8));
        assertThat(m.asked("usb-take " + way + " 2-1 known")).isEqualTo("7-1");
        m.ran();

        var said = m.root("remove");
        assertThat(said.last()).as(said.out()).isEqualTo("ok: nothing of it is left here");
        assertThat(m.ran()).containsSubsequence(
            "usbip detach -p 1", "systemctl stop hermod-usb-take-loan42.service",
            "usbip unbind -b 3-3.5",
            "systemctl stop hermod-usbipd.service",
            "modprobe -r vhci-hcd", "modprobe -r usbip-host",
            "systemctl disable --quiet --now hermod-devices.socket",
            "apt-get -s purge libwrap-like socat",
            "apt-get -o DPkg::Lock::Timeout=300 purge -y -q libwrap-like socat");
        assertThat(dir.resolve("purged")).content().isEqualTo("libwrap-like\nsocat\n");
        assertThat(m.sys.resolve("bus/usb/drivers/usbip-host")).as("the part of the kernel that it loaded is gone").doesNotExist();
        assertThat(m.sys.resolve("module/vhci_hcd")).doesNotExist();
        assertThat(m.list).doesNotExist();
        assertThat(m.run).doesNotExist();
        assertThat(m.units.resolve("hermod-devices.socket")).doesNotExist();
        assertThat(m.units.resolve("hermod-devices@.service")).doesNotExist();
        assertThat(m.root("remove").last()).as("and again, with nothing there").isEqualTo("ok: nothing of it is left here");
    }

    @Test
    void what_came_with_it_stays_where_taking_it_away_would_take_others_and_a_part_of_the_kernel_stays_while_it_is_used() throws Exception {
        Files.delete(m.bin.resolve("socat"));
        m.root("setup", "lend");
        m.plug("3-3.5", "1234:0204", 0, 8);
        m.root("add", "reader", "usb", "1234:0204");
        m.asked("usb-lend reader");
        Files.writeString(dir.resolve("purge-takes-more"), "Purg somebody-elses [1.0]\n");
        m.says("in-use");
        m.ran();
        var said = m.root("remove");
        assertThat(said.out()).contains("hermod: what came for devices stays on this machine: taking it away would take others with it (libwrap-like socat somebody-elses )")
            .contains("hermod: the part of the kernel usbip-host is still in use here, and stays until the machine starts again");
        assertThat(m.ran()).noneMatch(l -> l.contains("purge -y"));
        assertThat(dir.resolve("purged")).doesNotExist();
    }

    @Test
    void packages_written_down_as_having_come_are_handed_to_apt_only_as_names() throws Exception {
        m.root("setup", "lend");
        Files.writeString(m.list.resolve(".packages"), "socat\n-oAPT::Update::Pre-Invoke::=reboot\n--purge\nopenssh-server;reboot\n$(reboot)\nbad-\n");
        Files.setPosixFilePermissions(m.list.resolve(".packages"), PosixFilePermissions.fromString("rw-r--r--"));
        m.ran();
        m.root("remove");
        assertThat(m.ran()).contains("apt-get -s purge socat").noneMatch(l -> l.contains("reboot") || l.contains("--purge") || l.contains("bad-"));
    }

    @Test
    void the_tools_for_the_kernel_that_runs_now_are_brought_and_not_what_would_bring_new_ones_with_every_kernel_after() throws Exception {
        m.says("no-usbip");
        assertThat(m.root("setup", "lend").last()).startsWith("ok");
        assertThat(m.ran()).contains("apt-get -o DPkg::Lock::Timeout=300 install -y -q --no-install-recommends linux-tools-7.0.0-48-generic")
            .noneMatch(l -> l.contains("linux-tools-generic"));
        assertThat(m.list.resolve(".packages")).content().isEqualTo("linux-tools-7.0.0-48-generic\n");
    }

    @Test
    void what_came_with_it_stays_written_down_where_it_stays_on_the_machine_so_that_a_later_remove_knows_it() throws Exception {
        Files.delete(m.bin.resolve("socat"));
        m.root("setup", "lend");
        Files.writeString(dir.resolve("purge-takes-more"), "Purg somebody-elses [1.0]\n");
        assertThat(m.root("remove").out()).contains("hermod: what came for devices stays on this machine");
        assertThat(m.list.resolve(".packages")).content().isEqualTo("libwrap-like\nsocat\n");
        try (var left = Files.list(m.list)) { assertThat(left).as("and nothing else of it").containsExactly(m.list.resolve(".packages")); }
        m.ran();
        Files.delete(dir.resolve("purge-takes-more"));
        assertThat(m.root("remove").last()).isEqualTo("ok: nothing of it is left here");
        assertThat(m.ran()).contains("apt-get -o DPkg::Lock::Timeout=300 purge -y -q libwrap-like socat");
        assertThat(m.list).doesNotExist();
    }

    @Test
    void a_package_that_somebody_took_away_since_is_not_this_ones_any_more_even_when_it_comes_again_by_other_hands() throws Exception {
        Files.delete(m.bin.resolve("socat"));
        m.root("setup", "lend");
        assertThat(m.list.resolve(".packages")).content().isEqualTo("libwrap-like\nsocat\n");
        Files.write(dir.resolve("installed"), List.of("socat")); // whoever runs it took libwrap-like away
        Files.writeString(m.bin.resolve("socat"), "#!/bin/sh\nexit 1\n");
        Files.setPosixFilePermissions(m.bin.resolve("socat"), PosixFilePermissions.fromString("rwxr-xr-x"));
        assertThat(m.root("setup", "borrow").last()).isEqualTo("ok: the way in is there");
        assertThat(m.list.resolve(".packages")).content().isEqualTo("socat\n");
        Files.write(dir.resolve("installed"), List.of("socat", "libwrap-like")); // and brought it again, for something of their own
        m.ran();
        m.root("remove");
        assertThat(m.ran()).contains("apt-get -s purge socat").noneMatch(l -> l.contains("libwrap-like"));
    }

    @Test
    void the_helper_reaches_no_more_of_the_machine_than_it_needs() throws Exception {
        m.root("setup", "lend");
        assertThat(m.units.resolve("hermod-devices@.service")).content().contains("NoNewPrivileges=yes", "ProtectSystem=strict", "ReadWritePaths=/run\n", "ProtectHome=yes", "PrivateTmp=yes", "ProtectControlGroups=yes");
    }

    @Test
    void a_machine_that_borrows_does_not_mount_a_borrowed_disk_by_itself_for_whoever_sits_at_its_screen() throws Exception {
        m.root("setup", "lend");
        assertThat(m.rules.resolve("90-hermod-borrowed.rules")).as("lending alone borrows nothing").doesNotExist();
        m.ran();
        m.root("setup", "borrow");
        assertThat(m.rules.resolve("90-hermod-borrowed.rules")).content().contains("SUBSYSTEM==\"block\", DEVPATH==\"/devices/platform/vhci_hcd.*\", ENV{UDISKS_AUTO}=\"0\"");
        assertThat(Files.getPosixFilePermissions(m.rules.resolve("90-hermod-borrowed.rules"))).isEqualTo(PosixFilePermissions.fromString("rw-r--r--"));
        assertThat(m.ran()).contains("udevadm control --reload");
        m.root("remove");
        assertThat(m.rules.resolve("90-hermod-borrowed.rules")).doesNotExist();
        assertThat(m.ran()).contains("udevadm control --reload");
    }

    @Test
    void what_lets_one_account_at_what_it_borrows_comes_where_a_machine_borrows_and_only_there() throws Exception {
        Files.delete(m.bin.resolve("setfacl"));
        assertThat(m.root("setup", "lend").last()).as("lending needs it not").isEqualTo("ok: the way in is there");
        assertThat(m.root("setup", "borrow").last()).isEqualTo("ok: the way in is there; brought from the archive: acl");
        m.root("remove");
        assertThat(dir.resolve("purged")).content().isEqualTo("acl\n");
    }

    // ── which packages came with it, as rooms.sh reckons it, for the same reasons ──

    private List<String> cameWith(List<String> before, List<String> after, List<String> plan) throws Exception {
        Files.write(dir.resolve("before"), before);
        Files.write(dir.resolve("after"), after);
        Files.write(dir.resolve("plan"), plan);
        var p = new ProcessBuilder("/bin/sh", DevicesRig.SCRIPT.toString(), "came-with", dir.resolve("before").toString(), dir.resolve("after").toString(), dir.resolve("plan").toString()).redirectErrorStream(true).start();
        var said = Ends.said(p, 30);
        assertThat(p.waitFor(20, TimeUnit.SECONDS)).isTrue();
        assertThat(p.exitValue()).as(said).isZero();
        return said.lines().toList();
    }

    @Test
    void only_what_was_not_there_and_what_apt_said_it_would_bring_counts_as_having_come_with_it() throws Exception {
        var before = List.of("bash", "libsub-identify-perl", "libsub-name-perl", "libsubunit0", "lintian", "zlib1g");
        var after = List.of("bash", "socat", "libsub-identify-perl", "libsubid5", "libsub-name-perl", "libsubunit0", "lintian", "somebody-elses", "zlib1g");
        assertThat(cameWith(before, after, List.of("socat", "libsubid5"))).containsExactly("libsubid5", "socat");
        assertThat(cameWith(before, after, List.of("socat", "libsubid5", "lintian"))).as("nor what apt only brought up to date").containsExactly("libsubid5", "socat");
        assertThat(cameWith(before, after, List.of())).isEmpty();
        assertThat(Files.readString(DevicesRig.SCRIPT).indexOf("LC_ALL=C")).as("one order of letters for everything, before anything is sorted").isBetween(0, Files.readString(DevicesRig.SCRIPT).indexOf("sort "));
    }
}
