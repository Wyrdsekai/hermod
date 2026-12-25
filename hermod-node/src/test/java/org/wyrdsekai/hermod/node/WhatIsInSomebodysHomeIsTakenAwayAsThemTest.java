package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Found by a reader who had not built it (2026-12-21): uninstalling took out of each person's home, as root, what the
 * daily copies had left there, by names in that home. Somebody who put a link there, {@code ~/.cache/hermod} to a folder
 * of the machine say, had root delete whatever of that name lay at the other end. Now what is in a home is taken out by
 * that home's own account, with none of its groups: a link there leads only where its person could delete anyway. Root
 * only asks, and a home of root's or of the system's is not cleaned up at all.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatIsInSomebodysHomeIsTakenAwayAsThemTest {

    @TempDir Path dir;

    private RootScriptRig linux(String name) throws Exception {
        RootScriptRig.assumeItCanRun();
        var rig = new RootScriptRig(dir.resolve(name), "uninstall.sh");
        rig.standIns("systemctl");
        rig.accountsGo();
        Files.writeString(rig.at("etc/passwd"), "root:x:0:0:root:/root:/bin/bash\nlee:x:1001:1001::" + rig.at("home/lee") + ":/bin/sh\nkim:x:1002:1002::" + rig.at("home/kim") + ":/bin/sh\n");
        return rig;
    }

    /** What the daily copies leave in a home. */
    private static void copiesWereKept(RootScriptRig rig, String home) throws Exception {
        rig.file(home + "/.config/systemd/user/hermod-keep.timer", "");
        rig.file(home + "/.config/systemd/user/hermod-keep.service", "");
        rig.file(home + "/.config/hermod/keep.json", "{}");
        rig.file(home + "/.cache/hermod/copies/cache", "what restic remembered");
    }

    @Test
    void a_link_in_somebodys_home_leads_root_nowhere() throws Exception {
        var rig = linux("lee");
        rig.file("srv/backups/copies/what-somebody-keeps", "years of it");
        rig.file("srv/settings/keep.json", "the settings of something else");
        rig.file("home/lee/.config/systemd/user/hermod-keep.timer", "");
        rig.link("home/lee/.cache/hermod", rig.at("srv/backups"));
        rig.link("home/lee/.config/hermod", rig.at("srv/settings"));
        var said = rig.root();
        assertThat(said.code()).as(said.out()).isZero();
        assertThat(rig.at("srv/backups/copies/what-somebody-keeps")).as("root deleted nothing at the other end of Lee's links").hasContent("years of it");
        assertThat(rig.at("srv/settings/keep.json")).hasContent("the settings of something else");
        assertThat(rig.ran()).as("it was handed to Lee's own account, with no group of theirs")
            .anyMatch(l -> l.startsWith("setpriv --reuid=1001 --regid=1001 --clear-groups --no-new-privs -- sh -c ") && l.endsWith(" sh " + rig.at("home/lee")))
            .noneMatch(l -> l.startsWith("setpriv --reuid=1002"))
            .noneMatch(l -> l.matches("(chmod|chown|mv) .*home.*"));
    }

    @Test
    void what_the_copies_left_in_a_home_is_taken_out_by_its_person_and_nothing_else() throws Exception {
        var rig = linux("kim");
        rig.says("as-anybody"); // the one account that there is in here plays Kim
        copiesWereKept(rig, "home/kim");
        rig.file("home/kim/.config/other/settings", "hers");
        rig.file("home/kim/.cache/hermod/other", "hers too");
        assertThat(rig.root().code()).isZero();
        assertThat(rig.at("home/kim/.config/systemd")).as("what was made for the copies, and the folders that held nothing else").doesNotExist();
        assertThat(rig.at("home/kim/.config/hermod")).doesNotExist();
        assertThat(rig.at("home/kim/.cache/hermod/copies")).doesNotExist();
        assertThat(rig.at("home/kim/.config/other/settings")).as("what is hers stays").hasContent("hers");
        assertThat(rig.at("home/kim/.cache/hermod/other")).hasContent("hers too");
        assertThat(rig.ran()).contains("systemctl --machine=kim@.host --user disable --quiet --now hermod-keep.timer");
    }

    @Test
    void the_key_of_the_machines_own_copies_stays_and_it_is_said_where() throws Exception {
        var rig = linux("root");
        rig.file("root/.config/hermod/keep.json", "{}");
        rig.file("root/.config/hermod/keep.key", "the key");
        var said = rig.root();
        assertThat(said.code()).isZero();
        assertThat(rig.at("root/.config/hermod/keep.json")).doesNotExist();
        assertThat(rig.at("root/.config/hermod/keep.key")).hasContent("the key");
        assertThat(said.out()).contains("hermod: the key of this machine's own copies stays, in /root/.config/hermod/keep.key: without it they cannot be read");
    }

    private RootScriptRig mac(String name) throws Exception {
        RootScriptRig.assumeItCanRun();
        var rig = new RootScriptRig(dir.resolve(name), "uninstall-mac.sh");
        rig.standIns("launchctl");
        rig.stand("dscl", "[ \"$2\" != -read ]\n"); // no such account
        // Whose a home is, as a Mac's stat says it, from what the test wrote down for it.
        rig.stand("stat", "if [ \"$1\" = -f ] && [ \"$2\" = %u ]; then cat \"$DIR/uid-of-${3##*/}\" 2>/dev/null || echo 0; else exec " + Path.of("/usr/bin/stat") + " \"$@\"; fi\n");
        rig.stand("sudo", """
            echo "sudo $*" >> "$RAN"
            [ -e "$DIR/as-anybody" ] || exit 0
            while [ $# -gt 0 ]; do case "$1" in -u) shift 2 ;; --) shift; break ;; -*) shift ;; *) break ;; esac; done
            exec "$@"
            """);
        Files.writeString(rig.dir.resolve("uid-of-lee"), "501\n");
        return rig;
    }

    @Test
    void on_a_mac_too_a_link_in_somebodys_home_leads_root_nowhere() throws Exception {
        var rig = mac("mac");
        rig.file("srv/settings/keep.json", "the settings of something else");
        rig.file("Users/lee/Library/LaunchAgents/org.wyrdsekai.hermod.keep.plist", "");
        rig.link("Users/lee/.config/hermod", rig.at("srv/settings"));
        // The shared home is root's, and anybody may write it.
        rig.file("Users/Shared/Library/LaunchAgents/org.wyrdsekai.hermod.keep.plist", "");
        rig.link("Users/Shared/.config", rig.at("srv"));
        var said = rig.root();
        assertThat(said.code()).as(said.out()).isZero();
        assertThat(rig.at("srv/settings/keep.json")).hasContent("the settings of something else");
        assertThat(rig.ran()).anyMatch(l -> l.startsWith("sudo -u #501 /bin/sh -c ") && l.endsWith(" sh " + rig.at("Users/lee") + " org.wyrdsekai.hermod"))
            .noneMatch(l -> l.contains(rig.at("Users/Shared").toString()) && l.startsWith("sudo"));

        var again = mac("mac-again");
        again.says("as-anybody");
        again.file("Users/lee/Library/LaunchAgents/org.wyrdsekai.hermod.keep.plist", "");
        again.file("Users/lee/.config/hermod/keep.json", "{}");
        assertThat(again.root().code()).isZero();
        assertThat(again.at("Users/lee/Library/LaunchAgents/org.wyrdsekai.hermod.keep.plist")).as("taken out as Lee").doesNotExist();
        assertThat(again.at("Users/lee/.config")).doesNotExist();
    }
}
