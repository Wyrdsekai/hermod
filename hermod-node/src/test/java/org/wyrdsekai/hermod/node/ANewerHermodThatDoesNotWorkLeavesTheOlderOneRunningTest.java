package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An install stopped the hermod of a machine, took it away, and only then started the newer one: where that did not
 * start, nothing ran any more. Two rules hold now, in all three scripts. At every moment one folder is known to have
 * answered, and nothing deletes it or takes it for the unproven one. And once the older one is stopped, the exchange and the
 * way back run to their end on the machine itself, whatever becomes of the connection.
 *
 * <p>The scripts are run here on a made-up machine, with a hermod that is a script, which can fail and can hang. The one
 * for Windows is run with a PowerShell, where there is one: that is version 7, and not the 5.1 that Windows has, and what
 * only Windows has is played. So of Windows this holds the order of the steps, and not that Windows does each of them.</p>
 */
@Timeout(value = 170, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ANewerHermodThatDoesNotWorkLeavesTheOlderOneRunningTest {

    @TempDir Path dir;

    private static final Path PARTS = Path.of("src/main/dist").toAbsolutePath();
    private final List<ServerSocketChannel> open = new ArrayList<>();

    @AfterEach
    void close() throws IOException {
        for (var s : open) {
            var at = ((UnixDomainSocketAddress) s.getLocalAddress()).getPath();
            s.close();
            Files.delete(at);
            Files.delete(at.getParent());
        }
    }

    /** A hermod that says what it was asked: it runs, and what it cannot do is said by which. With "hangs-" before it, it is asked and does not come back; with "late-", not at once. */
    private static String program(String version, String cannot) {
        var what = cannot.replaceFirst("^(hangs|late)-", "");
        var does = cannot.startsWith("hangs-") ? "exec sleep 300" : cannot.startsWith("late-") ? "echo >> \"$DIR/late\"; [ $(wc -l < \"$DIR/late\") -ge 3 ] || exit 1"
            : what.equals("ready") ? "echo 'the page for phones'" : "echo 'hermod: the house: it knows no such kind' >&2; exit 1";
        return "#!/bin/sh\n# " + version + "\necho \"" + version + " $1\" >> \"$RAN\"\n[ \"$1\" != can-read ] || echo \"" + version + " is asked in $(pwd)\" >> \"$RAN\"\ncase \"$1\" in " + (cannot.isEmpty() ? "" : what + ") " + does + " ;; ") + "esac\nexit 0\n";
    }

    /** What an install brings, of the native kind or with jars. */
    private Path came(String version, String cannot, boolean jars) throws IOException {
        var came = Files.createDirectories(dir.resolve("came-" + version));
        for (var p : jars ? Install.PARTS : NativeProgram.PARTS) Files.copy(PARTS.resolve(p), came.resolve(p));
        if (jars) {
            Files.writeString(came.resolve("the-machines-java"), "");
            Files.writeString(Files.createDirectories(came.resolve("lib")).resolve("hermod-core-1.jar"), version);
        } else Files.writeString(Files.createDirectories(came.resolve("licenses")).resolve("NOTICE"), "");
        Files.writeString(came.resolve(NativeProgram.MADE_FROM), version + "\n");
        var bin = Files.createDirectories(came.resolve("bin")).resolve("hermod");
        Files.writeString(bin, program(version, cannot));
        Files.setPosixFilePermissions(bin, PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.writeString(came.resolve("bin/hermod.bat"), version);
        return came;
    }

    private Path socket() throws IOException {
        var at = Files.createTempDirectory("hermod-s").resolve("s"); // a short path: a socket's may not be long
        var s = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        s.bind(UnixDomainSocketAddress.of(at));
        open.add(s);
        return at;
    }

    /** The script, and what 'hermod install' does when it has heard how it ended. */
    private RootScriptRig.Said asked(RootScriptRig rig, String... words) throws Exception {
        var said = rig.root(words);
        heard(rig, words[0]);
        return said;
    }

    private static void heard(RootScriptRig rig, String came) throws Exception {
        var where = Files.exists(rig.at("var/run/hermod-install")) ? "$HERMOD_TREE/var/run/" : "$HERMOD_TREE/run/";
        assertThat(rig.system(Install.HEARD.replace("sudo -n ", "").replace("/var/run/", where).replace("@", came))).isEqualTo(new RootScriptRig.Said("", 0));
    }

    // ── Linux ──

    private RootScriptRig linux(String name) throws Exception {
        RootScriptRig.assumeItCanRun();
        var rig = new RootScriptRig(dir.resolve(name), "install.sh").with("HERMOD_PATIENCE", "2");
        for (var gone : List.of("opt/hermod", "etc/hermod", "var/lib/hermod")) Files.delete(rig.at(gone));
        rig.folder("usr/local/bin");
        var socket = socket();
        // The service is there as long as what is installed can serve; its socket comes and goes with it.
        rig.stand("systemctl", """
            echo "systemctl $*" >> "$RAN"
            sock=$HERMOD_TREE/run/hermod/hermod.sock
            case "$*" in
              *is-active*hermod-install*) kill -0 "$(cat "$DIR/at-work")" 2>/dev/null; exit ;;
              *is-active*) [ -e "$sock" ]; exit ;;
              *stop*) rm -f "$sock" ;;
              *start*) "$HERMOD_TREE/opt/hermod/bin/hermod" serve && ln -sf SOCKET "$sock" ;;
            esac
            exit 0
            """.replace("SOCKET", socket.toString()));
        // The system runs it, and it is no child of whoever asked for it.
        rig.stand("systemd-run", """
            echo "systemd-run" >> "$RAN"
            while [ "$1" != /bin/sh ]; do shift; done
            ( setsid "$@" </dev/null >/dev/null 2>&1 & echo $! > "$DIR/at-work" )
            """);
        for (var t : List.of("setsid", "find")) rig.stand(t, "exec /usr/bin/" + t + " \"$@\"\n");
        rig.standIns("journalctl", "useradd");
        rig.says("as-anybody");
        return rig;
    }

    private String all(RootScriptRig rig, String... of) throws IOException {
        var out = new ArrayList<String>();
        for (var o : of) if (Files.exists(rig.at(o))) try (var f = Files.walk(rig.at(o))) {
            for (var p : f.sorted().toList()) out.add(rig.tree.relativize(p) + " " + rig.mode(p) + (Files.isRegularFile(p) ? " " + Files.readString(p).hashCode() : ""));
        }
        return String.join("\n", out);
    }

    private static final String[] WHOLE = {"opt", "etc/systemd", "etc/hermod", "var/lib/hermod", "usr/local/bin"};

    @Test
    void a_newer_one_that_works_takes_the_place_of_the_older_and_nothing_of_that_stays() throws Exception {
        var rig = linux("m");
        assertThat(asked(rig, came("one", "", false).toString()).out()).startsWith("hermod: runs on ");
        assertThat(rig.ran()).as("there is nothing yet that it could read").noneMatch(l -> l.contains("can-read"));
        for (var jars : List.of(true, false)) {
            var version = "two-" + jars;
            var said = asked(rig, came(version, "", jars).toString());
            assertThat(said.code()).as(said.out()).isZero();
            assertThat(Files.readString(rig.at("opt/hermod/made-from"))).isEqualTo(version + "\n");
            assertThat(rig.ran()).containsSubsequence(version + " can-read", "systemctl stop hermod.service", version + " serve", version + " status");
            try (var left = Files.list(rig.at("opt"))) { assertThat(left.map(p -> p.getFileName().toString())).containsExactly("hermod"); }
            assertThat(all(rig, "opt")).doesNotContain(".before");
        }
    }

    @Test
    void one_that_cannot_read_what_the_machine_keeps_is_refused_and_nothing_was_touched() throws Exception {
        for (var jars : List.of(true, false)) {
            var rig = linux("m" + jars);
            asked(rig, came("one" + jars, "", true).toString());
            var before = all(rig, WHOLE);
            rig.ran();
            var said = asked(rig, came("two" + jars, "can-read", jars).toString(), "0-1");
            assertThat(said.code()).isEqualTo(1);
            assertThat(said.last()).isEqualTo("hermod: the new hermod cannot read what this machine keeps, so nothing was changed, and the one that is here goes on: the house: it knows no such kind");
            assertThat(all(rig, WHOLE)).isEqualTo(before);
            assertThat(rig.ran()).as("the older one was never stopped").noneMatch(l -> l.contains("stop")).anyMatch(l -> l.startsWith("setpriv ") && l.contains("--clear-groups") && l.contains(" can-read "));
        }
    }

    @Test
    void one_whose_service_does_not_start_or_does_not_answer_is_put_away_and_the_older_one_runs_again() throws Exception {
        for (var cannot : List.of("serve", "status")) for (var jars : List.of(true, false)) {
            var name = cannot + jars;
            var rig = linux(name);
            asked(rig, came("one" + name, "", true).toString(), "0-3");
            // Its unit is the machine's own: somebody may have changed it.
            Files.writeString(rig.at("etc/systemd/system/hermod.service"), "changed by hand\n");
            var before = all(rig, WHOLE);
            rig.ran();
            var said = asked(rig, came("two" + name, cannot, jars).toString(), "0-1");
            assertThat(said.code()).isEqualTo(1);
            assertThat(said.last()).isEqualTo("hermod: the new hermod does not start on this machine. The one that was here before is back in its place, and runs again");
            assertThat(all(rig, WHOLE)).as(name).isEqualTo(before);
            assertThat(rig.ran()).containsSubsequence("two" + name + " serve", "systemctl stop hermod.service", "systemctl daemon-reload", "one" + name + " serve", "one" + name + " status");
        }
    }

    @Test
    void the_older_one_comes_back_too_where_the_install_itself_ends_half_way() throws Exception {
        var rig = linux("m");
        asked(rig, came("one", "", false).toString());
        var before = all(rig, WHOLE);
        // The first that fails after the older one was moved aside.
        rig.stand("ln", "case \"$*\" in *opt/hermod/bin/hermod*) exit 1 ;; esac\nexec /usr/bin/ln \"$@\"\n");
        var said = asked(rig, came("two", "", false).toString());
        assertThat(said.code()).isEqualTo(1);
        assertThat(said.last()).endsWith("is back in its place, and runs again");
        assertThat(all(rig, WHOLE)).isEqualTo(before);
        Files.delete(rig.bin.resolve("ln"));
        // The power went between the two moves: the next install finds it aside, and goes on from there.
        Files.move(rig.at("opt/hermod"), rig.at("opt/hermod.old"));
        assertThat(asked(rig, came("three", "can-read", false).toString()).code()).isEqualTo(1);
        assertThat(Files.readString(rig.at("opt/hermod/made-from"))).isEqualTo("one\n");
    }

    @Test
    void a_part_that_is_missing_ends_it_before_anything_is_changed() throws Exception {
        assertThat(Files.readString(PARTS.resolve("install.sh")).lines().filter(l -> l.startsWith("needs=")).findFirst().orElse("").replaceAll("^needs=\"bin/hermod |\"$", "").split(" "))
            .as("install.sh asks for every part that a Linux machine is sent").containsExactlyInAnyOrderElementsOf(NativeProgram.PARTS);
        var rig = linux("m");
        asked(rig, came("one", "", false).toString());
        var before = all(rig, WHOLE);
        rig.ran();
        var came = came("two", "", false);
        for (var part : List.of("hermod.service", "devices.sh")) {
            Files.move(came.resolve(part), dir.resolve("away"));
            var said = asked(rig, came.toString());
            assertThat(said).isEqualTo(new RootScriptRig.Said("hermod: what came is not whole: " + part + " is missing\n", 1));
            Files.move(dir.resolve("away"), came.resolve(part));
        }
        assertThat(all(rig, WHOLE)).isEqualTo(before);
        assertThat(rig.ran()).noneMatch(l -> l.startsWith("systemctl stop") || l.equals("systemd-run"));
    }

    // ── a Mac ──

    private RootScriptRig mac(String name) throws Exception {
        RootScriptRig.assumeItCanRun();
        var rig = new RootScriptRig(dir.resolve(name), "install-mac.sh").with("HERMOD_PATIENCE", "2");
        for (var gone : List.of("opt/hermod", "etc/hermod", "var/lib/hermod")) Files.delete(rig.at(gone));
        for (var d : List.of("Library/LaunchDaemons", "etc/newsyslog.d", "var/log")) rig.folder(d);
        rig.stand("launchctl", """
            echo "launchctl $*" >> "$RAN"
            sock=$HERMOD_TREE/var/lib/hermod-run/hermod.sock
            case "$1" in
              bootout) rm -f "$sock" ;;
              bootstrap) "$HERMOD_TREE/opt/hermod/bin/hermod" serve && ln -sf SOCKET "$sock" ;;
              print) [ -e "$sock" ] && echo "	pid = 77" ;;
            esac
            exit 0
            """.replace("SOCKET", socket().toString()));
        rig.stand("dscl", "case \"$2\" in -read) [ -e \"$DIR/account\" ] ;; -list) echo \"root 0\" ;; -create) : > \"$DIR/account\" ;; esac\n");
        rig.stand("ps", "case \"$*\" in *' -o command= '*|-p*) exec /usr/bin/ps \"$@\" ;; esac\n");
        rig.stand("find", "exec /usr/bin/find \"$@\"\n");
        rig.stand("sudo", "echo \"sudo $*\" >> \"$RAN\"\nshift 3\nexec \"$@\"\n");
        // There are no such accounts here, and nothing belongs to anybody else in a space of its own.
        rig.stand("chown", "true\n");
        rig.stand("install", "for a in \"$@\"; do shift; case \"$a\" in -o|-g) skip=1 ;; *) [ -n \"${skip:-}\" ] || set -- \"$@\" \"$a\"; skip= ;; esac; done\nexec /usr/bin/install \"$@\"\n");
        rig.stand("java_home", "true\n");
        return rig;
    }

    /** With a Java beside it: the machine's own is asked for with a program that only a Mac has. */
    private Path cameToAMac(String version, String cannot) throws IOException {
        var came = came(version, cannot, true);
        Files.delete(came.resolve("the-machines-java"));
        var java = Files.createDirectories(came.resolve("runtime/bin")).resolve("java");
        Files.writeString(java, "#!/bin/sh\necho \"openjdk 25 2026-11-17\"\n");
        Files.setPosixFilePermissions(java, PosixFilePermissions.fromString("rwxr-xr-x"));
        return came;
    }

    @Test
    void a_mac_goes_back_to_the_older_one_in_the_same_way() throws Exception {
        String[] whole = {"opt", "Library", "etc/hermod", "var/lib/hermod", "usr/local/bin"};
        for (var cannot : List.of("can-read", "serve", "status", "hangs-status")) {
            var rig = mac(cannot);
            var first = asked(rig, cameToAMac("one-" + cannot, "").toString());
            assertThat(first.code()).as(first.out()).isZero();
            Files.writeString(rig.at("Library/LaunchDaemons/org.wyrdsekai.hermod.plist"), "changed by hand\n");
            var before = all(rig, whole);
            rig.ran();
            var said = asked(rig, cameToAMac("two-" + cannot, cannot).toString());
            assertThat(said.code()).as(said.out()).isEqualTo(1);
            assertThat(all(rig, whole)).as(cannot).isEqualTo(before);
            if (cannot.equals("can-read")) {
                assertThat(said.last()).startsWith("hermod: the new hermod cannot read what this machine keeps, so nothing was changed");
                assertThat(rig.ran()).noneMatch(l -> l.startsWith("launchctl boot")).anyMatch(l -> l.startsWith("sudo -n -u _hermod "));
            } else {
                assertThat(said.last()).isEqualTo("hermod: the new hermod does not start on this machine. The one that was here before is back in its place, and runs again");
                assertThat(rig.ran()).containsSubsequence("two-" + cannot + " serve", "launchctl bootout system/org.wyrdsekai.hermod", "one-" + cannot + " serve", "one-" + cannot + " status");
            }
            var good = asked(rig, cameToAMac("three-" + cannot, "").toString());
            assertThat(good.code()).as(good.out()).isZero();
            assertThat(Files.readString(rig.at("opt/hermod/made-from"))).isEqualTo("three-" + cannot + "\n");
            try (var left = Files.list(rig.at("opt"))) { assertThat(left.map(p -> p.getFileName().toString())).containsExactly("hermod"); }
        }
    }

    // ── cut off, and two at once: the same on both ──

    /** A machine with the first hermod on it, and how the next one comes to it. */
    private record Box(RootScriptRig rig, String[] whole, boolean mac, String name) {}

    private Path cameTo(Box box, String version, String cannot) throws IOException { return box.mac() ? cameToAMac(box.name() + "-" + version, cannot) : came(box.name() + "-" + version, cannot, false); }

    private List<Box> boxes(String name) throws Exception {
        var all = List.of(new Box(linux(name + "-linux"), WHOLE, false, name + "-linux"), new Box(mac(name + "-mac"), new String[]{"opt", "Library", "etc/hermod", "var/lib/hermod", "usr/local/bin"}, true, name + "-mac"));
        for (var b : all) {
            var said = asked(b.rig(), cameTo(b, "one", "").toString());
            assertThat(said.code()).as(said.out()).isZero();
            Files.writeString(unit(b), "changed by hand\n");
        }
        return all;
    }

    private Path unit(Box b) { return b.rig().at(b.mac() ? "Library/LaunchDaemons/org.wyrdsekai.hermod.plist" : "etc/systemd/system/hermod.service"); }

    private Path sock(Box b) { return b.rig().at(b.mac() ? "var/lib/hermod-run/hermod.sock" : "run/hermod/hermod.sock"); }

    private Path run(Box b) { return b.rig().at(b.mac() ? "var/run/hermod-install" : "run/hermod-install"); }

    private String is(Box b) throws IOException { return Files.readString(b.rig().at("opt/hermod/made-from")).strip().replace(b.name() + "-", ""); }

    private interface Holds { boolean now() throws Exception; }

    private static void until(String what, Holds h) throws Exception {
        for (int i = 0; i < 600; i++) { if (h.now()) return; Thread.sleep(50); }
        throw new AssertionError("in half a minute this was not so: " + what);
    }

    /** Ended by force, with everything that it began and that is still its own: what a system does when a connection goes. */
    private static void withAllOfIts(Process first) throws InterruptedException {
        var its = first.descendants().toList();
        first.destroyForcibly().waitFor();
        its.forEach(ProcessHandle::destroyForcibly);
    }

    private boolean ranYet(Box b, String line) throws IOException { return Files.exists(b.rig().ran) && Files.readAllLines(b.rig().ran).contains(b.name() + "-" + line); }

    /** The power went after the newer one was put in its place and before it had answered. */
    private void cutOff(Box b, String version, String cannot) throws Exception {
        var one = b.rig().at("opt/hermod");
        Files.copy(unit(b), one.resolve(b.mac() ? "plist.before" : "unit.before"));
        if (!b.mac()) Files.writeString(one.resolve("cores.before"), "");
        Files.move(one, b.rig().at("opt/hermod.old"));
        var two = cameTo(b, version, cannot);
        assertThat(new ProcessBuilder("cp", "-R", two.toString(), one.toString()).start().waitFor()).isZero();
        Files.writeString(unit(b), "that of the newer one\n");
        if (!cannot.isEmpty()) Files.deleteIfExists(sock(b)); // its service does not come up
        b.rig().ran();
    }

    @Test
    void what_an_install_left_that_was_cut_off_is_never_taken_for_the_one_that_worked() throws Exception {
        for (var b : boxes("cut")) {
            var before = all(b.rig(), b.whole());
            cutOff(b, "two", "serve");
            var said = asked(b.rig(), cameTo(b, "three", "serve").toString()); // and the next one fails too
            assertThat(said.code()).isEqualTo(1);
            assertThat(said.out()).as(b.name()).contains("hermod: an install before this one was cut off before its hermod had answered. The one that was here before is back in its place, and runs again");
            assertThat(said.last()).isEqualTo("hermod: the new hermod does not start on this machine. The one that was here before is back in its place, and runs again");
            assertThat(is(b)).isEqualTo("one");
            assertThat(all(b.rig(), b.whole())).isEqualTo(before);

            // Half of the unproven one is gone already: the way back itself was cut off.
            cutOff(b, "four", "serve");
            Files.delete(b.rig().at("opt/hermod/bin/hermod"));
            Files.createDirectories(b.rig().at("opt/hermod.gone/lib"));
            assertThat(asked(b.rig(), cameTo(b, "five", "can-read").toString()).out()).contains("The one that was here before is back in its place, and runs again").contains("cannot read what this machine keeps");
            assertThat(all(b.rig(), b.whole())).isEqualTo(before);
        }
    }

    @Test
    void where_the_newer_one_came_up_after_all_it_stays_and_the_older_one_goes() throws Exception {
        for (var b : boxes("up")) {
            cutOff(b, "two", "");
            var said = asked(b.rig(), cameTo(b, "three", "can-read").toString());
            assertThat(said.out()).as(b.name()).contains("hermod: an install before this one was cut off. The hermod that it put here answers, and stays");
            assertThat(is(b)).isEqualTo("two");
            try (var left = Files.list(b.rig().at("opt"))) { assertThat(left.map(p -> p.getFileName().toString())).containsExactly("hermod"); }
        }
    }

    @Test
    void once_the_older_one_is_stopped_no_signal_keeps_the_machine_from_the_end_of_it() throws Exception {
        for (var b : boxes("signals")) {
            var before = all(b.rig(), b.whole());
            b.rig().ran();
            var waits = b.rig().begin(dir.resolve("said-" + b.name()), cameTo(b, "two", "status").toString());
            until("the newer one was started", () -> ranYet(b, "two serve"));
            // The connection goes, and whatever a hand or a system sends goes to both, the way back included.
            var works = Long.parseLong(Files.readString(b.mac() ? run(b).resolve("pid") : b.rig().dir.resolve("at-work")).strip());
            for (int i = 0; ProcessHandle.of(works).map(ProcessHandle::isAlive).orElse(false); i++) {
                for (var signal : List.of("HUP", "TERM", "INT", "PIPE")) for (var to : List.of(works, waits.pid())) new ProcessBuilder("kill", "-" + signal, "" + to).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor();
                assertThat(i).as("it ends").isLessThan(400);
                Thread.sleep(50);
            }
            assertThat(waits.waitFor()).isEqualTo(1);
            assertThat(Files.readString(dir.resolve("said-" + b.name()))).endsWith("hermod: this machine goes on with it by itself. The same install once more says what became of it\n");
            assertThat(all(b.rig(), b.whole())).as(b.name()).isEqualTo(before);
            assertThat(b.rig().ran()).containsSubsequence(b.name() + "-two serve", b.name() + "-one serve", b.name() + "-one status");

            var next = asked(b.rig(), cameTo(b, "three", "").toString());
            assertThat(next.out()).startsWith("hermod: the install before this one lost its connection, and this machine finished it by itself. It ended so: the new hermod does not start on this machine. The one that was here before is back in its place, and runs again\n");
            assertThat(is(b)).isEqualTo("three");
            assertThat(asked(b.rig(), cameTo(b, "four", "").toString()).out()).as("it is said once").startsWith("hermod: runs on ");
        }
    }

    @Test
    void a_second_install_beside_the_first_touches_nothing_also_when_nobody_waits_for_the_first() throws Exception {
        for (var b : boxes("two")) {
            b.rig().ran();
            var first = b.rig().begin(dir.resolve("said-" + b.name()), cameTo(b, "two", "late-status").toString());
            until("the newer one was started", () -> ranYet(b, "two serve"));
            var second = cameTo(b, "three", "");
            assertThat(asked(b.rig(), second.toString())).as(b.name()).isEqualTo(new RootScriptRig.Said("hermod: another install of this machine is going on. This one has touched nothing\n", 1));
            withAllOfIts(first); // ended by force: it can say nothing and clean up nothing
            var said = asked(b.rig(), second.toString());
            // The moment after, a last child of it may still have its lock.
            assertThat(said.last()).startsWith("hermod: an").contains("install of this machine is").contains("This one has touched nothing");
            until("the first has ended by itself", () -> Files.exists(run(b).resolve("ended")));
            // A system's service is over when nothing of it runs any more, and until then no other can begin under its name.
            Thread.sleep(1500);
            if (!b.mac()) assertThat(new ProcessBuilder("pgrep", "-s", Files.readString(b.rig().dir.resolve("at-work")).strip()).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor()).as("nothing of it is left").isEqualTo(1);
            assertThat(is(b)).isEqualTo("two");
            var then = asked(b.rig(), second.toString());
            assertThat(then.out()).startsWith("hermod: the install before this one lost its connection, and this machine finished it by itself. It ended so: runs on ");
            assertThat(is(b)).isEqualTo("three");
        }
    }

    @Test
    void one_that_hangs_is_waited_for_by_the_clock_and_one_that_is_slow_is_not_sent_away() throws Exception {
        for (var b : boxes("hangs")) {
            var before = all(b.rig(), b.whole());
            for (var cannot : List.of("hangs-can-read", "hangs-status")) {
                long began = System.nanoTime();
                var said = asked(b.rig(), cameTo(b, cannot, cannot).toString());
                assertThat((System.nanoTime() - began) / 1_000_000_000).as(cannot + ", where a minute is two seconds").isLessThan(12);
                assertThat(said.code()).isEqualTo(1);
                assertThat(said.last()).contains(cannot.equals("hangs-status") ? "is back in its place, and runs again" : "cannot read what this machine keeps");
                assertThat(all(b.rig(), b.whole())).isEqualTo(before);
            }
            assertThat(asked(b.rig(), cameTo(b, "slow", "late-status").toString()).out()).startsWith("hermod: runs on ");
            assertThat(is(b)).isEqualTo("slow");
        }
    }

    /** Over SSH a script begins in the home of whoever logged in. The service's account may not open that, and on a Mac a program that may not open its own folder complains, or ends. */
    @Test
    void the_newer_one_is_not_asked_in_the_home_of_whoever_logged_in() throws Exception {
        for (var b : boxes("home")) {
            b.rig().ran();
            assertThat(asked(b.rig(), cameTo(b, "two", "").toString()).code()).isZero();
            assertThat(b.rig().ran()).contains(b.name() + "-two is asked in /");
        }
    }

    @Test
    void where_it_answers_and_something_does_not_work_yet_that_is_said_and_it_stays() throws Exception {
        for (var b : boxes("ready")) {
            var said = asked(b.rig(), cameTo(b, "two", "ready").toString());
            assertThat(said.code()).isZero();
            assertThat(said.out()).as(b.name()).startsWith("hermod: it answers, and this does not work yet: the page for phones. Why: ").contains("hermod: runs on ");
            assertThat(is(b)).isEqualTo("two");
        }
    }

    @Test
    void where_the_older_one_cannot_be_put_back_it_is_not_said_that_it_is_and_the_next_install_does_it() throws Exception {
        for (var b : boxes("held")) {
            var before = all(b.rig(), b.whole());
            // As if something held it: the older one does not move back, this once.
            b.rig().stand("mv", "case \"$1\" in */opt/hermod.old) [ -e \"$DIR/lets-go\" ] || exit 1 ;; esac\nexec /usr/bin/mv \"$@\"\n");
            var said = asked(b.rig(), cameTo(b, "two", "serve").toString());
            assertThat(said.last()).as(b.name()).isEqualTo("hermod: the new hermod does not start on this machine, and the one that was here before could not be put back in its place. It is whole, in /opt/hermod.old, and the same install once more puts it back");
            b.rig().says("lets-go");
            assertThat(asked(b.rig(), cameTo(b, "three", "can-read").toString()).out()).contains("The one that was here before is back in its place, and runs again");
            assertThat(all(b.rig(), b.whole())).isEqualTo(before);
        }
    }

    /** Whatever a hermod or its Java does when it is asked, the install ends by the clock, and says so. */
    @Test
    void a_java_that_hangs_is_not_waited_for_either_and_nothing_was_changed() throws Exception {
        for (var b : boxes("java")) {
            var before = all(b.rig(), b.whole());
            var came = cameToAMac(b.name() + "-two", "");
            Files.writeString(came.resolve("runtime/bin/java"), "#!/bin/sh\nexec sleep 300\n");
            long began = System.nanoTime();
            var said = asked(b.rig(), came.toString());
            assertThat((System.nanoTime() - began) / 1_000_000_000).isLessThan(20);
            assertThat(said.last()).as(b.name()).isEqualTo("hermod: what hermod is to run on did not answer in time, and nothing was changed");
            assertThat(all(b.rig(), b.whole())).isEqualTo(before);
        }
    }

    @Test
    void where_it_hangs_when_asked_what_does_not_work_yet_the_install_goes_on_without_that() throws Exception {
        for (var b : boxes("waits")) {
            // It answers, and then 'ready' does not come back: 20 seconds, which are 5 here.
            var said = asked(b.rig(), cameTo(b, "two", "hangs-ready").toString());
            assertThat(said.code()).as(said.out()).isZero();
            assertThat(said.last()).as(b.name()).startsWith("hermod: runs on ");
            assertThat(is(b)).isEqualTo("two");
        }
    }

    // ── a Mac that lends its screen, and the daily copy ──

    /** Hermod's own helper for a Mac, as it comes along. macOS knows it by all that is in it, and another one has to be allowed anew. */
    private static void helper(Path at, String is, String says) throws IOException {
        for (var f : List.of("MacOS/Hermod", "Info.plist", "_CodeSignature/CodeResources")) {
            var to = at.resolve("Hermod.app/Contents").resolve(f);
            Files.createDirectories(to.getParent());
            Files.writeString(to, f.equals("Info.plist") ? says : is);
        }
    }

    @Test
    void the_helper_of_a_mac_is_the_one_of_the_hermod_that_stays() throws Exception {
        var changed = "Hermod's helper is another one than before";
        var rig = mac("helped");
        var said = asked(rig, cameToAMac("none", "").toString());
        assertThat(said.code()).as("a Mac without one is a whole Mac: " + said.out()).isZero();
        assertThat(rig.at("opt/hermod/Hermod.app")).doesNotExist();
        var first = cameToAMac("first", "");
        helper(first, "one", "1");
        said = asked(rig, first.toString());
        assertThat(said.code()).as(said.out()).isZero();
        assertThat(said.out()).as("nobody had allowed one before").doesNotContain(changed);
        var had = all(rig, "opt/hermod/Hermod.app");
        assertThat(had).isNotEmpty();
        // The newer one goes with the hermod that brought it: nothing of it stays behind, and nobody is told to allow it.
        for (var cannot : List.of("can-read", "serve", "status")) {
            var came = cameToAMac("helped-" + cannot, cannot);
            helper(came, "another", "1");
            said = asked(rig, came.toString());
            assertThat(said.code()).as(said.out()).isEqualTo(1);
            assertThat(all(rig, "opt/hermod/Hermod.app")).as(cannot).isEqualTo(had);
            assertThat(said.out()).as(cannot).doesNotContain(changed);
        }
        // One that came without a helper keeps the one that is there; and one that is the same is the same.
        said = asked(rig, cameToAMac("without-one", "").toString());
        assertThat(said.code()).as(said.out()).isZero();
        assertThat(all(rig, "opt/hermod/Hermod.app")).isEqualTo(had);
        var same = cameToAMac("same", "");
        helper(same, "one", "1");
        assertThat(asked(rig, same.toString()).out()).doesNotContain(changed);
        assertThat(all(rig, "opt/hermod/Hermod.app")).isEqualTo(had);
        // Changed in what is no program too: macOS would not know it again.
        var other = cameToAMac("other", "");
        helper(other, "one", "2");
        said = asked(rig, other.toString());
        assertThat(said.code()).as(said.out()).isZero();
        assertThat(said.out()).contains(changed).contains("sh /opt/hermod/from-mac.sh allow camera");
        assertThat(Files.readString(rig.at("opt/hermod/Hermod.app/Contents/Info.plist"))).isEqualTo("2");
        // And half of one is refused before anything is touched.
        var before = all(rig, "opt/hermod");
        rig.ran();
        var half = cameToAMac("half", "");
        helper(half, "one", "3");
        Files.delete(half.resolve("Hermod.app/Contents/_CodeSignature/CodeResources"));
        assertThat(asked(rig, half.toString())).isEqualTo(new RootScriptRig.Said("hermod: what came is not whole: a part of Hermod.app is missing\n", 1));
        assertThat(all(rig, "opt/hermod")).isEqualTo(before);
        assertThat(rig.ran()).noneMatch(l -> l.startsWith("launchctl boot"));
    }

    @Test
    void where_a_cut_off_install_had_put_a_newer_helper_and_its_hermod_stays_that_is_said_by_the_next() throws Exception {
        var rig = mac("cut");
        var first = cameToAMac("cut-one", "");
        helper(first, "one", "1");
        assertThat(asked(rig, first.toString()).code()).isZero();
        // As the power leaves it: the older one aside, the newer one in place and answering.
        var second = cameToAMac("cut-two", "");
        helper(second, "two", "1");
        copied(rig.at("opt/hermod"), rig.at("opt/hermod.old"));
        copied(second.resolve("Hermod.app"), rig.at("opt/hermod/Hermod.app"));
        var said = asked(rig, second.toString());
        assertThat(said.code()).as(said.out()).isZero();
        assertThat(said.out()).contains("answers, and stays").containsOnlyOnce("Hermod's helper is another one than before");
    }

    private static void copied(Path from, Path to) throws Exception { assertThat(new ProcessBuilder("cp", "-RT", from.toString(), to.toString()).start().waitFor()).isZero(); }

    @Test
    void a_mac_that_lends_still_lends_after_an_install_and_after_one_that_went_back() throws Exception {
        var rig = mac("lends");
        assertThat(asked(rig, cameToAMac("one", "").toString()).code()).isZero();
        rig.file("etc/hermod-devices/.lend", "yes\n");
        rig.file("etc/hermod-devices/tv", "screen\n");
        rig.file("var/lib/hermod-seats/.root/.lock", "");
        var job = rig.file("Library/LaunchDaemons/org.wyrdsekai.hermod.devices.plist", "<string>/usr/bin/perl</string><string>/opt/hermod/devices-mac.pl</string><string>serve</string>\n");
        String[] its = {"etc/hermod-devices", "var/lib/hermod-seats", "Library/LaunchDaemons/org.wyrdsekai.hermod.devices.plist"};
        var before = all(rig, its);
        rig.ran();
        for (var cannot : List.of("", "serve", "can-read", "hangs-status")) {
            var said = asked(rig, cameToAMac("next-" + cannot, cannot).toString());
            assertThat(said.code()).as(said.out()).isEqualTo(cannot.isEmpty() ? 0 : 1);
            assertThat(all(rig, its)).as(cannot).isEqualTo(before);
            for (var part : List.of("devices-mac.pl", "carry-mac.sh", "java-mac.sh")) assertThat(rig.at("opt/hermod").resolve(part)).as("what that job runs is there: " + cannot).exists();
        }
        assertThat(rig.ran()).as("launchd is asked nothing about that job").noneMatch(l -> l.contains("hermod.devices"));
        assertThat(job).exists();
        // And one that came without these is not put there.
        for (var part : List.of("devices-mac.pl", "carry-mac.sh", "from-mac.sh", "java-mac.sh")) {
            var came = cameToAMac("without", "");
            Files.delete(came.resolve(part));
            assertThat(asked(rig, came.toString())).isEqualTo(new RootScriptRig.Said("hermod: what came is not whole: " + part + " is missing\n", 1));
            try (var all = Files.walk(came)) { for (var p : all.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p); }
        }
    }

    @Test
    void the_job_of_the_daily_copy_is_mended_only_once_the_newer_one_answers() throws Exception {
        var rig = mac("daily");
        assertThat(asked(rig, cameToAMac("one", "").toString()).code()).isZero();
        var keep = rig.file("Library/LaunchDaemons/org.wyrdsekai.hermod.keep.plist", "<string>/usr/local/bin/hermod</string><string>keep</string>\n");
        rig.ran();
        assertThat(asked(rig, cameToAMac("two", "serve").toString()).code()).isEqualTo(1);
        assertThat(Files.readString(keep)).contains("/usr/local/bin/hermod");
        assertThat(rig.ran()).noneMatch(l -> l.contains("hermod.keep"));
        assertThat(asked(rig, cameToAMac("three", "").toString()).out()).startsWith("hermod: runs on ");
        assertThat(Files.readString(keep)).isEqualTo("<string>/opt/hermod/bin/hermod</string><string>keep</string>\n");
        assertThat(rig.ran()).containsSubsequence("three status", "launchctl bootout system/org.wyrdsekai.hermod.keep", "launchctl bootstrap system " + keep);
    }

    /** One from before Hermod looked which Java root may run, with none of its own, would have root run whatever Java the Mac has. */
    @Test
    void an_older_one_that_does_not_look_which_java_root_runs_is_not_asked_as_root() throws Exception {
        var rig = mac("older");
        assertThat(asked(rig, cameToAMac("one", "").toString()).code()).isZero();
        try (var its = Files.walk(rig.at("opt/hermod/runtime"))) { for (var p : its.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p); }
        Files.delete(rig.at("opt/hermod/java-mac.sh"));
        Files.writeString(rig.at("Library/LaunchDaemons/org.wyrdsekai.hermod.plist"), "<key>JAVA_HOME</key><string>/Library/some java</string>\n");
        rig.ran();
        assertThat(asked(rig, cameToAMac("two", "serve").toString()).last()).endsWith("is back in its place, and runs again");
        assertThat(rig.ran()).anyMatch(l -> l.startsWith("sudo -n -u _hermod /usr/bin/env JAVA_HOME=/Library/some java ") && l.contains("/opt/hermod/bin/hermod status"))
            .containsSubsequence("one serve", "one status");
    }

    // ── Windows, as far as a PowerShell on another system can say it ──

    /** What only Windows has is played: the tasks, cmd, and who is an administrator. A hermod there is what stands in its hermod.bat. */
    private static final String PLAYED = """
        $env:ProgramFiles = "DIR/Program Files"; $env:ProgramData = "DIR/ProgramData"; $env:COMPUTERNAME = "BOX"
        function Ran($m) { [IO.File]::AppendAllText("DIR/ran", "$m`n") }
        function Get-ScheduledTask { param($TaskName, $ErrorAction)
            if ($TaskName -eq "hermod-install") { if (Test-Path "DIR/at-work") { [pscustomobject]@{ State = $(if (Test-Path "/proc/$(Get-Content "DIR/at-work")") { "Running" } else { "Ready" }) } } }
            elseif (Test-Path "DIR/task") { [pscustomobject]@{ State = $(if (Test-Path "DIR/ProgramData/hermod/run/hermod.sock") { "Running" } else { "Ready" }) } } }
        function Stop-ScheduledTask { param($TaskName, $ErrorAction) Ran "stop"; Remove-Item "DIR/ProgramData/hermod/run/hermod.sock" -Force -ErrorAction SilentlyContinue }
        function Register-ScheduledTask { param($TaskName, $Description, $Action, $Trigger, $Principal, $Settings, [switch]$Force) if ($TaskName -eq "hermod") { New-Item "DIR/task" -ItemType File -Force } else { [IO.File]::WriteAllText("DIR/does", $Action) } }
        function Unregister-ScheduledTask { param($TaskName, [switch]$Confirm, $ErrorAction) Remove-Item "DIR/at-work" -Force -ErrorAction SilentlyContinue }
        function Start-ScheduledTask { param($TaskName)
            if ($TaskName -eq "hermod-install") { & /bin/sh -c "setsid $(Get-Content "DIR/does") </dev/null >/dev/null 2>&1 & echo `$! > 'DIR/at-work'"; return }
            $b = (Get-Content "DIR/Program Files/hermod/bin/hermod.bat").Trim(); Ran "start $b"; if ($b -notlike "*serve*") { New-Item "DIR/ProgramData/hermod/run/hermod.sock" -ItemType File -Force | Out-Null } }
        function New-ScheduledTaskAction { param($Execute, $Argument) "'$Execute' $($Argument -replace '\\\\', '/' -replace '"', "'")" }
        function New-ScheduledTaskTrigger { param([switch]$AtStartup) }
        function New-ScheduledTaskPrincipal { param($UserId, $LogonType) }
        function New-ScheduledTaskSettingsSet { param($RestartCount, $RestartInterval, $ExecutionTimeLimit, [switch]$AllowStartIfOnBatteries, [switch]$DontStopIfGoingOnBatteries, $Priority) }
        function Get-CimInstance { param($Class, $Filter) }
        function Get-Process { param($Name, $Id, $ErrorAction) }
        function icacls { /bin/true }
        function cmd { /bin/true }
        function Start-Process { param($FilePath, $ArgumentList, [switch]$NoNewWindow, [switch]$PassThru)
            if ($ArgumentList -match '"([^"]*)[\\\\/]bin[\\\\/]java.exe" (--version|--add-modules|-Xshare)') {
                $hangs = $Matches[2] -eq "--version" -and (Test-Path "$($Matches[1])/hangs")
                if ($Matches[2] -eq "--version") { [IO.File]::WriteAllText("DIR/Program Files/hermod.install/why", "openjdk 25 2026-11-17`n") }
                $p = [pscustomobject]@{ Handle = 1; Id = 0; ExitCode = 0; Hangs = $hangs }
                $p | Add-Member ScriptMethod WaitForExit { param($ms) if ($this.Hangs) { [Threading.Thread]::Sleep($ms); return $false }; return $true }
                return $p }
            if ($ArgumentList -notmatch '"([^"]*)[\\\\/](bin[\\\\/]hermod.bat|hermod.cmd)" (can-read|status|ready) --end-after') { throw "not understood: $ArgumentList" }
            $folder = $Matches[1]; $what = $Matches[3]
            $b = (Get-Content "$folder/bin/hermod.bat").Trim(); Ran "$b $what"
            $p = [pscustomobject]@{ Handle = 1; Id = 0; ExitCode = 0; Hangs = ($b -like "*hangs-$what*") }
            if (-not $p.Hangs -and $b -like "*late-$what*") { Ran "late"; if (@(Get-Content "DIR/ran" | Where-Object { $_ -eq "late" }).Count -lt 3) { $p.ExitCode = 1 } }
            elseif ($b -like "*$what*") {
                if ($what -ne "ready") { $p.ExitCode = 1 }
                [IO.File]::WriteAllText("DIR/Program Files/hermod.install/why", $(if ($what -eq "ready") { "the page for phones`n" } else { "hermod: the house: it knows no such kind`n" }))
            } elseif ($what -eq "ready") { [IO.File]::WriteAllText("DIR/Program Files/hermod.install/why", "") }
            $p | Add-Member ScriptMethod WaitForExit { param($ms) if ($this.Hangs) { [Threading.Thread]::Sleep($ms); return $false }; return $true }
            return $p }
        """;

    private Process windowsBegins(Path came, Path says) throws Exception {
        var script = Files.readString(PARTS.resolve("install.ps1"));
        var admin = script.lines().filter(l -> l.startsWith("if (-not ([Security.Principal.WindowsPrincipal]")).toList();
        assertThat(admin).hasSize(1);
        var param = "param([string]$From = \"\", [string]$Phase = \"\")\n";
        assertThat(script).contains(param);
        var file = Files.writeString(came.resolve("install.ps1"), script.replace(admin.get(0) + "\n", "").replace("[Environment]::GetEnvironmentVariable(\"Path\", \"Machine\")", "\"/usr/bin\"").replace(param, param + PLAYED.replace("DIR", dir.toString())));
        var b = new ProcessBuilder("pwsh", "-NoProfile", "-NonInteractive", "-File", file.toString(), came.toString()).redirectErrorStream(true).redirectOutput(says.toFile()).redirectInput(new java.io.File("/dev/null"));
        b.environment().put("HERMOD_PATIENCE", "2");
        return b.start();
    }

    private String windows(Path came) throws Exception {
        var says = dir.resolve("windows-says");
        int code = windowsBegins(came, says).waitFor();
        var heard = "$env:ProgramFiles = '" + dir + "/Program Files'; " + Install.HEARD_ON_WINDOWS.replace("@", came.toString());
        assertThat(new ProcessBuilder("pwsh", "-NoProfile", "-NonInteractive", "-Command", heard).start().waitFor()).isZero();
        return code + " " + Files.readString(says).strip().lines().reduce((a, b) -> b).orElse("");
    }

    private static void needsAPowerShell() throws Exception {
        try { Assumptions.assumeTrue(new ProcessBuilder("pwsh", "-NoProfile", "-Command", "exit 0").start().waitFor() == 0); } catch (IOException none) { Assumptions.abort("no PowerShell here"); }
    }

    private Path cameToWindows(String version) throws IOException {
        var came = cameToAMac(version, "");
        Files.copy(came.resolve("runtime/bin/java"), came.resolve("runtime/bin/java.exe"));
        return came;
    }

    @Test
    void windows_goes_back_to_the_older_one_in_the_same_way() throws Exception {
        needsAPowerShell();
        var programs = dir.resolve("Program Files");
        assertThat(windows(cameToWindows("one"))).isEqualTo("0 hermod: runs on box");
        var before = files(programs);
        assertThat(before).contains("hermod/bin/hermod.bat one", "hermod/runtime/bin/java.exe");

        assertThat(windows(cameToWindows("two-can-read"))).isEqualTo("1 hermod: the new hermod cannot read what this machine keeps, so nothing was changed, and the one that is here goes on: the house: it knows no such kind");
        assertThat(files(programs)).isEqualTo(before);
        assertThat(ran()).doesNotContain("stop");

        Files.writeString(Files.createDirectories(dir.resolve("ProgramData/hermod/lib")).resolve("hermod.log"), "^C[main] a line of the log\r\n^C\r\n\u0003\r\n^Canother\r\n");
        for (var cannot : List.of("two-serve", "two-hangs-status")) {
            assertThat(windows(cameToWindows(cannot))).isEqualTo("1 hermod: the new hermod does not start on this machine. The one that was here before is back in its place, and runs again");
            assertThat(files(programs)).as(cannot).isEqualTo(before);
            assertThat(Files.readString(dir.resolve("windows-says"))).as("without what Windows writes there when it ends the service").contains("\n[main] a line of the log\nanother\nhermod: the new hermod does not");
            assertThat(ran()).containsSubsequence(cannot + " can-read", "stop", "start " + cannot, "stop", "start one", "one status");
        }
        // Its Java does not come back: that is said, and nothing was touched.
        var hangs = cameToWindows("two-java");
        Files.writeString(hangs.resolve("runtime/hangs"), "");
        assertThat(windows(hangs)).isEqualTo("1 hermod: what hermod is to run on did not answer in time, and nothing was changed");
        assertThat(files(programs)).isEqualTo(before);
        assertThat(dir.resolve("ran")).as("nothing was stopped or started").doesNotExist();
        assertThat(windows(cameToWindows("three"))).isEqualTo("0 hermod: runs on box");
        assertThat(files(programs)).contains("hermod/bin/hermod.bat three").doesNotContain("hermod.old").doesNotContain("hermod.new");
    }

    @Test
    void windows_holds_the_two_rules_when_it_is_cut_off_and_when_there_are_two() throws Exception {
        needsAPowerShell();
        var programs = dir.resolve("Program Files");
        var root = programs.resolve("hermod");
        assertThat(windows(cameToWindows("one"))).isEqualTo("0 hermod: runs on box");
        var before = files(programs);

        // Both folders are there, and the one in place never answered.
        Files.move(root, programs.resolve("hermod.old"));
        assertThat(new ProcessBuilder("cp", "-R", cameToWindows("cut-serve").toString(), root.toString()).start().waitFor()).isZero();
        Files.delete(dir.resolve("ProgramData/hermod/run/hermod.sock"));
        assertThat(windows(cameToWindows("two-can-read"))).startsWith("1 hermod: the new hermod cannot read");
        assertThat(Files.readString(dir.resolve("windows-says"))).contains("hermod: an install before this one was cut off before its hermod had answered. The one that was here before is back in its place, and runs again");
        assertThat(files(programs)).isEqualTo(before);

        // And where that one answers.
        Files.move(root, programs.resolve("hermod.old"));
        assertThat(new ProcessBuilder("cp", "-R", cameToWindows("came-up").toString(), root.toString()).start().waitFor()).isZero();
        assertThat(windows(cameToWindows("three-can-read"))).startsWith("1 hermod: the new hermod cannot read");
        assertThat(files(programs)).contains("hermod/bin/hermod.bat came-up").doesNotContain("hermod.old");

        // Two at once; and the first goes, as when its connection does.
        ran();
        var first = windowsBegins(cameToWindows("four-status"), dir.resolve("first-says"));
        until("the newer one was started", () -> Files.exists(dir.resolve("ran")) && Files.readString(dir.resolve("ran")).contains("start four-status"));
        var second = cameToWindows("five-ready");
        assertThat(windows(second)).isEqualTo("1 hermod: another install of this machine is going on. This one has touched nothing");
        withAllOfIts(first);
        until("the system has done it by itself", () -> Files.exists(programs.resolve("hermod.install/ended")));
        assertThat(files(programs)).as("the way back too").contains("hermod/bin/hermod.bat came-up").doesNotContain("hermod.old");
        assertThat(windows(second)).isEqualTo("0 hermod: runs on box");
        assertThat(Files.readString(dir.resolve("windows-says"))).contains("It ended so: the new hermod does not start on this machine. The one that was here before is back in its place, and runs again", "hermod: it answers, and this does not work yet: the page for phones. Why: ");
        assertThat(files(programs)).contains("hermod/bin/hermod.bat five-ready");

        // This one lives until its end and says it, and nobody is there who says that they heard it: the next tells of it, and only the next.
        assertThat(windowsBegins(cameToWindows("six-serve"), dir.resolve("nobody-reads")).waitFor()).isEqualTo(1);
        assertThat(windows(cameToWindows("seven"))).isEqualTo("0 hermod: runs on box");
        assertThat(Files.readString(dir.resolve("windows-says"))).startsWith("hermod: the install before this one lost its connection, and this machine finished it by itself. It ended so: the new hermod does not start on this machine.");
        assertThat(windows(cameToWindows("eight"))).isEqualTo("0 hermod: runs on box");
        assertThat(Files.readString(dir.resolve("windows-says"))).doesNotContain("the install before this one");
    }

    private List<String> ran() throws IOException {
        var all = Files.readAllLines(dir.resolve("ran"));
        Files.delete(dir.resolve("ran"));
        return all;
    }

    private static String files(Path of) throws IOException {
        try (var all = Files.walk(of)) {
            return all.filter(p -> !p.toString().contains("hermod.install")).sorted().map(p -> { try { return of.relativize(p) + (p.toString().endsWith("hermod.bat") ? " " + Files.readString(p) : ""); } catch (IOException e) { throw new java.io.UncheckedIOException(e); } }).collect(Collectors.joining("\n"));
        }
    }
}
