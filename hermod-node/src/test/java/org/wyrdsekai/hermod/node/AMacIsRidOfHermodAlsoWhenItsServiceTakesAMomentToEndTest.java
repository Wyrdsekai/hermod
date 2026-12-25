package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Found on a real Mac on 2026-12-24: {@code launchctl bootout} came back before the service had ended, the service wrote
 * its list of the house on its way down, and that file was in the way of {@code rm -rf}. The script stopped there and
 * left the folder, the account and the group. Now it waits until the service has ended; what does not go is tried again;
 * and whatever fails, the rest is taken away and what stays is said.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class AMacIsRidOfHermodAlsoWhenItsServiceTakesAMomentToEndTest {

    @TempDir Path dir;

    /** A Mac with hermod on it, whose service goes on writing for so many tenths of a second after launchctl came back. */
    private RootScriptRig mac(int tenths) throws Exception {
        RootScriptRig.assumeItCanRun();
        var rig = new RootScriptRig(dir.resolve("mac" + tenths), "uninstall-mac.sh");
        Files.writeString(rig.at("etc/passwd"), "root:x:0:0:root:/root:/bin/bash\n_hermod:x:450:450::/var/lib/hermod:/usr/bin/false\n");
        rig.file("opt/hermod/bin/hermod", "");
        rig.file("etc/hermod/settings.json", "{}");
        rig.file("var/lib/hermod/machine.json", "{}");
        rig.file("Library/LaunchDaemons/org.wyrdsekai.hermod.plist", "");
        rig.stand("launchctl", """
            echo "launchctl $*" >> "$RAN"
            [ "$*" = "bootout system/org.wyrdsekai.hermod" ] && [ ! -e "$DIR/service" ] || exit 0
            sh -c 'i=0; while [ $i -lt TENTHS ]; do mkdir -p "$HERMOD_TREE/var/lib/hermod/house"; echo "{}" > "$HERMOD_TREE/var/lib/hermod/house/house$i.json"; i=$((i + 1)); sleep 0.1; done; echo "the service ended" >> "$RAN"' >/dev/null 2>&1 </dev/null &
            echo $! > "$DIR/service"
            """.replace("TENTHS", "" + tenths));
        // The service while it runs, somebody else's process, and a helper of the system's own under the service's account.
        rig.stand("ps", """
            echo "    1     0 /sbin/launchd"
            echo "   77   450 /usr/sbin/cfprefsd agent"
            p=$(cat "$DIR/service" 2>/dev/null) && kill -0 "$p" 2>/dev/null && echo "$p   450 /opt/hermod/runtime/bin/java -Xmx192m"
            true
            """);
        // The account and the group are there until they are deleted.
        rig.stand("dscl", """
            what=$(echo "$3" | tr / -)
            case "$2" in
              -read) [ ! -e "$DIR/deleted$what" ] ;;
              -delete) echo "dscl $*" >> "$RAN"; [ ! -e "$DIR/keeps$what" ] && : > "$DIR/deleted$what" ;;
            esac
            """);
        return rig;
    }

    @Test
    void nothing_is_removed_before_the_service_has_ended_and_then_all_of_it_goes() throws Exception {
        var rig = mac(20);
        var said = rig.root();
        assertThat(said.code()).as(said.out()).isZero();
        assertThat(said.out()).doesNotContain("did not end").contains("hermod: gone from ");
        for (var gone : java.util.List.of("opt/hermod", "etc/hermod", "var/lib/hermod", "Library/LaunchDaemons/org.wyrdsekai.hermod.plist")) assertThat(rig.at(gone)).doesNotExist();
        assertThat(rig.ran()).containsSubsequence("launchctl bootout system/org.wyrdsekai.hermod", "launchctl bootout system/org.wyrdsekai.hermod.keep", "the service ended", "dscl . -delete /Users/_hermod", "dscl . -delete /Groups/_hermod");
    }

    @Test
    void one_that_does_not_end_is_ended_by_force_and_that_is_said() throws Exception {
        var rig = mac(400).with("HERMOD_PATIENCE", "1");
        var said = rig.root();
        assertThat(said.code()).as(said.out()).isZero();
        assertThat(said.out()).contains("hermod: the service did not end within 1 seconds, and is ended by force").doesNotContain("it still runs");
        assertThat(rig.at("var/lib/hermod")).doesNotExist();
        assertThat(rig.ran()).doesNotContain("the service ended").contains("dscl . -delete /Users/_hermod");
    }

    @Test
    void what_cannot_be_removed_is_named_at_the_end_and_everything_else_goes() throws Exception {
        var rig = mac(0);
        // One folder that rm cannot take away, and a group that the system does not let go.
        rig.stand("rm", "for f in \"$@\"; do case \"$f\" in */var/lib/hermod) echo \"rm: $f: Directory not empty\" >&2; echo stuck >> \"$RAN\"; exit 1 ;; esac; done\nexec /usr/bin/rm \"$@\"\n");
        rig.says("keeps-Groups-_hermod");
        var said = rig.root();
        assertThat(said.code()).isEqualTo(1);
        assertThat(said.last()).matches("hermod: taken off .*, but this could not be removed: /var/lib/hermod, the group _hermod");
        assertThat(rig.at("opt/hermod")).doesNotExist();
        assertThat(rig.at("etc/hermod")).doesNotExist();
        assertThat(rig.dir.resolve("deleted-Users-_hermod")).as("the account does not stay because a folder was in the way").exists();
        assertThat(rig.ran().stream().filter("stuck"::equals).count()).as("tried more than once").isGreaterThan(1);
    }

    @Test
    void a_newer_one_waits_in_the_same_way_and_removes_nothing() throws Exception {
        var rig = mac(15);
        var said = rig.root("stop");
        assertThat(said).isEqualTo(new RootScriptRig.Said("", 0));
        assertThat(rig.ran()).as("it had ended when this came back").contains("the service ended").noneMatch(l -> l.startsWith("dscl")).as("the daily copies of the machine go on").noneMatch(l -> l.contains("bootout") && l.contains(".keep"));
        assertThat(rig.at("opt/hermod/bin/hermod")).exists();
        assertThat(rig.at("var/lib/hermod/machine.json")).exists();
        var install = Files.readString(Path.of("src/main/dist/install-mac.sh"));
        assertThat(install).as("from a copy that nobody else cleans up").contains("stop() { /bin/sh \"$run/uninstall-mac.sh\" stop;");
        assertThat(install).as("before the older program is moved away").contains("    stop\n    \"$x\"/bin/mv \"$now\" \"$old\" ||");
        assertThat(install.lines().filter(l -> l.contains("launchctl bootout"))).as("the service is ended by what waits for it; only the daily copy is read anew, and nothing waits for that").singleElement().asString().contains("bootout \"system/$name.keep\"");
    }

    @Test
    void what_lends_and_borrows_there_is_taken_away_first_by_what_knows_what_it_was() throws Exception {
        var rig = mac(0);
        rig.stand("perl", "echo \"perl $*\" >> \"$RAN\"\n[ ! -e \"$DIR/perl-fails\" ]\n");
        rig.root();
        assertThat(rig.ran()).as("a Mac that neither lends nor borrows").noneMatch(l -> l.startsWith("perl"));

        for (var fails : java.util.List.of(false, true)) {
            var one = mac(fails ? 2 : 1);
            one.stand("perl", "echo \"perl $*\" >> \"$RAN\"\n[ ! -e \"$DIR/perl-fails\" ]\n");
            if (fails) one.says("perl-fails");
            one.file("opt/hermod/devices-mac.pl", "");
            one.file("etc/hermod-devices/.lend", "yes\n");
            one.file("var/lib/hermod-seats/.root/.lock", "");
            one.file("Library/LaunchDaemons/org.wyrdsekai.hermod.devices.plist", "");
            var said = one.root();
            assertThat(one.ran()).containsSubsequence("perl " + one.at("opt/hermod/devices-mac.pl") + " remove", "launchctl bootout system/org.wyrdsekai.hermod.devices", "launchctl bootout system/org.wyrdsekai.hermod");
            for (var gone : java.util.List.of("etc/hermod-devices", "var/lib/hermod-seats", "Library/LaunchDaemons/org.wyrdsekai.hermod.devices.plist", "opt/hermod")) assertThat(one.at(gone)).doesNotExist();
            if (fails) assertThat(said.last()).contains("this could not be removed: all that was put here for devices");
            else assertThat(said.code()).as(said.out()).isZero();
        }

        var needed = mac(3);
        needed.standIns("perl");
        needed.file("opt/hermod/devices-mac.pl", "");
        needed.file("etc/hermod-devices/.packages", "socat\n");
        assertThat(needed.root().out()).contains("what Homebrew brought for Hermod stays, and is written down in /etc/hermod-devices/.packages");
        assertThat(needed.at("etc/hermod-devices/.packages")).exists();
    }
}
