package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.file.Files;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a Mac needs to borrow and to lend comes from Homebrew, which is run as whoever it belongs to and never as root, and is
 * told to leave the rest alone. What came is written down, and exactly that goes again. A Mac that only borrows gets nothing that
 * runs as root.
 */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class AMacIsGivenOnlyWhatHomebrewBringsForItAndRidOfExactlyThatTest {

    private MacRig m;

    @BeforeEach
    void aMac() throws Exception {
        MacRig.assumeItCanRun();
        m = new MacRig();
    }

    @AfterEach
    void close() throws Exception { if (m != null) m.close(); }

    @Test
    void homebrew_runs_as_whoever_it_belongs_to_and_a_mac_that_borrows_gets_nothing_of_roots() throws Exception {
        var said = m.root("setup", "borrow");
        assertThat(said.last()).isEqualTo("ok: what borrowing needs is there; brought by Homebrew, as " + m.account + ": ffmpeg libsocat mpv socat; and made newer by it, because these need it: xz");
        var ran = m.ran();
        assertThat(ran).filteredOn(l -> l.startsWith("brew")).containsExactly("brew list --formula --versions", "brew deps --union --formula socat ffmpeg mpv", "brew install --formula socat ffmpeg mpv", "brew list --formula --versions");
        assertThat(ran).filteredOn(l -> l.startsWith("sudo")).hasSize(4).allMatch(l -> l.startsWith("sudo -n -H -u #" + m.uid + " /usr/bin/env HOMEBREW_"));
        assertThat(ran).as("launchd and the firewall are told nothing").noneMatch(l -> l.startsWith("launchctl") || l.startsWith("firewall"));
        assertThat(m.tree.resolve("Library/LaunchDaemons")).isEmptyDirectory();
        assertThat(m.seats).doesNotExist();
        assertThat(m.list.resolve(".homebrew")).hasContent("/opt/homebrew " + m.uid);
        assertThat(m.list.resolve(".borrow")).exists();
        assertThat(m.asked("seat-lend tv")).as("nor does it lend by that").startsWith("hermod: ");
    }

    @Test
    void what_is_there_already_is_not_brought_and_not_taken_away() throws Exception {
        MacRig.stand(m.brew.resolve("bin/ffmpeg"), "true\n");
        Files.writeString(m.dir.resolve("formulae"), "node 25.6.1\nffmpeg 9.0\nxz 5.8.2\n");
        m.root("setup", "borrow");
        assertThat(m.ran()).contains("brew install --formula socat mpv");
        assertThat(Files.readAllLines(m.list.resolve(".packages"))).containsExactly("libsocat", "mpv", "socat");
        assertThat(m.root("setup", "lend", "screen").last()).as("a second time nothing is missing").isEqualTo("ok: the way in is there");
        assertThat(m.ran()).noneMatch(l -> l.startsWith("brew install"));
        assertThat(Files.readAllLines(m.list.resolve(".packages"))).as("and it is known still").containsExactly("libsocat", "mpv", "socat");
        assertThat(m.root("remove").last()).isEqualTo("ok: nothing of it is left here");
        assertThat(m.ran()).filteredOn(l -> l.startsWith("brew uninstall")).containsExactly("brew uninstall --formula libsocat mpv socat");
        assertThat(Files.readAllLines(m.dir.resolve("formulae"))).containsExactlyInAnyOrder("node 25.6.1", "ffmpeg 9.0", "xz 5.8.5");
    }

    @Test
    void all_of_it_goes_the_firewalls_rule_too_and_what_shows_is_ended_first() throws Exception {
        Files.writeString(m.dir.resolve("firewall"), "1\n");
        m.lends();
        assertThat(m.dir.resolve("let-in")).exists();
        m.asked("seat-lend tv");
        m.ran();
        assertThat(m.root("remove")).isEqualTo(new MacRig.Said("ok: nothing of it is left here\n", 0));
        assertThat(m.ran()).containsSubsequence("launchctl bootout system/org.wyrdsekai.hermod.devices", "launchctl bootout gui/" + m.uid + "/" + m.label("tv"), "firewall --remove " + m.brew + "/bin/socat", "brew uninstall --formula libsocat mpv socat");
        assertThat(m.runs("tv")).isFalse();
        for (var gone : List.of(m.list, m.seats, m.tree.resolve("Library/LaunchDaemons/org.wyrdsekai.hermod.devices.plist"), m.dir.resolve("let-in"))) assertThat(gone).doesNotExist();
        assertThat(m.root("remove").code()).as("and again").isZero();
    }

    @Test
    void a_rule_of_the_firewall_that_somebody_else_made_stays() throws Exception {
        Files.writeString(m.dir.resolve("firewall"), "1\n");
        Files.writeString(m.dir.resolve("let-in"), "2 : " + m.brew + "/bin/socat \n             (Allow incoming connections)\n");
        m.lends();
        m.root("remove");
        assertThat(m.dir.resolve("let-in")).exists();
    }

    @Test
    void what_something_else_has_come_to_need_stays_and_is_known_still() throws Exception {
        m.lends();
        m.says("needed");
        var said = m.root("remove");
        assertThat(said.code()).isZero();
        assertThat(said.out()).contains("hermod: of what Homebrew brought for this, these stay, because something else needs them now or Homebrew does not let them go: libsocat\n");
        assertThat(Files.readAllLines(m.list.resolve(".packages"))).as("and only these").containsExactly("libsocat");
        assertThat(Files.readAllLines(m.dir.resolve("formulae"))).containsExactlyInAnyOrder("node 25.6.1", "xz 5.8.5", "libsocat 2.0");
        assertThat(m.ran()).as("it is never made to").noneMatch(l -> l.contains("--ignore-dependencies") || l.contains("--force"));
        for (var gone : List.of(".lend", ".homebrew")) assertThat(m.list.resolve(gone)).as("by which the service would run what stays").doesNotExist();
        assertThat(m.asked("seat-lend tv")).startsWith("hermod: ");
        m.saysNoMore("needed");
        m.root("remove");
        assertThat(m.list).doesNotExist();
    }

    @Test
    void where_there_is_no_homebrew_or_it_brings_nothing_that_is_said_and_nothing_is_set_up() throws Exception {
        m.says("brews-nothing");
        assertThat(m.root("setup", "lend", "speakers").last()).isEqualTo("hermod: Homebrew could not install socat: no bottle for socat. At that Mac, as " + m.account + ": brew install socat mpv");
        assertThat(m.list.resolve(".lend")).doesNotExist();
        assertThat(m.ran()).noneMatch(l -> l.startsWith("launchctl"));
        Files.delete(m.brew.resolve("bin/brew"));
        var said = m.root("setup", "borrow");
        assertThat(said.code()).isEqualTo(1);
        assertThat(said.last()).startsWith("hermod: this Mac has no Homebrew").contains("https://brew.sh");
    }

    @Test
    void a_firewall_that_lets_nothing_in_is_not_told_to() throws Exception {
        Files.writeString(m.dir.resolve("firewall"), "2\n");
        assertThat(m.root("setup", "lend", "speakers").last()).startsWith("hermod: the firewall of this Mac keeps out everything that comes in");
        assertThat(m.ran()).noneMatch(l -> l.contains("--add") || l.contains("--unblockapp") || l.contains("--set"));
        Files.writeString(m.dir.resolve("firewall"), "1\n");
        m.says("keeps-out");
        assertThat(m.root("setup", "lend", "speakers").last()).startsWith("hermod: the firewall of this Mac does not let in what comes to socat, and could not be told to").contains(m.brew + "/bin/socat");
        assertThat(m.list.resolve(".lend")).doesNotExist();
    }

    @Test
    void the_way_in_is_the_services_alone_and_a_machine_lends_one_of_each() throws Exception {
        m.lends();
        var plist = Files.readString(m.tree.resolve("Library/LaunchDaemons/org.wyrdsekai.hermod.devices.plist"));
        assertThat(plist).contains("<key>SockPathOwner</key><integer>0</integer>").contains("<key>SockPathGroup</key><integer>" + m.gid + "</integer>").contains("<key>SockPathMode</key><integer>" + 0660 + "</integer>")
            .contains("<array><string>/usr/bin/perl</string><string>/opt/hermod/devices-mac.pl</string><string>serve</string></array>").contains("<key>Wait</key><false/>");
        if (Files.isExecutable(java.nio.file.Path.of("/usr/bin/plutil"))) { // a Mac can say whether launchd would understand them
            m.asked("seat-lend tv");
            for (var p : List.of(m.tree.resolve("Library/LaunchDaemons/org.wyrdsekai.hermod.devices.plist"), m.dir.resolve("plist-" + m.label("tv")))) assertThat(Ends.said(new ProcessBuilder("/usr/bin/plutil", "-lint", p.toString()).start(), 10)).endsWith(": OK\n");
        }
        assertThat(m.root("add", "tv2", "screen").last()).isEqualTo("hermod: this machine lends its screen already, under the name tv; stop that first");
        for (var no : List.of("usb", "printer", "storage", "scanner")) assertThat(m.root("add", "x2", no).last()).as(no).startsWith("hermod: a Mac lends its speakers, its screen, a camera and a microphone, and nothing else");
        for (var no : List.of("../x", "Tv", "x", "rooms", "a b")) assertThat(m.root("add", no, "screen").last()).as(no).startsWith("hermod: a device's name is a small word");
        assertThat(m.root("drop", "tv").last()).isEqualTo("ok");
        assertThat(m.asked("seat-lend tv")).isEqualTo("hermod: it is not lent from this machine");
    }

    @Test
    void where_it_is_cut_off_while_homebrew_is_at_work_what_was_asked_for_is_known_and_can_be_taken_away() throws Exception {
        m.says("cut-off");
        m.root("setup", "borrow");
        assertThat(m.list.resolve(".borrow")).doesNotExist();
        assertThat(Files.readAllLines(m.list.resolve(".packages"))).containsExactly("ffmpeg", "mpv", "socat");
        Files.writeString(m.dir.resolve("formulae"), "node 25.6.1\nsocat 1.0\n"); // so far it came
        m.ran();
        m.root("remove");
        assertThat(m.ran()).contains("brew uninstall --formula socat");
        assertThat(m.list).doesNotExist();
    }

    @Test
    void what_somebody_installs_meanwhile_and_what_they_had_unlinked_is_theirs() throws Exception {
        m.says("beside");
        assertThat(m.root("setup", "borrow").last()).startsWith("ok").doesNotContain("git");
        assertThat(Files.readAllLines(m.list.resolve(".packages"))).containsExactly("ffmpeg", "libsocat", "mpv", "socat");
        m.root("remove");
        assertThat(Files.readAllLines(m.dir.resolve("formulae"))).contains("git 2.60");
        // It is there, with no link to it; and it is cut off in the middle.
        Files.writeString(m.dir.resolve("formulae"), "ffmpeg 9.0\n");
        m.says("cut-off");
        m.root("setup", "borrow");
        assertThat(Files.readAllLines(m.list.resolve(".packages"))).containsExactly("mpv", "socat");
    }

    @Test
    void a_name_that_leads_to_another_package_afterwards_is_said() throws Exception {
        for (var v : List.of("python@3.13/3.13.2", "python@3.15/3.15.3")) Files.writeString(MacRig.folder(m.brew.resolve("Cellar/" + v + "/bin")).resolve("python3"), "");
        Files.createSymbolicLink(m.brew.resolve("bin/python3"), java.nio.file.Path.of("../Cellar/python@3.13/3.13.2/bin/python3"));
        assertThat(m.root("setup", "borrow").last()).endsWith("; and these names lead to another package now: bin/python3 (python@3.13, now python@3.15)");
    }

    @Test
    void an_entry_of_the_owners_that_blocks_is_neither_turned_nor_deleted() throws Exception {
        var entry = "2 : " + m.brew + "/bin/socat \n             (Block incoming connections)\n";
        for (var state : List.of("0", "1")) {
            Files.writeString(m.dir.resolve("firewall"), state + "\n");
            Files.writeString(m.dir.resolve("let-in"), entry);
            assertThat(m.root("setup", "lend", "screen").last()).as(state).startsWith("hermod: somebody has told the firewall of this Mac to keep out what comes to socat").contains("An admin of it can let socat in, or take it off the list");
            assertThat(m.ran()).as("nor is anything brought").noneMatch(l -> l.matches("firewall --(add|remove|unblockapp|blockapp).*") || l.startsWith("brew install"));
        }
        // It was let in by Hermod, and somebody has turned it round since.
        m.saysNoMore("let-in");
        m.lends();
        Files.writeString(m.dir.resolve("let-in"), entry);
        assertThat(m.root("remove").out()).contains("hermod: the entry for " + m.brew + "/bin/socat in the firewall of this Mac stays");
        assertThat(Files.readString(m.dir.resolve("let-in"))).isEqualTo(entry);
    }

    @Test
    void a_firewall_that_could_not_be_read_is_not_said_to_be_off() throws Exception {
        Files.writeString(m.dir.resolve("firewall"), "1\n");
        m.says("says-nothing-of---getglobalstate");
        var said = m.root("setup", "lend", "screen");
        assertThat(said.last()).startsWith("hermod: whether the firewall of this Mac lets in what comes to socat is not known");
        assertThat(said.out()).doesNotContain("is off");
        assertThat(m.list.resolve(".lend")).doesNotExist();
    }

    @Test
    void where_homebrew_does_not_say_what_came_that_is_said_at_the_setup() throws Exception {
        m.says("silent-after");
        var said = m.root("setup", "borrow");
        assertThat(said.last()).startsWith("ok: what borrowing needs is there");
        assertThat(said.out()).contains("hermod: Homebrew did not say afterwards what it has. So what came along with socat and ffmpeg and mpv could not be written down, and will stay when this is taken away again");
        assertThat(Files.readAllLines(m.list.resolve(".packages"))).containsExactly("ffmpeg", "mpv", "socat");
        m.saysNoMore("silent-after");
        m.root("remove");
        assertThat(Files.readAllLines(m.dir.resolve("formulae"))).contains("libsocat 2.0").noneMatch(l -> l.startsWith("socat "));
    }
}
