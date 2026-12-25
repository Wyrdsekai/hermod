package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * An install whose connection was cut left the machine waiting for a hermod that did not answer. The script there lived on, read how
 * it had ended, printed that to a connection that nobody held any more, and then deleted it: so the next install knew of nothing.
 * Now it is kept until the other end says that it heard it.
 *
 * <p>Here 'hermod install' itself runs the real scripts, on a made-up machine. What stands for SSH is a process whose output
 * is no longer read, while the script at its other end lives.</p>
 */
@Timeout(value = 120, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class AnInstallWhoseConnectionWentIsToldOfByTheNextTest {

    @TempDir Path dir;
    private final List<String> said = new ArrayList<>();
    private ServerSocketChannel open;

    @AfterEach
    void close() throws IOException {
        if (open == null) return;
        var at = ((UnixDomainSocketAddress) open.getLocalAddress()).getPath();
        open.close();
        Files.delete(at);
        Files.delete(at.getParent());
    }

    private RootScriptRig machine(boolean mac) throws Exception {
        RootScriptRig.assumeItCanRun();
        var rig = new RootScriptRig(dir.resolve(mac ? "mac" : "linux"), "install.sh").with("HERMOD_PATIENCE", "2");
        for (var gone : List.of("opt/hermod", "etc/hermod", "var/lib/hermod")) Files.delete(rig.at(gone));
        for (var d : List.of("usr/local/bin", "Library/LaunchDaemons", "etc/newsyslog.d", "var/log", "var/run")) rig.folder(d);
        if (!mac) rig.link("var/run/hermod-install", rig.at("run/hermod-install")); // there /var/run is /run
        var at = Files.createTempDirectory("hermod-s").resolve("s");
        open = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        open.bind(UnixDomainSocketAddress.of(at));
        rig.stand("systemctl", "sock=$HERMOD_TREE/run/hermod/hermod.sock\ncase \"$*\" in *is-active*hermod-install*) kill -0 \"$(cat \"$DIR/at-work\")\" 2>/dev/null; exit ;; *is-active*) [ -e \"$sock\" ]; exit ;; *stop*) rm -f \"$sock\" ;; *start*) ln -sf " + at + " \"$sock\" ;; esac\nexit 0\n");
        rig.stand("systemd-run", "while [ \"$1\" != /bin/sh ]; do shift; done\n( setsid \"$@\" </dev/null >/dev/null 2>&1 & echo $! > \"$DIR/at-work\" )\n");
        rig.stand("launchctl", "sock=$HERMOD_TREE/var/lib/hermod-run/hermod.sock\ncase \"$1\" in bootout) rm -f \"$sock\" ;; bootstrap) ln -sf " + at + " \"$sock\" ;; print) [ -e \"$sock\" ] && echo \"\tpid = 77\" ;; esac\nexit 0\n");
        rig.stand("dscl", "case \"$2\" in -read) [ -e \"$DIR/account\" ] ;; -list) echo \"root 0\" ;; -create) : > \"$DIR/account\" ;; esac\n");
        rig.stand("ps", "case \"$*\" in *' -o command= '*|-p*) exec /usr/bin/ps \"$@\" ;; esac\n");
        for (var t : List.of("setsid", "find")) rig.stand(t, "exec /usr/bin/" + t + " \"$@\"\n");
        rig.stand("sudo", "[ \"$1\" != -n ] || shift\n[ \"$1\" != -u ] || shift 2\nexec \"$@\"\n");
        rig.stand("chown", "true\n");
        rig.stand("install", "for a in \"$@\"; do shift; case \"$a\" in -o|-g) skip=1 ;; *) [ -n \"${skip:-}\" ] || set -- \"$@\" \"$a\"; skip= ;; esac; done\nexec /usr/bin/install \"$@\"\n");
        rig.standIns("journalctl", "useradd");
        rig.says("as-anybody");
        return rig;
    }

    /** What came to the machine: a hermod that is a script, which answers or hangs. */
    private Path came(String version, boolean hangs) throws IOException {
        var came = Files.createDirectories(dir.resolve("came-" + version));
        for (var p : Install.PARTS) Files.copy(Path.of("src/main/dist").resolve(p), came.resolve(p));
        Files.writeString(Files.createDirectories(came.resolve("lib")).resolve("hermod-core-1.jar"), version);
        for (var e : Map.of("bin/hermod", "[ \"$1\" != status ] || " + (hangs ? "exec sleep 300" : "exit 0"), "runtime/bin/java", "echo 'openjdk 25 2026-11-17'").entrySet()) {
            var f = came.resolve(e.getKey());
            Files.createDirectories(f.getParent());
            Files.writeString(f, "#!/bin/sh\n" + e.getValue() + "\n");
            Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        return came;
    }

    private static final String LINE = "system=%s\nprocessor=x86_64\nname=box\nuser=sam\nservice=systemd\njava=25\nroot=yes\naddresses=eth0:10.0.0.9/\nfree=9000\n";

    /** @param how with what SSH ends in the middle; null where the connection holds */
    private void install(RootScriptRig rig, boolean mac, Path came, String how) throws IOException {
        var script = new ArrayList<Process>();
        said.clear();
        new Install((command, in) -> {
            try {
                // The rig's tree is the machine's: what is asked over SSH names its files as they are there.
                var line = command.replace("/var/run/", rig.at("var/run") + "/").replace("/install.sh ", mac ? "/install-mac.sh " : "/install.sh ");
                if (command.equals("sh -s")) {
                    var asks = new String(in, StandardCharsets.UTF_8).replace("/var/run/", rig.at("var/run") + "/").replace("/opt/hermod", rig.at("opt/hermod").toString()).replace("within 10 ", "within 1 ");
                    var found = rig.system(asks).out().lines().filter(l -> l.matches("(before|silent|hermod|runtime|kind)=.+")).toList();
                    return LINE.formatted(mac ? "Darwin" : "Linux") + String.join("\n", found) + "\n";
                }
                if (command.equals("mktemp -d")) return came + "\n";
                if (command.startsWith("tar ") || command.contains("&& tar ")) return "";
                if (!command.contains("/install.sh ")) return rig.system(line).out();
                var p = rig.begin(line);
                script.add(p);
                if (how != null) {
                    for (int i = 0; i < 600 && !Files.exists(rig.at("opt/hermod.old")); i++) Thread.sleep(20);
                    p.getInputStream().close(); // nobody holds the other end any more, and the script there does not know
                    p.getErrorStream().close();
                    throw new IOException(how);
                }
                var out = Ends.said(p, 60);
                assertThat(p.waitFor()).as("whatever the script says, the line that it is in goes well").isZero();
                return out;
            } catch (IOException e) { throw e; } catch (Exception e) { throw new AssertionError(e); }
        }, (what, args) -> { throw new IOException("nobody to ask"); }, q -> { said.add(q); return "yes"; }, said::add, Map.of(), dir.resolve("nothing")).install(came, new HashMap<>(), "box", true);
        assertThat(script).hasSize(1);
    }

    private static final String TOLD = "the install before this one lost its connection, and %s finished it by itself. It ended so: ";

    private void isToldOfByTheNext(boolean mac) throws Exception {
        var rig = machine(mac);
        install(rig, mac, came("one", false), null);
        assertThat(said).last().asString().startsWith("hermod: runs on ");
        // Killed by a hand, or the network went: each is said to be what it is.
        for (var how : List.of("ssh ended with 137", "client_loop: send disconnect: Broken pipe")) {
            var version = "bad" + how.length();
            assertThatThrownBy(() -> install(rig, mac, came(version, true), how))
                .hasMessage("the connection to box was lost (" + how + "). What was begun there goes on by itself: the newer hermod is put in place, or the older one put back if the newer one does not run. "
                    + "To see what became of it, say the same command again in a minute or two: it first says how this one ended, and changes nothing before you say yes");
            // The script there reads how it ended, and says it to nobody; and the line that it is in takes away what was copied.
            for (int i = 0; i < 900 && Files.exists(dir.resolve("came-" + version)); i++) Thread.sleep(50);
            assertThat(dir.resolve("came-" + version)).as("the script has gone through to its end").doesNotExist();

            install(rig, mac, came("good" + how.length(), false), null);
            var told = "  " + TOLD.formatted("box") + "the new hermod does not start on this machine. The one that was here before is back in its place, and runs again";
            assertThat(said).contains(told);
            assertThat(said.indexOf(told)).as("before it asks").isLessThan(said.indexOf("Go on? (yes) "));
            assertThat(said).as("and once").noneMatch(l -> l.contains(TOLD.formatted("this machine"))).last().asString().startsWith("hermod: runs on ");
            install(rig, mac, came("again" + how.length(), false), null);
            assertThat(said).as("whoever began it has heard this one").noneMatch(l -> l.contains("the install before this one"));
        }
    }

    @Test
    void on_linux() throws Exception { isToldOfByTheNext(false); }

    @Test
    void on_a_mac() throws Exception { isToldOfByTheNext(true); }

    /** An install that failed says why, and all that it said before. That it was heard is no reason to say it to the next. */
    @Test
    void one_that_failed_and_was_heard_is_not_told_of() throws Exception {
        var rig = machine(false);
        install(rig, false, came("one", false), null);
        assertThatThrownBy(() -> install(rig, false, came("bad", true), null)).hasMessage("the new hermod does not start on this machine. The one that was here before is back in its place, and runs again");
        install(rig, false, came("two", false), null);
        assertThat(said).noneMatch(l -> l.contains("the install before this one"));
    }

    /** The hermod of an install that is going on, or was cut off, does not answer: the look ends all the same, and says so. */
    @Test
    void the_look_does_not_wait_for_a_hermod_that_hangs() throws Exception {
        var rig = machine(false);
        install(rig, false, came("one", false), null);
        Files.move(rig.at("opt/hermod"), rig.at("opt/hermod.old"));
        var hangs = came("hangs", true);
        assertThat(new ProcessBuilder("cp", "-R", hangs.toString(), rig.at("opt/hermod").toString()).start().waitFor()).isZero();
        long began = System.nanoTime();
        var asks = Install.LOOK.replace("/opt/hermod", rig.at("opt/hermod").toString()).replace("within 10 ", "within 1 ");
        assertThat(asks).contains("within 1 ");
        var found = rig.system(asks).out();
        assertThat((System.nanoTime() - began) / 1_000_000_000).as("where ten seconds are one").isLessThan(10);
        assertThat(found.lines()).as("it goes by the one that is known to have answered").contains("silent=yes", "hermod=yes", "kind=java");
        install(rig, false, came("two", false), null);
        assertThat(said).contains("  an install there is not over, or was cut off, and the hermod that it put there does not answer. This goes on without its answer");
        assertThat(said).anyMatch(l -> l.contains("an install before this one was cut off before its hermod had answered"));
    }
}
